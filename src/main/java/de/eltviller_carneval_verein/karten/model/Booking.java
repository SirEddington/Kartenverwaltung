package de.eltviller_carneval_verein.karten.model;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.fasterxml.jackson.databind.JsonNode;

import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleObjectProperty;

/**
 * Die Buchung eines Sitzes in einer {@link Presentation Vorstellung}: Verkaufsdaten plus eine Momentaufnahme des
 * Platzes (Reihenbuchstabe, Tisch- und Sitznummer, Kategorie, Rollstuhlkennzeichen). Die Buchung zeigt über
 * {@link #getSeatId()} auf den Sitz der Bestuhlung; ändert sich die Bestuhlung, bleibt die Momentaufnahme lesbar.
 * Die Setter nehmen jeden Wert an.
 *
 * <p>
 * Die Zahlungen stehen in einer Liste ({@link #getPayments()}, KARV-199). Die Felder {@code paymentStatus},
 * {@code paidAmount} und {@code paymentDate} von v1.1 und älter sind verbrannt: Sie werden nicht geschrieben und beim
 * Lesen verworfen; vorher wandelt {@code repository.BookingPayments} sie in eine Zahlung um.
 */
@JsonIgnoreProperties(value = { "paymentStatus", "paidAmount", "paymentDate" }, ignoreUnknown = true)
public class Booking {
	/**
	 * Reihenfolge der Reihenbuchstaben wie bei Excel-Spalten: kürzere zuerst, dann alphabetisch ohne Groß- und
	 * Kleinschreibung (A, B, …, Z, AA, AB). Ein leerer Buchstabe steht vor allen anderen; {@code null} zählt als leer.
	 */
	public static final Comparator<String> ROW_LABEL_ORDER = Comparator.comparing((String label) -> label != null ? label.trim() : "",
			Comparator.comparingInt(String::length).thenComparing(String.CASE_INSENSITIVE_ORDER));

	/** Reihenfolge der Plätze: Reihenbuchstabe ({@link #ROW_LABEL_ORDER}, leer zuerst), dann Tischnummer, dann Sitznummer. */
	public static final Comparator<Booking> PLACE_ORDER = Comparator.comparing(Booking::getRowLabel, ROW_LABEL_ORDER)
			.thenComparingInt(Booking::getTableNumber).thenComparingInt(Booking::getSeatNumber);

	private Presentation parentPresentation; // gesetzt von Presentation.setBookings/addBooking, wird nicht gespeichert

	/**
	 * Die Kennung der Buchung. Sie benennt eine Buchung ohne Platz im Versionsspeicher ({@code bookings/_<id>}); bei
	 * einer Buchung auf einem Sitz bestimmt der Sitz den Ort. Ältere Dateien ohne das Feld laden mit einer neuen Kennung.
	 * Die Kennung entsteht erst beim ersten Lesen ({@link #getId()}), damit das Laden vieler Buchungen mit gespeicherter
	 * Kennung keine unnötigen erzeugt.
	 */
	private String id; // get,set

	private String seatId; // get,set

	// Momentaufnahme des Platzes
	private String rowLabel = ""; // get,set
	private int tableNumber; // get,set
	private int seatNumber; // get,set
	private String category; // get,set
	private boolean wheelchairAccessible; // get,set

	/** Einzelpreis in Cent; {@code null} heißt: es gilt der Standardpreis der Vorstellung. */
	private Integer price; // get,set
	/**
	 * Die Zahlungen in der Reihenfolge, in der sie entstanden oder zusammengeführt wurden; unveränderlich, ersetzt wird
	 * die ganze Liste ({@link #setPayments}). Gespeichert als {@code payments}, eine leere Liste fehlt in der Datei.
	 */
	private List<Payment> payments = List.of(); // get,set
	private boolean collected; // get,set

