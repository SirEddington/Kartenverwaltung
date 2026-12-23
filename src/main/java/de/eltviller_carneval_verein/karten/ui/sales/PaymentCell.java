package de.eltviller_carneval_verein.karten.ui.sales;

import java.time.LocalDate;
import java.util.List;
import java.util.function.Predicate;

import de.eltviller_carneval_verein.karten.model.Booking;
import de.eltviller_carneval_verein.karten.model.Payment;
import de.eltviller_carneval_verein.karten.model.PaymentStatus;
import de.eltviller_carneval_verein.karten.model.Payments;
import de.eltviller_carneval_verein.karten.model.Presentation;
import de.eltviller_carneval_verein.karten.ui.input.InputIssue;
import de.eltviller_carneval_verein.karten.util.MoneyFormat;
import de.eltviller_carneval_verein.karten.validation.EntityLabels;

/**
 * Was die Zellen "Zahlungsart", "Bezahlt (€)" und "Bezahlt am" der beiden Buchungstabellen (Kartentabelle, Event-Editor)
 * mit den Zahlungen einer Buchung tun (KARV-199); ohne JavaFX. Mehrere Zahlungen lassen sich in der Tabelle nur gemeinsam
 * entfernen, bearbeitet werden sie in den Sitzdetails.
 */
public final class PaymentCell {

	/** Hinweis, wenn eine Art gewählt wird und nichts offen ist (Freikarte, freier Sitz zu 0 €). */
	public static final String NOTHING_TO_PAY = "Nichts zu bezahlen";
	/** Tooltip der Zelle "Zahlungsart", wenn sie nur "Offen" anbietet. */
	public static final String RESTRICTED_TOOLTIP = "Arten in den Sitzdetails ändern";
	/** Meldung nach {@link Removal.Result#STALE}. */
	public static final String REMOVAL_STALE = "Die Buchung hat sich inzwischen geändert. Es wurde keine Zahlung entfernt, bitte neu wählen.";

	/** Was {@link #apply} getan hat. */
	public enum Outcome {
		/** Die Zahlungen haben sich geändert. */
		CHANGED,
		/** Es gab nichts zu ändern. */
		UNCHANGED,
		/** Es ist nichts offen, das sich bezahlen ließe ({@link PaymentCell#NOTHING_TO_PAY}). */
		NOTHING_TO_PAY,
		/** Mehrere Zahlungen sollen weg; noch ist nichts geändert, erst fragen ({@link Removal}). */
		CONFIRM_REMOVAL
	}

	private PaymentCell() {
	}

	// ---- Zahlungsart ----

	/** Die wählbaren Arten: alle, bei mehreren Zahlungen oder einer offenen Erstattung nur {@link PaymentStatus#NONE}. */
	public static List<PaymentStatus> choices(Booking booking) {
		return isRestricted(booking) ? List.of(PaymentStatus.NONE) : List.of(PaymentStatus.values());
	}

	/** Die Einträge der Auswahlliste zu {@link #choices}. */
	public static List<String> choiceTexts(Booking booking) {
		return choices(booking).stream().map(PaymentStatus::getDisplayName).toList();
	}

	/** Der Tooltip der Zelle; {@code null}, solange alle Arten wählbar sind. */
	public static String tooltip(Booking booking) {
		return isRestricted(booking) ? RESTRICTED_TOOLTIP : null;
	}

	private static boolean isRestricted(Booking booking) {
		return booking.getPayments().size() > 1 || (booking.hasPayments() && booking.getOpenCents() < 0);
	}

	/**
	 * Wie {@link #apply(Booking, PaymentStatus, LocalDate)} für den übernommenen Text der Zelle. Enter ohne Auswahl übernimmt
	 * den angezeigten Text; steht er für keine Art ("Bar + Karte", "Freikarte"), ändert sich nichts.
	 */
	public static Outcome apply(Booking booking, String chosen, LocalDate today) {
		for (PaymentStatus method : PaymentStatus.values()) {
			if (method.getDisplayName().equals(chosen)) {
				return apply(booking, method, today);
			}
		}
		return Outcome.UNCHANGED;
	}

	/**
	 * Übernimmt die gewählte Art: Ohne Zahlung zahlt sie den offenen Betrag. Bei genau einer Zahlung ändert sie deren Art,
	 * wenn nichts offen ist, sonst zahlt sie den Rest und die vorhandene Zahlung bleibt; dieselbe Art ändert nichts.
	 * {@link PaymentStatus#NONE} entfernt die Zahlung, bei mehreren erst nach einer Rückfrage. Eine Art, die
	 * {@link #choices} nicht anbietet, ändert nichts.
	 */
	public static Outcome apply(Booking booking, PaymentStatus chosen, LocalDate today) {
		List<Payment> payments = booking.getPayments();
		if (chosen == PaymentStatus.NONE) {
			if (payments.size() > 1) {
				return Outcome.CONFIRM_REMOVAL;
			}
			Payments.removeAll(booking);
			return payments.isEmpty() ? Outcome.UNCHANGED : Outcome.CHANGED;
		}
		if (payments.isEmpty()) {
			return Payments.payRest(booking, chosen, today) ? Outcome.CHANGED : Outcome.NOTHING_TO_PAY;
		}
		if (isRestricted(booking) || payments.get(0).getMethod() == chosen) {
			return Outcome.UNCHANGED;
		}
		if (!Payments.payRest(booking, chosen, today)) {
			Payments.changeOnlyMethod(booking, chosen);
		}
		return Outcome.CHANGED;
	}

