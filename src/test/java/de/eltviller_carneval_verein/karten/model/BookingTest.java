package de.eltviller_carneval_verein.karten.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import de.eltviller_carneval_verein.karten.repository.BookingPayments;
import de.eltviller_carneval_verein.karten.repository.JsonMapperFactory;

class BookingTest {

	private static Booking bookingAt(String rowLabel, int tableNumber, int seatNumber) {
		Booking booking = new Booking();
		booking.setRowLabel(rowLabel);
		booking.setTableNumber(tableNumber);
		booking.setSeatNumber(seatNumber);
		return booking;
	}

	@Test
	void hasData_ist_wahr_bei_Nachname() {
		Booking booking = new Booking();
		booking.setLastName("Müller");
		assertTrue(booking.hasData());
	}

	@Test
	void hasData_ist_wahr_bei_Vorname_und_EMail() {
		Booking first = new Booking();
		first.setFirstName("Anna");
		assertTrue(first.hasData());

		Booking mail = new Booking();
		mail.setEMail("a@b.de");
		assertTrue(mail.hasData());
	}

	@Test
	void hasData_ist_wahr_bei_Kommentar() {
		Booking booking = new Booking();
		booking.setComment("Rollstuhl");
		assertTrue(booking.hasData());
	}

	@Test
	void hasData_ist_wahr_bei_Zahlstatus_und_bei_abgeholt() {
		Booking paid = new Booking();
		paid.setPaymentStatus(PaymentStatus.CASH);
		assertTrue(paid.hasData());

		Booking collected = new Booking();
		collected.setCollected(true);
		assertTrue(collected.hasData());
	}

	@Test
	void hasData_ist_falsch_bei_leerer_Buchung_und_bei_blanken_Texten() {
		assertFalse(new Booking().hasData());

		Booking blank = new Booking();
		blank.setLastName("  ");
		blank.setComment("");
		assertFalse(blank.hasData());
	}

	@Test
	void hasData_ist_falsch_bei_bloszem_Einzelpreis() {
		Booking booking = new Booking();
		booking.setPrice(1800);
		assertFalse(booking.hasData());
	}

	@Test
	void getStatus_ist_FREE_RESERVED_oder_SOLD_wie_bei_Seat() {
		Booking booking = new Booking();
		booking.setPrice(1500); // mit Preis 0 wäre die reservierte Buchung eine Freikarte (KARV-199)
		assertEquals(SeatStatus.FREE, booking.getStatus());
		assertFalse(booking.isReserved());
		assertFalse(booking.isPaid());

		booking.setLastName("Müller");
		assertEquals(SeatStatus.RESERVED, booking.getStatus());
		assertTrue(booking.isReserved());

		booking.setPaymentStatus(PaymentStatus.CARD);
		assertEquals(SeatStatus.SOLD, booking.getStatus());
		assertTrue(booking.isPaid());
	}

	@Test
	void getStatus_bezahlt_ohne_Nachnamen_ist_SOLD() {
		Booking booking = new Booking();
		booking.setPaymentStatus(PaymentStatus.TRANSFER);
		assertEquals(SeatStatus.SOLD, booking.getStatus());
	}

	@Test
	void Zahlstatus_ist_standardmaessig_NONE() {
		Booking booking = new Booking();
		assertEquals(PaymentStatus.NONE, booking.getPaymentStatus());
		assertEquals(PaymentStatus.NONE, booking.getPaymentStatusProperty().get());
	}

	@Test
	void takeSnapshot_mit_Reihe_liefert_Tisch_A3_Sitz_2() {
		Hall hall = new Hall();
		SeatingPlan plan = hall.addSeatingPlan();
		TableRow row = plan.addRow();
		row.setLabel("A");
		Table table = plan.addTable(row);
		table.setTableNumber(3);
		table.setCategory("Premium");
		Seat seat = table.addSeat(2);
		seat.setWheelchairAccessible(true);

		Booking booking = new Booking();
		booking.takeSnapshot(table, seat);

		assertEquals(seat.getId(), booking.getSeatId());
		assertEquals("A", booking.getRowLabel());
		assertEquals(3, booking.getTableNumber());
		assertEquals(2, booking.getSeatNumber());
		assertEquals("Premium", booking.getCategory());
		assertTrue(booking.isWheelchairAccessible());
		assertEquals("Tisch A3", booking.getTableLabel());
		assertEquals("Tisch A3, Sitz 2", booking.getPlaceLabel());
	}