	/**
	 * Tag der Reservierung und der Abholung. {@code null} heißt: die Aktion ist nicht erfolgt, oder das Datum ist
	 * unbekannt (ältere Dateien). Gesetzt werden sie über {@link SaleDates}, nicht in den Settern: Jackson ruft die Setter
	 * beim Laden auf. Das Datum einer Zahlung steht an der Zahlung.
	 */
	private LocalDate reservationDate; // get,set
	private LocalDate collectionDate; // get,set

	// Daten zum Reservierer
	private String lastName; // get,set
	private String firstName; // get,set
	private String eMail; // get,set
	private String comment; // get,set

	/**
	 * "Ohne Platz": der Sitz der Buchung gehört nicht (mehr) zur Bestuhlung. Setzt {@link BookingSync}; wird
	 * gespeichert, damit die Markierung auch dann bleibt, wenn es die Bestuhlung später nicht mehr gibt (ältere Dateien
	 * ohne das Feld laden als {@code false}).
	 */
	private boolean unassigned; // get,set

	// Unbekannte Felder -->
	/** Felder aus der Datei, die diese Version nicht kennt (z. B. von einer neueren Version); sie werden unverändert zurückgeschrieben. */
	private final UnknownFields unknown = new UnknownFields();

	@JsonIgnore
	public UnknownFields getUnknown() {
		return unknown;
	}

	/** Merkt sich ein Feld, das diese Version nicht kennt; ein durchgelassenes {@code requires} fällt weg (siehe {@link UnknownFields#putUnitField}). */
	@JsonAnySetter
	void putUnknown(String key, JsonNode value) {
		unknown.putUnitField(key, value);
	}

	@JsonAnyGetter
	Map<String, JsonNode> unknownFields() {
		return unknown.asMap();
	}
	// <-- Unbekannte Felder

	// Getter und Setter -->
	@JsonIgnore
	public Presentation getParent() {
		return parentPresentation;
	}

	@JsonIgnore
	public void setParent(Presentation parentPresentation) {
		this.parentPresentation = parentPresentation;
	}

	/** Die Kennung; sie wird beim ersten Lesen erzeugt und bleibt dann dieselbe (auch zwischen Threads). */
	public synchronized String getId() {
		if (id == null) {
			id = UUID.randomUUID().toString();
		}
		return id;
	}

	/** Ein fehlender Wert ({@code "id": null} in einer Datei) ergibt eine neue Kennung. */
	public synchronized void setId(String id) {
		this.id = id;
	}

	public String getSeatId() {
		return seatId;
	}

	public void setSeatId(String seatId) {
		this.seatId = seatId;
	}

	public String getRowLabel() {
		return rowLabel;
	}

	public void setRowLabel(String rowLabel) {
		this.rowLabel = rowLabel;
	}

	public int getTableNumber() {
		return tableNumber;
	}

	public void setTableNumber(int tableNumber) {
		this.tableNumber = tableNumber;
	}

	public int getSeatNumber() {
		return seatNumber;
	}

	public void setSeatNumber(int seatNumber) {
		this.seatNumber = seatNumber;
	}

	public String getCategory() {
		return category;
	}

	public void setCategory(String category) {
		this.category = category;
	}

	public boolean isWheelchairAccessible() {
		return wheelchairAccessible;
	}

	public void setWheelchairAccessible(boolean wheelchairAccessible) {
		this.wheelchairAccessible = wheelchairAccessible;
	}

	public Integer getPrice() {
		return price;
	}

	public void setPrice(Integer price) {
		this.price = price;
	}

	/** Die Zahlungen, nicht veränderbar. */
	@JsonInclude(JsonInclude.Include.NON_EMPTY)
	public List<Payment> getPayments() {
		return payments;
	}

	/**
	 * Ersetzt die Zahlungen durch eine Kopie der Liste, ohne weitere Folgen ({@code null} aus einer Datei: keine). Ein
	 * fehlender Eintrag ({@code null}) wird abgewiesen.
	 */
	@JsonSetter(nulls = Nulls.AS_EMPTY)
	public void setPayments(List<Payment> payments) {
		this.payments = List.copyOf(payments);
	}

