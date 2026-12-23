package de.eltviller_carneval_verein.karten.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import de.eltviller_carneval_verein.karten.model.Booking;
import de.eltviller_carneval_verein.karten.model.BookingCancellation;
import de.eltviller_carneval_verein.karten.model.BookingSync;
import de.eltviller_carneval_verein.karten.model.Event;
import de.eltviller_carneval_verein.karten.model.Hall;
import de.eltviller_carneval_verein.karten.model.PaymentStatus;
import de.eltviller_carneval_verein.karten.model.Presentation;
import de.eltviller_carneval_verein.karten.model.Seat;
import de.eltviller_carneval_verein.karten.model.SeatingPlan;
import de.eltviller_carneval_verein.karten.model.Syncs;
import de.eltviller_carneval_verein.karten.model.TableRow;
import de.eltviller_carneval_verein.karten.store.Change;
import de.eltviller_carneval_verein.karten.store.ForeignVersions;
import de.eltviller_carneval_verein.karten.store.StoreMessages;
import de.eltviller_carneval_verein.karten.store.SyncService;
import de.eltviller_carneval_verein.karten.store.TestClock;
import de.eltviller_carneval_verein.karten.store.TestSyncServices;
import de.eltviller_carneval_verein.karten.store.UnitKey;
import de.eltviller_carneval_verein.karten.store.UnitSnapshot;
import de.eltviller_carneval_verein.karten.store.UnitState;
import de.eltviller_carneval_verein.karten.store.Version;
import de.eltviller_carneval_verein.karten.store.VersionId;
import de.eltviller_carneval_verein.karten.ui.sales.SeatBulkEdit;

/**
 * Fremde Stände im Event-Repository. "Der andere Rechner" ist meist ein zweites Repository auf demselben Dienst: Es
 * speichert, und das erste bekommt die Einheiten mit {@link StoreEventRepository#applyForeign} gemeldet.
 */
class StoreEventRepositoryForeignTest {

	/** Merkt sich die Benachrichtigungen über fremde Stände. */
	private static final class Recorder implements RepositoryListener<Event> {
		final List<String> calls = new ArrayList<>();
		final List<ForeignBatch<Event>> batches = new ArrayList<>();
		final List<Event> entities = new ArrayList<>();

		@Override
		public void changingByOthers(Event event) {
			calls.add("changing " + event.getName());
		}

		@Override
		public void changedByOthers(Event event, ForeignBatch<Event> batch) {
			calls.add("changed " + event.getName());
			batches.add(batch);
			entities.add(event);
		}

		@Override
		public void addedByOthers(Event event) {
			calls.add("added " + event.getName());
			entities.add(event);
		}

		@Override
		public void removedByOthers(Event event) {
			calls.add("removed " + event.getName());
			entities.add(event);
		}
	}

	/** Das Event, wie es der andere Rechner geladen und für die Anzeige vorbereitet hat. */
	private record Other(StoreEventRepository repository, Event event) {
		void save() {
			repository.saveEvent(event);
		}

		Presentation friday() {
			return event.getPresentations().get(0);
		}
	}

	@TempDir
	Path appData;

	private SyncService sync;
	private Hall hall;
	private SeatingPlan plan;
	private StoreEventRepository mine;
	private Event event;
	private Presentation friday;
	private final Recorder recorder = new Recorder();
	private ForeignVersions foreign;

	/**
	 * Eine Halle mit 2 Tischen zu je 3 Sitzen; ein Event "Prunksitzung" mit der Vorstellung "Freitag" in dieser Halle,
	 * vorbereitet wie in der App (leere Platzhalter auf jedem Sitz), "Müller" auf dem ersten Sitz, gespeichert.
	 */
	@BeforeEach
	void setUp() {
		sync = TestSyncServices.singleMode(appData);
		foreign = new ForeignVersions(sync, appData);
		sync.startup(null, p -> {
		});
		hall = new Hall();
		hall.setName("Stadthalle");
		plan = hall.addSeatingPlan();
		TableRow row = plan.addRow();
		row.setLabel("A");
		plan.fillRow(row, 2, 3);
		TestRepositories.halls(sync).saveHall(hall);

		event = new Event();
		event.setName("Prunksitzung");
		friday = event.addPresentation("Freitag");
		friday.setHallId(hall.getId());
		friday.setSeatingPlanId(plan.getId());
		Syncs.sync(friday, plan);
		seat(friday, 0).setLastName("Müller");
		mine = TestRepositories.events(sync);
		mine.saveEvent(event);
		mine.setHallLookup(id -> hall.getId().equals(id) ? hall : null);
		mine.addListener(recorder);
	}

	// Bauteile -->

	private Seat planSeat(int n) {
		return plan.getSeats().get(n);
	}

	/** Die Buchung auf dem n-ten Sitz der Bestuhlung. */
	private Booking seat(Presentation presentation, int n) {
		String seatId = planSeat(n).getId();
		return presentation.getBookings().stream().filter(b -> seatId.equals(b.getSeatId())).findFirst().orElseThrow();
	}

	private UnitKey seatUnit(Presentation presentation, int n) {
		return UnitKey.booking(event.getId(), presentation.getId(), planSeat(n).getId());
	}

	private UnitKey head() {
		return UnitKey.event(event.getId());
	}

	private List<UnitKey> allUnits() throws IOException {
		return sync.eventUnits(event.getId());
	}

	/** Ein zweites Repository auf demselben Dienst lädt das Event und bereitet es vor wie die App. */
	private Other other() {
		StoreEventRepository repository = TestRepositories.events(sync);
		Event loaded = repository.loadEvents().stream().filter(e -> e.getId().equals(event.getId())).findFirst()
				.orElseThrow();
		for (Presentation presentation : loaded.getPresentations()) {
			Syncs.sync(presentation, plan);
		}
		return new Other(repository, loaded);
	}

	/** Die Anzahl aller Dateien (Versionen und Ansprüche) im lokalen Bestand. */
	private long files() throws IOException {
		return foreign.files();
	}

	/** Die Anzahl aller Versionen aller Einheiten des Events. */
	private long versions() throws IOException {
		long count = 0;
		for (UnitKey unit : allUnits()) {
			count += sync.history(unit).size();
		}
		return count;
	}

	/** Eine zweite Halle "Bürgerhaus" mit einer Reihe A aus {@code tables} Tischen zu je {@code seats} Sitzen, gespeichert. */
	private Hall secondHall(int tables, int seats) {
		Hall other = new Hall();
		other.setName("Bürgerhaus");
		SeatingPlan otherPlan = other.addSeatingPlan();
		TableRow row = otherPlan.addRow();
		row.setLabel("A");
		otherPlan.fillRow(row, tables, seats);
		TestRepositories.halls(sync).saveHall(other);
		return other;
	}

	/** Wie {@code halls}, nur die {@code failAt}-te Abfrage (ab 1 gezählt) wirft. */
	private static Function<String, Hall> failingAt(int failAt, Function<String, Hall> halls) {
		AtomicInteger calls = new AtomicInteger();
		return id -> {
			if (calls.incrementAndGet() == failAt) {
				throw new IllegalStateException("Halle nicht lesbar");
			}
			return halls.apply(id);
		};
	}

	/** Die Hallen des Tests nach ID. */
	private Function<String, Hall> lookup(Hall... halls) {
		return id -> {
			for (Hall candidate : halls) {
				if (candidate.getId().equals(id)) {
					return candidate;
				}
			}
			return hall.getId().equals(id) ? hall : null;
		};
	}

	/**
	 * Schreibt eine Version des Rechners "Fremd" auf das Ende der Kette und bringt sie in den Index, wie es das Abholen
	 * aus dem gemeinsamen Ordner tut.
	 */
	private Version foreignVersion(UnitKey unit, String lastName) throws IOException {
		return foreign.write(unit, "Fremd", payload -> payload.put("lastName", lastName));
	}

	// <-- Bauteile

	// Rundlauf statt rohem Vergleich (KARV-133) -->

	/**
	 * Der andere Rechner schreibt Kopf, Vorstellung und Buchung mit einem Zusatzfeld und ohne ein Feld, das das Modell
	 * immer schreibt (so schreibt eine andere Programmversion). Danach hat {@code mine} die Stände eingearbeitet.
	 */
	private void loadUnitsWithFormatDifferences() throws IOException {
		UnitKey presentation = UnitKey.presentation(event.getId(), friday.getId());
		foreign.write(head(), "Fremd", payload -> {
			payload.put("x-test-neu", 1);
			payload.remove("description");
		});
		foreign.write(presentation, "Fremd", payload -> {
			payload.put("x-test-neu", 1);
			payload.remove("cashDifferenceComment");
		});
		foreign.write(seatUnit(friday, 0), "Fremd", payload -> {
			payload.put("x-test-neu", 1);
			payload.remove("email");
		});
		ForeignResult result = mine.applyForeign(List.of(head(), presentation, seatUnit(friday, 0)));
		assertTrue(result.deferred().isEmpty(), result.deferred().toString());
		assertEquals(1, event.getUnknown().asMap().get("x-test-neu").asInt(), "das Modell hat den Stand eingearbeitet");
		assertEquals(1, seat(friday, 0).getUnknown().asMap().get("x-test-neu").asInt());
	}

	@Test
	void loadedUnitsWithFormatDifferencesAreNotLocallyChanged() throws IOException {
		loadUnitsWithFormatDifferences();

		assertEquals(Set.of(), mine.locallyChangedUnits());
	}

	@Test
	void saveWithoutChangeWritesNothing() throws IOException {
		loadUnitsWithFormatDifferences();
		long before = files();

		mine.saveEvent(event);

		assertEquals(before, files(), "unverändert gespeichert schreibt keine Version");
		assertEquals(Set.of(), mine.locallyChangedUnits());
	}

	@Test
	void derivedAsRecognisesEqualForeignInputWithExtraField() throws IOException {
		Hall other = secondHall(1, 2);
		mine.setHallLookup(lookup(other));
		// Müller trägt schon ein Zusatzfeld, das der Abgleich mit auf den neuen Sitz nimmt
		foreign.write(seatUnit(friday, 0), "Fremd", payload -> payload.put("x-test-neu", 1));
		mine.applyForeign(List.of(seatUnit(friday, 0)));
		Booking sold = seat(friday, 0);
		remoteSwitchesTo(other);
		UnitKey newSeat = UnitKey.booking(event.getId(), friday.getId(),
				other.getSeatingPlans().get(0).getSeats().get(0).getId());
		mine.applyForeign(List.of(UnitKey.presentation(event.getId(), friday.getId())));
		assertEquals("Müller", sold.getLastName());
		assertEquals(newSeat.bookingDir(), sold.getSeatId(), "der Abgleich hat Müller umgesetzt");
		// dieselbe Eingabe wie der abgeleitete Stand, nur ohne ein Feld, das das Modell immer schreibt
		Version arrived = foreign.write(newSeat, "Fremd", payload -> payload.remove("email"));
		// der Nutzer ändert die umgesetzte Buchung, bevor ihre Einheit eintrifft
		sold.setFirstName("Hans");

		ForeignResult result = mine.applyForeign(List.of(newSeat));

		assertTrue(result.deferred().isEmpty(), "die Eingabe baut auf diesem Stand auf: " + result.deferred());
		assertEquals(arrived.id(), mine.knownUnit(newSeat).version(), "der Stand ist der Vergleichsstand");
		assertEquals("Hans", sold.getFirstName());
		long versions = sync.history(newSeat).size();
		mine.saveEvent(event);
		assertEquals(versions + 1, sync.history(newSeat).size(), "genau eine Version auf dem fremden Stand");
	}

	// <-- Rundlauf statt rohem Vergleich

	// Einarbeiten -->

	@Test
	void foreignBookingOnFreeSeatFillsThePlaceholder() throws IOException {
		Booking placeholder = seat(friday, 1);
		assertFalse(placeholder.hasData());
		Other other = other();
		Booking sold = seat(other.friday(), 1);
		sold.setLastName("Fremd");
		other.save();
		long before = files();

		ForeignResult result = mine.applyForeign(List.of(seatUnit(friday, 1)));

		assertSame(placeholder, seat(friday, 1));
		assertEquals("Fremd", placeholder.getLastName());
		assertEquals(sold.getId(), placeholder.getId());
		assertEquals(6, friday.getBookings().size());
		assertTrue(result.deferred().isEmpty());
		assertTrue(result.warnings().isEmpty());
		mine.saveEvent(event);
		assertEquals(before, files(), "der fremde Verkauf wird weder gelöscht noch neu geschrieben");
	}

	@Test
	void foreignChangeOfBookingUpdatesTheSameObject() {
		Booking sold = seat(friday, 0);
		Other other = other();
		seat(other.friday(), 0).setLastName("Fremd");
		other.save();

		mine.applyForeign(List.of(seatUnit(friday, 0)));

		assertSame(sold, seat(friday, 0));
		assertEquals("Fremd", sold.getLastName());
		assertEquals(List.of("changing Prunksitzung", "changed Prunksitzung"), recorder.calls);
		assertSame(event, recorder.entities.get(0));
		assertEquals(Set.of(seatUnit(friday, 0)), recorder.batches.get(0).units());
	}

	@Test
	void foreignDeletionEmptiesThePlaceholderWithNewId() throws IOException {
		Booking sold = seat(friday, 0);
		String oldId = sold.getId();
		Other other = other();
		seat(other.friday(), 0).clearCustomerData();
		other.save();
		long before = files();

		mine.applyForeign(List.of(seatUnit(friday, 0)));

		assertSame(sold, seat(friday, 0));
		assertFalse(sold.hasData());
		assertNotEquals(oldId, sold.getId());
		assertEquals(planSeat(0).getId(), sold.getSeatId());
		assertEquals("A", sold.getRowLabel());
		assertEquals(1, sold.getTableNumber());
		assertEquals(planSeat(0).getSeatNumber(), sold.getSeatNumber());
		assertEquals(6, friday.getBookings().size());
		mine.saveEvent(event);
		assertEquals(before, files());
	}

	@Test
	void foreignUnassignedBookingIsAddedAndRemoved() throws IOException {
		Other other = other();
		Booking unassigned = other.friday().addBooking();
		unassigned.setUnassigned(true);
		unassigned.setLastName("Ohne");
		other.save();
		UnitKey unit = UnitKey.unassignedBooking(event.getId(), friday.getId(), unassigned.getId());

		mine.applyForeign(List.of(unit));

		Booking added = friday.getBookings().stream().filter(b -> unassigned.getId().equals(b.getId())).findFirst()
				.orElseThrow();
		assertNotSame(unassigned, added);
		assertEquals("Ohne", added.getLastName());
		assertTrue(added.isUnassigned());
		assertEquals(7, friday.getBookings().size());

		other.friday().getBookings().remove(unassigned);
		other.save();
		long before = files();
		mine.applyForeign(List.of(unit));

		assertFalse(friday.getBookings().contains(added));
		assertEquals(6, friday.getBookings().size());
		mine.saveEvent(event);
		assertEquals(before, files());
	}

	@Test
	void foreignBookingOnUnknownSeatWaitsUntilItsSeatArrives() throws IOException {
		Hall other = new Hall();
		other.setName("Bürgerhaus");
		SeatingPlan otherPlan = other.addSeatingPlan();
		TableRow row = otherPlan.addRow();
		row.setLabel("A");
		otherPlan.fillRow(row, 1, 2);
		TestRepositories.halls(sync).saveHall(other);
		mine.setHallLookup(id -> hall.getId().equals(id) ? hall : other.getId().equals(id) ? other : null);
		Other remote = other();
		remote.friday().setHallId(other.getId());
		Syncs.switchPlan(remote.friday(), otherPlan);
		String newSeat = otherPlan.getSeats().get(1).getId();
		Booking sold = remote.friday().getBookings().stream().filter(b -> newSeat.equals(b.getSeatId())).findFirst()
				.orElseThrow();
		sold.setLastName("Fremd");
		remote.save();
		UnitKey unit = UnitKey.booking(event.getId(), friday.getId(), newSeat);
		long before = files();

		// die Vorstellung mit der neuen Bestuhlung ist noch nicht gemeldet: Der Sitz fehlt in As Bestuhlung
		ForeignResult result = mine.applyForeign(List.of(unit));

		assertTrue(result.deferred().isEmpty(), "still, ohne Hinweis");
		assertNull(mine.knownUnit(unit), "der Vergleichsstand bleibt unberührt");
		assertEquals(6, friday.getBookings().size());
		assertTrue(friday.getBookings().stream().noneMatch(b -> "Fremd".equals(b.getLastName())));
		assertTrue(recorder.calls.isEmpty());
		assertTrue(mine.retryDeferred().deferred().isEmpty());
		mine.saveEvent(event);
		assertEquals(before, files(), "nichts Fremdes wird geschrieben oder gelöscht");

		mine.applyForeign(allUnits());

		assertEquals(otherPlan.getId(), friday.getSeatingPlanId());
		Booking placeholder = friday.getBookings().stream().filter(b -> newSeat.equals(b.getSeatId())).findFirst()
				.orElseThrow();
		assertEquals("Fremd", placeholder.getLastName());
		assertEquals(sold.getId(), placeholder.getId());
		assertEquals(2, friday.getBookings().size());
		mine.saveEvent(event);
		assertEquals(before, files());
	}

	@Test
	void foreignHeadChangeUpdatesTheSameEvent() throws IOException {
		Other other = other();
		other.event().setDescription("Große Sitzung");
		other.save();
		long before = files();

		mine.applyForeign(List.of(head()));

		assertSame(event, mine.loadEvents().get(0));
		assertEquals("Große Sitzung", event.getDescription());
		mine.saveEvent(event);
		assertEquals(before, files());
	}

