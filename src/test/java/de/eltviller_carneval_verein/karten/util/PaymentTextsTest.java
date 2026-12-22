package de.eltviller_carneval_verein.karten.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import de.eltviller_carneval_verein.karten.model.Payment;
import de.eltviller_carneval_verein.karten.model.PaymentStatus;

/** Eine Zahlung als Text (KARV-199), aus dem Modell und aus dem JSON eines Konfliktvermerks. */
class PaymentTextsTest {

	private static final LocalDate DAY = LocalDate.of(2026, 12, 14);

	private static ObjectNode json(String method) {
		return JsonNodeFactory.instance.objectNode().put("id", "p").put("method", method);
	}

	@Test
	void shortTextHasTypeAndAmount() {
		assertEquals("Bar 15,00 €", PaymentTexts.shortText(new Payment("p", PaymentStatus.CASH, 1500, DAY)));
		assertEquals("Karte -3,00 €", PaymentTexts.shortText(new Payment("p", PaymentStatus.CARD, -300, null)));
		assertEquals("Bar, Preis der Buchung", PaymentTexts.shortText(new Payment("p", PaymentStatus.CASH, null, DAY)));
	}

	@Test
	void longTextAddsTheDate() {
		assertEquals("Bar 15,00 € am 14.12.2026", PaymentTexts.longText(new Payment("p", PaymentStatus.CASH, 1500, DAY)));
		assertEquals("Bar, Preis der Buchung, am 14.12.2026",
				PaymentTexts.longText(new Payment("p", PaymentStatus.CASH, null, DAY)));
		assertEquals("Überweisung 0,00 €", PaymentTexts.longText(new Payment("p", PaymentStatus.TRANSFER, 0, null)));
		assertEquals("Bar, Preis der Buchung", PaymentTexts.longText(new Payment("p", PaymentStatus.CASH, null, null)));
	}

	@Test
	void longTextFromJsonIsTheSame() {
		assertEquals("Bar 15,00 € am 14.12.2026", PaymentTexts.longText(json("CASH").put("amount", 1500).put("date", "2026-12-14")));
		assertEquals("Karte, Preis der Buchung, am 14.12.2026",
				PaymentTexts.longText(json("CARD").putNull("amount").put("date", "2026-12-14")));
		assertEquals("Bar, Preis der Buchung", PaymentTexts.longText(json("CASH").putNull("date")));
	}

	/** Was sich nicht lesen lässt, bleibt, wie es ist. */
	@Test
	void unknownValuesStayAsTheyAre() {
		assertEquals("GUTSCHEIN 5,00 € am kein Datum",
				PaymentTexts.longText(json("GUTSCHEIN").put("amount", 500).put("date", "kein Datum")));
	}
}
