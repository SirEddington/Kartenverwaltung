package de.eltviller_carneval_verein.karten.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Function;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import de.eltviller_carneval_verein.karten.model.Booking;
import de.eltviller_carneval_verein.karten.model.CashRegister;
import de.eltviller_carneval_verein.karten.model.CashRegisters;
import de.eltviller_carneval_verein.karten.model.Event;
import de.eltviller_carneval_verein.karten.model.Hall;
import de.eltviller_carneval_verein.karten.model.Payment;
import de.eltviller_carneval_verein.karten.model.PaymentStatus;
import de.eltviller_carneval_verein.karten.model.TestPayments;
import de.eltviller_carneval_verein.karten.model.Presentation;
import de.eltviller_carneval_verein.karten.model.Requires;
import de.eltviller_carneval_verein.karten.repository.UnitMapper.Assembly;
import de.eltviller_carneval_verein.karten.repository.UnitMapper.UnitPayload;
import de.eltviller_carneval_verein.karten.store.Change;
import de.eltviller_carneval_verein.karten.store.ContentGate;
import de.eltviller_carneval_verein.karten.store.Snapshots;
import de.eltviller_carneval_verein.karten.store.StoreMessages;
import de.eltviller_carneval_verein.karten.store.UnitKey;
import de.eltviller_carneval_verein.karten.store.UnitSnapshot;
import de.eltviller_carneval_verein.karten.store.UnitState.Status;
import de.eltviller_carneval_verein.karten.store.UnitType;
import de.eltviller_carneval_verein.karten.store.Version;
import de.eltviller_carneval_verein.karten.store.VersionId;
import de.eltviller_carneval_verein.karten.store.VersionMarks;

class UnitMapperTest {

	private static final ObjectMapper MAPPER = JsonMapperFactory.create();
	private static final VersionId VERSION = VersionId.create(1_800_000_000_000L, "abcdefgh", 1);

	// Bauteile -->

	private static Booking booking(Presentation p, String seatId, String rowLabel, int table, int seat, String lastName) {
		Booking booking = p.addBooking();
		booking.setSeatId(seatId);
		booking.setRowLabel(rowLabel);
		booking.setTableNumber(table);
		booking.setSeatNumber(seat);
		booking.setLastName(lastName);
		return booking;
	}

	private static Booking emptyBooking(Presentation p, String seatId, int seat) {
		return booking(p, seatId, "A", 1, seat, null);
	}

	/** Event mit 2 Vorstellungen, 3 Buchungen mit Daten und 2 leeren. */
	private static Event simpleEvent() {
		Event event = new Event("11111111-1111-1111-1111-111111111111");
		event.setName("Prunksitzung");
		Presentation first = new Presentation("22222222-2222-2222-2222-222222222221");
		first.setName("Freitag");
		Presentation second = new Presentation("22222222-2222-2222-2222-222222222222");
		second.setName("Samstag");
		event.setPresentations(new ArrayList<>(List.of(first, second)));

		booking(first, "seat-a1", "A", 1, 1, "Müller");
		emptyBooking(first, "seat-a2", 2);
		booking(first, "seat-a3", "A", 1, 3, "Meier");
		emptyBooking(second, "seat-a1", 1);
		booking(second, "seat-a1x", "A", 1, 1, "Schmitz");
		return event;
	}

	/** Ein Event mit Daten, Zeiten, Preisen, Zahlstatus und Abholdatum, wie es ein Verein pflegt. */
	private static Event realisticEvent() {
		Event event = new Event("33333333-3333-3333-3333-333333333333");
		event.setName("Prunksitzung 2027");
		event.setDescription("Große Sitzung mit \"Umlauten\": äöüß");
		Presentation presentation = event.addPresentation("Freitag");
		presentation.setDate(LocalDate.of(2027, 2, 5));
		presentation.setTime(LocalTime.of(19, 30));
		presentation.setPrice(2500);
		presentation.setHallId("44444444-4444-4444-4444-444444444444");
		presentation.setSeatingPlanId("55555555-5555-5555-5555-555555555555");
		presentation.setActualCashAmount(123_450);
		presentation.setCashDifferenceComment("2,50 Euro Wechselgeld");
		Presentation second = event.addPresentation("Samstag");
		second.setDate(LocalDate.of(2027, 2, 6));
		second.setTime(LocalTime.of(14, 0, 30));
		second.setPrice(0);

		Booking paid = booking(presentation, "seat-1", "A", 3, 2, "Müller");
		paid.setFirstName("Anna");
		paid.setEMail("anna@example.de");
		paid.setComment("Rollator");
		paid.setPrice(1800);
		TestPayments.pay(paid, Payment.V1_ID, PaymentStatus.CARD, null, LocalDate.of(2026, 10, 2));
		paid.setCollected(true);
		paid.setReservationDate(LocalDate.of(2026, 10, 1));
		paid.setCollectionDate(LocalDate.of(2027, 2, 5));
		paid.setCategory("Premium");
		paid.setWheelchairAccessible(true);
		Booking reserved = booking(presentation, "seat-2", "AB", 12, 4, "Schmitz");
		reserved.setReservationDate(LocalDate.of(2026, 10, 3));
		Booking lost = booking(second, null, "", 0, 0, "Ohne Platz");
		lost.setUnassigned(true);
		return event;
	}

	private static Hall realisticHall() {
		Hall hall = new Hall("66666666-6666-6666-6666-666666666666");
		hall.setName("Stadthalle");
		hall.setDescription("Große Halle");
		hall.setHallWidth(24.0);
		hall.setHallHeight(17.5);
		hall.addSeatingPlan();
		hall.addHallObject();
		return hall;
	}

	private static final String FREE_ID = "_77777777-7777-7777-7777-777777777777";

	/**
	 * {@link #simpleEvent} mit allen drei Arten von Kassen: gezählte Vorstellungskasse der ersten Vorstellung, freie Kasse
	 * für die erste Vorstellung und gemeinsame Kasse.
	 */
	private static Event eventWithCashRegisters() {
		Event event = simpleEvent();
		Presentation first = event.getPresentations().get(0);
		CashRegisters.setActualCash(event, first, 12_345);
		CashRegisters.setComment(event, first, "Wechselgeld");
		CashRegister free = new CashRegister(FREE_ID);
		free.setName("Bar");
		free.setPresentationIds(new ArrayList<>(List.of(first.getId())));
		event.putCashRegister(free);
		CashRegister shared = new CashRegister(CashRegister.SHARED_ID);
		shared.setActualCashAmount(50_000);
		event.putCashRegister(shared);
		return event;
	}

	/** Zerlegt das Event ohne Vergleichsstand: Eine Vorstellungskasse ohne eigene Daten ergibt keine Einheit. */
	private static List<UnitPayload> decompose(Event event) {
		return UnitMapper.decompose(event, unit -> false);
	}

	private static UnitPayload decompose(Hall hall) {
		return UnitMapper.decompose(hall);
	}

	private static List<UnitKey> units(List<UnitPayload> parts) {
		return parts.stream().map(UnitPayload::unit).toList();
	}

	private static UnitSnapshot snapshot(UnitPayload part) {
		return Snapshots.snapshot(part.unit(), VERSION, Status.OK, false, part.payload());
	}

	private static List<UnitSnapshot> snapshots(List<UnitPayload> parts) {
		return parts.stream().map(UnitMapperTest::snapshot).toList();
	}

	/** Schreibt die Daten als Text und liest sie wieder, wie es die Versionsdatei tut. */
	private static ObjectNode reread(ObjectNode payload) throws IOException {
		return (ObjectNode) MAPPER.readTree(MAPPER.writeValueAsString(payload));
	}

	private static UnitSnapshot withState(UnitSnapshot snapshot, Status status, boolean deleted) {
		return Snapshots.snapshot(snapshot.unit(), snapshot.version(), status, deleted, snapshot.payload());
	}

	private static UnitSnapshot noVersion(UnitKey unit, Status status) {
		return Snapshots.snapshot(unit, null, status, false, null);
	}

	private static UnitSnapshot find(List<UnitSnapshot> snapshots, UnitKey unit) {
		return snapshots.stream().filter(s -> s.unit().equals(unit)).findFirst().orElseThrow();
	}

	private static List<UnitSnapshot> replace(List<UnitSnapshot> snapshots, UnitSnapshot replacement) {
		List<UnitSnapshot> result = new ArrayList<>(snapshots);
		result.removeIf(s -> s.unit().equals(replacement.unit()));
		result.add(replacement);
		return result;
	}

	private static List<UnitSnapshot> without(List<UnitSnapshot> snapshots, UnitKey unit) {
		List<UnitSnapshot> result = new ArrayList<>(snapshots);
		result.removeIf(s -> s.unit().equals(unit));
		return result;
	}

	// <-- Bauteile

	// Booking.id -->

	@Test
	void bookingIdSurvivesJsonRoundTrip() throws IOException {
		Booking booking = new Booking();
		booking.setLastName("Müller");

		Booking loaded = MAPPER.readValue(MAPPER.writeValueAsString(booking), Booking.class);

		assertNotNull(booking.getId());
		assertEquals(booking.getId(), loaded.getId());
	}

	@Test
	void newBookingsGetDistinctIds() {
		Set<String> ids = new HashSet<>();
		for (int i = 0; i < 100; i++) {
			ids.add(new Booking().getId());
		}
		assertEquals(100, ids.size());
	}

	// <-- Booking.id

	// decompose -->

	@Test
	void decomposeSplitsEventIntoHeadPresentationsAndBookings() {
		Event event = simpleEvent();
		Presentation first = event.getPresentations().get(0);
		Presentation second = event.getPresentations().get(1);

		List<UnitPayload> parts = decompose(event);

		// Kopf, dann je Vorstellung sie selbst und ihre Buchungen mit Daten; leere Buchungen fehlen
		assertEquals(List.of(UnitKey.event(event.getId()), UnitKey.presentation(event.getId(), first.getId()),
				UnitKey.booking(event.getId(), first.getId(), "seat-a1"),
				UnitKey.booking(event.getId(), first.getId(), "seat-a3"),
				UnitKey.presentation(event.getId(), second.getId()),
				UnitKey.booking(event.getId(), second.getId(), "seat-a1x")), parts.stream().map(UnitPayload::unit).toList());
		assertEquals(6, parts.size());
		assertEquals(1, parts.stream().filter(p -> p.unit().type() == UnitType.EVENT).count());
		assertEquals(2, parts.stream().filter(p -> p.unit().type() == UnitType.PRESENTATION).count());
		assertEquals(3, parts.stream().filter(p -> p.unit().type() == UnitType.BOOKING).count());

		ObjectNode head = parts.get(0).payload();
		assertFalse(head.has("presentations"));
		assertEquals("Prunksitzung", head.get("name").asText());
		assertEquals(event.getId(), head.get("id").asText());
		ObjectNode presentation = parts.get(1).payload();
		assertFalse(presentation.has("bookings"));
		assertEquals("Freitag", presentation.get("name").asText());
		assertEquals("Müller", parts.get(2).payload().get("lastName").asText());
	}

	@Test
	void decomposeDoesNotChangeTheEvent() {
		Event event = simpleEvent();
		Presentation first = event.getPresentations().get(0);

		decompose(event);

		assertEquals(2, event.getPresentations().size());
		assertEquals(3, first.getBookings().size());
		assertSame(event, first.getParent());
	}

	@Test
	void unassignedBookingUsesItsId() {
		Event event = new Event("11111111-1111-1111-1111-111111111111");
		Presentation presentation = event.addPresentation("Freitag");
		Booking lost = booking(presentation, "seat-gone", "A", 1, 1, "Müller");
		lost.setUnassigned(true);
		Booking withoutSeat = booking(presentation, null, "", 0, 0, "Meier");

		List<UnitPayload> parts = decompose(event);

		assertEquals(UnitKey.unassignedBooking(event.getId(), presentation.getId(), lost.getId()), parts.get(2).unit());
		assertEquals("_" + lost.getId(), parts.get(2).unit().bookingDir());
		assertEquals(UnitKey.unassignedBooking(event.getId(), presentation.getId(), withoutSeat.getId()),
				parts.get(3).unit());
	}

	@Test
	void duplicateSeatIsRejected() {
		Event event = new Event("11111111-1111-1111-1111-111111111111");
		Presentation presentation = event.addPresentation("Freitag");
		booking(presentation, "seat-1", "A", 3, 2, "Müller");
		booking(presentation, "seat-1", "A", 3, 2, "Meier");

		IllegalStateException e = assertThrows(IllegalStateException.class, () -> decompose(event));

		assertEquals("Zwei Buchungen belegen denselben Platz (Vorstellung \"Freitag\", Tisch A3, Sitz 2). "
				+ "Es wurde nichts gespeichert.", e.getMessage());
	}

	@Test
	void emptyDuplicateSeatIsNotAnError() {
		Event event = new Event("11111111-1111-1111-1111-111111111111");
		Presentation presentation = event.addPresentation("Freitag");
		booking(presentation, "seat-1", "A", 3, 2, "Müller");
		emptyBooking(presentation, "seat-1", 2);

		assertEquals(3, decompose(event).size());
	}

	@Test
	void decomposeHallIsOneUnit() {
		Hall hall = realisticHall();

		UnitPayload part = decompose(hall);

		assertEquals(UnitKey.hall(hall.getId()), part.unit());
		assertEquals("Stadthalle", part.payload().get("name").asText());
		assertTrue(part.payload().has("seatingPlans"));
	}

	@Test
	void decomposeWritesCashRegistersAfterHead() {
		Event event = eventWithCashRegisters();
		String first = event.getPresentations().get(0).getId();

		List<UnitPayload> parts = decompose(event);

		UnitPayload head = parts.get(0);
		assertEquals(UnitKey.event(event.getId()), head.unit());
		assertFalse(head.payload().has("cashRegisters"), "der Kopf trägt die Kassen nicht");
		assertFalse(head.payload().has("presentations"));
		// nach Kennung: Vorstellung (Ziffer) vor "_7…" vor "_event"
		assertEquals(List.of(UnitKey.cashRegister(event.getId(), first), UnitKey.cashRegister(event.getId(), FREE_ID),
				UnitKey.cashRegister(event.getId(), CashRegister.SHARED_ID)), units(parts.subList(1, 4)));
		assertEquals(UnitKey.presentation(event.getId(), first), parts.get(4).unit());
		assertEquals(9, parts.size(), "Kopf, drei Kassen, zwei Vorstellungen, drei Buchungen");
		ObjectNode counted = parts.get(1).payload();
		assertEquals(12_345, counted.get("actualCashAmount").asInt());
		assertEquals("Wechselgeld", counted.get("cashDifferenceComment").asText());
		assertEquals(first, counted.get("id").asText());
	}

