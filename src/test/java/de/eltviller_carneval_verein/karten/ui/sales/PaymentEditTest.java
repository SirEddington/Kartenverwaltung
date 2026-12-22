package de.eltviller_carneval_verein.karten.ui.sales;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import de.eltviller_carneval_verein.karten.model.Booking;
import de.eltviller_carneval_verein.karten.model.Event;
import de.eltviller_carneval_verein.karten.model.Payment;
import de.eltviller_carneval_verein.karten.model.PaymentStatus;
import de.eltviller_carneval_verein.karten.model.Payments;
import de.eltviller_carneval_verein.karten.model.Presentation;
import de.eltviller_carneval_verein.karten.validation.ValidationIssue;

/** Die Tabelle der Zahlungen im Sitz-Dialog (KARV-199, Abnahme 1 und 3). */
class PaymentEditTest {

	private static final LocalDate DAY = LocalDate.of(2026, 12, 14);
	private static final LocalDate TODAY = LocalDate.of(2026, 12, 22);

	private final Presentation presentation = new Event().addPresentation("Freitag");
	private final TestBookings places = new TestBookings();

	private Booking seat(int number, int price) {
		Booking booking = places.booking(presentation, "A", 1, number);
		booking.setLastName("Müller");
		booking.setPrice(price);
		return booking;
	}

	private Booking withPayment(int price, Payment payment) {
		Booking booking = seat(1, price);
		booking.setPayments(List.of(payment));
		return booking;
	}

	/** Eine Zahlung ohne Betrag, wie sie aus einer Buchung von v1.1 entsteht. */
	private static Payment amountless() {
		return new Payment(Payment.V1_ID, PaymentStatus.CASH, null, DAY);
	}

	private List<Booking> fourSeats() {
		return List.of(seat(3, 1500), seat(4, 1500), seat(5, 1500), seat(6, 1500));
	}

	private static PaymentEdit single(Booking booking) {
		return edit(List.of(booking));
	}

	private static PaymentEdit edit(List<Booking> bookings) {
		return new PaymentEdit(bookings, Booking::getEffectivePrice);
	}

	private static void enter(PaymentEdit edit, PaymentStatus method, String amount) {
		edit.add(TODAY, 0);
		int index = edit.rows().size() - 1;
		edit.setMethod(index, method);
		edit.setAmountText(index, amount);
	}

	private static String errorCode(PaymentEdit edit, int index) {
		return edit.rowError(index, "Betrag").map(ValidationIssue::code).orElse(null);
	}

	/** Die Zahlungen als "Art Betrag Datum". */
	private static List<String> payments(Booking booking) {
		return booking.getPayments().stream().map(p -> p.getMethod() + " " + p.getAmount() + " " + p.getDate()).toList();
	}

	// ---- Zeilen ----

	@Test
	void addSuggestsOpenRest() {
		Booking booking = withPayment(1800, new Payment("a", PaymentStatus.CARD, 1500, DAY));
		PaymentEdit edit = single(booking);
		assertFalse(edit.hasChanges());

		edit.add(TODAY, edit.suggestionSingle(1800));

		PaymentEdit.Row added = edit.rows().get(1);
		assertNull(added.id(), "neu");
		assertEquals(PaymentStatus.CASH, added.method());
		assertEquals(300, added.amount());
		assertEquals(TODAY, added.date());
		assertTrue(edit.hasChanges());
		assertEquals(0, edit.suggestionSingle(1800), "die neue Zeile zählt mit");
	}

	@Test
	void addSuggestsEmptyWhenNothingOpen() {
		PaymentEdit paid = single(withPayment(1500, new Payment("a", PaymentStatus.CARD, 1500, DAY)));
		paid.add(TODAY, paid.suggestionSingle(1500));
		assertNull(paid.rows().get(1).amount());

		PaymentEdit refund = single(withPayment(1500, new Payment("a", PaymentStatus.CARD, 1800, DAY)));
		assertEquals(-300, refund.suggestionSingle(1500));
		refund.add(TODAY, refund.suggestionSingle(1500));
		assertNull(refund.rows().get(1).amount(), "eine Erstattung schlägt der Dialog nicht vor");
	}