	@Test
	void foreignPresentationIsAddedWithItsEarlierBookings() throws IOException {
		Other other = other();
		Presentation saturday = other.event().addPresentation("Samstag");
		saturday.setHallId(hall.getId());
		saturday.setSeatingPlanId(plan.getId());
		Syncs.sync(saturday, plan);
		seat(saturday, 2).setLastName("Schmitz");
		other.save();
		long before = files();

		// die Buchung kommt vor ihrer Vorstellung an: Sie bleibt unsichtbar
		mine.applyForeign(List.of(seatUnit(saturday, 2)));
		assertEquals(1, event.getPresentations().size());
		mine.applyForeign(List.of(UnitKey.presentation(event.getId(), saturday.getId())));

		assertEquals(List.of("Freitag", "Samstag"),
				event.getPresentations().stream().map(Presentation::getName).toList());
		Presentation added = event.getPresentations().get(1);
		assertSame(event, added.getParent());
		assertEquals("Schmitz", seat(added, 2).getLastName());
		assertEquals(6, added.getBookings().size(), "abgeglichen mit der Bestuhlung");
		mine.saveEvent(event);
		assertEquals(before, files());
	}

	@Test
	void foreignEventIsAddedAndRemoved() throws IOException {
		StoreEventRepository others = TestRepositories.events(sync);
		others.loadEvents();
		Event children = new Event();
		children.setName("Kinderfasching");
		Presentation sunday = children.addPresentation("Sonntag");
		sunday.setHallId(hall.getId());
		sunday.setSeatingPlanId(plan.getId());
		Syncs.sync(sunday, plan);
		seat(sunday, 0).setLastName("Klein");
		others.saveEvent(children);

		mine.applyForeign(sync.eventUnits(children.getId()));

		assertEquals(List.of("added Kinderfasching"), recorder.calls);
		assertEquals(List.of("Kinderfasching", "Prunksitzung"),
				mine.loadEvents().stream().map(Event::getName).toList(), "einsortiert wie beim Laden");
		Event added = mine.loadEvents().stream().filter(e -> e.getId().equals(children.getId())).findFirst()
				.orElseThrow();
		assertSame(added, recorder.entities.get(0));
		assertNotSame(children, added);
		assertEquals("Klein", seat(added.getPresentations().get(0), 0).getLastName());
		assertEquals(6, added.getPresentations().get(0).getBookings().size(), "abgeglichen mit der Bestuhlung");
		long before = files();
		mine.saveEvent(added);
		assertEquals(before, files());

		others.deleteEvent(children);
		mine.applyForeign(List.of(UnitKey.event(children.getId())));

		assertEquals(List.of("added Kinderfasching", "removed Kinderfasching"), recorder.calls);
		assertSame(added, recorder.entities.get(1));
		assertFalse(mine.loadEvents().contains(added));
		assertTrue(mine.loadEvents().contains(event));
	}

	@Test
	void foreignRevivedEventComesBackWithChildren() {
		Other other = other();
		other.repository().deleteEvent(other.event());
		mine.applyForeign(List.of(head()));
		assertTrue(mine.loadEvents().isEmpty());

		other.repository().saveEvent(other.event());
		mine.applyForeign(List.of(head()));

		assertEquals(List.of("removed Prunksitzung", "added Prunksitzung"), recorder.calls);
		Event revived = mine.loadEvents().get(0);
		assertNotSame(event, revived);
		assertEquals("Müller", seat(revived.getPresentations().get(0), 0).getLastName());
		assertEquals(6, revived.getPresentations().get(0).getBookings().size(), "abgeglichen mit der Bestuhlung");
	}

	@Test
	void foreignHallSwitchOfPresentationResyncsBookings() throws IOException {
		Hall other = new Hall();
		other.setName("Bürgerhaus");
		SeatingPlan otherPlan = other.addSeatingPlan();
		TableRow row = otherPlan.addRow();
		row.setLabel("A");
		otherPlan.fillRow(row, 1, 2);
		TestRepositories.halls(sync).saveHall(other);
		mine.setHallLookup(id -> hall.getId().equals(id) ? hall : other.getId().equals(id) ? other : null);
		Booking sold = seat(friday, 0);
		Other remote = other();
		remote.friday().setHallId(other.getId());
		Syncs.switchPlan(remote.friday(), otherPlan);
		remote.save();
		long before = files();

		mine.applyForeign(allUnits());

		assertEquals(other.getId(), friday.getHallId());
		assertEquals(otherPlan.getId(), friday.getSeatingPlanId());
		assertEquals(2, friday.getBookings().size());
		assertSame(sold, friday.getBookings().get(0));
		assertEquals(otherPlan.getSeats().get(0).getId(), sold.getSeatId());
		assertEquals("Müller", sold.getLastName());
		mine.saveEvent(event);
		assertEquals(before, files());
	}

	/** Der andere Rechner setzt die Vorstellung in die Halle {@code other} (Bestuhlung umgestellt wie in der App) und speichert. */
	private Other remoteSwitchesTo(Hall other) {
		Other remote = other();
		remote.friday().setHallId(other.getId());
		Syncs.switchPlan(remote.friday(), other.getSeatingPlans().get(0));
		remote.save();
		return remote;
	}

	@Test
	void hallSwitchWhoseBookingsArriveLaterIsNoUnsavedChange() throws IOException {
		Hall other = secondHall(1, 2);
		mine.setHallLookup(lookup(other));
		Booking sold = seat(friday, 0);
		remoteSwitchesTo(other);
		long before = files();

		// erst nur die Vorstellung: Der Abgleich setzt Müller auf den neuen Sitz, wie es der andere Rechner tat
		ForeignResult first = mine.applyForeign(List.of(UnitKey.presentation(event.getId(), friday.getId())));

		assertTrue(first.deferred().isEmpty());
		assertEquals(other.getSeatingPlans().get(0).getSeats().get(0).getId(), sold.getSeatId());
		assertEquals(Set.of(), mine.locallyChangedUnits(), "was der Abgleich umsetzte, hat der Nutzer nicht geändert");

		// dann die Buchungen: alter Sitz gelöscht, neuer Sitz angelegt, beides steht schon so im Modell
		ForeignResult second = mine.applyForeign(allUnits());

		assertTrue(second.deferred().isEmpty(), second.deferred().toString());
		assertTrue(mine.retryDeferred().deferred().isEmpty());
		assertEquals(Set.of(), mine.locallyChangedUnits());
		assertSame(sold, friday.getBookings().get(0));
		assertEquals("Müller", sold.getLastName());
		mine.saveEvent(event);
		assertEquals(before, files(), "nichts Fremdes wird als eigene Version geschrieben");
	}

	@Test
	void hallSwitchWithALaterForeignChangeOfTheMovedBookingShowsTheChange() throws IOException {
		Hall other = secondHall(1, 2);
		mine.setHallLookup(lookup(other));
		Booking sold = seat(friday, 0);
		Other remote = remoteSwitchesTo(other);
		// zwischen den beiden Meldungen ändert der andere Rechner die umgesetzte Buchung
		remote.friday().getBookings().get(0).setLastName("Meier");
		remote.save();
		long before = files();

		mine.applyForeign(List.of(UnitKey.presentation(event.getId(), friday.getId())));
		assertEquals("Müller", sold.getLastName());
		ForeignResult second = mine.applyForeign(allUnits());

		assertTrue(second.deferred().isEmpty(), second.deferred().toString());
		assertSame(sold, friday.getBookings().get(0));
		assertEquals("Meier", sold.getLastName(), "die spätere fremde Änderung kommt an");
		assertEquals(Set.of(), mine.locallyChangedUnits());
		mine.saveEvent(event);
		assertEquals(before, files());
	}

	@Test
	void movedBookingChangedByTheUserAfterTheHallSwitchIsDeferred() throws IOException {
		Hall other = secondHall(1, 2);
		mine.setHallLookup(lookup(other));
		Booking sold = seat(friday, 0);
		Other remote = remoteSwitchesTo(other);
		remote.friday().getBookings().get(0).setLastName("Meier");
		remote.save();
		mine.applyForeign(List.of(UnitKey.presentation(event.getId(), friday.getId())));

		// der Nutzer ändert die umgesetzte Buchung, bevor ihre Einheit eintrifft: Das ist seine Änderung
		sold.setLastName("Eigen");
		ForeignResult second = mine.applyForeign(allUnits());

		assertEquals(2, second.deferred().size(), "die Buchung und die Löschung ihres alten Sitzes: " + second.deferred());
		assertEquals("Eigen", sold.getLastName());
	}

	@Test
	void cancellingABookingMovedByASwitchIsAnUnsavedChange() throws IOException {
		Hall other = secondHall(1, 2);
		mine.setHallLookup(lookup(other));
		Booking sold = seat(friday, 0);
		remoteSwitchesTo(other);
		mine.applyForeign(List.of(UnitKey.presentation(event.getId(), friday.getId())));
		UnitKey newSeat = UnitKey.booking(event.getId(), friday.getId(), sold.getSeatId());

		sold.clearCustomerData();

		assertEquals(Set.of(newSeat), mine.locallyChangedUnits(), "das Storno ist eine Änderung des Nutzers");
	}

	@Test
	void bookingMovedByASwitchThatLeavesWithItsPresentationIsNoCancellation() throws IOException {
		Hall other = secondHall(1, 2);
		mine.setHallLookup(lookup(other));
		Other remote = remoteSwitchesTo(other);
		UnitKey presentation = UnitKey.presentation(event.getId(), friday.getId());
		mine.applyForeign(List.of(presentation));
		remote.event().getPresentations().clear();
		remote.save();

		mine.applyForeign(List.of(presentation));

		assertTrue(event.getPresentations().isEmpty(), "die Vorstellung hat das Modell verlassen");
		assertEquals(Set.of(), mine.locallyChangedUnits(), "das Einarbeiten hat Müller herausgenommen, nicht der Nutzer");
	}

	@Test
	void cancellationOfABookingMovedByASwitchAndChangedLaterBuildsOnTheDerivedVersion() throws IOException {
		Hall other = secondHall(1, 2);
		mine.setHallLookup(lookup(other));
		Booking sold = seat(friday, 0);
		Other remote = remoteSwitchesTo(other);
		remote.friday().getBookings().stream().filter(Booking::hasData).findFirst().orElseThrow().setLastName("Meier");
		remote.save();
		mine.applyForeign(List.of(UnitKey.presentation(event.getId(), friday.getId())));
		UnitKey newSeat = UnitKey.booking(event.getId(), friday.getId(), sold.getSeatId());
		sold.clearCustomerData();

		ForeignResult result = mine.applyForeign(allUnits());

		assertEquals(List.of(newSeat), result.deferred().stream().map(Deferral::unit).toList(), "Meier wartet mit Hinweis");
		assertTrue(friday.getBookings().stream().noneMatch(Booking::hasData), "Müller bleibt storniert");
		assertEquals("Müller", mine.knownUnit(newSeat).payload().get("lastName").asText(),
				"die Version, die der Abgleich abgeleitet hatte, ist der Vergleichsstand");
		assertEquals(Set.of(newSeat), mine.locallyChangedUnits());
	}

	@Test
	void cancellationOfABookingMovedByASwitchSurvivesItsMoveArrivingInTwoParts() throws IOException {
		Hall other = secondHall(1, 2);
		mine.setHallLookup(lookup(other));
		Booking sold = seat(friday, 0);
		Other remote = remoteSwitchesTo(other);
		SeatingPlan otherPlan = other.getSeatingPlans().get(0);
		Booking atRemote = remote.friday().getBookings().stream().filter(Booking::hasData).findFirst().orElseThrow();
		assertTrue(BookingSync.assign(remote.friday(), otherPlan, atRemote, otherPlan.getSeats().get(1)));
		remote.save();
		mine.applyForeign(List.of(UnitKey.presentation(event.getId(), friday.getId())));
		UnitKey derivedSeat = UnitKey.booking(event.getId(), friday.getId(), sold.getSeatId());
		UnitKey movedTo = UnitKey.booking(event.getId(), friday.getId(), otherPlan.getSeats().get(1).getId());
		assertNotEquals(derivedSeat, movedTo);
		sold.clearCustomerData();

		// erst die Löschung des abgeleiteten Sitzes, dann der Sitz, auf den der andere Rechner Müller gesetzt hat
		mine.applyForeign(List.of(derivedSeat));
		assertTrue(mine.locallyChangedUnits().contains(derivedSeat), "das Storno bleibt gemerkt");
		ForeignResult result = mine.applyForeign(List.of(movedTo));

		assertTrue(result.deferred().isEmpty(), result.deferred().toString());
		assertTrue(friday.getBookings().stream().noneMatch(Booking::hasData), "Müller bleibt storniert");
		assertTrue(mine.locallyChangedUnits().contains(movedTo));
		mine.saveEvent(event);
		assertEquals(Set.of(), mine.locallyChangedUnits());
		assertTrue(mine.knownUnit(movedTo).deleted(), "das Speichern löscht Müller auf dem Sitz des anderen Rechners");
	}

	@Test
	void foreignCancellationOfABookingMovedByASwitchIsNoCancellationByTheUser() throws IOException {
		Hall other = secondHall(1, 2);
		mine.setHallLookup(lookup(other));
		Other remote = remoteSwitchesTo(other);
		remote.friday().getBookings().stream().filter(Booking::hasData).findFirst().orElseThrow().clearCustomerData();
		remote.save();
		mine.applyForeign(List.of(UnitKey.presentation(event.getId(), friday.getId())));
		assertTrue(friday.getBookings().stream().anyMatch(Booking::hasData), "der Abgleich hat Müller versetzt");

		ForeignResult result = mine.applyForeign(allUnits());

		assertTrue(result.deferred().isEmpty(), result.deferred().toString());
		assertTrue(friday.getBookings().stream().noneMatch(Booking::hasData), "das fremde Storno gilt");
		assertEquals(Set.of(), mine.locallyChangedUnits(), "das Einarbeiten hat Müller herausgenommen, nicht der Nutzer");
	}

	@Test
	void bookingMovedAgainByASecondSyncIsNoCancellation() throws IOException {
		Hall other = secondHall(1, 2);
		mine.setHallLookup(lookup(other));
		remoteSwitchesTo(other);
		mine.applyForeign(List.of(UnitKey.presentation(event.getId(), friday.getId())));
		Booking moved = friday.getBookings().stream().filter(Booking::hasData).findFirst().orElseThrow();
		UnitKey derivedSeat = UnitKey.booking(event.getId(), friday.getId(), moved.getSeatId());

		// ein zweiter Abgleich setzt Müller wieder um (wie die App nach einer Änderung an den Hallen)
		mine.deriving(event, () -> Syncs.sync(friday, plan));

		assertNotEquals(derivedSeat.bookingDir(), moved.getSeatId(), "Müller ist umgesetzt");
		assertEquals(Set.of(), mine.locallyChangedUnits(), "der Abgleich hat Müller umgesetzt, nicht der Nutzer");
	}

	@Test
	void cancellationOfABookingMovedByASwitchSurvivesItsLateArrival() throws IOException {
		Hall other = secondHall(1, 2);
		mine.setHallLookup(lookup(other));
		Booking sold = seat(friday, 0);
		remoteSwitchesTo(other);
		mine.applyForeign(List.of(UnitKey.presentation(event.getId(), friday.getId())));
		UnitKey newSeat = UnitKey.booking(event.getId(), friday.getId(), sold.getSeatId());
		sold.clearCustomerData();

		ForeignResult result = mine.applyForeign(allUnits());

		assertTrue(result.deferred().isEmpty(), "die Eingabe baut auf genau diesem Stand auf: " + result.deferred());
		assertTrue(friday.getBookings().stream().noneMatch(Booking::hasData), "Müller bleibt storniert");
		assertEquals(Set.of(newSeat), mine.locallyChangedUnits(), "das Storno ist noch nicht gespeichert");
		mine.saveEvent(event);
		assertEquals(Set.of(), mine.locallyChangedUnits());
		assertTrue(mine.knownUnit(newSeat).deleted());
		assertEquals(2, sync.history(newSeat).size(), "die Löschung setzt auf der fremden Fassung auf");
	}

	@Test
	void cancellationIsDeferredWhileTheMovedBookingIsChangedByTheUser() throws IOException {
		Hall other = secondHall(1, 2);
		mine.setHallLookup(lookup(other));
		UnitKey presentation = remoteCancelsThenSwitches(other);
		UnitKey oldSeat = seatUnit(friday, 0);
		mine.applyForeign(List.of(presentation));
		Booking moved = friday.getBookings().stream().filter(Booking::hasData).findFirst().orElseThrow();
		moved.setFirstName("Hans");

		ForeignResult result = mine.applyForeign(List.of(oldSeat));

		assertEquals(List.of(oldSeat), result.deferred().stream().map(Deferral::unit).toList(),
				"die Stornierung wird nicht stillschweigend übernommen");
		assertEquals("Hans", moved.getFirstName());
		assertEquals("Müller", moved.getLastName());
		assertNotNull(mine.knownUnit(oldSeat));
		assertFalse(mine.knownUnit(oldSeat).deleted(), "der Vergleichsstand kennt die Löschung noch nicht");
	}

	@Test
	void cancellationIsAppliedAfterTheEditingOfTheMovedBookingEnds() throws IOException {
		Hall other = secondHall(1, 2);
		mine.setHallLookup(lookup(other));
		UnitKey presentation = remoteCancelsThenSwitches(other);
		UnitKey oldSeat = seatUnit(friday, 0);
		long before = files();
		mine.applyForeign(List.of(presentation));
		Booking moved = friday.getBookings().stream().filter(Booking::hasData).findFirst().orElseThrow();
		AtomicBoolean editing = new AtomicBoolean(true);
		mine.setEditingCheck(o -> editing.get() && o == moved);

		ForeignResult result = mine.applyForeign(List.of(oldSeat));
		assertEquals(List.of(oldSeat), result.deferred().stream().map(Deferral::unit).toList());
		assertEquals("Müller", moved.getLastName());

		editing.set(false);
		ForeignResult retried = mine.retryDeferred();

		assertTrue(retried.deferred().isEmpty());
		assertCancelledMullerIsGoneAndNothingIsWritten(before);
	}