	@Test
	void takeSnapshot_ohne_Reihe_liefert_Tisch_3_Sitz_2() {
		Hall hall = new Hall();
		SeatingPlan plan = hall.addSeatingPlan();
		TableRow row = plan.addRow();
		row.setLabel("");
		Table table = plan.addTable(row);
		table.setTableNumber(3);
		Seat seat = table.addSeat(2);

		Booking booking = new Booking();
		booking.takeSnapshot(table, seat);

		assertEquals("", booking.getRowLabel());
		assertEquals("Tisch 3, Sitz 2", booking.getPlaceLabel());
	}

	@Test
	void takeSnapshot_ohne_Bestuhlung_am_Tisch_hat_keinen_Reihenbuchstaben() {
		Table table = new Table();
		table.setTableNumber(5);
		Seat seat = new Seat();
		seat.setSeatNumber(1);

		Booking booking = new Booking();
		booking.takeSnapshot(table, seat);

		assertEquals("", booking.getRowLabel());
		assertEquals("Tisch 5, Sitz 1", booking.getPlaceLabel());
	}

	@Test
	void getEffectivePrice_nimmt_Einzelpreis_sonst_Standardpreis_sonst_0() {
		Booking loose = new Booking();
		assertEquals(0, loose.getEffectivePrice());

		Presentation presentation = new Presentation();
		presentation.setPrice(2500);
		Booking booking = presentation.addBooking();
		assertEquals(2500, booking.getEffectivePrice());

		booking.setPrice(1800);
		assertEquals(1800, booking.getEffectivePrice());
	}

	@Test
	void setEffectivePrice_auf_Standardpreis_setzt_price_auf_null() {
		Presentation presentation = new Presentation();
		presentation.setPrice(2500);
		Booking booking = presentation.addBooking();
		booking.setPrice(1800);

		booking.setEffectivePrice(2500);

		assertNull(booking.getPrice());
		assertEquals(2500, booking.getEffectivePrice());
	}

	@Test
	void setEffectivePrice_auf_anderen_Wert_setzt_price() {
		Presentation presentation = new Presentation();
		presentation.setPrice(2500);
		Booking booking = presentation.addBooking();

		booking.setEffectivePrice(1800);

		assertEquals(Integer.valueOf(1800), booking.getPrice());
	}

	@Test
	void getPaidCents_nimmt_paidAmount_sonst_den_geltenden_Preis_und_ist_offen_leer() {
		Presentation presentation = new Presentation();
		presentation.changePrice(2000);
		Booking booking = presentation.addBooking();
		assertEquals(0, booking.getPaidCents(), "ohne Zahlung 0 (KARV-199, bisher null)");

		booking.setPaymentStatus(PaymentStatus.CASH);
		assertEquals(Integer.valueOf(2000), booking.getPaidCents());

		booking.setPaidAmount(1500);
		assertEquals(Integer.valueOf(1500), booking.getPaidCents());
	}

	@Test
	void PLACE_ORDER_sortiert_A2_vor_A10_und_Tische_ohne_Buchstaben_vor_A() {
		Booking a10 = bookingAt("A", 10, 1);
		Booking a2 = bookingAt("A", 2, 1);
		Booking none3 = bookingAt("", 3, 1);
		Booking noneNull = bookingAt(null, 1, 2);
		Booking b1 = bookingAt("B", 1, 1);
		Booking a2s2 = bookingAt("A", 2, 2);

		List<Booking> sorted = new ArrayList<>(List.of(b1, a10, a2s2, none3, a2, noneNull));
		sorted.sort(Booking.PLACE_ORDER);

		assertEquals(List.of(noneNull, none3, a2, a2s2, a10, b1), sorted);
	}

	@Test
	void PLACE_ORDER_sortiert_Reihen_wie_Excel_Spalten() {
		Booking aa = bookingAt("AA", 1, 1);
		Booking z = bookingAt("Z", 1, 1);
		Booking none = bookingAt("", 1, 1);
		Booking b = bookingAt("B", 1, 1);
		Booking a = bookingAt("A", 1, 1);

		List<Booking> sorted = new ArrayList<>(List.of(aa, z, none, b, a));
		sorted.sort(Booking.PLACE_ORDER);

		assertEquals(List.of(none, a, b, z, aa), sorted);
	}

