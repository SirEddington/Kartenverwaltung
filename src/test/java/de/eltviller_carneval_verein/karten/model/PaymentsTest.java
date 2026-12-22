package de.eltviller_carneval_verein.karten.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Die Änderungswege für Zahlungen und die Verteilung auf mehrere Sitze (KARV-199). */
class PaymentsTest {

	private static final LocalDate TODAY = LocalDate.of(2026, 12, 14);

	private Presentation presentation;

	@BeforeEach
	void setUp() {
		presentation = new Presentation();
		presentation.setPrice(1500);
	}

	private Booking seat(String row, int table, int seatNumber) {
		Booking booking = presentation.addBooking();
		booking.setSeatId("seat-" + row + table + "-" + seatNumber);
		booking.setRowLabel(row);
		booking.setTableNumber(table);
		booking.setSeatNumber(seatNumber);
		booking.setLastName("Muster");
		return booking;
	}

	private List<Booking> fourSeats() {
		return List.of(seat("A", 3, 1), seat("A", 4, 1), seat("A", 5, 1), seat("A", 6, 1));
	}

	private static Payments.Entry entry(PaymentStatus method, int amount) {
		return new Payments.Entry(method, amount, TODAY);
	}

	// Einzelne Wege -->
	@Test
	void addUsesNewIdAndRejectsNone() {
		Booking booking = seat("A", 1, 1);
		Payment first = Payments.add(booking, PaymentStatus.CASH, 500, TODAY);
		Payment second = Payments.add(booking, PaymentStatus.CARD, 700, TODAY);
		assertNotEquals("v1", first.getId());
		assertNotEquals(first.getId(), second.getId());
		assertEquals(List.of(first, second), booking.getPayments());
		assertThrows(IllegalArgumentException.class, () -> Payments.add(booking, PaymentStatus.NONE, 100, TODAY));
	}

	@Test
	void payRestPaysOpen() {
		Booking booking = seat("A", 1, 1);
		Payments.add(booking, PaymentStatus.CASH, 500, TODAY);
		assertTrue(Payments.payRest(booking, PaymentStatus.CARD, TODAY));
		assertEquals(2, booking.getPayments().size());
		Payment rest = booking.getPayments().get(1);
		assertEquals(PaymentStatus.CARD, rest.getMethod());
		assertEquals(1000, rest.getAmount());
		assertEquals(TODAY, rest.getDate());
		assertTrue(booking.isPaid());
	}

	@Test
	void payRestDoesNothingWhenNothingOpen() {
		Booking free = seat("A", 1, 1);
		free.setEffectivePrice(0);
		assertTrue(free.isFreeTicket());
		assertFalse(Payments.payRest(free, PaymentStatus.CASH, TODAY));
		assertTrue(free.getPayments().isEmpty());

		Booking overpaid = seat("A", 2, 1);
		Payments.add(overpaid, PaymentStatus.CASH, 1800, TODAY);
		assertEquals(-300, overpaid.getOpenCents());
		assertFalse(Payments.payRest(overpaid, PaymentStatus.CASH, TODAY));
		assertEquals(1, overpaid.getPayments().size());
	}

	@Test
	void changeOnlyMethodOnlyWithOnePayment() {
		Booking booking = seat("A", 1, 1);
		assertFalse(Payments.changeOnlyMethod(booking, PaymentStatus.CARD));

		Payment only = Payments.add(booking, PaymentStatus.CASH, 500, TODAY);
		assertTrue(Payments.changeOnlyMethod(booking, PaymentStatus.CARD));
		Payment changed = booking.getPayments().get(0);
		assertEquals(only.getId(), changed.getId());
		assertEquals(PaymentStatus.CARD, changed.getMethod());
		assertEquals(500, changed.getAmount());
		assertEquals(TODAY, changed.getDate());

		Payments.add(booking, PaymentStatus.CASH, 200, TODAY);
		assertFalse(Payments.changeOnlyMethod(booking, PaymentStatus.TRANSFER));
		assertEquals(PaymentStatus.CARD, booking.getPayments().get(0).getMethod());
		assertEquals(PaymentStatus.CASH, booking.getPayments().get(1).getMethod());
	}

