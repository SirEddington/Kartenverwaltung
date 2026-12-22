package de.eltviller_carneval_verein.karten.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

class SaleDatesTest {

	private static final LocalDate TODAY = LocalDate.of(2026, 10, 20);
	private static final LocalDate EARLIER = LocalDate.of(2026, 10, 3);

	@Test
	void neue_reservierung_setzt_heute() {
		Booking booking = new Booking();

		SaleDates.change(booking, b -> b.setLastName("Müller"), TODAY);

		assertEquals(TODAY, booking.getReservationDate());
		assertNull(booking.getCollectionDate());
	}

	@Test
	void namensaenderung_ohne_uebergang_laesst_das_datum_stehen() {
		Booking booking = new Booking();
		booking.setLastName("Müller");
		booking.setReservationDate(EARLIER);

		SaleDates.change(booking, b -> b.setLastName("Meier"), TODAY);

		assertEquals(EARLIER, booking.getReservationDate());
	}

	@Test
	void leerzeichen_als_nachname_ist_keine_reservierung() {
		Booking booking = new Booking();

		SaleDates.change(booking, b -> b.setLastName("  "), TODAY);

		assertNull(booking.getReservationDate());
	}

	@Test
	void vorname_ist_kein_uebergang() {
		Booking booking = new Booking();

		SaleDates.change(booking, b -> b.setFirstName("Anna"), TODAY);

		assertNull(booking.getReservationDate());
	}

	@Test
	void abholung_setzt_heute_und_zuruecknehmen_laesst_stehen() {
		Booking booking = new Booking();

		SaleDates.change(booking, b -> b.setCollected(true), TODAY);
		assertEquals(TODAY, booking.getCollectionDate());

		booking.setCollectionDate(EARLIER);
		SaleDates.change(booking, b -> b.setCollected(false), TODAY);
		assertEquals(EARLIER, booking.getCollectionDate());
	}

	@Test
	void mehrere_uebergaenge_in_einer_aenderung() {
		Booking booking = new Booking();

		SaleDates.change(booking, b -> {
			b.setLastName("Müller");
			b.setCollected(true);
		}, TODAY);

		assertEquals(TODAY, booking.getReservationDate());
		assertEquals(TODAY, booking.getCollectionDate());
	}

	@Test
	void ein_im_selben_schritt_gesetztes_datum_gewinnt() {
		Booking booking = new Booking();
		LocalDate typed = LocalDate.of(2026, 10, 1);

		SaleDates.change(booking, b -> {
			b.setCollected(true);
			b.setCollectionDate(typed);
		}, TODAY);

		assertEquals(typed, booking.getCollectionDate());
	}

	/** Eine leere Buchung einer Vorstellung mit dem Standardpreis 20 €, mit dieser Zahlung. */
	private static Booking bookingAt2000(Payment payment) {
		Presentation presentation = new Presentation();
		presentation.changePrice(2000);
		Booking booking = presentation.addBooking();
		booking.setPayments(List.of(payment));
		return booking;
	}

	@Test
	void priceChangeGivesAmountlessPaymentOldPrice() {
		Booking booking = bookingAt2000(new Payment(Payment.V1_ID, PaymentStatus.CASH, null, null));

		SaleDates.change(booking, b -> b.setEffectivePrice(2500), TODAY);

		assertEquals(List.of(new Payment(Payment.V1_ID, PaymentStatus.CASH, 2000, null)), booking.getPayments(), "nur der Betrag, kein Datum");
		assertEquals(500, booking.getOpenCents());
	}

	@Test
	void priceChangeLeavesAmountedPayment() {
		Payment payment = new Payment("a", PaymentStatus.CASH, 1800, EARLIER);
		Booking booking = bookingAt2000(payment);

		SaleDates.change(booking, b -> b.setEffectivePrice(2500), TODAY);

		assertEquals(List.of(payment), booking.getPayments());
	}

	@Test
	void otherChangesLeaveAmountlessPayment() {
		Payment payment = new Payment(Payment.V1_ID, PaymentStatus.CASH, null, null);
		Booking booking = bookingAt2000(payment);

		SaleDates.change(booking, b -> {
			b.setLastName("Müller");
			b.setEffectivePrice(2000);
		}, TODAY);

		assertEquals(List.of(payment), booking.getPayments(), "gleicher Preis: weiter ohne Betrag und Datum");
	}

	/** Betrag und Datum einer neuen Zahlung kommen von dem Weg, der sie anlegt, nicht mehr von SaleDates (KARV-199). */
	@Test
	void newPaymentGetsNeitherDateNorAmount() {
		Payment payment = new Payment("a", PaymentStatus.CASH, 500, null);
		Booking booking = new Booking();

		SaleDates.change(booking, b -> b.setPayments(List.of(payment)), TODAY);

		assertEquals(List.of(payment), booking.getPayments());
	}

	@Test
	void ohne_datumsangabe_nutzt_change_den_heutigen_tag() {
		Booking booking = new Booking();

		SaleDates.change(booking, b -> b.setCollected(true));

		assertEquals(LocalDate.now(), booking.getCollectionDate());
	}
}
