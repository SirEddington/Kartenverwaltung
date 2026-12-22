package de.eltviller_carneval_verein.karten.model;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Zahlungen für Testdaten (KARV-199). Setzt über {@link Booking#setPayments} und nicht über {@link Payments}, damit Tests
 * auch Bestand nachbilden können, etwa Zahlungen ohne Betrag und Datum. Wie dort braucht jede Zahlung eine Art,
 * {@link PaymentStatus#NONE} ist keine.
 */
public final class TestPayments {

	private TestPayments() {
	}

	/**
	 * Bezahlt eine Buchung ohne Zahlung wie ein Bestand aus v1.1: ohne Betrag und Datum, mit der Kennung
	 * {@value Payment#V1_ID}, damit unabhängig gebaute Buchungen gleich sind.
	 *
	 * @return die neue Zahlung
	 */
	public static Payment pay(Booking booking, PaymentStatus method) {
		if (booking.hasPayments()) {
			throw new IllegalStateException("Die Buchung hat schon eine Zahlung: add hängt an, replaceMethod ersetzt die Art.");
		}
		return add(booking, Payment.V1_ID, method, null, null);
	}

	/**
	 * Ersetzt die Art der ersten Zahlung; Kennung, Betrag und Datum bleiben.
	 *
	 * @return die geänderte Zahlung
	 */
	public static Payment replaceMethod(Booking booking, PaymentStatus method) {
		requireMethod(method);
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
	public static Payment add(Booking booking, PaymentStatus method, Integer amount, LocalDate date) {
		return add(booking, Payment.newId(), method, amount, date);
	}

	/**
	 * Hängt eine Zahlung mit fester Kennung an, für Tests, die unabhängig gebaute Buchungen vergleichen.
	 *
	 * @return die neue Zahlung
	 */
	public static Payment add(Booking booking, String id, PaymentStatus method, Integer amount, LocalDate date) {
		requireMethod(method);
		Payment payment = new Payment(id, method, amount, date);
		List<Payment> changed = new ArrayList<>(booking.getPayments());
		changed.add(payment);
		booking.setPayments(changed);
		return payment;
	}

	/** Die Zahlungen als "Art Betrag Datum", etwa {@code CASH 1500 2026-12-14}; was fehlt, steht als {@code null}. */
	public static List<String> payments(Booking booking) {
		return booking.getPayments().stream().map(p -> p.getMethod() + " " + p.getAmount() + " " + p.getDate()).toList();
	}

	private static void requireMethod(PaymentStatus method) {
		if (method == null || !method.isMethod()) {
			throw new IllegalArgumentException("Eine Zahlung braucht eine Zahlungsart.");
		}
	}
}
