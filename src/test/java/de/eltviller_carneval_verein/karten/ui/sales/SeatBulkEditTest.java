package de.eltviller_carneval_verein.karten.ui.sales;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import de.eltviller_carneval_verein.karten.model.Booking;
import de.eltviller_carneval_verein.karten.model.Event;
import de.eltviller_carneval_verein.karten.model.Payment;
import de.eltviller_carneval_verein.karten.model.PaymentStatus;
import de.eltviller_carneval_verein.karten.model.Presentation;
import de.eltviller_carneval_verein.karten.util.PaymentState;

class SeatBulkEditTest {

	private final Presentation presentation = new Event().addPresentation("Prunksitzung");
	private final TestBookings bookings = new TestBookings();

	private Booking seat(int number, String lastName, int priceCents) {
		Booking booking = bookings.booking(presentation, 1, number);
		booking.setLastName(lastName);
		booking.setPrice(priceCents);
		return booking;
	}

	// --- gemeinsamer Wert ---

	@Test
	void salesDatesHaveACommonValueOnlyWhenAllSeatsAgree() {
		Booking first = seat(1, "Meier", 1000);
		Booking second = seat(2, "Schulz", 1000);

		first.setCollectionDate(LocalDate.of(2026, 10, 2));
		second.setCollectionDate(LocalDate.of(2026, 10, 2));
		assertEquals(Optional.of(LocalDate.of(2026, 10, 2)), new SeatBulkEdit(List.of(first, second)).collectionDate().common());

		second.setCollectionDate(LocalDate.of(2026, 10, 3));
		SeatBulkEdit differing = new SeatBulkEdit(List.of(first, second));
		assertEquals(Optional.empty(), differing.collectionDate().common());
		assertFalse(differing.collectionDate().allEmpty());

		SeatBulkEdit none = new SeatBulkEdit(List.of(seat(3, "A", 0), seat(4, "B", 0)));
		assertEquals(Optional.empty(), none.reservationDate().common());
		assertTrue(none.reservationDate().allEmpty());
	}

	@Test
	void aChangedDateAppliesToEverySeat() {
		Booking first = seat(1, "Meier", 1000);
		Booking second = seat(2, "Schulz", 1000);
		SeatBulkEdit edit = new SeatBulkEdit(List.of(first, second));

		edit.collectionDate().change(LocalDate.of(2026, 11, 7));
		edit.apply(TODAY);

		assertEquals(LocalDate.of(2026, 11, 7), first.getCollectionDate());
		assertEquals(LocalDate.of(2026, 11, 7), second.getCollectionDate());
	}

	@Test
	void clearRemovesTheDateOfEverySeatAndCountsAsAChange() {
		Booking first = seat(1, "Meier", 1000);
		Booking second = seat(2, "Schulz", 1000);
		first.setReservationDate(LocalDate.of(2026, 10, 1));
		second.setReservationDate(LocalDate.of(2026, 10, 5));
		SeatBulkEdit edit = new SeatBulkEdit(List.of(first, second));
		assertFalse(edit.hasChanges());

		edit.reservationDate().clear();
		assertTrue(edit.hasChanges());
		edit.apply(TODAY);

		assertNull(first.getReservationDate());
		assertNull(second.getReservationDate());
	}

	@Test
	void aLaterInputTakesBackTheClear() {
		Booking booking = seat(1, "Meier", 1000);
		booking.setReservationDate(LocalDate.of(2026, 10, 1));
		SeatBulkEdit edit = new SeatBulkEdit(List.of(booking));

		edit.reservationDate().clear();
		edit.reservationDate().change(LocalDate.of(2026, 10, 9));
		edit.apply(TODAY);
		assertEquals(LocalDate.of(2026, 10, 9), booking.getReservationDate());

		SeatBulkEdit untouched = new SeatBulkEdit(List.of(booking));
		untouched.reservationDate().clear();
		untouched.reservationDate().change(null);
		assertFalse(untouched.hasChanges());
	}

	private static final LocalDate TODAY = LocalDate.of(2026, 10, 20);
	private static final LocalDate EARLIER = LocalDate.of(2026, 10, 3);

	// --- Zahlungen (KARV-199) ---

