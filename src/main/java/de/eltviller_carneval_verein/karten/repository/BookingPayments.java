package de.eltviller_carneval_verein.karten.repository;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import de.eltviller_carneval_verein.karten.model.PaymentStatus;
import de.eltviller_carneval_verein.karten.model.Requires;
import de.eltviller_carneval_verein.karten.store.Change;
import de.eltviller_carneval_verein.karten.store.ConflictInput;
import de.eltviller_carneval_verein.karten.store.ConflictInput.Sibling;
import de.eltviller_carneval_verein.karten.store.Resolution;
import de.eltviller_carneval_verein.karten.store.TrailUnit;
import de.eltviller_carneval_verein.karten.store.UnitKey;
import de.eltviller_carneval_verein.karten.store.UnitType;
import de.eltviller_carneval_verein.karten.store.Version;

/**
 * Die eine Umwandlung alter Buchungen (v1.1 und älter: {@code paymentStatus}, {@code paidAmount}, {@code paymentDate})
 * in die Liste {@code payments} (KARV-199). Reine Umformung des JSON, ohne Modell. Jede Stelle, die den Inhalt einer
 * Buchung liest, vergleicht oder zusammenführt, wendet sie vorher an.
 */
public final class BookingPayments {

	/** Kennung der Zahlung, die aus den alten Feldern entsteht; fest, damit zwei Rechner dieselbe erste Zahlung haben. */
	public static final String V1_ID = "v1";

	static final String PAYMENTS = "payments";
	/** Das Feld der Kennung einer Zahlung. */
	static final String ID = "id";
	/** Das Feld des Zahldatums einer Zahlung. */
	static final String DATE = "date";

	private static final String OLD_STATUS = "paymentStatus";
	private static final String OLD_AMOUNT = "paidAmount";
	private static final String OLD_DATE = "paymentDate";

	private BookingPayments() {
	}

	/**
	 * Eine Kopie im neuen Format: Ein {@code payments} mit {@code null} oder {@code []} fällt weg; ohne Liste und mit
	 * Zahlstatus ungleich {@code NONE} entsteht genau eine Zahlung mit der Kennung {@link #V1_ID}. Die drei alten
	 * Schlüssel entfallen in jedem Fall; eine vorhandene Liste gilt vor den alten Feldern.
	 */
	public static ObjectNode upgraded(ObjectNode booking) {
		ObjectNode copy = booking.deepCopy();
		JsonNode list = copy.get(PAYMENTS);
		if (list != null && (list.isNull() || (list.isArray() && list.isEmpty()))) {
			copy.remove(PAYMENTS);
			list = null;
		}
		JsonNode status = copy.get(OLD_STATUS);
		JsonNode amount = copy.get(OLD_AMOUNT);
		JsonNode date = copy.get(OLD_DATE);
		copy.remove(OLD_STATUS);
		copy.remove(OLD_AMOUNT);
		copy.remove(OLD_DATE);
		if (list == null && status != null && status.isTextual() && !PaymentStatus.NONE.name().equals(status.asText())) {
			ObjectNode payment = copy.objectNode();
			payment.put(ID, V1_ID);
			payment.set("method", status);
			if (amount != null && !amount.isNull()) {
				payment.set("amount", amount);
			}
			if (date != null && !date.isNull()) {
				payment.set(DATE, date);
			}
			copy.putArray(PAYMENTS).add(payment);
		}
		return copy;
	}

