package de.eltviller_carneval_verein.karten.ui.sales;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import de.eltviller_carneval_verein.karten.model.Booking;
import de.eltviller_carneval_verein.karten.model.Event;
import de.eltviller_carneval_verein.karten.model.Payment;
import de.eltviller_carneval_verein.karten.model.PaymentStatus;
import de.eltviller_carneval_verein.karten.model.Payments;
import de.eltviller_carneval_verein.karten.model.Presentation;
import de.eltviller_carneval_verein.karten.ui.input.InputIssue;
import de.eltviller_carneval_verein.karten.ui.sales.PaymentCell.Outcome;
import de.eltviller_carneval_verein.karten.ui.sales.PaymentCell.Removal;
import de.eltviller_carneval_verein.karten.ui.sales.PaymentCell.Removal.Result;
import de.eltviller_carneval_verein.karten.util.PaymentState;

/** Die Zellen "Zahlungsart", "Bezahlt (€)" und "Bezahlt am" der Buchungstabellen (KARV-199, Abnahme 4). */
class PaymentCellTest {

	private static final LocalDate DAY = LocalDate.of(2026, 12, 14);
	private static final LocalDate TODAY = LocalDate.of(2026, 12, 22);

	private final Presentation presentation = new Event().addPresentation("Freitag");

	private Booking booking(int price) {
		Booking booking = presentation.addBooking();
		booking.setTableNumber(3);
		booking.setSeatNumber(2);
		booking.setLastName("Müller");
		booking.setPrice(price);
		return booking;
	}

	private Booking paid(int price, PaymentStatus method, int amount) {
		Booking booking = booking(price);
		Payments.add(booking, method, amount, DAY);
		return booking;
	}

	/** Karte 15 € und Bar 3 € bei Preis 18 €. */
	private Booking split() {
		Booking booking = paid(1800, PaymentStatus.CARD, 1500);
		Payments.add(booking, PaymentStatus.CASH, 300, DAY);
		return booking;
	}

	/** Die Zahlungen als "Art Betrag Datum". */
	private static List<String> payments(Booking booking) {
		return booking.getPayments().stream().map(p -> p.getMethod() + " " + p.getAmount() + " " + p.getDate()).toList();
	}

	// ---- Zahlungsart ----

	@Test
	void cashOnUnpaidPaysRest() {
		Booking booking = booking(1500);
		assertEquals(Outcome.CHANGED, PaymentCell.apply(booking, PaymentStatus.CASH, TODAY));
		assertEquals(List.of("CASH 1500 2026-12-22"), payments(booking));
		assertTrue(booking.isPaid());
	}

	@Test
	void nothingToPayOnFreeTicket() {
		Booking freeTicket = booking(0);
		assertEquals(Outcome.NOTHING_TO_PAY, PaymentCell.apply(freeTicket, PaymentStatus.CASH, TODAY));
		assertFalse(freeTicket.hasPayments());

		Booking freeSeat = booking(0);
		freeSeat.setLastName(null);
		assertEquals(Outcome.NOTHING_TO_PAY, PaymentCell.apply(freeSeat, PaymentStatus.CARD, TODAY));
		assertFalse(freeSeat.hasPayments());
	}

	@Test
	void changesMethodWhenNothingOpen() {
		Booking booking = paid(1500, PaymentStatus.CASH, 1500);
		String id = booking.getPayments().get(0).getId();
		assertEquals(Outcome.CHANGED, PaymentCell.apply(booking, PaymentStatus.CARD, TODAY));
		assertEquals(List.of("CARD 1500 2026-12-14"), payments(booking), "Betrag und Datum bleiben");
		assertEquals(id, booking.getPayments().get(0).getId(), "dieselbe Zahlung");
	}

	@Test
	void changingTheMethodKeepsAnAmountlessPaymentAmountless() {
		Booking booking = booking(1500);
		booking.setPayments(List.of(new Payment(Payment.V1_ID, PaymentStatus.CASH, null, DAY)));
		assertEquals(Outcome.CHANGED, PaymentCell.apply(booking, PaymentStatus.CARD, TODAY));
		assertEquals(List.of("CARD null 2026-12-14"), payments(booking));
	}

	@Test
	void addsRestWhenOpen() {
		Booking booking = paid(1800, PaymentStatus.CARD, 1500);
		assertEquals(Outcome.CHANGED, PaymentCell.apply(booking, PaymentStatus.CASH, TODAY));
		assertEquals(List.of("CARD 1500 2026-12-14", "CASH 300 2026-12-22"), payments(booking));
	}