	/** Die Zahlungen als "Art Betrag Datum". */
	private static List<String> payments(Booking booking) {
		return booking.getPayments().stream().map(p -> p.getMethod() + " " + p.getAmount() + " " + p.getDate()).toList();
	}

	private static void enter(SeatBulkEdit edit, PaymentStatus method, String amount) {
		edit.addPayment(TODAY);
		int index = edit.payments().rows().size() - 1;
		edit.payments().setMethod(index, method);
		edit.payments().setAmountText(index, amount);
	}

	private List<Booking> fourSeats() {
		return List.of(seat(3, "Meier", 1500), seat(4, "Meier", 1500), seat(5, "Meier", 1500), seat(6, "Meier", 1500));
	}

	/** Abnahme 1: anlegen, ändern, entfernen, Erstattung. */
	@Test
	void singleSeatAddsChangesAndRemovesPayments() {
		Booking booking = seat(1, "Meier", 1800);
		SeatBulkEdit first = new SeatBulkEdit(List.of(booking));
		enter(first, PaymentStatus.CARD, "15");
		first.addPayment(TODAY);
		assertEquals("Bezahlt", first.paymentState());
		assertTrue(first.hasChanges());
		first.apply(TODAY);
		assertEquals(List.of("CARD 1500 2026-10-20", "CASH 300 2026-10-20"), payments(booking));

		SeatBulkEdit second = new SeatBulkEdit(List.of(booking));
		assertFalse(second.hasChanges());
		second.payments().remove(1);
		second.payments().setMethod(0, PaymentStatus.TRANSFER);
		second.payments().setAmountText(0, "20");
		second.payments().setDate(0, EARLIER);
		assertEquals("2,00 € zu erstatten", second.paymentState());
		enter(second, PaymentStatus.CASH, "-2");
		assertEquals("Bezahlt", second.paymentState());
		second.apply(TODAY);
		assertEquals(List.of("TRANSFER 2000 2026-10-03", "CASH -200 2026-10-20"), payments(booking));
		assertTrue(booking.isPaid());
	}

	@Test
	void applyingTwiceAddsThePaymentsOnce() {
		Booking booking = seat(1, "Meier", 1800);
		SeatBulkEdit single = new SeatBulkEdit(List.of(booking));
		single.addPayment(TODAY);
		single.apply(TODAY);
		single.apply(TODAY);
		assertEquals(List.of("CASH 1800 2026-10-20"), payments(booking));

		List<Booking> seats = fourSeats();
		SeatBulkEdit bulk = new SeatBulkEdit(seats);
		enter(bulk, PaymentStatus.CASH, "15");
		bulk.apply(TODAY);
		bulk.apply(TODAY);
		assertEquals(1, seats.stream().filter(Booking::hasPayments).count());
		assertFalse(new SeatBulkEdit(seats).hasChanges(), "der neu geöffnete Dialog beginnt leer");
	}

	@Test
	void priceAndPaymentsOfOneStepGiveTheNumbersShownBefore() {
		Booking amountless = seat(1, "Meier", 1500);
		amountless.setPayments(List.of(new Payment(Payment.V1_ID, PaymentStatus.CASH, null, EARLIER)));
		SeatBulkEdit edit = new SeatBulkEdit(List.of(amountless));
		edit.price().change(1800);
		assertEquals("Noch 3,00 € offen", edit.paymentState());
		edit.payments().setMethod(0, PaymentStatus.CARD);
		edit.addPayment(TODAY);
		assertEquals("Bezahlt", edit.paymentState());

		edit.apply(TODAY);

		assertEquals(List.of("CARD 1500 2026-10-03", "CASH 300 2026-10-20"), payments(amountless), "der bisherige Preis bleibt als Betrag");
		assertEquals("Bezahlt", PaymentState.text(amountless));
	}

	@Test
	void theStateFollowsTheNameTypedInTheDialog() {
		SeatBulkEdit edit = new SeatBulkEdit(List.of(seat(1, null, 1500)));
		assertEquals("Frei", edit.paymentState());
		edit.lastName().change("Meier");
		assertEquals("Reserviert", edit.paymentState());
		edit.price().change(0);
		assertEquals("Freikarte", edit.paymentState());
	}