	@Test
	void removeAndRemoveAll() {
		Booking booking = seat("A", 1, 1);
		Payment first = Payments.add(booking, PaymentStatus.CASH, 500, TODAY);
		Payment second = Payments.add(booking, PaymentStatus.CARD, 700, TODAY);
		assertFalse(Payments.remove(booking, "unbekannt"));
		assertEquals(2, booking.getPayments().size());
		assertTrue(Payments.remove(booking, first.getId()));
		assertEquals(List.of(second), booking.getPayments());
		Payments.removeAll(booking);
		assertTrue(booking.getPayments().isEmpty());
	}

	@Test
	void changeSetsAllThreeValuesAndKeepsId() {
		Booking booking = seat("A", 1, 1);
		Payment first = Payments.add(booking, PaymentStatus.CASH, 500, TODAY);
		Payments.add(booking, PaymentStatus.CARD, 700, TODAY);
		LocalDate other = TODAY.plusDays(1);
		assertTrue(Payments.change(booking, first.getId(), PaymentStatus.TRANSFER, null, other));
		Payment changed = booking.getPayments().get(0);
		assertEquals(first.getId(), changed.getId());
		assertEquals(PaymentStatus.TRANSFER, changed.getMethod());
		assertNull(changed.getAmount());
		assertEquals(other, changed.getDate());
		assertEquals(700, booking.getPayments().get(1).getAmount());
		assertFalse(Payments.change(booking, "unbekannt", PaymentStatus.CASH, 1, TODAY));
	}

	@Test
	void keepAmountlessAtPriceOnlyWhenPriceChanged() {
		Booking booking = seat("A", 1, 1);
		Payments.add(booking, PaymentStatus.CASH, 300, TODAY);
		booking.setPayments(List.of(booking.getPayments().get(0), new Payment("v1", PaymentStatus.CARD, null, null)));

		Payments.keepAmountlessAtPrice(booking, 1500);
		assertNull(booking.getPayments().get(1).getAmount());

		booking.setEffectivePrice(2000);
		Payments.keepAmountlessAtPrice(booking, 1500);
		assertEquals(300, booking.getPayments().get(0).getAmount());
		Payment kept = booking.getPayments().get(1);
		assertEquals("v1", kept.getId());
		assertEquals(PaymentStatus.CARD, kept.getMethod());
		assertEquals(1500, kept.getAmount());
		assertEquals(1800, booking.getPaidCents());
	}
	// <-- Einzelne Wege

	// Verteilung -->
	@Test
	void planFourSeatsCash50Card10() {
		List<Booking> seats = fourSeats();
		Payments.Plan plan = Payments.plan(seats, List.of(entry(PaymentStatus.CASH, 5000), entry(PaymentStatus.CARD, 1000)),
				Booking::getOpenCents);
		assertFalse(plan.exceedsOpen());
		assertEquals(6000, plan.openCents());
		assertEquals(6000, plan.enteredCents());
		assertEquals(5, plan.shares().size());
		assertShare(plan.shares().get(0), seats.get(0), PaymentStatus.CASH, 1500);
		assertShare(plan.shares().get(1), seats.get(1), PaymentStatus.CASH, 1500);
		assertShare(plan.shares().get(2), seats.get(2), PaymentStatus.CASH, 1500);
		assertShare(plan.shares().get(3), seats.get(3), PaymentStatus.CASH, 500);
		assertShare(plan.shares().get(4), seats.get(3), PaymentStatus.CARD, 1000);
		for (Booking seat : seats) {
			assertEquals(0, plan.restOf(seat));
		}

		Payments.apply(plan);
		for (Booking seat : seats) {
			assertTrue(seat.isPaid());
		}
		assertEquals(List.of(PaymentStatus.CASH, PaymentStatus.CARD), seats.get(3).getPaymentMethods());
		assertEquals(2, seats.get(3).getPayments().size());
		assertEquals(500, seats.get(3).getPayments().get(0).getAmount());
		assertEquals(1000, seats.get(3).getPayments().get(1).getAmount());
		assertEquals(TODAY, seats.get(3).getPayments().get(1).getDate());
	}

