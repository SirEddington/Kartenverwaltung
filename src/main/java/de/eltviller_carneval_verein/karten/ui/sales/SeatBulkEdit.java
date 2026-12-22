package de.eltviller_carneval_verein.karten.ui.sales;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Function;

import de.eltviller_carneval_verein.karten.model.Booking;
import de.eltviller_carneval_verein.karten.model.BookingCancellation;
import de.eltviller_carneval_verein.karten.model.Presentation;
import de.eltviller_carneval_verein.karten.model.SaleDates;

/**
 * Sammelt die Eingaben des Sitz-Dialogs für eine Liste von Buchungen und überträgt sie erst mit {@link #apply()}.
 *
 * <p>
 * Jedes Feld kennt den {@link Field#common() gemeinsamen Wert} der Buchungen (leer, wenn sie sich unterscheiden: im
 * Dialog "verschieden") und merkt sich nur, was der Nutzer wirklich geändert hat. Alles andere bleibt je Buchung
 * erhalten. Der Preis ist der effektive Preis ({@link Booking#getEffectivePrice()}): Wer den Standardpreis der
 * Vorstellung eingibt, entfernt den Einzelpreis. Der Rollstuhlplatz gehört zur Bestuhlung und ist hier kein Feld. Die
 * Daten der Aktionen (Reservierung, Abholung) lassen sich ändern und mit {@link Field#clear()} löschen; beim Übernehmen
 * trägt {@link SaleDates} den heutigen Tag für neu gesetzte Aktionen ein. Die Zahlungen stehen in einer eigenen Tabelle
 * ({@link #payments()}, KARV-199); sie rechnet hier schon mit dem Preis und dem Namen, die der Dialog im selben Schritt
 * setzt. Die Klasse kennt kein JavaFX, damit sich die Regeln ohne Oberfläche testen lassen.
 */
public final class SeatBulkEdit {

	private final List<Booking> bookings;
	private final Field<String> lastName;
	private final Field<String> firstName;
	private final Field<Integer> price;
	private final Field<Boolean> collected;
	private final Field<String> comment;
	private final Field<LocalDate> reservationDate;
	private final Field<LocalDate> collectionDate;
	private final List<Field<?>> fields;
	private final PaymentEdit payments;
	/**
	 * Je Buchung (gleiche Stelle wie in {@code bookings}) der Stand, den der Dialog zeigt: bei einer freien Buchung mit
	 * Resten ({@link Booking#hasLeftovers()}) eine Kopie ohne diese Reste, denn sie werden beim Übernehmen verworfen
	 * (KARV-121); sonst die Buchung selbst.
	 */
	private final List<Booking> shown;
	/**
	 * Der Preis beim Öffnen je Buchung zum Standardpreis der Vorstellung. Der kann sich ändern, solange der Dialog offen ist
	 * (Stand eines anderen Rechners); im Dialog gilt weiter der gezeigte (siehe {@link #priceShown}).
	 */
	private final Map<Booking, Integer> standardPrices = new IdentityHashMap<>();
	/** Ob schon übernommen ist (siehe {@link #apply(LocalDate)}). */
	private boolean applied;

	public SeatBulkEdit(List<Booking> bookings) {
		this.bookings = List.copyOf(bookings);
		this.shown = this.bookings.stream().map(booking -> booking.hasLeftovers() ? withoutLeftovers(booking) : booking).toList();
		lastName = text(Booking::getLastName, Booking::setLastName);
		firstName = text(Booking::getFirstName, Booking::setFirstName);
		price = new Field<>(Booking::getEffectivePrice, Booking::setEffectivePrice, null);
		collected = new Field<>(Booking::isCollected, Booking::setCollected, null);
		comment = text(Booking::getComment, Booking::setComment);
		reservationDate = new Field<>(Booking::getReservationDate, Booking::setReservationDate, null);
		collectionDate = new Field<>(Booking::getCollectionDate, Booking::setCollectionDate, null);
		fields = List.of(lastName, firstName, price, collected, comment, reservationDate, collectionDate);
		this.bookings.stream().filter(booking -> booking.getPrice() == null)
				.forEach(booking -> standardPrices.put(booking, booking.getEffectivePrice()));
		payments = new PaymentEdit(this.bookings, this::priceShown);
	}

	/** Textfelder: Kein Text ({@code null}) und leerer Text gelten als gleicher Wert. */
	private Field<String> text(Function<Booking, String> getter, BiConsumer<Booking, String> setter) {
		return new Field<>(booking -> Objects.requireNonNullElse(getter.apply(booking), ""), setter, "");
	}

	/** Eine Kopie ohne Reste; der Einzelpreis bleibt. */
	private static Booking withoutLeftovers(Booking booking) {
		Booking view = booking.copy();
		view.clearLeftovers();
		return view;
	}

	public List<Booking> bookings() {
		return bookings;
	}