	@Test
	void severalSeatsShareThePaymentsAtThePriceOfTheSameStep() {
		List<Booking> seats = fourSeats();
		seats.get(0).setPayments(List.of(new Payment(Payment.V1_ID, PaymentStatus.CARD, null, EARLIER)));
		SeatBulkEdit edit = new SeatBulkEdit(seats);
		assertEquals("bezahlt 15,00 € von 60,00 €", edit.paymentHeader());
		edit.price().change(2000);
		assertEquals("bezahlt 15,00 € von 80,00 €", edit.paymentHeader());
		edit.addPayment(TODAY);
		assertEquals(6500, edit.payments().rows().get(0).amount());
		edit.payments().setAmountText(0, "30");
		assertEquals("1-3 Bar 5,00 · 1-4 Bar 20,00 · 1-5 Bar 5,00", edit.paymentPreview());
		assertEquals(Optional.empty(), edit.paymentError());

		edit.apply(TODAY);

		assertEquals(List.of("CARD 1500 2026-10-03", "CASH 500 2026-10-20"), payments(seats.get(0)));
		assertEquals(List.of("CASH 2000 2026-10-20"), payments(seats.get(1)));
		assertEquals(List.of("CASH 500 2026-10-20"), payments(seats.get(2)));
		assertEquals(List.of(), payments(seats.get(3)));
		assertEquals("bezahlt 45,00 € von 80,00 €", new SeatBulkEdit(seats).paymentHeader());
	}

	@Test
	void rejectedPaymentsChangeNothingAtAll() {
		List<Booking> seats = fourSeats();
		SeatBulkEdit tooMuch = new SeatBulkEdit(seats);
		tooMuch.lastName().change("Schulz");
		tooMuch.price().change(1000);
		enter(tooMuch, PaymentStatus.CASH, "40,01");
		assertEquals(Optional.of("Es sind nur 40,00 € offen."), tooMuch.paymentError());
		assertThrows(IllegalStateException.class, () -> tooMuch.apply(TODAY));

		SeatBulkEdit unreadable = new SeatBulkEdit(List.of(seats.get(0)));
		unreadable.lastName().change("Schulz");
		enter(unreadable, PaymentStatus.CASH, "15");
		enter(unreadable, PaymentStatus.CASH, "abc");
		assertThrows(IllegalStateException.class, () -> unreadable.apply(TODAY));

		for (Booking seat : seats) {
			assertEquals("Meier", seat.getLastName());
			assertEquals(1500, seat.getEffectivePrice());
			assertEquals(List.of(), payments(seat));
		}
	}

	/** Die Rückfrage zum gelöschten Namen nennt auch Zahlungen, die erst dieser Dialog einträgt. */
	@Test
	void nameRemovalShowsThePaymentsOfTheDialog() {
		List<Booking> seats = fourSeats();
		SeatBulkEdit edit = new SeatBulkEdit(seats);
		edit.lastName().change("");
		assertTrue(edit.nameRemovalsLeavingData().isEmpty());
		enter(edit, PaymentStatus.CASH, "20");

		assertEquals(seats.subList(0, 2), List.copyOf(edit.nameRemovalsLeavingData().keySet()));
		assertEquals(2000, edit.nameRemovalsLeavingData().values().stream().mapToInt(Booking::getPaidCents).sum());
		assertTrue(seats.stream().noneMatch(Booking::hasPayments), "nur gefragt, nichts übernommen");
	}

	/** Eine Buchung auf Platz A1-3 mit Standardpreis; die Kennung entscheidet bei gleichem Platz die Reihenfolge. */
	private Booking sameSeat(Presentation evening, int standardPrice, String id) {
		evening.setPrice(standardPrice);
		Booking booking = bookings.booking(evening, "A", 1, 3);
		booking.setId(id);
		return booking;
	}