	@Test
	void planCash50LeavesLastOpen() {
		List<Booking> seats = fourSeats();
		Payments.Plan plan = Payments.plan(seats, List.of(entry(PaymentStatus.CASH, 5000)), Booking::getOpenCents);
		assertFalse(plan.exceedsOpen());
		assertEquals(4, plan.shares().size());
		assertShare(plan.shares().get(3), seats.get(3), PaymentStatus.CASH, 500);
		assertEquals(0, plan.restOf(seats.get(0)));
		assertEquals(1000, plan.restOf(seats.get(3)));
	}

	@Test
	void planRejectsMoreThanOpen() {
		List<Booking> seats = fourSeats();
		Payments.Plan plan = Payments.plan(seats, List.of(entry(PaymentStatus.CASH, 6001)), Booking::getOpenCents);
		assertTrue(plan.exceedsOpen());
		assertEquals(6000, plan.openCents());
		assertEquals(6001, plan.enteredCents());
		assertThrows(IllegalStateException.class, () -> Payments.apply(plan));
		for (Booking seat : seats) {
			assertTrue(seat.getPayments().isEmpty());
		}
	}

	/** Ein negativer Betrag senkte sonst die eingetragene Summe unter die offene und ließe zu viel durch. */
	@Test
	void planRejectsZeroAndNegativeEntries() {
		List<Booking> seats = fourSeats();
		for (int amount : new int[] { 0, -500 }) {
			assertThrows(IllegalArgumentException.class, () -> Payments.plan(seats,
					List.of(entry(PaymentStatus.CASH, 6500), entry(PaymentStatus.CARD, amount)), Booking::getOpenCents));
		}
	}

	@Test
	void planSkipsPaidAndRefundDue() {
		Booking paid = seat("A", 1, 1);
		Payments.add(paid, PaymentStatus.CASH, 1500, TODAY);
		Booking refundDue = seat("A", 2, 1);
		Payments.add(refundDue, PaymentStatus.CASH, 1800, TODAY);
		Booking open = seat("A", 3, 1);
		Booking partial = seat("A", 4, 1);
		Payments.add(partial, PaymentStatus.CARD, 500, TODAY);

		Payments.Plan plan = Payments.plan(List.of(paid, refundDue, open, partial), List.of(entry(PaymentStatus.CASH, 2500)),
				Booking::getOpenCents);
		assertEquals(2500, plan.openCents());
		assertEquals(2, plan.shares().size());
		assertShare(plan.shares().get(0), open, PaymentStatus.CASH, 1500);
		assertShare(plan.shares().get(1), partial, PaymentStatus.CASH, 1000);
		assertEquals(0, plan.restOf(paid));
	}

	@Test
	void distributionOrderPutsSeatlessLast() {
		Booking seatless = presentation.addBooking();
		seatless.setLastName("Ohne");
		Booking late = seat("B", 1, 1);
		Booking early = seat("A", 1, 1);
		assertEquals(List.of(early, late, seatless), Stream.of(seatless, late, early).sorted(Payments.DISTRIBUTION_ORDER).toList());
	}

	/** "Ohne Platz" behält die Sitzkennung und den bisherigen Platz, wenn die Bestuhlung oder der Sitz weg ist (BookingSync). */
	@Test
	void distributionOrderPutsUnassignedWithSeatIdLast() {
		Booking unassigned = seat("A", 1, 1);
		unassigned.setUnassigned(true);
		unassigned.setId("b");
		Booking seatless = presentation.addBooking();
		seatless.setLastName("Ohne");
		seatless.setId("a");
		Booking late = seat("B", 1, 2);
		Booking early = seat("A", 1, 2);
		assertEquals(List.of(early, late, seatless, unassigned),
				Stream.of(unassigned, seatless, late, early).sorted(Payments.DISTRIBUTION_ORDER).toList());
	}