	@Test
	void manyCancellationsOfASwitchedPresentationAreAllApplied() throws IOException {
		Hall other = secondHall(1, 2);
		mine.setHallLookup(lookup(other));
		for (int n = 0; n < 6; n++) {
			seat(friday, n).setLastName("Gast" + n);
		}
		mine.saveEvent(event);
		Other remote = other();
		for (int n = 0; n < 6; n++) {
			seat(remote.friday(), n).clearCustomerData();
		}
		remote.save();
		remote.friday().setHallId(other.getId());
		Syncs.switchPlan(remote.friday(), other.getSeatingPlans().get(0));
		remote.save();
		long before = files();

		mine.applyForeign(List.of(UnitKey.presentation(event.getId(), friday.getId())));
		mine.applyForeign(allUnits());

		assertCancelledMullerIsGoneAndNothingIsWritten(before);
	}

	@Test
	void bookingClearedOnBothSidesIsNoUnsavedChange() throws IOException {
		seat(friday, 0).clearCustomerData();
		Other other = other();
		seat(other.friday(), 0).clearCustomerData();
		other.save();
		long before = files();

		ForeignResult result = mine.applyForeign(List.of(seatUnit(friday, 0)));

		assertTrue(result.deferred().isEmpty(), result.deferred().toString());
		assertEquals(Set.of(), mine.locallyChangedUnits());
		mine.saveEvent(event);
		assertEquals(before, files());
	}

	@Test
	void presentationDeletedOnBothSidesIsNoUnsavedChange() throws IOException {
		event.deletePresentation(friday);
		Other other = other();
		other.event().deletePresentation(other.friday());
		other.save();
		long before = files();

		ForeignResult result = mine.applyForeign(allUnits());

		assertTrue(result.deferred().isEmpty(), result.deferred().toString());
		assertEquals(Set.of(), mine.locallyChangedUnits(), "auch die Buchungen darunter sind mit ihr weg");
		mine.saveEvent(event);
		assertEquals(before, files());
	}

	@Test
	void seatChangeSplitOverTwoBatchesSavesNothingForeign() throws IOException {
		Other other = other();
		Booking moved = seat(other.friday(), 0);
		Booking target = seat(other.friday(), 1);
		target.copyFrom(moved);
		target.takeSnapshot(planSeat(1).getParent(), planSeat(1));
		moved.clearCustomerData();
		other.save();
		long before = files();

		mine.applyForeign(List.of(seatUnit(friday, 1)));
		assertEquals("Müller", seat(friday, 0).getLastName(), "die ID steht kurz zweimal im Modell");
		assertEquals("Müller", seat(friday, 1).getLastName());
		mine.saveEvent(event);
		assertEquals(before, files());

		mine.applyForeign(List.of(seatUnit(friday, 0)));
		assertFalse(seat(friday, 0).hasData());
		assertEquals(target.getId(), seat(friday, 1).getId());
		mine.saveEvent(event);
		assertEquals(before, files());
	}

	@Test
	void saveAfterForeignMergeWritesOnlyOwnChanges() throws IOException {
		Other other = other();
		seat(other.friday(), 1).setLastName("Fremd");
		other.save();
		mine.applyForeign(List.of(seatUnit(friday, 1)));

		seat(friday, 2).setLastName("Eigen");
		mine.saveEvent(event);

		for (UnitKey unit : allUnits()) {
			assertEquals(1, sync.history(unit).size(), unit.relativePath());
		}
		Event again = TestRepositories.events(sync).loadEvents().get(0);
		assertEquals(List.of("Müller", "Fremd", "Eigen"), again.getPresentations().get(0).getBookings().stream()
				.map(Booking::getLastName).toList());
	}

	@Test
	void failureWhileMergingRebuildsACleanEventFromTheIndex() throws IOException {
		Hall other = secondHall(1, 2);
		SeatingPlan otherPlan = other.getSeatingPlans().get(0);
		// 1. Abfrage: Abgleich der Vorstellung (ihre Buchungen fragen erst danach, beim Einarbeiten)
		mine.setHallLookup(failingAt(1, lookup(other)));
		Other remote = other();
		remote.friday().setHallId(other.getId());
		Syncs.switchPlan(remote.friday(), otherPlan);
		remote.save();
		long before = files();

		ForeignResult result = mine.applyForeign(allUnits());

		assertEquals(1, result.warnings().size(), result.warnings().toString());
		assertTrue(result.deferred().isEmpty());
		Event rebuilt = mine.loadEvents().get(0);
		assertNotSame(event, rebuilt);
		assertEquals(other.getId(), rebuilt.getPresentations().get(0).getHallId());
		assertEquals(List.of("changing Prunksitzung", "changed Prunksitzung"), recorder.calls);
		assertSame(rebuilt, recorder.entities.get(0));
		mine.saveEvent(rebuilt);
		assertEquals(before, files());
	}

	@Test
	void staleEventObjectIsRefusedAfterARebuild() throws IOException {
		Hall other = secondHall(1, 2);
		mine.setHallLookup(failingAt(1, lookup(other)));
		Other remote = other();
		remote.friday().setHallId(other.getId());
		Syncs.switchPlan(remote.friday(), other.getSeatingPlans().get(0));
		remote.save();
		mine.applyForeign(allUnits());
		Event rebuilt = mine.loadEvents().get(0);
		assertNotSame(event, rebuilt);
		AtomicInteger saved = new AtomicInteger();
		mine.addListener(new RepositoryListener<>() {
			@Override
			public void saved(Event entity) {
				saved.incrementAndGet();
			}
		});
		long before = files();
		event.setName("Alt geändert");

		LockedUnitException refused = assertThrows(LockedUnitException.class, () -> mine.saveEvent(event));

		assertEquals("„Alt geändert“ wurde inzwischen auf einem anderen Rechner geändert. Bitte die Ansicht neu öffnen.",
				refused.getMessage());
		assertThrows(LockedUnitException.class, () -> mine.saveEvents(List.of(event)));
		assertEquals(before, files(), "nichts geschrieben");
		assertEquals(0, saved.get(), "nichts gemeldet");
		assertEquals(List.of(rebuilt), mine.loadEvents());

		rebuilt.setName("Neu");
		mine.saveEvent(rebuilt);
		assertEquals(1, saved.get());
	}

	@Test
	void eventDeletedElsewhereIsRefusedFromAStaleView() throws IOException {
		Other other = other();
		other.repository().deleteEvent(other.event());
		mine.applyForeign(List.of(head()));
		assertFalse(mine.loadEvents().contains(event));
		long before = files();
		// eine Ansicht hält das Event noch
		event.setName("Alt geändert");

		LockedUnitException refused = assertThrows(LockedUnitException.class, () -> mine.saveEvent(event));

		assertEquals("„Alt geändert“ wurde inzwischen auf einem anderen Rechner geändert. Bitte die Ansicht neu öffnen.",
				refused.getMessage());
		assertEquals(before, files(), "die fremde Löschung wird nicht überschrieben");
		assertTrue(sync.unitState(head()).head().deleted());
		assertTrue(mine.loadEvents().isEmpty());
	}

	@Test
	void deletingStaleEventObjectIsRejected() throws IOException {
		Other other = other();
		other.repository().deleteEvent(other.event());
		mine.applyForeign(List.of(head()));
		long before = files();
		AtomicInteger deleted = new AtomicInteger();
		mine.addListener(new RepositoryListener<>() {
			@Override
			public void deleted(Event entity) {
				deleted.incrementAndGet();
			}
		});

		LockedUnitException removed = assertThrows(LockedUnitException.class, () -> mine.deleteEvent(event));

		assertEquals("„Prunksitzung“ wurde inzwischen auf einem anderen Rechner geändert. Bitte die Ansicht neu öffnen.",
				removed.getMessage());
		assertEquals(before, files(), "nichts geschrieben");
		// der andere Rechner holt das Event zurück: Die Ansicht hält das Objekt von vorher
		other.repository().saveEvent(other.event());
		mine.applyForeign(List.of(head()));
		Event revived = mine.loadEvents().get(0);
		assertNotSame(event, revived);
		long afterRevive = files();

		assertThrows(LockedUnitException.class, () -> mine.deleteEvent(event));
		assertThrows(LockedUnitException.class, () -> mine.deleteEvents(List.of(event)));

		assertEquals(afterRevive, files(), "nichts geschrieben");
		assertEquals(0, deleted.get(), "nichts gemeldet");
		assertEquals(List.of(revived), mine.loadEvents());
		assertFalse(sync.unitState(head()).head().deleted());

		mine.deleteEvent(revived);
		assertTrue(mine.loadEvents().isEmpty());
		assertEquals(1, deleted.get());
	}

	@Test
	void eventDeletedLocallyCanBeSavedAgain() throws IOException {
		mine.deleteEvent(event);

		mine.saveEvent(event);

		assertFalse(sync.unitState(head()).head().deleted(), "der Nutzer holt sein Event zurück");
		assertTrue(mine.loadEvents().contains(event));
	}

	// <-- Einarbeiten

	// Regeln -->

	@Test
	void ownUploadIsKnownAndChangesNothing() throws IOException {
		seat(friday, 1).setLastName("Eigen");
		mine.saveEvent(event);

		ForeignResult result = mine.applyForeign(allUnits());

		assertTrue(recorder.calls.isEmpty());
		assertTrue(result.deferred().isEmpty());
		assertTrue(result.warnings().isEmpty());
		assertEquals("Eigen", seat(friday, 1).getLastName());
	}

	@Test
	void secondReportOfAppliedUnitIsKnown() {
		Other other = other();
		seat(other.friday(), 0).setLastName("Fremd");
		other.save();
		mine.applyForeign(List.of(seatUnit(friday, 0)));

		mine.applyForeign(List.of(seatUnit(friday, 0)));

		assertEquals(List.of("changing Prunksitzung", "changed Prunksitzung"), recorder.calls);
	}

	@Test
	void lostOwnVersionIsNotApplied(@TempDir Path dir) throws IOException {
		TestClock clock = new TestClock();
		Path shared = Files.createDirectories(dir.resolve("shared"));
		SyncService a = TestSyncServices.sharedMode(dir.resolve("a"), shared, "a", clock);
		SyncService b = TestSyncServices.sharedMode(dir.resolve("b"), shared, "b", clock);
		StoreEventRepository repositoryA = TestRepositories.events(a);
		Event eventA = new Event();
		eventA.setName("Prunksitzung");
		eventA.addPresentation("Freitag");
		repositoryA.saveEvent(eventA);
		TestSyncServices.tick(a);
		clock.advance(Duration.ofSeconds(30));
		TestSyncServices.tick(b);
		StoreEventRepository repositoryB = TestRepositories.events(b);
		Event eventB = repositoryB.loadEvents().get(0);
		Booking bert = eventB.getPresentations().get(0).addBooking();
		bert.setSeatId("sitz-1");
		bert.setLastName("Bert");
		repositoryB.saveEvent(eventB);
		TestSyncServices.tick(b);
		Booking anna = eventA.getPresentations().get(0).addBooking();
		anna.setSeatId("sitz-1");
		anna.setLastName("Anna");
		repositoryA.saveEvent(eventA);
		clock.advance(Duration.ofSeconds(30));
		// A lädt hoch, unterliegt und holt die Version von B ab
		TestSyncServices.tick(a);
		UnitKey seat = UnitKey.booking(eventA.getId(), eventA.getPresentations().get(0).getId(), "sitz-1");
		assertEquals("Bert", a.snapshots(List.of(seat)).get(seat).payload().get("lastName").asText());
		UnitSnapshot before = repositoryA.knownUnit(seat);

		ForeignResult result = repositoryA.applyForeign(List.of(seat));

		assertEquals("Anna", anna.getLastName());
		assertSame(anna, eventA.getPresentations().get(0).getBookings().get(0));
		assertEquals(1, eventA.getPresentations().get(0).getBookings().size());
		assertSame(before, repositoryA.knownUnit(seat));
		assertTrue(result.deferred().isEmpty());
	}

	@Test
	void locallyChangedBookingIsDeferredAndBaselineKept() throws IOException {
		Booking sold = seat(friday, 0);
		sold.setLastName("Mueller");
		UnitKey unit = seatUnit(friday, 0);
		VersionId before = mine.knownUnit(unit).version();
		Version foreign = foreignVersion(unit, "Fremd");

		ForeignResult result = mine.applyForeign(List.of(unit));

		assertEquals(List.of(new Deferral(unit, foreign.id(), "Fremd", sold)), result.deferred());
		assertEquals("Mueller", sold.getLastName());
		assertEquals(before, mine.knownUnit(unit).version());
		assertTrue(recorder.calls.isEmpty());
		assertEquals(result.deferred(), mine.retryDeferred().deferred(), "bleibt zurückgestellt");
	}

	@Test
	void unsavedSaleOnSameSeatIsDeferred() {
		Booking mySale = seat(friday, 1);
		mySale.setLastName("Eigen");
		Other other = other();
		seat(other.friday(), 1).setLastName("Fremd");
		other.save();

		ForeignResult result = mine.applyForeign(List.of(seatUnit(friday, 1)));

		assertEquals(1, result.deferred().size());
		assertSame(mySale, result.deferred().get(0).model());
		assertEquals("Eigen", mySale.getLastName());
		assertTrue(recorder.calls.isEmpty());
	}

	@Test
	void headDeletionIsDeferredWhileChildIsChanged() {
		seat(friday, 0).setLastName("Mueller");
		Other other = other();
		other.repository().deleteEvent(other.event());

		ForeignResult result = mine.applyForeign(List.of(head()));

		assertEquals(List.of(head()), result.deferred().stream().map(Deferral::unit).toList());
		assertSame(event, result.deferred().get(0).model());
		assertTrue(mine.loadEvents().contains(event));
		assertTrue(recorder.calls.isEmpty());
	}

	@Test
	void headDeletionIsDeferredWhileABookingIsInEditing() {
		Booking placeholder = seat(friday, 1);
		mine.setEditingCheck(o -> o == placeholder);
		Other other = other();
		other.repository().deleteEvent(other.event());

		ForeignResult result = mine.applyForeign(List.of(head()));

		assertEquals(List.of(head()), result.deferred().stream().map(Deferral::unit).toList());
		assertTrue(mine.loadEvents().contains(event));
	}

	@Test
	void archivingIsDeferredWhileABookingBelowIsChanged() {
		seat(friday, 1).setLastName("Eigen");
		Other other = other();
		other.event().setArchived(true);
		other.save();

		ForeignResult result = mine.applyForeign(List.of(head()));

		assertEquals(List.of(head()), result.deferred().stream().map(Deferral::unit).toList());
		assertFalse(event.isArchived(), "die Verkaufsansichten zeigen das Event weiter, der Verkauf bleibt speicherbar");
		assertTrue(recorder.calls.isEmpty());

		mine.saveEvent(event);
		mine.retryDeferred();

		assertTrue(event.isArchived(), "nach dem Speichern greift das Archivieren");
	}

	@Test
	void archivingIsDeferredWhileABookingIsInEditing() {
		Booking placeholder = seat(friday, 1);
		mine.setEditingCheck(o -> o == placeholder);
		Other other = other();
		other.event().setArchived(true);
		other.save();

		ForeignResult result = mine.applyForeign(List.of(head()));

		assertEquals(List.of(head()), result.deferred().stream().map(Deferral::unit).toList());
		assertFalse(event.isArchived());
	}

	@Test
	void archivingACleanEventIsApplied() {
		Other other = other();
		other.event().setArchived(true);
		other.save();

		ForeignResult result = mine.applyForeign(List.of(head()));

		assertTrue(result.deferred().isEmpty());
		assertTrue(event.isArchived());
	}

	@Test
	void hallSwitchIsDeferredWithItsBookingsWhileABookingBelowIsChanged() throws IOException {
		Booking mySale = seat(friday, 2);
		mySale.setLastName("Eigen");
		Booking sold = seat(friday, 0);
		Other other = other();
		// ohne Bestuhlung wird Müller "ohne Platz": seine Sitz-Einheit wird gelöscht, eine Einheit _<id> entsteht
		other.friday().setSeatingPlanId(null);
		Syncs.sync(other.friday(), null);
		other.save();
		UnitKey presentation = UnitKey.presentation(event.getId(), friday.getId());

		ForeignResult result = mine.applyForeign(allUnits());

		assertEquals(List.of(presentation), result.deferred().stream().map(Deferral::unit).toList());
		assertEquals(plan.getId(), friday.getSeatingPlanId());
		assertSame(sold, seat(friday, 0));
		assertEquals("Müller", sold.getLastName());
		assertEquals(6, friday.getBookings().size());
		assertSame(mySale, seat(friday, 2));
		assertEquals("Eigen", mySale.getLastName());
		assertEquals(Set.of(seatUnit(friday, 2)), mine.locallyChangedUnits());

		long versionsBefore = versions();
		mine.saveEvent(event);

		assertEquals(versionsBefore + 1, versions(), "nur der eigene Verkauf wird geschrieben");
		assertEquals(1, sync.history(seatUnit(friday, 2)).size());
	}

	@Test
	void unassignedForeignBookingWaitsWhileItsOldSeatIsInMyPlan() throws IOException {
		Booking sold = seat(friday, 0);
		Other other = other();
		// ohne Bestuhlung wird Müller "ohne Platz" unter _<id> und behält die Kennung seines alten Sitzes
		other.friday().setSeatingPlanId(null);
		Syncs.sync(other.friday(), null);
		other.save();
		Booking remote = other.friday().getBookings().get(0);
		UnitKey unassigned = UnitKey.unassignedBooking(event.getId(), friday.getId(), remote.getId());
		long before = files();

		// die Vorstellung ohne Bestuhlung ist noch nicht gemeldet: Der Abgleich setzte Müller auf seinen alten Sitz
		ForeignResult result = mine.applyForeign(List.of(seatUnit(friday, 0), unassigned));

		assertTrue(result.deferred().isEmpty(), "still, ohne Hinweis");
		assertSame(sold, seat(friday, 0));
		assertEquals("Müller", sold.getLastName(), "auch die Löschung der Sitz-Einheit wartet mit der Vorstellung");
		assertNull(mine.knownUnit(unassigned));
		mine.saveEvent(event);
		assertEquals(before, files(), "nichts Fremdes wird geschrieben oder gelöscht");

		mine.applyForeign(List.of(UnitKey.presentation(event.getId(), friday.getId())));

		assertNull(friday.getSeatingPlanId());
		assertEquals(List.of("Müller"), friday.getBookings().stream().map(Booking::getLastName).toList());
		assertTrue(friday.getBookings().get(0).isUnassigned());
		assertEquals(remote.getId(), friday.getBookings().get(0).getId());
		mine.saveEvent(event);
		assertEquals(before, files());
	}