	/**
	 * Die Normalform für den Vergleich in den Konfliktstrategien: umgewandelt, ein erfülltes {@code requires} entfernt,
	 * in jeder Zahlung die {@code null}-Felder entfernt. Die Liste wird nicht sortiert. Was den Inhalt sperrt
	 * ({@link ContentRules}), bleibt stehen, auch ein unbekannter Zahlstatus neben der Liste: Trägt das Ergebnis einer
	 * Auflösung es weiter, wartet sie, statt es zu verlieren.
	 */
	static ObjectNode normalized(ObjectNode booking) {
		ObjectNode result = upgraded(booking);
		JsonNode status = booking.get(OLD_STATUS);
		if (ContentRules.unknownPaymentStatus(status)) {
			result.set(OLD_STATUS, status.deepCopy());
		}
		if (Requires.satisfied(result.get(Requires.KEY))) {
			result.remove(Requires.KEY);
		}
		JsonNode list = result.get(PAYMENTS);
		if (list != null && list.isArray()) {
			for (JsonNode payment : list) {
				if (payment.isObject()) {
					for (Iterator<Map.Entry<String, JsonNode>> it = payment.fields(); it.hasNext();) {
						if (it.next().getValue().isNull()) {
							it.remove();
						}
					}
				}
			}
		}
		return result;
	}

	/**
	 * Die Eingabe einer Auflösung mit jedem Buchungsinhalt in der {@link #normalized(ObjectNode) Normalform}: Basis,
	 * "Meine", "Deren", Kette, Strecke, Umzugsspur und Geschwister. Alles andere bleibt, auch das Merkmal „inhaltlich zu
	 * neu“. Die Eingabe selbst ändert sich nicht.
	 */
	static ConflictInput normalized(ConflictInput input) {
		Map<UnitKey, Sibling> siblings = new HashMap<>();
		input.siblings().forEach((unit, sibling) -> siblings.put(unit, new Sibling(
				sibling.snapshot().withPayload(normalizedOrNull(sibling.snapshot().payload())))));
		Map<UnitKey, TrailUnit> trail = new HashMap<>();
		input.trail().forEach((unit, at) -> trail.put(unit,
				new TrailUnit(at.unit(), normalized(at.chain()), normalized(at.outside()), at.current())));
		return new ConflictInput(input.unit(), normalized(input.base()), normalized(input.mine()),
				normalized(input.theirs()), normalized(input.chainSinceBase()), input.ownMachineId(), siblings,
				normalized(input.stretch()), trail);
	}

	private static List<Version> normalized(List<Version> versions) {
		return versions.stream().map(BookingPayments::normalized).toList();
	}

	private static Version normalized(Version version) {
		return version == null ? null : version.withPayload(normalizedOrNull(version.payload()));
	}

	private static ObjectNode normalizedOrNull(ObjectNode booking) {
		return booking == null ? null : normalized(booking);
	}

	/**
	 * Eine Kopie mit dem Merkmal {@code payments} in {@code requires}; andere Merkmale bleiben. Ein {@code requires}, das
	 * dieses Programm nicht erfüllt ({@link Requires#satisfied}), bleibt unverändert: Sonst gälte der Inhalt danach als
	 * lesbar.
	 */
	static ObjectNode withRequires(ObjectNode booking) {
		return Requires.satisfied(booking.get(Requires.KEY)) ? Requires.with(booking, Requires.PAYMENTS, true)
				: booking.deepCopy();
	}

	/**
	 * Dieselbe Auflösung, in der jeder geschriebene Buchungsinhalt das Merkmal {@code payments} trägt
	 * ({@link #withRequires(ObjectNode)}): das Ergebnis und jede Zusatz-Änderung an einer Buchung. Löschungen haben keinen
	 * Inhalt und bleiben, wie sie sind.
	 */
	static Resolution withRequires(Resolution resolution) {
		ObjectNode payload = resolution.payload();
		return new Resolution(payload == null ? null : withRequires(payload), resolution.deleted(),
				resolution.extra().stream().map(BookingPayments::withRequires).toList(), resolution.note());
	}

	private static Change withRequires(Change change) {
		if (change.unit().type() != UnitType.BOOKING || change.payload() == null) {
			return change;
		}
		return new Change(change.unit(), change.parents(), withRequires(change.payload()), change.deleted(), change.note(),
				change.seen(), change.marks());
	}
}
