package de.eltviller_carneval_verein.karten.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import de.eltviller_carneval_verein.karten.store.ConflictNote.FieldConflict;
import de.eltviller_carneval_verein.karten.store.Version;
import de.eltviller_carneval_verein.karten.store.VersionId;

class FieldMergeTest {

	private static final ObjectMapper MAPPER = JsonMapperFactory.createCompact();

	private static ObjectNode json(String text) {
		try {
			return (ObjectNode) MAPPER.readTree(text);
		} catch (IOException e) {
			throw new IllegalArgumentException(e);
		}
	}

	private static FieldMerge.Result merge(String base, String mine, String theirs) {
		return FieldMerge.merge(base == null ? null : json(base), json(mine), json(theirs), FieldGroups.booking());
	}

	@Test
	void onlyMineChangedTakesMine() {
		FieldMerge.Result result = merge("{\"lastName\":\"A\",\"comment\":\"x\"}", "{\"lastName\":\"B\",\"comment\":\"x\"}",
				"{\"lastName\":\"A\",\"comment\":\"x\"}");

		assertEquals(json("{\"lastName\":\"B\",\"comment\":\"x\"}"), result.merged());
		assertTrue(result.conflicts().isEmpty());
	}

	@Test
	void onlyTheirsChangedTakesTheirs() {
		FieldMerge.Result result = merge("{\"lastName\":\"A\",\"comment\":\"x\"}", "{\"lastName\":\"A\",\"comment\":\"x\"}",
				"{\"lastName\":\"C\",\"comment\":\"x\"}");

		assertEquals(json("{\"lastName\":\"C\",\"comment\":\"x\"}"), result.merged());
		assertTrue(result.conflicts().isEmpty());
	}

	@Test
	void differentGroupsChangedOnBothSidesTakeBoth() {
		FieldMerge.Result result = merge("{\"lastName\":\"A\",\"comment\":\"x\"}", "{\"lastName\":\"B\",\"comment\":\"x\"}",
				"{\"lastName\":\"A\",\"comment\":\"y\"}");

		assertEquals(json("{\"lastName\":\"B\",\"comment\":\"y\"}"), result.merged());
		assertTrue(result.conflicts().isEmpty());
	}

	@Test
	void bothChangedEquallyIsNoConflict() {
		FieldMerge.Result result = merge("{\"lastName\":\"A\"}", "{\"lastName\":\"B\"}", "{\"lastName\":\"B\"}");

		assertEquals(json("{\"lastName\":\"B\"}"), result.merged());
		assertTrue(result.conflicts().isEmpty());
	}

	@Test
	void bothChangedDifferentlyTakesTheirsAndReportsGroup() {
		FieldMerge.Result result = merge("{\"lastName\":\"A\",\"comment\":\"x\"}", "{\"lastName\":\"B\",\"comment\":\"y\"}",
				"{\"lastName\":\"C\",\"comment\":\"x\"}");

		assertEquals(json("{\"lastName\":\"C\",\"comment\":\"y\"}"), result.merged());
		assertEquals(1, result.conflicts().size());
		FieldConflict conflict = result.conflicts().get(0);
		assertEquals("customer", conflict.group());
		assertEquals(json("{\"lastName\":\"B\"}"), conflict.mine());
		assertEquals(json("{\"lastName\":\"C\"}"), conflict.theirs());
	}

	@Test
	void groupIsNotMixed() {
		// A ändert den Nachnamen, B den Vornamen: Die Gruppe "customer" ist strittig, das Ergebnis ist theirs vollständig
		FieldMerge.Result result = merge("{\"lastName\":\"Alt\",\"firstName\":\"Anna\",\"email\":\"a@x\"}",
				"{\"lastName\":\"Neu\",\"firstName\":\"Anna\",\"email\":\"a@x\"}",
				"{\"lastName\":\"Alt\",\"firstName\":\"Berta\",\"email\":\"a@x\"}");

		assertEquals(json("{\"lastName\":\"Alt\",\"firstName\":\"Berta\",\"email\":\"a@x\"}"), result.merged());
		assertEquals(1, result.conflicts().size());
		FieldConflict conflict = result.conflicts().get(0);
		assertEquals("customer", conflict.group());
		assertEquals(json("{\"lastName\":\"Neu\",\"firstName\":\"Anna\",\"email\":\"a@x\"}"), conflict.mine());
		assertEquals(json("{\"lastName\":\"Alt\",\"firstName\":\"Berta\",\"email\":\"a@x\"}"), conflict.theirs());
	}