	/**
	 * Derselbe Platz an zwei Abenden: Die Reihenfolge steht beim Öffnen fest. Reste einer freien Buchung werden beim
	 * Übernehmen verworfen, sie bekommt dabei eine neue Kennung. "!1" und "!2" liegen vor jeder neuen Kennung; eine beim
	 * Übernehmen neu gebildete Reihenfolge fiele also immer auf.
	 */
	@Test
	void sameSeatOnTwoEveningsIsPaidAsThePreviewSaid() {
		for (boolean leftoverFirst : new boolean[] { true, false }) {
			Event event = new Event();
			Booking friday = sameSeat(event.addPresentation("Freitag"), 2000, "!1");
			Booking saturday = sameSeat(event.addPresentation("Samstag"), 1500, "!2");
			(leftoverFirst ? friday : saturday).setComment("alter Kommentar");
			SeatBulkEdit edit = new SeatBulkEdit(List.of(saturday, friday));
			enter(edit, PaymentStatus.CASH, "25");
			assertEquals("Freitag, A1-3 Bar 20,00 · Samstag, A1-3 Bar 5,00", edit.paymentPreview());

			edit.apply(TODAY);

			assertEquals(List.of("CASH 2000 2026-10-20"), payments(friday), "Reste am Freitag: " + leftoverFirst);
			assertEquals(List.of("CASH 500 2026-10-20"), payments(saturday), "Reste am Freitag: " + leftoverFirst);
		}
	}

	/** Dasselbe mit zufälligen Kennungen, wie sie wirklich entstehen. */
	@Test
	void sameSeatOnTwoEveningsWithRandomIds() {
		for (int run = 0; run < 200; run++) {
			Event event = new Event();
			Booking friday = sameSeat(event.addPresentation("Freitag"), 2000, null);
			Booking saturday = sameSeat(event.addPresentation("Samstag"), 1500, null);
			friday.setComment("alter Kommentar");
			SeatBulkEdit edit = new SeatBulkEdit(List.of(friday, saturday));
			enter(edit, PaymentStatus.CASH, "20");
			String expected = edit.paymentPreview().startsWith("Freitag") ? "2000/0" : "500/1500";

			edit.apply(TODAY);

			assertEquals(expected, friday.getPaidCents() + "/" + saturday.getPaidCents(), "Lauf " + run);
		}
	}

	@Test
	void previewOfSeveralEveningsNamesThemForSeatlessBookingsToo() {
		Event event = new Event();
		Booking friday = sameSeat(event.addPresentation("Freitag"), 2000, "a");
		Booking saturday = sameSeat(event.addPresentation("Samstag"), 1500, "b");
		friday.setUnassigned(true);
		SeatBulkEdit both = new SeatBulkEdit(List.of(friday, saturday));
		enter(both, PaymentStatus.CASH, "35");
		assertEquals("Freitag, Ohne Platz (bisher A1-3) Bar 20,00 · Samstag, A1-3 Bar 15,00", both.paymentPreview());

		SeatBulkEdit onlySaturday = new SeatBulkEdit(List.of(saturday, bookings.booking(saturday.getParent(), "A", 1, 4)));
		enter(onlySaturday, PaymentStatus.CASH, "30");
		assertEquals("A1-3 Bar 15,00 · A1-4 Bar 15,00", onlySaturday.paymentPreview(), "eine Vorstellung: ohne ihren Namen");
	}

	/** Eine Buchung zum Standardpreis 15 €; mit {@code setPrice} kommt danach der Preis eines anderen Rechners an. */
	private Booking standardSeat(int number, String lastName) {
		presentation.setPrice(1500);
		Booking booking = bookings.booking(presentation, 1, number);
		booking.setLastName(lastName);
		return booking;
	}

	private Booking standardSeatWithAmountlessPayment() {
		Booking booking = standardSeat(1, "Meier");
		booking.setPayments(List.of(new Payment(Payment.V1_ID, PaymentStatus.CASH, null, EARLIER)));
		return booking;
	}

	@Test
	void amountlessPaymentKeepsThePriceShownWhenBothPricesChange() {
		for (int typed : new int[] { 1800, 2000 }) { // 20 € ist inzwischen der Standardpreis
			Booking booking = standardSeatWithAmountlessPayment();
			SeatBulkEdit edit = new SeatBulkEdit(List.of(booking));
			presentation.setPrice(2000);
			edit.price().change(typed);
			String shown = edit.paymentState();
			assertEquals(typed == 1800 ? "Noch 3,00 € offen" : "Noch 5,00 € offen", shown);

			edit.apply(TODAY);

			assertEquals(List.of("CASH 1500 2026-10-03"), payments(booking));
			assertEquals(typed, booking.getEffectivePrice());
			assertEquals(shown, PaymentState.text(booking));
		}
	}