	@Test
	void PLACE_ORDER_vergleicht_Reihenbuchstaben_ohne_Gross_und_Kleinschreibung() {
		Booking lowerA = bookingAt("a", 2, 1);
		Booking upperB = bookingAt("B", 1, 1);
		Booking upperA = bookingAt("A", 1, 1);

		List<Booking> sorted = new ArrayList<>(List.of(upperB, lowerA, upperA));
		sorted.sort(Booking.PLACE_ORDER);

		assertEquals(List.of(upperA, lowerA, upperB), sorted);
	}

	@Test
	void unassigned_ist_standardmaessig_falsch_und_aenderbar() {
		Booking booking = new Booking();
		assertFalse(booking.isUnassigned());
		booking.setUnassigned(true);
		assertTrue(booking.isUnassigned());
	}

	@Test
	void unassigned_wird_gespeichert_und_wieder_geladen() throws IOException {
		Booking booking = bookingAt("A", 3, 1);
		booking.setLastName("Müller");
		booking.setUnassigned(true);
		ObjectMapper mapper = JsonMapperFactory.create();

		String json = mapper.writeValueAsString(booking);
		Booking loaded = mapper.readValue(json, Booking.class);

		assertTrue(mapper.readTree(json).path("unassigned").asBoolean(), json);
		assertTrue(loaded.isUnassigned());
		assertEquals("Müller", loaded.getLastName());
	}

	@Test
	void aeltere_Datei_ohne_unassigned_laedt_mit_Platz() throws IOException {
		Booking loaded = JsonMapperFactory.create().readValue("{\"lastName\":\"Müller\",\"tableNumber\":3}", Booking.class);

		assertFalse(loaded.isUnassigned());
		assertEquals(3, loaded.getTableNumber());
	}

	@Test
	void verkaufsdaten_werden_gespeichert_und_geladen() throws IOException {
		Booking booking = bookingAt("A", 3, 1);
		booking.setReservationDate(LocalDate.of(2026, 10, 1));
		booking.setPaymentStatus(PaymentStatus.CASH);
		booking.setPaymentDate(LocalDate.of(2026, 10, 20));
		booking.setCollectionDate(LocalDate.of(2026, 11, 7));
		ObjectMapper mapper = JsonMapperFactory.create();

		String json = mapper.writeValueAsString(booking);
		Booking loaded = mapper.readValue(json, Booking.class);

		// das Datum der Zahlung steht an der Zahlung (KARV-199)
		assertEquals("2026-10-20", mapper.readTree(json).at("/payments/0/date").asText(), json);
		assertEquals(LocalDate.of(2026, 10, 1), loaded.getReservationDate());
		assertEquals(LocalDate.of(2026, 10, 20), loaded.getPaymentDate());
		assertEquals(LocalDate.of(2026, 11, 7), loaded.getCollectionDate());
	}

	@Test
	void aeltere_Datei_ohne_verkaufsdaten_laedt_mit_null() throws IOException {
		Booking loaded = readOld("{\"lastName\":\"Müller\",\"paymentStatus\":\"CASH\"}");

		assertNull(loaded.getReservationDate());
		assertNull(loaded.getPaymentDate());
		assertNull(loaded.getCollectionDate());
		assertEquals("Müller", loaded.getLastName());
	}

	@Test
	void paidAmount_wird_gespeichert_und_geladen() throws IOException {
		Booking booking = bookingAt("A", 3, 1);
		booking.setPaymentStatus(PaymentStatus.CASH);
		booking.setPaidAmount(1750);
		ObjectMapper mapper = JsonMapperFactory.create();

		String json = mapper.writeValueAsString(booking);
		Booking loaded = mapper.readValue(json, Booking.class);

		// der Betrag steht an der Zahlung (KARV-199)
		assertEquals(1750, mapper.readTree(json).at("/payments/0/amount").asInt(), json);
		assertEquals(Integer.valueOf(1750), loaded.getPaidAmount());
	}

