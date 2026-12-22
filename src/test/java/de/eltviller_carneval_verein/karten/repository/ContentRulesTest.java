package de.eltviller_carneval_verein.karten.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import de.eltviller_carneval_verein.karten.store.UnitKey;

/** Die Regel „inhaltlich zu neu“ von Version 1.1 ({@link ContentRules}). */
class ContentRulesTest {

	private static final ObjectMapper MAPPER = new ObjectMapper();

	private static final UnitKey BOOKING = UnitKey.booking("e1", "p1", "A-1");
	private static final UnitKey PRESENTATION = UnitKey.presentation("e1", "p1");
	private static final UnitKey HEAD = UnitKey.event("e1");
	private static final UnitKey HALL = UnitKey.hall("h1");
	private static final Map<String, UnitKey> ALL_KINDS = Map.of("Buchung", BOOKING, "Vorstellung", PRESENTATION,
			"Kopf", HEAD, "Halle", HALL);

	private static ObjectNode payload(String json) throws Exception {
		return (ObjectNode) MAPPER.readTree(json);
	}

	private static boolean newer(UnitKey unit, String json) throws Exception {
		return ContentRules.GATE.isNewer(unit, payload(json));
	}

	@Test
	void unknownPaymentStatusIsNewer() throws Exception {
		assertTrue(newer(BOOKING, "{\"paymentStatus\":\"x-test-voucher\"}"));
		// Namen gelten genau, nicht nach Groß-/Kleinschreibung
		assertTrue(newer(BOOKING, "{\"paymentStatus\":\"cash\"}"));
		for (String known : List.of("NONE", "CASH", "CARD", "TRANSFER")) {
			assertFalse(newer(BOOKING, "{\"paymentStatus\":\"" + known + "\"}"), known);
		}
	}

	@Test
	void numericPaymentStatusIsNewer() throws Exception {
		assertTrue(newer(BOOKING, "{\"paymentStatus\":1}"));
		assertTrue(newer(BOOKING, "{\"paymentStatus\":0}"));
		assertTrue(newer(BOOKING, "{\"paymentStatus\":[\"CASH\"]}"));
	}

	@Test
	void nullOrMissingPaymentStatusIsNotNewer() throws Exception {
		assertFalse(newer(BOOKING, "{\"paymentStatus\":null}"));
		assertFalse(newer(BOOKING, "{}"));
		assertFalse(newer(BOOKING, "{\"firstName\":\"Anna\"}"));
	}

	@Test
	void paymentStatusOnlyCountsForBookings() throws Exception {
		for (Map.Entry<String, UnitKey> kind : ALL_KINDS.entrySet()) {
			if (kind.getValue() != BOOKING) {
				assertFalse(newer(kind.getValue(), "{\"paymentStatus\":\"x-test-voucher\"}"), kind.getKey());
			}
		}
		assertFalse(newer(UnitKey.unassignedBooking("e1", "p1", "b1"), "{\"paymentStatus\":\"CARD\"}"));
		assertTrue(newer(UnitKey.unassignedBooking("e1", "p1", "b1"), "{\"paymentStatus\":\"x-test-voucher\"}"));
	}

	@Test
	void requiresNullOrEmptyIsNotNewer() throws Exception {
		for (Map.Entry<String, UnitKey> kind : ALL_KINDS.entrySet()) {
			assertFalse(newer(kind.getValue(), "{\"requires\":null}"), kind.getKey());
			assertFalse(newer(kind.getValue(), "{\"requires\":[]}"), kind.getKey());
			assertFalse(newer(kind.getValue(), "{}"), kind.getKey());
		}
	}

	@Test
	void requiresWithUnknownFeatureIsNewer() throws Exception {
		for (Map.Entry<String, UnitKey> kind : ALL_KINDS.entrySet()) {
			assertTrue(newer(kind.getValue(), "{\"requires\":[\"x-test-merkmal\"]}"), kind.getKey());
			assertTrue(newer(kind.getValue(), "{\"requires\":[\"x-test-merkmal\",\"x-test-zwei\"]}"), kind.getKey());
		}
	}