	@Test
	void unknownFieldIsItsOwnGroup() {
		// "nickname" kennt keine Gruppe; "lastName" ändert nur die eigene Seite: beide Änderungen bleiben
		FieldMerge.Result both = merge("{\"lastName\":\"A\",\"nickname\":\"n\"}", "{\"lastName\":\"B\",\"nickname\":\"n\"}",
				"{\"lastName\":\"A\",\"nickname\":\"m\"}");
		assertEquals(json("{\"lastName\":\"B\",\"nickname\":\"m\"}"), both.merged());
		assertTrue(both.conflicts().isEmpty());

		FieldMerge.Result disputed = merge("{\"nickname\":\"n\"}", "{\"nickname\":\"m\"}", "{\"nickname\":\"o\"}");
		assertEquals(json("{\"nickname\":\"o\"}"), disputed.merged());
		assertEquals(1, disputed.conflicts().size());
		assertEquals("nickname", disputed.conflicts().get(0).group());
		assertEquals(json("{\"nickname\":\"m\"}"), disputed.conflicts().get(0).mine());
		assertEquals(json("{\"nickname\":\"o\"}"), disputed.conflicts().get(0).theirs());
	}

	@Test
	void unknownFieldOnlyOnOneSideIsKept() {
		FieldMerge.Result result = merge("{\"lastName\":\"A\"}", "{\"lastName\":\"A\",\"nickname\":\"m\"}",
				"{\"lastName\":\"A\"}");

		assertEquals(json("{\"lastName\":\"A\",\"nickname\":\"m\"}"), result.merged());
		assertTrue(result.conflicts().isEmpty());
	}

	@Test
	void nullBaseCountsAsEmpty() {
		FieldMerge.Result onlyMine = merge(null, "{\"comment\":\"a\"}", "{}");
		assertEquals(json("{\"comment\":\"a\"}"), onlyMine.merged());
		assertTrue(onlyMine.conflicts().isEmpty());

		FieldMerge.Result both = merge(null, "{\"comment\":\"a\"}", "{\"comment\":\"b\"}");
		assertEquals(json("{\"comment\":\"b\"}"), both.merged());
		assertEquals(1, both.conflicts().size());
		assertEquals("comment", both.conflicts().get(0).group());
	}

	@Test
	void missingFieldAndNullAreTheSame() {
		FieldMerge.Result result = merge("{\"comment\":null}", "{}", "{\"comment\":\"b\"}");

		// Meine hat gegenüber der Basis nichts geändert
		assertEquals(json("{\"comment\":\"b\"}"), result.merged());
		assertTrue(result.conflicts().isEmpty());
	}

	@Test
	void fieldRemovedByTheChosenSideIsRemoved() {
		FieldMerge.Result result = merge("{\"comment\":\"x\",\"lastName\":\"A\"}", "{\"lastName\":\"A\"}",
				"{\"comment\":\"x\",\"lastName\":\"A\"}");

		assertEquals(json("{\"lastName\":\"A\"}"), result.merged());
	}

	@Test
	void inputsStayUnchanged() {
		ObjectNode base = json("{\"lastName\":\"A\"}");
		ObjectNode mine = json("{\"lastName\":\"B\"}");
		ObjectNode theirs = json("{\"lastName\":\"C\"}");

		FieldMerge.Result result = FieldMerge.merge(base, mine, theirs, FieldGroups.booking());
		result.merged().put("lastName", "X");

		assertEquals(json("{\"lastName\":\"A\"}"), base);
		assertEquals(json("{\"lastName\":\"B\"}"), mine);
		assertEquals(json("{\"lastName\":\"C\"}"), theirs);
	}

	private static Version version(int counter, String payload) {
		return new Version(1, VersionId.create(1_800_000_000_000L + counter, "abcdefgh", counter), List.of(), "abcdefgh",
				"Kasse", "Anna", Instant.EPOCH, "save", false, json(payload));
	}

