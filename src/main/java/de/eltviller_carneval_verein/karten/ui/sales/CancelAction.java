package de.eltviller_carneval_verein.karten.ui.sales;

import java.util.ArrayList;
import java.util.List;

import de.eltviller_carneval_verein.karten.model.Booking;
import de.eltviller_carneval_verein.karten.model.BookingCancellation;
import de.eltviller_carneval_verein.karten.ui.ConfirmDialog;
import de.eltviller_carneval_verein.karten.util.MoneyFormat;
import de.eltviller_carneval_verein.karten.validation.EntityLabels;
import javafx.scene.control.MenuItem;
import javafx.stage.Window;

/**
 * Der Menüpunkt "Stornieren" für Kartentabelle und Saalansicht (KARV-121): Rückfrage, dann
 * {@link BookingCancellation#cancel}. Er gilt wie "Verkaufen" für die Auswahl; Buchungen ohne Daten zählen nicht.
 */
final class CancelAction {

	private CancelAction() {
	}

	/** Beschriftet den Menüeintrag für diese Auswahl und sperrt ihn ohne Bearbeiten-Modus oder ohne Buchung mit Daten. */
	static void prepare(MenuItem item, List<Booking> bookings, boolean editMode) {
		item.setText(menuText(bookings));
		item.setDisable(!editMode || withData(bookings).isEmpty());
	}

	/** Beschriftung des Menüeintrags; die Anzahl zählt wie die Rückfrage nur Buchungen mit Daten (eine ohne Anzahl). */
	static String menuText(List<Booking> bookings) {
		int count = withData(bookings).size();
		return count <= 1 ? "Buchung stornieren…" : "Ausgewählte Buchungen stornieren… (" + count + ")";
	}

	/**
	 * Fragt nach und storniert dann die Buchungen mit Daten. Bei "sofort speichern" wird gleich gespeichert, wie nach dem
	 * Verkaufsdialog.
	 *
	 * @return {@code true}, wenn storniert wurde; die Ansicht frischt sich dann auf
	 */
	static boolean run(List<Booking> bookings, Window owner) {
		List<Booking> withData = withData(bookings);
		if (withData.isEmpty() || !ConfirmDialog.confirm(withData.size() == 1 ? "Buchung stornieren" : "Buchungen stornieren",
				question(withData), "Stornieren", "button-danger", owner)) {
			return false;
		}
		BookingCancellation.cancel(withData);
		if (BookingAutoSave.settingOn()) {
			BookingAutoSave.flushActive();
		}
		return true;
	}

	/** Die Rückfrage samt Hinweis auf Zahlung und Abholung ({@link #paymentHint}). */
	static String question(List<Booking> bookings) {
		List<Booking> withData = withData(bookings);
		String text;
		if (withData.size() == 1) {
			Booking booking = withData.get(0);
			String customer = EntityLabels.customer(booking);
			text = "Buchung " + (customer.isEmpty() ? "" : "von " + customer + " ") + "stornieren?\n" + EntityLabels.place(booking)
					+ "\nName, Zahlung und Kommentar werden gelöscht, der Platz ist wieder frei.";
		} else {
			text = withData.size() + " Buchungen stornieren?\n"
					+ "Name, Zahlung und Kommentar werden gelöscht, die Plätze sind wieder frei.";
		}
		text += " Zurück nur über die Sicherungen des Events.";
		String hint = paymentHint(withData);
		return hint.isEmpty() ? text : text + "\n" + hint;
	}

	/**
	 * Der Hinweis auf Buchungen mit Zahlungen und abgeholte Buchungen, etwa "Davon 2 mit Zahlungen (zusammen 45,00 €) und
	 * 1 abgeholt – an die Rückzahlung denken."; leer, wenn keine eine Zahlung hat oder abgeholt ist. Es zählt jede Zahlung,
	 * auch eine Teilzahlung, denn der Storno löscht sie; eine Freikarte hat keine. Auch für die Rückfrage beim Löschen des
	 * Namens.
	 */
	static String paymentHint(List<Booking> bookings) {
		List<Booking> withData = withData(bookings);
		List<Booking> withPayments = withData.stream().filter(Booking::hasPayments).toList();
		long collected = withData.stream().filter(Booking::isCollected).count();
		boolean single = withData.size() == 1;
		List<String> parts = new ArrayList<>();
		if (!withPayments.isEmpty()) {
			String amount = MoneyFormat.formatCents(withPayments.stream().mapToLong(Booking::getPaidCents).sum());
			parts.add(single ? "hat Zahlungen (" + amount + ")" : withPayments.size() + " mit Zahlungen (zusammen " + amount + ")");
		}
		if (collected > 0) {
			parts.add(single ? "ist abgeholt" : collected + " abgeholt");
		}
		if (parts.isEmpty()) {
			return "";
		}
		return (single ? "Die Buchung " : "Davon ") + String.join(" und ", parts)
				+ (withPayments.isEmpty() ? "." : " – an die Rückzahlung denken.");
	}

	private static List<Booking> withData(List<Booking> bookings) {
		return bookings.stream().filter(Booking::hasData).toList();
	}
}