	@Test
	void bookingsWaitWhileTheirPresentationIsAForkThatSwitchesThePlan() throws IOException {
		Booking sold = seat(friday, 0);
		Other other = other();
		other.friday().setSeatingPlanId(null);
		Syncs.sync(other.friday(), null);
		other.save();
		// A ändert die Vorstellung selbst und speichert, ohne Bs Stand zu kennen: seine Version unterliegt
		friday.setName("Freitagabend");
		mine.saveEvent(event);
		UnitKey presentation = UnitKey.presentation(event.getId(), friday.getId());
		assertEquals(1, sync.unitState(presentation).lost().size());
		long before = files();

		ForeignResult result = mine.applyForeign(allUnits());

		assertTrue(result.deferred().isEmpty(), "eine Gabelung bekommt keinen Hinweis, ihre Buchungen warten still");
		assertSame(sold, seat(friday, 0));
		assertEquals("Müller", sold.getLastName());
		assertEquals(plan.getId(), friday.getSeatingPlanId());
		assertEquals(6, friday.getBookings().size());
		mine.retryDeferred();
		assertEquals("Müller", sold.getLastName(), "sie warten, solange die Gabelung besteht");
		assertTrue(friday.getBookings().stream().noneMatch(Booking::isUnassigned));
		mine.saveEvent(event);
		assertEquals(before, files(), "nichts Fremdes wird geschrieben oder gelöscht");

		// passt der Stand wieder (hier: neu geladen, bis KARV-86 Gabelungen auflöst), ist die Buchung da
		Event reloaded = mine.reloadEvents().get(0);
		mine.applyForeign(allUnits());
		Presentation reloadedFriday = reloaded.getPresentations().get(0);
		assertEquals(List.of("Müller"), reloadedFriday.getBookings().stream().map(Booking::getLastName).toList());
		assertTrue(reloadedFriday.getBookings().get(0).isUnassigned());
		mine.saveEvent(reloaded);
		assertEquals(before, files());
	}

	@Test
	void bookingsUnderForkedPresentationWaitWithoutForkedParentsSet() throws IOException {
		Booking sold = seat(friday, 0);
		Other other = other();
		other.friday().setSeatingPlanId(null);
		Syncs.sync(other.friday(), null);
		other.save();
		friday.setName("Freitagabend");
		mine.saveEvent(event);
		UnitKey presentation = UnitKey.presentation(event.getId(), friday.getId());
		assertEquals(1, sync.unitState(presentation).lost().size());
		UnitKey unassigned = UnitKey.unassignedBooking(event.getId(), friday.getId(),
				other.friday().getBookings().get(0).getId());
		long before = files();

		// Die Gabelung der Vorstellung wird nie gemeldet; ihr Index-Stand (ohne Bestuhlung) genügt, damit die Buchungen warten
		ForeignResult result = mine.applyForeign(List.of(seatUnit(friday, 0), unassigned));

		assertTrue(result.deferred().isEmpty(), "still, ohne Hinweis");
		assertSame(sold, seat(friday, 0));
		assertEquals("Müller", sold.getLastName(), "auch die Löschung des Sitzes wartet");
		assertEquals(6, friday.getBookings().size());
		assertTrue(friday.getBookings().stream().noneMatch(Booking::isUnassigned));
		assertNull(mine.knownUnit(unassigned));
		mine.saveEvent(event);
		assertEquals(before, files(), "nichts Fremdes wird geschrieben oder gelöscht");
	}

	@Test
	void bookingChangedInTheSameBatchAsItsDeletedPresentationIsOnlyAdopted() throws IOException {
		Other remote = other();
		remote.event().getPresentations().remove(remote.friday());
		remote.save();
		UnitKey unit = seatUnit(friday, 0);
		Version written = foreignVersion(unit, "Fremd");

		// Vorstellung und Buchung kommen in einem Schub: Mit der Vorstellung verlässt auch die Buchung das Modell, nichts wartet
		mine.applyForeign(allUnits());

		assertTrue(event.getPresentations().isEmpty());
		assertNotNull(mine.knownUnit(unit), "die Buchung geht in den Vergleichsstand, statt zu warten");
		assertEquals(written.id(), mine.knownUnit(unit).version());
		assertTrue(mine.retryDeferred().deferred().isEmpty());
		assertEquals(written.id(), mine.knownUnit(unit).version());
	}

	/** B storniert Müller (Sitz 0) und stellt danach die Vorstellung auf die zweite Halle um. */
	private UnitKey remoteCancelsThenSwitches(Hall other) {
		Other remote = other();
		seat(remote.friday(), 0).clearCustomerData();
		remote.save();
		remote.friday().setHallId(other.getId());
		Syncs.switchPlan(remote.friday(), other.getSeatingPlans().get(0));
		remote.save();
		return UnitKey.presentation(event.getId(), friday.getId());
	}

	private void assertCancelledMullerIsGoneAndNothingIsWritten(long before) throws IOException {
		assertTrue(friday.getBookings().stream().noneMatch(Booking::hasData),
				"die Stornierung gilt: " + friday.getBookings().stream().filter(Booking::hasData)
						.map(b -> b.getLastName() + "@" + b.getSeatId()).toList());
		mine.saveEvent(event);
		assertEquals(before, files(), "die Stornierung wird nicht durch einen neuen Verkauf überschrieben");
	}

	@Test
	void cancellationReportedBeforeThePlanSwitchOfItsPresentationStaysCancelled() throws IOException {
		Hall other = secondHall(1, 2);
		mine.setHallLookup(lookup(other));
		UnitKey presentation = remoteCancelsThenSwitches(other);
		long before = files();

		mine.applyForeign(List.of(seatUnit(friday, 0)));
		assertEquals("Müller", seat(friday, 0).getLastName(), "die Löschung wartet mit der Vorstellung");
		mine.applyForeign(List.of(presentation));

		assertCancelledMullerIsGoneAndNothingIsWritten(before);
	}

	@Test
	void cancellationInTheSameBatchAsThePlanSwitchOfItsPresentationStaysCancelled() throws IOException {
		Hall other = secondHall(1, 2);
		mine.setHallLookup(lookup(other));
		remoteCancelsThenSwitches(other);
		long before = files();

		mine.applyForeign(allUnits());

		assertCancelledMullerIsGoneAndNothingIsWritten(before);
	}

	@Test
	void cancellationReportedAfterThePlanSwitchOfItsPresentationStaysCancelled() throws IOException {
		Hall other = secondHall(1, 2);
		mine.setHallLookup(lookup(other));
		UnitKey presentation = remoteCancelsThenSwitches(other);
		long before = files();

		// erst die Vorstellung: Der Abgleich setzt Müller auf einen Sitz der neuen Bestuhlung; dann die Löschung seines alten
		mine.applyForeign(List.of(presentation));
		mine.applyForeign(List.of(seatUnit(friday, 0)));

		assertCancelledMullerIsGoneAndNothingIsWritten(before);
	}

	@Test
	void cancellationReportedAfterTheMovedBookingArrivedDoesNotClearTheMovedBooking() throws IOException {
		Hall other = secondHall(1, 2);
		mine.setHallLookup(lookup(other));
		Booking sold = seat(friday, 0);
		remoteSwitchesTo(other);
		long before = files();
		UnitKey oldSeat = seatUnit(friday, 0);
		UnitKey newSeat = UnitKey.booking(event.getId(), friday.getId(), other.getSeatingPlans().get(0).getSeats().get(0).getId());

		// Müllers neue Einheit kommt vor der Löschung der alten: Dann gehört die Buchung dem neuen Sitz
		mine.applyForeign(List.of(UnitKey.presentation(event.getId(), friday.getId())));
		mine.applyForeign(List.of(newSeat));
		mine.applyForeign(List.of(oldSeat));

		assertSame(sold, friday.getBookings().get(0));
		assertEquals("Müller", sold.getLastName());
		mine.saveEvent(event);
		assertEquals(before, files());
	}

	@Test
	void moveAgainstForeignCancellationIsDeferredNotConverged() throws IOException {
		Booking sold = seat(friday, 0);
		UnitKey oldSeat = seatUnit(friday, 0);
		// B verschiebt Müller auf Sitz 1 (ungespeichert): Sitz 0 fehlt im Modell, Sitz 1 trägt dieselbe Buchung
		assertTrue(BookingSync.assign(friday, plan, sold, planSeat(1)));
		// A storniert Müller auf Sitz 0
		Other remote = other();
		seat(remote.friday(), 0).clearCustomerData();
		remote.save();
		long before = files();

		ForeignResult result = mine.applyForeign(List.of(oldSeat));

		assertEquals(List.of(oldSeat), result.deferred().stream().map(Deferral::unit).toList(),
				"die Stornierung wird nicht still übernommen");
		assertEquals("Müller", sold.getLastName());
		assertEquals(planSeat(1).getId(), sold.getSeatId());
		assertFalse(mine.knownUnit(oldSeat).deleted(), "der Vergleichsstand kennt die Löschung noch nicht");
		assertEquals(before, files());
	}

	@Test
	void cancellationOfABookingEditedOnItsSeatThenDerivedAwayIsDeferred() throws IOException {
		Booking sold = seat(friday, 0);
		UnitKey oldSeat = seatUnit(friday, 0);
		// der Nutzer ändert Müller auf Sitz 0 (ungespeichert) ...
		sold.setFirstName("Hans");
		// ... dann setzt ein Abgleich die Buchung vom Sitz (etwa weil ein fremder Hallenstand den Sitz streicht): ohne Platz
		mine.deriving(event, () -> sold.setUnassigned(true));
		assertEquals(Set.of(oldSeat), mine.locallyChangedUnits(), "die eigene Änderung steht noch auf dem alten Sitz");
		// A storniert Müller auf Sitz 0
		Other remote = other();
		seat(remote.friday(), 0).clearCustomerData();
		remote.save();
		long before = files();

		ForeignResult result = mine.applyForeign(List.of(oldSeat));

		assertEquals(List.of(oldSeat), result.deferred().stream().map(Deferral::unit).toList(),
				"die Stornierung trifft die Eingabe nicht still");
		assertEquals("Hans", sold.getFirstName());
		assertEquals("Müller", sold.getLastName());
		assertTrue(friday.getBookings().contains(sold));
		assertEquals(before, files());
	}

	@Test
	void deletionOfTheOldSeatOfAMoveWhoseNewSeatIsAlreadyKnownIsAdoptedSilently() throws IOException {
		Booking sold = seat(friday, 0);
		UnitKey oldSeat = seatUnit(friday, 0);
		UnitKey newSeat = seatUnit(friday, 1);
		// A verschiebt Müller auf Sitz 1 und speichert
		Other remote = other();
		assertTrue(BookingSync.assign(remote.friday(), plan, seat(remote.friday(), 0), planSeat(1)));
		remote.save();
		// B bekommt zuerst Sitz 1: Müller steht kurz doppelt im Modell (Sitz 0 und Sitz 1)
		mine.applyForeign(List.of(newSeat));
		assertEquals(2, friday.getBookings().stream().filter(b -> sold.getId().equals(b.getId())).count(),
				"das kurze Fenster, in dem die Buchung doppelt im Modell steht");
		// der Nutzer räumt die Dublette auf Sitz 0 ab
		sold.clearCustomerData();
		assertEquals(Set.of(oldSeat), mine.locallyChangedUnits());
		long before = files();

		ForeignResult result = mine.applyForeign(List.of(oldSeat));

		assertTrue(result.deferred().isEmpty(), "das Modell hat genau den fremden Stand: " + result.deferred());
		assertTrue(mine.retryDeferred().deferred().isEmpty());
		assertEquals(Set.of(), mine.locallyChangedUnits());
		assertNotNull(mine.knownUnit(oldSeat));
		assertTrue(mine.knownUnit(oldSeat).deleted());
		mine.saveEvent(event);
		assertEquals(before, files(), "nichts Fremdes wird als eigene Version geschrieben");
	}

	@Test
	void cancellationOfABookingNotMovedInTheModelIsStillAdoptedSilently() throws IOException {
		UnitKey oldSeat = seatUnit(friday, 0);
		// B hat Müller auf Sitz 0 gelöscht (ungespeichert), A storniert ihn ebenfalls
		seat(friday, 0).clearCustomerData();
		Other remote = other();
		seat(remote.friday(), 0).clearCustomerData();
		remote.save();

		ForeignResult result = mine.applyForeign(List.of(oldSeat));

		assertTrue(result.deferred().isEmpty(), result.deferred().toString());
		assertEquals(Set.of(), mine.locallyChangedUnits());
	}

	@Test
	void derivedBookingMovedAwayBeforeForeignStateArrivesIsNotShownTwice() throws IOException {
		Hall other = secondHall(1, 2);
		SeatingPlan otherPlan = other.getSeatingPlans().get(0);
		mine.setHallLookup(lookup(other));
		Booking sold = seat(friday, 0);
		remoteSwitchesTo(other);
		UnitKey derivedSeat = UnitKey.booking(event.getId(), friday.getId(), otherPlan.getSeats().get(0).getId());
		UnitKey chosenSeat = UnitKey.booking(event.getId(), friday.getId(), otherPlan.getSeats().get(1).getId());
		// erst nur die Vorstellung: Der Abgleich setzt Müller auf den ersten Sitz der neuen Bestuhlung ("abgeleitet")
		mine.applyForeign(List.of(UnitKey.presentation(event.getId(), friday.getId())));
		assertEquals(otherPlan.getSeats().get(0).getId(), sold.getSeatId());
		// der Nutzer verschiebt die abgeleitete Buchung auf den zweiten Sitz, bevor der fremde Buchungsstand kommt
		assertTrue(BookingSync.assign(friday, otherPlan, sold, otherPlan.getSeats().get(1)));

		ForeignResult result = mine.applyForeign(allUnits());

		// Zusammenführung erst nach dem Speichern, über die Gabelung am alten Sitz (siehe ConflictScenarioTest)
		assertMovedAwayWaits(result, sold, chosenSeat, derivedSeat);
		assertEquals("Müller", sold.getLastName());
	}

	@Test
	void derivedBookingMovedAwayIsNotCancelled() throws IOException {
		Hall other = secondHall(1, 2);
		SeatingPlan otherPlan = other.getSeatingPlans().get(0);
		mine.setHallLookup(lookup(other));
		Booking sold = seat(friday, 0);
		// der andere Rechner wechselt die Halle und ändert im selben Speichern den Vornamen der umgesetzten Buchung
		Other remote = other();
		remote.friday().setHallId(other.getId());
		Syncs.switchPlan(remote.friday(), otherPlan);
		withId(remote.friday(), sold.getId()).get(0).setFirstName("Hans");
		remote.save();
		UnitKey derivedSeat = UnitKey.booking(event.getId(), friday.getId(), otherPlan.getSeats().get(0).getId());
		UnitKey chosenSeat = UnitKey.booking(event.getId(), friday.getId(), otherPlan.getSeats().get(1).getId());
		mine.applyForeign(List.of(UnitKey.presentation(event.getId(), friday.getId())));
		assertNull(sold.getFirstName(), "abgeleitet ist der alte Stand");
		assertTrue(BookingSync.assign(friday, otherPlan, sold, otherPlan.getSeats().get(1)));

		ForeignResult result = mine.applyForeign(allUnits());

		// als Storno nähme das Einarbeiten den fremden Stand von X1 als Basis der Löschung, und "Hans" ginge beim Speichern unter
		assertMovedAwayWaits(result, sold, chosenSeat, derivedSeat);
	}

	@Test
	void derivedBookingMovedTwiceDefersItsForeignStates() throws IOException {
		Hall other = secondHall(1, 3);
		SeatingPlan otherPlan = other.getSeatingPlans().get(0);
		mine.setHallLookup(lookup(other));
		Booking sold = seat(friday, 0);
		remoteSwitchesTo(other);
		UnitKey derivedSeat = UnitKey.booking(event.getId(), friday.getId(), otherPlan.getSeats().get(0).getId());
		UnitKey lastSeat = UnitKey.booking(event.getId(), friday.getId(), otherPlan.getSeats().get(2).getId());
		mine.applyForeign(List.of(UnitKey.presentation(event.getId(), friday.getId())));
		assertTrue(BookingSync.assign(friday, otherPlan, sold, otherPlan.getSeats().get(1)));
		assertTrue(BookingSync.assign(friday, otherPlan, sold, otherPlan.getSeats().get(2)));

		ForeignResult result = mine.applyForeign(allUnits());

		assertMovedAwayWaits(result, sold, lastSeat, derivedSeat);
	}

	/**
	 * Die abgeleitete Buchung, die der Nutzer von {@code derivedSeat} auf {@code chosenSeat} verschoben hat, steht einmal im
	 * Modell, dort. Die fremden Stände von altem und abgeleitetem Sitz warten mit Hinweis, und der Vergleichsstand hält den
	 * alten Sitz mit seiner Buchung: Das Speichern zieht von dort um.
	 */
	private void assertMovedAwayWaits(ForeignResult result, Booking sold, UnitKey chosenSeat, UnitKey derivedSeat) {
		UnitKey oldSeat = seatUnit(friday, 0);
		assertEquals(Set.of(oldSeat, derivedSeat), result.deferred().stream().map(Deferral::unit).collect(Collectors.toSet()));
		assertTrue(result.deferred().stream().noneMatch(Deferral::silent), result.deferred().toString());
		assertEquals(List.of(sold), withId(friday, sold.getId()), "die Buchung steht einmal im Modell");
		assertEquals(chosenSeat.bookingDir(), sold.getSeatId(), "dort, wohin der Nutzer sie verschoben hat");
		assertNull(mine.knownUnit(derivedSeat), "der abgeleitete Sitz geht nicht in den Vergleichsstand");
		UnitSnapshot known = mine.knownUnit(oldSeat);
		assertTrue(known != null && known.isLive(), "der alte Sitz steht mit seiner Buchung im Vergleichsstand");
		assertEquals(sold.getId(), UnitMapper.readUnit(known, Booking.class).getId());
	}