	@Test
	void introducedByIsTheFirstVersionOfAnUnbrokenRun() {
		Version first = version(1, "{\"v\":1}");
		Version second = version(2, "{\"v\":2}");
		Version third = version(3, "{\"v\":2}");

		assertSame(second, FieldMerge.introducedBy(List.of(first, second, third), v -> v.payload().path("v").asInt() == 2));
	}

	@Test
	void introducedByStartsTheLastUnbrokenRun() {
		// V -> W -> V: Der Wert wurde zuletzt von der dritten Version wieder gesetzt, nicht von der ersten
		Version first = version(1, "{\"v\":1}");
		Version second = version(2, "{\"v\":2}");
		Version third = version(3, "{\"v\":1}");
		Version fourth = version(4, "{\"v\":1}");

		assertSame(third, FieldMerge.introducedBy(List.of(first, second, third, fourth), v -> v.payload().path("v").asInt() == 1));
		assertSame(third, FieldMerge.introducedBy(List.of(first, second, third), v -> v.payload().path("v").asInt() == 1));
	}

	@Test
	void introducedByConflictNamesTheStartOfTheMostRecentRun() {
		FieldMerge.Result result = merge("{\"lastName\":\"Base\",\"comment\":\"b\"}",
				"{\"lastName\":\"Mine\",\"comment\":\"M\"}", "{\"lastName\":\"Theirs\",\"comment\":\"T\"}");
		assertEquals(2, result.conflicts().size());
		// "customer" gilt seit der ersten Version, "comment" erst seit der zweiten: Die jüngere Serie zählt
		Version first = version(1, "{\"lastName\":\"Theirs\",\"comment\":\"b\"}");
		Version second = version(2, "{\"lastName\":\"Theirs\",\"comment\":\"T\"}");

		assertSame(second, FieldMerge.introducedByConflict(List.of(first, second), FieldGroups.booking(), result.conflicts(),
				second.payload()));
	}

	@Test
	void unknownFieldNamedLikeAGroupDoesNotJoinTheGroup() {
		// "payment" ist der Name einer Gruppe (paymentStatus, paymentDate), aber hier ein unbekanntes Feld
		FieldMerge.Result both = merge("{\"paymentStatus\":\"NONE\",\"payment\":\"a\"}",
				"{\"paymentStatus\":\"CASH\",\"payment\":\"a\"}", "{\"paymentStatus\":\"NONE\",\"payment\":\"b\"}");
		assertEquals(json("{\"paymentStatus\":\"CASH\",\"payment\":\"b\"}"), both.merged());
		assertTrue(both.conflicts().isEmpty());

		FieldMerge.Result disputed = merge("{\"paymentStatus\":\"NONE\",\"payment\":\"a\"}",
				"{\"paymentStatus\":\"CASH\",\"payment\":\"c\"}", "{\"paymentStatus\":\"NONE\",\"payment\":\"b\"}");
		assertEquals(json("{\"paymentStatus\":\"CASH\",\"payment\":\"b\"}"), disputed.merged());
		assertEquals(1, disputed.conflicts().size());
		assertEquals(json("{\"payment\":\"c\"}"), disputed.conflicts().get(0).mine());
		assertEquals(json("{\"payment\":\"b\"}"), disputed.conflicts().get(0).theirs());
		assertFalse(FieldGroups.booking().containsKey(disputed.conflicts().get(0).group()));

		// die Herkunft des strittigen unbekannten Felds wird gefunden
		Version first = version(1, "{\"paymentStatus\":\"NONE\",\"payment\":\"b\"}");
		Version second = version(2, "{\"paymentStatus\":\"CASH\",\"payment\":\"b\"}");
		assertSame(first, FieldMerge.introducedByConflict(List.of(first, second), FieldGroups.booking(), disputed.conflicts(),
				second.payload()));
	}

	// Zahlungen je Kennung (KARV-199), je Zeile der Tabelle im Spec ein Test -->

	/** Eine Barzahlung ohne Datum. */
	private static String pay(String id, int amount) {
		return "{\"id\":\"" + id + "\",\"method\":\"CASH\",\"amount\":" + amount + "}";
	}