	/** Die Rückfrage, bevor alle Zahlungen der Buchung entfernt werden. */
	public static String removalQuestion(Booking booking) {
		return "Alle " + booking.getPayments().size() + " Zahlungen von " + EntityLabels.booking(booking) + " entfernen?";
	}

	/**
	 * Das Entfernen aller Zahlungen nach einer Rückfrage. Zwischen Wahl und Antwort kann eine Änderung eines anderen Rechners
	 * ankommen: Sie ändert die Buchung in demselben Objekt (auch zu einer anderen Buchung auf dem Sitz) oder ersetzt das
	 * Objekt. Entfernt werden deshalb nur genau die Zahlungen, nach denen gefragt wurde.
	 *
	 * @param booking   die Buchung der Zeile
	 * @param bookingId ihre Kennung bei der Wahl
	 * @param payments  ihre Zahlungen bei der Wahl
	 */
	public record Removal(Booking booking, String bookingId, List<Payment> payments) {

		/** Wie die Rückfrage ausging. */
		public enum Result {
			/** Bestätigt, alle Zahlungen sind entfernt. */
			REMOVED,
			/** Abgebrochen, nichts geändert. */
			CANCELLED,
			/** Die Buchung hat sich inzwischen geändert, nichts entfernt ({@link PaymentCell#REMOVAL_STALE}). */
			STALE
		}

		/** Merkt den Stand der Buchung im Augenblick der Wahl. */
		public static Removal of(Booking booking) {
			return new Removal(booking, booking.getId(), booking.getPayments());
		}

		/** Ob die Vorstellungen dieses Buchungsobjekt enthalten (dasselbe Objekt, nicht nur dieselbe Kennung). */
		public static boolean contains(List<Presentation> presentations, Booking booking) {
			return presentations.stream().filter(presentation -> presentation.getBookings() != null)
					.flatMap(presentation -> presentation.getBookings().stream()).anyMatch(candidate -> candidate == booking);
		}

		/**
		 * Fragt und entfernt.
		 *
		 * @param current   ob das Buchungsobjekt noch das des Modells ist
		 * @param confirmed zeigt die Frage und liefert die Antwort
		 */
		public Result run(Predicate<Booking> current, Predicate<String> confirmed) {
			if (!isCurrent(current)) {
				return Result.STALE;
			}
			if (!confirmed.test(removalQuestion(booking))) {
				return Result.CANCELLED;
			}
			if (!isCurrent(current)) {
				return Result.STALE;
			}
			Payments.removeAll(booking);
			return Result.REMOVED;
		}

		private boolean isCurrent(Predicate<Booking> current) {
			return current.test(booking) && booking.getId().equals(bookingId) && booking.getPayments().equals(payments);
		}
	}

	// ---- Betrag und Datum ----

	/** Der gezahlte Betrag in Euro für die Zelle; {@code null} (leere Zelle) ohne Zahlung. */
	public static Double paidEuros(Booking booking) {
		if (!booking.hasPayments()) {
			return null;
		}
		return booking.getPaidCents() / 100.0;
	}

	/** Ob sich Betrag und Datum in der Tabelle ändern lassen: nur bei genau einer Zahlung ist klar, welche gemeint ist. */
	public static boolean hasOnePayment(Booking booking) {
		return booking.getPayments().size() == 1;
	}

	/** Prüft einen eingegebenen Betrag: 0 oder leer ist {@link InputIssue#ZERO_AMOUNT}, sonst {@code null}; negativ ist eine Erstattung. */
	public static InputIssue amountIssue(Double euros) {
		return MoneyFormat.toCentsOrZero(euros) == 0 ? InputIssue.ZERO_AMOUNT : null;
	}

	/** Setzt den Betrag der einzigen Zahlung; {@code false} und keine Änderung ohne genau eine Zahlung oder bei 0. */
	public static boolean changeAmount(Booking booking, Double euros) {
		if (!hasOnePayment(booking) || amountIssue(euros) != null) {
			return false;
		}
		Payment only = booking.getPayments().get(0);
		return Payments.change(booking, only.getId(), only.getMethod(), MoneyFormat.toCents(euros), only.getDate());
	}

	/** Setzt das Datum der einzigen Zahlung ({@code null}: keines); eine Zahlung ohne Betrag bleibt ohne Betrag. */
	public static boolean changeDate(Booking booking, LocalDate date) {
		if (!hasOnePayment(booking)) {
			return false;
		}
		Payment only = booking.getPayments().get(0);
		return Payments.change(booking, only.getId(), only.getMethod(), only.getAmount(), date);
	}
}
