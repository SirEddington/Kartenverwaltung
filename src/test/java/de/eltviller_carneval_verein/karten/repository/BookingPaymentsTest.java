package de.eltviller_carneval_verein.karten.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import de.eltviller_carneval_verein.karten.store.ConflictNote;
import de.eltviller_carneval_verein.karten.store.ConflictNote.FieldConflict;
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

	// Konfliktvermerke -->

	private static ConflictNote note(FieldConflict... fields) {
		return ConflictNote.ofFields("ich", null, List.of(fields), null, null);
	}

	@Test
	void oldNoteBecomesPaymentV1() throws Exception {
		FieldConflict customer = new FieldConflict("customer", json("{\"lastName\":\"A\"}"), json("{\"lastName\":\"B\"}"));
		ConflictNote old = note(customer, new FieldConflict("payment", json("{\"paymentStatus\":\"CASH\",\"paidAmount\":1500}"),
				json("{\"paymentStatus\":\"NONE\"}")));

		assertEquals(List.of(customer,
				new FieldConflict("payment:v1", json("{\"payments\":[{\"id\":\"v1\",\"method\":\"CASH\",\"amount\":1500}]}"),
						json("{\"payments\":[]}"))),
				BookingPayments.conflictsOf(old));
		assertEquals("payment", old.fields().get(1).group(), "der Vermerk selbst ändert sich nicht");
	}

	/** Ein alter Schlüssel auf einer Seite genügt; umgewandelt werden immer beide. */
	@Test
	void oldKeyOnOneSideConvertsBoth() throws Exception {
		ConflictNote old = note(new FieldConflict("payment", json("{}"),
				json("{\"paymentStatus\":\"CARD\",\"paidAmount\":null,\"paymentDate\":\"2026-12-14\"}")));

		assertEquals(List.of(new FieldConflict("payment:v1", json("{\"payments\":[]}"),
				json("{\"payments\":[{\"id\":\"v1\",\"method\":\"CARD\",\"date\":\"2026-12-14\"}]}"))),
				BookingPayments.conflictsOf(old));
	}

	/** Neue Vermerke bleiben, auch die ganze Liste unter {@code payment} und eine Seite ohne Zahlungen. */
	@Test
	void newNotesStayAsTheyAre() throws Exception {
		ObjectNode two = json("{\"payments\":[{\"id\":\"v1\",\"method\":\"CASH\"},{\"id\":\"p2\",\"method\":\"CARD\",\"amount\":5}]}");
		ConflictNote current = note(new FieldConflict("payment", two, json("{}")),
				new FieldConflict("payment:p2", json("{\"payments\":[]}"), json("{\"payments\":[{\"id\":\"p2\"}]}")));

		assertEquals(current.fields(), BookingPayments.conflictsOf(current));
		assertEquals(List.of(), BookingPayments.conflictsOf(note()));
	}

	@Test
	void paymentGroupsAreRecognized() {
		assertTrue(BookingPayments.isPaymentGroup("payment"));
		assertTrue(BookingPayments.isPaymentGroup("payment:v1"));
		assertFalse(BookingPayments.isPaymentGroup("price"));
		assertFalse(BookingPayments.isPaymentGroup("payments"));
		assertTrue(BookingPayments.isSinglePayment("payment:v1"));
		assertFalse(BookingPayments.isSinglePayment("payment"));
	}

	@Test
	void carriesComparesOnlyTheNamedPayment() throws Exception {
		ObjectNode booking = json("{\"id\":\"b\",\"payments\":[{\"id\":\"v1\",\"method\":\"CASH\",\"date\":null},"
				+ "{\"id\":\"p2\",\"method\":\"CARD\",\"amount\":5}]}");
		ObjectNode v1 = json("{\"payments\":[{\"id\":\"v1\",\"method\":\"CASH\"}]}");

		assertTrue(BookingPayments.carries(booking, "payment:v1", v1), "fehlend und null sind gleich");
		assertFalse(BookingPayments.carries(booking, "payment:v1", json("{\"payments\":[{\"id\":\"v1\",\"method\":\"CARD\"}]}")));
		assertFalse(BookingPayments.carries(booking, "payment:v1", json("{\"payments\":[]}")));
		assertTrue(BookingPayments.carries(booking, "payment:weg", json("{\"payments\":[]}")));
		assertFalse(BookingPayments.carries(booking, "payment", v1), "die ganze Liste");
		assertTrue(BookingPayments.carries(booking, "payment", booking));
		assertTrue(BookingPayments.carries(json("{\"id\":\"b\"}"), "payment", json("{}")));
	}

	/** Nur Zahlungen ohne Betrag bekommen den Preis; der Ausschnitt selbst ändert sich nicht. */
	@Test
	void withAmountsFillsOnlyMissingAmounts() throws Exception {
		String rest = ",{\"id\":\"b\",\"method\":\"CASH\",\"amount\":0},{\"id\":\"c\",\"method\":\"CASH\",\"amount\":-5}]}";
		ObjectNode slice = json("{\"payments\":[{\"id\":\"a\",\"method\":\"CARD\"},{\"id\":\"d\",\"method\":\"CARD\",\"amount\":null}"
				+ rest);
		ObjectNode before = slice.deepCopy();

		assertTrue(BookingPayments.hasAmountless(slice));
		ObjectNode filled = BookingPayments.withAmounts(slice, 1500);

		assertEquals(json("{\"payments\":[{\"id\":\"a\",\"method\":\"CARD\",\"amount\":1500},"
				+ "{\"id\":\"d\",\"method\":\"CARD\",\"amount\":1500}" + rest), filled);
		assertEquals(before, slice);
		assertFalse(BookingPayments.hasAmountless(filled));
		assertFalse(BookingPayments.hasAmountless(json("{}")));
	}

	// <-- Konfliktvermerke
}
