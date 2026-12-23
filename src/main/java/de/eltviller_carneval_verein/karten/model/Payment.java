package de.eltviller_carneval_verein.karten.model;

import java.time.LocalDate;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Eine Zahlung an einer Buchung (KARV-199): Art, Betrag in Cent und Datum. Ein negativer Betrag ist eine Erstattung.
 * Eine Zahlung ist unveränderlich; {@link #with} liefert eine geänderte Kopie mit gleicher Kennung.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonPropertyOrder({ "id", "method", "amount", "date" })
public final class Payment {

	/**
	 * Die Kennung der Zahlung, die aus den alten Feldern einer Buchung aus v1.1 entsteht. Neue Zahlungen bekommen sie nie.
	 */
	public static final String V1_ID = "v1";

	private final String id;
	private final PaymentStatus method;
	private final Integer amount; // in Cent; null bei einer Zahlung aus v1.1 ohne Betrag
	private final LocalDate date;

	@JsonCreator
	public Payment(@JsonProperty("id") String id, @JsonProperty("method") PaymentStatus method,
			@JsonProperty("amount") Integer amount, @JsonProperty("date") LocalDate date) {
		this.id = id != null ? id : newId();
		this.method = method;
		this.amount = amount;
		this.date = date;
	}

	/** Eine neue Kennung für eine Zahlung. */
	public static String newId() {
		return UUID.randomUUID().toString();
	}

	// Unbekannte Felder -->
	/** Felder aus der Datei, die diese Version nicht kennt; sie werden unverändert zurückgeschrieben. */
	private final UnknownFields unknown = new UnknownFields();

	@JsonIgnore
	public UnknownFields getUnknown() {
		return unknown;
	}

	@JsonAnySetter
	void putUnknown(String key, JsonNode value) {
		unknown.put(key, value);
	}

	@JsonAnyGetter
	Map<String, JsonNode> unknownFields() {
		return unknown.asMap();
	}
	// <-- Unbekannte Felder

	public String getId() {
		return id;
	}

	public PaymentStatus getMethod() {
		return method;
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public Integer getAmount() {
		return amount;
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public LocalDate getDate() {
		return date;
	}

	/** Der Betrag in Cent; eine Zahlung ohne Betrag (aus v1.1) zählt mit {@code price}. */
	public int amountOr(int price) {
		return amount != null ? amount : price;
	}

	/** Eine Kopie mit anderer Art, anderem Betrag und anderem Datum, aber gleicher Kennung und gleichen unbekannten Feldern. */
	public Payment with(PaymentStatus method, Integer amount, LocalDate date) {
		Payment changed = new Payment(id, method, amount, date);
		changed.unknown.replaceWith(unknown);
		return changed;
	}

	/** Eine tiefe Kopie, unbekannte Felder eingeschlossen. */
	public Payment copy() {
		return with(method, amount, date);
	}

	@Override
	public boolean equals(Object other) {
		if (this == other) {
			return true;
		}
		if (!(other instanceof Payment p)) {
			return false;
		}
		return id.equals(p.id) && method == p.method && Objects.equals(amount, p.amount) && Objects.equals(date, p.date)
				&& unknown.asMap().equals(p.unknown.asMap());
	}

	@Override
	public int hashCode() {
		return Objects.hash(id, method, amount, date, unknown.asMap());
	}

	@Override
	public String toString() {
		return "Payment[" + id + ", " + method + ", " + amount + ", " + date + "]";
	}
}