	@Test
	void aeltere_Datei_ohne_paidAmount_laedt_mit_null() throws IOException {
		Booking loaded = readOld("{\"lastName\":\"Müller\",\"paymentStatus\":\"CASH\"}");

		assertEquals(1, loaded.getPayments().size());
		assertNull(loaded.getPaidAmount());
	}

	/** Liest eine Buchung aus v1.1 wie der Mapper: erst umgewandelt (KARV-199). */
	private static Booking readOld(String json) throws IOException {
		ObjectMapper mapper = JsonMapperFactory.create();
		return mapper.treeToValue(BookingPayments.upgraded((ObjectNode) mapper.readTree(json)), Booking.class);
	}

	@Test
	void clearCustomerData_leert_paidAmount() {
		Booking booking = bookingAt("A", 3, 1);
		booking.setPaymentStatus(PaymentStatus.CASH);
		booking.setPaidAmount(1750);

		booking.clearCustomerData();

		assertNull(booking.getPaidAmount());
	}

	@Test
	void hasLeftovers_nur_bei_freier_Buchung_mit_Daten() {
		Booking leftover = new Booking();
		leftover.setComment("storniert");
		assertTrue(leftover.hasLeftovers());

		Booking reserved = new Booking();
		reserved.setLastName("Müller");
		reserved.setComment("Fensterplatz");
		assertFalse(reserved.hasLeftovers(), "reserviert");

		Booking paid = new Booking();
		paid.setPaymentStatus(PaymentStatus.CASH);
		assertFalse(paid.hasLeftovers(), "bezahlt");

		Booking empty = new Booking();
		empty.setPrice(1800);
		assertFalse(empty.hasLeftovers(), "nur Einzelpreis");

		Booking unassigned = new Booking();
		unassigned.setComment("nach Bestuhlungswechsel");
		unassigned.setUnassigned(true);
		assertFalse(unassigned.hasLeftovers(), "eine Buchung ohne Platz ist kein Rest eines Sitzes");
	}

	@Test
	void dataLabels_nennt_die_Felder_von_hasData_und_ist_leer_ohne_Daten() {
		Booking booking = new Booking();
		booking.setPrice(1800);
		booking.setReservationDate(LocalDate.of(2026, 10, 1));
		assertEquals(List.of(), booking.dataLabels());
		assertFalse(booking.hasData());

		booking.setLastName("Müller");
		booking.setFirstName("Anna");
		booking.setEMail("a@b.de");
		booking.setComment("Notiz");
		booking.setPaymentStatus(PaymentStatus.CARD);
		booking.setCollected(true);
		assertEquals(List.of("Nachname", "Vorname", "E-Mail", "Kommentar", "Zahlung", "abgeholt"), booking.dataLabels());

		// je Feld allein: hasData und dataLabels stimmen überein
		for (java.util.function.Consumer<Booking> field : List.<java.util.function.Consumer<Booking>>of(b -> b.setLastName("M"),
				b -> b.setFirstName("A"), b -> b.setEMail("a@b.de"), b -> b.setComment("N"), b -> b.setPaymentStatus(PaymentStatus.CASH),
				b -> b.setCollected(true))) {
			Booking single = new Booking();
			field.accept(single);
			assertTrue(single.hasData());
			assertEquals(1, single.dataLabels().size());
		}
	}

	@Test
	void isTaken_bei_reserviert_oder_bezahlt() {
		Booking booking = new Booking();
		booking.setComment("Rest");
		assertFalse(booking.isTaken());
		booking.setPaymentStatus(PaymentStatus.TRANSFER);
		assertTrue(booking.isTaken());
	}

	@Test
	void clearLeftovers_leert_die_Daten_behaelt_Einzelpreis_und_Sitz_und_vergibt_neue_Kennung() {
		Booking booking = bookingAt("A", 3, 2);
		booking.setSeatId("s-1");
		booking.setPrice(1800);
		booking.setFirstName("Anna");
		booking.setEMail("a@b.de");
		booking.setComment("storniert");
		booking.setCollected(true);
		booking.setCollectionDate(LocalDate.of(2026, 10, 3));
		booking.setReservationDate(LocalDate.of(2026, 10, 1));
		String idBefore = booking.getId();

		booking.clearLeftovers();

		assertFalse(booking.hasData());
		assertNull(booking.getFirstName());
		assertNull(booking.getComment());
		assertNull(booking.getCollectionDate());
		assertNull(booking.getReservationDate());
		assertEquals(Integer.valueOf(1800), booking.getPrice());
		assertEquals("s-1", booking.getSeatId());
		assertEquals("Tisch A3, Sitz 2", booking.getPlaceLabel());
		assertFalse(idBefore.equals(booking.getId()), "neue Kennung");
	}

