package de.eltviller_carneval_verein.karten.repository;

import static de.eltviller_carneval_verein.karten.model.Requires.CASH_REGISTERS;
import static de.eltviller_carneval_verein.karten.model.Requires.PAYMENTS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import de.eltviller_carneval_verein.karten.model.Booking;
import de.eltviller_carneval_verein.karten.model.Event;
import de.eltviller_carneval_verein.karten.model.Presentation;
import de.eltviller_carneval_verein.karten.model.Requires;
import de.eltviller_carneval_verein.karten.repository.UnitMapper.UnitPayload;
import de.eltviller_carneval_verein.karten.store.Change;
import de.eltviller_carneval_verein.karten.store.UnitKey;
import de.eltviller_carneval_verein.karten.store.UnitSnapshot;
import de.eltviller_carneval_verein.karten.store.UnitState.Status;
import de.eltviller_carneval_verein.karten.store.VersionId;

/** Die Merkmale {@code cashRegisters} und {@code payments} am Event-Kopf ({@link HeadRequires}) auf JSON, ohne Versionsspeicher. */
class HeadRequiresTest {

	private static final ObjectMapper MAPPER = JsonMapperFactory.createCompact();

	private static final UnitKey HEAD = UnitKey.event("e1");
	private static final UnitKey FRIDAY = UnitKey.presentation("e1", "p1");
	private static final UnitKey CASH = UnitKey.cashRegister("e1", "_kasse");
	private static final UnitKey OTHER_CASH = UnitKey.cashRegister("e1", "_andere");

	private static final VersionId HEAD_V1 = VersionId.create(1_800_000_000_000L, "abcdefgh", 1);
	private static final VersionId FRIDAY_V1 = VersionId.create(1_800_000_000_000L, "abcdefgh", 2);
	private static final VersionId CASH_V1 = VersionId.create(1_800_000_000_000L, "abcdefgh", 3);

	private static ObjectNode json(String text) {
		try {
			return (ObjectNode) MAPPER.readTree(text);
		} catch (IOException e) {
			throw new IllegalArgumentException(e);
		}
	}

	private static ObjectNode headPayload() {
		return json("{\"id\":\"e1\",\"name\":\"Prunksitzung\",\"archived\":false}");
	}

	private static UnitSnapshot live(UnitKey unit, VersionId version, ObjectNode payload) {
		return new UnitSnapshot(unit, version, Status.OK, false, payload, false);
	}

	private static Map<UnitKey, UnitSnapshot> states(UnitSnapshot... snapshots) {
		Map<UnitKey, UnitSnapshot> states = new HashMap<>();
		for (UnitSnapshot snapshot : snapshots) {
			states.put(snapshot.unit(), snapshot);
		}
		return states;
	}

	private static List<UnitKey> units(List<Change> changes) {
		return changes.stream().map(Change::unit).toList();
	}

	/** Der Kopf mit genau diesen Merkmalen in {@code requires}. */
	private static ObjectNode headWith(String... features) {
		ObjectNode head = headPayload();
		for (String feature : features) {
			head = Requires.with(head, feature, true);
		}
		return head;
	}

	private static String requiresOf(Change change) {
		return change.payload().path("requires").toString();
	}

	@Test
	void carriesOnlyTheFeature() {
		assertFalse(HeadRequires.carries(json("{}"), CASH_REGISTERS));
		assertFalse(HeadRequires.carries(json("{\"requires\":null}"), CASH_REGISTERS));
		assertFalse(HeadRequires.carries(json("{\"requires\":[]}"), CASH_REGISTERS));
		assertFalse(HeadRequires.carries(json("{\"requires\":\"cashRegisters\"}"), CASH_REGISTERS));
		assertFalse(HeadRequires.carries(null, CASH_REGISTERS));
		assertTrue(HeadRequires.carries(json("{\"requires\":[\"cashRegisters\"]}"), CASH_REGISTERS));
		assertTrue(HeadRequires.carries(json("{\"requires\":[\"x-unbekannt\",\"cashRegisters\"]}"), CASH_REGISTERS));
		assertFalse(HeadRequires.carries(json("{\"requires\":[\"payments\"]}"), CASH_REGISTERS));
		assertTrue(HeadRequires.carries(json("{\"requires\":[\"payments\"]}"), PAYMENTS));
	}

