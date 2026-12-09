package de.eltviller_carneval_verein.karten.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

class SaleDatesTest {

	private static final LocalDate TODAY = LocalDate.of(2026, 10, 20);
	private static final LocalDate EARLIER = LocalDate.of(2026, 10, 3);

	@Test
	void neue_reservierung_setzt_heute() {
		Booking booking = new Booking();

		SaleDates.change(booking, b -> b.setLastName("Müller"), TODAY);

		assertEquals(TODAY, booking.getReservationDate());
		assertNull(booking.getPaymentDate());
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
	void zahlung_setzt_heute_und_zahlartwechsel_aendert_nichts() {
		Booking booking = new Booking();

		SaleDates.change(booking, b -> b.setPaymentStatus(PaymentStatus.CASH), TODAY);
		assertEquals(TODAY, booking.getPaymentDate());

		booking.setPaymentDate(EARLIER);
		SaleDates.change(booking, b -> b.setPaymentStatus(PaymentStatus.CARD), TODAY);
		assertEquals(EARLIER, booking.getPaymentDate());
	}

	@Test
	void zahlung_zuruecknehmen_entfernt_das_datum_und_erneutes_setzen_setzt_heute() {
		Booking booking = new Booking();
		booking.setPaymentStatus(PaymentStatus.CASH);
		booking.setPaymentDate(EARLIER);

		// das Datum steht an der Zahlung und geht mit ihr (KARV-199, bisher blieb es stehen)
		SaleDates.change(booking, b -> b.setPaymentStatus(PaymentStatus.NONE), TODAY);
		assertNull(booking.getPaymentDate());

		SaleDates.change(booking, b -> b.setPaymentStatus(PaymentStatus.TRANSFER), TODAY);
		assertEquals(TODAY, booking.getPaymentDate());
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
			b.setPaymentStatus(PaymentStatus.CASH);
		}, TODAY);

		assertEquals(TODAY, booking.getReservationDate());
		assertEquals(TODAY, booking.getPaymentDate());
		assertNull(booking.getCollectionDate());
	}

	@Test
	void ein_im_selben_schritt_gesetztes_datum_gewinnt() {
		Booking booking = new Booking();
		LocalDate typed = LocalDate.of(2026, 10, 1);

		SaleDates.change(booking, b -> {
			b.setPaymentStatus(PaymentStatus.CASH);
			b.setPaymentDate(typed);
		}, TODAY);

		assertEquals(typed, booking.getPaymentDate());
	}

	/** Eine leere Buchung einer Vorstellung mit dem Standardpreis 20 €. */
	private static Booking bookingAt2000() {
		Presentation presentation = new Presentation();
		presentation.changePrice(2000);
		return presentation.addBooking();
	}

	@Test
	void bezahlen_setzt_den_geltenden_preis_als_betrag() {
		Booking booking = bookingAt2000();

		SaleDates.change(booking, b -> b.setPaymentStatus(PaymentStatus.CASH), TODAY);

		assertEquals(Integer.valueOf(2000), booking.getPaidAmount());
	}

	@Test
	void preis_und_zahlung_im_selben_schritt_setzt_den_neuen_preis() {
		Booking priceFirst = bookingAt2000();
		SaleDates.change(priceFirst, b -> {
			b.setEffectivePrice(2500);
			b.setPaymentStatus(PaymentStatus.CASH);
		}, TODAY);
		assertEquals(Integer.valueOf(2500), priceFirst.getPaidAmount());

		Booking paymentFirst = bookingAt2000();
		SaleDates.change(paymentFirst, b -> {
			b.setPaymentStatus(PaymentStatus.CASH);
			b.setEffectivePrice(2500);
		}, TODAY);
		assertEquals(Integer.valueOf(2500), paymentFirst.getPaidAmount());
	}

	@Test
	void eigener_betrag_im_selben_schritt_gilt() {
		Booking booking = bookingAt2000();

		SaleDates.change(booking, b -> {
			b.setPaymentStatus(PaymentStatus.CASH);
			b.setPaidAmount(1000);
		}, TODAY);

		assertEquals(Integer.valueOf(1000), booking.getPaidAmount());
	}

	@Test
	void zuruecknehmen_der_zahlung_leert_den_betrag() {
		Booking booking = bookingAt2000();
		booking.setPaymentStatus(PaymentStatus.CASH);
		booking.setPaidAmount(2000);
		booking.setPaymentDate(EARLIER);

		SaleDates.change(booking, b -> b.setPaymentStatus(PaymentStatus.NONE), TODAY);

		assertNull(booking.getPaidAmount());
		assertNull(booking.getPaymentDate(), "das Datum geht mit der Zahlung (KARV-199, bisher blieb es stehen)");
	}

	@Test
	void offene_buchung_traegt_keinen_betrag() {
		Booking booking = bookingAt2000();

		SaleDates.change(booking, b -> b.setPaidAmount(1000), TODAY);

		assertNull(booking.getPaidAmount());
	}

	@Test
	void zahlartwechsel_laesst_den_betrag_stehen() {
		Booking booking = bookingAt2000();
		booking.setPaymentStatus(PaymentStatus.CASH);
		booking.setPaidAmount(1800);

		SaleDates.change(booking, b -> b.setPaymentStatus(PaymentStatus.CARD), TODAY);

		assertEquals(Integer.valueOf(1800), booking.getPaidAmount());
	}

	@Test
	void preisaenderung_bei_bezahltem_altem_stand_haelt_den_bisherigen_preis_fest() {
		Booking booking = bookingAt2000();
		booking.setPaymentStatus(PaymentStatus.CASH);

		SaleDates.change(booking, b -> b.setEffectivePrice(2500), TODAY);

		assertEquals(Integer.valueOf(2000), booking.getPaidAmount());
		assertEquals(2500, booking.getEffectivePrice());
	}

	@Test
	void preisaenderung_haelt_nichts_fest_wenn_offen_schon_festgehalten_oder_gleich() {
		Booking open = bookingAt2000();
		SaleDates.change(open, b -> b.setEffectivePrice(2500), TODAY);
		assertNull(open.getPaidAmount());

		Booking held = bookingAt2000();
		held.setPaymentStatus(PaymentStatus.CASH);
		held.setPaidAmount(1800);
		SaleDates.change(held, b -> b.setEffectivePrice(2500), TODAY);
		assertEquals(Integer.valueOf(1800), held.getPaidAmount());

		Booking same = bookingAt2000();
		same.setPaymentStatus(PaymentStatus.CASH);
		SaleDates.change(same, b -> b.setEffectivePrice(2000), TODAY);
		assertNull(same.getPaidAmount());
	}

	@Test
	void ohne_datumsangabe_nutzt_change_den_heutigen_tag() {
		Booking booking = new Booking();

		SaleDates.change(booking, b -> b.setCollected(true));

		assertEquals(LocalDate.now(), booking.getCollectionDate());
	}
}