	@Test
	void requiresOfWrongTypeIsNewer() throws Exception {
		for (Map.Entry<String, UnitKey> kind : ALL_KINDS.entrySet()) {
			assertTrue(newer(kind.getValue(), "{\"requires\":\"x\"}"), kind.getKey());
			assertTrue(newer(kind.getValue(), "{\"requires\":{\"a\":1}}"), kind.getKey());
			assertTrue(newer(kind.getValue(), "{\"requires\":[1]}"), kind.getKey());
			assertTrue(newer(kind.getValue(), "{\"requires\":1}"), kind.getKey());
			assertTrue(newer(kind.getValue(), "{\"requires\":true}"), kind.getKey());
		}
	}

	@Test
	void requiresAndPaymentStatusCombine() throws Exception {
		assertTrue(newer(BOOKING, "{\"requires\":[\"x-test-merkmal\"],\"paymentStatus\":\"CASH\"}"));
		assertTrue(newer(BOOKING, "{\"requires\":[],\"paymentStatus\":\"x-test-voucher\"}"));
		assertFalse(newer(BOOKING, "{\"requires\":[],\"paymentStatus\":\"CASH\"}"));
	}

	/** Das Merkmal der Kassen (KARV-144) kennt diese Version; ein weiteres, unbekanntes daneben sperrt weiter. */
	@Test
	void headWithRequiresIsNewerWithoutFeature() throws Exception {
		assertFalse(newer(HEAD, "{\"requires\":[\"cashRegisters\"]}"));
		assertTrue(newer(HEAD, "{\"requires\":[\"cashRegisters\",\"x-unbekannt\"]}"));
	}

	/** Das Merkmal der Zahlungen (KARV-199) kennt diese Version an Kopf und Buchung, auch neben dem der Kassen. */
	@Test
	void paymentsFeatureIsKnown() throws Exception {
		assertFalse(newer(BOOKING, "{\"requires\":[\"payments\"]}"));
		assertFalse(newer(HEAD, "{\"requires\":[\"cashRegisters\",\"payments\"]}"));
	}

	@Test
	void rulesIdIsComputedFromItsInputs() {
		assertEquals("gate-2;payment=CARD,CASH,NONE,TRANSFER;requires=cashRegisters,payments", ContentRules.GATE.rulesId());
		assertEquals(Set.of("Booking.paymentStatus", "Payment.method"), ContentRules.STRICT_FIELDS);
	}

	// Bauform der Liste payments (KARV-199) -->
	private static final String VALID = "{\"id\":\"z1\",\"amount\":1500,\"method\":\"CARD\",\"date\":\"2026-12-14\"}";

	/** Eine Buchung mit diesen Zahlungen (Inhalt des Arrays). */
	private static String withPayments(String entries) {
		return "{\"id\":\"b1\",\"payments\":[" + entries + "]}";
	}

	/** Die gültige Zahlung mit einem ersetzten oder entfernten Feld ({@code value} {@code null}: entfernt). */
	private static String validWith(String field, String value) throws Exception {
		ObjectNode payment = payload(VALID);
		if (value == null) {
			payment.remove(field);
		} else {
			payment.set(field, MAPPER.readTree(value));
		}
		return payment.toString();
	}

	@Test
	void paymentsNotAnArrayLocks() throws Exception {
		assertTrue(newer(BOOKING, "{\"payments\":{}}"));
		assertTrue(newer(BOOKING, "{\"payments\":\"CASH\"}"));
		assertTrue(newer(BOOKING, "{\"payments\":1}"));
	}

	@Test
	void paymentEntryNotAnObjectLocks() throws Exception {
		assertTrue(newer(BOOKING, withPayments("1")));
		assertTrue(newer(BOOKING, withPayments("null")));
		assertTrue(newer(BOOKING, withPayments("\"z1\"")));
		assertTrue(newer(BOOKING, withPayments(VALID + ",[]")));
	}

	@Test
	void paymentIdMissingEmptyNumberOrDuplicateLocks() throws Exception {
		assertTrue(newer(BOOKING, withPayments(validWith("id", null))), "fehlt");
		assertTrue(newer(BOOKING, withPayments(validWith("id", "null"))), "null");
		assertTrue(newer(BOOKING, withPayments(validWith("id", "\"\""))), "leer");
		assertTrue(newer(BOOKING, withPayments(validWith("id", "7"))), "Zahl");
		assertTrue(newer(BOOKING, withPayments(VALID + "," + validWith("method", "\"CASH\""))), "doppelt");
	}

