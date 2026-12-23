package de.eltviller_carneval_verein.karten.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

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
		Payment amountless = new Payment(Payment.V1_ID, PaymentStatus.CASH, null, DAY);
		Booking booking = booking("Müller", 1800);
		booking.setPayments(List.of(amountless));
		assertEquals("Bezahlt", PaymentState.text(booking), "ohne Angabe zählt der Preis");
		assertEquals("Noch 3,00 € offen", PaymentState.text(true, 1800, true, amountless.amountOr(1500)));
		assertEquals("2,00 € zu erstatten", PaymentState.text(true, 1300, true, amountless.amountOr(1500)));
	}

	/** Der Text sagt dasselbe wie {@link Booking#isPaid()} und {@link Booking#getOpenCents()}. */
	@Test
	void textAgreesWithTheBooking() {
		List<List<Integer>> paidAmounts = List.of(List.of(), List.of(0), List.of(1500), List.of(1500, 300), List.of(1800, 200),
				List.of(1800, -1800));
		for (String lastName : new String[] { "Müller", null }) {
			for (int price : new int[] { 0, 1800 }) {
				for (List<Integer> amounts : paidAmounts) {
					Booking booking = booking(lastName, price);
					amounts.forEach(amount -> Payments.add(booking, PaymentStatus.CASH, amount, DAY));
					String text = PaymentState.text(booking);
					String row = lastName + ", Preis " + price + ", gezahlt " + amounts + ": " + text;

					assertEquals(booking.isPaid(), Set.of("Bezahlt", "Freikarte").contains(text), row);
					if (booking.hasPayments()) {
						int open = booking.getOpenCents();
						assertEquals(open > 0, text.equals("Noch " + MoneyFormat.formatCents(open) + " offen"), row);
						assertEquals(open < 0, text.equals(MoneyFormat.formatCents(-open) + " zu erstatten"), row);
					}
				}
			}
		}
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
