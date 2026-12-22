package de.eltviller_carneval_verein.karten.model;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Zahlungen für Testdaten (KARV-199). Setzt über {@link Booking#setPayments} und nicht über {@link Payments}, damit Tests
 * auch Bestand nachbilden können, etwa Zahlungen ohne Betrag und Datum.
 */
public final class TestPayments {

	private TestPayments() {
	}

	/**
	 * Bezahlt wie ein Bestand aus v1.1: Ohne Zahlung entsteht eine ohne Betrag und Datum mit der Kennung
	 * {@value Payment#V1_ID}, damit unabhängig gebaute Buchungen gleich sind. Gibt es schon Zahlungen, bekommt die erste
	 * die Art.
	 *
	 * @return die gesetzte Zahlung
	 */
	public static Payment pay(Booking booking, PaymentStatus method) {
		if (booking.getPayments().isEmpty()) {
			return pay(booking, Payment.V1_ID, method, null, null);
		}
		List<Payment> changed = new ArrayList<>(booking.getPayments());
		Payment first = changed.get(0);
		changed.set(0, first.with(method, first.getAmount(), first.getDate()));
		booking.setPayments(changed);
		return changed.get(0);
	}

	/**
	 * Hängt eine Zahlung mit neuer Kennung an.
	 *
	 * @return die neue Zahlung
	 */
	public static Payment pay(Booking booking, PaymentStatus method, Integer amount, LocalDate date) {
		return pay(booking, Payment.newId(), method, amount, date);
	}

	/**
	 * Hängt eine Zahlung mit fester Kennung an, für Tests, die unabhängig gebaute Buchungen vergleichen.
	 *
	 * @return die neue Zahlung
	 */
	public static Payment pay(Booking booking, String id, PaymentStatus method, Integer amount, LocalDate date) {
		Payment payment = new Payment(id, method, amount, date);
		List<Payment> changed = new ArrayList<>(booking.getPayments());
		changed.add(payment);
		booking.setPayments(changed);
		return payment;
	}
}