	public boolean isCollected() {
		return collected;
	}

	public void setCollected(boolean collected) {
		this.collected = collected;
	}

	public LocalDate getReservationDate() {
		return reservationDate;
	}

	public void setReservationDate(LocalDate reservationDate) {
		this.reservationDate = reservationDate;
	}

	public LocalDate getCollectionDate() {
		return collectionDate;
	}

	public void setCollectionDate(LocalDate collectionDate) {
		this.collectionDate = collectionDate;
	}

	public String getLastName() {
		return lastName;
	}

	public void setLastName(String lastName) {
		this.lastName = lastName;
	}

	public String getFirstName() {
		return firstName;
	}

	public void setFirstName(String firstName) {
		this.firstName = firstName;
	}

	public String getEMail() {
		return eMail;
	}

	public void setEMail(String eMail) {
		this.eMail = eMail;
	}

	public String getComment() {
		return comment;
	}

	public void setComment(String comment) {
		this.comment = comment;
	}

	public boolean isUnassigned() {
		return unassigned;
	}

	public void setUnassigned(boolean unassigned) {
		this.unassigned = unassigned;
	}
	// <-- Getter und Setter

	/** Der Preis, der für diese Buchung gilt: der Einzelpreis, sonst der Standardpreis der Vorstellung, ohne Vorstellung 0. */
	@JsonIgnore
	public int getEffectivePrice() {
		if (price != null) {
			return price;
		}
		return parentPresentation != null ? parentPresentation.getPrice() : 0;
	}

	// Zahlungen, abgeleitet (KARV-199) -->
	/** Ob die Buchung mindestens eine Zahlung hat, auch eine Teilzahlung oder Erstattung. */
	public boolean hasPayments() {
		return !payments.isEmpty();
	}

	/** Der Betrag, mit dem diese Zahlung an dieser Buchung rechnet: ihr eigener, ohne Betrag (aus v1.1) der geltende Preis. */
	public int amountCents(Payment payment) {
		return payment.getAmount() != null ? payment.getAmount() : getEffectivePrice();
	}

	/**
	 * Gezahlt: die Summe der Beträge aller Zahlungen, eine Zahlung ohne Betrag (aus v1.1) mit dem geltenden Preis; 0 ohne
	 * Zahlung. Hängt über den Preis von der Vorstellung ab.
	 */
	@JsonIgnore
	public int getPaidCents() {
		int paid = 0;
		for (Payment payment : payments) {
			paid += amountCents(payment);
		}
		return paid;
	}

	/** Offen: der geltende Preis minus gezahlt. Positiv fehlt etwas, negativ ist etwas zu erstatten. */
	@JsonIgnore
	public int getOpenCents() {
		return getEffectivePrice() - getPaidCents();
	}

	/** Freikarte: reserviert, geltender Preis 0 und keine Zahlung. */
	@JsonIgnore
	public boolean isFreeTicket() {
		return isReserved() && getEffectivePrice() == 0 && payments.isEmpty();
	}

	/** Die Zahlungsarten in der Reihenfolge ihres ersten Auftretens, ohne Wiederholung (für die Anzeige "Bar + Karte"). */
	@JsonIgnore
	public List<PaymentStatus> getPaymentMethods() {
		Set<PaymentStatus> methods = new LinkedHashSet<>();
		payments.forEach(payment -> methods.add(payment.getMethod()));
		return List.copyOf(methods);
	}