	@Test
	void withSetsOrRemovesTheFeatureOnACopy() {
		ObjectNode head = headPayload();

		ObjectNode required = Requires.with(head, CASH_REGISTERS, true);
		ObjectNode free = Requires.with(json("{\"id\":\"e1\",\"requires\":[\"cashRegisters\"]}"), CASH_REGISTERS, false);

		assertEquals("[\"cashRegisters\"]", required.get("requires").toString());
		assertEquals(headPayload(), head, "die Eingabe bleibt unverändert");
		assertEquals(json("{\"id\":\"e1\"}"), free, "ohne Merkmal fehlt das Feld");
	}

	/** Kennt der Versionsspeicher eine lebende Kasse, schreibt das Speichern den Kopf mit dem Merkmal mit, vor allem anderen. */
	@Test
	void liveCashInStoreWritesHeadFirstOnItsKnownVersion() {
		Map<UnitKey, UnitSnapshot> baseline = states(live(HEAD, HEAD_V1, headPayload()),
				live(FRIDAY, FRIDAY_V1, json("{\"id\":\"p1\"}")));
		Change friday = new Change(FRIDAY, List.of(FRIDAY_V1), json("{\"id\":\"p1\",\"name\":\"Freitag\"}"), false);

		List<Change> adjusted = HeadRequires.adjust("e1", List.of(friday), baseline, headPayload(),
				states(live(CASH, CASH_V1, json("{\"id\":\"_kasse\"}"))));

		assertEquals(List.of(HEAD, FRIDAY), units(adjusted));
		assertEquals(List.of(HEAD_V1), adjusted.get(0).parents());
		assertEquals(headWith(CASH_REGISTERS, PAYMENTS), adjusted.get(0).payload(), "der Vorgang schreibt auch, also payments");
	}

	/** Ein gesperrter oder wartender Kopf wird nicht mitgeschrieben; der übrige Speichervorgang bleibt, wie er ist. */
	@Test
	void lockedOrWaitingHeadIsNotWrittenAlong() {
		for (Status status : List.of(Status.LOCKED_DAMAGED, Status.LOCKED_FORMAT, Status.WAITING)) {
			Map<UnitKey, UnitSnapshot> baseline = states(
					new UnitSnapshot(HEAD, HEAD_V1, status, false, headPayload(), false));
			Change cash = new Change(CASH, List.of(), json("{\"id\":\"_kasse\"}"), false);

			List<Change> adjusted = HeadRequires.adjust("e1", List.of(cash), baseline, headPayload(), Map.of());

			assertEquals(List.of(CASH), units(adjusted), status.name());
		}
	}

	/**
	 * Beim Wiederbeleben stehen die Kassen vor den vorangestellten Löschungen, der Kopf mit dem Merkmal wie bisher danach:
	 * Bis er lebt, ist alles darunter unsichtbar.
	 */
	@Test
	void revivedHeadStandsAfterCashAndCleanup() {
		Map<UnitKey, UnitSnapshot> baseline = states(new UnitSnapshot(HEAD, HEAD_V1, Status.OK, true, null, false),
				live(FRIDAY, FRIDAY_V1, json("{\"id\":\"p1\"}")), live(CASH, CASH_V1, json("{\"id\":\"_kasse\"}")));
		Change cleanup = UnitMapper.deletion(baseline.get(FRIDAY));
		Change head = new Change(HEAD, List.of(HEAD_V1), headPayload(), false);
		Change cash = new Change(CASH, List.of(CASH_V1), json("{\"id\":\"_kasse\",\"actualCashAmount\":500}"), false);

		List<Change> adjusted = HeadRequires.adjust("e1", List.of(cleanup, head, cash), baseline, headPayload(),
				states(baseline.get(CASH)));

		assertEquals(List.of(CASH, FRIDAY, HEAD), units(adjusted));
		assertTrue(HeadRequires.carries(adjusted.get(2).payload(), CASH_REGISTERS));
		assertTrue(HeadRequires.carries(adjusted.get(2).payload(), PAYMENTS));
	}

	/**
	 * Verliert der Kopf das Merkmal der Kassen, behält er {@code payments} (der Vorgang schreibt die Löschung): Er trägt danach
	 * ein Merkmal und steht deshalb vor der Löschung, nicht dahinter.
	 */
	@Test
	void headFirstWhenLosingCashButKeepingPayments() {
		Map<UnitKey, UnitSnapshot> baseline = states(live(HEAD, HEAD_V1, headWith(CASH_REGISTERS, PAYMENTS)),
				live(CASH, CASH_V1, json("{\"id\":\"_kasse\"}")));
		Change deletion = UnitMapper.deletion(baseline.get(CASH));

		List<Change> adjusted = HeadRequires.adjust("e1", List.of(deletion), baseline, headPayload(), states(baseline.get(CASH)));

		assertEquals(List.of(HEAD, CASH), units(adjusted));
		assertEquals("[\"payments\"]", requiresOf(adjusted.get(0)));
		assertEquals(List.of(HEAD_V1), adjusted.get(0).parents());
	}