	@Test
	void zeroOrEmptyNewAmountIsError() {
		PaymentEdit edit = single(seat(1, 1500));
		edit.add(TODAY, 0);
		assertEquals("INP-005", errorCode(edit, 0), "leer");
		edit.setAmountText(0, "0,00");
		assertEquals("INP-005", errorCode(edit, 0));
		assertEquals("Betrag: Der Betrag darf nicht 0 sein.", edit.rowError(0, "Betrag").orElseThrow().message());
		edit.setAmountText(0, "15,00");
		assertNull(errorCode(edit, 0));
		edit.setAmountText(0, "  ");
		assertEquals("INP-005", errorCode(edit, 0), "wieder geleert");
	}

	@Test
	void zeroOrEmptyChangedAmountIsError() {
		PaymentEdit edit = single(withPayment(1500, new Payment("a", PaymentStatus.CARD, 1500, DAY)));
		edit.setAmountText(0, "0");
		assertEquals("INP-005", errorCode(edit, 0));
		edit.setAmountText(0, "");
		assertEquals("INP-005", errorCode(edit, 0));
		edit.setAmountText(0, "15");
		assertNull(errorCode(edit, 0));
		assertFalse(edit.hasChanges(), "zurück auf dem Ausgang");
	}

	@Test
	void unreadableAmountIsErrorAndSurvivesOtherChanges() {
		PaymentEdit edit = single(withPayment(1500, amountless()));
		edit.setAmountText(0, "15x");
		assertEquals("INP-001", errorCode(edit, 0));
		assertEquals("Betrag: „15x“ ist keine gültige Zahl.", edit.rowError(0, "Betrag").orElseThrow().message());

		edit.setMethod(0, PaymentStatus.CARD);
		edit.setDate(0, TODAY);
		assertEquals("INP-001", errorCode(edit, 0), "Art und Datum machen den Text nicht gültig");
	}

	@Test
	void singleSeatAcceptsRefundAndAnyHeight() {
		PaymentEdit edit = single(seat(1, 1500));
		enter(edit, PaymentStatus.CASH, "-3,00");
		assertNull(errorCode(edit, 0), "eine Erstattung");
		edit.setAmountText(0, "5000");
		assertNull(errorCode(edit, 0), "Grenzen meldet wie bisher der Validator");
		assertEquals(Optional.empty(), edit.applyError(Booking::getEffectivePrice), "mehr als offen ist bei einem Sitz erlaubt");
	}

	@Test
	void oldZeroPaymentMayChangeMethod() {
		Booking booking = withPayment(0, new Payment(Payment.V1_ID, PaymentStatus.CASH, 0, DAY));
		PaymentEdit edit = single(booking);
		edit.setMethod(0, PaymentStatus.CARD);
		assertNull(errorCode(edit, 0));

		edit.applyTo(booking);
		assertEquals(List.of("CARD 0 2026-12-14"), payments(booking));
	}

	@Test
	void amountlessStaysAmountlessOnMethodChange() {
		Booking booking = withPayment(1500, amountless());
		PaymentEdit edit = single(booking);
		assertEquals(1500, edit.rows().get(0).amount(), "zeigt den geltenden Preis");

		edit.setMethod(0, PaymentStatus.CARD);
		edit.setDate(0, TODAY);
		edit.setAmountText(0, "15,00"); // das Feld schreibt seinen Text beim Verlassen neu
		assertNull(errorCode(edit, 0));

		edit.applyTo(booking);
		assertEquals(List.of("CARD null 2026-12-22"), payments(booking));
		assertEquals(Payment.V1_ID, booking.getPayments().get(0).getId());
	}

	@Test
	void amountlessGetsTypedAmount() {
		Booking booking = withPayment(1500, amountless());
		PaymentEdit edit = single(booking);
		edit.setAmountText(0, "12");
		assertTrue(edit.rows().get(0).amountEdited());
		edit.applyTo(booking);
		assertEquals(List.of("CASH 1200 2026-12-14"), payments(booking));
	}