	@Test
	void copy_uebernimmt_die_verkaufsdaten() {
		Booking booking = bookingAt("A", 3, 2);
		booking.setReservationDate(LocalDate.of(2026, 10, 1));
		booking.setPaymentStatus(PaymentStatus.CASH); // das Datum der Zahlung steht an der Zahlung (KARV-199)
		booking.setPaymentDate(LocalDate.of(2026, 10, 2));
		booking.setCollectionDate(LocalDate.of(2026, 10, 3));

		Booking copy = booking.copy();

		assertEquals(LocalDate.of(2026, 10, 1), copy.getReservationDate());
		assertEquals(LocalDate.of(2026, 10, 2), copy.getPaymentDate());
		assertEquals(LocalDate.of(2026, 10, 3), copy.getCollectionDate());
	}

	@Test
	void ein_datum_allein_zaehlt_nicht_als_daten() {
		Booking booking = bookingAt("A", 3, 2);
		booking.setReservationDate(LocalDate.of(2026, 10, 1));
		booking.setPaymentDate(LocalDate.of(2026, 10, 2));
		booking.setCollectionDate(LocalDate.of(2026, 10, 3));

		assertFalse(booking.hasData());
	}

	@Test
	void copy_uebernimmt_alle_Felder_in_ein_neues_Objekt() {
		Booking booking = bookingAt("A", 3, 2);
		booking.setSeatId("s-1");
		booking.setCategory("Premium");
		booking.setWheelchairAccessible(true);
		booking.setPrice(1800);
		booking.setPaymentStatus(PaymentStatus.CASH);
		booking.setPaidAmount(1234);
		booking.setCollected(true);
		booking.setLastName("Müller");
		booking.setFirstName("Anna");
		booking.setEMail("a@b.de");
		booking.setComment("Hinweis");
		booking.setUnassigned(true);

		Booking copy = booking.copy();

		assertNotSame(booking, copy);
		assertEquals("s-1", copy.getSeatId());
		assertEquals("A", copy.getRowLabel());
		assertEquals(3, copy.getTableNumber());
		assertEquals(2, copy.getSeatNumber());
		assertEquals("Premium", copy.getCategory());
		assertTrue(copy.isWheelchairAccessible());
		assertEquals(Integer.valueOf(1800), copy.getPrice());
		assertEquals(PaymentStatus.CASH, copy.getPaymentStatus());
		assertEquals(Integer.valueOf(1234), copy.getPaidAmount());
		assertTrue(copy.isCollected());
		assertEquals("Müller", copy.getLastName());
		assertEquals("Anna", copy.getFirstName());
		assertEquals("a@b.de", copy.getEMail());
		assertEquals("Hinweis", copy.getComment());
		assertTrue(copy.isUnassigned());

		copy.setLastName("Meier");
		assertEquals("Müller", booking.getLastName());
	}

	@Test
	void copy_behaelt_die_Kennung() {
		Booking booking = new Booking();
		booking.setId("buchung-1");

		assertEquals("buchung-1", booking.copy().getId());
	}

	@Test
	void ohne_Kennung_in_der_Datei_bekommt_die_Buchung_eine_neue() throws IOException {
		ObjectMapper mapper = JsonMapperFactory.create();

		Booking withoutId = mapper.readValue("{\"lastName\":\"Müller\"}", Booking.class);
		Booking nullId = mapper.readValue("{\"id\":null}", Booking.class);

		assertTrue(withoutId.getId() != null && !withoutId.getId().isBlank());
		assertTrue(nullId.getId() != null && !nullId.getId().isBlank());
	}

	// Zahlungen (KARV-199) -->
	private static final LocalDate DAY = LocalDate.of(2026, 12, 14);

	/** Eine Buchung in einer Vorstellung mit Standardpreis 15,00 €, ohne Einzelpreis. */
	private static Booking atStandardPrice() {
		Presentation presentation = new Presentation();
		presentation.setPrice(1500);
		return presentation.addBooking();
	}

