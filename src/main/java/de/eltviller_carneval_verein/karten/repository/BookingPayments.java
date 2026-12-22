package de.eltviller_carneval_verein.karten.repository;

import java.util.Iterator;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import de.eltviller_carneval_verein.karten.model.PaymentStatus;
import de.eltviller_carneval_verein.karten.model.Requires;

/**
 * Die eine Umwandlung alter Buchungen (v1.1 und älter: {@code paymentStatus}, {@code paidAmount}, {@code paymentDate})
 * in die Liste {@code payments} (KARV-199). Reine Umformung des JSON, ohne Modell. Jede Stelle, die den Inhalt einer
 * Buchung liest, vergleicht oder zusammenführt, wendet sie vorher an.
 */
public final class BookingPayments {

	/** Kennung der Zahlung, die aus den alten Feldern entsteht; fest, damit zwei Rechner dieselbe erste Zahlung haben. */
	public static final String V1_ID = "v1";

	static final String PAYMENTS = "payments";

	private static final String OLD_STATUS = "paymentStatus";
	private static final String OLD_AMOUNT = "paidAmount";
	private static final String OLD_DATE = "paymentDate";

	private BookingPayments() {
	}

	/**
	 * Eine Kopie im neuen Format: Ein {@code payments} mit {@code null} oder {@code []} fällt weg; ohne Liste und mit
	 * Zahlstatus ungleich {@code NONE} entsteht genau eine Zahlung mit der Kennung {@link #V1_ID}. Die drei alten
	 * Schlüssel entfallen in jedem Fall; eine vorhandene Liste gilt vor den alten Feldern.
	 */
	public static ObjectNode upgraded(ObjectNode booking) {
		ObjectNode copy = booking.deepCopy();
		JsonNode list = copy.get(PAYMENTS);
		if (list != null && (list.isNull() || (list.isArray() && list.isEmpty()))) {
			copy.remove(PAYMENTS);
			list = null;
		}
		JsonNode status = copy.get(OLD_STATUS);
		JsonNode amount = copy.get(OLD_AMOUNT);
		JsonNode date = copy.get(OLD_DATE);
		copy.remove(OLD_STATUS);
		copy.remove(OLD_AMOUNT);
		copy.remove(OLD_DATE);
		if (list == null && status != null && status.isTextual() && !PaymentStatus.NONE.name().equals(status.asText())) {
			ObjectNode payment = copy.objectNode();
			payment.put("id", V1_ID);
			payment.set("method", status);
			if (amount != null && !amount.isNull()) {
				payment.set("amount", amount);
			}
			if (date != null && !date.isNull()) {
				payment.set("date", date);
			}
			copy.putArray(PAYMENTS).add(payment);
		}
		return copy;
	}

	/**
	 * Die Normalform für den Vergleich in den Konfliktstrategien: umgewandelt, ein erfülltes {@code requires} entfernt,
	 * in jeder Zahlung die {@code null}-Felder entfernt. Die Liste wird nicht sortiert.
	 */
	static ObjectNode normalized(ObjectNode booking) {
		ObjectNode result = upgraded(booking);
		if (Requires.satisfied(result.get(Requires.KEY))) {
			result.remove(Requires.KEY);
		}
		JsonNode list = result.get(PAYMENTS);
		if (list != null && list.isArray()) {
			for (JsonNode payment : list) {
				if (payment.isObject()) {
					for (Iterator<Map.Entry<String, JsonNode>> it = payment.fields(); it.hasNext();) {
						if (it.next().getValue().isNull()) {
							it.remove();
						}
					}
				}
			}
		}
		return result;
	}

	/** Eine Kopie mit dem Merkmal {@code payments} in {@code requires}; andere Merkmale bleiben. */
	static ObjectNode withRequires(ObjectNode booking) {
		return Requires.with(booking, Requires.PAYMENTS, true);
	}
}
