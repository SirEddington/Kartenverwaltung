package de.eltviller_carneval_verein.karten.repository;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import de.eltviller_carneval_verein.karten.model.Payment;
import de.eltviller_carneval_verein.karten.model.PaymentStatus;
import de.eltviller_carneval_verein.karten.model.Requires;
import de.eltviller_carneval_verein.karten.store.Change;
import de.eltviller_carneval_verein.karten.store.ConflictInput;
import de.eltviller_carneval_verein.karten.store.ConflictInput.Sibling;
import de.eltviller_carneval_verein.karten.store.ConflictNote;
import de.eltviller_carneval_verein.karten.store.ConflictNote.FieldConflict;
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

	/** Das Feld der Zahlungen einer Buchung. */
	public static final String PAYMENTS = "payments";
	/** Das Feld der Kennung einer Zahlung. */
	static final String ID = "id";
	/** Das Feld der Zahlungsart einer Zahlung. */
	static final String METHOD = "method";
	/** Das Feld des Betrags einer Zahlung; fehlt es, gilt der Preis der Buchung. */
	static final String AMOUNT = "amount";
	/** Das Feld des Zahldatums einer Zahlung. */
	static final String DATE = "date";

	private static final String OLD_STATUS = "paymentStatus";
	private static final String OLD_AMOUNT = "paidAmount";
	private static final String OLD_DATE = "paymentDate";

	private BookingPayments() {
	}

	/**
	 * Eine Kopie im neuen Format: Ein {@code payments} mit {@code null} oder {@code []} fällt weg; ohne Liste und mit
	 * Zahlstatus ungleich {@code NONE} entsteht genau eine Zahlung mit der Kennung {@link Payment#V1_ID}; sie ist fest,
	 * damit zwei Rechner dieselbe erste Zahlung haben. Die drei alten Schlüssel entfallen in jedem Fall; eine vorhandene
	 * Liste gilt vor den alten Feldern.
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
			payment.put(ID, Payment.V1_ID);
			payment.set(METHOD, status);
			if (amount != null && !amount.isNull()) {
				payment.set(AMOUNT, amount);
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

	// Konfliktvermerke -->

	/**
	 * Die strittigen Feldgruppen des Vermerks, ein alter Vermerk über die Zahlung umgewandelt: Die Gruppe {@code payment}
	 * mit einem der drei alten Schlüssel auf mindestens einer Seite wird zur Gruppe der Zahlung {@link Payment#V1_ID},
	 * beide Ausschnitte als Liste {@code payments} (leer ohne Zahlung). Eine ganze strittige Liste im neuen Format bleibt die
	 * Gruppe {@code payment}. Oberfläche und Konfliktaktionen lesen die Gruppen nur hierüber; der Vermerk ändert sich nicht.
	 */
	public static List<FieldConflict> conflictsOf(ConflictNote note) {
		return note.fields().stream().map(BookingPayments::upgraded).toList();
	}

	private static FieldConflict upgraded(FieldConflict conflict) {
		if (!FieldGroups.PAYMENT.equals(conflict.group()) || !hasOldKey(conflict.mine()) && !hasOldKey(conflict.theirs())) {
			return conflict;
		}
		return new FieldConflict(FieldGroups.entryGroup(FieldGroups.PAYMENT, Payment.V1_ID),
				upgradedSlice(conflict.mine()), upgradedSlice(conflict.theirs()));
	}

	private static boolean hasOldKey(ObjectNode slice) {
		return slice.has(OLD_STATUS) || slice.has(OLD_AMOUNT) || slice.has(OLD_DATE);
	}

	private static ObjectNode upgradedSlice(ObjectNode slice) {
		ObjectNode result = upgraded(slice);
		if (!result.has(PAYMENTS)) {
			result.putArray(PAYMENTS);
		}
		return result;
	}

	/** Ob die Konfliktgruppe einer Buchung ihre Zahlungen betrifft: die ganze Liste oder eine einzelne Zahlung. */
	public static boolean isPaymentGroup(String group) {
		return FieldGroups.PAYMENT.equals(group) || isSinglePayment(group);
	}

	/** Ob die Konfliktgruppe eine einzelne Zahlung ist ({@code payment:<id>}). */
	public static boolean isSinglePayment(String group) {
		return FieldGroups.paymentIdOf(group).isPresent();
	}

	/**
	 * Ob die Buchung in der Zahlungsgruppe den Stand des Ausschnitts hat: bei einer einzelnen Zahlung nur diese (oder ihr
	 * Fehlen), sonst die ganze Liste. Verglichen wird die {@link #normalized(ObjectNode) Normalform}.
	 *
	 * @param group eine Gruppe nach {@link #isPaymentGroup}
	 */
	public static boolean carries(ObjectNode booking, String group, ObjectNode slice) {
		ObjectNode now = normalized(booking);
		ObjectNode wanted = normalized(slice);
		return FieldGroups.paymentIdOf(group).map(id -> Objects.equals(paymentOf(now, id), paymentOf(wanted, id)))
				.orElseGet(() -> Objects.equals(now.get(PAYMENTS), wanted.get(PAYMENTS)));
	}

	/**
	 * Die Zahlungen der Buchung mit der einen Zahlung aus dem Ausschnitt: Sie ersetzt die mit ihrer Kennung an deren
	 * Stelle, kommt ans Ende, wenn es sie nicht gibt, und entfällt, wenn der Ausschnitt leer ist. Alle anderen bleiben.
	 *
	 * @param slice der Ausschnitt eines Vermerks der Gruppe {@code payment:<id>}
	 * @return ein Ausschnitt mit der ganzen Liste {@code payments}
	 * @throws IllegalStateException wenn der Ausschnitt weder leer ist noch die Zahlung enthält; sie gälte sonst still als
	 *                               entfernt
	 */
	static ObjectNode withPayment(ObjectNode booking, String id, ObjectNode slice) {
		JsonNode wanted = paymentOf(slice, id);
		if (wanted == null && !(slice.path(PAYMENTS).isArray() && slice.path(PAYMENTS).isEmpty())) {
			throw new IllegalStateException("Der Konflikt enthält deine Fassung der Zahlung nicht.");
		}
		ObjectNode result = booking.objectNode();
		ArrayNode list = result.putArray(PAYMENTS);
		boolean placed = false;
		for (JsonNode payment : upgraded(booking).path(PAYMENTS)) {
			if (!id.equals(payment.path(ID).asText())) {
				list.add(payment);
			} else if (wanted != null) {
				list.add(wanted.deepCopy());
				placed = true;
			}
		}
		if (wanted != null && !placed) {
			list.add(wanted.deepCopy());
		}
		return result;
	}

	/** Ob der Ausschnitt eine Zahlung ohne Betrag enthält. */
	public static boolean hasAmountless(ObjectNode slice) {
		for (JsonNode payment : slice.path(PAYMENTS)) {
			if (!payment.hasNonNull(AMOUNT)) {
				return true;
			}
		}
		return false;
	}

	/** Eine Kopie des Ausschnitts, in der jede Zahlung ohne Betrag {@code price} als Betrag trägt. */
	public static ObjectNode withAmounts(ObjectNode slice, int price) {
		ObjectNode copy = slice.deepCopy();
		for (JsonNode payment : copy.path(PAYMENTS)) {
			if (payment instanceof ObjectNode entry && !entry.hasNonNull(AMOUNT)) {
				entry.put(AMOUNT, price);
			}
		}
		return copy;
	}

	/** Die Zahlung mit der Kennung; {@code null}, wenn es sie nicht gibt. */
	private static JsonNode paymentOf(ObjectNode node, String id) {
		for (JsonNode payment : node.path(PAYMENTS)) {
			if (id.equals(payment.path(ID).asText())) {
				return payment;
			}
		}
		return null;
	}

	// <-- Konfliktvermerke
}