	private static String pay(String id, int amount, String date) {
		return "{\"id\":\"" + id + "\",\"method\":\"CASH\",\"amount\":" + amount + ",\"date\":\"" + date + "\"}";
	}

	/** Die Buchung b mit diesen Zahlungen; ohne Zahlung fehlt die Liste. */
	private static String paid(String... payments) {
		return payments.length == 0 ? "{\"id\":\"b\"}"
				: "{\"id\":\"b\",\"payments\":[" + String.join(",", payments) + "]}";
	}

	/** Prüft das Ergebnis ohne Konflikt, und dass es mit vertauschten Seiten dasselbe ist. */
	private static void assertMerged(String expected, String base, String mine, String theirs) {
		FieldMerge.Result result = merge(base, mine, theirs);
		assertEquals(json(expected), result.merged());
		assertEquals(List.of(), result.conflicts());
		assertEquals(result, merge(base, theirs, mine), "mit vertauschten Seiten");
	}

	/** Prüft das Ergebnis mit genau einem Konflikt der Zahlung {@code id}. */
	private static void assertDisputed(String expected, String id, String mySlice, String theirSlice,
			FieldMerge.Result result) {
		assertEquals(json(expected), result.merged());
		assertEquals(List.of(new FieldConflict("payment:" + id, json(mySlice), json(theirSlice))), result.conflicts());
	}

	@Test
	void paymentNewOnlyMine() {
		assertMerged(paid(pay("v1", 1), pay("m", 2)), paid(pay("v1", 1)), paid(pay("v1", 1), pay("m", 2)),
				paid(pay("v1", 1)));
		// neben einer Änderung von Deren an einer anderen Zahlung, also nicht schon über die ganze Liste entschieden
		assertMerged(paid(pay("v1", 9), pay("m", 2)), paid(pay("v1", 1)), paid(pay("v1", 1), pay("m", 2)),
				paid(pay("v1", 9)));
	}

	@Test
	void paymentNewOnlyTheirs() {
		assertMerged(paid(pay("v1", 9), pay("t", 2)), paid(pay("v1", 1)), paid(pay("v1", 9)),
				paid(pay("v1", 1), pay("t", 2)));
	}

	@Test
	void paymentNewOnBothSidesEqual() {
		assertMerged(paid(pay("v1", 9), pay("n", 2)), paid(pay("v1", 1)), paid(pay("v1", 1), pay("n", 2)),
				paid(pay("v1", 9), pay("n", 2)));
	}

	@Test
	void paymentNewOnBothSidesDifferent() {
		assertDisputed(paid(pay("n", 3)), "n", "{\"payments\":[" + pay("n", 2) + "]}", "{\"payments\":[" + pay("n", 3) + "]}",
				merge(paid(), paid(pay("n", 2)), paid(pay("n", 3))));
	}

	@Test
	void paymentUnchanged() {
		assertMerged(paid(pay("v1", 1), pay("m", 2), pay("t", 3)), paid(pay("v1", 1)), paid(pay("v1", 1), pay("m", 2)),
				paid(pay("v1", 1), pay("t", 3)));
	}

	@Test
	void paymentChangedOnlyMine() {
		assertMerged(paid(pay("v1", 5), pay("t", 3)), paid(pay("v1", 1)), paid(pay("v1", 5)),
				paid(pay("v1", 1), pay("t", 3)));
	}

	@Test
	void paymentChangedOnlyTheirs() {
		assertMerged(paid(pay("v1", 5), pay("m", 3)), paid(pay("v1", 1)), paid(pay("v1", 1), pay("m", 3)),
				paid(pay("v1", 5)));
	}

	@Test
	void paymentChangedOnBothSidesEqual() {
		assertMerged(paid(pay("v1", 5), pay("m", 2), pay("t", 3)), paid(pay("v1", 1)), paid(pay("v1", 5), pay("m", 2)),
				paid(pay("v1", 5), pay("t", 3)));
	}

	@Test
	void paymentChangedOnBothSidesDifferent() {
		assertDisputed(paid(pay("v1", 6)), "v1", "{\"payments\":[" + pay("v1", 5) + "]}",
				"{\"payments\":[" + pay("v1", 6) + "]}", merge(paid(pay("v1", 1)), paid(pay("v1", 5)), paid(pay("v1", 6))));
	}