	/** Wer den Preis nicht anfasst, verkauft zu dem, den der Dialog zeigt, wie {@link Presentation#changePrice}. */
	@Test
	void untouchedPriceStaysAsShownWhenTheStandardPriceChanges() {
		Booking amountless = standardSeatWithAmountlessPayment();
		SeatBulkEdit first = new SeatBulkEdit(List.of(amountless));
		String shown = first.paymentState();
		presentation.setPrice(2000);
		assertEquals("Bezahlt", shown);
		assertEquals(shown, first.paymentState(), "auch nach dem nächsten Tippen");
		first.payments().setMethod(0, PaymentStatus.CARD);
		first.apply(TODAY);
		assertEquals(List.of("CARD null 2026-10-03"), payments(amountless));
		assertEquals(1500, amountless.getEffectivePrice());
		assertEquals(shown, PaymentState.text(amountless));

		Booking open = standardSeat(2, "Schulz");
		SeatBulkEdit second = new SeatBulkEdit(List.of(open));
		presentation.setPrice(2000);
		second.addPayment(TODAY);
		assertEquals("Bezahlt", second.paymentState());
		second.apply(TODAY);
		assertEquals(List.of("CASH 1500 2026-10-20"), payments(open));
		assertEquals("Bezahlt", PaymentState.text(open));
	}

	@Test
	void severalSeatsKeepTheShownNumbersWhenTheStandardPriceChanges() {
		for (Integer typed : new Integer[] { null, 1800 }) {
			Booking amountless = standardSeatWithAmountlessPayment();
			Booking open = standardSeat(2, "Schulz");
			Booking empty = standardSeat(3, null);
			SeatBulkEdit edit = new SeatBulkEdit(List.of(amountless, open, empty));
			presentation.setPrice(2000);
			edit.price().change(typed);
			assertEquals(typed == null ? "bezahlt 15,00 € von 45,00 €" : "bezahlt 15,00 € von 54,00 €", edit.paymentHeader());
			assertEquals(typed == null ? 4500 : 5400, edit.totalCents());
			enter(edit, PaymentStatus.CASH, "10");
			assertEquals(typed == null ? "1-2 Bar 10,00" : "1-1 Bar 3,00 · 1-2 Bar 7,00", edit.paymentPreview());

			edit.apply(TODAY);

			assertEquals(1000, open.getPaidCents() + amountless.getPaidCents() - 1500);
			assertEquals(typed == null ? 1000 : 700, open.getPaidCents());
			assertEquals(typed == null ? 1500 : 1800, open.getEffectivePrice());
			assertEquals(typed == null ? 2000 : 1800, empty.getEffectivePrice(), "ein leerer Sitz folgt dem Standardpreis");
			assertNull(typed == null ? empty.getPrice() : null);
		}
	}

	/** Ein Einzelpreis, der inzwischen in der Kartentabelle geändert wurde, wird nicht zurückgesetzt. */
	@Test
	void singlePriceChangedMeanwhileIsKept() {
		Booking booking = standardSeat(1, "Meier");
		SeatBulkEdit edit = new SeatBulkEdit(List.of(booking));
		booking.setPrice(1700);
		edit.firstName().change("Anna");
		edit.apply(TODAY);
		assertEquals(1700, booking.getEffectivePrice());
	}

	@Test
	void commonValueIsPresentWhenAllSeatsAgree() {
		SeatBulkEdit edit = new SeatBulkEdit(List.of(seat(1, "Meier", 1000), seat(2, "Meier", 1000)));

		assertEquals(Optional.of("Meier"), edit.lastName().common());
		assertEquals(Optional.of(1000), edit.price().common());
	}

	@Test
	void commonValueIsEmptyWhenSeatsDiffer() {
		SeatBulkEdit edit = new SeatBulkEdit(List.of(seat(1, "Meier", 1000), seat(2, "Schulz", 1500)));

		assertEquals(Optional.empty(), edit.lastName().common());
		assertEquals(Optional.empty(), edit.price().common());
	}