	@Test
	void newPresentationLeavesOutBookingsOnSeatsOfAHallNotYetKnown() throws IOException {
		Hall other = secondHall(1, 2);
		SeatingPlan otherPlan = other.getSeatingPlans().get(0);
		AtomicBoolean arrived = new AtomicBoolean(false);
		Function<String, Hall> halls = lookup(other);
		mine.setHallLookup(id -> other.getId().equals(id) && !arrived.get() ? null : halls.apply(id));
		Other remote = other();
		Presentation saturday = remote.event().addPresentation("Samstag");
		saturday.setHallId(other.getId());
		saturday.setSeatingPlanId(otherPlan.getId());
		Syncs.sync(saturday, otherPlan);
		saturday.getBookings().get(1).setLastName("Schmitz");
		remote.save();
		UnitKey booking = UnitKey.booking(event.getId(), saturday.getId(), otherPlan.getSeats().get(1).getId());
		long before = files();

		ForeignResult result = mine.applyForeign(allUnits());

		assertTrue(result.deferred().isEmpty());
		assertEquals(List.of("Freitag", "Samstag"),
				event.getPresentations().stream().map(Presentation::getName).toList());
		Presentation added = event.getPresentations().get(1);
		assertTrue(added.getBookings().isEmpty(), "ohne bekannte Halle bleibt die Buchung draußen");
		assertNull(mine.knownUnit(booking));
		mine.saveEvent(event);
		assertEquals(before, files(), "nichts Fremdes wird geschrieben oder gelöscht");

		arrived.set(true);
		mine.retryDeferred();

		assertEquals(List.of("Schmitz"), added.getBookings().stream().map(Booking::getLastName).toList());
		assertSame(added, added.getBookings().get(0).getParent());
		mine.saveEvent(event);
		assertEquals(before, files());
	}

	/** B legt die Vorstellung "Samstag" in einer zweiten Halle an und verkauft dort Sitz 2 an "Schmitz". */
	private record SplitSale(Presentation saturday, UnitKey booking, UnitKey presentation, SeatingPlan plan) {
	}

	/** Wie {@link SplitSale}; A kennt die zweite Halle erst, wenn {@code arrived} gesetzt ist. */
	private SplitSale saleInAPresentationOfAHallNotYetKnown(AtomicBoolean arrived) {
		Hall other = secondHall(1, 2);
		SeatingPlan otherPlan = other.getSeatingPlans().get(0);
		Function<String, Hall> halls = lookup(other);
		mine.setHallLookup(id -> other.getId().equals(id) && !arrived.get() ? null : halls.apply(id));
		Other remote = other();
		Presentation saturday = remote.event().addPresentation("Samstag");
		saturday.setHallId(other.getId());
		saturday.setSeatingPlanId(otherPlan.getId());
		Syncs.sync(saturday, otherPlan);
		saturday.getBookings().get(1).setLastName("Schmitz");
		remote.save();
		return new SplitSale(saturday,
				UnitKey.booking(event.getId(), saturday.getId(), otherPlan.getSeats().get(1).getId()),
				UnitKey.presentation(event.getId(), saturday.getId()), otherPlan);
	}

	@Test
	void bookingBeforeItsPresentationWaitsUntilTheHallArrives() throws IOException {
		AtomicBoolean arrived = new AtomicBoolean(false);
		SplitSale sale = saleInAPresentationOfAHallNotYetKnown(arrived);
		long before = files();

		// die Buchung kommt vor ihrer Vorstellung, die Vorstellung vor ihrer Halle
		mine.applyForeign(List.of(sale.booking()));
		assertEquals(1, event.getPresentations().size());
		mine.applyForeign(List.of(sale.presentation()));
		Presentation added = event.getPresentations().get(1);
		assertTrue(added.getBookings().isEmpty());
		mine.retryDeferred();
		assertTrue(added.getBookings().isEmpty(), "sie wartet weiter, statt als bekannt herauszufallen");
		mine.saveEvent(event);
		assertEquals(before, files());

		arrived.set(true);
		mine.retryDeferred();

		assertEquals(List.of("Schmitz"), added.getBookings().stream().map(Booking::getLastName).toList());
		mine.saveEvent(event);
		assertEquals(before, files(), "nichts Fremdes wird geschrieben oder gelöscht");
	}

	@Test
	void saleOnASeatWhoseForeignBookingWaitsForksInsteadOfOverwritingIt() throws IOException {
		AtomicBoolean arrived = new AtomicBoolean(false);
		SplitSale sale = saleInAPresentationOfAHallNotYetKnown(arrived);
		mine.applyForeign(List.of(sale.booking()));
		mine.applyForeign(List.of(sale.presentation()));
		Presentation added = event.getPresentations().get(1);
		// die Halle kommt an und eine Ansicht bereitet die Vorstellung vor, bevor die Buchung erneut geprüft wird
		arrived.set(true);
		Syncs.sync(added, sale.plan());
		Booking mySale = added.getBookings().stream()
				.filter(b -> sale.booking().bookingDir().equals(b.getSeatId())).findFirst().orElseThrow();
		assertFalse(mySale.hasData(), "der Sitz sieht frei aus");
		mySale.setLastName("Eigen");

		ForeignResult result = mine.applyForeign(List.of());
		assertEquals(List.of(sale.booking()), result.deferred().stream().map(Deferral::unit).toList(),
				"der fremde Verkauf auf demselben Platz wird gemeldet");
		mine.saveEvent(event);

		UnitState state = sync.unitState(sale.booking());
		assertEquals("Schmitz", state.head().payload().get("lastName").asText(), "Bs Verkauf bleibt gültig");
		assertEquals(1, state.lost().size(), "As Verkauf tritt als Gabelung an, statt still darüber zu schreiben");
		assertEquals(2, sync.history(sale.booking()).size());
	}

	/** Ein neues Event "Kinderfasching" von B, dessen Vorstellung in einer Halle liegt, die A erst kennt, wenn {@code arrived} gesetzt ist. */
	private record NewEventInUnknownHall(Event children, UnitKey booking, SeatingPlan plan) {
	}

	private NewEventInUnknownHall newEventWithSaleInAHallNotYetKnown(AtomicBoolean arrived) {
		Hall other = secondHall(1, 2);
		SeatingPlan otherPlan = other.getSeatingPlans().get(0);
		Function<String, Hall> halls = lookup(other);
		mine.setHallLookup(id -> other.getId().equals(id) && !arrived.get() ? null : halls.apply(id));
		StoreEventRepository others = TestRepositories.events(sync);
		others.loadEvents();
		Event children = new Event();
		children.setName("Kinderfasching");
		Presentation sunday = children.addPresentation("Sonntag");
		sunday.setHallId(other.getId());
		sunday.setSeatingPlanId(otherPlan.getId());
		Syncs.sync(sunday, otherPlan);
		sunday.getBookings().get(1).setLastName("Klein");
		others.saveEvent(children);
		return new NewEventInUnknownHall(children,
				UnitKey.booking(children.getId(), sunday.getId(), otherPlan.getSeats().get(1).getId()), otherPlan);
	}

	private Event cachedEvent(String id) {
		return mine.loadEvents().stream().filter(e -> e.getId().equals(id)).findFirst().orElseThrow();
	}

	@Test
	void waitingBookingHasNoBaselineUntilPlaced() throws IOException {
		AtomicBoolean arrived = new AtomicBoolean(false);
		NewEventInUnknownHall sale = newEventWithSaleInAHallNotYetKnown(arrived);

		// das neue Event kommt, die Halle seiner Vorstellung nicht: Die Buchung findet ihren Sitz nicht
		mine.applyForeign(sync.eventUnits(sale.children().getId()));

		Event added = cachedEvent(sale.children().getId());
		assertTrue(added.getPresentations().get(0).getBookings().stream().noneMatch(Booking::hasData));
		assertNull(mine.knownUnit(sale.booking()), "eine wartende Einheit gehört nicht in den Vergleichsstand");
		assertNotNull(mine.knownUnit(UnitKey.event(added.getId())));
		long before = files();
		mine.saveEvent(added);
		assertEquals(before, files(), "nichts Fremdes wird geschrieben oder gelöscht");

		arrived.set(true);
		mine.retryDeferred();

		Booking placed = added.getPresentations().get(0).getBookings().stream()
				.filter(b -> sale.booking().bookingDir().equals(b.getSeatId())).findFirst().orElseThrow();
		assertEquals("Klein", placed.getLastName());
		assertNotNull(mine.knownUnit(sale.booking()));
		assertTrue(mine.locallyChangedUnits().isEmpty(), "angezeigt und unverändert: kein Anlass zur Rückstellung");
		mine.saveEvent(added);
		assertEquals(before, files());
	}

	@Test
	void waitingBookingStaysWaitingAfterReload() throws IOException {
		Hall other = secondHall(1, 2);
		SeatingPlan otherPlan = other.getSeatingPlans().get(0);
		String missingSeat = otherPlan.getSeats().get(1).getId();
		Other remote = other();
		remote.friday().setHallId(other.getId());
		Syncs.switchPlan(remote.friday(), otherPlan);
		remote.friday().getBookings().stream().filter(b -> missingSeat.equals(b.getSeatId())).findFirst().orElseThrow()
				.setLastName("Fremd");
		remote.save();
		UnitKey unit = UnitKey.booking(event.getId(), friday.getId(), missingSeat);
		// Nach dem Neustart kennt dieser Rechner die Halle noch ohne den zweiten Sitz
		ObjectMapper mapper = JsonMapperFactory.create();
		Hall stale = mapper.readValue(mapper.writeValueAsBytes(other), Hall.class);
		stale.getSeatingPlans().get(0).getTables().get(0).getSeats().remove(1);
		AtomicReference<Hall> known = new AtomicReference<>(stale);
		StoreEventRepository restarted = TestRepositories.events(sync);
		restarted.setHallLookup(id -> other.getId().equals(id) ? known.get() : hall.getId().equals(id) ? hall : null);

		Event loaded = restarted.loadEvents().stream().filter(e -> e.getId().equals(event.getId())).findFirst()
				.orElseThrow();

		Presentation loadedFriday = loaded.getPresentations().get(0);
		assertEquals(otherPlan.getId(), loadedFriday.getSeatingPlanId());
		assertTrue(loadedFriday.getBookings().stream().noneMatch(b -> "Fremd".equals(b.getLastName())),
				"die Buchung auf dem fehlenden Sitz steht nicht im Modell");
		assertNull(restarted.knownUnit(unit), "sie hat keinen Vergleichsstand");
		long before = files();
		assertTrue(restarted.retryDeferred().deferred().isEmpty(), "sie wartet still und wird erneut geprüft");
		assertTrue(loadedFriday.getBookings().stream().noneMatch(b -> "Fremd".equals(b.getLastName())));
		assertNull(restarted.knownUnit(unit));
		restarted.saveEvent(loaded);
		assertEquals(before, files(), "nichts Fremdes wird geschrieben oder gelöscht");

		known.set(other);
		restarted.retryDeferred();

		Booking placed = loadedFriday.getBookings().stream().filter(b -> missingSeat.equals(b.getSeatId())).findFirst()
				.orElseThrow();
		assertEquals("Fremd", placed.getLastName());
		assertNotNull(restarted.knownUnit(unit));
		restarted.saveEvent(loaded);
		assertEquals(before, files());
	}

	@Test
	void bookingBeforeItsPresentationIsNotInBaselineAndAppearsWithIt() throws IOException {
		Other other = other();
		Presentation saturday = other.event().addPresentation("Samstag");
		saturday.setHallId(hall.getId());
		saturday.setSeatingPlanId(plan.getId());
		Syncs.sync(saturday, plan);
		seat(saturday, 2).setLastName("Schmitz");
		other.save();
		UnitKey booking = seatUnit(saturday, 2);
		long before = files();

		mine.applyForeign(List.of(booking));

		assertNull(mine.knownUnit(booking), "die Buchung wartet auf ihre Vorstellung, ohne Vergleichsstand");
		assertEquals(1, event.getPresentations().size());
		assertTrue(mine.retryDeferred().deferred().isEmpty());
		assertTrue(recorder.calls.isEmpty(), "das Warten ändert nichts, also meldet es nichts");

		mine.applyForeign(List.of(UnitKey.presentation(event.getId(), saturday.getId())));

		Presentation added = event.getPresentations().get(1);
		assertEquals("Schmitz", seat(added, 2).getLastName());
		assertNotNull(mine.knownUnit(booking));
		assertTrue(mine.locallyChangedUnits().isEmpty());
		mine.saveEvent(event);
		assertEquals(before, files(), "nichts Fremdes wird geschrieben oder gelöscht");
	}

	@Test
	void saleOnSeatOfWaitingForeignBookingForks() throws IOException {
		AtomicBoolean arrived = new AtomicBoolean(false);
		NewEventInUnknownHall sale = newEventWithSaleInAHallNotYetKnown(arrived);
		mine.applyForeign(sync.eventUnits(sale.children().getId()));
		Event added = cachedEvent(sale.children().getId());
		// die Halle kommt an, eine Ansicht bereitet die Vorstellung vor: Der Sitz sieht frei aus, und der Nutzer verkauft ihn
		arrived.set(true);
		Presentation sunday = added.getPresentations().get(0);
		Syncs.sync(sunday, sale.plan());
		Booking mySale = sunday.getBookings().stream().filter(b -> sale.booking().bookingDir().equals(b.getSeatId()))
				.findFirst().orElseThrow();
		assertFalse(mySale.hasData(), "der Sitz sieht frei aus");
		mySale.setLastName("Eigen");

		mine.saveEvent(added);

		List<Version> history = sync.history(sale.booking());
		assertEquals(2, history.size());
		Version ours = history.stream().filter(v -> "Eigen".equals(v.payload().get("lastName").asText())).findFirst()
				.orElseThrow();
		assertEquals(List.of(), ours.parents(), "eine Gabelung, nicht der Nachfolger des fremden Verkaufs");
		UnitState state = sync.unitState(sale.booking());
		assertEquals("Klein", state.head().payload().get("lastName").asText(), "Bs Verkauf bleibt gültig");
		assertEquals(1, state.lost().size());
	}

	@Test
	void failedAssemblyOfANewEventIsRetried() throws IOException {
		StoreEventRepository others = TestRepositories.events(sync);
		others.loadEvents();
		Event children = new Event();
		children.setName("Kinderfasching");
		Presentation sunday = children.addPresentation("Sonntag");
		sunday.setHallId(hall.getId());
		sunday.setSeatingPlanId(plan.getId());
		Syncs.sync(sunday, plan);
		seat(sunday, 0).setLastName("Klein");
		others.saveEvent(children);
		// beim neuen Event fragt erst das Zusammensetzen nach der Halle
		mine.setHallLookup(failingAt(1, lookup()));

		ForeignResult failed = mine.applyForeign(List.of(UnitKey.event(children.getId())));
		assertEquals(1, failed.warnings().size(), failed.warnings().toString());
		assertEquals(1, mine.loadEvents().size());

		mine.retryDeferred();

		Event added = mine.loadEvents().stream().filter(e -> e.getId().equals(children.getId())).findFirst()
				.orElseThrow();
		assertEquals("Klein", seat(added.getPresentations().get(0), 0).getLastName());
	}

	@Test
	void unitsOfAnEventWhoseDecisionFailedAreRetried() {
		AtomicBoolean broken = new AtomicBoolean(true);
		mine.setEditingCheck(o -> {
			if (broken.get()) {
				throw new IllegalStateException("Registratur kaputt");
			}
			return false;
		});
		Other other = other();
		seat(other.friday(), 0).setLastName("Fremd");
		other.save();

		ForeignResult failed = mine.applyForeign(List.of(seatUnit(friday, 0)));
		assertEquals(1, failed.warnings().size(), failed.warnings().toString());
		assertEquals("Müller", seat(friday, 0).getLastName());

		broken.set(false);
		ForeignResult retried = mine.retryDeferred();

		assertTrue(retried.warnings().isEmpty());
		assertEquals("Fremd", seat(friday, 0).getLastName());
	}

	@Test
	void failingEditingCheckDuringRecoveryStillPairsTheNotifications() {
		Hall other = secondHall(1, 2);
		// gemeldet ist nur die Vorstellung: Die 1. Abfrage ist ihr Abgleich
		mine.setHallLookup(failingAt(1, lookup(other)));
		mine.setEditingCheck(o -> {
			if (o == event) {
				throw new IllegalStateException("Registratur kaputt");
			}
			return false;
		});
		Other remote = other();
		remote.friday().setHallId(other.getId());
		Syncs.switchPlan(remote.friday(), other.getSeatingPlans().get(0));
		remote.save();
		UnitKey presentation = UnitKey.presentation(event.getId(), friday.getId());

		ForeignResult result = mine.applyForeign(List.of(presentation));

		assertEquals(List.of("changing Prunksitzung", "changed Prunksitzung"), recorder.calls);
		assertSame(event, mine.loadEvents().get(0));
		assertEquals(List.of(presentation), result.deferred().stream().map(Deferral::unit).toList());
	}