	@Test
	void paymentRemovedOnlyMine() {
		assertMerged(paid(pay("t", 3)), paid(pay("v1", 1)), paid(), paid(pay("v1", 1), pay("t", 3)));
	}

	@Test
	void paymentRemovedOnlyTheirs() {
		assertMerged(paid(pay("m", 3)), paid(pay("v1", 1)), paid(pay("v1", 1), pay("m", 3)), paid());
	}

	@Test
	void paymentRemovedOnBothSides() {
		String base = paid(pay("v1", 1));
		String removedAndAdded = paid(pay("m", 3));
		String removed = paid();
		assertMerged(paid(pay("m", 3)), base, removedAndAdded, removed);
	}

	/** Jede Seite entfernt eine andere Zahlung: Es bleibt keine, und das Feld fehlt. */
	@Test
	void eachSideRemovesAnotherPayment() {
		String base = paid(pay("v1", 1), pay("w", 2));
		String withoutW = paid(pay("v1", 1));
		String withoutV1 = paid(pay("w", 2));
		assertMerged(paid(), base, withoutW, withoutV1);
	}

	@Test
	void paymentRemovedMineChangedTheirs() {
		assertDisputed(paid(pay("v1", 5)), "v1", "{\"payments\":[]}", "{\"payments\":[" + pay("v1", 5) + "]}",
				merge(paid(pay("v1", 1)), paid(), paid(pay("v1", 5))));
	}

	@Test
	void paymentChangedMineRemovedTheirs() {
		assertDisputed(paid(), "v1", "{\"payments\":[" + pay("v1", 5) + "]}", "{\"payments\":[]}",
				merge(paid(pay("v1", 1)), paid(pay("v1", 5)), paid()));
	}

	@Test
	void missingAndNullEqualInsideEntry() {
		String withNull = "{\"id\":\"v1\",\"method\":\"CASH\",\"amount\":1,\"date\":null}";

		// Meine hat v1 nicht geändert, nur m ergänzt; Deren ändert den Betrag
		FieldMerge.Result result = merge(paid(pay("v1", 1)), paid(withNull, pay("m", 2)), paid(pay("v1", 5)));

		assertEquals(json(paid(pay("v1", 5), pay("m", 2))), result.merged());
		assertEquals(List.of(), result.conflicts());
	}

	/** Ein unbekanntes Feld gehört zur Zahlung: Es zählt als Änderung und bleibt erhalten. */
	@Test
	void unknownFieldInsideEntryIsAChange() {
		String withRegister = "{\"id\":\"v1\",\"method\":\"CASH\",\"amount\":1,\"cashRegisterId\":\"k\"}";

		assertMerged(paid(withRegister, pay("t", 2)), paid(pay("v1", 1)), paid(withRegister),
				paid(pay("v1", 1), pay("t", 2)));
	}

	/** Wie {@link #paid}, für die Buchung {@code id}. */
	private static String booking(String id, String... payments) {
		return paid(payments).replaceFirst("\"id\":\"b\"", "\"id\":\"" + id + "\"");
	}

	/** Prüft, dass die Zahlungen als Ganzes strittig sind und mit ihrer Buchung die von {@code winner} gelten. */
	private static void assertWholeListDisputed(String winner, String base, String mine, String theirs) {
		FieldMerge.Result result = merge(base, mine, theirs);
		assertEquals(json(winner), result.merged());
		FieldConflict payment = result.conflicts().stream().filter(conflict -> conflict.group().startsWith("payment"))
				.findFirst().orElseThrow();
		assertEquals("payment", payment.group());
		assertEquals(json(mine).get("payments"), payment.mine().get("payments"));
		assertEquals(json(theirs).get("payments"), payment.theirs().get("payments"));
	}

	/** Prüft, dass an den Zahlungen nichts strittig ist und mit ihrer Buchung die von {@code winner} gelten. */
	private static void assertPayments(String winner, String base, String mine, String theirs) {
		FieldMerge.Result result = merge(base, mine, theirs);
		assertEquals(json(winner).get("id"), result.merged().get("id"));
		assertEquals(json(winner).get("payments"), result.merged().get("payments"));
		assertTrue(result.conflicts().stream().noneMatch(conflict -> conflict.group().startsWith("payment")),
				result.conflicts().toString());
	}