	@Test
	void sameMethodWithOpenRestIsUnchanged() {
		Booking booking = paid(1800, PaymentStatus.CARD, 1500);
		assertEquals(Outcome.UNCHANGED, PaymentCell.apply(booking, PaymentStatus.CARD, TODAY));
		assertEquals(List.of("CARD 1500 2026-12-14"), payments(booking));
	}

	@Test
	void onlyNoneWhenSeveralOrRefund() {
		List<PaymentStatus> all = Arrays.asList(PaymentStatus.values());
		assertEquals(all, PaymentCell.choices(booking(1500)));
		assertEquals(all, PaymentCell.choices(paid(1500, PaymentStatus.CASH, 1500)));
		assertEquals(all, PaymentCell.choices(paid(1800, PaymentStatus.CASH, 1500)));
		assertNull(PaymentCell.tooltip(booking(1500)));

		for (Booking restricted : List.of(split(), paid(1500, PaymentStatus.CASH, 1800))) {
			assertEquals(List.of(PaymentStatus.NONE), PaymentCell.choices(restricted));
			assertEquals(List.of("Offen"), PaymentCell.choiceTexts(restricted));
			assertEquals("Arten in den Sitzdetails ändern", PaymentCell.tooltip(restricted));
		}
	}

	@Test
	void aMethodThatIsNotOfferedChangesNothing() {
		for (Booking restricted : List.of(split(), paid(1500, PaymentStatus.CASH, 1800))) {
			List<String> before = payments(restricted);
			assertEquals(Outcome.UNCHANGED, PaymentCell.apply(restricted, PaymentStatus.TRANSFER, TODAY));
			assertEquals(before, payments(restricted));
		}
	}

	@Test
	void noneOnOnePaymentRemoves() {
		Booking booking = paid(1500, PaymentStatus.CASH, 1500);
		assertEquals(Outcome.CHANGED, PaymentCell.apply(booking, PaymentStatus.NONE, TODAY));
		assertFalse(booking.hasPayments());
		assertEquals(Outcome.UNCHANGED, PaymentCell.apply(booking, PaymentStatus.NONE, TODAY), "ohne Zahlung nichts zu entfernen");
	}

	@Test
	void noneOnSeveralAsksFirst() {
		Booking booking = split();
		assertEquals(Outcome.CONFIRM_REMOVAL, PaymentCell.apply(booking, PaymentStatus.NONE, TODAY));
		assertEquals(2, booking.getPayments().size(), "bis zur Antwort bleibt alles");
		assertEquals("Alle 2 Zahlungen von Freitag, Tisch 3, Sitz 2 entfernen?", PaymentCell.removalQuestion(booking));
	}

	/** Enter ohne Auswahl übernimmt den angezeigten Text der Zelle; er steht nicht immer in der Auswahl. */
	@Test
	void theShownTextItselfChangesNothing() {
		for (Booking booking : List.of(booking(1500), booking(0), split(), paid(1800, PaymentStatus.CARD, 1500))) {
			List<String> before = payments(booking);
			String shown = PaymentState.methodsText(booking);
			assertEquals(Outcome.UNCHANGED, PaymentCell.apply(booking, shown, TODAY), shown);
			assertEquals(before, payments(booking));
		}
	}

	@Test
	void aChosenTextStandsForItsMethod() {
		Booking booking = booking(1500);
		assertEquals(Outcome.CHANGED, PaymentCell.apply(booking, "Überweisung", TODAY));
		assertEquals(List.of("TRANSFER 1500 2026-12-22"), payments(booking));
		assertEquals(Outcome.CHANGED, PaymentCell.apply(booking, "Offen", TODAY));
		assertFalse(booking.hasPayments());
	}

	// ---- Rückfrage vor dem Entfernen ----

	@Test
	void confirmedRemovalRemovesAll() {
		Booking booking = split();
		List<String> asked = new ArrayList<>();
		Result result = Removal.of(booking).run(shown -> shown == booking, asked::add);
		assertEquals(Result.REMOVED, result);
		assertFalse(booking.hasPayments());
		assertEquals(List.of("Alle 2 Zahlungen von Freitag, Tisch 3, Sitz 2 entfernen?"), asked);
	}

	@Test
	void cancelledRemovalKeepsAll() {
		Booking booking = split();
		assertEquals(Result.CANCELLED, Removal.of(booking).run(shown -> true, question -> false));
		assertEquals(2, booking.getPayments().size());
	}

	@Test
	void aPaymentArrivingDuringTheQuestionIsNotRemoved() {
		Booking booking = split();
		Result result = Removal.of(booking).run(shown -> true, question -> {
			Payments.add(booking, PaymentStatus.CASH, -300, TODAY); // eingearbeitete Änderung eines anderen Rechners
			return true;
		});
		assertEquals(Result.STALE, result);
		assertEquals(3, booking.getPayments().size());
	}