	@Test
	void missingAndEmptyTextCountAsTheSameValue() {
		SeatBulkEdit edit = new SeatBulkEdit(List.of(seat(1, null, 0), seat(2, "", 0)));

		assertEquals(Optional.of(""), edit.lastName().common());
	}

	@Test
	void commonPriceIsTheEffectivePrice() {
		presentation.setPrice(2500);
		Booking standard = bookings.booking(presentation, 1, 1);
		Booking sameAsStandard = seat(2, "Meier", 2500);

		assertEquals(Optional.of(2500), new SeatBulkEdit(List.of(standard, sameAsStandard)).price().common());
	}

	// --- Änderungen übernehmen ---

	@Test
	void appliesAChangedFieldToEverySeat() {
		Booking first = seat(1, "Meier", 1000);
		Booking second = seat(2, "Schulz", 1500);
		SeatBulkEdit edit = new SeatBulkEdit(List.of(first, second));

		edit.lastName().change("Müller");
		edit.apply();

		assertEquals("Müller", first.getLastName());
		assertEquals("Müller", second.getLastName());
	}

	@Test
	void leavesUntouchedFieldsOfEachSeatAlone() {
		Booking first = seat(1, "Meier", 1000);
		Booking second = seat(2, "Schulz", 1500);
		SeatBulkEdit edit = new SeatBulkEdit(List.of(first, second));

		edit.collected().change(true);
		edit.apply();

		assertTrue(first.isCollected());
		assertTrue(second.isCollected());
		assertEquals("Meier", first.getLastName());
		assertEquals("Schulz", second.getLastName());
		assertEquals(1000, first.getEffectivePrice());
		assertEquals(1500, second.getEffectivePrice());
	}

	@Test
	void aDeviatingSinglePriceSurvivesEditingOtherFieldsOfSeveralBookings() {
		presentation.setPrice(2500);
		Booking deviating = bookings.booking(presentation, 1, 1);
		deviating.setPrice(1800);
		Booking standard = bookings.booking(presentation, 1, 2);
		SeatBulkEdit edit = new SeatBulkEdit(List.of(deviating, standard));

		edit.lastName().change("Meier");
		enter(edit, PaymentStatus.CASH, "43");
		edit.apply();

		assertEquals(Integer.valueOf(1800), deviating.getPrice());
		assertNull(standard.getPrice());
		assertEquals(2500, standard.getEffectivePrice());
	}

	@Test
	void settingTheStandardPriceStoresNoSinglePrice() {
		presentation.setPrice(2500);
		Booking first = seat(1, "Meier", 1800);
		Booking second = seat(2, "Schulz", 2000);
		SeatBulkEdit edit = new SeatBulkEdit(List.of(first, second));

		edit.price().change(2500);
		edit.apply();

		assertNull(first.getPrice());
		assertNull(second.getPrice());
		assertEquals(2500, first.getEffectivePrice());
	}

	@Test
	void settingAnotherPriceStoresItAsSinglePrice() {
		presentation.setPrice(2500);
		Booking first = bookings.booking(presentation, 1, 1);
		Booking second = bookings.booking(presentation, 1, 2);
		SeatBulkEdit edit = new SeatBulkEdit(List.of(first, second));

		edit.price().change(1200);
		edit.apply();

		assertEquals(Integer.valueOf(1200), first.getPrice());
		assertEquals(Integer.valueOf(1200), second.getPrice());
	}

	@Test
	void anEmptyTextFieldOverDifferingValuesChangesNothing() {
		Booking first = seat(1, "Meier", 1000);
		Booking second = seat(2, "Schulz", 1500);
		SeatBulkEdit edit = new SeatBulkEdit(List.of(first, second));

		edit.lastName().change("");
		edit.apply();

		assertEquals("Meier", first.getLastName());
		assertEquals("Schulz", second.getLastName());
		assertFalse(edit.hasChanges());
	}

	@Test
	void clearingAFieldAllSeatsShareDoesChangeIt() {
		Booking first = seat(1, "Meier", 1000);
		Booking second = seat(2, "Meier", 1000);
		SeatBulkEdit edit = new SeatBulkEdit(List.of(first, second));

		edit.lastName().change("");
		edit.apply();

		assertEquals("", first.getLastName());
		assertEquals("", second.getLastName());
	}