	/**
	 * Die Basis ist eine andere Buchung mit der gleichen Zahlung v1: Sie sagt über die Zahlungen beider Seiten nichts, jede
	 * ist neu. Sonst gälte die eigene Zahlung als unverändert und fiele ohne Vermerk weg.
	 */
	@Test
	void baseOfAnotherBookingCountsAsWithoutPayments() {
		String base = booking("x", pay("v1", 1));

		assertMerged(paid(pay("v1", 1)), base, paid(pay("v1", 1)), paid());
		assertMerged(paid(pay("t", 2), pay("v1", 1)), base, paid(pay("v1", 1)), paid(pay("t", 2)));
		assertMerged(paid(pay("v1", 1)), base, paid(pay("v1", 1)), paid(pay("v1", 1)));
		assertMerged(paid(), base, paid(), paid());
	}

	/** Auch gegen eine fremde Basis ist nur die Zahlung strittig, die beide Seiten verschieden tragen. */
	@Test
	void differentFirstPaymentsAgainstAnotherBookingConflictAlone() {
		String mySlice = "{\"payments\":[" + pay("v1", 1) + "]}";
		String theirSlice = "{\"payments\":[" + pay("v1", 3) + "]}";
		for (String base : List.of(booking("x", pay("v1", 1)), booking("x", pay("v1", 3)), booking("x", pay("v1", 9)))) {
			assertDisputed(paid(pay("m", 2), pay("v1", 3)), "v1", mySlice, theirSlice,
					merge(base, paid(pay("v1", 1), pay("m", 2)), paid(pay("v1", 3))));
			assertDisputed(paid(pay("m", 2), pay("v1", 1)), "v1", theirSlice, mySlice,
					merge(base, paid(pay("v1", 3)), paid(pay("v1", 1), pay("m", 2))));
		}
	}

	/**
	 * "Meine" und "Deren" sind verschiedene Buchungen: Die Liste geht mit der Buchung, die gilt, nie gemischt. Strittig ist
	 * sie als Ganzes, wenn an der anderen Buchung eine Änderung verloren geht; gleiche Kennungen sagen dazu nichts.
	 */
	@Test
	void differentBookingIdsCompareWholeList() {
		String base = booking("y", pay("v1", 1));
		String sold = booking("b", pay("v1", 1));

		// die weichende Seite hat die Zahlungen der Buchung der Basis geändert: ergänzt, geändert, entfernt
		for (String changed : List.of(booking("y", pay("v1", 1), pay("t", 2)), booking("y", pay("v1", 2)), booking("y"))) {
			assertWholeListDisputed(sold, base, sold, changed);
			assertWholeListDisputed(sold, base, changed, sold);
		}
		// die weichende Seite ist eine neue Buchung mit Zahlungen
		assertWholeListDisputed(base, null, sold, base);
		assertWholeListDisputed(booking("c", pay("v1", 3)), base, booking("b", pay("v1", 1), pay("m", 2)),
				booking("c", pay("v1", 3)));
		assertWholeListDisputed(booking("c"), base, sold, booking("c"));
	}

	/** Eine Zahlung, die nur an der weichenden Buchung steht, kommt nicht an die geltende ohne Zahlungen. */
	@Test
	void paymentsNeverMoveToAnotherBooking() {
		assertWholeListDisputed(paid(), booking("x"), booking("x", pay("y", 1)), paid());
		assertWholeListDisputed(paid(), booking("x"), paid(), booking("x", pay("y", 1)));
	}

	/** Eine Seite, die die Buchung der Basis unverändert trägt, hat die Zahlungen nicht geändert, wie bei jeder Gruppe. */
	@Test
	void unchangedBookingOfTheBaseYieldsToTheOtherBooking() {
		String base = booking("y", pay("v1", 1));
		String other = booking("b", pay("v1", 1), pay("m", 2));

		assertPayments(other, base, other, base);
		assertPayments(other, base, base, other);
		assertPayments(booking("b"), base, booking("b"), base);
		assertPayments(booking("b"), base, base, booking("b"));
	}

