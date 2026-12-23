package de.eltviller_carneval_verein.karten.util;

import java.util.Collection;

import de.eltviller_carneval_verein.karten.model.Booking;
import de.eltviller_carneval_verein.karten.model.Payment;
import de.eltviller_carneval_verein.karten.model.PaymentStatus;

/**
 * Zählungen und Umsätze über Buchungen, in Cent: Einnahmen und die Zahlen je Zahlungsart mit den Zahlungen
 * ({@link Booking#amountCents}, KARV-199), alles andere mit dem geltenden Preis jeder Buchung
 * ({@link Booking#getEffectivePrice()}). Eine Quelle für Event-Übersicht, Statistik und Kassenabgleich, damit alle für
 * dieselben Daten dieselben Zahlen zeigen. Buchungen ohne Platz zählen wie jede andere Buchung mit.
 *
 * @param paid           Anzahl bezahlter Buchungen ({@link Booking#isPaid()}, mit Freikarten)
 * @param reserved       Anzahl reservierter Buchungen (mit Nachnamen, auch wenn bezahlt)
 * @param total          Anzahl aller Buchungen
 * @param revenueCents   Einnahmen: Summe aller Zahlungen aller Buchungen, auch teilweise bezahlter
 * @param expectedCents  erwartet: Summe der reservierten Buchungen
 * @param potentialCents potenziell: Summe aller Buchungen
 */
public record BookingTotals(int paid, int reserved, int total, long revenueCents, long expectedCents, long potentialCents) {

	public static BookingTotals of(Collection<Booking> bookings) {
		int paid = 0;
		int reserved = 0;
		long revenue = 0;
		long expected = 0;
		long potential = 0;
		for (Booking booking : bookings) {
			int price = booking.getEffectivePrice();
			potential += price;
			if (booking.isReserved()) {
				reserved++;
				expected += price;
			}
			if (booking.isPaid()) {
				paid++;
			}
			revenue += booking.getPaidCents();
		}
		return new BookingTotals(paid, reserved, bookings.size(), revenue, expected, potential);
	}

	/**
	 * Anzahl der Buchungen mit mindestens einer Zahlung dieser Art, die mitzählt ({@link #counted}). Eine geteilt bezahlte
	 * Buchung zählt bei jeder ihrer Arten.
	 */
	public static int paidCount(Collection<Booking> bookings, PaymentStatus method) {
		return (int) bookings.stream()
				.filter(booking -> booking.getPayments().stream().anyMatch(payment -> payment.getMethod() == method && counted(payment)))
				.count();
	}

	/** Summe aller Zahlungen dieser Art, auch an nicht bezahlten Buchungen; Erstattungen mindern sie. */
	public static long paidCents(Collection<Booking> bookings, PaymentStatus method) {
		return bookings.stream()
				.mapToLong(booking -> booking.getPayments().stream().filter(payment -> payment.getMethod() == method)
						.mapToLong(booking::amountCents).sum())
				.sum();
	}

	/**
	 * Anzahl der Buchungen mit mindestens einer mitzählenden Zahlung ({@link #counted}) irgendeiner Art, jede einmal: die
	 * Zeile "Gesamt" des Kassenabgleichs.
	 */
	public static int countedBookings(Collection<Booking> bookings) {
		return (int) bookings.stream().filter(booking -> booking.getPayments().stream().anyMatch(BookingTotals::counted)).count();
	}

	/**
	 * Ob die Zahlung ihre Buchung in die Anzahl bringt: jede außer einer Erstattung. Die umgewandelte Zahlung aus v1.1
	 * zählt auch mit negativem Betrag, damit ein alter Bestand dieselbe Anzahl zeigt.
	 */
	private static boolean counted(Payment payment) {
		return payment.getAmount() == null || payment.getAmount() >= 0 || Payment.V1_ID.equals(payment.getId());
	}

	/** "bezahlt / reserviert / gesamt", z. B. "2 / 3 / 4". */
	public String countText() {
		return paid + " / " + reserved + " / " + total;
	}

	/** "Einnahmen / erwartet / potenziell" in Euro, z. B. "35,00 € / 40,00 € / 50,00 €". */
	public String revenueText() {
		return MoneyFormat.formatCents(revenueCents) + " / " + MoneyFormat.formatCents(expectedCents) + " / " + MoneyFormat.formatCents(potentialCents);
	}
}