	private static Payment payment(PaymentStatus method, Integer amount, LocalDate date) {
		return new Payment(Payment.newId(), method, amount, date);
	}

	@Test
	void paidWhenSumMatchesPrice() {
		Booking booking = atStandardPrice();
		booking.setLastName("Müller");
		booking.setPayments(List.of(payment(PaymentStatus.CARD, 1500, DAY)));

		assertTrue(booking.isPaid());
		assertEquals(SeatStatus.SOLD, booking.getStatus());
		assertEquals(1500, booking.getPaidCents());
		assertEquals(0, booking.getOpenCents());
	}

	@Test
	void partialIsReservedNotPaid() {
		Booking booking = atStandardPrice();
		booking.setLastName("Müller");
		booking.setPayments(List.of(payment(PaymentStatus.CARD, 1000, DAY)));

		assertFalse(booking.isPaid());
		assertEquals(500, booking.getOpenCents());
		assertEquals(SeatStatus.RESERVED, booking.getStatus());
	}

	@Test
	void refundDueIsReserved() {
		Booking booking = atStandardPrice();
		booking.setLastName("Müller");
		booking.setPayments(List.of(payment(PaymentStatus.CARD, 2000, DAY)));

		assertFalse(booking.isPaid());
		assertEquals(-500, booking.getOpenCents());
		assertEquals(SeatStatus.RESERVED, booking.getStatus());
	}

	@Test
	void amountlessCountsAsPrice() {
		Booking booking = atStandardPrice();
		booking.setPayments(List.of(payment(PaymentStatus.CASH, null, null)));

		assertEquals(1500, booking.getPaidCents());
		assertEquals(0, booking.getOpenCents());
		assertTrue(booking.isPaid());
	}

	@Test
	void freeTicket() {
		Booking booking = atStandardPrice();
		booking.setPrice(0);
		booking.setLastName("Müller");

		assertTrue(booking.isPaid());
		assertTrue(booking.isFreeTicket());
		assertEquals(SeatStatus.SOLD, booking.getStatus());
		assertEquals(0, booking.getPaidCents());

		booking.setLastName(null);
		assertFalse(booking.isPaid());
		assertFalse(booking.isFreeTicket());
		assertEquals(SeatStatus.FREE, booking.getStatus());
	}

	@Test
	void zeroPaymentAtZeroPriceIsPaid() {
		Booking booking = atStandardPrice();
		booking.setPrice(0);
		booking.setLastName("Müller");
		booking.setPayments(List.of(payment(PaymentStatus.CASH, 0, DAY)));

		assertTrue(booking.isPaid());
		assertFalse(booking.isFreeTicket(), "mit Zahlung keine Freikarte");
		assertEquals(SeatStatus.SOLD, booking.getStatus());
	}

	@Test
	void paidWithoutNameIsPaid() {
		Booking booking = atStandardPrice();
		booking.setPayments(List.of(payment(PaymentStatus.CASH, 1500, DAY)));

		assertTrue(booking.isPaid());
		assertEquals(SeatStatus.SOLD, booking.getStatus());
	}

	@Test
	void partialPaymentWithoutNameIsNoLeftover() {
		Booking booking = atStandardPrice();
		booking.setPayments(List.of(payment(PaymentStatus.CARD, 500, DAY)));

		assertEquals(SeatStatus.RESERVED, booking.getStatus());
		assertTrue(booking.isTaken());
		assertFalse(booking.hasLeftovers());
	}

	@Test
	void methodsInFirstOrderWithoutRepeats() {
		Booking booking = atStandardPrice();
		assertEquals(List.of(), booking.getPaymentMethods());

		booking.setPayments(List.of(payment(PaymentStatus.CASH, 500, DAY), payment(PaymentStatus.CARD, 500, DAY),
				payment(PaymentStatus.CASH, 500, DAY)));

		assertEquals(List.of(PaymentStatus.CASH, PaymentStatus.CARD), booking.getPaymentMethods());
	}