	/** Das späteste Datum der Zahlungen; {@code null}, wenn keine ein Datum hat. */
	@JsonIgnore
	public LocalDate getLastPaymentDate() {
		return payments.stream().map(Payment::getDate).filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null);
	}

	/** Das früheste Datum der Zahlungen; {@code null}, wenn keine ein Datum hat. */
	@JsonIgnore
	public LocalDate getFirstPaymentDate() {
		return payments.stream().map(Payment::getDate).filter(Objects::nonNull).min(Comparator.naturalOrder()).orElse(null);
	}
	// <-- Zahlungen, abgeleitet

	// Übergangshüllen für die alten Zahlfelder (KARV-199), nur bis zur Umstellung der Oberfläche und der Tests -->
	/** {@link PaymentStatus#NONE} ohne Zahlung, sonst die Art der ersten Zahlung. */
	@JsonIgnore
	@Deprecated(forRemoval = true)
	public PaymentStatus getPaymentStatus() {
		return payments.isEmpty() ? PaymentStatus.NONE : payments.get(0).getMethod();
	}

	/** Eine neue Eigenschaft mit dem Wert von {@link #getPaymentStatus()}; sie folgt späteren Änderungen nicht. */
	@JsonIgnore
	@Deprecated(forRemoval = true)
	public ObjectProperty<PaymentStatus> getPaymentStatusProperty() {
		return new SimpleObjectProperty<>(getPaymentStatus());
	}

	/**
	 * {@link PaymentStatus#NONE} (auch {@code null}) entfernt alle Zahlungen. Sonst bekommt die erste Zahlung die Art;
	 * ohne Zahlung entsteht eine neue ohne Betrag und Datum mit der Kennung {@value Payment#V1_ID}, wie bei der
	 * Umwandlung alter Buchungen: Sie steht für das alte Feld, und zwei Rechner, die dieselbe Buchung so bezahlen, haben
	 * dieselbe Zahlung.
	 */
	@JsonIgnore
	@Deprecated(forRemoval = true)
	public void setPaymentStatus(PaymentStatus paymentStatus) {
		if (paymentStatus == null || paymentStatus == PaymentStatus.NONE) {
			setPayments(List.of());
		} else if (payments.isEmpty()) {
			setPayments(List.of(new Payment(Payment.V1_ID, paymentStatus, null, null)));
		} else {
			Payment first = payments.get(0);
			replaceFirstPayment(first.with(paymentStatus, first.getAmount(), first.getDate()));
		}
	}

	/** Der Betrag der ersten Zahlung; {@code null} ohne Zahlung oder bei einer Zahlung ohne Betrag. */
	@JsonIgnore
	@Deprecated(forRemoval = true)
	public Integer getPaidAmount() {
		return payments.isEmpty() ? null : payments.get(0).getAmount();
	}

	/** Setzt den Betrag der ersten Zahlung; ohne Zahlung geschieht nichts. */
	@JsonIgnore
	@Deprecated(forRemoval = true)
	public void setPaidAmount(Integer paidAmount) {
		if (!payments.isEmpty()) {
			Payment first = payments.get(0);
			replaceFirstPayment(first.with(first.getMethod(), paidAmount, first.getDate()));
		}
	}

	/** Das Datum der ersten Zahlung; {@code null} ohne Zahlung. */
	@JsonIgnore
	@Deprecated(forRemoval = true)
	public LocalDate getPaymentDate() {
		return payments.isEmpty() ? null : payments.get(0).getDate();
	}

	/** Setzt das Datum der ersten Zahlung; ohne Zahlung geschieht nichts. */
	@JsonIgnore
	@Deprecated(forRemoval = true)
	public void setPaymentDate(LocalDate paymentDate) {
		if (!payments.isEmpty()) {
			Payment first = payments.get(0);
			replaceFirstPayment(first.with(first.getMethod(), first.getAmount(), paymentDate));
		}
	}

	private void replaceFirstPayment(Payment first) {
		List<Payment> changed = new ArrayList<>(payments);
		changed.set(0, first);
		setPayments(changed);
	}
	// <-- Übergangshüllen

	/** Setzt den Einzelpreis; ist der Wert gleich dem Standardpreis der Vorstellung, gilt wieder der Standardpreis. */
	@JsonIgnore
	public void setEffectivePrice(int cents) {
		if (parentPresentation != null && cents == parentPresentation.getPrice()) {
			this.price = null;
		} else {
			this.price = cents;
		}
	}

	@JsonIgnore
	public boolean isReserved() {
		return lastName != null && !lastName.isBlank();
	}

	/**
	 * Bezahlt: mit mindestens einer Zahlung und nichts offen, oder eine {@link #isFreeTicket() Freikarte}. Eine Buchung
	 * ohne Nachnamen, deren Zahlungen den Preis decken, ist bezahlt.
	 */
	@JsonIgnore
	public boolean isPaid() {
		return (!payments.isEmpty() && getOpenCents() == 0) || isFreeTicket();
	}

	/**
	 * {@link SeatStatus#SOLD}, wenn bezahlt; {@link SeatStatus#RESERVED}, wenn reserviert oder mit mindestens einer
	 * Zahlung (teilweise bezahlt oder Erstattung offen, auch ohne Nachnamen); sonst {@link SeatStatus#FREE}.
	 */
	@JsonIgnore
	public SeatStatus getStatus() {
		if (isPaid()) {
			return SeatStatus.SOLD;
		}
		if (isReserved() || !payments.isEmpty()) {
			return SeatStatus.RESERVED;
		}
		return SeatStatus.FREE;
	}

	/**
	 * Ob die Buchung ihren Sitz belegt: reserviert, mit Zahlungen oder bezahlt ({@link #getStatus()} nicht frei), wie in
	 * der Saalansicht. Reste einer alten Buchung ({@link #hasLeftovers()}) und ein Einzelpreis belegen ihn nicht
	 * (KARV-121).
	 */
	@JsonIgnore
	public boolean isTaken() {
		return getStatus() != SeatStatus.FREE;
	}

	/**
	 * Ob die Buchung Daten trägt, die nicht verloren gehen dürfen: Name, E-Mail, Kommentar, eine Zahlung oder abgeholt,
	 * dazu Felder einer neueren Version, die diese nicht kennt, sofern sie einen Wert tragen (ein neues Feld mit
	 * Standardwert steht als {@code null} in der Datei, {@link UnknownFields#hasValues}). Ein bloßer Einzelpreis zählt
	 * nicht. Dieselben Felder benennt {@link #dataLabels()}.
	 */
	public boolean hasData() {
		return !isBlank(lastName) || !isBlank(firstName) || !isBlank(eMail) || !isBlank(comment) || !payments.isEmpty()
				|| collected || unknown.hasValues();
	}

	/**
	 * Die Felder, mit denen die Buchung Daten trägt ({@link #hasData()}), in der Reihenfolge der Tabelle, etwa
	 * "Nachname", "Kommentar"; leer, wenn sie keine trägt. Für Rückfragen, die nennen, was erhalten bliebe.
	 */
	public List<String> dataLabels() {
		List<String> labels = new ArrayList<>();
		if (!isBlank(lastName)) {
			labels.add("Nachname");
		}
		if (!isBlank(firstName)) {
			labels.add("Vorname");
		}
		if (!isBlank(eMail)) {
			labels.add("E-Mail");
		}
		if (!isBlank(comment)) {
			labels.add("Kommentar");
		}
		if (!payments.isEmpty()) {
			labels.add("Zahlung");
		}
		if (collected) {
			labels.add("abgeholt");
		}
		if (unknown.hasValues()) {
			labels.add("weitere Angaben");
		}
		return labels;
	}

	/** "Tisch A3" bei einer Reihe mit Buchstaben, sonst "Tisch 3" (aus der Momentaufnahme). */
	@JsonIgnore
	public String getTableLabel() {
		return "Tisch " + sortLabel() + tableNumber;
	}

	/** "Tisch A3, Sitz 2" (aus der Momentaufnahme). */
	@JsonIgnore
	public String getPlaceLabel() {
		return getTableLabel() + ", Sitz " + seatNumber;
	}

	/** Merkt sich den Sitz und hält den Platz (Reihe, Tisch, Sitz, Kategorie, Rollstuhl) als Momentaufnahme fest. */
	public void takeSnapshot(Table table, Seat seat) {
		this.seatId = seat.getId();
		this.rowLabel = table.getRowLabel();
		this.tableNumber = table.getTableNumber();
		this.seatNumber = seat.getSeatNumber();
		this.category = table.getCategory();
		this.wheelchairAccessible = seat.isWheelchairAccessible();
	}

	/**
	 * Kopie aller gespeicherten Felder (auch "Ohne Platz"). Sie kennt die Vorstellung als Elternteil, damit Preis, gezahlt
	 * und Status stimmen (KARV-199), steht aber nicht in deren Liste der Buchungen.
	 */
	public Booking copy() {
		Booking copy = new Booking();
		copy.copyFrom(this);
		copy.setParent(parentPresentation);
		return copy;
	}

	/**
	 * Übernimmt alle gespeicherten Felder eines anderen Stands, auch die Kennung, den Sitz, "Ohne Platz" und eine tiefe
	 * Kopie der Zahlungen. Der Elternverweis bleibt.
	 */
	public void copyFrom(Booking source) {
		setId(source.getId());
		setSeatId(source.getSeatId());
		setRowLabel(source.getRowLabel());
		setTableNumber(source.getTableNumber());
		setSeatNumber(source.getSeatNumber());
		setCategory(source.getCategory());
		setWheelchairAccessible(source.isWheelchairAccessible());
		setPrice(source.getPrice());
		setPayments(source.payments.stream().map(Payment::copy).toList());
		setCollected(source.isCollected());
		setReservationDate(source.getReservationDate());
		setCollectionDate(source.getCollectionDate());
		setLastName(source.getLastName());
		setFirstName(source.getFirstName());
		setEMail(source.getEMail());
		setComment(source.getComment());
		setUnassigned(source.isUnassigned());
		unknown.replaceWith(source.unknown);
	}

	/**
	 * Leert die Kundendaten (alles, was {@link #hasData()} prüft, also auch die Zahlungen, dazu die Daten von
	 * Reservierung und Abholung, den Einzelpreis und "Ohne Platz"). Sitz und Momentaufnahme des Platzes bleiben. Die
	 * Buchung bekommt eine neue Kennung, denn eine Buchung ohne Daten ist nicht mehr dieselbe Buchung.
	 */
	public void clearCustomerData() {
		setLastName(null);
		setFirstName(null);
		setEMail(null);
		setComment(null);
		setPayments(List.of());
		setCollected(false);
		setReservationDate(null);
		setCollectionDate(null);
		setPrice(null);
		setUnassigned(false);
		unknown.clear();
		setId(null);
	}

	/**
	 * Ob die Buchung eines Sitzes frei ist (kein Nachname, keine Zahlung) und trotzdem Daten trägt, etwa einen Kommentar
	 * oder einen Vornamen. Solche Reste verwirft {@link #clearLeftovers()}, sobald eine neue Buchung den Sitz bekommt
	 * (KARV-121). Eine Buchung ohne Platz hat keine Reste: Ihre Daten sind alles, was von ihr bleibt.
	 */
	public boolean hasLeftovers() {
		return !unassigned && !isTaken() && hasData();
	}

	/**
	 * Verwirft die Reste einer freien Buchung wie {@link #clearCustomerData()}, mit neuer Kennung. Der Einzelpreis bleibt:
	 * Er belegt keinen Sitz und ist kein Kundendatum.
	 */
	public void clearLeftovers() {
		Integer keptPrice = price;
		clearCustomerData();
		price = keptPrice;
	}

	/** Reihenbuchstabe ohne Rand, {@code null} als leer. */
	private String sortLabel() {
		return rowLabel != null ? rowLabel.trim() : "";
	}

	private static boolean isBlank(String text) {
		return text == null || text.isBlank();
	}

	@Override
	public String toString() {
		return getPlaceLabel();
	}
}