	@Test
	void deferredUnitIsAppliedOnRetryAfterEditingEnds() throws IOException {
		Booking sold = seat(friday, 0);
		AtomicBoolean editing = new AtomicBoolean(true);
		mine.setEditingCheck(o -> editing.get() && o == sold);
		Other other = other();
		seat(other.friday(), 0).setLastName("Fremd");
		other.save();
		assertEquals(1, mine.applyForeign(List.of(seatUnit(friday, 0))).deferred().size());
		assertEquals("Müller", sold.getLastName());
		long before = files();

		editing.set(false);
		ForeignResult result = mine.retryDeferred();

		assertTrue(result.deferred().isEmpty());
		assertEquals("Fremd", sold.getLastName());
		assertEquals(List.of("changing Prunksitzung", "changed Prunksitzung"), recorder.calls);
		mine.saveEvent(event);
		assertEquals(before, files());
	}

	@Test
	void unreadableForeignBookingLeavesTheModel() throws IOException {
		Booking sold = seat(friday, 0);
		UnitKey unit = seatUnit(friday, 0);
		ObjectNode broken = JsonMapperFactory.create().createObjectNode();
		broken.put("id", "andere-id");
		sync.append("fremd", List.of(new Change(unit, List.of(sync.unitState(unit).head().id()), broken, false)));
		long before = files();

		ForeignResult result = mine.applyForeign(List.of(unit));

		assertSame(sold, seat(friday, 0));
		assertFalse(sold.hasData(), "der Sitz zeigt wieder den leeren Platzhalter");
		assertEquals(List.of("Eine Buchung von \"Freitag\" konnte nicht gelesen werden und fehlt."), result.warnings());
		mine.saveEvent(event);
		assertEquals(before, files(), "die unlesbare Einheit wird weder gelöscht noch überschrieben");
		seat(friday, 1).setLastName("Eigen");
		mine.saveEvent(event);
		assertEquals(2, sync.history(unit).size());
		assertTrue(sync.history(unit).stream().noneMatch(Version::deleted));
	}

	@Test
	void lockedForeignUnitIsLoadedWithWarning() throws IOException {
		Booking sold = seat(friday, 0);
		UnitKey unit = seatUnit(friday, 0);
		foreignVersion(unit, "Fremd");
		Version damaged = foreignVersion(unit, "Kaputt");
		Files.writeString(appData.resolve("data/" + unit.relativePath() + "/" + damaged.id() + ".json"), "kaputt");
		sync.unitState(unit);

		ForeignResult result = mine.applyForeign(List.of(unit));

		assertEquals("Fremd", sold.getLastName());
		assertEquals(List.of(StoreMessages.damaged(unit.relativePath())), result.warnings());
		sold.setLastName("Neu");
		assertThrows(LockedUnitException.class, () -> mine.saveEvent(event));
	}

	// Inhaltlich zu neu (KARV-135) -->

	/**
	 * Ein neueres Programm verlangt an der Vorstellung ein Merkmal, das dieses nicht kennt: Sie fehlt samt Buchungen im
	 * Modell, ohne Unlesbar-Warnung; gemeldet wird die Sperre (SYS-009).
	 */
	@Test
	void liveUpdateWithRequiresOnPresentationRemovesItWithoutWarning() throws IOException {
		UnitKey presentation = UnitKey.presentation(event.getId(), friday.getId());
		foreign.write(presentation, "Fremd",
				payload -> payload.set("requires", JsonMapperFactory.create().createArrayNode().add("x-test-merkmal")));
		assertTrue(sync.unitState(presentation).contentLocked());
		long before = files();

		ForeignResult result = mine.applyForeign(List.of(presentation));

		assertTrue(event.getPresentations().isEmpty(), "die Vorstellung fehlt samt Buchungen");
		assertEquals(List.of(StoreMessages.newerFormat(presentation.relativePath())), result.warnings(),
				"die Sperre, keine Unlesbar-Warnung");
		assertTrue(mine.knownUnit(presentation).contentLocked(), "der Vergleichsstand kennt die Sperre");
		mine.saveEvent(event);
		assertEquals(before, files(), "die gesperrte Vorstellung und ihre Buchungen bleiben unberührt");
	}

	/**
	 * Ein unbekannter Zahlstatus sperrt die Buchung: Sie fehlt im Modell, auf ihrem Sitz liegt der leere Platzhalter, dessen
	 * Einheit die gesperrte ist ({@code LockedSeats} sperrt ihn darüber). Keine Unlesbar-Warnung.
	 */
	@Test
	void liveUpdateWithUnknownPaymentStatusLocksSeatWithoutWarning() throws IOException {
		Booking sold = seat(friday, 0);
		UnitKey unit = seatUnit(friday, 0);
		foreign.write(unit, "Fremd", payload -> payload.put("paymentStatus", "x-test-voucher"));
		assertTrue(sync.unitState(unit).contentLocked());
		long before = files();

		ForeignResult result = mine.applyForeign(List.of(unit));

		Booking placeholder = seat(friday, 0);
		assertSame(sold, placeholder);
		assertFalse(placeholder.hasData(), "der Sitz zeigt den leeren Platzhalter, nicht den alten Stand");
		assertEquals(unit, UnitMapper.bookingKey(event.getId(), friday.getId(), placeholder),
				"der Platzhalter liegt auf der gesperrten Einheit");
		assertEquals(List.of(StoreMessages.newerFormat(unit.relativePath())), result.warnings(),
				"die Sperre, keine Unlesbar-Warnung");
		assertEquals(UnitState.Status.LOCKED_FORMAT, mine.knownUnit(unit).status());
		assertTrue(mine.knownUnit(unit).contentLocked());
		mine.saveEvent(event);
		assertEquals(before, files(), "die gesperrte Buchung wird weder gelöscht noch überschrieben");
		seat(friday, 1).setLastName("Eigen");
		mine.saveEvent(event);
		assertEquals(2, sync.history(unit).size());
		assertTrue(sync.unitState(unit).contentLocked());
	}

	/**
	 * Ein inhaltlich zu neuer Kopf nimmt das Event aus dem Cache; eine Ansicht, die es noch hält, bekommt beim Speichern die
	 * Sperre (SYS-009) gemeldet, nicht „inzwischen geändert“.
	 */
	@Test
	void savingAHeldEventAfterAForeignContentLockedHeadReportsTheLock() throws IOException {
		foreign.write(head(), "Fremd",
				payload -> payload.set("requires", JsonMapperFactory.create().createArrayNode().add("x-test-merkmal")));
		ForeignResult result = mine.applyForeign(List.of(head()));
		assertEquals(List.of("removed Prunksitzung"), recorder.calls);
		assertEquals(List.of(StoreMessages.newerFormat(head().relativePath())), result.warnings());
		long before = files();
		friday.setName("Freitagabend");

		LockedUnitException refused = assertThrows(LockedUnitException.class, () -> mine.saveEvent(event));

		assertEquals(StoreMessages.newerFormat("Prunksitzung"), refused.getMessage());
		assertEquals(before, files(), "der gesperrte Kopf und alles darunter bleiben unberührt");
	}

	/** Schreibt das neuere Programm wieder einen bekannten Zahlstatus, ist die Buchung zurück im Modell und der Sitz belegt. */
	@Test
	void lockLiftsWhenForeignWritesKnownValue() throws IOException {
		UnitKey unit = seatUnit(friday, 0);
		foreign.write(unit, "Fremd", payload -> payload.put("paymentStatus", "x-test-voucher"));
		mine.applyForeign(List.of(unit));
		assertFalse(seat(friday, 0).hasData());
		foreign.write(unit, "Fremd", payload -> payload.put("paymentStatus", "CASH"));
		assertFalse(sync.unitState(unit).contentLocked());

		ForeignResult result = mine.applyForeign(List.of(unit));

		Booking back = seat(friday, 0);
		assertEquals("Müller", back.getLastName());
		assertEquals(List.of(PaymentStatus.CASH), back.getPaymentMethods());
		assertTrue(back.isTaken(), "der Sitz ist belegt");
		assertEquals(List.of(), result.warnings());
		assertEquals(UnitState.Status.OK, mine.knownUnit(unit).status());
		assertEquals(Set.of(), mine.locallyChangedUnits());
	}

	/**
	 * Der Nutzer ändert eine Buchung, während ein neueres Programm ihre Vorstellung sperrt: Das Live-Update ist
	 * zurückgestellt, der Vergleichsstand kennt die Vorstellung lesbar, der Index inhaltlich zu neu. Speichern scheitert
	 * mit SYS-009 und schreibt nichts.
	 */
	@Test
	void bookingUnderContentLockedPresentationInStoreIsNotSaved() throws IOException {
		UnitKey presentation = UnitKey.presentation(event.getId(), friday.getId());
		seat(friday, 0).setLastName("Eigen");
		foreign.write(presentation, "Fremd",
				payload -> payload.set("requires", JsonMapperFactory.create().createArrayNode().add("x-test-merkmal")));
		ForeignResult result = mine.applyForeign(List.of(presentation));
		assertEquals(List.of(presentation), result.deferred().stream().map(Deferral::unit).toList(), "zurückgestellt");
		assertFalse(mine.knownUnit(presentation).contentLocked(), "der Vergleichsstand kennt die Sperre nicht");
		long before = files();

		LockedUnitException refused = assertThrows(LockedUnitException.class, () -> mine.saveEvent(event));

		assertEquals(StoreMessages.newerFormat(presentation.relativePath()), refused.getMessage());
		assertEquals(before, files(), "nichts geschrieben");
		assertEquals("Müller", sync.unitState(seatUnit(friday, 0)).head().payload().get("lastName").asText());
	}

	/**
	 * Eine Konfliktgruppe {@code requires} über {@code applyFields} brächte einen Inhalt eines neueren Programms ins Modell:
	 * Speichern lehnt ihn mit SYS-009 ab, statt eine Einheit zu schreiben, die dieser Rechner für lesbar hielte und die
	 * anderen sperrten.
	 */
	@Test
	void ownPayloadWithUnsatisfiedRequiresIsRejected() throws IOException {
		UnitKey unit = seatUnit(friday, 0);
		ObjectNode fields = JsonMapperFactory.create().createObjectNode();
		fields.set("requires", JsonMapperFactory.create().createArrayNode().add("x-test-merkmal"));
		mine.applyFields(unit, fields);
		long before = files();

		LockedUnitException refused = assertThrows(LockedUnitException.class, () -> mine.saveEvent(event));

		assertEquals(StoreMessages.newerFormat(unit.relativePath()), refused.getMessage());
		assertEquals(before, files(), "nichts geschrieben");
		assertFalse(sync.unitState(unit).contentLocked());
	}

	/**
	 * Eine beschädigte Buchung, deren älterer Stand angezeigt wird, ist gesperrt, behält aber ihren Sitz: Sie steht nicht
	 * in den gesperrten Sitzen für den Abgleich, wohl aber unter den gesperrten Einheiten der Vorstellung.
	 */
	@Test
	void shownDamagedBookingKeepsItsSeat() throws IOException {
		UnitKey unit = seatUnit(friday, 0);
		Version damaged = foreignVersion(unit, "Neu");
		Files.writeString(appData.resolve("data/" + unit.relativePath() + "/" + damaged.id() + ".json"), "kaputt");
		UnitState state = sync.unitState(unit);
		assertEquals(UnitState.Status.LOCKED_DAMAGED, state.status());
		assertNotNull(state.current(), "der ältere Stand ist lesbar");
		Booking sold = seat(friday, 0);

		Set<String> locked = mine.lockedSeatIds(event.getId(), friday.getId());
		BookingSync.sync(friday, plan, locked);

		assertEquals(Set.of(), locked);
		assertSame(sold, seat(friday, 0), "Müller bleibt auf seinem Sitz");
		assertEquals("Müller", sold.getLastName());
		assertFalse(sold.isUnassigned());
		assertEquals(Map.of(unit, UnitState.Status.LOCKED_DAMAGED),
				mine.lockedUnder(UnitKey.presentation(event.getId(), friday.getId())));
	}

	/**
	 * Eine neue fremde, inhaltlich zu neue Buchung, deren Einarbeiten zurückgestellt ist: Der Vergleichsstand kennt sie
	 * nicht, der Index schon. Ihr Sitz ist für den Abgleich gesperrt.
	 */
	@Test
	void deferredForeignLockedBookingIsInLockedSeatIds() throws IOException {
		UnitKey unit = seatUnit(friday, 1);
		Other other = other();
		seat(other.friday(), 1).setLastName("Schmidt");
		other.save();
		foreign.write(unit, "Fremd", payload -> payload.put("paymentStatus", "x-test-voucher"));
		assertTrue(sync.unitState(unit).contentLocked());
		Booking placeholder = seat(friday, 1);
		mine.setEditingCheck(o -> o == placeholder);

		ForeignResult result = mine.applyForeign(List.of(unit));

		assertEquals(List.of(unit), result.deferred().stream().map(Deferral::unit).toList(), "zurückgestellt");
		assertNull(mine.knownUnit(unit), "der Vergleichsstand kennt die Buchung nicht");
		assertEquals(Set.of(planSeat(1).getId()), mine.lockedSeatIds(event.getId(), friday.getId()));
		assertEquals(Map.of(unit, UnitState.Status.LOCKED_FORMAT), mine.lockedUnder(head()));
	}

	/** Unter einer gelöschten Vorstellung zeigt das Programm nichts: Ihre gesperrten Buchungen zählen nicht. */
	@Test
	void lockedUnitsBelowDeletedPresentationAreNotCounted() throws IOException {
		UnitKey unit = seatUnit(friday, 0);
		Other other = other();
		other.event().getPresentations().remove(other.friday());
		other.save();
		foreign.write(unit, "Fremd", payload -> payload.put("paymentStatus", "x-test-voucher"));
		assertTrue(sync.unitState(unit).contentLocked());

		assertEquals(Map.of(), mine.lockedUnder(head()));
		assertEquals(Map.of(), mine.lockedUnder(UnitKey.presentation(event.getId(), friday.getId())));
		assertEquals(Set.of(), mine.lockedSeatIds(event.getId(), friday.getId()));
	}

	/**
	 * Der andere Rechner stellt die Vorstellung auf die Bestuhlung von {@code other} um (Müller kommt auf den ersten Sitz
	 * dort), danach verkauft ein neueres Programm diesen Sitz mit einem unbekannten Zahlstatus: Der Sitz ist für diesen
	 * Rechner gesperrt.
	 *
	 * @return der gesperrte Sitz in der Bestuhlung von {@code other}
	 */
	private Seat switchToPlanWithLockedSeat(Hall other) throws IOException {
		remoteSwitchesTo(other);
		Seat target = other.getSeatingPlans().get(0).getSeats().get(0);
		UnitKey locked = UnitKey.booking(event.getId(), friday.getId(), target.getId());
		foreign.write(locked, "Fremd", payload -> payload.put("paymentStatus", "x-test-voucher"));
		assertTrue(sync.unitState(locked).contentLocked());
		return target;
	}

	/** Auf dem gesperrten Sitz liegt nur der leere Platzhalter; Müller bleibt im Modell, aber nicht dort. */
	private void assertNobodyOn(Seat locked, Booking sold) {
		List<Booking> onSeat = friday.getBookings().stream().filter(b -> locked.getId().equals(b.getSeatId())).toList();
		assertEquals(1, onSeat.size(), "genau ein Platzhalter");
		assertFalse(onSeat.get(0).hasData(), "keine Buchung bekommt den gesperrten Sitz");
		assertEquals("Müller", sold.getLastName());
		assertNotEquals(locked.getId(), sold.getSeatId());
	}

	/**
	 * Ein fremder Wechsel der Bestuhlung kommt an, und der Abgleich beim Einarbeiten ({@code EventMerge.resync}) setzt
	 * Müller nicht auf den gesperrten Sitz, auch wenn Reihe, Tisch und Nummer passen.
	 */
	@Test
	void foreignPlanSwitchDoesNotPutABookingOnALockedSeat() throws IOException {
		Hall other = secondHall(1, 2);
		mine.setHallLookup(lookup(other));
		Booking sold = seat(friday, 0);
		Seat locked = switchToPlanWithLockedSeat(other);

		ForeignResult result = mine.applyForeign(List.of(UnitKey.presentation(event.getId(), friday.getId())));

		assertTrue(result.deferred().isEmpty(), result.deferred().toString());
		assertEquals(other.getSeatingPlans().get(0).getId(), friday.getSeatingPlanId(), "der Wechsel ist eingearbeitet");
		assertNobodyOn(locked, sold);
	}

	/**
	 * Übernimmt der Nutzer im Konflikt-Dialog Halle und Bestuhlung des anderen Rechners ({@code applyFields}), setzt der
	 * Abgleich Müller ebenfalls nicht auf den gesperrten Sitz.
	 */
	@Test
	void applyFieldsWithPlanSwitchDoesNotPutABookingOnALockedSeat() throws IOException {
		Hall other = secondHall(1, 2);
		mine.setHallLookup(lookup(other));
		Booking sold = seat(friday, 0);
		Seat locked = switchToPlanWithLockedSeat(other);
		ObjectNode fields = JsonMapperFactory.create().createObjectNode();
		fields.put("hallId", other.getId());
		fields.put("seatingPlanId", other.getSeatingPlans().get(0).getId());

		mine.applyFields(UnitKey.presentation(event.getId(), friday.getId()), fields);

		assertEquals(other.getSeatingPlans().get(0).getId(), friday.getSeatingPlanId());
		assertNobodyOn(locked, sold);
	}

	// <-- Inhaltlich zu neu

	// Unbekannte Felder an Buchungen (KARV-134) -->

	/**
	 * Ein anderes Programm hat Müllers Namen entfernt und ein unbekanntes Feld gesetzt: Die Buchung auf dem ersten Sitz
	 * trägt nur noch dieses Feld und gilt damit als Buchung mit Daten (ein Rest).
	 */
	private Booking bookingWithOnlyUnknownField() throws IOException {
		foreign.write(seatUnit(friday, 0), "Fremd", payload -> {
			payload.remove("lastName");
			payload.put("x-test-neu", 1);
		});
		mine.applyForeign(List.of(seatUnit(friday, 0)));
		Booking booking = seat(friday, 0);
		assertNull(booking.getLastName());
		assertTrue(booking.hasData(), "das unbekannte Feld zählt als Daten");
		return booking;
	}