	/** Jedes Paar und jedes Tripel: Vorzeichen umgekehrt, gleich nur mit sich selbst, übertragbar. */
	@Test
	void distributionOrderIsTotal() {
		List<Booking> bookings = new ArrayList<>();
		for (String row : List.of("A", "B")) {
			for (boolean unassigned : new boolean[] { false, true }) {
				for (boolean seatId : new boolean[] { false, true }) {
					Booking booking = seat(row, 1, 1);
					booking.setUnassigned(unassigned);
					if (!seatId) {
						booking.setSeatId(null);
					}
					booking.setId("k" + (9 - bookings.size()));
					bookings.add(booking);
				}
			}
		}
		for (Booking x : bookings) {
			for (Booking y : bookings) {
				int xy = Integer.signum(Payments.DISTRIBUTION_ORDER.compare(x, y));
				assertEquals(-xy, Integer.signum(Payments.DISTRIBUTION_ORDER.compare(y, x)));
				assertEquals(x == y, xy == 0);
				for (Booking z : bookings) {
					if (xy < 0 && Payments.DISTRIBUTION_ORDER.compare(y, z) < 0) {
						assertTrue(Payments.DISTRIBUTION_ORDER.compare(x, z) < 0);
					}
				}
			}
		}
	}

	/** Die Reihenfolge steht beim Aufrufer fest: Sie darf sich zwischen Vorschau und Übernehmen nicht ändern. */
	@Test
	void planKeepsTheGivenOrder() {
		Booking late = seat("B", 1, 1);
		Booking early = seat("A", 1, 1);
		Payments.Plan plan = Payments.plan(List.of(late, early), List.of(entry(PaymentStatus.CASH, 3000)), Booking::getOpenCents);
		assertEquals(List.of(late, early), plan.shares().stream().map(Payments.Share::booking).toList());
	}

	@Test
	void distributionOrderTakesSamePlaceById() {
		Booking one = seat("A", 1, 1);
		Booking two = seat("A", 1, 1);
		one.setId("b");
		two.setId("a");
		assertEquals(List.of(two, one), Stream.of(one, two).sorted(Payments.DISTRIBUTION_ORDER).toList());
	}

	@Test
	void planUsesTheOpenRestOfTheCaller() {
		List<Booking> seats = fourSeats();
		Payments.Plan plan = Payments.plan(seats, List.of(entry(PaymentStatus.CASH, 5000)), booking -> 2000);
		assertEquals(8000, plan.openCents());
		assertEquals(3, plan.shares().size());
		assertShare(plan.shares().get(0), seats.get(0), PaymentStatus.CASH, 2000);
		assertShare(plan.shares().get(1), seats.get(1), PaymentStatus.CASH, 2000);
		assertShare(plan.shares().get(2), seats.get(2), PaymentStatus.CASH, 1000);
		assertEquals(1000, plan.restOf(seats.get(2)));
		assertEquals(2000, plan.restOf(seats.get(3)));
	}

	@Test
	void applyGivesEachShareOwnId() {
		List<Booking> seats = fourSeats();
		Payments.apply(Payments.plan(seats, List.of(entry(PaymentStatus.CASH, 5000), entry(PaymentStatus.CARD, 1000)),
				Booking::getOpenCents));
		Set<String> ids = new HashSet<>();
		int count = 0;
		for (Booking seat : seats) {
			for (Payment payment : seat.getPayments()) {
				ids.add(payment.getId());
				count++;
			}
		}
		assertEquals(5, count);
		assertEquals(5, ids.size());
		assertFalse(ids.contains("v1"));
	}

	private static void assertShare(Payments.Share share, Booking booking, PaymentStatus method, int amount) {
		assertEquals(booking, share.booking());
		assertEquals(method, share.entry().method());
		assertEquals(amount, share.amount());
	}
	// <-- Verteilung
}
