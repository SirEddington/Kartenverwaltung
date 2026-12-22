package de.eltviller_carneval_verein.karten.repository;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import de.eltviller_carneval_verein.karten.model.Payment;
import de.eltviller_carneval_verein.karten.store.ConflictInput;
import de.eltviller_carneval_verein.karten.store.TrailUnit;
import de.eltviller_carneval_verein.karten.store.Version;
import de.eltviller_carneval_verein.karten.store.VersionId;

/**
 * Die Zahlungen, die eine Seite entfernt hat, obwohl der Vergleich gegen die Basis sie für neu hält (KARV-199). Verliert
 * eine Auflösung, senkt der Speicher die Basis unter die Änderungen, die sie zusammengeführt hat (KARV-98): Eine Zahlung
 * daraus fehlt der Basis und käme von der Seite, die sie noch trägt, ohne Vermerk zurück. {@link BookingPolicy} nimmt sie
 * deshalb vor dem Vergleich auf beiden Seiten weg ({@link #without}); das Zusammenführen je Zahlung selbst steht in
 * {@link FieldMerge}. Zustandslos.
 */
final class RemovedPayments {

	/** Eine Änderung an einer Buchung: ihr Inhalt davor und danach. */
	private record Edit(ObjectNode before, ObjectNode after) {
	}

	private RemovedPayments() {
	}

	/**
	 * Die Kennungen dieser Zahlungen. Der jüngste gemeinsame Stand beider Seiten ist das Glied der Kette, auf dem die
	 * Strecke aufbaut. Eine Zahlung dieses Glieds gilt nur als entfernt, wenn alles davon stimmt; sonst bleibt sie, denn
	 * eine Zahlung zu viel ist sichtbar, eine fehlende nicht:
	 * <ul>
	 * <li>Eine Seite trägt sie nicht mehr, und die andere hat sie seit dem Glied in jeder Version unverändert.</li>
	 * <li>Auf beiden Seiten baut jede Version auf der davor auf und trägt dieselbe Buchung. Dazwischen liegt also kein
	 * Storno, kein Umzug und keine beschädigte Version.</li>
	 * <li>Eine Nutzer-Version hat sie ihrem Vorgänger weggenommen ({@link #userEdits}). Dass sie nur einer Auflösung fehlt,
	 * genügt nicht.</li>
	 * </ul>
	 * Beginnt die Strecke mit einer Nutzer-Version, ist das Glied die Basis selbst und steht nicht in der Kette seit ihr:
	 * Dann ist das Ergebnis leer.
	 */
	static Set<String> of(ConflictInput input) {
		VersionId sharedId = input.stretch().get(0).firstParent();
		List<Version> chain = input.chainSinceBase();
		int shared = 0;
		while (shared < chain.size() && !chain.get(shared).id().equals(sharedId)) {
			shared++;
		}
		if (shared == chain.size()) {
			return Set.of();
		}
		List<Version> foreign = chain.subList(shared, chain.size());
		List<Version> own = new ArrayList<>(List.of(chain.get(shared)));
		own.addAll(input.stretch());
		String bookingId = BookingPolicy.idOf(chain.get(shared));
		if (bookingId == null || !unbroken(own, bookingId) || !unbroken(foreign, bookingId)) {
			return Set.of();
		}
		return removed(PolicyRules.basePayload(input), payloads(own), payloads(foreign), userEdits(input, bookingId));
	}

	/** Ob jede Version auf der davor aufbaut und alle diese Buchung tragen, keine davon inhaltlich zu neu. */
	private static boolean unbroken(List<Version> versions, String bookingId) {
		for (int i = 0; i < versions.size(); i++) {
			if (versions.get(i).newerContent() || !bookingId.equals(BookingPolicy.idOf(versions.get(i)))
					|| i > 0 && !versions.get(i - 1).id().equals(versions.get(i).firstParent())) {
				return false;
			}
		}
		return true;
	}

	private static List<ObjectNode> payloads(List<Version> versions) {
		return versions.stream().map(Version::payload).toList();
	}

