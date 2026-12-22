package de.eltviller_carneval_verein.karten.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

import de.eltviller_carneval_verein.karten.model.Booking;
import de.eltviller_carneval_verein.karten.model.Event;
import de.eltviller_carneval_verein.karten.model.Payment;
import de.eltviller_carneval_verein.karten.model.PaymentStatus;
import de.eltviller_carneval_verein.karten.model.TestPayments;
import de.eltviller_carneval_verein.karten.model.Presentation;

class BookingTotalsTest {

	private final Presentation presentation = new Event().addPresentation("Samstag");

	private Booking booking(int seatNumber) {
		Booking booking = presentation.addBooking();
		booking.setRowLabel("A");
		booking.setTableNumber(1);
		booking.setSeatNumber(seatNumber);
		return booking;
	}

	/** Eine reservierte Buchung mit diesem Einzelpreis und diesen Zahlungen. */
	private Booking reserved(int seatNumber, int price, Payment... payments) {
		Booking booking = booking(seatNumber);
		booking.setLastName("A");
		booking.setEffectivePrice(price);
		booking.setPayments(List.of(payments));
		return booking;
	}

	private static Payment payment(PaymentStatus method, Integer amount) {
		return new Payment(null, method, amount, null);
	}

	/** Abnahme 5: Karte 15 € und Bar 3 € auf eine Buchung zu 18 € stehen in beiden Zeilen, die Buchung zählt einmal. */
	@Test
	void splitPaymentCountsInBothMethods() {
		reserved(1, 1800, payment(PaymentStatus.CARD, 1500), payment(PaymentStatus.CASH, 300));
		List<Booking> bookings = presentation.getBookings();

		assertEquals(1500, BookingTotals.paidCents(bookings, PaymentStatus.CARD));
		assertEquals(300, BookingTotals.paidCents(bookings, PaymentStatus.CASH));
		assertEquals(1, BookingTotals.paidCount(bookings, PaymentStatus.CARD));
		assertEquals(1, BookingTotals.paidCount(bookings, PaymentStatus.CASH));
		assertEquals(1, BookingTotals.countedBookings(bookings));
		assertEquals(1800, BookingTotals.of(bookings).revenueCents());
		assertEquals(1, BookingTotals.of(bookings).paid());
	}

	@Test
	void twoPaymentsOfOneMethodCountOnce() {
		reserved(1, 1800, payment(PaymentStatus.CASH, 1500), payment(PaymentStatus.CASH, 300));
		List<Booking> bookings = presentation.getBookings();

		assertEquals(1800, BookingTotals.paidCents(bookings, PaymentStatus.CASH));
		assertEquals(1, BookingTotals.paidCount(bookings, PaymentStatus.CASH));
		assertEquals(1, BookingTotals.countedBookings(bookings));
	}

	/** Eine Erstattung mindert das Soll ihrer Art, die Buchung zählt dort nicht mit. */
	@Test
	void refundLowersCash() {
		reserved(1, 1500, payment(PaymentStatus.CARD, 1800), payment(PaymentStatus.CASH, -300));
		List<Booking> bookings = presentation.getBookings();

		assertEquals(-300, BookingTotals.paidCents(bookings, PaymentStatus.CASH));
		assertEquals(0, BookingTotals.paidCount(bookings, PaymentStatus.CASH));
		assertEquals(1, BookingTotals.paidCount(bookings, PaymentStatus.CARD));
		assertEquals(1, BookingTotals.countedBookings(bookings));
		assertEquals(1500, BookingTotals.of(bookings).revenueCents());
	}

	@Test
	void refundAloneCountsNoBooking() {
		reserved(1, 1500, payment(PaymentStatus.CASH, -300));
		List<Booking> bookings = presentation.getBookings();

		assertEquals(-300, BookingTotals.paidCents(bookings, PaymentStatus.CASH));
		assertEquals(0, BookingTotals.paidCount(bookings, PaymentStatus.CASH));
		assertEquals(0, BookingTotals.countedBookings(bookings));
	}

	/** Ein negativer Betrag aus v1.1 (Kennung "v1") zählt wie bisher einmal. */
	@Test
	void oldNegativeAmountCountsOnce() {
		reserved(1, 1500, new Payment(Payment.V1_ID, PaymentStatus.CASH, -500, null));
		List<Booking> bookings = presentation.getBookings();

		assertEquals(-500, BookingTotals.paidCents(bookings, PaymentStatus.CASH));
		assertEquals(1, BookingTotals.paidCount(bookings, PaymentStatus.CASH));
		assertEquals(1, BookingTotals.countedBookings(bookings));
	}