	public Field<String> lastName() {
		return lastName;
	}

	public Field<String> firstName() {
		return firstName;
	}

	/** Effektiver Preis je Buchung in Cent. */
	public Field<Integer> price() {
		return price;
	}

	public Field<Boolean> collected() {
		return collected;
	}

	public Field<String> comment() {
		return comment;
	}

	public Field<LocalDate> reservationDate() {
		return reservationDate;
	}

	public Field<LocalDate> collectionDate() {
		return collectionDate;
	}

	// Zahlungen (KARV-199) -->
	/** Die Tabelle der Zahlungen; die Texte und Vorschläge dazu mit dem Preis und Namen des Dialogs stehen hier. */
	public PaymentEdit payments() {
		return payments;
	}

	/** Hängt eine Zahlung mit dem offenen Rest als Vorschlag an. */
	public void addPayment(LocalDate today) {
		payments.add(today, isSingle() ? payments.suggestionSingle(priceAfter(bookings.get(0))) : payments.suggestionBulk(this::priceAfter));
	}

	/** Der Stand nach dem Übernehmen; nur bei einem Sitz. */
	public String paymentState() {
		Booking booking = bookings.get(0);
		String name = lastName.valueAfter(booking);
		return payments.state(name != null && !name.isBlank(), priceAfter(booking));
	}

	/** "bezahlt X von Y" für die Auswahl; nur bei mehreren Sitzen, ebenso {@link #paymentPreview()}. */
	public String paymentHeader() {
		return payments.header(this::priceAfter);
	}

	public String paymentPreview() {
		return payments.preview(this::priceAfter);
	}

	/** Warum sich die eingetragenen Zahlungen zusammen nicht übernehmen lassen ({@link PaymentEdit#applyError}). */
	public Optional<String> paymentError() {
		return payments.applyError(this::priceAfter);
	}

	private boolean isSingle() {
		return bookings.size() == 1;
	}

	/** Der effektive Preis der Buchung nach dem Übernehmen. */
	private int priceAfter(Booking booking) {
		return price.changed() ? price.pending : priceShown(booking);
	}

	/** Der effektive Preis ohne Eingabe im Dialog; zum Standardpreis der vom Öffnen. */
	private int priceShown(Booking booking) {
		return booking.getPrice() == null ? standardPrices.getOrDefault(booking, booking.getEffectivePrice()) : booking.getEffectivePrice();
	}
	// <-- Zahlungen

	/**
	 * Die Buchungen, deren Nachname durch das Übernehmen leer wird, die danach aber noch Daten trügen
	 * ({@link BookingCancellation#leavesData}), je mit ihrem Stand danach samt den Zahlungen des Dialogs (für die
	 * Rückfrage). Für sie fragt der Dialog vor dem Übernehmen, ob storniert werden soll (KARV-121).
	 */
	public Map<Booking, Booking> nameRemovalsLeavingData() {
		Map<Booking, Booking> removals = new LinkedHashMap<>();
		if (!lastName.changed()) {
			return removals;
		}
		List<Booking> after = shown.stream().map(Booking::copy).toList();
		change(after, LocalDate.now());
		for (int i = 0; i < bookings.size(); i++) {
			if (BookingCancellation.leavesData(bookings.get(i), after.get(i))) {
				removals.put(bookings.get(i), after.get(i));
			}
		}
		return removals;
	}

	public boolean hasChanges() {
		return fields.stream().anyMatch(Field::changed) || payments.hasChanges();
	}

	/**
	 * Überträgt alle geänderten Felder auf jede Buchung der Liste, danach die Zahlungen; neu gesetzte Aktionen tragen den
	 * heutigen Tag ein.
	 */
	public void apply() {
		apply(LocalDate.now());
	}

	/**
	 * Wie {@link #apply()}, mit einem festen "heute" (für Tests). Je Buchung laufen alle Felder in einem Schritt über
	 * {@link SaleDates#change}: Wechselt eine Aktion von "nein" auf "ja" (Name, abgeholt), trägt es das Datum ein, es sei
	 * denn, das Datum wird im selben Schritt geändert. Das gilt vor dem Tagesdatum. Eine freie Buchung mit Resten verliert
	 * diese zuerst ({@link Booking#clearLeftovers()}), wie der Dialog sie gezeigt hat. Die Zahlungen kommen zuletzt, mit
	 * den neuen Preisen. Ein zweiter Aufruf ändert nichts mehr, sonst kämen neue Zahlungen doppelt dazu.
	 *
	 * @throws IllegalStateException wenn eine Zahlung abgelehnt ist ({@link PaymentEdit#rowError}, {@link #paymentError});
	 *                               dann ist nichts geändert
	 */
	public void apply(LocalDate today) {
		if (applied) {
			return;
		}
		payments.requireApplicable(this::priceAfter);
		applied = true;
		for (int i = 0; i < bookings.size(); i++) {
			if (shown.get(i) != bookings.get(i)) {
				bookings.get(i).clearLeftovers();
			}
		}
		change(bookings, today);
	}