	@Test
	void emptyPresentationRegisterWrittenOnlyWhenStored() {
		Event event = simpleEvent();
		Presentation first = event.getPresentations().get(0);
		// Betrag getippt und wieder auf 0 gesetzt: Das Objekt bleibt, ohne eigene Daten
		CashRegisters.setActualCash(event, first, 500);
		CashRegisters.setActualCash(event, first, 0);
		UnitKey key = UnitKey.cashRegister(event.getId(), first.getId());
		assertNotNull(event.findCashRegister(first.getId()));

		assertFalse(units(UnitMapper.decompose(event, unit -> false)).contains(key), "keine Einheit neu anlegen");
		assertFalse(UnitMapper.payloads(event, unit -> false).containsKey(key));
		assertTrue(units(UnitMapper.decompose(event, key::equals)).contains(key), "gespeicherte Einheit weiterschreiben");
		assertEquals(0, UnitMapper.payloads(event, key::equals).get(key).get("actualCashAmount").asInt());
	}

	// <-- decompose

	// assemble -->

	@Test
	void assembleIsInverseOfDecompose() {
		Event event = realisticEvent();
		List<UnitPayload> parts = decompose(event);

		Assembly<Event> assembly = UnitMapper.assembleEvents(snapshots(parts));

		assertEquals(List.of(), assembly.warnings());
		assertEquals(1, assembly.items().size());
		Event loaded = assembly.items().get(0);
		assertEquals(UnitMapper.normalize(event), UnitMapper.normalize(loaded));
		assertEquals(event.getId(), loaded.getId());
		for (Presentation presentation : loaded.getPresentations()) {
			assertSame(loaded, presentation.getParent());
			for (Booking booking : presentation.getBookings()) {
				assertSame(presentation, booking.getParent());
			}
		}
		assertEquals(3, loaded.getBookings().size());
	}

	@Test
	void assembleRoundTripWithAllKinds() {
		Event event = eventWithCashRegisters();
		List<UnitPayload> parts = decompose(event);
		List<UnitSnapshot> reversed = new ArrayList<>(snapshots(parts));
		Collections.reverse(reversed);

		Assembly<Event> assembly = UnitMapper.assembleEvents(reversed);

		assertEquals(List.of(), assembly.allWarnings());
		Event loaded = assembly.items().get(0);
		// leere Buchungen werden nie geschrieben; verglichen wird deshalb das Zerlegte
		assertEquals(parts, decompose(loaded));
		assertEquals(UnitMapper.normalize(event).get("cashRegisters"), UnitMapper.normalize(loaded).get("cashRegisters"));
		assertEquals(List.of(event.getPresentations().get(0).getId(), FREE_ID, CashRegister.SHARED_ID),
				loaded.getCashRegisters().stream().map(CashRegister::getId).toList());
		assertEquals(new HashSet<>(units(parts)), assembly.shown());
		for (UnitPayload part : parts.subList(1, 4)) {
			assertEquals(part.payload(), UnitMapper.comparable(snapshot(part)), part.unit().relativePath());
		}
	}

	@Test
	void cashUnderDeletedHeadIsHidden() {
		Event event = eventWithCashRegisters();
		List<UnitSnapshot> snapshots = snapshots(decompose(event));
		UnitKey head = UnitKey.event(event.getId());
		List<UnitSnapshot> withDeletion = replace(snapshots, withState(find(snapshots, head), Status.OK, true));
		List<Assembly<Event>> result = new ArrayList<>();

		assertEquals(List.of(), orphanMessages(() -> result.add(UnitMapper.assembleEvents(withDeletion))));
		Assembly<Event> assembly = result.get(0);
		assertEquals(List.of(), assembly.allWarnings());
		assertEquals(List.of(), assembly.items());
		assertFalse(assembly.shown().contains(UnitKey.cashRegister(event.getId(), CashRegister.SHARED_ID)));
	}

	@Test
	void cashWithoutHeadIsReportedAsOrphan() {
		Event event = eventWithCashRegisters();
		List<UnitSnapshot> registers = snapshots(decompose(event)).stream()
				.filter(s -> s.unit().type() == UnitType.CASH_REGISTER).toList();

		assertEquals(List.of("3 Einheiten ohne sichtbare Eltern-Einheit wurden übergangen."),
				orphanMessages(() -> UnitMapper.assembleEvents(registers)));
	}

	@Test
	void cashRegisterFolderWithOtherIdIsDropped() {
		Event event = eventWithCashRegisters();
		List<UnitSnapshot> snapshots = snapshots(decompose(event));
		UnitKey shared = UnitKey.cashRegister(event.getId(), CashRegister.SHARED_ID);
		ObjectNode moved = find(snapshots, shared).payload().deepCopy();
		moved.put("id", "_88888888-8888-8888-8888-888888888888");

		Assembly<Event> assembly = UnitMapper.assembleEvents(
				replace(snapshots, Snapshots.snapshot(shared, VERSION, Status.OK, false, moved)));

		assertNull(assembly.items().get(0).findCashRegister(CashRegister.SHARED_ID));
		assertNull(assembly.items().get(0).findCashRegister("_88888888-8888-8888-8888-888888888888"));
		assertFalse(assembly.shown().contains(shared));
		assertEquals(1, assembly.warnings().size());
	}

	@Test
	void decomposeOfReloadedEventEqualsStoredPayload() throws IOException {
		Event event = realisticEvent();
		List<UnitPayload> stored = new ArrayList<>();
		for (UnitPayload part : decompose(event)) {
			stored.add(new UnitPayload(part.unit(), reread(part.payload())));
		}

		Event loaded = UnitMapper.assembleEvents(snapshots(stored)).items().get(0);
		List<UnitPayload> again = decompose(loaded);

		assertEquals(stored.size(), again.size());
		for (int i = 0; i < stored.size(); i++) {
			assertEquals(stored.get(i).unit(), again.get(i).unit());
			assertEquals(stored.get(i).payload(), again.get(i).payload(), "Einheit " + stored.get(i).unit());
		}
	}

	@Test
	void decomposeOfReloadedHallEqualsStoredPayload() throws IOException {
		UnitPayload stored = decompose(realisticHall());
		ObjectNode reread = reread(stored.payload());

		Hall loaded = UnitMapper
				.assembleHalls(List.of(Snapshots.snapshot(stored.unit(), VERSION, Status.OK, false, reread))).items().get(0);

		assertEquals(reread, decompose(loaded).payload());
	}

	@Test
	void normalizeReadsNumbersAndDatesLikeAFile() throws IOException {
		Event event = realisticEvent();

		ObjectNode normalized = UnitMapper.normalize(event);

		assertEquals(reread(normalized), normalized);
		ObjectNode presentation = (ObjectNode) normalized.get("presentations").get(0);
		assertTrue(presentation.get("date").isTextual());
		assertEquals("2027-02-05", presentation.get("date").asText());
		assertEquals("19:30:00", presentation.get("time").asText());
		assertTrue(presentation.get("price").isInt());
		assertEquals("CARD", presentation.get("bookings").get(0).at("/payments/0/method").asText());
	}

	@Test
	void assembleDoesNotChangeTheSnapshotPayloads() {
		List<UnitSnapshot> snapshots = snapshots(decompose(realisticEvent()));
		List<ObjectNode> before = snapshots.stream().map(s -> s.payload().deepCopy()).toList();

		UnitMapper.assembleEvents(snapshots);

		for (int i = 0; i < snapshots.size(); i++) {
			assertEquals(before.get(i), snapshots.get(i).payload());
		}
	}

	@Test
	void presentationsAreSortedByDateTimeNameId() {
		Event event = new Event("11111111-1111-1111-1111-111111111111");
		// absichtlich durcheinander angelegt
		Presentation noDate = presentation(event, "aaaa", "Ohne Datum", null, null);
		Presentation noTime = presentation(event, "bbbb", "Ohne Zeit", LocalDate.of(2027, 2, 5), null);
		Presentation late = presentation(event, "cccc", "Spät", LocalDate.of(2027, 2, 5), LocalTime.of(20, 0));
		Presentation earlyB = presentation(event, "dddd", "beta", LocalDate.of(2027, 2, 5), LocalTime.of(19, 0));
		Presentation earlyA = presentation(event, "eeee", "Alpha", LocalDate.of(2027, 2, 5), LocalTime.of(19, 0));
		Presentation earlyA2 = presentation(event, "aaab", "alpha", LocalDate.of(2027, 2, 5), LocalTime.of(19, 0));
		Presentation earlier = presentation(event, "ffff", "Früher", LocalDate.of(2027, 1, 1), LocalTime.of(23, 0));
		Presentation noName = presentation(event, "gggg", null, LocalDate.of(2027, 2, 5), LocalTime.of(19, 0));
		List<UnitSnapshot> snapshots = new ArrayList<>(snapshots(decompose(event)));
		Collections.shuffle(snapshots, new Random(42));

		Event loaded = UnitMapper.assembleEvents(snapshots).items().get(0);

		// gleiche Zeit und gleicher Name ohne Groß-/Kleinschreibung (Alpha/alpha): die ID entscheidet
		assertEquals(
				List.of(earlier, earlyA2, earlyA, earlyB, noName, late, noTime, noDate).stream().map(Presentation::getId)
						.toList(),
				loaded.getPresentations().stream().map(Presentation::getId).toList());
	}

	private static Presentation presentation(Event event, String idPart, String name, LocalDate date, LocalTime time) {
		Presentation presentation = new Presentation("pres-" + idPart);
		presentation.setName(name);
		presentation.setDate(date);
		presentation.setTime(time);
		event.getPresentations().add(presentation);
		presentation.setParent(event);
		return presentation;
	}

	@Test
	void bookingsAreInPlaceOrder() {
		Event event = new Event("11111111-1111-1111-1111-111111111111");
		Presentation presentation = event.addPresentation("Freitag");
		booking(presentation, "s-1", "B", 1, 1, "B1");
		booking(presentation, "s-2", "AA", 1, 1, "AA1");
		booking(presentation, "s-3", "A", 2, 1, "A2-1");
		booking(presentation, "s-4", "A", 1, 2, "A1-2");
		booking(presentation, "s-5", "A", 1, 1, "A1-1");
		List<UnitSnapshot> snapshots = new ArrayList<>(snapshots(decompose(event)));
		Collections.reverse(snapshots);

		Event loaded = UnitMapper.assembleEvents(snapshots).items().get(0);

		assertEquals(List.of("A1-1", "A1-2", "A2-1", "B1", "AA1"),
				loaded.getPresentations().get(0).getBookings().stream().map(Booking::getLastName).toList());
	}

	@Test
	void eventsAreSortedByName() {
		Event beta = new Event("11111111-1111-1111-1111-111111111112");
		beta.setName("beta");
		Event alpha = new Event("11111111-1111-1111-1111-111111111111");
		alpha.setName("Alpha");
		List<UnitSnapshot> snapshots = new ArrayList<>(snapshots(decompose(beta)));
		snapshots.addAll(snapshots(decompose(alpha)));

		Assembly<Event> assembly = UnitMapper.assembleEvents(snapshots);

		assertEquals(List.of("Alpha", "beta"), assembly.items().stream().map(Event::getName).toList());
	}

	@Test
	void deletedPresentationHidesItsBookings() {
		Event event = simpleEvent();
		Presentation first = event.getPresentations().get(0);
		List<UnitSnapshot> snapshots = snapshots(decompose(event));
		UnitKey key = UnitKey.presentation(event.getId(), first.getId());
		snapshots = replace(snapshots, withState(find(snapshots, key), Status.OK, true));

		Assembly<Event> assembly = UnitMapper.assembleEvents(snapshots);

		assertEquals(List.of(), assembly.warnings());
		Event loaded = assembly.items().get(0);
		assertEquals(1, loaded.getPresentations().size());
		assertEquals("Samstag", loaded.getPresentations().get(0).getName());
		assertEquals(1, loaded.getBookings().size());
	}

	@Test
	void childrenOfDeletedPresentationAreNotReportedAsOrphans() {
		Event event = simpleEvent();
		List<UnitSnapshot> snapshots = snapshots(decompose(event));
		UnitKey key = UnitKey.presentation(event.getId(), event.getPresentations().get(0).getId());
		List<UnitSnapshot> withDeletion = replace(snapshots, withState(find(snapshots, key), Status.OK, true));

		assertEquals(List.of(), orphanMessages(() -> UnitMapper.assembleEvents(withDeletion)));
	}

	@Test
	void childrenOfDeletedEventAreNotReportedAsOrphans() {
		Event event = simpleEvent();
		List<UnitSnapshot> snapshots = snapshots(decompose(event));
		UnitKey key = UnitKey.event(event.getId());
		List<UnitSnapshot> withDeletion = replace(snapshots, withState(find(snapshots, key), Status.OK, true));

		assertEquals(List.of(), orphanMessages(() -> UnitMapper.assembleEvents(withDeletion)));
	}

	@Test
	void bookingWithoutPresentationIsReportedAsOrphan() {
		Event event = simpleEvent();
		List<UnitSnapshot> snapshots = snapshots(decompose(event));
		UnitKey key = UnitKey.presentation(event.getId(), event.getPresentations().get(0).getId());
		List<UnitSnapshot> withoutPresentation = snapshots.stream().filter(s -> !s.unit().equals(key)).toList();

		assertEquals(List.of("2 Einheiten ohne sichtbare Eltern-Einheit wurden übergangen."),
				orphanMessages(() -> UnitMapper.assembleEvents(withoutPresentation)));
	}

	/** Die Log-Meldungen über übergangene Einheiten ohne Eltern-Einheit, die während {@code action} entstehen. */
	private static List<String> orphanMessages(Runnable action) {
		Logger logger = Logger.getLogger(UnitMapper.class.getName());
		List<String> messages = new ArrayList<>();
		Handler handler = new Handler() {
			@Override
			public void publish(LogRecord record) {
				if (record.getMessage().contains("ohne sichtbare Eltern-Einheit")) {
					messages.add(record.getMessage());
				}
			}

			@Override
			public void flush() {
			}

			@Override
			public void close() {
			}
		};
		logger.addHandler(handler);
		try {
			action.run();
		} finally {
			logger.removeHandler(handler);
		}
		return messages;
	}