	@Test
	void lastAndFirstPaymentDate() {
		Booking booking = atStandardPrice();
		assertNull(booking.getLastPaymentDate());
		assertNull(booking.getFirstPaymentDate());

		booking.setPayments(List.of(payment(PaymentStatus.CASH, 500, DAY), payment(PaymentStatus.CARD, 500, null),
				payment(PaymentStatus.CASH, 500, DAY.minusDays(3)), payment(PaymentStatus.CASH, 500, DAY.plusDays(2))));

		assertEquals(DAY.plusDays(2), booking.getLastPaymentDate());
		assertEquals(DAY.minusDays(3), booking.getFirstPaymentDate());
	}

	@Test
	void hasDataWithPayments() {
		Booking booking = new Booking();
		booking.setPayments(List.of(payment(PaymentStatus.CASH, 500, DAY)));
		assertTrue(booking.hasData());

		booking.setPayments(List.of());
		assertFalse(booking.hasData());
	}

	@Test
	void clearCustomerDataEmptiesPayments() {
		Booking booking = atStandardPrice();
		booking.setPayments(List.of(payment(PaymentStatus.CASH, 500, DAY)));

		booking.clearCustomerData();

		assertEquals(List.of(), booking.getPayments());
		assertEquals(0, booking.getPaidCents());
	}

	@Test
	void dataLabelsNamePayment() {
		Booking booking = new Booking();
		booking.setPayments(List.of(payment(PaymentStatus.CARD, 500, DAY)));

		assertEquals(List.of("Zahlung"), booking.dataLabels());
	}

	@Test
	void paymentsAreReadOnlyAndSetPaymentsCopies() {
		Booking booking = new Booking();
		List<Payment> given = new ArrayList<>(List.of(payment(PaymentStatus.CASH, 500, DAY)));
		booking.setPayments(given);
		given.clear();

		assertEquals(1, booking.getPayments().size());
		assertThrows(UnsupportedOperationException.class, () -> booking.getPayments().clear());
	}

	@Test
	void paymentsAreWrittenOnlyWhenNotEmpty() throws IOException {
		ObjectMapper mapper = JsonMapperFactory.create();
		Booking booking = new Booking();
		assertFalse(mapper.valueToTree(booking).has("payments"));

		booking.setPayments(List.of(new Payment("z1", PaymentStatus.CARD, 1500, DAY)));
		Booking loaded = mapper.readValue(mapper.writeValueAsString(booking), Booking.class);

		assertEquals(booking.getPayments(), loaded.getPayments());
		assertFalse(mapper.valueToTree(loaded).has("paymentStatus"));
	}

	/** Die Übergangshülle legt die Zahlung des alten Felds an, mit derselben Kennung wie die Umwandlung. */
	@Test
	void setPaymentStatusWrapperUsesTheOldStyleId() {
		Booking booking = atStandardPrice();
		booking.setPaymentStatus(PaymentStatus.CASH);
		assertEquals(List.of(new Payment(BookingPayments.V1_ID, PaymentStatus.CASH, null, null)), booking.getPayments());

		booking.setPaymentStatus(PaymentStatus.CARD);
		assertEquals(List.of(PaymentStatus.CARD), booking.getPaymentMethods());

		booking.setPaymentStatus(PaymentStatus.NONE);
		assertEquals(List.of(), booking.getPayments());
	}

	/** Eine Kopie rechnet mit dem Preis ihrer Vorstellung, ohne in deren Liste zu stehen (Review-Schwerpunkt 2). */
	@Test
	void copyKeepsPresentationForPriceButStaysOutOfItsList() {
		Booking booking = atStandardPrice();
		booking.setPayments(List.of(payment(PaymentStatus.CASH, 1500, DAY)));

		Booking copy = booking.copy();

		assertSame(booking.getParent(), copy.getParent());
		assertTrue(copy.isPaid());
		assertEquals(SeatStatus.SOLD, copy.getStatus());
		assertEquals(List.of(booking), booking.getParent().getBookings());
	}
	/** {@code hasPayments} ist abgeleitet und steht nicht in der Datei. */
	@Test
	void hasPaymentsFollowsTheListAndIsNotStored() {
		Booking booking = atStandardPrice();
		assertFalse(booking.hasPayments());

		booking.setPayments(List.of(payment(PaymentStatus.CASH, 500, DAY)));

		assertTrue(booking.hasPayments());
		assertFalse(JsonMapperFactory.create().valueToTree(booking).has("hasPayments"));
	}
	// <-- Zahlungen
}