	/**
	 * Überträgt die Eingaben auf {@code targets}: die Buchungen selbst oder Kopien für die Rückfrage, an denselben Stellen.
	 *
	 * <p>
	 * Hat sich der Standardpreis seit dem Öffnen geändert, bekommt eine Buchung zum Standardpreis zuerst den gezeigten als
	 * Einzelpreis, wie {@link Presentation#changePrice} es beim Ändern tut. So rechnen Zahlungen ohne Betrag und die
	 * Verteilung mit den Zahlen, die der Dialog zeigt. Eine danach leere Buchung folgt wie dort dem neuen Preis.
	 */
	private void change(List<Booking> targets, LocalDate today) {
		List<Booking> held = new ArrayList<>();
		for (int i = 0; i < targets.size(); i++) {
			Booking booking = targets.get(i);
			int shownPrice = priceShown(bookings.get(i));
			if (booking.getPrice() == null && booking.getEffectivePrice() != shownPrice) {
				booking.setPrice(shownPrice);
				held.add(booking);
			}
			SaleDates.change(booking, target -> fields.forEach(field -> field.applyTo(target)), today);
		}
		if (isSingle()) {
			payments.applyTo(targets.get(0));
		} else {
			payments.applyBulk(targets);
		}
		if (!price.changed()) {
			held.stream().filter(booking -> !booking.hasData()).forEach(booking -> booking.setPrice(null));
		}
	}

	/**
	 * Gesamtpreis in Cent: Ist ein neuer Preis eingegeben, Anzahl mal dieser Preis (so sieht man vor dem Übernehmen, was
	 * die Auswahl kostet), sonst die Summe der bisherigen effektiven Preise.
	 */
	public long totalCents() {
		return bookings.stream().mapToLong(this::priceAfter).sum();
	}

	/** Ein Feld des Dialogs über alle Buchungen der Liste. */
	public final class Field<T> {

		private final Function<Booking, T> getter;
		private final BiConsumer<Booking, T> setter;
		/** Eingabe, die "nichts eingegeben" bedeutet, solange die Buchungen verschiedene Werte haben (bei Texten ""). */
		private final T blank;
		private final Optional<T> common;
		private T pending;
		/** Das Feld wurde bewusst geleert (siehe {@link #clear()}); gilt für alle Buchungen als Wert {@code null}. */
		private boolean cleared;

		private Field(Function<Booking, T> getter, BiConsumer<Booking, T> setter, T blank) {
			this.getter = getter;
			this.setter = setter;
			this.blank = blank;
			this.common = commonValue();
		}

		/** Aus dem gezeigten Stand ({@code shown}): Reste einer freien Buchung zählen nicht. */
		private Optional<T> commonValue() {
			if (shown.isEmpty()) {
				return Optional.empty();
			}
			T first = getter.apply(shown.get(0));
			boolean allEqual = shown.stream().allMatch(booking -> Objects.equals(first, getter.apply(booking)));
			return allEqual ? Optional.ofNullable(first) : Optional.empty();
		}

		/** Der Wert, den alle Buchungen haben; leer, wenn sie sich unterscheiden. */
		public Optional<T> common() {
			return common;
		}

		/**
		 * Meldet den aktuellen Inhalt des Dialogfelds. {@code null} (Feld leer oder unbestimmt) sowie der bisherige
		 * gemeinsame Wert zählen als nicht geändert und nehmen eine frühere Eingabe zurück.
		 */
		public void change(T value) {
			boolean untouched = value == null || common.map(value::equals).orElse(false) || (common.isEmpty() && value.equals(blank));
			pending = untouched ? null : value;
			cleared = false;
		}

		/**
		 * Leert das Feld bewusst: Der Wert wird bei allen Buchungen {@code null}. Nötig, weil {@code null} in
		 * {@link #change} "nicht geändert" heißt (gedacht für Daten, die man löschen kann). Eine spätere
		 * {@link #change}-Eingabe nimmt das Leeren zurück.
		 */
		public void clear() {
			pending = null;
			cleared = true;
		}

		/** Ob alle Buchungen im Feld keinen Wert haben ({@code null}); bei Datumsfeldern "leer", nicht "verschieden". */
		public boolean allEmpty() {
			return shown.stream().allMatch(booking -> getter.apply(booking) == null);
		}

		private boolean changed() {
			return pending != null || cleared;
		}

		/** Der Wert der Buchung nach dem Übernehmen. */
		private T valueAfter(Booking booking) {
			return changed() ? pending : getter.apply(booking);
		}

		private void applyTo(Booking booking) {
			if (cleared) {
				setter.accept(booking, null);
			} else if (pending != null) {
				setter.accept(booking, pending);
			}
		}
	}
}