	@Test
	void deletedEventIsNotAssembled() {
		Event event = simpleEvent();
		List<UnitSnapshot> snapshots = snapshots(decompose(event));
		snapshots = replace(snapshots, withState(find(snapshots, UnitKey.event(event.getId())), Status.OK, true));

		Assembly<Event> assembly = UnitMapper.assembleEvents(snapshots);

		assertEquals(List.of(), assembly.items());
		assertEquals(List.of(), assembly.warnings());
	}

	@Test
	void deletedBookingIsNotAssembled() {
		Event event = simpleEvent();
		List<UnitSnapshot> snapshots = snapshots(decompose(event));
		Presentation first = event.getPresentations().get(0);
		UnitKey key = UnitKey.booking(event.getId(), first.getId(), "seat-a1");
		snapshots = replace(snapshots, withState(find(snapshots, key), Status.OK, true));

		Event loaded = UnitMapper.assembleEvents(snapshots).items().get(0);

		assertEquals(List.of("Meier"), loaded.getPresentations().get(0).getBookings().stream().map(Booking::getLastName).toList());
	}

	@Test
	void headWithoutReadableVersionSkipsEventWithWarning() {
		Event broken = simpleEvent();
		Event fine = realisticEvent();
		List<UnitSnapshot> snapshots = new ArrayList<>(snapshots(decompose(broken)));
		snapshots = replace(snapshots, noVersion(UnitKey.event(broken.getId()), Status.LOCKED_DAMAGED));
		snapshots.addAll(snapshots(decompose(fine)));

		Assembly<Event> assembly = UnitMapper.assembleEvents(snapshots);

		assertEquals(List.of(fine.getId()), assembly.items().stream().map(Event::getId).toList());
		assertEquals(List.of("Das Event " + broken.getId() + " konnte nicht gelesen werden und fehlt."),
				assembly.warnings());
		assertEquals(Map.of(UnitKey.event(broken.getId()), Status.LOCKED_DAMAGED), assembly.locked());
	}

	@Test
	void folderWithoutFilesIsIgnoredSilently() {
		Event event = simpleEvent();
		Presentation first = event.getPresentations().get(0);
		Presentation second = event.getPresentations().get(1);

		// Vorstellung ohne eigene Dateien: ihre Buchungen entfallen mit, ohne Warnung
		List<UnitSnapshot> snapshots = snapshots(decompose(event));
		snapshots = replace(snapshots, noVersion(UnitKey.presentation(event.getId(), first.getId()), Status.OK));
		Assembly<Event> assembly = UnitMapper.assembleEvents(snapshots);
		assertEquals(List.of(), assembly.warnings());
		assertEquals(List.of(second.getId()),
				assembly.items().get(0).getPresentations().stream().map(Presentation::getId).toList());
		assertEquals(1, assembly.items().get(0).getBookings().size());

		// Kopf ohne eigene Dateien (Elternordner): kein Event, keine Warnung
		snapshots = replace(snapshots(decompose(event)), noVersion(UnitKey.event(event.getId()), Status.OK));
		assembly = UnitMapper.assembleEvents(snapshots);
		assertEquals(List.of(), assembly.items());
		assertEquals(List.of(), assembly.warnings());

		// Buchung ohne eigene Dateien
		snapshots = replace(snapshots(decompose(event)),
				noVersion(UnitKey.booking(event.getId(), first.getId(), "seat-a1"), Status.OK));
		assembly = UnitMapper.assembleEvents(snapshots);
		assertEquals(List.of(), assembly.warnings());
		assertEquals(2, assembly.items().get(0).getBookings().size());
	}

	@Test
	void folderWithoutFilesIsIgnoredSilentlyForHalls() {
		Hall hall = realisticHall();

		Assembly<Hall> assembly = UnitMapper.assembleHalls(List.of(noVersion(UnitKey.hall(hall.getId()), Status.OK)));

		assertEquals(List.of(), assembly.items());
		assertEquals(List.of(), assembly.warnings());
	}

	@Test
	void unitWithoutVersionAndBrokenStatusGivesWarning() {
		Event event = simpleEvent();
		Presentation first = event.getPresentations().get(0);
		List<UnitSnapshot> snapshots = snapshots(decompose(event));
		snapshots = replace(snapshots, noVersion(UnitKey.presentation(event.getId(), first.getId()), Status.LOCKED_FORMAT));
		snapshots = replace(snapshots, noVersion(UnitKey.booking(event.getId(),
				event.getPresentations().get(1).getId(), "seat-a1x"), Status.LOCKED_DAMAGED));

		Assembly<Event> assembly = UnitMapper.assembleEvents(snapshots);

		assertEquals(List.of(
				"Die Vorstellung " + first.getId() + " von \"Prunksitzung\" konnte nicht gelesen werden und fehlt.",
				"Eine Buchung von \"Samstag\" konnte nicht gelesen werden und fehlt."), assembly.warnings());
		Event loaded = assembly.items().get(0);
		assertEquals(1, loaded.getPresentations().size());
		assertEquals(0, loaded.getBookings().size());
		// auch ohne lesbare Version gesperrt: Link "gesperrte Einträge" und SYS-008/SYS-009, sonst wirkte der Sitz frei
		UnitKey presentation = UnitKey.presentation(event.getId(), first.getId());
		UnitKey booking = UnitKey.booking(event.getId(), event.getPresentations().get(1).getId(), "seat-a1x");
		assertEquals(Map.of(presentation, Status.LOCKED_FORMAT, booking, Status.LOCKED_DAMAGED), assembly.locked());
		assertTrue(assembly.allWarnings().contains(StoreMessages.newerFormat(presentation.relativePath())));
		assertTrue(assembly.allWarnings().contains(StoreMessages.damaged(booking.relativePath())));
	}

	@Test
	void contentJacksonCannotReadGivesTheSameWarnings() {
		Event event = simpleEvent();
		Presentation first = event.getPresentations().get(0);
		Presentation second = event.getPresentations().get(1);
		List<UnitSnapshot> snapshots = snapshots(decompose(event));
		UnitKey presentationKey = UnitKey.presentation(event.getId(), first.getId());
		UnitKey bookingKey = UnitKey.booking(event.getId(), second.getId(), "seat-a1x");
		snapshots = replace(snapshots, garbled(find(snapshots, presentationKey), "bookings"));
		snapshots = replace(snapshots, garbled(find(snapshots, bookingKey), "price"));

		Assembly<Event> assembly = UnitMapper.assembleEvents(snapshots);

		assertEquals(List.of(
				"Die Vorstellung " + first.getId() + " von \"Prunksitzung\" konnte nicht gelesen werden und fehlt.",
				"Eine Buchung von \"Samstag\" konnte nicht gelesen werden und fehlt."), assembly.warnings());
		assertEquals(List.of(second.getId()),
				assembly.items().get(0).getPresentations().stream().map(Presentation::getId).toList());

		// Kopf, den Jackson nicht liest
		snapshots = replace(snapshots, garbled(find(snapshots, UnitKey.event(event.getId())), "presentations"));
		assembly = UnitMapper.assembleEvents(snapshots);
		assertEquals(List.of(), assembly.items());
		assertEquals("Das Event " + event.getId() + " konnte nicht gelesen werden und fehlt.", assembly.warnings().get(0));
	}

	/** Setzt ein Feld auf einen Wert der falschen Art, den Jackson nicht lesen kann. */
	private static UnitSnapshot garbled(UnitSnapshot snapshot, String field) {
		ObjectNode payload = snapshot.payload().deepCopy();
		payload.set(field, MAPPER.createObjectNode().put("kaputt", true));
		return Snapshots.snapshot(snapshot.unit(), snapshot.version(), snapshot.status(), snapshot.deleted(), payload);
	}

	@Test
	void lockedUnitLoadsAndIsReportedAsLocked() {
		Event event = simpleEvent();
		Presentation first = event.getPresentations().get(0);
		List<UnitSnapshot> snapshots = snapshots(decompose(event));
		UnitKey damaged = UnitKey.presentation(event.getId(), first.getId());
		UnitKey newer = UnitKey.booking(event.getId(), first.getId(), "seat-a1");
		snapshots = replace(snapshots, withState(find(snapshots, damaged), Status.LOCKED_DAMAGED, false));
		snapshots = replace(snapshots, withState(find(snapshots, newer), Status.LOCKED_FORMAT, false));

		Assembly<Event> assembly = UnitMapper.assembleEvents(snapshots);

		assertEquals(1, assembly.items().size());
		assertEquals(3, assembly.items().get(0).getBookings().size());
		assertEquals(List.of(), assembly.warnings(), "gesperrte Einheiten stehen nicht als Text da");
		assertEquals(Map.of(damaged, Status.LOCKED_DAMAGED, newer, Status.LOCKED_FORMAT), assembly.locked());
		assertEquals(2, assembly.allWarnings().size());
		assertTrue(assembly.allWarnings().contains(StoreMessages.damaged(damaged.relativePath())));
		assertTrue(assembly.allWarnings().contains(StoreMessages.newerFormat(newer.relativePath())));
	}

	@Test
	void waitingUnitLoadsWithoutWarning() {
		Event event = simpleEvent();
		List<UnitSnapshot> snapshots = snapshots(decompose(event));
		snapshots = replace(snapshots, withState(find(snapshots, UnitKey.event(event.getId())), Status.WAITING, false));

		Assembly<Event> assembly = UnitMapper.assembleEvents(snapshots);

		assertEquals(1, assembly.items().size());
		assertEquals(List.of(), assembly.warnings());
	}

	@Test
	void unitsWithoutParentAreSkippedSilently() {
		Event event = simpleEvent();
		Presentation first = event.getPresentations().get(0);
		List<UnitSnapshot> all = snapshots(decompose(event));

		// Vorstellung ohne Kopf, Buchung ohne Vorstellung
		Assembly<Event> noHead = UnitMapper.assembleEvents(without(all, UnitKey.event(event.getId())));
		assertEquals(List.of(), noHead.items());
		assertEquals(List.of(), noHead.warnings());

		Assembly<Event> noPresentation = UnitMapper
				.assembleEvents(without(all, UnitKey.presentation(event.getId(), first.getId())));
		assertEquals(List.of(), noPresentation.warnings());
		Event loaded = noPresentation.items().get(0);
		assertEquals(1, loaded.getPresentations().size());
		assertEquals(1, loaded.getBookings().size());
	}

	@Test
	void copiedEventFolderIsDropped() {
		Event event = simpleEvent();
		Presentation first = event.getPresentations().get(0);
		List<UnitSnapshot> original = snapshots(decompose(event));
		String copyId = event.getId() + "-PCNAME";
		List<UnitSnapshot> snapshots = new ArrayList<>(original);
		// Kopie des Ordners (Hand-Kopie, Konfliktkopie): gleicher Inhalt mit derselben ID, samt Kindern
		for (UnitSnapshot snapshot : original) {
			UnitKey unit = snapshot.unit();
			UnitKey copy = switch (unit.type()) {
			case EVENT -> UnitKey.event(copyId);
			case PRESENTATION -> UnitKey.presentation(copyId, unit.presentationId());
			default -> unit.bookingDir().startsWith("_")
					? UnitKey.unassignedBooking(copyId, unit.presentationId(), unit.bookingDir().substring(1))
					: UnitKey.booking(copyId, unit.presentationId(), unit.bookingDir());
			};
			snapshots.add(Snapshots.snapshot(copy, snapshot.version(), snapshot.status(), false, snapshot.payload()));
		}

		Assembly<Event> assembly = UnitMapper.assembleEvents(snapshots);

		assertEquals(List.of(event.getId()), assembly.items().stream().map(Event::getId).toList());
		assertEquals(2, assembly.items().get(0).getPresentations().size());
		assertEquals(3, assembly.items().get(0).getBookings().size());
		assertEquals(List.of("Das Event " + copyId + " konnte nicht gelesen werden und fehlt."), assembly.warnings());
		assertEquals(first.getId(), assembly.items().get(0).getPresentations().get(0).getId());
	}

	@Test
	void presentationFolderWithOtherIdIsDroppedWithItsBookings() {
		Event event = simpleEvent();
		Presentation first = event.getPresentations().get(0);
		Presentation second = event.getPresentations().get(1);
		List<UnitSnapshot> snapshots = snapshots(decompose(event));
		UnitSnapshot snapshot = find(snapshots, UnitKey.presentation(event.getId(), first.getId()));
		// der Inhalt von "second" liegt im Ordner von "first"
		UnitSnapshot other = find(snapshots, UnitKey.presentation(event.getId(), second.getId()));
		snapshots = replace(snapshots, Snapshots.snapshot(snapshot.unit(), VERSION, Status.OK, false, other.payload()));

		Assembly<Event> assembly = UnitMapper.assembleEvents(snapshots);

		assertEquals(List.of(second.getId()),
				assembly.items().get(0).getPresentations().stream().map(Presentation::getId).toList());
		assertEquals(1, assembly.items().get(0).getBookings().size());
		assertEquals(List.of(
				"Die Vorstellung " + first.getId() + " von \"Prunksitzung\" konnte nicht gelesen werden und fehlt."),
				assembly.warnings());
	}

	@Test
	void seatFolderWithOtherSeatIdIsDropped() {
		Event event = simpleEvent();
		Presentation first = event.getPresentations().get(0);
		List<UnitSnapshot> snapshots = snapshots(decompose(event));
		UnitKey folder = UnitKey.booking(event.getId(), first.getId(), "seat-a1");
		ObjectNode payload = find(snapshots, folder).payload().deepCopy();
		payload.put("seatId", "seat-a3");
		snapshots = replace(snapshots, Snapshots.snapshot(folder, VERSION, Status.OK, false, payload));

		Assembly<Event> assembly = UnitMapper.assembleEvents(snapshots);

		assertEquals(List.of("Meier"),
				assembly.items().get(0).getPresentations().get(0).getBookings().stream().map(Booking::getLastName).toList());
		assertEquals(List.of("Eine Buchung von \"Freitag\" konnte nicht gelesen werden und fehlt."), assembly.warnings());
	}