	/** Bleibt nach der Löschung eine lebende Kasse im Versionsspeicher (etwa eine gesperrte), behält der Kopf das Merkmal. */
	@Test
	void deletionBesideAnotherLiveCashKeepsTheFeature() {
		ObjectNode stored = headWith(CASH_REGISTERS, PAYMENTS);
		Map<UnitKey, UnitSnapshot> baseline = states(live(HEAD, HEAD_V1, stored),
				live(CASH, CASH_V1, json("{\"id\":\"_kasse\"}")));
		Change deletion = UnitMapper.deletion(baseline.get(CASH));
		UnitSnapshot locked = new UnitSnapshot(OTHER_CASH, null, Status.LOCKED_DAMAGED, false, null, false);

		List<Change> adjusted = HeadRequires.adjust("e1", List.of(deletion), baseline, headPayload(),
				states(baseline.get(CASH), locked));

		assertEquals(List.of(CASH), units(adjusted));
	}

	/** Ein Kopf, den das Speichern ohnehin schreibt, bekommt das abgeleitete Merkmal. */
	@Test
	void changedHeadGetsTheDerivedFeature() {
		ObjectNode stored = Requires.with(headPayload(), CASH_REGISTERS, true);
		Map<UnitKey, UnitSnapshot> baseline = states(live(HEAD, HEAD_V1, stored));
		ObjectNode renamed = headPayload().put("name", "Kappensitzung");
		Change head = new Change(HEAD, List.of(HEAD_V1), renamed, false);

		List<Change> adjusted = HeadRequires.adjust("e1", List.of(head), baseline, renamed, Map.of());

		assertEquals(List.of(HEAD), units(adjusted));
		assertEquals(Requires.with(Requires.with(renamed, CASH_REGISTERS, true), PAYMENTS, true),
				adjusted.get(0).payload(), "das gespeicherte Merkmal bleibt, payments kommt dazu");
	}

	// payments (KARV-199) -->

	private static final UnitKey BOOKING = UnitKey.booking("e1", "p1", "seat-1");
	private static final VersionId BOOKING_V1 = VersionId.create(1_800_000_000_000L, "abcdefgh", 4);

	/** Schreibt der Vorgang irgendetwas im Event (hier nur eine Buchung), bekommt der Kopf payments und steht vorn. */
	@Test
	void paymentsAddedWhenEventWritesAnything() {
		Map<UnitKey, UnitSnapshot> baseline = states(live(HEAD, HEAD_V1, headPayload()),
				live(BOOKING, BOOKING_V1, json("{\"id\":\"b1\",\"seatId\":\"seat-1\"}")));
		Change booking = new Change(BOOKING, List.of(BOOKING_V1), json("{\"id\":\"b1\",\"seatId\":\"seat-1\",\"lastName\":\"Müller\"}"),
				false);

		List<Change> adjusted = HeadRequires.adjust("e1", List.of(booking), baseline, headPayload(), Map.of());

		assertEquals(List.of(HEAD, BOOKING), units(adjusted));
		assertEquals(List.of(HEAD_V1), adjusted.get(0).parents(), "auf der bekannten Version");
		assertEquals(headWith(PAYMENTS), adjusted.get(0).payload());
		assertEquals(booking, adjusted.get(1), "die Buchung bleibt, wie sie ist");
	}

	/** Auch eine Löschung allein (wie beim Storno) setzt payments am Kopf. */
	@Test
	void paymentsAddedOnDeletionOnly() {
		Map<UnitKey, UnitSnapshot> baseline = states(live(HEAD, HEAD_V1, headPayload()),
				live(BOOKING, BOOKING_V1, json("{\"id\":\"b1\",\"seatId\":\"seat-1\",\"lastName\":\"Müller\"}")));
		Change cancelled = UnitMapper.deletion(baseline.get(BOOKING));

		List<Change> adjusted = HeadRequires.adjust("e1", List.of(cancelled), baseline, headPayload(), Map.of());

		assertEquals(List.of(HEAD, BOOKING), units(adjusted));
		assertEquals("[\"payments\"]", requiresOf(adjusted.get(0)));
		assertTrue(adjusted.get(1).deleted());
	}

