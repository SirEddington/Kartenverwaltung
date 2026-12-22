package de.eltviller_carneval_verein.karten.util;

import java.util.List;
import java.util.stream.Collectors;

import de.eltviller_carneval_verein.karten.model.Booking;
import de.eltviller_carneval_verein.karten.model.Payment;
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
		return text(booking.isReserved(), booking.getEffectivePrice(), booking.getPayments(), null);
	}

	/**
	 * Der Stand zu Werten, die (noch) nicht in einer Buchung stehen.
	 *
	 * @param reserved        ob ein Nachname eingetragen ist
	 * @param priceCents      der Preis
	 * @param payments        die Zahlungen
	 * @param amountlessPrice Betrag, mit dem eine Zahlung ohne Betrag (aus v1.1) zählt; {@code null}: {@code priceCents}
	 */
	public static String text(boolean reserved, int priceCents, List<Payment> payments, Integer amountlessPrice) {
		if (payments.isEmpty()) {
			if (!reserved) {
				return "Frei";
			}
			return priceCents == 0 ? FREE_TICKET : "Reserviert";
		}
		int amountless = amountlessPrice == null ? priceCents : amountlessPrice;
		int open = priceCents - payments.stream().mapToInt(payment -> payment.getAmount() == null ? amountless : payment.getAmount()).sum();
		if (open == 0) {
			return "Bezahlt";
		}
		return open > 0 ? "Noch " + MoneyFormat.formatCents(open) + " offen" : MoneyFormat.formatCents(-(long) open) + " zu erstatten";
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