	@Test
	void partialCountsRevenueNotPaid() {
		reserved(1, 1800, payment(PaymentStatus.CASH, 500));
		List<Booking> bookings = presentation.getBookings();

		BookingTotals totals = BookingTotals.of(bookings);
		assertEquals(0, totals.paid());
		assertEquals(500, totals.revenueCents());
		assertEquals(500, BookingTotals.paidCents(bookings, PaymentStatus.CASH));
		assertEquals(1, BookingTotals.paidCount(bookings, PaymentStatus.CASH));
	}

	@Test
	void amountlessCountsPrice() {
		reserved(1, 1800, payment(PaymentStatus.TRANSFER, null));
		List<Booking> bookings = presentation.getBookings();

		assertEquals(1800, BookingTotals.paidCents(bookings, PaymentStatus.TRANSFER));
		assertEquals(1, BookingTotals.paidCount(bookings, PaymentStatus.TRANSFER));
		assertEquals(1800, BookingTotals.of(bookings).revenueCents());
	}

	@Test
	void freeTicketIsPaidWithoutRevenue() {
		reserved(1, 0);
		List<Booking> bookings = presentation.getBookings();

		assertEquals(1, BookingTotals.of(bookings).paid());
		assertEquals(0, BookingTotals.of(bookings).revenueCents());
		assertEquals(0, BookingTotals.countedBookings(bookings));
	}

	@Test
	void countPaidReservedAndAllWithEffectivePrice() {
		presentation.changePrice(1000);
		Booking paid = booking(1);
		paid.setLastName("A");
		TestPayments.pay(paid, PaymentStatus.CASH);
		Booking reserved = booking(2);
		reserved.setLastName("B");
		reserved.setEffectivePrice(500);
		booking(3);
		Booking withoutPlace = booking(4);
		withoutPlace.setUnassigned(true);
		withoutPlace.setLastName("C");
		TestPayments.pay(withoutPlace, PaymentStatus.CARD);
		withoutPlace.setEffectivePrice(2500);

		BookingTotals totals = BookingTotals.of(presentation.getBookings());

		assertEquals(2, totals.paid());
		assertEquals(3, totals.reserved());
		assertEquals(4, totals.total());
		assertEquals(1000 + 2500, totals.revenueCents());
		assertEquals(1000 + 500 + 2500, totals.expectedCents());
		assertEquals(1000 + 500 + 1000 + 2500, totals.potentialCents());
		assertEquals("2 / 3 / 4", totals.countText());
		assertEquals("35,00 € / 40,00 € / 50,00 €", totals.revenueText());
	}

	@Test
	void revenueAndPaidCentsCountThePaidAmount() {
		presentation.changePrice(1000);
		Booking paidLess = booking(1);
		paidLess.setLastName("A");
		TestPayments.pay(paidLess, PaymentStatus.CASH, 800, null);
		Booking olderState = booking(2);
		olderState.setLastName("B");
		TestPayments.pay(olderState, PaymentStatus.CASH);
		booking(3).setLastName("C");
		List<Booking> bookings = presentation.getBookings();

		BookingTotals totals = BookingTotals.of(bookings);

		assertEquals(800 + 1000, totals.revenueCents());
		assertEquals(1000 + 1000 + 1000, totals.expectedCents());
		assertEquals(1800, BookingTotals.paidCents(bookings, PaymentStatus.CASH));
	}

	@Test
	void totalsOfNothingAreZero() {
		BookingTotals totals = BookingTotals.of(List.of());

		assertEquals(0, totals.total());
		assertEquals("0 / 0 / 0", totals.countText());
		assertEquals("0,00 € / 0,00 € / 0,00 €", totals.revenueText());
	}

	@Test
	void paidTotalsSplitByPaymentMethod() {
		presentation.changePrice(1000);
		TestPayments.pay(booking(1), PaymentStatus.CASH);
		TestPayments.pay(booking(2), PaymentStatus.CASH);
		Booking card = booking(3);
		TestPayments.pay(card, PaymentStatus.CARD);
		card.setEffectivePrice(1500);
		booking(4);
		List<Booking> bookings = presentation.getBookings();

		assertEquals(2, BookingTotals.paidCount(bookings, PaymentStatus.CASH));
		assertEquals(2000, BookingTotals.paidCents(bookings, PaymentStatus.CASH));
		assertEquals(1500, BookingTotals.paidCents(bookings, PaymentStatus.CARD));
		assertEquals(0, BookingTotals.paidCount(bookings, PaymentStatus.TRANSFER));
		assertEquals(0, BookingTotals.paidCount(bookings, PaymentStatus.NONE));
	}
}
