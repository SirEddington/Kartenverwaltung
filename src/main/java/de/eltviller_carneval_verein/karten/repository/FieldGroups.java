package de.eltviller_carneval_verein.karten.repository;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Die Feldgruppen, in denen {@link FieldMerge} zwei Stände einer Einheit zusammenführt: Felder, die zusammengehören,
 * werden nie gemischt (etwa Nach- und Vorname zweier verschiedener Kunden). Die Namen sind die JSON-Feldnamen, wie
 * {@link UnitMapper#normalize} sie schreibt; ein Test gleicht sie mit den Modellklassen ab. Ein gespeichertes Feld, das
 * hier keine Gruppe hat (etwa aus einer neueren App), bildet beim Zusammenführen eine eigene Gruppe mit seinem Namen.
 * <p>
 * Die Zahlungen einer Buchung vergleicht {@link FieldMerge} einzeln ({@link #listKey}); eine strittige bildet eine eigene
 * Konfliktgruppe ({@link #entryGroup}).
 */
final class FieldGroups {

	/** Trennt in {@link #entryGroup} die Gruppe von der Kennung des Eintrags. */
	private static final char ENTRY_SEPARATOR = ':';

	/** Die Gruppe der Zahlungen einer Buchung (KARV-199). */
	static final String PAYMENT = "payment";

	private static final Map<String, List<String>> BOOKING = ordered(
			group("customer", "lastName", "firstName", "email"),
			group("place", "seatId", "rowLabel", "tableNumber", "seatNumber", "category", "wheelchairAccessible",
					"unassigned"),
			group(PAYMENT, BookingPayments.PAYMENTS),
			group("collection", "collected", "collectionDate"),
			group("price", "price"),
			group("reservation", "reservationDate"),
			group("comment", "comment"),
			group("id", "id"));

	/** Ohne {@code bookings}: Die Buchungen sind eigene Einheiten. */
	private static final Map<String, List<String>> PRESENTATION = ordered(
			group("hall", "hallId", "seatingPlanId"),
			group("schedule", "date", "time"),
			group("cash", "actualCashAmount", "cashDifferenceComment"),
			group("id", "id"),
			group("name", "name"),
			group("description", "description"),
			group("price", "price"));

	/** Ohne {@code presentations}: Die Vorstellungen sind eigene Einheiten. */
	private static final Map<String, List<String>> EVENT_HEAD = ordered(
			group("id", "id"),
			group("name", "name"),
			group("description", "description"),
			group("archived", "archived"));

	/** Die Gruppe der Kasse mit Ist-Betrag und Kommentar; an ihr hängt die Ausnahme der {@link CashRegisterPolicy}. */
	static final String CASH = "cash";
	/** Das Feld des Ist-Betrags der Kasse (Gruppe {@link #CASH}). */
	static final String CASH_AMOUNT = "actualCashAmount";
	/** Das Feld des Kommentars der Kasse (Gruppe {@link #CASH}). */
	static final String CASH_COMMENT = "cashDifferenceComment";

	/** Ist-Betrag und Kommentar gehören zusammen wie bei der Vorstellung, ebenso die beiden Felder von "gilt für". */
	private static final Map<String, List<String>> CASH_REGISTER = ordered(
			group("name", "name"),
			group("scope", "allPresentations", "presentationIds"),
			group(CASH, CASH_AMOUNT, CASH_COMMENT),
			group("id", "id"));

	private FieldGroups() {
	}

	/** Die Feldgruppen einer Buchung. */
	static Map<String, List<String>> booking() {
		return BOOKING;
	}

	/** Die Feldgruppen einer Vorstellung (ohne ihre Buchungen). */
	static Map<String, List<String>> presentation() {
		return PRESENTATION;
	}

	/** Die Feldgruppen einer Kasse. */
	static Map<String, List<String>> cashRegister() {
		return CASH_REGISTER;
	}

	/** Die Feldgruppen eines Event-Kopfs, also des Events ohne seine Vorstellungen: jedes Feld eine Gruppe. */
	static Map<String, List<String>> eventHead() {
		return EVENT_HEAD;
	}

	/**
	 * Der Schlüssel der Einträge, wenn das Feld eine Liste ist, die {@link FieldMerge} je Eintrag zusammenführt (KARV-199);
	 * sonst leer: Das Feld wird als Ganzes verglichen.
	 */
	static Optional<String> listKey(String field) {
		return BookingPayments.PAYMENTS.equals(field) ? Optional.of(BookingPayments.ID) : Optional.empty();
	}

	/** Der Name der Konfliktgruppe für einen Eintrag der Liste, etwa {@code payment:v1}. */
	static String entryGroup(String group, String id) {
		return group + ENTRY_SEPARATOR + id;
	}

	/**
	 * Die Kennung der Zahlung, wenn der Name aus {@link #entryGroup} eine einzelne nennt; sonst leer (eine ganze Gruppe oder
	 * ein unbekanntes Feld, dessen Name zufällig einen Doppelpunkt enthält).
	 */
	static Optional<String> paymentIdOf(String group) {
		String prefix = entryGroup(PAYMENT, "");
		return group.startsWith(prefix) && group.length() > prefix.length() ? Optional.of(group.substring(prefix.length()))
				: Optional.empty();
	}

	private static Map.Entry<String, List<String>> group(String name, String... fields) {
		return Map.entry(name, List.of(fields));
	}

	/** Die unveränderliche Zuordnung in der Reihenfolge der Angabe. */
	@SafeVarargs
	private static Map<String, List<String>> ordered(Map.Entry<String, List<String>>... groups) {
		Map<String, List<String>> ordered = new LinkedHashMap<>();
		for (Map.Entry<String, List<String>> group : groups) {
			ordered.put(group.getKey(), group.getValue());
		}
		return Collections.unmodifiableMap(ordered);
	}
}