	/** Ohne Änderung im Event wird der Kopf allein wegen payments nicht geschrieben. */
	@Test
	void noHeadWriteWithoutChanges() {
		Map<UnitKey, UnitSnapshot> baseline = states(live(HEAD, HEAD_V1, headPayload()));

		assertEquals(List.of(), HeadRequires.adjust("e1", List.of(), baseline, headPayload(), Map.of()));
	}

	/** Ein gespeichertes payments bleibt: ohne Änderung, mit einer Änderung am Kopf und neben einer Kassenregel ohne Kassen. */
	@Test
	void paymentsNeverRemoved() {
		Map<UnitKey, UnitSnapshot> baseline = states(live(HEAD, HEAD_V1, headWith(PAYMENTS)),
				live(BOOKING, BOOKING_V1, json("{\"id\":\"b1\",\"seatId\":\"seat-1\"}")));
		Change booking = new Change(BOOKING, List.of(BOOKING_V1), json("{\"id\":\"b1\",\"seatId\":\"seat-1\",\"lastName\":\"Müller\"}"),
				false);
		ObjectNode renamed = headPayload().put("name", "Kappensitzung");
		Change head = new Change(HEAD, List.of(HEAD_V1), renamed, false);

		assertEquals(List.of(), HeadRequires.adjust("e1", List.of(), baseline, headPayload(), Map.of()));
		assertEquals(List.of(booking), HeadRequires.adjust("e1", List.of(booking), baseline, headPayload(), Map.of()),
				"der Kopf trägt es schon und wird nicht mitgeschrieben");
		List<Change> written = HeadRequires.adjust("e1", List.of(head), baseline, renamed, Map.of());
		assertEquals(List.of(HEAD), units(written));
		assertEquals(Requires.with(renamed, PAYMENTS, true), written.get(0).payload());
	}

	/** Bekommt das Event seine erste Kasse, trägt der Kopf beide Merkmale und steht vor der Kasse. */
	@Test
	void headCarriesBothFeatures() {
		Map<UnitKey, UnitSnapshot> baseline = states(live(HEAD, HEAD_V1, headPayload()),
				live(BOOKING, BOOKING_V1, json("{\"id\":\"b1\",\"seatId\":\"seat-1\"}")));
		Change booking = new Change(BOOKING, List.of(BOOKING_V1), json("{\"id\":\"b1\",\"seatId\":\"seat-1\",\"lastName\":\"Müller\"}"),
				false);
		Change cash = new Change(CASH, List.of(), json("{\"id\":\"_kasse\"}"), false);

		List<Change> adjusted = HeadRequires.adjust("e1", List.of(booking, cash), baseline, headPayload(), Map.of());

		assertEquals(List.of(HEAD, CASH, BOOKING), units(adjusted));
		assertEquals("[\"cashRegisters\",\"payments\"]", requiresOf(adjusted.get(0)));
	}

	/**
	 * Wartet der Kopf, wird er nicht mitgeschrieben; die Buchung wird trotzdem geschrieben, mit {@code requires} (über
	 * {@link UnitMapper#changes}, wie beim Speichern).
	 */
	@Test
	void waitingHeadIsSkippedBookingStillWritten() {
		Event event = new Event("e1");
		event.setName("Prunksitzung");
		Presentation friday = new Presentation("p1");
		friday.setName("Freitag");
		event.setPresentations(new ArrayList<>(List.of(friday)));
		List<UnitPayload> before = UnitMapper.decompose(event, unit -> false);
		Map<UnitKey, UnitSnapshot> baseline = states(
				new UnitSnapshot(HEAD, HEAD_V1, Status.WAITING, false, before.get(0).payload(), false),
				live(FRIDAY, FRIDAY_V1, before.get(1).payload()));
		Booking sale = friday.addBooking();
		sale.setSeatId("seat-1");
		sale.setLastName("Müller");

		List<Change> changes = UnitMapper.changes(baseline, Set.copyOf(baseline.keySet()), UnitMapper.decompose(event, unit -> false),
				units -> baseline, eventId -> baseline, eventId -> Map.of());

		assertEquals(List.of(BOOKING), units(changes));
		assertEquals("[\"payments\"]", requiresOf(changes.get(0)));
	}

	// <-- payments
}
