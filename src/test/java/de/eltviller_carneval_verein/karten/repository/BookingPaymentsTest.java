package de.eltviller_carneval_verein.karten.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import de.eltviller_carneval_verein.karten.store.ConflictInput;
import de.eltviller_carneval_verein.karten.store.ConflictInput.Sibling;
import de.eltviller_carneval_verein.karten.store.TrailUnit;
import de.eltviller_carneval_verein.karten.store.UnitKey;
import de.eltviller_carneval_verein.karten.store.UnitSnapshot;
import de.eltviller_carneval_verein.karten.store.UnitState.Status;
import de.eltviller_carneval_verein.karten.store.Version;
import de.eltviller_carneval_verein.karten.store.VersionId;
import de.eltviller_carneval_verein.karten.store.VersionMarks;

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

	/** Ein nicht erfülltes requires bliebe sonst nicht erkennbar: Die Einheit gälte als lesbar. */
	@Test
	void withRequiresLeavesUnsatisfiedValueAlone() throws Exception {
		for (String value : List.of("[1]", "\"x\"", "{}", "[\"x-neu\"]", "[\"payments\",1]")) {
			ObjectNode in = json("{\"id\":\"b\",\"requires\":" + value + "}");
			ObjectNode out = BookingPayments.withRequires(in);
			assertEquals(json("{\"id\":\"b\",\"requires\":" + value + "}"), out, value);
			assertNotSame(in, out);
		}
	}

	/** Die Umwandlung verwirft einen unbekannten Zahlstatus neben einer Liste; die Normalform nicht, sonst entsperrte sie. */
	@Test
	void normalizedKeepsUnknownPaymentStatus() throws Exception {
		for (String status : List.of("\"VOUCHER\"", "1")) {
			ObjectNode in = json("{\"id\":\"b\",\"paymentStatus\":" + status
					+ ",\"payments\":[{\"id\":\"p\",\"method\":\"CASH\",\"amount\":5}]}");
			assertEquals(in, BookingPayments.normalized(in));
			assertTrue(ContentRules.GATE.isNewer(UnitKey.booking("e", "p", "s"), BookingPayments.normalized(in)), status);
		}
	}

	private static Version version(int number, ObjectNode payload) {
		return new Version(1, VersionId.create(1_800_000_000_000L + number, "maschine", number), List.of(), "maschine",
				"Kasse", "Bediener", Instant.EPOCH, "save-" + number, payload == null, payload, null, Map.of("maschine", 1L),
				VersionMarks.RESOLUTION).withNewerContent(true);
	}

	/** Jede Stelle der Eingabe wird umgewandelt; alles neben dem Inhalt bleibt, vor allem die Sperren. */
	@Test
	void normalizedInputChangesOnlyTheContents() throws Exception {
		UnitKey unit = UnitKey.booking("e", "p", "s1");
		UnitKey other = UnitKey.booking("e", "p", "s2");
		ObjectNode old = json("{\"id\":\"b\",\"paymentStatus\":\"CASH\",\"paidAmount\":5,\"paymentDate\":null}");
		ObjectNode upgraded = json("{\"id\":\"b\",\"payments\":[{\"id\":\"v1\",\"method\":\"CASH\",\"amount\":5}]}");

		ConflictInput result = BookingPayments.normalized(input(unit, other, old));

		assertEquals(input(unit, other, upgraded), result);
		assertEquals(json("{\"id\":\"b\",\"paymentStatus\":\"CASH\",\"paidAmount\":5,\"paymentDate\":null}"), old);
	}

	/** Eine Eingabe, die den Inhalt an jeder Stelle trägt, dazu Löschungen ohne Inhalt. */
	private static ConflictInput input(UnitKey unit, UnitKey other, ObjectNode payload) {
		Version deletion = version(9, null);
		return new ConflictInput(unit, version(1, payload), version(2, payload), version(3, payload),
				List.of(version(3, payload), deletion), "maschine",
				Map.of(other, new Sibling(new UnitSnapshot(other, version(4, payload).id(), Status.OK, false, payload, true)),
						unit, new Sibling(new UnitSnapshot(unit, deletion.id(), Status.OK, true, null, false))),
				List.of(version(2, payload)),
				Map.of(unit, new TrailUnit(unit, List.of(version(1, payload), deletion), List.of(version(5, payload)),
						version(5, payload).id())));
	}
}