	@Test
	void changingBackToTheCommonValueIsNoChange() {
		SeatBulkEdit edit = new SeatBulkEdit(List.of(seat(1, "Meier", 1000), seat(2, "Meier", 1000)));

		edit.lastName().change("Müller");
		assertTrue(edit.hasChanges());
		edit.lastName().change("Meier");

		assertFalse(edit.hasChanges());
	}

	@Test
	void nullMeansNoInputAndWithdrawsEarlierInput() {
		Booking first = seat(1, "Meier", 1000);
		Booking second = seat(2, "Schulz", 1500);
		SeatBulkEdit edit = new SeatBulkEdit(List.of(first, second));

		edit.price().change(2000);
		edit.price().change(null);
		edit.apply();

		assertFalse(edit.hasChanges());
		assertEquals(1000, first.getEffectivePrice());
		assertEquals(1500, second.getEffectivePrice());
	}

	@Test
	void appliesCheckboxAndComment() {
		Booking first = seat(1, "Meier", 1000);
		Booking second = seat(2, "Schulz", 1500);
		SeatBulkEdit edit = new SeatBulkEdit(List.of(first, second));

		edit.collected().change(true);
		edit.firstName().change("Anna");
		edit.comment().change("Familie");
		edit.apply();

		assertTrue(first.isCollected() && second.isCollected());
		assertEquals("Anna", first.getFirstName());
		assertEquals("Familie", second.getComment());
	}

	@Test
	void unknownCheckboxStateIsNotApplied() {
		Booking first = seat(1, "Meier", 1000);
		first.setCollected(true);
		Booking second = seat(2, "Schulz", 1500);
		SeatBulkEdit edit = new SeatBulkEdit(List.of(first, second));

		assertEquals(Optional.empty(), edit.collected().common());
		edit.collected().change(null);
		edit.apply();

		assertTrue(first.isCollected());
		assertFalse(second.isCollected());
	}

	// --- Gesamtpreis ---

	@Test
	void totalIsTheSumOfTheSeatPricesWithoutInput() {
		SeatBulkEdit edit = new SeatBulkEdit(List.of(seat(1, "A", 1000), seat(2, "B", 1550), seat(3, "C", 0)));

		assertEquals(2550, edit.totalCents());
	}

	@Test
	void totalCountsTheStandardPriceForBookingsWithoutSinglePrice() {
		presentation.setPrice(2500);
		SeatBulkEdit edit = new SeatBulkEdit(List.of(bookings.booking(presentation, 1, 1), seat(2, "B", 1000)));

		assertEquals(3500, edit.totalCents());
	}

	@Test
	void totalIsSeatCountTimesTheEnteredPrice() {
		SeatBulkEdit edit = new SeatBulkEdit(List.of(seat(1, "A", 1000), seat(2, "B", 1550), seat(3, "C", 0)));

		edit.price().change(1200);

		assertEquals(3600, edit.totalCents());
	}

	@Test
	void totalFollowsTheSeatPricesAgainWhenTheInputIsWithdrawn() {
		SeatBulkEdit edit = new SeatBulkEdit(List.of(seat(1, "A", 1000), seat(2, "B", 1550)));

		edit.price().change(1200);
		edit.price().change(null);

		assertEquals(2550, edit.totalCents());
	}

	@Test
	void totalDoesNotOverflowForManySeats() {
		Booking[] seats = new Booking[3];
		for (int index = 0; index < seats.length; index++) {
			seats[index] = seat(index + 1, "X", Integer.MAX_VALUE);
		}

		assertEquals(3L * Integer.MAX_VALUE, new SeatBulkEdit(List.of(seats)).totalCents());
	}

	@Test
	void seatsAreExposedUnchanged() {
		Booking only = seat(1, "Meier", 1000);

		assertEquals(List.of(only), new SeatBulkEdit(List.of(only)).bookings());
	}

	// --- Reste einer freien Buchung (KARV-121) ---