	@Test
	void unassignedFolderWithOtherIdIsDropped() {
		Event event = realisticEvent();
		Presentation second = event.getPresentations().get(1);
		Booking lost = second.getBookings().get(0);
		List<UnitSnapshot> snapshots = snapshots(decompose(event));
		UnitKey folder = UnitKey.unassignedBooking(event.getId(), second.getId(), lost.getId());
		ObjectNode payload = find(snapshots, folder).payload().deepCopy();
		payload.put("id", "x");
		snapshots = replace(snapshots, Snapshots.snapshot(folder, VERSION, Status.OK, false, payload));
		// ein Ordner "_x" mit dem Inhalt einer Buchung auf einem Sitz
		UnitKey seated = UnitKey.booking(event.getId(), event.getPresentations().get(0).getId(), "seat-1");
		snapshots = new ArrayList<>(snapshots);
		snapshots.add(Snapshots.snapshot(UnitKey.unassignedBooking(event.getId(), second.getId(), "x"), VERSION, Status.OK,
				false, find(snapshots, seated).payload()));

		Assembly<Event> assembly = UnitMapper.assembleEvents(snapshots);

		Event loaded = assembly.items().get(0);
		assertEquals(0, loaded.getPresentations().get(1).getBookings().size());
		assertEquals(2, loaded.getPresentations().get(0).getBookings().size());
		assertEquals(2, assembly.warnings().size());
		assertTrue(assembly.warnings().stream().allMatch(w -> w.equals("Eine Buchung von \"Samstag\" konnte nicht gelesen werden und fehlt.")));
	}

	@Test
	void bookingWithoutSeatAndNotMarkedUnassignedSurvivesReload() {
		Event event = new Event("11111111-1111-1111-1111-111111111111");
		Presentation presentation = event.addPresentation("Freitag");
		Booking withoutSeat = booking(presentation, null, "", 0, 0, "Meier");
		assertFalse(withoutSeat.isUnassigned());

		Assembly<Event> assembly = UnitMapper.assembleEvents(snapshots(decompose(event)));

		assertEquals(List.of(), assembly.warnings());
		List<Booking> loaded = assembly.items().get(0).getPresentations().get(0).getBookings();
		assertEquals(List.of(withoutSeat.getId()), loaded.stream().map(Booking::getId).toList());
	}

	@Test
	void hallFolderWithOtherIdIsDropped() {
		Hall hall = realisticHall();
		UnitPayload part = decompose(hall);
		UnitKey copy = UnitKey.hall(hall.getId() + "-PCNAME");

		Assembly<Hall> assembly = UnitMapper.assembleHalls(
				List.of(snapshot(part), Snapshots.snapshot(copy, VERSION, Status.OK, false, part.payload())));

		assertEquals(List.of(hall.getId()), assembly.items().stream().map(Hall::getId).toList());
		assertEquals(List.of("Die Halle " + hall.getId() + "-PCNAME konnte nicht gelesen werden und fehlt."),
				assembly.warnings());
	}

	@Test
	void duplicatePresentationIdIsRejected() {
		Event event = new Event("11111111-1111-1111-1111-111111111111");
		event.setName("Prunksitzung");
		presentation(event, "same", "Freitag", null, null);
		presentation(event, "same", "Samstag", null, null);

		IllegalStateException e = assertThrows(IllegalStateException.class, () -> decompose(event));

		assertEquals("Zwei Vorstellungen haben dieselbe ID (pres-same) im Event \"Prunksitzung\". "
				+ "Es wurde nichts gespeichert.", e.getMessage());
	}

	@Test
	void presentationsWithTheSameIdInDifferentEventsKeepTheirOwnBookings() {
		Event one = new Event("11111111-1111-1111-1111-111111111111");
		one.setName("Eins");
		Event two = new Event("11111111-1111-1111-1111-111111111112");
		two.setName("Zwei");
		booking(presentation(one, "same", "Freitag", null, null), "seat-1", "A", 1, 1, "Aus Eins");
		booking(presentation(two, "same", "Freitag", null, null), "seat-1", "A", 1, 1, "Aus Zwei");
		booking(two.getPresentations().get(0), "seat-2", "A", 1, 2, "Auch Zwei");
		List<UnitSnapshot> snapshots = new ArrayList<>(snapshots(decompose(one)));
		snapshots.addAll(snapshots(decompose(two)));

		Assembly<Event> assembly = UnitMapper.assembleEvents(snapshots);

		assertEquals(List.of(), assembly.warnings());
		List<Event> loaded = assembly.items();
		assertEquals(List.of("Eins", "Zwei"), loaded.stream().map(Event::getName).toList());
		assertEquals(List.of("Aus Eins"),
				loaded.get(0).getPresentations().get(0).getBookings().stream().map(Booking::getLastName).toList());
		assertEquals(List.of("Aus Zwei", "Auch Zwei"),
				loaded.get(1).getPresentations().get(0).getBookings().stream().map(Booking::getLastName).toList());
	}

	@Test
	void hallRoundTrip() {
		Hall zoo = new Hall("66666666-6666-6666-6666-666666666667");
		zoo.setName("zoo");
		Hall hall = realisticHall();
		List<UnitSnapshot> snapshots = List.of(snapshot(decompose(zoo)), snapshot(decompose(hall)));

		Assembly<Hall> assembly = UnitMapper.assembleHalls(snapshots);

		assertEquals(List.of(), assembly.warnings());
		assertEquals(List.of("Stadthalle", "zoo"), assembly.items().stream().map(Hall::getName).toList());
		assertEquals(UnitMapper.normalize(hall), UnitMapper.normalize(assembly.items().get(0)));
		assertSame(assembly.items().get(0), assembly.items().get(0).getSeatingPlans().get(0).getParent());
	}

	@Test
	void deletedHallIsNotAssembled() {
		Hall hall = realisticHall();
		UnitSnapshot deleted = withState(snapshot(decompose(hall)), Status.OK, true);

		Assembly<Hall> assembly = UnitMapper.assembleHalls(List.of(deleted));

		assertEquals(List.of(), assembly.items());
		assertEquals(List.of(), assembly.warnings());
	}

	@Test
	void hallWithoutReadableVersionGivesWarning() {
		Hall hall = realisticHall();
		Hall fine = new Hall("66666666-6666-6666-6666-666666666667");
		fine.setName("Gut");
		List<UnitSnapshot> snapshots = List.of(noVersion(UnitKey.hall(hall.getId()), Status.LOCKED_DAMAGED),
				snapshot(decompose(fine)));

		Assembly<Hall> assembly = UnitMapper.assembleHalls(snapshots);

		assertEquals(List.of("Gut"), assembly.items().stream().map(Hall::getName).toList());
		assertEquals(List.of("Die Halle " + hall.getId() + " konnte nicht gelesen werden und fehlt."),
				assembly.warnings());
		assertEquals(Map.of(UnitKey.hall(hall.getId()), Status.LOCKED_DAMAGED), assembly.locked());
	}

	@Test
	void lockedHallLoadsAndIsReportedAsLocked() {
		Hall hall = realisticHall();
		UnitSnapshot locked = withState(snapshot(decompose(hall)), Status.LOCKED_FORMAT, false);

		Assembly<Hall> assembly = UnitMapper.assembleHalls(List.of(locked));

		assertEquals(1, assembly.items().size());
		assertEquals(List.of(), assembly.warnings());
		assertEquals(Map.of(UnitKey.hall(hall.getId()), Status.LOCKED_FORMAT), assembly.locked());
		assertEquals(List.of(StoreMessages.newerFormat("halls/" + hall.getId())), assembly.allWarnings());
	}

	// Inhaltlich zu neu (KARV-135) -->

	/** Derselbe Stand mit Kopf inhaltlich zu neu: so, wie ihn der Index nach dem Gate weitergibt. */
	private static UnitSnapshot contentLocked(UnitSnapshot snapshot, Status status) {
		return new UnitSnapshot(snapshot.unit(), snapshot.version(), status, snapshot.deleted(), snapshot.payload(), true);
	}

	@Test
	void contentLockedBookingIsMissingAndLockedWithoutWarning() {
		Event event = simpleEvent();
		Presentation first = event.getPresentations().get(0);
		List<UnitSnapshot> snapshots = snapshots(decompose(event));
		UnitKey booking = UnitKey.booking(event.getId(), first.getId(), "seat-a1");
		UnitSnapshot locked = contentLocked(find(snapshots, booking), Status.LOCKED_FORMAT);
		snapshots = replace(snapshots, locked);

		Assembly<Event> assembly = UnitMapper.assembleEvents(snapshots);

		Presentation loaded = assembly.items().get(0).getPresentations().get(0);
		assertEquals(List.of("Meier"), loaded.getBookings().stream().map(Booking::getLastName).toList(),
				"Müller fehlt im Modell");
		assertEquals(List.of(), assembly.warnings(), "keine Unlesbar-Warnung");
		assertEquals(Map.of(booking, Status.LOCKED_FORMAT), assembly.locked());
		assertEquals(List.of(StoreMessages.newerFormat(booking.relativePath())), assembly.allWarnings());
		assertFalse(assembly.shown().contains(booking));
		// zentral in readUnit: lesen, vergleichen und „lesbar“ sagen alle dasselbe
		assertNull(UnitMapper.readUnit(locked, Booking.class));
		assertFalse(UnitMapper.isReadable(locked));
		assertNull(UnitMapper.comparable(locked));
	}

	@Test
	void contentLockedPresentationIsMissingWithItsBookings() {
		Event event = simpleEvent();
		Presentation first = event.getPresentations().get(0);
		Presentation second = event.getPresentations().get(1);
		List<UnitSnapshot> snapshots = snapshots(decompose(event));
		UnitKey presentation = UnitKey.presentation(event.getId(), first.getId());
		snapshots = replace(snapshots, contentLocked(find(snapshots, presentation), Status.LOCKED_FORMAT));

		Assembly<Event> assembly = UnitMapper.assembleEvents(snapshots);

		Event loaded = assembly.items().get(0);
		assertEquals(List.of(second.getId()), loaded.getPresentations().stream().map(Presentation::getId).toList());
		assertEquals(List.of("Schmitz"), loaded.getBookings().stream().map(Booking::getLastName)
				.filter(name -> name != null).toList(), "die Buchungen der gesperrten Vorstellung fehlen mit ihr");
		assertEquals(List.of(), assembly.warnings());
		assertEquals(Map.of(presentation, Status.LOCKED_FORMAT), assembly.locked());
	}

	@Test
	void contentLockedHallIsMissing() {
		Hall hall = realisticHall();
		Hall fine = new Hall("66666666-6666-6666-6666-666666666667");
		fine.setName("Gut");
		UnitKey unit = UnitKey.hall(hall.getId());
		List<UnitSnapshot> snapshots = List.of(contentLocked(snapshot(decompose(hall)), Status.LOCKED_FORMAT),
				snapshot(decompose(fine)));

		Assembly<Hall> assembly = UnitMapper.assembleHalls(snapshots);

		assertEquals(List.of("Gut"), assembly.items().stream().map(Hall::getName).toList());
		assertEquals(List.of(), assembly.warnings());
		assertEquals(Map.of(unit, Status.LOCKED_FORMAT), assembly.locked());
		assertEquals(List.of(StoreMessages.newerFormat(unit.relativePath())), assembly.allWarnings());
	}

	/**
	 * Ziele eines Wiederherstellens kommen aus {@code UnitSnapshot.of(unit, version)} mit Zustand {@code OK}: Gesperrt
	 * wird trotzdem mit {@code LOCKED_FORMAT}, sonst gäbe es keine Sperrmeldung ({@code lockMessage(OK)} ist {@code null}).
	 * Ein ausstehendes Zurücksetzen hinter einer beschädigten Version behält {@code LOCKED_DAMAGED}.
	 */
	@Test
	void contentLockedWithStatusOkIsRecordedAsLockedFormat() {
		Event event = simpleEvent();
		Presentation first = event.getPresentations().get(0);
		List<UnitSnapshot> snapshots = snapshots(decompose(event));
		UnitKey booking = UnitKey.booking(event.getId(), first.getId(), "seat-a1");
		UnitKey damaged = UnitKey.booking(event.getId(), first.getId(), "seat-a3");
		Version newer = new Version(1, VERSION, List.of(), "abcdefgh", "Fremd", null, Instant.EPOCH, "save-1",
				false, find(snapshots, booking).payload()).withNewerContent(true);
		UnitSnapshot target = UnitSnapshot.of(booking, newer);
		assertEquals(Status.OK, target.status());
		snapshots = replace(snapshots, target);
		snapshots = replace(snapshots, contentLocked(find(snapshots, damaged), Status.LOCKED_DAMAGED));

		Assembly<Event> assembly = UnitMapper.assembleEvents(snapshots);

		assertEquals(Map.of(booking, Status.LOCKED_FORMAT, damaged, Status.LOCKED_DAMAGED), assembly.locked());
		assertEquals(List.of(), assembly.warnings());
		assertTrue(assembly.allWarnings().contains(StoreMessages.newerFormat(booking.relativePath())));
		assertEquals(List.of(), assembly.items().get(0).getPresentations().get(0).getBookings(),
				"beide gesperrten Buchungen fehlen im Modell");
	}

	/**
	 * Fehlend, {@code null} und {@code []} heißen „nichts verlangt“: Halle, Kopf, Vorstellung und Buchung damit sind
	 * lesbar und nicht gesperrt (das Merkmal kommt wie im Store aus dem Gate).
	 */
	@Test
	void requiresNullOrEmptyIsShownNormally() {
		for (JsonNode nothing : List.<JsonNode>of(MAPPER.nullNode(), MAPPER.createArrayNode())) {
			Event event = simpleEvent();
			List<UnitSnapshot> snapshots = new ArrayList<>();
			for (UnitPayload part : decompose(event)) {
				snapshots.add(gated(part, nothing));
			}
			Hall hall = realisticHall();
			UnitSnapshot hallSnapshot = gated(decompose(hall), nothing);

			Assembly<Event> events = UnitMapper.assembleEvents(snapshots);
			Assembly<Hall> halls = UnitMapper.assembleHalls(List.of(hallSnapshot));

			assertEquals(Map.of(), events.locked(), nothing.toString());
			assertEquals(List.of(), events.warnings(), nothing.toString());
			assertEquals(snapshots.stream().map(UnitSnapshot::unit).collect(Collectors.toSet()), events.shown(),
					"alles gezeigt bei requires " + nothing);
			assertEquals(1, halls.items().size(), nothing.toString());
			assertEquals(Map.of(), halls.locked(), nothing.toString());
		}
	}