	/** Storno einer Buchung, die nur ein unbekanntes Feld trägt: Das Speichern löscht ihre Einheit. */
	@Test
	void cancellingABookingWithOnlyAnUnknownFieldDeletesItsUnit() throws IOException {
		UnitKey unit = seatUnit(friday, 0);
		Booking booking = bookingWithOnlyUnknownField();

		BookingCancellation.cancel(List.of(booking));
		mine.saveEvent(event);

		assertFalse(seat(friday, 0).hasData());
		assertTrue(sync.unitState(unit).head().deleted(), "die Buchungs-Einheit ist gelöscht");
	}

	/**
	 * Der andere Rechner storniert die Buchung mit nur einem unbekannten Feld: Das Einarbeiten ({@code EventMerge}) leert
	 * auch das Feld, und das nächste Speichern belebt die Buchung nicht wieder.
	 */
	@Test
	void foreignCancellationOfABookingWithOnlyAnUnknownFieldIsNotRevived() throws IOException {
		UnitKey unit = seatUnit(friday, 0);
		Booking booking = bookingWithOnlyUnknownField();
		Other other = other();
		BookingCancellation.cancel(List.of(seat(other.friday(), 0)));
		other.save();
		assertTrue(sync.unitState(unit).head().deleted());

		mine.applyForeign(List.of(unit));
		long before = files();
		mine.saveEvent(event);

		assertSame(booking, seat(friday, 0), "der Platzhalter des Sitzes bleibt");
		assertFalse(booking.hasData());
		assertTrue(booking.getUnknown().isEmpty());
		assertEquals(before, files(), "nichts geschrieben");
		assertTrue(sync.unitState(unit).head().deleted(), "die Buchung bleibt storniert");
	}

	/** Neuverkauf über den Sitz-Dialog auf einem Rest mit nur einem unbekannten Feld: Der neue Kunde erbt nichts. */
	@Test
	void resaleOnALeftoverWithOnlyAnUnknownFieldInheritsNothing() throws IOException {
		UnitKey unit = seatUnit(friday, 0);
		Booking leftover = bookingWithOnlyUnknownField();
		assertTrue(leftover.hasLeftovers());
		SeatBulkEdit edit = new SeatBulkEdit(List.of(leftover));
		edit.lastName().change("Meier");

		edit.apply(LocalDate.of(2026, 11, 8));
		mine.saveEvent(event);

		ObjectNode written = sync.unitState(unit).head().payload();
		assertEquals("Meier", written.get("lastName").asText());
		assertFalse(written.has("x-test-neu"), "das unbekannte Feld des Rests fehlt in der Datei");
	}

	// <-- Unbekannte Felder an Buchungen

	/**
	 * Die einzige Version der Buchung wird beschädigt, während der Nutzer sie ändert: Der gesperrte Stand ohne lesbares
	 * Glied (ohne Version) wird zurückgestellt und bei jedem weiteren Aufruf ohne Fehler erneut geprüft.
	 */
	@Test
	void deferredLockedUnitWithoutReadableVersionIsRecheckedWithoutFailure() throws IOException {
		Booking sold = seat(friday, 0);
		UnitKey unit = seatUnit(friday, 0);
		Version only = sync.unitState(unit).head();
		Files.writeString(appData.resolve("data/" + unit.relativePath() + "/" + only.id() + ".json"), "kaputt");
		assertNull(sync.unitState(unit).current(), "kein lesbares Glied");
		sold.setLastName("Eigen");

		ForeignResult first = mine.applyForeign(List.of(unit));
		ForeignResult second = mine.retryDeferred();
		ForeignResult third = mine.retryDeferred();

		assertEquals(1, first.deferred().size(), first.deferred().toString());
		assertNull(first.deferred().get(0).version());
		assertEquals(first.deferred(), second.deferred());
		assertEquals(first.deferred(), third.deferred());
		assertEquals(List.of(), second.warnings());
		assertEquals(List.of(), third.warnings());
		assertEquals("Eigen", sold.getLastName());
	}

	/** Hängt an den Kopf eine unlesbare, nicht gesperrte Version von anderer Seite (die ID passt nicht zum Ordner). */
	private void unreadableForeignHead() throws IOException {
		Version parent = sync.unitState(head()).head();
		ObjectNode broken = parent.payload().deepCopy();
		broken.put("id", "andere-id");
		sync.append("fremd", List.of(new Change(head(), List.of(parent.id()), broken, false)));
	}

	@Test
	void savingAHeldEventAfterAForeignUnreadableHeadIsRefused() throws IOException {
		unreadableForeignHead();
		mine.applyForeign(List.of(head()));
		assertEquals(List.of("removed Prunksitzung"), recorder.calls);
		long before = files();
		// eine Ansicht hält das Event noch und will Änderungen darunter speichern
		friday.setName("Freitagabend");
		seat(friday, 0).setLastName("Neu");

		LockedUnitException refused = assertThrows(LockedUnitException.class, () -> mine.saveEvent(event));

		assertEquals("„Prunksitzung“ wurde inzwischen auf einem anderen Rechner geändert. Bitte die Ansicht neu öffnen.",
				refused.getMessage());
		assertEquals(before, files(), "nichts geschrieben: der alte Stand überschriebe neuere fremde Stände");
		assertEquals("Müller", sync.unitState(seatUnit(friday, 0)).head().payload().get("lastName").asText());
		assertTrue(mine.loadEvents().isEmpty());
	}

	@Test
	void presentationThatArrivedWhileItsEventWasHiddenIsPlacedLater() throws IOException {
		Other other = other();
		Presentation saturday = other.event().addPresentation("Samstag");
		saturday.setHallId(hall.getId());
		saturday.setSeatingPlanId(plan.getId());
		Syncs.sync(saturday, plan);
		seat(saturday, 2).setLastName("Schmitz");
		other.save();
		unreadableForeignHead();
		UnitKey presentation = UnitKey.presentation(event.getId(), saturday.getId());

		// der unlesbare Kopf nimmt das Event aus dem Cache; die neue Vorstellung kommt nur in den Vergleichsstand
		mine.applyForeign(allUnits());
		assertFalse(mine.loadEvents().contains(event));
		assertNotNull(mine.knownUnit(presentation));
		// das Wiederherstellen des ersten Stands bringt das Event zurück (eine Ansicht, die das alte Objekt hält, wird
		// abgelehnt); die Vorstellung kam nie hinein
		List<SavePoint> points = mine.savePoints(event.getId());
		Event restored = mine.restoreEvent(event.getId(), points.get(points.size() - 1), e -> List.of()).restored();
		assertTrue(mine.loadEvents().contains(restored));
		assertEquals(1, restored.getPresentations().size());
		long before = files();

		mine.applyForeign(List.of(presentation));

		assertEquals(List.of("Freitag", "Samstag"),
				restored.getPresentations().stream().map(Presentation::getName).toList());
		assertEquals("Schmitz", seat(restored.getPresentations().get(1), 2).getLastName());
		mine.saveEvent(restored);
		assertEquals(before, files(), "nichts Fremdes wird geschrieben oder gelöscht");
	}

	@Test
	void presentationLeftOutByARestoreIsPlacedByTheBacklogWithoutANotification() throws IOException {
		Other other = other();
		Presentation saturday = other.event().addPresentation("Samstag");
		saturday.setHallId(hall.getId());
		saturday.setSeatingPlanId(plan.getId());
		Syncs.sync(saturday, plan);
		seat(saturday, 2).setLastName("Schmitz");
		other.save();
		unreadableForeignHead();
		mine.applyForeign(allUnits());
		List<SavePoint> points = mine.savePoints(event.getId());
		Event restored = mine.restoreEvent(event.getId(), points.get(points.size() - 1), e -> List.of()).restored();
		assertEquals(1, restored.getPresentations().size());
		long before = files();

		// kein Hinweis auf die Vorstellung: Sie wartet in der Warteliste, bis sie ins Modell passt
		mine.retryDeferred();

		assertEquals(List.of("Freitag", "Samstag"),
				restored.getPresentations().stream().map(Presentation::getName).toList());
		assertEquals("Schmitz", seat(restored.getPresentations().get(1), 2).getLastName());
		mine.saveEvent(restored);
		assertEquals(before, files(), "nichts Fremdes wird geschrieben oder gelöscht");
	}

	@Test
	void hiddenBookingOfARevivedPresentationKeepsWaitingAndIsNotOverwritten() throws IOException {
		Hall second = secondHall(1, 2);
		mine.setHallLookup(lookup(second));
		Other remote = other();
		Presentation theirs = remote.friday();
		// B löscht Freitag: Müllers Buchung verlässt mit ihm das Modell, bleibt aber im Vergleichsstand
		remote.event().getPresentations().remove(theirs);
		remote.save();
		mine.applyForeign(allUnits());
		assertTrue(event.getPresentations().isEmpty());
		// B belebt Freitag im Bürgerhaus wieder: Müllers Sitz fehlt dort, seine Buchung wartet
		theirs.setHallId(second.getId());
		theirs.setSeatingPlanId(second.getSeatingPlans().get(0).getId());
		remote.event().getPresentations().add(theirs);
		remote.save();
		mine.applyForeign(allUnits());
		assertEquals(1, event.getPresentations().size());
		assertNull(mine.knownUnit(seatUnit(friday, 0)), "wartend: ohne Vergleichsstand");
		// B setzt Freitag zurück in die Stadthalle
		theirs.setHallId(hall.getId());
		theirs.setSeatingPlanId(plan.getId());
		remote.save();
		long before = files();

		mine.applyForeign(allUnits());
		mine.retryDeferred();

		Presentation back = event.getPresentations().get(0);
		assertEquals("Müller", seat(back, 0).getLastName(), "Müller kommt mit der Stadthalle zurück");
		mine.saveEvent(event);
		assertEquals(before, files(), "nichts Fremdes wird geschrieben oder gelöscht");
	}

	@Test
	void saleOnSeatOfHiddenBookingAfterTheHallReturnsDoesNotBuildOnTheForeignSale() throws IOException {
		Hall second = secondHall(1, 2);
		mine.setHallLookup(lookup(second));
		Other remote = other();
		Presentation theirs = remote.friday();
		remote.event().getPresentations().remove(theirs);
		remote.save();
		mine.applyForeign(allUnits());
		theirs.setHallId(second.getId());
		theirs.setSeatingPlanId(second.getSeatingPlans().get(0).getId());
		remote.event().getPresentations().add(theirs);
		remote.save();
		mine.applyForeign(allUnits());
		UnitKey seatZero = seatUnit(friday, 0);

		// Die Buchung wartet ohne Vergleichsstand; ein Verkauf auf ihrem Sitz tritt gegen sie an
		assertNull(mine.knownUnit(seatZero));
		Presentation shown = event.getPresentations().get(0);
		shown.setHallId(hall.getId());
		shown.setSeatingPlanId(plan.getId());
		Syncs.switchPlan(shown, plan);
		seat(shown, 0).setLastName("Eigen");
		mine.saveEvent(event);

		Version ours = sync.history(seatZero).stream()
				.filter(v -> "Eigen".equals(v.payload().get("lastName").asText())).findFirst().orElseThrow();
		assertEquals(List.of(), ours.parents(), "eine Gabelung, nicht der Nachfolger des fremden Verkaufs");
		assertEquals("Müller", sync.unitState(seatZero).head().payload().get("lastName").asText());
	}

	@Test
	void foreignWriteToBookingOfADeletedPresentationIsOnlyAdopted() throws IOException {
		Other remote = other();
		remote.event().getPresentations().remove(remote.friday());
		remote.save();
		mine.applyForeign(allUnits());
		assertTrue(event.getPresentations().isEmpty());
		UnitKey unit = seatUnit(friday, 0);

		Version written = foreignVersion(unit, "Fremd");
		mine.applyForeign(List.of(unit));

		assertEquals(written.id(), mine.knownUnit(unit).version(), "nichts wartet auf einen Platz: nur der Vergleichsstand");
		assertTrue(mine.retryDeferred().deferred().isEmpty());
	}

	@Test
	void unassignedBookingBeforeItsPresentationWaitsWhileItsOldSeatIsInThePlan() throws IOException {
		Other remote = other();
		Presentation saturday = remote.event().addPresentation("Samstag");
		saturday.setHallId(hall.getId());
		saturday.setSeatingPlanId(plan.getId());
		// ohne Platz, aber mit der Kennung eines Sitzes der Bestuhlung: Der Abgleich setzte sie auf diesen Sitz
		Booking unassigned = saturday.addBooking();
		unassigned.setUnassigned(true);
		unassigned.setSeatId(planSeat(1).getId());
		unassigned.setLastName("Schmitz");
		remote.save();
		UnitKey booking = UnitKey.unassignedBooking(event.getId(), saturday.getId(), unassigned.getId());
		UnitKey presentation = UnitKey.presentation(event.getId(), saturday.getId());
		long before = files();

		// die Buchung kommt vor ihrer Vorstellung: Sie wartet, ohne Vergleichsstand
		mine.applyForeign(List.of(booking));
		assertNull(mine.knownUnit(booking));
		mine.applyForeign(List.of(presentation));
		Presentation added = event.getPresentations().get(1);
		assertTrue(added.getBookings().stream().noneMatch(Booking::hasData));
		mine.retryDeferred();
		assertTrue(added.getBookings().stream().noneMatch(Booking::hasData),
				"sie wartet weiter, statt als bekannt herauszufallen");
		mine.saveEvent(event);
		assertEquals(before, files(), "nichts Fremdes wird geschrieben oder gelöscht");

		// B nimmt der Vorstellung die Bestuhlung: Jetzt passt die Buchung
		saturday.setSeatingPlanId(null);
		Syncs.sync(saturday, null);
		remote.save();
		long afterSwitch = files();
		mine.applyForeign(List.of(presentation));

		assertNull(added.getSeatingPlanId());
		assertEquals(List.of("Schmitz"), added.getBookings().stream().map(Booking::getLastName).toList());
		assertTrue(added.getBookings().get(0).isUnassigned());
		assertEquals(unassigned.getId(), added.getBookings().get(0).getId());
		mine.saveEvent(event);
		assertEquals(afterSwitch, files());
	}

	@Test
	void applyForeignBeforeFirstLoadDoesNothing() throws IOException {
		ObjectNode payload = JsonMapperFactory.create().createObjectNode();
		payload.put("id", "andere-id");
		sync.append("test", List.of(new Change(UnitKey.event("ordner-id"), List.of(), payload, false)));
		Other other = other();
		seat(other.friday(), 1).setLastName("Fremd");
		other.save();
		StoreEventRepository fresh = TestRepositories.events(sync);
		Recorder freshRecorder = new Recorder();
		fresh.addListener(freshRecorder);

		ForeignResult result = fresh.applyForeign(allUnits());

		assertTrue(result.deferred().isEmpty());
		assertTrue(result.warnings().isEmpty());
		assertTrue(freshRecorder.calls.isEmpty());
		assertTrue(fresh.locallyChangedUnits().isEmpty());
		assertTrue(fresh.getAndClearLoadWarnings().isEmpty(), "geladen hätte die unlesbare Einheit gewarnt");
	}

	@Test
	void batchReplayOnCopyGivesSameStateAsCache() throws IOException {
		ObjectMapper mapper = JsonMapperFactory.create();
		Event copy = mapper.readValue(mapper.writeValueAsBytes(event), Event.class);
		Other other = other();
		other.event().setDescription("Große Sitzung");
		other.friday().setName("Freitagabend");
		seat(other.friday(), 0).setLastName("Fremd");
		seat(other.friday(), 1).setLastName("Neu");
		other.save();

		mine.applyForeign(allUnits());
		ForeignBatch<Event> batch = recorder.batches.get(0);
		batch.replayOn(copy);

		assertEquals(Set.of(head(), UnitKey.presentation(event.getId(), friday.getId()), seatUnit(friday, 0),
				seatUnit(friday, 1)), batch.units());
		assertEquals(mapper.valueToTree(event), mapper.valueToTree(copy));
		assertNotSame(seat(friday, 0), seat(copy.getPresentations().get(0), 0));
	}

	@Test
	void batchReplayOnCopyMatchesAfterHallSwitchAndNewPresentation() throws IOException {
		Hall big = secondHall(3, 3);
		SeatingPlan bigPlan = big.getSeatingPlans().get(0);
		mine.setHallLookup(lookup(big));
		ObjectMapper mapper = JsonMapperFactory.create();
		Event copy = mapper.readValue(mapper.writeValueAsBytes(event), Event.class);
		Other other = other();
		other.friday().setHallId(big.getId());
		Syncs.switchPlan(other.friday(), bigPlan);
		Presentation saturday = other.event().addPresentation("Samstag");
		saturday.setHallId(big.getId());
		saturday.setSeatingPlanId(bigPlan.getId());
		Syncs.sync(saturday, bigPlan);
		saturday.getBookings().get(4).setLastName("Schmitz");
		other.save();
		long before = files();

		mine.applyForeign(allUnits());
		recorder.batches.get(0).replayOn(copy);

		assertEquals(9, friday.getBookings().size());
		assertEquals(9, event.getPresentations().get(1).getBookings().size());
		assertEquals(mapper.valueToTree(event), mapper.valueToTree(copy),
				"auch die vom Abgleich neu angelegten Platzhalter tragen dieselben Kennungen");
		mine.saveEvent(event);
		assertEquals(before, files());
	}

