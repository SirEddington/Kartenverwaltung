package de.eltviller_carneval_verein.karten.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import de.eltviller_carneval_verein.karten.repository.JsonMapperFactory;

/** Die Zahlung an einer Buchung (KARV-199): JSON, unbekannte Felder, Wertgleichheit, Kopie. */
class PaymentTest {

	private final ObjectMapper mapper = JsonMapperFactory.create();

	@Test
	void jsonRoundTripKeepsUnknownFields() throws Exception {
		String json = "{\"id\":\"a\",\"amount\":1500,\"method\":\"CARD\",\"date\":\"2026-12-14\",\"kasse\":\"x\"}";
		Payment payment = mapper.readValue(json, Payment.class);
		assertEquals("a", payment.getId());
		assertEquals(PaymentStatus.CARD, payment.getMethod());
		assertEquals(1500, payment.getAmount());
		assertEquals(LocalDate.of(2026, 12, 14), payment.getDate());
		JsonNode written = mapper.valueToTree(payment);
		assertEquals(mapper.readTree(json), written);
	}

	@Test
	void amountlessPaymentWritesNoAmount() throws Exception {
		JsonNode written = mapper.valueToTree(new Payment("a", PaymentStatus.CASH, null, null));
		assertEquals(mapper.readTree("{\"id\":\"a\",\"method\":\"CASH\"}"), written);
	}

	@Test
	void equalsByValue() {
		Payment a = new Payment("a", PaymentStatus.CASH, 100, LocalDate.of(2026, 12, 14));
		assertEquals(a, new Payment("a", PaymentStatus.CASH, 100, LocalDate.of(2026, 12, 14)));
		assertEquals(a.hashCode(), new Payment("a", PaymentStatus.CASH, 100, LocalDate.of(2026, 12, 14)).hashCode());
		assertNotEquals(a, new Payment("b", PaymentStatus.CASH, 100, LocalDate.of(2026, 12, 14)));
		assertNotEquals(a, new Payment("a", PaymentStatus.CARD, 100, LocalDate.of(2026, 12, 14)));
		assertNotEquals(a, new Payment("a", PaymentStatus.CASH, 101, LocalDate.of(2026, 12, 14)));
		assertNotEquals(a, new Payment("a", PaymentStatus.CASH, 100, null));
		Payment withUnknown = a.copy();
		withUnknown.getUnknown().put("x", mapper.getNodeFactory().numberNode(1));
		assertNotEquals(a, withUnknown);
	}

	@Test
	void copyIsDeep() throws Exception {
		Payment original = mapper.readValue("{\"id\":\"a\",\"method\":\"CASH\",\"amount\":5,\"neu\":{\"k\":1}}", Payment.class);
		Payment copy = original.copy();
		assertEquals(original, copy);
		assertNotSame(original, copy);
		assertNotSame(original.getUnknown().asMap().get("neu"), copy.getUnknown().asMap().get("neu"));
		Payment changed = original.with(PaymentStatus.CARD, 7, null);
		assertEquals("a", changed.getId());
		assertEquals(original.getUnknown().asMap(), changed.getUnknown().asMap());
		assertEquals(PaymentStatus.CASH, original.getMethod());
	}
}