	private Booking leftovers(int number, String comment) {
		Booking booking = seat(number, null, 1800);
		booking.setComment(comment);
		booking.setFirstName("Anna");
		return booking;
	}

	@Test
	void aSeatWithLeftoversLooksEmptyInTheDialog() {
		Booking leftover = leftovers(1, "storniert");
		Booking empty = seat(2, null, 1800);
		SeatBulkEdit edit = new SeatBulkEdit(List.of(leftover, empty));

		assertEquals(Optional.of(""), edit.comment().common(), "kein \"verschieden\" durch den alten Kommentar");
		assertEquals(Optional.of(""), edit.firstName().common());
		assertEquals(Optional.of(1800), edit.price().common(), "der Einzelpreis bleibt sichtbar");
	}

	@Test
	void applyDiscardsTheLeftoversAndKeepsThePrice() {
		Booking leftover = leftovers(1, "storniert");
		String idBefore = leftover.getId();
		SeatBulkEdit edit = new SeatBulkEdit(List.of(leftover));

		edit.lastName().change("Meier");
		edit.apply(TODAY);

		assertEquals("Meier", leftover.getLastName());
		assertNull(leftover.getComment());
		assertNull(leftover.getFirstName());
		assertEquals(Integer.valueOf(1800), leftover.getPrice());
		assertEquals(TODAY, leftover.getReservationDate());
		assertFalse(idBefore.equals(leftover.getId()), "eine neue Buchung");
	}

	@Test
	void aBookingWithoutPlaceKeepsItsDataAndStaysWithoutPlace() {
		Booking unassigned = leftovers(1, "nach Bestuhlungswechsel");
		unassigned.setUnassigned(true);
		SeatBulkEdit edit = new SeatBulkEdit(List.of(unassigned));
		assertEquals(Optional.of("nach Bestuhlungswechsel"), edit.comment().common());

		edit.lastName().change("Meier");
		edit.apply(TODAY);

		assertEquals("nach Bestuhlungswechsel", unassigned.getComment());
		assertTrue(unassigned.isUnassigned());
	}

	@Test
	void withoutApplyTheLeftoversStay() {
		Booking leftover = leftovers(1, "storniert");
		SeatBulkEdit edit = new SeatBulkEdit(List.of(leftover));

		edit.lastName().change("Meier");

		assertEquals("storniert", leftover.getComment());
		assertNull(leftover.getLastName());
	}

	@Test
	void nameRemovalsLeavingDataAreTheBookingsThatLoseTheirNameButKeepOtherData() {
		Booking withComment = seat(1, "Meier", 1000);
		withComment.setComment("Fensterplatz");
		Booking nameOnly = seat(2, "Schulz", 1000);
		Booking paid = seat(3, "Becker", 1000);
		paid.setPayments(List.of(new Payment("a", PaymentStatus.CASH, 1000, EARLIER)));
		SeatBulkEdit edit = new SeatBulkEdit(List.of(withComment, nameOnly, paid));

		edit.lastName().clear();

		assertEquals(List.of(withComment, paid), List.copyOf(edit.nameRemovalsLeavingData().keySet()));
		assertEquals(null, edit.nameRemovalsLeavingData().get(withComment).getLastName(), "der Stand danach");
		assertEquals("Fensterplatz", edit.nameRemovalsLeavingData().get(withComment).getComment());
		assertEquals("Meier", withComment.getLastName(), "nur gefragt, nichts übernommen");
	}

	@Test
	void noNameRemovalWhenTheOtherDataIsClearedToo() {
		Booking withComment = seat(1, "Meier", 1000);
		withComment.setComment("Fensterplatz");
		SeatBulkEdit edit = new SeatBulkEdit(List.of(withComment));

		edit.lastName().change("");
		assertEquals(List.of(withComment), List.copyOf(edit.nameRemovalsLeavingData().keySet()), "das geleerte Namensfeld");

		edit.comment().change("");
		assertTrue(edit.nameRemovalsLeavingData().isEmpty(), "auch der Kommentar geleert: nichts bleibt");

		SeatBulkEdit renamed = new SeatBulkEdit(List.of(withComment));
		renamed.lastName().change("Schulz");
		assertTrue(renamed.nameRemovalsLeavingData().isEmpty());
	}
}
