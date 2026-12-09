package de.eltviller_carneval_verein.karten.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Die Umwandlung alter Buchungen in die Liste {@code payments} (KARV-199). */
class BookingPaymentsTest {

	private final ObjectMapper mapper = JsonMapperFactory.create();

	private ObjectNode json(String text) throws Exception {
		return (ObjectNode) mapper.readTree(text);
	}

	@Test
	void upgradesPaidWithAmount() throws Exception {
		ObjectNode in = json("{\"id\":\"b\",\"paymentStatus\":\"CARD\",\"paidAmount\":1500,\"paymentDate\":\"2026-12-14\"}");
		assertEquals(json("{\"id\":\"b\",\"payments\":[{\"id\":\"v1\",\"method\":\"CARD\",\"amount\":1500,\"date\":\"2026-12-14\"}]}"),
				BookingPayments.upgraded(in));
	}

	@Test
	void upgradesPaidWithNullAmount() throws Exception {
		ObjectNode in = json("{\"id\":\"b\",\"paymentStatus\":\"CASH\",\"paidAmount\":null,\"paymentDate\":null}");
		assertEquals(json("{\"id\":\"b\",\"payments\":[{\"id\":\"v1\",\"method\":\"CASH\"}]}"), BookingPayments.upgraded(in));
	}

	@Test
	void upgradesZeroAmount() throws Exception {
		ObjectNode in = json("{\"id\":\"b\",\"paymentStatus\":\"CASH\",\"paidAmount\":0}");
		assertEquals(json("{\"id\":\"b\",\"payments\":[{\"id\":\"v1\",\"method\":\"CASH\",\"amount\":0}]}"), BookingPayments.upgraded(in));
	}

	@Test
	void noneRemovesOldKeys() throws Exception {
		ObjectNode in = json("{\"id\":\"b\",\"paymentStatus\":\"NONE\",\"paidAmount\":null,\"paymentDate\":\"2026-12-14\"}");
		assertEquals(json("{\"id\":\"b\"}"), BookingPayments.upgraded(in));
	}

	@Test
	void listWinsOverOldFields() throws Exception {
		ObjectNode in = json("{\"id\":\"b\",\"paymentStatus\":\"CARD\",\"paidAmount\":9,\"payments\":[{\"id\":\"p\",\"method\":\"CASH\",\"amount\":5}]}");
		assertEquals(json("{\"id\":\"b\",\"payments\":[{\"id\":\"p\",\"method\":\"CASH\",\"amount\":5}]}"), BookingPayments.upgraded(in));
	}

	@Test
	void emptyOrNullListIsRemoved() throws Exception {
		assertEquals(json("{\"id\":\"b\"}"), BookingPayments.upgraded(json("{\"id\":\"b\",\"payments\":[]}")));
		assertEquals(json("{\"id\":\"b\"}"), BookingPayments.upgraded(json("{\"id\":\"b\",\"payments\":null}")));
		// ein leeres payments entfernt die Umwandlung nicht: die alten Felder gelten dann
		assertEquals(json("{\"id\":\"b\",\"payments\":[{\"id\":\"v1\",\"method\":\"CASH\"}]}"),
				BookingPayments.upgraded(json("{\"id\":\"b\",\"payments\":[],\"paymentStatus\":\"CASH\"}")));
	}

	@Test
	void upgradeLeavesInputUntouched() throws Exception {
		ObjectNode in = json("{\"id\":\"b\",\"paymentStatus\":\"CARD\",\"paidAmount\":1500}");
		ObjectNode before = in.deepCopy();
		BookingPayments.upgraded(in);
		assertEquals(before, in);
	}

	@Test
	void normalizedDropsSatisfiedRequiresAndNullFields() throws Exception {
		ObjectNode in = json("{\"id\":\"b\",\"requires\":[\"cashRegisters\"],\"payments\":[{\"id\":\"x\",\"amount\":null}]}");
		assertEquals(json("{\"id\":\"b\",\"payments\":[{\"id\":\"x\"}]}"), BookingPayments.normalized(in));
		ObjectNode unknown = json("{\"id\":\"b\",\"requires\":[\"x-neu\"]}");
		assertEquals(unknown, BookingPayments.normalized(unknown));
	}

	@Test
	void withRequiresAddsFeature() throws Exception {
		assertEquals(json("{\"id\":\"b\",\"requires\":[\"payments\"]}"), BookingPayments.withRequires(json("{\"id\":\"b\"}")));
	}
}