	@Test
	void theSeatResoldDuringTheQuestionKeepsItsPayments() {
		Booking booking = split();
		Result result = Removal.of(booking).run(shown -> true, question -> {
			booking.setId("neu-verkauft"); // dasselbe Objekt trägt nach dem Einarbeiten eine andere Buchung
			return true;
		});
		assertEquals(Result.STALE, result);
		assertEquals(2, booking.getPayments().size());
	}

	@Test
	void aBookingReplacedDuringTheQuestionIsNotTouched() {
		Booking booking = split();
		boolean[] shown = { true };
		Result result = Removal.of(booking).run(b -> shown[0], question -> {
			shown[0] = false;
			return true;
		});
		assertEquals(Result.STALE, result);
		assertEquals(2, booking.getPayments().size());
	}

	/** Zwischen dem Übernehmen der Zelle und der Rückfrage liegt ein Lauf des FX-Threads. */
	@Test
	void aBookingChangedBeforeTheQuestionIsNotAskedAbout() {
		Booking booking = split();
		Removal removal = Removal.of(booking);
		Payments.remove(booking, booking.getPayments().get(0).getId());
		assertEquals(Result.STALE, removal.run(shown -> true, question -> {
			throw new AssertionError("keine Rückfrage zu einem veralteten Stand");
		}));
		assertEquals(1, booking.getPayments().size());
	}

	/** Ob eine Ansicht das Objekt noch zeigt, entscheidet die Identität: Ein neu zusammengesetztes Event trägt gleiche, aber andere Objekte. */
	@Test
	void containsAsksForTheSameObject() {
		Booking booking = booking(1500);
		assertTrue(Removal.contains(List.of(new Event().addPresentation("Samstag"), presentation), booking));

		Presentation replaced = new Event().addPresentation("Freitag");
		Booking copy = booking.copy();
		replaced.setBookings(new ArrayList<>(List.of(copy)));
		assertFalse(Removal.contains(List.of(replaced), booking));
		replaced.setBookings(null);
		assertFalse(Removal.contains(List.of(replaced), booking));
	}

	// ---- Betrag und Datum ----

	@Test
	void amountAndDateNeedExactlyOnePayment() {
		assertFalse(PaymentCell.hasOnePayment(booking(1500)));
		assertFalse(PaymentCell.hasOnePayment(booking(0)), "eine Freikarte ist bezahlt, hat aber keinen Betrag");
		assertTrue(PaymentCell.hasOnePayment(paid(1800, PaymentStatus.CARD, 1500)), "auch teilweise bezahlt");
		assertFalse(PaymentCell.hasOnePayment(split()));
	}

	@Test
	void changesTheAmountOfTheOnlyPayment() {
		Booking booking = paid(1800, PaymentStatus.CARD, 1500);
		assertTrue(PaymentCell.changeAmount(booking, 18.0));
		assertEquals(List.of("CARD 1800 2026-12-14"), payments(booking));
		assertTrue(PaymentCell.changeAmount(booking, -3.0), "eine Erstattung ist erlaubt");
		assertEquals(List.of("CARD -300 2026-12-14"), payments(booking));
	}

	@Test
	void changesTheDateOfTheOnlyPayment() {
		Booking booking = booking(1500);
		booking.setPayments(List.of(new Payment(Payment.V1_ID, PaymentStatus.CASH, null, DAY)));
		assertTrue(PaymentCell.changeDate(booking, TODAY));
		assertEquals(List.of("CASH null 2026-12-22"), payments(booking), "ohne Betrag bleibt sie ohne Betrag");
		assertTrue(PaymentCell.changeDate(booking, null));
		assertEquals(List.of("CASH null null"), payments(booking));
	}

	@Test
	void zeroOrEmptyAmountIsRejected() {
		for (Double zero : Arrays.asList(null, 0.0, -0.0, 0.004)) {
			Booking booking = paid(1500, PaymentStatus.CASH, 1500);
			assertEquals(InputIssue.ZERO_AMOUNT, PaymentCell.amountIssue(zero));
			assertFalse(PaymentCell.changeAmount(booking, zero));
			assertEquals(List.of("CASH 1500 2026-12-14"), payments(booking));
		}
		assertNull(PaymentCell.amountIssue(15.0));
		assertNull(PaymentCell.amountIssue(-3.0));
	}

	@Test
	void amountAndDateOfSeveralPaymentsStay() {
		Booking booking = split();
		List<String> before = payments(booking);
		assertFalse(PaymentCell.changeAmount(booking, 20.0));
		assertFalse(PaymentCell.changeDate(booking, TODAY));
		assertEquals(before, payments(booking));
	}
}
