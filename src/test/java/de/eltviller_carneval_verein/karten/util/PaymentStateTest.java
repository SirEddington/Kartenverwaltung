package de.eltviller_carneval_verein.karten.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import de.eltviller_carneval_verein.karten.model.Booking;
import de.eltviller_carneval_verein.karten.model.Event;
import de.eltviller_carneval_verein.karten.model.Payment;
import de.eltviller_carneval_verein.karten.model.PaymentStatus;
import de.eltviller_carneval_verein.karten.model.Payments;

/** Die Texte der Spalten "Stand" und "Zahlungsart" (KARV-199). */
class PaymentStateTest {

	private static final LocalDate DAY = LocalDate.of(2026, 12, 14);

	private static Booking booking(String lastName, int price) {
		Booking booking = new Event().addPresentation("Freitag").addBooking();
		booking.setLastName(lastName);
		booking.setPrice(price);
		return booking;
	}

	@Test
	void freeSeatIsFree() {
		assertEquals("Frei", PaymentState.text(booking(null, 1500)));
		assertEquals("Frei", PaymentState.text(booking("  ", 1500)));
	}

	@Test
	void freeSeatAtZeroIsFree() {
		assertEquals("Frei", PaymentState.text(booking(null, 0)));
	}

	@Test
	void reservedWithoutPayment() {
		assertEquals("Reserviert", PaymentState.text(booking("Müller", 1500)));
	}

	@Test
	void freeTicket() {
		assertEquals("Freikarte", PaymentState.text(booking("Müller", 0)));
	}

	@Test
	void paidWhenThePaymentsCoverThePrice() {
		Booking booking = booking("Müller", 1800);
		Payments.add(booking, PaymentStatus.CARD, 1500, DAY);
		Payments.add(booking, PaymentStatus.CASH, 300, DAY);
		assertEquals("Bezahlt", PaymentState.text(booking));

		booking.setLastName(null);
		assertEquals("Bezahlt", PaymentState.text(booking), "auch ohne Nachnamen");
	}

	@Test
	void paymentOfZeroAtPriceZeroIsPaid() {
		Booking booking = booking("Müller", 0);
		Payments.add(booking, PaymentStatus.CASH, 0, DAY);
		assertEquals("Bezahlt", PaymentState.text(booking));
	}

	@Test
	void openRest() {
		Booking booking = booking("Müller", 1800);
		Payments.add(booking, PaymentStatus.CARD, 1500, DAY);
		assertEquals("Noch 3,00 € offen", PaymentState.text(booking));

		booking.setLastName(null);
		assertEquals("Noch 3,00 € offen", PaymentState.text(booking), "auch ohne Nachnamen");
	}

	@Test
	void refundIsShownWithoutSign() {
		Booking booking = booking("Müller", 1500);
		Payments.add(booking, PaymentStatus.CARD, 1800, DAY);
		assertEquals("3,00 € zu erstatten", PaymentState.text(booking));
	}

	@Test
	void amountlessUsesGivenPrice() {
		List<Payment> amountless = List.of(new Payment(Payment.V1_ID, PaymentStatus.CASH, null, DAY));
		assertEquals("Bezahlt", PaymentState.text(true, 1800, amountless, null), "ohne Angabe zählt der Preis");
		assertEquals("Noch 3,00 € offen", PaymentState.text(true, 1800, amountless, 1500));
		assertEquals("2,00 € zu erstatten", PaymentState.text(true, 1300, amountless, 1500));
	}

	@Test
	void methodsText() {
		Booking booking = booking("Müller", 1800);
		assertEquals("Offen", PaymentState.methodsText(booking));

		Payments.add(booking, PaymentStatus.CASH, 500, DAY);
		assertEquals("Bar", PaymentState.methodsText(booking));

		Payments.add(booking, PaymentStatus.CARD, 1000, DAY);
		Payments.add(booking, PaymentStatus.CASH, 300, DAY);
		assertEquals("Bar + Karte", PaymentState.methodsText(booking), "jede Art einmal");

		assertEquals("Freikarte", PaymentState.methodsText(booking("Müller", 0)));
		assertEquals("Offen", PaymentState.methodsText(booking(null, 0)), "ein freier Sitz zu 0 € ist keine Freikarte");
	}
}