	// ---- Stand, ein Sitz ----

	@Test
	void stateFollowsTyping() {
		PaymentEdit edit = single(seat(1, 1800));
		assertEquals("Reserviert", edit.state(true, 1800));
		assertEquals("Frei", edit.state(false, 1800));
		assertEquals("Freikarte", edit.state(true, 0));

		enter(edit, PaymentStatus.CARD, "1");
		assertEquals("Noch 17,00 € offen", edit.state(true, 1800));
		edit.setAmountText(0, "18");
		assertEquals("Bezahlt", edit.state(true, 1800));
		edit.setAmountText(0, "20");
		assertEquals("2,00 € zu erstatten", edit.state(true, 1800));
		edit.setAmountText(0, "");
		assertEquals("Reserviert", edit.state(true, 1800), "ohne Betrag zählt die Zeile nicht, auch nicht mit dem Preis");
		edit.setAmountText(0, "-");
		assertEquals("Reserviert", edit.state(true, 1800), "unlesbar ebenso");
	}

	@Test
	void stateUsesOldPriceForAmountlessAfterPriceChange() {
		PaymentEdit edit = single(withPayment(1500, amountless()));
		assertEquals("Bezahlt", edit.state(true, 1500));
		assertEquals("Noch 3,00 € offen", edit.state(true, 1800));
		assertEquals(300, edit.suggestionSingle(1800));
	}

	// ---- Übernehmen, ein Sitz ----

	@Test
	void applyToChangesRemovesAndAdds() {
		Booking booking = seat(1, 1800);
		booking.setPayments(List.of(new Payment("a", PaymentStatus.CARD, 1500, DAY), new Payment("b", PaymentStatus.CASH, 300, DAY),
				new Payment("c", PaymentStatus.CASH, 100, DAY)));
		PaymentEdit edit = single(booking);
		edit.remove(1);
		edit.setAmountText(1, "-1");
		enter(edit, PaymentStatus.TRANSFER, "4");

		edit.applyTo(booking);

		assertEquals(List.of("CARD 1500 2026-12-14", "CASH -100 2026-12-14", "TRANSFER 400 2026-12-22"), payments(booking));
		assertEquals("a", booking.getPayments().get(0).getId());
		assertEquals("c", booking.getPayments().get(1).getId());
	}

	/** Kam nach dem Öffnen eine Zahlung dazu, bleibt sie: Übernommen werden nur die eigenen Änderungen. */
	@Test
	void applyToKeepsPaymentsAddedMeanwhile() {
		Booking booking = withPayment(1800, new Payment("a", PaymentStatus.CARD, 1000, DAY));
		PaymentEdit edit = single(booking);
		enter(edit, PaymentStatus.CASH, "3");
		Payments.add(booking, PaymentStatus.TRANSFER, 500, DAY);
		Payments.change(booking, "a", PaymentStatus.CARD, 900, DAY);

		edit.applyTo(booking);

		assertEquals(List.of("CARD 900 2026-12-14", "TRANSFER 500 2026-12-14", "CASH 300 2026-12-22"), payments(booking));
	}

	// ---- Mehrere Sitze ----

	@Test
	void bulkHeaderAndSuggestion() {
		List<Booking> seats = fourSeats();
		Payments.add(seats.get(0), PaymentStatus.CARD, 1500, DAY);
		PaymentEdit edit = edit(seats);

		assertEquals(List.of(), edit.rows(), "vorhandene Zahlungen stehen nicht in der Tabelle");
		assertEquals("bezahlt 15,00 € von 60,00 €", edit.header(Booking::getEffectivePrice));
		assertEquals(4500, edit.suggestionBulk(Booking::getEffectivePrice));

		enter(edit, PaymentStatus.CASH, "20");
		assertEquals(2500, edit.suggestionBulk(Booking::getEffectivePrice));
		enter(edit, PaymentStatus.CASH, "99");
		assertEquals(0, edit.suggestionBulk(Booking::getEffectivePrice), "nie negativ");
	}

