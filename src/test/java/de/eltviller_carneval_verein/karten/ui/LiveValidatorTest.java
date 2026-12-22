package de.eltviller_carneval_verein.karten.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import de.eltviller_carneval_verein.karten.model.Booking;
import de.eltviller_carneval_verein.karten.model.Event;
import de.eltviller_carneval_verein.karten.model.Hall;
import de.eltviller_carneval_verein.karten.model.Payment;
import de.eltviller_carneval_verein.karten.model.PaymentStatus;
import de.eltviller_carneval_verein.karten.model.Presentation;
import de.eltviller_carneval_verein.karten.model.SeatingPlan;
import de.eltviller_carneval_verein.karten.model.Syncs;
import de.eltviller_carneval_verein.karten.model.Table;
import de.eltviller_carneval_verein.karten.model.TableRow;
import de.eltviller_carneval_verein.karten.tracking.ChangeTracker;
import de.eltviller_carneval_verein.karten.validation.EventValidator;
import de.eltviller_carneval_verein.karten.validation.HallValidator;
import de.eltviller_carneval_verein.karten.validation.ValidationResult;

class LiveValidatorTest {

	/** Mitschrift dessen, was die Live-Prüfung der Fußzeile mitteilt: Codes der Meldungen bzw. "clear". */
	private final List<String> shown = new ArrayList<>();
	private ChangeTracker<Event> tracker;

	@BeforeEach
	void setUp() {
		tracker = new ChangeTracker<>(Event::getId);
		tracker.addListener(new LiveValidator<>(Event.class, Event::getId, EventValidator::validate, recordingSink()));
	}

	private LiveValidator.Sink recordingSink() {
		return new LiveValidator.Sink() {
			@Override
			public void show(ValidationResult result) {
				shown.add(String.join(",", result.getIssues().stream().map(issue -> issue.code()).toList()));
			}

			@Override
			public void clear() {
				shown.add("clear");
			}
		};
	}

	private ChangeTracker<Hall> hallTracker() {
		ChangeTracker<Hall> hallTracker = new ChangeTracker<>(Hall::getId);
		hallTracker.addListener(new LiveValidator<>(Hall.class, Hall::getId, HallValidator::validate, recordingSink()));
		return hallTracker;
	}

	@Test
	void hallWithEmptyNameIsReportedAndClearedWhenFixed() {
		ChangeTracker<Hall> hallTracker = hallTracker();
		Hall hall = new Hall();
		hall.setName("Festhalle");
		hallTracker.track(hall);

		hall.setName("");
		hallTracker.check(hall);
		hall.setName("Festhalle");
		hallTracker.check(hall);

		assertEquals(List.of("HLL-001", "clear"), shown);
	}

	@Test
	void hallObjectWithoutNameIsReported() {
		ChangeTracker<Hall> hallTracker = hallTracker();
		Hall hall = new Hall();
		hall.setName("Festhalle");
		hall.addHallObject("Bühne").setWidth(100);
		hall.getHallObjects().get(0).setHeight(60);
		hallTracker.track(hall);

		hall.getHallObjects().get(0).setName(" ");
		hallTracker.check(hall);

		assertEquals(List.of("HOB-001"), shown);
	}

	@Test
	void overlapAppearsAndClears() {
		ChangeTracker<Hall> hallTracker = hallTracker();
		Hall hall = new Hall();
		hall.setName("Festhalle");
		SeatingPlan plan = hall.addSeatingPlan();
		TableRow row = plan.addRow();
		Table first = plan.addTable(row);
		first.setWidth(50);
		first.setHeight(100);
		Table second = plan.addTable(row);
		second.setWidth(50);
		second.setHeight(100);
		second.setPosX(200);
		hallTracker.track(hall);

		second.setPosX(20);
		hallTracker.check(hall);
		second.setPosX(200);
		hallTracker.check(hall);

		assertEquals(List.of("SPL-004", "clear"), shown);
	}

	/** Event ohne jede Meldung. */
	private static Event validEvent() {
		Event event = new Event();
		event.setName("Kampagne");
		Presentation presentation = event.addPresentation("Prunksitzung");
		presentation.setDate(LocalDate.of(2027, 2, 12));
		presentation.setTime(LocalTime.of(19, 11));
		presentation.setHallId("halle-1");
		presentation.setPrice(1000);
		SeatingPlan plan = new Hall().addSeatingPlan();
		plan.addTable(plan.addRow()).addSeat(1);
		Syncs.switchPlan(presentation, plan);
		return event;
	}

	/** Die Buchung von Tisch 1, Sitz 1. */
	private static Booking firstSeat(Event event) {
		return event.getPresentations().get(0).getBookings().get(0);
	}

	private void change(Event event, Runnable edit) {
		edit.run();
		tracker.check(event);
	}