	/** Eine weichende Buchung ohne Zahlungen verliert keine; eine leere Liste zählt wie eine fehlende. */
	@Test
	void emptyListsAreEqualAcrossBookings() {
		String empty = "{\"id\":\"c\",\"payments\":[]}";

		assertMerged(paid(pay("t", 2)), booking("x"), paid(), paid(pay("t", 2)));
		assertPayments(booking("y"), booking("x"), paid(), booking("y"));
		assertPayments(booking("y", pay("t", 2)), booking("x"), empty, booking("y", pay("t", 2)));
		assertPayments(booking("y", pay("m", 2)), empty, booking("y", pay("m", 2)), booking("c"));
	}

	/** Ohne lesbare Kennung lässt sich nicht sagen, wessen Zahlungen es sind: strittig, "Deren" gilt, auch bei gleichen. */
	@Test
	void paymentsWithoutAReadableIdStayDisputed() {
		String nameless = "{\"payments\":[" + pay("v1", 1) + "]}";

		assertWholeListDisputed(nameless, null, nameless, nameless);
		assertPayments("{}", paid(pay("v1", 1)), paid(pay("v1", 1)), "{}");
	}

	/** In Inhalten, die keine Buchung sind, ist ein Feld {@code payments} ein unbekanntes Feld wie jedes andere. */
	@Test
	void paymentsOutsideABookingAreAnOrdinaryUnknownField() {
		ObjectNode one = json("{\"payments\":[" + pay("v1", 1) + "]}");
		ObjectNode two = json("{\"payments\":[" + pay("v1", 2) + "]}");

		assertEquals(new FieldMerge.Result(one, List.of()), FieldMerge.merge(one, one, one, FieldGroups.cashRegister()));
		assertEquals(new FieldMerge.Result(two, List.of()), FieldMerge.merge(one, two, one, FieldGroups.cashRegister()));
		assertEquals(new FieldMerge.Result(two, List.of()), FieldMerge.merge(one, one, two, FieldGroups.cashRegister()));
	}

	/** Ohne Basis sind alle Zahlungen beider Seiten neu. */
	@Test
	void missingBaseKeepsPaymentsOfBothSides() {
		assertMerged(paid(pay("m", 1), pay("t", 2)), null, paid(pay("m", 1)), paid(pay("t", 2)));
	}

	/**
	 * Eine Liste mit doppelter Kennung lässt sich nicht je Eintrag vergleichen: Sie bleibt ganz, damit keine Zahlung still
	 * wegfällt und die Inhaltsprüfung sie weiter sperrt.
	 */
	@Test
	void malformedListIsNeverSplit() {
		String doubled = paid(pay("d", 1), pay("d", 2));

		FieldMerge.Result kept = merge(paid(), paid(pay("m", 1)), doubled);
		assertEquals(json(doubled), kept.merged());
		assertEquals(List.of("payment"), kept.conflicts().stream().map(FieldConflict::group).toList());

		String noList = "{\"id\":\"b\",\"payments\":\"x\"}";
		assertEquals(json(noList), merge(paid(), paid(pay("m", 1)), noList).merged());
	}

	/** Erst die Zahlungen der Basis in ihrer Reihenfolge, dann die neuen nach Datum (ohne zuletzt), dann nach Kennung. */
	@Test
	void newPaymentsGetSameOrderFromBothSides() {
		String base = paid(pay("z", 1, "2027-01-01"), pay("y", 1));
		String mine = paid(pay("z", 1, "2027-01-01"), pay("y", 1), pay("a", 1), pay("d", 1, "2026-12-20"),
				pay("c", 1, "2026-12-14"));
		String theirs = paid(pay("z", 1, "2027-01-01"), pay("y", 1), pay("b", 1, "2026-12-14"), pay("e", 1, "2026-01-01"),
				pay("0", 1));

		assertMerged(paid(pay("z", 1, "2027-01-01"), pay("y", 1), pay("e", 1, "2026-01-01"), pay("b", 1, "2026-12-14"),
				pay("c", 1, "2026-12-14"), pay("d", 1, "2026-12-20"), pay("0", 1), pay("a", 1)), base, mine, theirs);
	}