	@Test
	void bulkSuggestionIgnoresRefunds() {
		List<Booking> seats = fourSeats();
		Payments.add(seats.get(0), PaymentStatus.CARD, 2000, DAY);
		assertEquals(4500, edit(seats).suggestionBulk(Booking::getEffectivePrice));
	}

	@Test
	void bulkPreviewText() {
		List<Booking> seats = fourSeats();
		PaymentEdit edit = edit(seats);
		assertEquals("", edit.preview(Booking::getEffectivePrice));

		enter(edit, PaymentStatus.CASH, "50");
		enter(edit, PaymentStatus.CARD, "10");
		assertEquals("A1-3 Bar 15,00 · A1-4 Bar 15,00 · A1-5 Bar 15,00 · A1-6 Bar 5,00 + Karte 10,00",
				edit.preview(Booking::getEffectivePrice));
		assertEquals(Optional.empty(), edit.applyError(Booking::getEffectivePrice));

		edit.applyBulk(seats);
		assertEquals(List.of("CASH 1500 2026-12-22"), payments(seats.get(2)));
		assertEquals(List.of("CASH 500 2026-12-22", "CARD 1000 2026-12-22"), payments(seats.get(3)));
		assertTrue(seats.stream().allMatch(Booking::isPaid));
	}

	@Test
	void bulkPreviewNamesSeatlessBookings() {
		Booking seatless = seat(2, 1500);
		seatless.setUnassigned(true);
		PaymentEdit edit = edit(List.of(seatless, seat(3, 1500)));
		enter(edit, PaymentStatus.CASH, "30");
		assertEquals("A1-3 Bar 15,00 · Ohne Platz (bisher A1-2) Bar 15,00", edit.preview(Booking::getEffectivePrice));
	}

	@Test
	void bulkRejectsMoreThanOpen() {
		PaymentEdit edit = edit(fourSeats());
		enter(edit, PaymentStatus.CASH, "50");
		enter(edit, PaymentStatus.CARD, "10,01");
		assertEquals(Optional.of("Es sind nur 60,00 € offen."), edit.applyError(Booking::getEffectivePrice));
	}

	@Test
	void bulkRejectsZeroEmptyAndNegative() {
		PaymentEdit edit = edit(fourSeats());
		enter(edit, PaymentStatus.CASH, "");
		assertEquals("INP-005", errorCode(edit, 0));
		edit.setAmountText(0, "0");
		assertEquals("INP-005", errorCode(edit, 0));
		edit.setAmountText(0, "-5");
		assertEquals("INP-006", errorCode(edit, 0), "eine Erstattung geht nur bei einem einzelnen Sitz");
		assertEquals("", edit.preview(Booking::getEffectivePrice), "wird nicht verteilt");
		assertEquals(6000, edit.suggestionBulk(Booking::getEffectivePrice), "erhöht den Vorschlag nicht");
	}

	@Test
	void bulkUsesPriceChangedInDialog() {
		List<Booking> seats = fourSeats();
		Payments.add(seats.get(0), PaymentStatus.CARD, 1500, DAY);
		PaymentEdit edit = edit(seats);
		assertEquals("bezahlt 15,00 € von 80,00 €", edit.header(booking -> 2000));
		assertEquals(6500, edit.suggestionBulk(booking -> 2000));
		enter(edit, PaymentStatus.CASH, "25");
		assertEquals("A1-3 Bar 5,00 · A1-4 Bar 20,00", edit.preview(booking -> 2000));
	}

	@Test
	void bulkAmountAboveMaxPriceAllowed() {
		List<Booking> seats = List.of(seat(1, 80_000), seat(2, 80_000));
		PaymentEdit edit = edit(seats);
		enter(edit, PaymentStatus.CASH, "1600");
		assertNull(errorCode(edit, 0));
		assertEquals(Optional.empty(), edit.applyError(Booking::getEffectivePrice));
	}
}
