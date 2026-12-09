package de.eltviller_carneval_verein.karten.util;

import java.util.Collection;

import de.eltviller_carneval_verein.karten.model.Booking;
import de.eltviller_carneval_verein.karten.model.PaymentStatus;

/**
 * Zählungen und Umsätze über Buchungen, in Cent: Einnahmen mit dem gezahlten Betrag ({@link Booking#getPaidCents()}),
 * alles andere mit dem geltenden Preis jeder Buchung ({@link Booking#getEffectivePrice()}). Eine Quelle für
 * Event-Übersicht, Statistik und Kassenabgleich, damit alle für dieselben Daten dieselben Zahlen zeigen. Buchungen ohne
 * Platz zählen wie jede andere Buchung mit.
 *
 * @param paid           Anzahl bezahlter Buchungen
 * @param reserved       Anzahl reservierter Buchungen (mit Nachnamen, auch wenn bezahlt)
 * @param total          Anzahl aller Buchungen
 * @param revenueCents   Einnahmen: Summe der gezahlten Beträge aller Buchungen mit Zahlungen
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
			// vorläufig (KARV-199): Einnahmen aus jeder Buchung mit Zahlungen, auch wenn noch etwas offen ist
			if (!booking.getPayments().isEmpty()) {
				revenue += booking.getPaidCents();
			}
		}
		return new BookingTotals(paid, reserved, bookings.size(), revenue, expected, potential);
	}

	/** Anzahl der Buchungen mit Zahlungen, deren erste genau diese Zahlungsart hat (vorläufig, KARV-199). */
	public static int paidCount(Collection<Booking> bookings, PaymentStatus status) {
		return (int) bookings.stream().filter(booking -> paidFirstWith(booking, status)).count();
	}

	/** Summe der gezahlten Beträge der Buchungen mit Zahlungen, deren erste genau diese Zahlungsart hat (vorläufig, KARV-199). */
	public static long paidCents(Collection<Booking> bookings, PaymentStatus status) {
		return bookings.stream().filter(booking -> paidFirstWith(booking, status)).mapToLong(Booking::getPaidCents).sum();
	}

	private static boolean paidFirstWith(Booking booking, PaymentStatus status) {
		return !booking.getPayments().isEmpty() && booking.getPaymentStatus() == status;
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
