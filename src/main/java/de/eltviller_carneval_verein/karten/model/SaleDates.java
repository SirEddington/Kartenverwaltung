package de.eltviller_carneval_verein.karten.model;

import java.time.LocalDate;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Setzt Reservierungs- und Abholdatum einer {@link Booking Buchung} beim Setzen der Aktion. Jede Stelle, die Nachname,
 * Preis oder "abgeholt" ändert, führt die Änderung über {@link #change} aus. Zahlungen ändert {@link Payments}; ihr
 * Datum steht an der Zahlung.
 *
 * <p>
 * Die Regeln: Wechselt eine Aktion von "nein" auf "ja" (reserviert, abgeholt), wird das zugehörige Datum auf den
 * heutigen Tag gesetzt und ein vorhandenes überschrieben. Wird die Aktion zurückgenommen oder ändert sich nichts (nur
 * der Vorname), bleiben die Daten unberührt; eine Warnung des Validators meldet ein Datum ohne Aktion. Ändert die
 * Änderung selbst ein Datum (der Nutzer tippt es im selben Schritt), gilt dieses.
 *
 * <p>
 * Ändert sich der geltende Preis, bekommt eine Zahlung ohne Betrag (aus v1.1) den bisherigen Preis als Betrag
 * ({@link Payments#keepAmountlessAtPrice}); sonst wanderte ihr Betrag still mit. Deshalb laufen auch Preisänderungen
 * über {@link #change}.
 *
 * <p>
 * Die Setter von {@link Booking} tun das nicht selbst, denn Jackson ruft sie beim Laden auf: Ältere Dateien bekämen
 * sonst beim Laden den heutigen Tag.
 */
public final class SaleDates {

	private SaleDates() {
	}

	/** Führt {@code edit} aus und setzt dabei fällige Daten auf den heutigen Tag. */
	public static void change(Booking booking, Consumer<Booking> edit) {
		change(booking, edit, LocalDate.now());
	}

	/** Wie {@link #change(Booking, Consumer)}, mit einem festen "heute" (für Tests). */
	public static void change(Booking booking, Consumer<Booking> edit, LocalDate today) {
		boolean wasReserved = booking.isReserved();
		boolean wasCollected = booking.isCollected();
		LocalDate reservationDate = booking.getReservationDate();
		LocalDate collectionDate = booking.getCollectionDate();
		int price = booking.getEffectivePrice();

		edit.accept(booking);

		Payments.keepAmountlessAtPrice(booking, price);
		if (!wasReserved && booking.isReserved() && Objects.equals(reservationDate, booking.getReservationDate())) {
			booking.setReservationDate(today);
		}
		if (!wasCollected && booking.isCollected() && Objects.equals(collectionDate, booking.getCollectionDate())) {
			booking.setCollectionDate(today);
		}
	}
}