	/** Der Stand mit {@code requires} im Payload; „inhaltlich zu neu“ sagt das Gate der App. */
	private static UnitSnapshot gated(UnitPayload part, JsonNode requires) {
		ObjectNode payload = part.payload().deepCopy();
		payload.set("requires", requires);
		boolean newer = ContentRules.GATE.isNewer(part.unit(), payload);
		return new UnitSnapshot(part.unit(), VERSION, newer ? Status.LOCKED_FORMAT : Status.OK, false, payload, newer);
	}

	// <-- Inhaltlich zu neu

	@Test
	void unitsOfOtherTypesAreIgnored() {
		Hall hall = realisticHall();
		Event event = simpleEvent();
		List<UnitSnapshot> all = new ArrayList<>(snapshots(decompose(event)));
		all.add(snapshot(decompose(hall)));

		assertEquals(1, UnitMapper.assembleEvents(all).items().size());
		assertEquals(1, UnitMapper.assembleHalls(all).items().size());
		assertEquals(event.getId(), UnitMapper.assembleEvents(all).items().get(0).getId());
		assertEquals(hall.getId(), UnitMapper.assembleHalls(all).items().get(0).getId());
	}

	// <-- assemble

	// changes -->

	/**
	 * Jede Einheit mit einer eigenen Version, damit sich die Vorgänger in den Changes unterscheiden lassen. Der Kopf trägt
	 * {@code payments}, wie ihn ein Speichervorgang dieser Version schreibt (KARV-199): Sonst schriebe jede Änderung im
	 * Event den Kopf mit.
	 */
	private static Map<UnitKey, UnitSnapshot> baseline(List<UnitPayload> parts) {
		Map<UnitKey, UnitSnapshot> baseline = new HashMap<>();
		int counter = 1;
		for (UnitPayload part : parts) {
			ObjectNode payload = part.unit().type() == UnitType.EVENT
					? HeadRequires.with(part.payload(), Requires.PAYMENTS, true)
					: part.payload();
			baseline.put(part.unit(), Snapshots.snapshot(part.unit(), versionOf(counter++), Status.OK, false, payload));
		}
		return baseline;
	}

	private static VersionId versionOf(int counter) {
		return VersionId.create(1_800_000_000_000L + counter, "abcdefgh", counter);
	}

	/** Alle Einheiten des Bestands wurden angezeigt (der Normalfall: alles war lesbar). */
	private static Set<UnitKey> shown(Map<UnitKey, UnitSnapshot> baseline) {
		return new HashSet<>(baseline.keySet());
	}

	private static void put(Map<UnitKey, UnitSnapshot> baseline, UnitSnapshot snapshot) {
		baseline.put(snapshot.unit(), snapshot);
	}

	private static UnitKey bookingKey(Event event, int presentation, String seatId) {
		return UnitKey.booking(event.getId(), event.getPresentations().get(presentation).getId(), seatId);
	}

	/**
	 * {@link UnitMapper#changes} mit {@code store} als Stand des Versionsspeichers. Die Abfragen lesen die Karte bei jedem
	 * Aufruf, Änderungen an ihr nach dem Bauen zählen also mit.
	 */
	private static List<Change> changes(Map<UnitKey, UnitSnapshot> baseline, Set<UnitKey> shown, List<UnitPayload> units,
			Map<UnitKey, UnitSnapshot> store) {
		return UnitMapper.changes(baseline, shown, units, storeStates(store), eventStates(store), cashRegisterStates(store));
	}

	/** Wie {@link #changes(Map, Set, List, Map)}, der Versionsspeicher kennt genau den Vergleichsstand (nichts zurückgestellt). */
	private static List<Change> changes(Map<UnitKey, UnitSnapshot> baseline, Set<UnitKey> shown, List<UnitPayload> units) {
		return changes(baseline, shown, units, baseline);
	}

	/** Die Stände der genannten Einheiten aus {@code store}, wie {@code SyncService.snapshots(units)}. */
	private static Function<Collection<UnitKey>, Map<UnitKey, UnitSnapshot>> storeStates(Map<UnitKey, UnitSnapshot> store) {
		return units -> {
			Map<UnitKey, UnitSnapshot> found = new HashMap<>();
			for (UnitKey unit : units) {
				if (store.containsKey(unit)) {
					found.put(unit, store.get(unit));
				}
			}
			return found;
		};
	}

	/** Die Stände der Einheiten eines Events aus {@code store}, wie {@code SyncService.eventSnapshots(eventId)}. */
	private static Function<String, Map<UnitKey, UnitSnapshot>> eventStates(Map<UnitKey, UnitSnapshot> store) {
		return eventId -> store.entrySet().stream()
				.filter(entry -> entry.getKey().type() != UnitType.HALL && eventId.equals(entry.getKey().eventId()))
				.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
	}

	/** Die Stände der Kassen eines Events aus {@code store}, wie {@code SyncService.cashRegisterSnapshots(eventId)}. */
	private static Function<String, Map<UnitKey, UnitSnapshot>> cashRegisterStates(Map<UnitKey, UnitSnapshot> store) {
		return eventId -> store.entrySet().stream()
				.filter(entry -> entry.getKey().type() == UnitType.CASH_REGISTER && eventId.equals(entry.getKey().eventId()))
				.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
	}

