package de.eltviller_carneval_verein.karten.util;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

import com.fasterxml.jackson.databind.JsonNode;

import de.eltviller_carneval_verein.karten.model.Payment;
import de.eltviller_carneval_verein.karten.model.PaymentStatus;

/** Eine Zahlung als Text für die Anzeige (KARV-199), aus dem Modell oder aus dem JSON eines Konfliktvermerks. */
public final class PaymentTexts {

	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");

	private PaymentTexts() {
	}

	/** Art und Betrag: {@code Bar 15,00 €}, ohne Betrag {@code Bar, Preis der Buchung}. */
	public static String shortText(Payment payment) {
		Integer amount = payment.getAmount();
		return shortText(payment.getMethod().getDisplayName(), amount == null ? null : MoneyFormat.formatCents(amount));
	}

	/**
	 * Art, Betrag und Datum: {@code Bar 15,00 € am 14.12.2026}, ohne Betrag {@code Bar, Preis der Buchung, am 14.12.2026};
	 * ohne Datum wie {@link #shortText(Payment)}.
	 */
	public static String longText(Payment payment) {
		return withDate(shortText(payment), payment.getAmount() != null,
				payment.getDate() == null ? null : DATE.format(payment.getDate()));
	}

	/** Wie {@link #longText(Payment)}, aus dem gespeicherten Eintrag; was sich nicht lesen lässt, bleibt, wie es ist. */
	public static String longText(JsonNode payment) {
		boolean hasAmount = payment.hasNonNull("amount");
		JsonNode amount = payment.path("amount");
		String amountText = !hasAmount ? null : amount.isNumber() ? MoneyFormat.formatCents(amount.asLong()) : amount.asText();
		return withDate(shortText(methodText(payment.path("method").asText()), amountText), hasAmount,
				payment.hasNonNull("date") ? dateText(payment.get("date").asText()) : null);
	}

	private static String shortText(String method, String amount) {
		return amount == null ? method + ", Preis der Buchung" : method + " " + amount;
	}

	private static String withDate(String text, boolean hasAmount, String date) {
		return date == null ? text : text + (hasAmount ? " am " : ", am ") + date;
	}

	private static String methodText(String name) {
		try {
			return PaymentStatus.valueOf(name).getDisplayName();
		} catch (IllegalArgumentException e) {
			return name;
		}
	}

	private static String dateText(String text) {
		try {
			return DATE.format(LocalDate.parse(text));
		} catch (DateTimeParseException e) {
			return text;
		}
	}
}