	@Test
	void paymentAmountNotAnIntLocks() throws Exception {
		assertTrue(newer(BOOKING, withPayments(validWith("amount", "1.5"))));
		assertTrue(newer(BOOKING, withPayments(validWith("amount", "1500.0"))));
		assertTrue(newer(BOOKING, withPayments(validWith("amount", "\"x\""))));
		assertTrue(newer(BOOKING, withPayments(validWith("amount", "3000000000"))));
		assertFalse(newer(BOOKING, withPayments(validWith("amount", "-500"))), "Erstattung");
		assertFalse(newer(BOOKING, withPayments(validWith("amount", "0"))), "Zahlung über 0 €");
	}

	@Test
	void paymentDateNotIsoLocks() throws Exception {
		assertTrue(newer(BOOKING, withPayments(validWith("date", "\"14.12.2026\""))));
		assertTrue(newer(BOOKING, withPayments(validWith("date", "\"2026-02-30\""))));
		assertTrue(newer(BOOKING, withPayments(validWith("date", "[2026,12,14]"))));
		assertTrue(newer(BOOKING, withPayments(validWith("date", "20261214"))));
	}

	@Test
	void paymentMethodNotAPaidStatusLocks() throws Exception {
		for (String method : List.of("\"NONE\"", "\"BITCOIN\"", "\"cash\"", "null", "3")) {
			assertTrue(newer(BOOKING, withPayments(validWith("method", method))), method);
		}
		assertTrue(newer(BOOKING, withPayments(validWith("method", null))), "fehlt");
		for (String method : List.of("CASH", "CARD", "TRANSFER")) {
			assertFalse(newer(BOOKING, withPayments(validWith("method", "\"" + method + "\""))), method);
		}
	}

	/**
	 * Ein unbekannter oder nicht als Text geschriebener {@code paymentStatus} sperrt auf dem rohen Inhalt, auch neben einer
	 * gültigen Liste; die Umwandlung verwürfe ihn sonst still.
	 */
	@Test
	void unknownPaymentStatusLocksAlsoBesideValidList() throws Exception {
		assertTrue(newer(BOOKING, "{\"paymentStatus\":\"x-test-voucher\",\"payments\":[" + VALID + "]}"));
		assertTrue(newer(BOOKING, "{\"paymentStatus\":3,\"payments\":[" + VALID + "]}"));
		assertTrue(newer(BOOKING, "{\"paymentStatus\":{},\"payments\":[" + VALID + "]}"));
		assertTrue(newer(BOOKING, "{\"paymentStatus\":3}"));
	}

	@Test
	void wellFormedPaymentsDoNotLock() throws Exception {
		assertFalse(newer(BOOKING, "{\"payments\":null}"));
		assertFalse(newer(BOOKING, "{\"payments\":[]}"));
		assertFalse(newer(BOOKING, withPayments(VALID)));
		assertFalse(newer(BOOKING, withPayments(VALID + "," + validWith("id", "\"z2\""))));
		assertFalse(newer(BOOKING, withPayments("{\"id\":\"v1\",\"method\":\"CASH\"}")), "ohne Betrag und Datum");
		assertFalse(newer(BOOKING, withPayments("{\"id\":\"v1\",\"method\":\"CASH\",\"amount\":null,\"date\":null}")));
		assertFalse(newer(BOOKING, withPayments(validWith("x-test-neu", "{\"a\":1}"))), "unbekanntes Feld");
		assertFalse(newer(BOOKING, "{\"paymentStatus\":\"CASH\",\"payments\":[" + VALID + "]}"), "alte Felder neben Liste");
	}

	@Test
	void paymentsOnlyCountForBookings() throws Exception {
		for (Map.Entry<String, UnitKey> kind : ALL_KINDS.entrySet()) {
			if (kind.getValue() != BOOKING) {
				assertFalse(newer(kind.getValue(), "{\"payments\":1}"), kind.getKey());
			}
		}
		assertTrue(newer(UnitKey.unassignedBooking("e1", "p1", "b1"), "{\"payments\":1}"));
	}
	// <-- Bauform
}