	@Test
	void harmlessChangeOfAValidEventSaysNothing() {
		Event event = validEvent();
		tracker.track(event);

		change(event, () -> event.setDescription("neu"));

		assertTrue(shown.isEmpty());
	}

	@Test
	void newErrorIsShown() {
		Event event = validEvent();
		tracker.track(event);

		change(event, () -> firstSeat(event).setPrice(-100));

		assertEquals(List.of("SEA-001"), shown);
	}

	@Test
	void fixedErrorIsRemoved() {
		Event event = validEvent();
		tracker.track(event);
		change(event, () -> firstSeat(event).setPrice(-100));

		change(event, () -> firstSeat(event).setPrice(1000));

		assertEquals(List.of("SEA-001", "clear"), shown);
	}

	@Test
	void sameSetOfIssuesIsNotRepeated() {
		Event event = validEvent();
		tracker.track(event);
		change(event, () -> firstSeat(event).setPrice(-100));

		change(event, () -> event.setDescription("anderes Feld"));
		change(event, () -> event.setDescription("noch ein anderes"));

		assertEquals(List.of("SEA-001"), shown, "Die bestehende Meldung wird nicht wiederholt");
	}

	/** Zwei gleiche Zahlungen ohne Datum geben zweimal dieselbe Meldung: Auch die Behebung der einen ist eine Änderung. */
	@Test
	void fixingOneOfTwoEqualIssuesIsShown() {
		Event event = validEvent();
		Booking booking = firstSeat(event);
		booking.setLastName("Muster");
		booking.setReservationDate(LocalDate.of(2026, 12, 1));
		tracker.track(event);
		Payment second = new Payment("p2", PaymentStatus.CASH, 500, null);
		change(event, () -> booking.setPayments(List.of(new Payment("p1", PaymentStatus.CASH, 500, null), second)));

		change(event, () -> booking.setPayments(List.of(new Payment("p1", PaymentStatus.CASH, 500, LocalDate.of(2026, 12, 14)), second)));

		assertEquals(List.of("SEA-016,SEA-016", "SEA-016"), shown);
	}

	/** Die Beanstandungen stehen in der Reihenfolge der Buchungen und Zahlungen; nur umgestellt sind es dieselben. */
	@Test
	void reorderedIssuesAreNotRepeated() {
		Event event = validEvent();
		Booking booking = firstSeat(event);
		booking.setLastName("Muster");
		booking.setReservationDate(LocalDate.of(2026, 12, 1));
		Payment cash = new Payment("p1", PaymentStatus.CASH, 500, null);
		Payment card = new Payment("p2", PaymentStatus.CARD, 500, null);
		booking.setPayments(List.of(cash, card));
		tracker.track(event);

		change(event, () -> booking.setPayments(List.of(card, cash)));

		assertTrue(shown.isEmpty(), () -> shown.toString());
	}

	@Test
	void changedMessageIsShownAgain() {
		Event event = validEvent();
		tracker.track(event);
		change(event, () -> firstSeat(event).setPrice(-100));

		// derselbe Code, aber anderer Text (anderer Preis): die Menge hat sich geändert
		change(event, () -> firstSeat(event).setPrice(2_000_000));

		assertEquals(2, shown.size());
	}

	@Test
	void issuesAlreadyThereWhenLoadedAreNotAnnouncedOnUnrelatedChanges() {
		Event event = validEvent();
		event.getPresentations().get(0).setHallId(null); // PRS-003, schon beim Laden vorhanden
		tracker.track(event);

		change(event, () -> event.setDescription("neu"));

		assertTrue(shown.isEmpty());
	}

	@Test
	void newIssueIsShownTogetherWithTheOldOnes() {
		Event event = validEvent();
		event.getPresentations().get(0).setHallId(null);
		tracker.track(event);

		change(event, () -> firstSeat(event).setPrice(-100));

		assertEquals(1, shown.size());
		assertEquals("SEA-001,PRS-003", shown.get(0), "Fehler zuerst, dann die Warnung");
	}

	@Test
	void fixingTheOnlyNewIssueLeavesTheOldOnesAndClearsNothing() {
		Event event = validEvent();
		event.getPresentations().get(0).setHallId(null);
		tracker.track(event);
		change(event, () -> firstSeat(event).setPrice(-100));

		change(event, () -> firstSeat(event).setPrice(1000));

		// Es bleibt die Warnung, die Menge hat sich also wieder geändert: aktualisierte Meldung statt "clear"
		assertEquals(List.of("SEA-001,PRS-003", "PRS-003"), shown);
	}

	@Test
	void eventsAreEvaluatedIndependently() {
		Event first = validEvent();
		Event second = validEvent();
		tracker.track(first);
		tracker.track(second);

		change(first, () -> firstSeat(first).setPrice(-1));
		change(second, () -> second.setDescription("harmlos"));

		assertEquals(List.of("SEA-001"), shown);
	}
}