	@Test
	void unchangedEventYieldsNoChanges() {
		Event event = realisticEvent();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));

		assertEquals(List.of(), changes(baseline, shown(baseline), decompose(event)));
	}

	@Test
	void changedBookingYieldsOneChangeOnItsVersion() {
		Event event = simpleEvent();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		event.getPresentations().get(0).getBookings().get(0).setLastName("Müller-Lüdenscheid");
		List<UnitPayload> units = decompose(event);

		List<Change> changes = changes(baseline, shown(baseline), units);

		UnitKey key = bookingKey(event, 0, "seat-a1");
		assertEquals(1, changes.size());
		Change change = changes.get(0);
		assertEquals(key, change.unit());
		assertEquals(List.of(baseline.get(key).version()), change.parents());
		assertEquals("Müller-Lüdenscheid", change.payload().get("lastName").asText());
		assertFalse(change.deleted());
	}

	@Test
	void newBookingYieldsRootChange() {
		Event event = simpleEvent();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		booking(event.getPresentations().get(1), "seat-b7", "B", 2, 7, "Neu");
		List<UnitPayload> units = decompose(event);

		List<Change> changes = changes(baseline, shown(baseline), units);

		UnitKey key = bookingKey(event, 1, "seat-b7");
		assertEquals(List.of(new Change(key, List.of(), partOf(units, key).payload(), false)), changes);
	}

	@Test
	void unitWithoutVersionInBaselineYieldsRootChange() {
		Event event = simpleEvent();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		UnitKey key = bookingKey(event, 0, "seat-a1");
		put(baseline, noVersion(key, Status.OK));

		List<Change> changes = changes(baseline, shown(baseline), decompose(event));

		assertEquals(1, changes.size());
		assertEquals(key, changes.get(0).unit());
		assertEquals(List.of(), changes.get(0).parents());
		assertFalse(changes.get(0).deleted());
	}

	/** Die Buchung auf seat-a1 hat im Bestand eine unlesbare Version; der Nutzer hat auf dem Sitz verkauft. */
	private static UnitKey unreadableSeatSoldByUser(Event event, Map<UnitKey, UnitSnapshot> baseline) {
		UnitKey key = bookingKey(event, 0, "seat-a1");
		put(baseline, garbled(baseline.get(key), "price"));
		event.getPresentations().get(0).getBookings().get(0).setLastName("Neuer Käufer");
		return key;
	}

	@Test
	void changeOnUnreadableHiddenUnitUnderShownParentHasNoParent() {
		Event event = simpleEvent();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		UnitKey key = unreadableSeatSoldByUser(event, baseline);
		Set<UnitKey> shown = shown(baseline);
		shown.remove(key);

		List<Change> changes = changes(baseline, shown, decompose(event));

		// die unlesbare Version hat der Nutzer nie gesehen: Seine Version tritt gegen sie an, statt auf ihr aufzubauen
		assertEquals(1, changes.size());
		assertEquals(key, changes.get(0).unit());
		assertEquals(List.of(), changes.get(0).parents());
		assertFalse(changes.get(0).deleted());
	}

	@Test
	void changeOnUnreadableUnitUnderHiddenParentBuildsOnIt() {
		Event event = simpleEvent();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		UnitKey key = unreadableSeatSoldByUser(event, baseline);
		Set<UnitKey> shown = shown(baseline);
		shown.remove(key);
		// auch die Vorstellung wurde nicht angezeigt (etwa beim Wiederherstellen): Die Einheit fehlte nur mit ihr
		shown.remove(UnitKey.presentation(event.getId(), event.getPresentations().get(0).getId()));

		List<Change> changes = changes(baseline, shown, decompose(event));

		Change change = changes.stream().filter(c -> c.unit().equals(key)).findFirst().orElseThrow();
		assertEquals(List.of(baseline.get(key).version()), change.parents());
	}

	private static UnitPayload partOf(List<UnitPayload> parts, UnitKey unit) {
		return parts.stream().filter(p -> p.unit().equals(unit)).findFirst().orElseThrow();
	}

	@Test
	void emptiedBookingIsDeleted() {
		Event event = simpleEvent();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		// Buchung ohne Daten taucht in decompose nicht mehr auf
		event.getPresentations().get(0).getBookings().get(0).setLastName(null);
		List<UnitPayload> units = decompose(event);
		UnitKey key = bookingKey(event, 0, "seat-a1");
		assertTrue(units.stream().noneMatch(p -> p.unit().equals(key)));

		List<Change> changes = changes(baseline, shown(baseline), units);

		assertEquals(List.of(new Change(key, List.of(baseline.get(key).version()), null, true)), changes);
	}

	@Test
	void seatChangeDeletesOldAndCreatesNew() {
		Event event = simpleEvent();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		Booking moved = event.getPresentations().get(0).getBookings().get(0);
		moved.setSeatId("seat-a2");
		moved.setSeatNumber(2);
		List<UnitPayload> units = decompose(event);

		List<Change> changes = changes(baseline, shown(baseline), units);

		UnitKey oldKey = bookingKey(event, 0, "seat-a1");
		UnitKey newKey = bookingKey(event, 0, "seat-a2");
		// zuerst die neue Einheit (Reihenfolge von units), danach die Löschung; beide halten den Umzug fest (KARV-93)
		assertEquals(List.of(
				new Change(newKey, List.of(), partOf(units, newKey).payload(), false)
						.withMarks(VersionMarks.NONE.withMovedFrom(oldKey)),
				new Change(oldKey, List.of(baseline.get(oldKey).version()), null, true)
						.withMarks(VersionMarks.NONE.withMovedTo(newKey))),
				changes);
	}

	@Test
	void missingPresentationDeletesOnlyItsHead() {
		Event event = simpleEvent();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		Presentation removed = event.getPresentations().remove(1);
		UnitKey key = UnitKey.presentation(event.getId(), removed.getId());

		List<Change> changes = changes(baseline, shown(baseline), decompose(event));

		// die Buchung der Vorstellung bleibt unberührt und unsichtbar
		assertEquals(List.of(new Change(key, List.of(baseline.get(key).version()), null, true)), changes);
	}

	@Test
	void unitsAreFollowedByDeletionsInKeyOrder() {
		Event event = simpleEvent();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		Presentation first = event.getPresentations().get(0);
		// zuerst seat-a3, dann seat-a1 leeren; die Löschungen kommen trotzdem nach relativePath
		first.getBookings().get(2).setLastName(null);
		first.getBookings().get(0).setLastName(null);
		booking(event.getPresentations().get(1), "seat-b7", "B", 2, 7, "Neu");
		List<UnitPayload> units = decompose(event);

		List<Change> changes = changes(baseline, shown(baseline), units);

		assertEquals(List.of(bookingKey(event, 1, "seat-b7"), bookingKey(event, 0, "seat-a1"),
				bookingKey(event, 0, "seat-a3")), changes.stream().map(Change::unit).toList());
		assertEquals(List.of(false, true, true), changes.stream().map(Change::deleted).toList());
	}

	@Test
	void changesDoNotRelyOnTheOrderOfTheUnits() {
		Event event = simpleEvent();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		event.getPresentations().get(0).getBookings().get(0).setLastName("Neu");
		event.getPresentations().get(1).getBookings().get(1).setLastName(null);
		List<UnitPayload> units = new ArrayList<>(decompose(event));
		Collections.reverse(units);

		List<Change> changes = changes(baseline, shown(baseline), units);

		// auch wenn die Eltern-Einheit erst nach dem Kind in units steht, wird die Löschung gefunden
		assertEquals(Set.of(bookingKey(event, 0, "seat-a1"), bookingKey(event, 1, "seat-a1x")),
				changes.stream().map(Change::unit).collect(Collectors.toSet()));
		assertEquals(List.of(false, true), changes.stream().map(Change::deleted).toList());
	}

	@Test
	void undeletedHeadBuildsOnDeletedVersion() {
		Event event = simpleEvent();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		UnitKey key = UnitKey.presentation(event.getId(), event.getPresentations().get(0).getId());
		UnitSnapshot deleted = withState(baseline.get(key), Status.OK, true);
		put(baseline, deleted);

		List<Change> changes = changes(baseline, shown(baseline), decompose(event));

		// die Löschversion ist der Vorgänger; die unveränderten Buchungen brauchen nichts
		assertEquals(1, changes.size());
		assertEquals(key, changes.get(0).unit());
		assertEquals(List.of(deleted.version()), changes.get(0).parents());
		assertFalse(changes.get(0).deleted());
		assertNotNull(changes.get(0).payload());
	}

	@Test
	void deletedUnitInBaselineIsNotDeletedAgain() {
		Event event = simpleEvent();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		Presentation removed = event.getPresentations().remove(1);
		UnitKey key = UnitKey.presentation(event.getId(), removed.getId());
		put(baseline, withState(baseline.get(key), Status.OK, true));
		put(baseline, noVersion(bookingKey(event, 0, "seat-a2"), Status.OK));

		assertEquals(List.of(), changes(baseline, shown(baseline), decompose(event)));
	}

	@Test
	void headAndHallAreNeverDeletedByChanges() {
		Event event = simpleEvent();
		Hall hall = realisticHall();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		put(baseline, snapshot(decompose(hall)));

		List<UnitPayload> other = decompose(realisticEvent());

		// units ohne Kopf und Halle, aber nicht leer: weder Kopf noch Halle noch Vorstellungen werden gelöscht
		List<Change> changes = changes(baseline, shown(baseline), other);

		assertEquals(other.stream().map(UnitPayload::unit).toList(), changes.stream().map(Change::unit).toList());
		assertTrue(changes.stream().noneMatch(Change::deleted));
		assertEquals(List.of(), changes(baseline, shown(baseline), List.of()));
	}

	@Test
	void unreadableBookingIsNotDeleted() {
		Event event = simpleEvent();
		List<UnitSnapshot> snapshots = new ArrayList<>(snapshots(decompose(event)));
		// der Inhalt von seat-a1 sagt, er gehöre auf seat-a3: Status OK, echte Version, aber nicht anzeigbar
		UnitKey broken = bookingKey(event, 0, "seat-a1");
		ObjectNode payload = find(snapshots, broken).payload().deepCopy();
		payload.put("seatId", "seat-a3");
		snapshots = replace(snapshots, Snapshots.snapshot(broken, VERSION, Status.OK, false, payload));
		Map<UnitKey, UnitSnapshot> baseline = new HashMap<>();
		snapshots.forEach(s -> baseline.put(s.unit(), s));

		Assembly<Event> assembly = UnitMapper.assembleEvents(snapshots);
		Event loaded = assembly.items().get(0);
		loaded.setName("Umbenannt");

		assertEquals(1, assembly.warnings().size());
		assertFalse(assembly.shown().contains(broken));
		List<Change> changes = changes(baseline, assembly.shown(), decompose(loaded));
		assertEquals(List.of(UnitKey.event(event.getId())), changes.stream().map(Change::unit).toList());
		assertFalse(changes.get(0).deleted());
	}

	@Test
	void unreadablePresentationIsNotDeleted() {
		Event event = simpleEvent();
		List<UnitSnapshot> snapshots = new ArrayList<>(snapshots(decompose(event)));
		UnitKey broken = UnitKey.presentation(event.getId(), event.getPresentations().get(0).getId());
		snapshots = replace(snapshots, garbled(find(snapshots, broken), "bookings"));
		Map<UnitKey, UnitSnapshot> baseline = new HashMap<>();
		snapshots.forEach(s -> baseline.put(s.unit(), s));

		Assembly<Event> assembly = UnitMapper.assembleEvents(snapshots);
		Event loaded = assembly.items().get(0);
		loaded.setName("Umbenannt");

		assertEquals(1, assembly.warnings().size());
		assertFalse(assembly.shown().contains(broken));
		// die Buchungen der unlesbaren Vorstellung sind Waisen und nicht angezeigt
		assertFalse(assembly.shown().contains(bookingKey(event, 0, "seat-a1")));
		List<Change> changes = changes(baseline, assembly.shown(), decompose(loaded));
		assertEquals(List.of(UnitKey.event(event.getId())), changes.stream().map(Change::unit).toList());
	}

	@Test
	void lockedUnreadableUnitDoesNotBlockSave() {
		Event event = simpleEvent();
		List<UnitSnapshot> snapshots = new ArrayList<>(snapshots(decompose(event)));
		UnitKey broken = bookingKey(event, 0, "seat-a1");
		snapshots = replace(snapshots, withState(garbled(find(snapshots, broken), "price"), Status.LOCKED_DAMAGED, false));
		Map<UnitKey, UnitSnapshot> baseline = new HashMap<>();
		snapshots.forEach(s -> baseline.put(s.unit(), s));

		Assembly<Event> assembly = UnitMapper.assembleEvents(snapshots);
		Event loaded = assembly.items().get(0);
		loaded.setName("Umbenannt");

		assertFalse(assembly.shown().contains(broken));
		// die gesperrte, unlesbare Einheit wird weder gelöscht noch blockiert sie die Speicherung
		List<Change> changes = changes(baseline, assembly.shown(), decompose(loaded));
		assertEquals(List.of(UnitKey.event(event.getId())), changes.stream().map(Change::unit).toList());
	}

	@Test
	void assemblyListsTheShownUnits() {
		Event event = simpleEvent();
		Hall hall = realisticHall();

		Assembly<Event> events = UnitMapper.assembleEvents(snapshots(decompose(event)));
		Assembly<Hall> halls = UnitMapper.assembleHalls(List.of(snapshot(decompose(hall))));

		assertEquals(new HashSet<>(decompose(event).stream().map(UnitPayload::unit).toList()), events.shown());
		assertEquals(Set.of(UnitKey.hall(hall.getId())), halls.shown());
	}

	@Test
	void unitNotShownIsNotDeleted() {
		Event event = simpleEvent();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		UnitKey key = bookingKey(event, 0, "seat-a1");
		event.getPresentations().get(0).getBookings().get(0).setLastName(null);
		Set<UnitKey> shown = shown(baseline);

		// vom Nutzer geleert und angezeigt: Löschung; nicht angezeigt: keine
		assertEquals(1, changes(baseline, shown, decompose(event)).size());
		shown.remove(key);
		assertEquals(List.of(), changes(baseline, shown, decompose(event)));
	}

	@Test
	void lockedUnitRejectsWholeSave() {
		Event event = simpleEvent();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		UnitKey damaged = bookingKey(event, 0, "seat-a1");
		put(baseline, withState(baseline.get(damaged), Status.LOCKED_DAMAGED, false));
		UnitKey newer = bookingKey(event, 0, "seat-a3");
		put(baseline, withState(baseline.get(newer), Status.LOCKED_FORMAT, false));
		Presentation first = event.getPresentations().get(0);
		first.getBookings().get(2).setLastName("Geändert");
		booking(event.getPresentations().get(1), "seat-b7", "B", 2, 7, "Neu");

		// nur die gesperrte, geänderte Einheit: die ganze Speicherung scheitert
		LockedUnitException e = assertThrows(LockedUnitException.class,
				() -> changes(baseline, shown(baseline), decompose(event)));
		assertEquals(StoreMessages.newerFormat(newer.relativePath()), e.getMessage());

		// gelöscht werden zählt als Berühren
		first.getBookings().get(0).setLastName(null);
		first.getBookings().get(2).setLastName("Meier");
		e = assertThrows(LockedUnitException.class, () -> changes(baseline, shown(baseline), decompose(event)));
		assertEquals(StoreMessages.damaged(damaged.relativePath()), e.getMessage());
	}

	@Test
	void waitingUnitRejectsWholeSave() {
		Event event = simpleEvent();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		UnitKey key = bookingKey(event, 0, "seat-a1");
		put(baseline, withState(baseline.get(key), Status.WAITING, false));
		event.getPresentations().get(0).getBookings().get(0).setLastName("Geändert");

		LockedUnitException e = assertThrows(LockedUnitException.class,
				() -> changes(baseline, shown(baseline), decompose(event)));

		assertEquals(key.relativePath() + " wartet noch auf eine Datei aus dem gemeinsamen Ordner. "
				+ "Es wurde nichts gespeichert.", e.getMessage());
	}

	@Test
	void lockedUnitWithoutVersionRejectsNewUnit() {
		Event event = simpleEvent();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		UnitKey key = bookingKey(event, 0, "seat-a1");
		put(baseline, noVersion(key, Status.LOCKED_DAMAGED));

		LockedUnitException e = assertThrows(LockedUnitException.class,
				() -> changes(baseline, shown(baseline), decompose(event)));

		assertEquals(StoreMessages.damaged(key.relativePath()), e.getMessage());
	}

	/**
	 * Der Vergleichsstand kennt die Einheit inhaltlich gesperrt mit Zustand {@code OK} (ein ausstehendes rohes Zurücksetzen,
	 * etwa beim Wiederherstellen in den Vergleichsstand geholt): Das Modell darf nicht über sie schreiben, SYS-009 mit der
	 * Einheit (KARV-135).
	 */
	@Test
	void contentLockedUnitWithStatusOkRejectsWholeSave() {
		Event event = simpleEvent();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		UnitKey key = bookingKey(event, 0, "seat-a1");
		UnitSnapshot known = baseline.get(key);
		put(baseline, new UnitSnapshot(key, known.version(), Status.OK, false, known.payload(), true));
		event.getPresentations().get(0).getBookings().get(0).setLastName("Wiederhergestellt");

		LockedUnitException e = assertThrows(LockedUnitException.class,
				() -> changes(baseline, shown(baseline), decompose(event)));

		assertEquals(StoreMessages.newerFormat(key.relativePath()), e.getMessage());
	}

	/** Der Stand mit inhaltlich zu neuem Kopf ({@code contentLocked}), wie ihn der Index nach einem neueren Programm kennt. */
	private static UnitSnapshot contentLocked(UnitSnapshot snapshot) {
		return new UnitSnapshot(snapshot.unit(), snapshot.version(), Status.LOCKED_FORMAT, false, snapshot.payload(), true);
	}

	/**
	 * Unberührte gesperrte und wartende Buchungen blockieren das Speichern nicht, auch nicht eine gesperrte Buchung unter
	 * einer Vorstellung, die im Versionsspeicher schon gelöscht ist: 1.1 zeigt sie nie (KARV-135). Hier löscht der Nutzer
	 * genau diese Vorstellung, während ihre fremde Löschung noch zurückgestellt ist (der Vergleichsstand kennt sie lebend);
	 * die Prüfung der gesperrten Kinder übergeht die Buchung wegen ihres gelöschten Vorfahren. Das Löschen einer
	 * Vorstellung, die auch im Versionsspeicher lebt, mit gesperrtem Kind prüft
	 * {@link #deletingPresentationWithLockedChildInStoreIsRejected}.
	 */
	@Test
	void untouchedLockedUnitDoesNotBlock() {
		Event event = simpleEvent();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		put(baseline, withState(baseline.get(bookingKey(event, 0, "seat-a1")), Status.LOCKED_DAMAGED, false));
		put(baseline, withState(baseline.get(bookingKey(event, 0, "seat-a3")), Status.WAITING, false));
		Map<UnitKey, UnitSnapshot> store = new HashMap<>(baseline);
		UnitKey belowDeleted = bookingKey(event, 1, "seat-a1x");
		Presentation deleted = event.getPresentations().remove(1);
		UnitKey deletedKey = UnitKey.presentation(event.getId(), deleted.getId());
		put(store, withState(store.get(deletedKey), Status.OK, true));
		put(store, contentLocked(store.get(belowDeleted)));
		event.getPresentations().get(0).setName("Freitagabend");

		List<Change> changes = changes(baseline, shown(baseline), decompose(event), store);

		assertEquals(List.of(UnitKey.presentation(event.getId(), event.getPresentations().get(0).getId()), deletedKey),
				changes.stream().map(Change::unit).toList());
		assertTrue(changes.get(1).deleted());
	}

	/**
	 * Die gesperrte Buchung liegt nur im Index (eine fremde, zurückgestellte Buchung), nicht im Vergleichsstand: Das Löschen
	 * ihrer angezeigten Vorstellung scheitert trotzdem, sonst verschwände sie still. Neueres Format geht vor beschädigt.
	 */
	@Test
	void deletingPresentationWithLockedChildInStoreIsRejected() {
		Event event = simpleEvent();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		Map<UnitKey, UnitSnapshot> store = new HashMap<>(baseline);
		UnitKey foreign = bookingKey(event, 1, "seat-x9");
		put(store, contentLocked(Snapshots.snapshot(foreign, versionOf(99), Status.OK, false, MAPPER.createObjectNode())));
		UnitKey damaged = bookingKey(event, 1, "seat-a1x");
		put(store, withState(store.get(damaged), Status.LOCKED_DAMAGED, false));
		event.getPresentations().remove(1);

		LockedUnitException format = assertThrows(LockedUnitException.class,
				() -> changes(baseline, shown(baseline), decompose(event), store));
		store.remove(foreign);
		LockedUnitException broken = assertThrows(LockedUnitException.class,
				() -> changes(baseline, shown(baseline), decompose(event), store));

		// dieselben Texte wie die Prüfung vor dem Löschen (StoreEventRepository#requireNothingLockedUnder)
		assertEquals(StoreMessages.lockedBelow("Samstag", Status.LOCKED_FORMAT), format.getMessage());
		assertEquals(StoreMessages.lockedBelow("Samstag", Status.LOCKED_DAMAGED), broken.getMessage());
		store.remove(damaged);
		assertEquals(1, changes(baseline, shown(baseline), decompose(event), store).size(),
				"ohne gesperrtes Kind wird die Vorstellung gelöscht");
	}

	/**
	 * Ein Kind mit Zustand {@code OK}, dessen aktueller Stand inhaltlich zu neu ist (ein ausstehendes rohes Zurücksetzen),
	 * fehlt im Modell wie jede gesperrte Einheit: Das Löschen seiner Vorstellung scheitert mit SYS-009.
	 */
	@Test
	void deletingPresentationWithContentLockedOkChildIsRejected() {
		Event event = simpleEvent();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		Map<UnitKey, UnitSnapshot> store = new HashMap<>(baseline);
		UnitKey child = bookingKey(event, 1, "seat-a1x");
		UnitSnapshot known = store.get(child);
		put(store, new UnitSnapshot(child, known.version(), Status.OK, false, known.payload(), true));
		event.getPresentations().remove(1);

		LockedUnitException e = assertThrows(LockedUnitException.class,
				() -> changes(baseline, shown(baseline), decompose(event), store));

		assertEquals(StoreMessages.lockedBelow("Samstag", Status.LOCKED_FORMAT), e.getMessage());
	}

	/**
	 * Hat der Index die Vorstellung nicht lesbar (ohne Inhalt), nennt die Meldung sie mit ihrer Bezeichnung, ohne eine mit
	 * ihrem Pfad.
	 */
	@Test
	void lockedBelowNamesAnUnreadablePresentationByItsPath() {
		Event event = simpleEvent();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		Map<UnitKey, UnitSnapshot> store = new HashMap<>(baseline);
		UnitKey child = bookingKey(event, 1, "seat-a1x");
		put(store, contentLocked(store.get(child)));
		Presentation removed = event.getPresentations().remove(1);
		UnitKey presentation = UnitKey.presentation(event.getId(), removed.getId());
		UnitSnapshot known = store.get(presentation);
		put(store, new UnitSnapshot(presentation, known.version(), Status.OK, false, null, false));

		LockedUnitException e = assertThrows(LockedUnitException.class,
				() -> changes(baseline, shown(baseline), decompose(event), store));

		assertEquals(StoreMessages.lockedBelow(presentation.relativePath(), Status.LOCKED_FORMAT), e.getMessage());
	}

	/**
	 * Lebt ein gelöschter Kopf wieder auf, räumt das Speichern seine alten Vorstellungen; eine gesperrte Buchung darunter hat
	 * einen gelöschten Vorfahren (den Kopf im Versionsspeicher), war nie zu sehen und blockiert das Räumen nicht.
	 */
	@Test
	void lockedUnitBelowDeletedHeadDoesNotBlockTheCleanupOfARevival() {
		Event event = simpleEvent();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		UnitKey head = UnitKey.event(event.getId());
		put(baseline, withState(baseline.get(head), Status.OK, true));
		UnitKey locked = bookingKey(event, 1, "seat-a1x");
		put(baseline, contentLocked(baseline.get(locked)));
		Presentation old = event.getPresentations().remove(1);

		List<Change> changes = changes(baseline, shown(baseline), decompose(event));

		Change cleanup = changes.get(0);
		assertEquals(UnitKey.presentation(event.getId(), old.getId()), cleanup.unit());
		assertTrue(cleanup.deleted());
		assertFalse(changes.stream().anyMatch(change -> change.unit().equals(locked)));
	}

	/**
	 * Der Vergleichsstand kennt den Kopf lesbar, der Index inhaltlich zu neu (das Live-Update ist zurückgestellt): Eine
	 * Vorstellung und eine Buchung darunter lassen sich nicht speichern (SYS-009 mit dem Kopf).
	 */
	@Test
	void presentationUnderContentLockedHeadIsNotSaved() {
		Event event = simpleEvent();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		Map<UnitKey, UnitSnapshot> store = new HashMap<>(baseline);
		UnitKey head = UnitKey.event(event.getId());
		put(store, contentLocked(baseline.get(head)));
		event.getPresentations().get(1).setName("Samstagabend");

		LockedUnitException presentation = assertThrows(LockedUnitException.class,
				() -> changes(baseline, shown(baseline), decompose(event), store));
		event.getPresentations().get(1).setName("Samstag");
		event.getPresentations().get(0).getBookings().get(0).setLastName("Geändert");
		LockedUnitException booking = assertThrows(LockedUnitException.class,
				() -> changes(baseline, shown(baseline), decompose(event), store));

		assertEquals(StoreMessages.newerFormat(head.relativePath()), presentation.getMessage());
		assertEquals(StoreMessages.newerFormat(head.relativePath()), booking.getMessage());
	}

	/**
	 * Nur {@code contentLocked} an einem Vorfahren sperrt die Kinder: Eine beschädigte Vorstellung und ein Kopf mit
	 * neuerem Envelope-Format (ein älterer Stand wird angezeigt) lassen ihre Kinder speichern.
	 */
	@Test
	void damagedOrFormatLockedAncestorDoesNotBlockChildren() {
		Event event = simpleEvent();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		Map<UnitKey, UnitSnapshot> store = new HashMap<>(baseline);
		UnitKey head = UnitKey.event(event.getId());
		UnitKey presentation = UnitKey.presentation(event.getId(), event.getPresentations().get(0).getId());
		put(store, withState(baseline.get(head), Status.LOCKED_FORMAT, false));
		put(store, withState(baseline.get(presentation), Status.LOCKED_DAMAGED, false));
		event.getPresentations().get(0).getBookings().get(0).setLastName("Geändert");

		List<Change> changes = changes(baseline, shown(baseline), decompose(event), store);

		assertEquals(List.of(bookingKey(event, 0, "seat-a1")), changes.stream().map(Change::unit).toList());
	}

	/** Ein eigener Inhalt, den die Inhaltsprüfung für zu neu hält, wird nicht geschrieben (SYS-009 mit der Einheit). */
	@Test
	void ownPayloadTheGateCallsNewerIsRejected() {
		Event event = simpleEvent();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		Booking changed = event.getPresentations().get(0).getBookings().get(0);
		changed.setLastName("Geändert");
		changed.getUnknown().put("requires", MAPPER.createArrayNode().add("x-test-merkmal"));

		LockedUnitException e = assertThrows(LockedUnitException.class,
				() -> changes(baseline, shown(baseline), decompose(event)));

		assertEquals(StoreMessages.newerFormat(bookingKey(event, 0, "seat-a1").relativePath()), e.getMessage());
	}

	/** Scheitert die Inhaltsprüfung selbst, ist das ein Programmfehler: keine SYS-009, Log auf SEVERE. */
	@Test
	void throwingGateOnOwnPayloadIsAProgramError() {
		Event event = simpleEvent();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		event.getPresentations().get(0).getBookings().get(0).setLastName("Geändert");
		ContentGate throwing = new ContentGate() {
			@Override
			public boolean isNewer(UnitKey unit, ObjectNode payload) {
				throw new IllegalArgumentException("x-test-fehler");
			}

			@Override
			public String rulesId() {
				return "x-test";
			}
		};
		Logger logger = Logger.getLogger(UnitMapper.class.getName());
		List<LogRecord> records = new ArrayList<>();
		Handler handler = new Handler() {
			@Override
			public void publish(LogRecord record) {
				records.add(record);
			}

			@Override
			public void flush() {
			}

			@Override
			public void close() {
			}
		};
		boolean parentHandlers = logger.getUseParentHandlers();
		logger.addHandler(handler);
		logger.setUseParentHandlers(false);
		IllegalStateException e;
		try {
			e = assertThrows(IllegalStateException.class, () -> UnitMapper.changes(baseline, shown(baseline),
					decompose(event), storeStates(baseline), eventStates(baseline), cashRegisterStates(baseline), throwing));
		} finally {
			logger.removeHandler(handler);
			logger.setUseParentHandlers(parentHandlers);
		}

		assertFalse(e.getMessage().startsWith("SYS-009"), e.getMessage());
		assertEquals("x-test-fehler", e.getCause().getMessage());
		assertEquals(1, records.size());
		assertEquals(Level.SEVERE, records.get(0).getLevel());
	}

	@Test
	void changesDoNotChangeBaselineOrUnits() {
		Event event = simpleEvent();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		Map<UnitKey, ObjectNode> before = new HashMap<>();
		baseline.forEach((k, s) -> before.put(k, s.payload().deepCopy()));
		event.getPresentations().get(0).getBookings().get(0).setLastName("Geändert");

		changes(baseline, shown(baseline), decompose(event));

		baseline.forEach((k, s) -> assertEquals(before.get(k), s.payload()));
	}

	@Test
	void deletionBuildsOnTheCurrentVersion() {
		Hall hall = realisticHall();
		UnitSnapshot snapshot = snapshot(decompose(hall));

		Change change = UnitMapper.deletion(snapshot);

		assertEquals(new Change(UnitKey.hall(hall.getId()), List.of(VERSION), null, true), change);
	}

	// <-- changes

	// comparable -->

	@Test
	void comparableOfEventHeadHasNoPresentations() {
		Event event = simpleEvent();
		UnitSnapshot head = snapshot(decompose(event).get(0));

		ObjectNode comparable = UnitMapper.comparable(head);

		assertNotNull(comparable);
		assertFalse(comparable.has("presentations"), "der Kopf trägt die Vorstellungen nicht");
		assertEquals(head.payload(), comparable);
	}

	@Test
	void comparableHeadDropsCashRegistersAndRequires() {
		Event event = eventWithCashRegisters();
		ObjectNode raw = UnitMapper.normalize(event);
		raw.putArray("requires").add("cashRegisters");
		UnitSnapshot head = Snapshots.snapshot(UnitKey.event(event.getId()), VERSION, Status.OK, false, raw);

		ObjectNode comparable = UnitMapper.comparable(head);

		assertNotNull(comparable);
		assertFalse(comparable.has("cashRegisters"), "der Kopf trägt die Kassen nicht");
		assertFalse(comparable.has("presentations"));
		assertFalse(comparable.has("requires"), "requires macht den Kopf nicht lokal verändert");
		assertEquals(decompose(event).get(0).payload(), comparable);
	}

	@Test
	void comparableOfPresentationHasNoBookings() {
		Event event = simpleEvent();
		UnitKey key = UnitKey.presentation(event.getId(), event.getPresentations().get(0).getId());
		UnitSnapshot presentation = snapshot(partOf(decompose(event), key));

		ObjectNode comparable = UnitMapper.comparable(presentation);

		assertNotNull(comparable);
		assertFalse(comparable.has("bookings"), "die Vorstellung trägt die Buchungen nicht");
		assertEquals(presentation.payload(), comparable);
	}

	@Test
	void comparableOfUnreadableUnitIsNull() {
		Event event = simpleEvent();
		UnitKey key = bookingKey(event, 0, "seat-a1");
		UnitSnapshot booking = snapshot(partOf(decompose(event), key));

		assertEquals(null, UnitMapper.comparable(garbled(booking, "price")));
	}

	@Test
	void comparableFollowsTheModelForExtraMissingAndDiscardedFields() {
		Event event = simpleEvent();
		UnitKey key = bookingKey(event, 0, "seat-a1");
		UnitPayload part = partOf(decompose(event), key);
		ObjectNode raw = part.payload().deepCopy();
		raw.put("x-test-neu", 1);
		raw.remove("email");

		ObjectNode comparable = UnitMapper.comparable(Snapshots.snapshot(key, VERSION, Status.OK, false, raw));

		assertEquals(part.payload().get("email"), comparable.get("email"), "das fehlende Feld hat den Wert des Modells");
		assertEquals(1, comparable.get("x-test-neu").asInt(), "das unbekannte Feld bleibt erhalten");
	}

	@Test
	void sameAsModelComparesRawFirst() {
		Event event = simpleEvent();
		UnitKey key = bookingKey(event, 0, "seat-a1");
		ObjectNode model = partOf(decompose(event), key).payload();
		// ein Payload, den das Modell nicht lesen kann: nur der rohe Vergleich kann ihn als gleich erkennen
		ObjectNode unreadable = model.deepCopy();
		unreadable.set("price", MAPPER.createObjectNode().put("kaputt", true));
		UnitSnapshot snapshot = Snapshots.snapshot(key, VERSION, Status.OK, false, unreadable);
		assertEquals(null, UnitMapper.comparable(snapshot));

		assertTrue(UnitMapper.sameAsModel(unreadable, snapshot));
		assertFalse(UnitMapper.sameAsModel(model, snapshot));
	}

	@Test
	void sameAsModelUsesTheRoundTripWhenTheRawPayloadsDiffer() {
		Event event = simpleEvent();
		UnitKey key = bookingKey(event, 0, "seat-a1");
		ObjectNode model = partOf(decompose(event), key).payload();
		ObjectNode raw = model.deepCopy();
		raw.remove("email");
		UnitSnapshot snapshot = Snapshots.snapshot(key, VERSION, Status.OK, false, raw);

		assertTrue(UnitMapper.sameAsModel(model, snapshot));

		ObjectNode changed = model.deepCopy();
		changed.put("lastName", "Anders");
		assertFalse(UnitMapper.sameAsModel(changed, snapshot));
	}

	@Test
	void changesWritesNothingForUnitWithExtraMissingOrDiscardedField() {
		Event event = simpleEvent();
		Hall hall = new Hall("66666666-6666-6666-6666-666666666666");
		hall.addSeatingPlan().addTable(hall.getSeatingPlans().get(0).addRow()).addSeat();
		List<UnitPayload> stored = new ArrayList<>(decompose(event));
		stored.add(decompose(hall));
		Map<UnitKey, UnitSnapshot> baseline = baseline(stored);

		// Kopf mit Zusatzfeld, Buchung ohne ein Feld, Halle mit verworfener Sitzhöhe (so, wie eine andere Version sie schrieb)
		baseline.get(UnitKey.event(event.getId())).payload().put("x-test-neu", 1);
		baseline.get(bookingKey(event, 0, "seat-a1")).payload().remove("email");
		ObjectNode plan = (ObjectNode) baseline.get(UnitKey.hall(hall.getId())).payload().get("seatingPlans").get(0);
		((ObjectNode) plan.get("tables").get(0).get("seats").get(0)).put("height", 30.0);

		// das Modell, wie dieses Programm es aus diesen Dateien lädt
		UnitKey hallKey = UnitKey.hall(hall.getId());
		List<UnitSnapshot> eventFiles = baseline.values().stream().filter(s -> s.unit().type() != UnitType.HALL).toList();
		List<UnitPayload> units = new ArrayList<>(decompose(UnitMapper.assembleEvents(eventFiles).items().get(0)));
		units.add(decompose(UnitMapper.assembleHalls(List.of(baseline.get(hallKey))).items().get(0)));
		assertEquals(1, units.get(0).payload().get("x-test-neu").asInt(), "das Modell trägt das Zusatzfeld");

		assertEquals(List.of(), changes(baseline, shown(baseline), units));
	}

	@Test
	void changesWritesAChangedUnitDespiteFormatDifferences() {
		Event event = simpleEvent();
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		UnitKey key = bookingKey(event, 0, "seat-a1");
		baseline.get(key).payload().put("x-test-neu", 1);
		baseline.get(UnitKey.event(event.getId())).payload().put("x-test-neu", 1);
		Event loaded = UnitMapper.assembleEvents(new ArrayList<>(baseline.values())).items().get(0);
		loaded.getPresentations().get(0).getBookings().get(0).setLastName("Anders");

		List<Change> changes = changes(baseline, shown(baseline), decompose(loaded));

		assertEquals(List.of(key), changes.stream().map(Change::unit).toList());
	}

	// <-- comparable

	// Umzüge (KARV-93) -->

	/** Die Angaben der Änderung an dieser Einheit. */
	private static VersionMarks marksOf(List<Change> changes, UnitKey unit) {
		return changes.stream().filter(change -> change.unit().equals(unit)).findFirst().orElseThrow().marks();
	}

	/** Die Buchung mit diesem Nachnamen in der Vorstellung. */
	private static Booking named(Event event, int presentation, String lastName) {
		return event.getPresentations().get(presentation).getBookings().stream()
				.filter(booking -> lastName.equals(booking.getLastName())).findFirst().orElseThrow();
	}

	private static List<Change> changesAfter(Event event, Runnable edit) {
		Map<UnitKey, UnitSnapshot> baseline = baseline(decompose(event));
		edit.run();
		return changes(baseline, shown(baseline), decompose(event));
	}

	@Test
	void moveMarksSourceAndTarget() {
		Event event = simpleEvent();
		List<Change> changes = changesAfter(event, () -> named(event, 0, "Müller").setSeatId("seat-a9"));

		UnitKey a1 = bookingKey(event, 0, "seat-a1");
		UnitKey a9 = bookingKey(event, 0, "seat-a9");
		assertEquals(new VersionMarks(a9, null, false), marksOf(changes, a1));
		assertEquals(new VersionMarks(null, a1, false), marksOf(changes, a9));
	}

	@Test
	void assignmentFromUnassignedMarksBoth() {
		Event event = simpleEvent();
		Booking mueller = named(event, 0, "Müller");
		mueller.setSeatId(null);
		mueller.setUnassigned(true);
		UnitKey unassigned = UnitKey.unassignedBooking(event.getId(), event.getPresentations().get(0).getId(),
				mueller.getId());

		List<Change> changes = changesAfter(event, () -> {
			mueller.setUnassigned(false);
			mueller.setSeatId("seat-a9");
		});

		UnitKey a9 = bookingKey(event, 0, "seat-a9");
		assertTrue(changes.stream().anyMatch(change -> change.unit().equals(unassigned) && change.deleted()));
		assertEquals(new VersionMarks(a9, null, false), marksOf(changes, unassigned));
		assertEquals(new VersionMarks(null, unassigned, false), marksOf(changes, a9));
	}

	@Test
	void replacementMarksMovedToOnTheNewContent() {
		Event event = simpleEvent();
		List<Change> changes = changesAfter(event, () -> {
			named(event, 0, "Müller").setSeatId("seat-a9");
			booking(event.getPresentations().get(0), "seat-a1", "A", 1, 1, "Neu");
		});

		UnitKey a1 = bookingKey(event, 0, "seat-a1");
		UnitKey a9 = bookingKey(event, 0, "seat-a9");
		assertEquals("Neu", changes.stream().filter(change -> change.unit().equals(a1)).findFirst().orElseThrow()
				.payload().get("lastName").asText());
		assertEquals(new VersionMarks(a9, null, false), marksOf(changes, a1));
		assertEquals(new VersionMarks(null, a1, false), marksOf(changes, a9));
	}

	@Test
	void swapMarksBothDirections() {
		Event event = simpleEvent();
		List<Change> changes = changesAfter(event, () -> {
			named(event, 0, "Müller").setSeatId("seat-a3");
			named(event, 0, "Meier").setSeatId("seat-a1");
		});

		UnitKey a1 = bookingKey(event, 0, "seat-a1");
		UnitKey a3 = bookingKey(event, 0, "seat-a3");
		assertEquals(new VersionMarks(a3, a3, false), marksOf(changes, a1));
		assertEquals(new VersionMarks(a1, a1, false), marksOf(changes, a3));
	}

	/** Verkauft den leeren Sitz a2 der ersten Vorstellung an "Schulz": das mittlere Glied von Kette und Ring (KARV-140). */
	private static void sellMiddleSeat(Event event) {
		event.getPresentations().get(0).getBookings().stream().filter(booking -> "seat-a2".equals(booking.getSeatId()))
				.findFirst().orElseThrow().setLastName("Schulz");
	}

	/** KARV-140, Kette: Müller a1→a2, Schulz a2→a3 (frei). Das mittlere Glied trägt beide Vermerke, die Enden je einen. */
	@Test
	void chainMarksEveryLink() {
		Event event = simpleEvent();
		sellMiddleSeat(event);
		event.getPresentations().get(0).getBookings().remove(named(event, 0, "Meier"));
		List<Change> changes = changesAfter(event, () -> {
			named(event, 0, "Müller").setSeatId("seat-a2");
			named(event, 0, "Schulz").setSeatId("seat-a3");
		});

		UnitKey a1 = bookingKey(event, 0, "seat-a1");
		UnitKey a2 = bookingKey(event, 0, "seat-a2");
		UnitKey a3 = bookingKey(event, 0, "seat-a3");
		assertEquals(new VersionMarks(a2, null, false), marksOf(changes, a1));
		assertEquals(new VersionMarks(a3, a1, false), marksOf(changes, a2));
		assertEquals(new VersionMarks(null, a2, false), marksOf(changes, a3));
	}

	/**
	 * KARV-140, Ring: Müller a1→a2, Schulz a2→a3, Meier a3→a1. Jede Einheit nennt, wohin ihre Buchung ging und woher die
	 * neue kam.
	 */
	@Test
	void ringOverThreeSeatsMarksEveryUnitBothWays() {
		Event event = simpleEvent();
		sellMiddleSeat(event);
		List<Change> changes = changesAfter(event, () -> {
			named(event, 0, "Müller").setSeatId("seat-a2");
			named(event, 0, "Schulz").setSeatId("seat-a3");
			named(event, 0, "Meier").setSeatId("seat-a1");
		});

		UnitKey a1 = bookingKey(event, 0, "seat-a1");
		UnitKey a2 = bookingKey(event, 0, "seat-a2");
		UnitKey a3 = bookingKey(event, 0, "seat-a3");
		assertEquals(new VersionMarks(a2, a3, false), marksOf(changes, a1));
		assertEquals(new VersionMarks(a3, a1, false), marksOf(changes, a2));
		assertEquals(new VersionMarks(a1, a2, false), marksOf(changes, a3));
	}

	@Test
	void cancellationHasNoMarks() {
		Event event = simpleEvent();
		List<Change> changes = changesAfter(event,
				() -> event.getPresentations().get(0).getBookings().remove(named(event, 0, "Müller")));

		assertTrue(marksOf(changes, bookingKey(event, 0, "seat-a1")).isNone());
	}

	@Test
	void cancellationAndResaleHasNoMarks() {
		Event event = simpleEvent();
		List<Change> changes = changesAfter(event, () -> {
			event.getPresentations().get(0).getBookings().remove(named(event, 0, "Müller"));
			booking(event.getPresentations().get(0), "seat-a1", "A", 1, 1, "Neu");
		});

		assertTrue(marksOf(changes, bookingKey(event, 0, "seat-a1")).isNone());
	}

	@Test
	void editHasNoMarks() {
		Event event = simpleEvent();
		List<Change> changes = changesAfter(event, () -> named(event, 0, "Müller").setComment("Rollator"));

		assertTrue(marksOf(changes, bookingKey(event, 0, "seat-a1")).isNone());
	}

	@Test
	void noMoveAcrossPresentations() {
		Event event = simpleEvent();
		Booking mueller = named(event, 0, "Müller");
		List<Change> changes = changesAfter(event, () -> {
			event.getPresentations().get(0).getBookings().remove(mueller);
			booking(event.getPresentations().get(1), "seat-b9", "B", 1, 9, "Müller").setId(mueller.getId());
		});

		assertTrue(marksOf(changes, bookingKey(event, 0, "seat-a1")).isNone());
		assertTrue(marksOf(changes, bookingKey(event, 1, "seat-b9")).isNone());
	}

	@Test
	void ambiguousMoveIsAssignedByPathWithWarning() {
		Event event = simpleEvent();
		Booking mueller = named(event, 0, "Müller");
		Logger logger = Logger.getLogger(UnitMapper.class.getName());
		List<String> warnings = new ArrayList<>();
		Handler handler = new Handler() {
			@Override
			public void publish(LogRecord record) {
				if (record.getMessage().contains("mehrdeutig")) {
					warnings.add(record.getMessage());
				}
			}

			@Override
			public void flush() {
			}

			@Override
			public void close() {
			}
		};
		logger.addHandler(handler);
		List<Change> changes;
		try {
			changes = changesAfter(event, () -> {
				mueller.setSeatId("seat-a8");
				booking(event.getPresentations().get(0), "seat-a9", "A", 1, 9, "Müller").setId(mueller.getId());
			});
		} finally {
			logger.removeHandler(handler);
		}

		UnitKey a1 = bookingKey(event, 0, "seat-a1");
		UnitKey a8 = bookingKey(event, 0, "seat-a8");
		assertEquals(new VersionMarks(a8, null, false), marksOf(changes, a1));
		assertEquals(new VersionMarks(null, a1, false), marksOf(changes, a8));
		assertTrue(marksOf(changes, bookingKey(event, 0, "seat-a9")).isNone());
		assertEquals(1, warnings.size(), warnings.toString());
	}

	// <-- Umzüge

	// Zahlungen (KARV-199) -->
	/** Eine Buchung aus v1.1 liest sich als eine Zahlung mit der festen Kennung "v1"; ohne paidAmount ohne Betrag. */
	@Test
	void oldBookingReadsAsOnePayment() throws IOException {
		UnitKey unit = UnitKey.booking("e1", "p1", "seat-a1");
		ObjectNode payload = (ObjectNode) MAPPER.readTree(
				"{\"id\":\"b1\",\"seatId\":\"seat-a1\",\"lastName\":\"Müller\",\"paymentStatus\":\"CASH\",\"paidAmount\":null}");
		ObjectNode stored = payload.deepCopy();

		Booking booking = UnitMapper.readUnit(Snapshots.snapshot(unit, VERSION, Status.OK, false, payload), Booking.class);

		assertEquals(1, booking.getPayments().size());
		Payment payment = booking.getPayments().get(0);
		assertEquals(BookingPayments.V1_ID, payment.getId());
		assertEquals(PaymentStatus.CASH, payment.getMethod());
		assertNull(payment.getAmount());
		assertNull(payment.getDate());
		assertTrue(booking.getUnknown().isEmpty(), booking.getUnknown().asMap().toString());
		assertEquals(stored, payload, "der gespeicherte Inhalt bleibt unverändert");
	}

	/** "paymentStatus":"NONE", das v1.1 an jede Buchung mit Daten schreibt, ergibt keine Zahlung und keine Daten. */
	@Test
	void oldBookingWithoutPaymentReadsWithoutData() throws IOException {
		UnitKey unit = UnitKey.booking("e1", "p1", "seat-a1");
		ObjectNode payload = (ObjectNode) MAPPER.readTree("{\"id\":\"b1\",\"seatId\":\"seat-a1\",\"paymentStatus\":\"NONE\"}");

		Booking booking = UnitMapper.readUnit(Snapshots.snapshot(unit, VERSION, Status.OK, false, payload), Booking.class);

		assertEquals(List.of(), booking.getPayments());
		assertFalse(booking.hasData());
	}

	/**
	 * Jede Buchung, die 1.2 schreibt, trägt {@code "requires":["payments"]}, mit und ohne Zahlung; Kopf und Vorstellung
	 * bekommen es beim Zerlegen nicht (das Merkmal am Kopf leitet {@link HeadRequires} ab).
	 */
	@Test
	void everyWrittenBookingCarriesRequires() {
		Event event = simpleEvent();
		Booking paid = event.getPresentations().get(0).getBookings().get(0);
		paid.setPayments(List.of(new Payment("z1", PaymentStatus.CASH, 1500, LocalDate.of(2026, 12, 14))));
		List<UnitPayload> parts = decompose(event);

		for (UnitPayload part : parts) {
			assertEquals(part.unit().type() == UnitType.BOOKING ? "[\"payments\"]" : "",
					part.payload().path("requires").toString(), part.unit().relativePath());
		}
		assertEquals("z1", partOf(parts, bookingKey(event, 0, "seat-a1")).payload().at("/payments/0/id").asText());
		assertTrue(paid.getUnknown().isEmpty(), "das Merkmal steht nicht im Modell");

		// ein Verkauf und ein geänderter Bestand: geschrieben mit requires
		Map<UnitKey, UnitSnapshot> baseline = baseline(parts);
		booking(event.getPresentations().get(1), "seat-b7", "B", 2, 7, "Neu");
		paid.setComment("Rollator");
		List<Change> changes = changes(baseline, shown(baseline), decompose(event));
		List<Change> bookings = changes.stream().filter(change -> change.unit().type() == UnitType.BOOKING).toList();
		assertEquals(List.of(bookingKey(event, 0, "seat-a1"), bookingKey(event, 1, "seat-b7")),
				bookings.stream().map(Change::unit).toList());
		for (Change change : bookings) {
			assertEquals("[\"payments\"]", change.payload().get("requires").toString(), change.unit().relativePath());
		}
	}

	/**
	 * Eine Buchung aus v1.1 ({@code "paymentStatus":"NONE"}, auch eine bezahlte mit {@code paidAmount}) und ein Kopf ohne
	 * Merkmal, unverändert geladen: Das Speichern schreibt nichts. Der Vergleich behandelt {@code requires} an der Buchung auf
	 * beiden Seiten gleich, roh wie im Rundlauf.
	 */
	@Test
	void unchangedOldBookingIsNotWritten() {
		Event event = simpleEvent();
		List<UnitPayload> parts = decompose(event);
		Map<UnitKey, UnitSnapshot> baseline = new HashMap<>();
		int counter = 1;
		for (UnitPayload part : parts) {
			ObjectNode stored = part.payload().deepCopy();
			if (part.unit().type() == UnitType.BOOKING) {
				// so, wie v1.1 die Buchung schrieb: ohne requires und Liste, mit dem alten Zahlstatus
				stored.remove("requires");
				stored.remove("payments");
				stored.put("paymentStatus", "NONE");
			}
			put(baseline, Snapshots.snapshot(part.unit(), versionOf(counter++), Status.OK, false, stored));
		}
		ObjectNode paid = baseline.get(bookingKey(event, 0, "seat-a3")).payload();
		paid.put("paymentStatus", "CASH");
		paid.put("paidAmount", 1500);
		paid.put("paymentDate", "2026-12-01");

		Event loaded = UnitMapper.assembleEvents(new ArrayList<>(baseline.values())).items().get(0);
		Booking meier = loaded.getPresentations().get(0).getBookings().stream()
				.filter(b -> "Meier".equals(b.getLastName())).findFirst().orElseThrow();
		assertEquals(List.of(new Payment(BookingPayments.V1_ID, PaymentStatus.CASH, 1500, LocalDate.of(2026, 12, 1))),
				meier.getPayments());

		assertEquals(List.of(), changes(baseline, shown(baseline), decompose(loaded)));
		for (UnitSnapshot snapshot : baseline.values()) {
			if (snapshot.unit().type() == UnitType.BOOKING) {
				assertTrue(UnitMapper.sameAsModel(partOf(decompose(loaded), snapshot.unit()).payload(), snapshot),
						snapshot.unit().relativePath());
				assertEquals("[\"payments\"]", UnitMapper.comparable(snapshot).get("requires").toString(),
						"der Rundlauf trägt das Merkmal wie das Modell");
			}
		}
	}
	// <-- Zahlungen
}