	@Test
	void failureWhileMergingAnUnsavedEventLeavesNoForeignStateInTheModel() throws IOException {
		Presentation saturday = event.addPresentation("Samstag");
		saturday.setHallId(hall.getId());
		saturday.setSeatingPlanId(plan.getId());
		Syncs.sync(saturday, plan);
		mine.saveEvent(event);
		seat(saturday, 1).setLastName("Eigen");
		Hall other = secondHall(1, 2);
		// 1. Abfrage: Abgleich der Vorstellung (ihre Buchungen fragen erst danach, beim Einarbeiten)
		mine.setHallLookup(failingAt(1, lookup(other)));
		Booking sold = seat(friday, 0);
		Other remote = other();
		remote.event().setDescription("Große Sitzung");
		remote.friday().setHallId(other.getId());
		Syncs.switchPlan(remote.friday(), other.getSeatingPlans().get(0));
		remote.save();
		UnitKey presentation = UnitKey.presentation(event.getId(), friday.getId());

		ForeignResult result = mine.applyForeign(allUnits());

		assertEquals(1, result.warnings().size(), result.warnings().toString());
		assertSame(event, mine.loadEvents().get(0), "ein ungespeichertes Event wird nicht ausgetauscht");
		assertEquals("Große Sitzung", event.getDescription(), "der Kopf davor bleibt eingearbeitet");
		assertEquals(hall.getId(), friday.getHallId());
		assertEquals(plan.getId(), friday.getSeatingPlanId());
		assertEquals(6, friday.getBookings().size());
		assertSame(sold, seat(friday, 0));
		assertEquals(Set.of(seatUnit(saturday, 1)), mine.locallyChangedUnits(),
				"kein halb eingearbeiteter fremder Stand gilt als eigene Änderung");
		assertTrue(result.deferred().stream().anyMatch(d -> d.unit().equals(presentation)));
		assertEquals(List.of("changing Prunksitzung", "changed Prunksitzung"), recorder.calls);
		assertEquals(Set.of(head()), recorder.batches.get(0).units());

		mine.saveEvent(event);
		assertEquals(2, sync.history(presentation).size(), "die Vorstellung schreibt A nicht");

		assertTrue(mine.retryDeferred().deferred().isEmpty());
		assertEquals(other.getId(), friday.getHallId());
		assertSame(sold, friday.getBookings().get(0));
		assertEquals(other.getSeatingPlans().get(0).getSeats().get(0).getId(), sold.getSeatId());
		assertEquals("Müller", sold.getLastName());
	}

	@Test
	void failureWhileMergingDoesNotRebuildAnEventInEditing() {
		Hall other = secondHall(1, 2);
		// gemeldet ist nur die Vorstellung: Die 1. Abfrage ist ihr Abgleich
		mine.setHallLookup(failingAt(1, lookup(other)));
		mine.setEditingCheck(o -> o == event);
		Other remote = other();
		remote.friday().setHallId(other.getId());
		Syncs.switchPlan(remote.friday(), other.getSeatingPlans().get(0));
		remote.save();
		UnitKey presentation = UnitKey.presentation(event.getId(), friday.getId());

		ForeignResult result = mine.applyForeign(List.of(presentation));

		assertSame(event, mine.loadEvents().get(0), "die offene Eingabe schreibt weiter ins Objekt im Cache");
		assertEquals(hall.getId(), friday.getHallId());
		assertEquals(List.of(presentation), result.deferred().stream().map(Deferral::unit).toList());
	}

	@Test
	void failureInOneEventDoesNotStopTheOthers() throws IOException {
		StoreEventRepository others = TestRepositories.events(sync);
		others.loadEvents();
		Event children = new Event();
		children.setName("Kinderfasching");
		children.addPresentation("Sonntag");
		others.saveEvent(children);
		mine.applyForeign(sync.eventUnits(children.getId()));
		Event mineChildren = mine.loadEvents().get(0);
		mine.setEditingCheck(o -> {
			if (o == event) {
				throw new IllegalStateException("Registratur kaputt");
			}
			return false;
		});
		Other other = other();
		other.event().setDescription("Große Sitzung");
		other.save();
		children.setDescription("Fasching für Kinder");
		others.saveEvent(children);
		recorder.calls.clear();

		ForeignResult result = mine.applyForeign(List.of(head(), UnitKey.event(children.getId())));

		assertEquals(1, result.warnings().size(), result.warnings().toString());
		assertEquals(null, event.getDescription());
		assertEquals("Fasching für Kinder", mineChildren.getDescription());
		assertEquals(List.of("changing Kinderfasching", "changed Kinderfasching"), recorder.calls);
	}

	@Test
	void locallyChangedUnitsListsUnsavedUnits() {
		seat(friday, 1).setLastName("Eigen");
		seat(friday, 0).clearCustomerData();

		assertEquals(Set.of(seatUnit(friday, 0), seatUnit(friday, 1)), mine.locallyChangedUnits());
	}

	@Test
	void removedListenerHearsNothing() {
		mine.removeListener(recorder);
		Other other = other();
		seat(other.friday(), 0).setLastName("Fremd");
		other.save();

		mine.applyForeign(List.of(seatUnit(friday, 0)));

		assertTrue(recorder.calls.isEmpty());
		assertEquals("Fremd", seat(friday, 0).getLastName());
	}

	@Test
	void hallUnitsAreIgnored() {
		ForeignResult result = mine.applyForeign(List.of(UnitKey.hall(hall.getId())));

		assertTrue(result.deferred().isEmpty());
		assertTrue(recorder.calls.isEmpty());
		assertSame(event, mine.loadEvents().get(0));
	}

	// <-- Regeln

	// Buchung ohne Platz statt Warten (KARV-117) -->

	/**
	 * Ich stelle die Vorstellung auf eine zweite Bestuhlung ohne Müllers Sitz um (Müller steht ohne Platz), der andere hat
	 * Müller gleichzeitig auf den dritten Sitz der ersten gesetzt und gespeichert. Meine Halle ist aktuell.
	 *
	 * @return Müllers Kennung
	 */
	private String planSwitchAgainstMove() {
		return planSwitchAgainstMove("B", false);
	}

	/**
	 * Wie {@link #planSwitchAgainstMove()}; die zweite Bestuhlung hat die Reihe {@code rowLabel} mit einem Tisch zu drei
	 * Sitzen, ohne den ersten Sitz, wenn {@code withoutFirstSeat} (mit Reihe "A" hat sie dann die Beschriftung, auf die der
	 * andere Müller gesetzt hat: Der Abgleich setzt ihn auf diesen Sitz).
	 */
	private String planSwitchAgainstMove(String rowLabel, boolean withoutFirstSeat) {
		Other other = other();
		SeatingPlan second = hall.addSeatingPlan();
		TableRow secondRow = second.addRow();
		secondRow.setLabel(rowLabel);
		second.fillRow(secondRow, 1, 3);
		if (withoutFirstSeat) {
			Seat first = second.getSeats().get(0);
			first.getParent().deleteSeat(first);
		}
		mine.setHallCurrent(id -> true);
		String bookingId = seat(friday, 0).getId();
		Syncs.switchPlan(friday, second);
		mine.saveEvent(event);
		Booking from = seat(other.friday(), 0);
		Booking to = seat(other.friday(), 2);
		to.copyFrom(from);
		to.takeSnapshot(planSeat(2).getParent(), planSeat(2));
		from.clearCustomerData();
		other.save();
		return bookingId;
	}

	private static List<Booking> withId(Presentation presentation, String bookingId) {
		return presentation.getBookings().stream().filter(b -> bookingId.equals(b.getId())).toList();
	}

	@Test
	void displacedBookingWaitsWhileTheBookingWithoutPlaceIsChangedLocally() {
		String bookingId = planSwitchAgainstMove();
		Booking mueller = withId(friday, bookingId).get(0);
		assertTrue(mueller.isUnassigned());
		mueller.setComment("lokal");

		ForeignResult result = mine.applyForeign(List.of(seatUnit(friday, 2)));

		assertEquals(1, result.deferred().size(), "die Eingabe wird nicht überschrieben");
		assertSame(mueller, withId(friday, bookingId).get(0));
		assertEquals("lokal", mueller.getComment());
		assertEquals(1, withId(friday, bookingId).size());
		assertEquals(Set.of(UnitKey.unassignedBooking(event.getId(), friday.getId(), bookingId)), mine.locallyChangedUnits());

		mine.saveEvent(event);
		ForeignResult retried = mine.retryDeferred();

		assertTrue(retried.deferred().isEmpty());
		assertEquals(1, withId(friday, bookingId).size());
		assertTrue(withId(friday, bookingId).get(0).isUnassigned());
		assertEquals("Müller", withId(friday, bookingId).get(0).getLastName());
		assertEquals(1, retried.warnings().size(), "der Hinweis kommt mit dem Übernehmen");
	}

	@Test
	void displacedBookingWaitsWhileTheBookingWithoutPlaceIsBeingEdited() {
		String bookingId = planSwitchAgainstMove();
		Booking mueller = withId(friday, bookingId).get(0);
		AtomicBoolean editing = new AtomicBoolean(true);
		mine.setEditingCheck(model -> editing.get() && model == mueller);

		ForeignResult result = mine.applyForeign(List.of(seatUnit(friday, 2)));

		assertEquals(1, result.deferred().size());
		assertSame(mueller, withId(friday, bookingId).get(0));
		assertEquals(Set.of(), mine.locallyChangedUnits());

		editing.set(false);
		ForeignResult retried = mine.retryDeferred();

		assertTrue(retried.deferred().isEmpty());
		assertEquals(1, withId(friday, bookingId).size());
		assertEquals(1, retried.warnings().size());
	}

	@Test
	void cancellationOfTheBookingAndItsUnassignedUnitInOneBatchRemovesIt() {
		String bookingId = planSwitchAgainstMove();
		UnitKey unassigned = UnitKey.unassignedBooking(event.getId(), friday.getId(), bookingId);
		mine.applyForeign(List.of(seatUnit(friday, 2)));
		assertEquals(1, withId(friday, bookingId).size(), "übernommen, ohne Platz");

		// ein dritter Rechner storniert Müller: beide Einheiten, die ihn tragen, werden in einem Speichern gelöscht
		StoreEventRepository third = TestRepositories.events(sync);
		Event loaded = third.loadEvents().get(0);
		loaded.getPresentations().get(0).getBookings().removeIf(b -> bookingId.equals(b.getId()));
		third.saveEvent(loaded);

		mine.applyForeign(List.of(seatUnit(friday, 2), unassigned));

		assertTrue(withId(friday, bookingId).stream().noneMatch(Booking::hasData), "die Stornierung gilt");
		assertEquals(Set.of(), mine.locallyChangedUnits());
	}

	/**
	 * {@link #planSwitchAgainstMove(String, boolean)} mit der Beschriftung des Sitzes in der zweiten Bestuhlung, übernommen:
	 * Der Abgleich hat Müller auf diesen Sitz gesetzt, die Einheit ohne Platz ist abgeleitet. Danach stornieren Sitz-Einheit
	 * und die Einheit ohne Platz zusammen (ein dritter Rechner löscht beide in einem Speichern).
	 *
	 * @return Müllers Kennung
	 */
	private String adoptedOnTheSyncedSeatAndCancelledElsewhere() {
		String bookingId = planSwitchAgainstMove("A", true);
		// der Sitz mit der Beschriftung ist im Modell noch ohne Platzhalter (die Halle hat ihn eben bekommen, der Abgleich der
		// Vorstellung folgt erst): Nur ein solcher Sitz nimmt die Buchung beim Abgleich auf
		SeatingPlan second = hall.getSeatingPlans().get(1);
		String label = BookingSync.key(planSeat(2));
		friday.getBookings().removeIf(b -> b.getSeatId() != null && !b.hasData()
				&& label.equals(BookingSync.key(second.findSeat(b.getSeatId()))));
		mine.saveEvent(event);
		mine.applyForeign(List.of(seatUnit(friday, 2)));
		List<Booking> adopted = withId(friday, bookingId);
		assertEquals(1, adopted.size());
		assertFalse(adopted.get(0).isUnassigned(), "der Abgleich hat Müller auf den Sitz mit der Beschriftung gesetzt");
		assertEquals("Müller", adopted.get(0).getLastName());

		StoreEventRepository third = TestRepositories.events(sync);
		Event loaded = third.loadEvents().get(0);
		loaded.getPresentations().get(0).getBookings().removeIf(b -> bookingId.equals(b.getId()));
		third.saveEvent(loaded);
		return bookingId;
	}

	@Test
	void cancellationOfTheBookingTheSyncPutOnAnotherSeatInOneBatchRemovesIt() {
		String bookingId = adoptedOnTheSyncedSeatAndCancelledElsewhere();

		mine.applyForeign(List.of(seatUnit(friday, 2), UnitKey.unassignedBooking(event.getId(), friday.getId(), bookingId)));

		assertTrue(withId(friday, bookingId).stream().noneMatch(Booking::hasData), "die Stornierung gilt");
		assertEquals(Set.of(), mine.locallyChangedUnits());
	}

	@Test
	void cancellationWaitsWhileTheBookingOnTheSyncedSeatIsChangedLocally() {
		String bookingId = adoptedOnTheSyncedSeatAndCancelledElsewhere();
		Booking mueller = withId(friday, bookingId).get(0);
		mueller.setComment("lokal");
		UnitKey carrier = UnitKey.booking(event.getId(), friday.getId(), mueller.getSeatId());

		ForeignResult result = mine.applyForeign(
				List.of(seatUnit(friday, 2), UnitKey.unassignedBooking(event.getId(), friday.getId(), bookingId)));

		assertFalse(result.deferred().isEmpty(), "die Stornierung trifft die Eingabe nicht still");
		assertSame(mueller, withId(friday, bookingId).get(0));
		assertEquals("lokal", mueller.getComment());
		assertEquals("Müller", mueller.getLastName());
		assertTrue(mine.locallyChangedUnits().contains(carrier));
	}

	@Test
	void cancellationWaitsWhileTheBookingOnTheSyncedSeatIsBeingEdited() {
		String bookingId = adoptedOnTheSyncedSeatAndCancelledElsewhere();
		Booking mueller = withId(friday, bookingId).get(0);
		AtomicBoolean editing = new AtomicBoolean(true);
		mine.setEditingCheck(model -> editing.get() && model == mueller);

		ForeignResult result = mine.applyForeign(
				List.of(seatUnit(friday, 2), UnitKey.unassignedBooking(event.getId(), friday.getId(), bookingId)));

		assertFalse(result.deferred().isEmpty());
		assertEquals("Müller", mueller.getLastName());
		assertSame(mueller, withId(friday, bookingId).get(0));

		editing.set(false);
		mine.retryDeferred();

		assertTrue(withId(friday, bookingId).stream().noneMatch(Booking::hasData), "nach der Bearbeitung gilt die Stornierung");
	}

	/**
	 * Der andere verkauft den fünften und sechsten Sitz ("X" und "Y") und speichert beides auf einmal; ich habe beide Sitze
	 * gleichzeitig aus der Halle entfernt und meine Vorstellung abgeglichen.
	 *
	 * @return die beiden Sitz-Einheiten
	 */
	private List<UnitKey> twoSeatsRemovedAgainstTwoSales() {
		Other other = other();
		seat(other.friday(), 4).setLastName("X");
		seat(other.friday(), 5).setLastName("Y");
		List<UnitKey> units = List.of(seatUnit(friday, 4), seatUnit(friday, 5));
		Seat fifth = planSeat(4);
		Seat sixth = planSeat(5);
		fifth.getParent().deleteSeat(fifth);
		sixth.getParent().deleteSeat(sixth);
		mine.deriving(event, () -> Syncs.sync(friday, plan));
		assertEquals(Set.of(), mine.locallyChangedUnits());
		other.save();
		return units;
	}

	private List<String> soldNames(Presentation presentation) {
		return presentation.getBookings().stream().filter(Booking::hasData).map(Booking::getLastName).sorted().toList();
	}

	/**
	 * Wie in der App hängt "Halle aktuell" an den ungespeicherten Buchungen ihrer Vorstellungen ({@code hasUnsavedBookings}
	 * über {@link StoreEventRepository#locallyChangedUnits}). Die Antwort gilt für das ganze Einarbeiten des Events: Sonst
	 * sähe die erste übernommene Buchung, bis ihr Abgleich gemerkt ist, wie eine Eingabe aus und hielte die zweite fest, und
	 * das Nachspielen auf der Kopie fragte später erneut und übernähme sie doch.
	 */
	@Test
	void twoDisplacedBookingsInOneBatchAreBothAdoptedWithAppLikeHallCurrent() throws IOException {
		List<UnitKey> units = twoSeatsRemovedAgainstTwoSales();
		AtomicInteger asked = new AtomicInteger();
		mine.setHallCurrent(id -> {
			asked.incrementAndGet();
			return mine.locallyChangedUnits().isEmpty();
		});
		ObjectMapper mapper = JsonMapperFactory.create();
		Event copy = mapper.readValue(mapper.writeValueAsBytes(event), Event.class);

		ForeignResult result = mine.applyForeign(units);

		assertEquals(List.of("Müller", "X", "Y"), soldNames(friday), "beide übernommen, ohne Platz");
		assertEquals(2, result.warnings().size(), result.warnings().toString());
		assertTrue(result.deferred().isEmpty());
		assertEquals(Set.of(), mine.locallyChangedUnits());
		assertEquals(1, asked.get(), "einmal je Halle und Einarbeiten");
		recorder.batches.get(0).replayOn(copy);
		assertEquals(mapper.valueToTree(event), mapper.valueToTree(copy), "die Kopie bekommt dieselben Antworten");
		assertEquals(1, asked.get(), "auch das Nachspielen fragt nicht erneut");
	}

	@Test
	void loadingAsksOncePerHall() {
		twoSeatsRemovedAgainstTwoSales();
		StoreEventRepository fresh = TestRepositories.events(sync);
		fresh.setHallLookup(id -> hall.getId().equals(id) ? hall : null);
		AtomicInteger asked = new AtomicInteger();
		fresh.setHallCurrent(id -> {
			asked.incrementAndGet();
			return true;
		});

		Event loaded = fresh.loadEvents().get(0);

		assertEquals(List.of("Müller", "X", "Y"), soldNames(loaded.getPresentations().get(0)));
		assertEquals(1, asked.get(), "einmal je Halle und Laden");
	}

	// <-- Buchung ohne Platz statt Warten
}
