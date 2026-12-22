package de.eltviller_carneval_verein.karten.util;

import java.util.stream.Collectors;

import de.eltviller_carneval_verein.karten.model.Booking;
import de.eltviller_carneval_verein.karten.model.PaymentStatus;

/**
 * Die Texte zum Zahlungsstand einer Buchung (KARV-199): der Stand ("Bezahlt", "Noch 3,00 € offen") und die Arten ihrer
 * Zahlungen ("Bar + Karte").
 */
public final class PaymentState {

	private static final String FREE_TICKET = "Freikarte";

	private PaymentState() {
	}

	/** Der Stand der Buchung mit ihrem geltenden Preis. */
	public static String text(Booking booking) {
		return text(booking.isReserved(), booking.getEffectivePrice(), booking.hasPayments(), booking.getPaidCents());
	}

	/**
	 * Der Stand zu Werten, die (noch) nicht in einer Buchung stehen.
	 *
	 * @param reserved    ob ein Nachname eingetragen ist
	 * @param priceCents  der Preis
	 * @param hasPayments ob es mindestens eine Zahlung gibt, auch eine über 0 €
	 * @param paidCents   die Summe der Zahlungen
	 */
	public static String text(boolean reserved, int priceCents, boolean hasPayments, long paidCents) {
		if (!hasPayments) {
			if (!reserved) {
				return "Frei";
			}
			return priceCents == 0 ? FREE_TICKET : "Reserviert";
		}
		long open = priceCents - paidCents;
		if (open == 0) {
			return "Bezahlt";
		}
		return open > 0 ? "Noch " + MoneyFormat.formatCents(open) + " offen" : MoneyFormat.formatCents(-open) + " zu erstatten";
	}

	/** Die Arten der Zahlungen, jede einmal ("Bar + Karte"); ohne Zahlung "Freikarte" bzw. "Offen". */
	public static String methodsText(Booking booking) {
		if (booking.isFreeTicket()) {
			return FREE_TICKET;
		}
		if (!booking.hasPayments()) {
			return PaymentStatus.NONE.getDisplayName();
		}
		return booking.getPaymentMethods().stream().map(PaymentStatus::getDisplayName).collect(Collectors.joining(" + "));
	}
}