	/**
	 * Was Nutzer an dieser Buchung in dieser Einheit geändert haben: je Nutzer-Version der Inhalt ihres Vorgängers und ihr
	 * eigener. Auch Versionen neben der Kette zählen: Die Entfernung kann in einer Auflösung aufgegangen sein. Ein Vorgänger,
	 * den die Eingabe nicht enthält (eine Auflösung neben Kette und Strecke), belegt nichts.
	 */
	private static List<Edit> userEdits(ConflictInput input, String bookingId) {
		Map<VersionId, Version> known = new LinkedHashMap<>();
		input.chainSinceBase().forEach(version -> known.put(version.id(), version));
		input.stretch().forEach(version -> known.put(version.id(), version));
		TrailUnit here = input.trail().get(input.unit());
		if (here != null) {
			here.versions().forEach(version -> known.put(version.id(), version));
		}
		List<Edit> edits = new ArrayList<>();
		for (Version version : known.values()) {
			Version parent = version.firstParent() == null ? null : known.get(version.firstParent());
			if (!version.marks().resolution() && bookingId.equals(BookingPolicy.idOf(version))
					&& bookingId.equals(BookingPolicy.idOf(parent))) {
				edits.add(new Edit(parent.payload(), version.payload()));
			}
		}
		return edits;
	}

	/**
	 * Der Vergleich zu {@link #of}: Der gemeinsame Stand trägt die Zahlung, die Basis nicht, ein Ende trägt sie nicht, jeder
	 * Stand der anderen Seite trägt sie unverändert, und eine der Änderungen hat sie entfernt. Die Kennung
	 * {@link Payment#V1_ID} zählt nie dazu, denn zwei Rechner können unter ihr verschiedene Zahlungen eingetragen haben. Eine
	 * Basis, die eine andere Buchung ist, zählt wie beim Zusammenführen ({@link FieldMerge#merge}) als leer.
	 *
	 * @param own     die Stände der eigenen Seite, zuerst der gemeinsame, zuletzt "Meine"; alle dieselbe Buchung
	 * @param foreign die der anderen, zuerst derselbe gemeinsame, zuletzt "Deren"
	 * @param edits   was Nutzer an der Buchung geändert haben
	 * @return leer auch, wenn sich eine Liste der Basis oder einer Seite nicht je Kennung lesen lässt
	 */
	private static Set<String> removed(ObjectNode base, List<ObjectNode> own, List<ObjectNode> foreign, List<Edit> edits) {
		Map<String, ObjectNode> before = base != null && FieldMerge.sameBooking(base, own.get(0)) ? paymentsOf(base) : Map.of();
		List<Map<String, ObjectNode>> mine = own.stream().map(RemovedPayments::paymentsOf).toList();
		List<Map<String, ObjectNode>> theirs = foreign.stream().map(RemovedPayments::paymentsOf).toList();
		if (before == null || mine.stream().anyMatch(Objects::isNull) || theirs.stream().anyMatch(Objects::isNull)) {
			return Set.of();
		}
		Set<String> removed = new HashSet<>();
		for (Map.Entry<String, ObjectNode> payment : mine.get(0).entrySet()) {
			String id = payment.getKey();
			boolean byMine = !mine.getLast().containsKey(id) && allCarry(theirs, payment);
			boolean byTheirs = !theirs.getLast().containsKey(id) && allCarry(mine, payment);
			if ((byMine || byTheirs) && !Payment.V1_ID.equals(id) && !before.containsKey(id)
					&& edits.stream().anyMatch(edit -> removes(edit, id))) {
				removed.add(id);
			}
		}
		return removed;
	}

	private static boolean allCarry(List<Map<String, ObjectNode>> states, Map.Entry<String, ObjectNode> payment) {
		return states.stream().allMatch(state -> FieldMerge.sameEntry(state.get(payment.getKey()), payment.getValue()));
	}

	private static boolean removes(Edit edit, String id) {
		Map<String, ObjectNode> before = paymentsOf(edit.before());
		Map<String, ObjectNode> after = paymentsOf(edit.after());
		return before != null && after != null && before.containsKey(id) && !after.containsKey(id);
	}

	/** Die Zahlungen je Kennung ({@link FieldMerge#entriesOf}). */
	private static Map<String, ObjectNode> paymentsOf(ObjectNode booking) {
		return FieldMerge.entriesOf(booking, BookingPayments.PAYMENTS, BookingPayments.ID);
	}

	/** Eine Kopie der Buchung ohne diese Zahlungen; sie selbst, wenn sie keine davon trägt. */
	static ObjectNode without(ObjectNode booking, Set<String> ids) {
		Map<String, ObjectNode> payments = ids.isEmpty() ? Map.of() : paymentsOf(booking);
		if (payments.keySet().stream().noneMatch(ids::contains)) {
			return booking;
		}
		payments.keySet().removeAll(ids);
		ObjectNode result = booking.deepCopy();
		result.remove(BookingPayments.PAYMENTS);
		if (!payments.isEmpty()) {
			ArrayNode list = result.putArray(BookingPayments.PAYMENTS);
			payments.values().forEach(entry -> list.add(entry.deepCopy()));
		}
		return result;
	}
}
