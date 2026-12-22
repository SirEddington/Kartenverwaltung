package de.eltviller_carneval_verein.karten.ui.sales;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import de.eltviller_carneval_verein.karten.model.Booking;
import de.eltviller_carneval_verein.karten.model.Event;
import de.eltviller_carneval_verein.karten.model.Payment;
import de.eltviller_carneval_verein.karten.model.PaymentStatus;
import de.eltviller_carneval_verein.karten.model.TestPayments;
import de.eltviller_carneval_verein.karten.model.Presentation;

/** Texte und Sperre des Menüpunkts "Stornieren" (KARV-121). */
class CancelActionTest {

	private final Presentation presentation = new Event().addPresentation("Prunksitzung");
	private final TestBookings bookings = new TestBookings();

	private Booking seat(int number, String firstName, String lastName) {
		Booking booking = bookings.booking(presentation, "A", 1, number);
		booking.setFirstName(firstName);
		booking.setLastName(lastName);
		return booking;
	}

	@Test
	void menuTextCountsOnlyBookingsWithData() {
		Booking first = seat(1, null, "Müller");
		Booking second = seat(2, null, "Meier");
		Booking empty = seat(3, null, null);

		assertEquals("Buchung stornieren…", CancelAction.menuText(List.of(first, empty)));
		assertEquals("Ausgewählte Buchungen stornieren… (2)", CancelAction.menuText(List.of(first, second, empty)));
		assertEquals("Buchung stornieren…", CancelAction.menuText(List.of(empty)), "gesperrt, aber benannt");
	}

	@Test
	void questionNamesCustomerAndPlaceOfASingleBooking() {
		Booking booking = seat(2, "Anna", "Müller");

		assertEquals("Buchung von Anna Müller stornieren?\nTisch A1, Sitz 2\n"
				+ "Name, Zahlung und Kommentar werden gelöscht, der Platz ist wieder frei. Zurück nur über die Sicherungen des Events.",
				CancelAction.question(List.of(booking)));
	}

	@Test
	void questionForABookingWithoutPlaceOrWithoutName() {
		Booking unassigned = seat(1, null, "Schmidt");
		unassigned.setUnassigned(true);
		Booking commentOnly = seat(2, null, null);
		commentOnly.setComment("storniert");

		assertTrue(CancelAction.question(List.of(unassigned))
				.startsWith("Buchung von Schmidt stornieren?\nOhne Platz (bisher Tisch A1, Sitz 1)\n"));
		assertTrue(CancelAction.question(List.of(commentOnly)).startsWith("Buchung stornieren?\nTisch A1, Sitz 2\n"));
	}

	@Test
	void questionCountsOnlyBookingsWithDataAndWarnsAboutPayment() {
		presentation.changePrice(2000);
		Booking reserved = seat(1, null, "Müller");
		Booking paid = seat(2, null, "Meier");
		TestPayments.pay(paid, PaymentStatus.CASH);
		Booking collected = seat(3, null, "Schulz");
		TestPayments.pay(collected, PaymentStatus.CARD, 2500, null);
		collected.setCollected(true);
		Booking empty = seat(4, null, null);

		assertEquals("3 Buchungen stornieren?\n"
				+ "Name, Zahlung und Kommentar werden gelöscht, die Plätze sind wieder frei. Zurück nur über die Sicherungen des Events.\n"
				+ "Davon 2 mit Zahlungen (zusammen 45,00 €) und 1 abgeholt – an die Rückzahlung denken.",
				CancelAction.question(List.of(reserved, paid, collected, empty)));
	}

	@Test
	void paymentHintForASingleBooking() {
		presentation.changePrice(2000);
		Booking paid = seat(1, null, "Meier");
		TestPayments.pay(paid, PaymentStatus.CASH);
		Booking collectedOnly = seat(2, null, "Schulz");
		collectedOnly.setCollected(true);

		assertEquals("Die Buchung hat Zahlungen (20,00 €) – an die Rückzahlung denken.", CancelAction.paymentHint(List.of(paid)));
		assertEquals("Die Buchung ist abgeholt.", CancelAction.paymentHint(List.of(collectedOnly)));
		assertEquals("", CancelAction.paymentHint(List.of(seat(3, null, "Becker"))));

		paid.setCollected(true);
		assertEquals("Die Buchung hat Zahlungen (20,00 €) und ist abgeholt – an die Rückzahlung denken.",
				CancelAction.paymentHint(List.of(paid)));
	}

	/** Eine teilweise bezahlte Buchung löst den Hinweis aus, denn der Storno löscht ihre Zahlungen (KARV-199). */
	@Test
	void partialPaymentShowsHint() {
		presentation.changePrice(2000);
		Booking partial = seat(1, null, "Meier");
		partial.setPayments(List.of(new Payment(null, PaymentStatus.CASH, 500, null)));
		Booking reserved = seat(2, null, "Schulz");

		assertEquals("Die Buchung hat Zahlungen (5,00 €) – an die Rückzahlung denken.", CancelAction.paymentHint(List.of(partial)));
		assertEquals("Davon 1 mit Zahlungen (zusammen 5,00 €) – an die Rückzahlung denken.",
				CancelAction.paymentHint(List.of(partial, reserved)));
		reserved.setCollected(true);
		assertEquals("Davon 1 mit Zahlungen (zusammen 5,00 €) und 1 abgeholt – an die Rückzahlung denken.",
				CancelAction.paymentHint(List.of(partial, reserved)));
		partial.setPayments(List.of());
		assertEquals("Davon 1 abgeholt.", CancelAction.paymentHint(List.of(partial, reserved)));
	}

	@Test
	void freeTicketShowsNoHint() {
		Booking free = seat(1, null, "Meier");

		assertTrue(free.isFreeTicket());
		assertEquals("", CancelAction.paymentHint(List.of(free)));
	}
}