	@Test
	void conflictPerPaymentHasEntrySlices() {
		FieldMerge.Result result = merge(paid(pay("v1", 1), pay("w", 1), pay("u", 1)),
				paid(pay("v1", 2), pay("w", 2), pay("u", 1), pay("m", 7)), paid(pay("v1", 3), pay("u", 1), pay("t", 8)));

		assertEquals(json(paid(pay("v1", 3), pay("u", 1), pay("m", 7), pay("t", 8))), result.merged());
		assertEquals(List.of(
				new FieldConflict("payment:v1", json("{\"payments\":[" + pay("v1", 2) + "]}"),
						json("{\"payments\":[" + pay("v1", 3) + "]}")),
				new FieldConflict("payment:w", json("{\"payments\":[" + pay("w", 2) + "]}"), json("{\"payments\":[]}"))),
				result.conflicts());
	}

	/** Eine strittige Zahlung: Es zählt, wer diese Zahlung gesetzt hat, gleich was danach an anderen geschah. */
	@Test
	void introducedByConflictLooksAtThatPaymentOnly() {
		FieldMerge.Result changed = merge(paid(pay("v1", 1)), paid(pay("v1", 2)), paid(pay("v1", 3), pay("t", 8)));
		Version other = version(1, paid(pay("v1", 1), pay("t", 8)));
		// dieselbe Zahlung im Format von v1.1: verglichen wird auf umgewandelten Ständen
		Version set = version(2, "{\"id\":\"b\",\"paymentStatus\":\"CASH\",\"paidAmount\":3,\"paymentDate\":null}");
		Version later = version(3, paid(pay("v1", 3), pay("t", 8)));
		assertSame(set, FieldMerge.introducedByConflict(List.of(other, set, later), FieldGroups.booking(), changed.conflicts(),
				later.payload()));

		FieldMerge.Result removed = merge(paid(pay("v1", 1)), paid(pay("v1", 2)), paid(pay("t", 8)));
		Version kept = version(4, paid(pay("v1", 1)));
		Version without = version(5, paid());
		Version added = version(6, paid(pay("t", 8)));
		assertSame(without, FieldMerge.introducedByConflict(List.of(kept, without, added), FieldGroups.booking(),
				removed.conflicts(), added.payload()));
	}

	/** Die gleiche Zahlung v1 an einer anderen Buchung der Kette hat den Wert von "Deren" nicht gesetzt, auch kein Fehlen. */
	@Test
	void introducedByConflictSkipsOtherBookings() {
		FieldMerge.Result changed = merge(paid(pay("v1", 1)), paid(pay("v1", 2)), paid(pay("v1", 3)));
		Version otherBooking = version(1, booking("x", pay("v1", 3)));
		Version theirs = version(2, paid(pay("v1", 3)));
		assertSame(theirs, FieldMerge.introducedByConflict(List.of(otherBooking, theirs), FieldGroups.booking(),
				changed.conflicts(), theirs.payload()));

		FieldMerge.Result removed = merge(paid(pay("v1", 1)), paid(pay("v1", 2)), paid());
		Version otherWithout = version(3, booking("x"));
		Version without = version(4, paid());
		assertSame(without, FieldMerge.introducedByConflict(List.of(otherWithout, without), FieldGroups.booking(),
				removed.conflicts(), without.payload()));

		// ebenso, wenn die ganze Liste strittig ist
		FieldMerge.Result whole = merge(null, booking("y", pay("v1", 1)), paid(pay("v1", 3)));
		List<FieldConflict> payment = whole.conflicts().stream().filter(conflict -> conflict.group().equals("payment")).toList();
		assertEquals(1, payment.size());
		assertSame(theirs, FieldMerge.introducedByConflict(List.of(otherBooking, theirs), FieldGroups.booking(), payment,
				theirs.payload()));
	}

	// <-- Zahlungen je Kennung

	@Test
	void introducedByWithoutMatchIsNull() {
		assertNull(FieldMerge.introducedBy(List.of(version(1, "{}")), v -> false));
		assertNull(FieldMerge.introducedBy(List.of(), v -> true));
	}
}
