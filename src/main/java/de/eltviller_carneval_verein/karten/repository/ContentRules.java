package de.eltviller_carneval_verein.karten.repository;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import de.eltviller_carneval_verein.karten.model.PaymentStatus;
import de.eltviller_carneval_verein.karten.model.Requires;
import de.eltviller_carneval_verein.karten.store.ContentGate;
import de.eltviller_carneval_verein.karten.store.UnitKey;
import de.eltviller_carneval_verein.karten.store.UnitType;

/**
 * Die Regel dieser Programmversion, nach der eine Version inhaltlich zu neu ist (siehe {@link ContentGate}). Sie sperrt,
 * was ein Rückfall auf einen Standardwert falsch darstellen würde:
 * <ul>
 * <li>{@code requires} (in jeder Art von Einheit) nennt ein Merkmal, das dieses Programm nicht kennt, oder hat einen
 * anderen Typ als ein Array aus Texten ({@link Requires#satisfied}). Fehlend, {@code null} und {@code []} verlangen
 * nichts.</li>
 * <li>Bei einer Buchung ist {@code paymentStatus} vorhanden und weder {@code null} noch ein Text aus
 * {@link PaymentStatus#values()}. Eine Zahl zählt ebenfalls (Jackson läse sie sonst als Ordinalzahl), ein Rückfall auf
 * {@link PaymentStatus#NONE} zeigte eine bezahlte Buchung als unbezahlt. Geprüft wird der rohe Inhalt, auch neben einer
 * gültigen Liste {@code payments}: Die Umwandlung alter Buchungen ({@link BookingPayments#upgraded}) verwirft das Feld
 * danach.</li>
 * <li>Bei einer Buchung hat {@code payments} nicht die strikte Bauform (KARV-199), damit kein Rückfall eine Zahlung still
 * verliert oder falsch liest: vorhanden, nicht {@code null} und kein Array; ein Eintrag kein Objekt; {@code id} fehlt,
 * ist kein Text, leer oder in der Liste doppelt; {@code amount} vorhanden, nicht {@code null} und keine ganze Zahl im
 * Bereich von {@code int}; {@code date} vorhanden, nicht {@code null} und kein Datum {@code JJJJ-MM-TT};
 * {@code method} kein Name eines Werts von {@link PaymentStatus} außer {@link PaymentStatus#NONE} (also auch
 * {@code NONE}, eine Zahl, {@code null} oder fehlend).</li>
 * </ul>
 */
public final class ContentRules implements ContentGate {

	/** Die Regel, die die Anwendung einsetzt. */
	public static final ContentRules GATE = new ContentRules();

	/** Die Felder, die diese Regel streng behandelt (Art der Einheit und Feldname) und nicht auf einen Standardwert zurückfällt. */
	public static final Set<String> STRICT_FIELDS = Set.of("Booking.paymentStatus", "Payment.method");

	private static final String PAYMENT_STATUS = "paymentStatus";

	/** Wird nur von {@link #GATE} benutzt. */
	private ContentRules() {
	}

	@Override
	public boolean isNewer(UnitKey unit, ObjectNode payload) {
		if (!Requires.satisfied(payload.get(Requires.KEY))) {
			return true;
		}
		return unit.type() == UnitType.BOOKING
				&& (unknownPaymentStatus(payload.get(PAYMENT_STATUS)) || malformedPayments(payload.get(BookingPayments.PAYMENTS)));
	}

	/** Ob der alte Zahlstatus ein Wert ist, den dieses Programm nicht kennt; fehlend und {@code null} sind bekannt. */
	static boolean unknownPaymentStatus(JsonNode value) {
		if (value == null || value.isNull()) {
			return false;
		}
		if (!value.isTextual()) {
			return true;
		}
		String name = value.asText();
		return Arrays.stream(PaymentStatus.values()).noneMatch(status -> status.name().equals(name));
	}

	/** Ob die Liste {@code payments} von der strikten Bauform abweicht (siehe Klassenbeschreibung). */
	private static boolean malformedPayments(JsonNode list) {
		if (list == null || list.isNull()) {
			return false;
		}
		if (!list.isArray()) {
			return true;
		}
		Set<String> ids = new HashSet<>();
		for (JsonNode payment : list) {
			if (!payment.isObject()) {
				return true;
			}
			JsonNode id = payment.get("id");
			if (id == null || !id.isTextual() || id.asText().isEmpty() || !ids.add(id.asText())) {
				return true;
			}
			JsonNode amount = payment.get("amount");
			if (amount != null && !amount.isNull() && !(amount.isIntegralNumber() && amount.canConvertToInt())) {
				return true;
			}
			if (malformedDate(payment.get("date")) || !paidMethod(payment.get("method"))) {
				return true;
			}
		}
		return false;
	}

	private static boolean malformedDate(JsonNode date) {
		if (date == null || date.isNull()) {
			return false;
		}
		if (!date.isTextual()) {
			return true;
		}
		try {
			LocalDate.parse(date.asText(), DateTimeFormatter.ISO_LOCAL_DATE);
			return false;
		} catch (DateTimeParseException e) {
			return true;
		}
	}

	/** Ob {@code method} der Name eines Werts von {@link PaymentStatus} außer {@link PaymentStatus#NONE} ist. */
	private static boolean paidMethod(JsonNode method) {
		if (method == null || !method.isTextual()) {
			return false;
		}
		String name = method.asText();
		return Arrays.stream(PaymentStatus.values()).anyMatch(status -> status != PaymentStatus.NONE && status.name().equals(name));
	}

	/**
	 * Berechnet aus allem, wovon die Regel abhängt: der Fassung der Regel selbst ({@code gate-2}, seit der Bauform von
	 * {@code payments}), den Namen von {@link PaymentStatus} und den bekannten Merkmalen ({@link Requires#KNOWN}). Ein
	 * neuer Zahlstatus ändert sie von selbst.
	 */
	@Override
	public String rulesId() {
		return "gate-2;payment=" + sortedJoin(Arrays.stream(PaymentStatus.values()).map(Enum::name).collect(Collectors.toSet()))
				+ ";requires=" + sortedJoin(Requires.KNOWN);
	}

	private static String sortedJoin(Set<String> names) {
		return String.join(",", new TreeSet<>(names));
	}
}
