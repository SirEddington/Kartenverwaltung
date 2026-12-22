package de.eltviller_carneval_verein.karten.model;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;

/**
 * Die Wege, auf denen sich die Zahlungen einer {@link Booking Buchung} ändern (KARV-199), und die Verteilung gemeinsamer
 * Zahlungen auf mehrere Sitze. Änderungen laufen hierüber und nicht über Setter, die Jackson beim Laden ruft. Jede
 * Änderung ersetzt die ganze Liste ({@link Booking#setPayments}).
 */
public final class Payments {

	private Payments() {
	}

	// Einzelne Buchung -->
	/**
	 * Hängt eine neue Zahlung mit neuer Kennung an. Die Kennung {@code "v1"} bleibt den umgewandelten Zahlungen aus v1.1
	 * vorbehalten.
	 *
	 * @throws IllegalArgumentException bei {@link PaymentStatus#NONE}
	 */
	public static Payment add(Booking booking, PaymentStatus method, int amount, LocalDate date) {
		requireMethod(method);
		Payment payment = new Payment(Payment.newId(), method, amount, date);
		List<Payment> changed = new ArrayList<>(booking.getPayments());
		changed.add(payment);
		booking.setPayments(changed);
		return payment;
	}

	/** Zahlt den offenen Rest in einer Zahlung; {@code false} und keine Änderung, wenn nichts offen ist. */
	public static boolean payRest(Booking booking, PaymentStatus method, LocalDate today) {
		int open = booking.getOpenCents();
		if (open <= 0) {
			return false;
		}
		add(booking, method, open, today);
		return true;
	}

	/** Ändert die Art der Zahlung, wenn es genau eine gibt; sonst {@code false} und keine Änderung. */
	public static boolean changeOnlyMethod(Booking booking, PaymentStatus method) {
		requireMethod(method);
		if (booking.getPayments().size() != 1) {
			return false;
		}
		Payment only = booking.getPayments().get(0);
		booking.setPayments(List.of(only.with(method, only.getAmount(), only.getDate())));
		return true;
	}

	/** Entfernt alle Zahlungen. */
	public static void removeAll(Booking booking) {
		booking.setPayments(List.of());
	}

	/** Entfernt die Zahlung mit der Kennung; {@code false}, wenn es sie nicht gibt. */
	public static boolean remove(Booking booking, String id) {
		List<Payment> changed = new ArrayList<>(booking.getPayments());
		if (!changed.removeIf(payment -> payment.getId().equals(id))) {
			return false;
		}
		booking.setPayments(changed);
		return true;
	}

	/** Setzt Art, Betrag und Datum der Zahlung mit der Kennung (sie bleibt); {@code false}, wenn es sie nicht gibt. */
	public static boolean change(Booking booking, String id, PaymentStatus method, Integer amount, LocalDate date) {
		requireMethod(method);
		List<Payment> changed = new ArrayList<>(booking.getPayments());
		for (int i = 0; i < changed.size(); i++) {
			if (changed.get(i).getId().equals(id)) {
				changed.set(i, changed.get(i).with(method, amount, date));
				booking.setPayments(changed);
				return true;
			}
		}
		return false;
	}

	/**
	 * Hält Zahlungen ohne Betrag beim bisherigen Preis fest, wenn sich der geltende Preis geändert hat: Jede bekommt
	 * {@code previousPrice} als Betrag. Gleicher Preis: keine Änderung. Wird nach dem Setzen des neuen Preises gerufen.
	 */
	public static void keepAmountlessAtPrice(Booking booking, int previousPrice) {
		if (booking.getEffectivePrice() == previousPrice) {
			return;
		}
		List<Payment> changed = new ArrayList<>(booking.getPayments());
		boolean any = false;
		for (int i = 0; i < changed.size(); i++) {
			Payment payment = changed.get(i);
			if (payment.getAmount() == null) {
				changed.set(i, payment.with(payment.getMethod(), previousPrice, payment.getDate()));
				any = true;
			}
		}
		if (any) {
			booking.setPayments(changed);
		}
	}

	private static void requireMethod(PaymentStatus method) {
		if (method == null || method == PaymentStatus.NONE) {
			throw new IllegalArgumentException("Eine Zahlung braucht eine Zahlungsart.");
		}
	}
	// <-- Einzelne Buchung

	// Gemeinsam bezahlen -->
	/** Eine eingetragene Zahlung des Dialogs, noch nicht auf Sitze verteilt. */
	public record Entry(PaymentStatus method, int amount, LocalDate date) {
	}

	/** Der Teil einer eingetragenen Zahlung, den eine Buchung bekommt. */
	public record Share(Booking booking, Entry entry, int amount) {
	}

	/**
	 * Die Verteilung: die Teile in der Reihenfolge ihrer Entstehung, die Summe der offenen Reste, die Summe der
	 * eingetragenen Beträge und der Rest, der je Buchung nach der Verteilung offen bleibt.
	 */
	public record Plan(List<Share> shares, long openCents, long enteredCents, Map<Booking, Integer> rests) {

		/** Ob mehr eingetragen ist, als offen ist; dann lässt sich der Plan nicht anwenden. */
		public boolean exceedsOpen() {
			return enteredCents > openCents;
		}

		/** Der Rest, der der Buchung nach dem Anwenden offen bleibt; 0, wenn bei ihr nichts offen war. */
		public int restOf(Booking booking) {
			return rests.getOrDefault(booking, 0);
		}
	}

	/**
	 * Die Reihenfolge, in der Buchungen gemeinsame Zahlungen bekommen: zuerst die mit Sitz nach
	 * {@link Booking#PLACE_ORDER}, bei gleichem Platz (etwa an mehreren Abenden) nach Kennung, danach die ohne Platz nach
	 * Kennung; "ohne Platz" ist auch eine Buchung, die noch die Kennung ihres früheren Sitzes trägt ({@link BookingSync}).
	 * Sie hängt an der Kennung, und die kann sich ändern ({@link Booking#clearLeftovers()}): Wer die Verteilung erst zeigt
	 * und dann anwendet, sortiert einmal und behält diese Reihenfolge.
	 */
	public static final Comparator<Booking> DISTRIBUTION_ORDER = Comparator.comparing(Payments::withoutPlace)
			.thenComparing((a, b) -> withoutPlace(a) || withoutPlace(b) ? 0 : Booking.PLACE_ORDER.compare(a, b))
			.thenComparing(Booking::getId);

	private static boolean withoutPlace(Booking booking) {
		return booking.isUnassigned() || booking.getSeatId() == null;
	}

	/**
	 * Verteilt die Zahlungen auf die Buchungen mit offenem Rest, in der Reihenfolge der Liste (siehe
	 * {@link #DISTRIBUTION_ORDER}); Buchungen mit offen {@code <= 0} bekommen nichts. Jede Zahlung füllt die Reste der
	 * Reihe nach; reicht sie nicht, setzt die nächste dort fort. Ändert nichts an den Buchungen.
	 *
	 * @param open der offene Rest je Buchung in Cent; {@link Booking#getOpenCents} oder der nach einer noch nicht
	 *             übernommenen Preisänderung
	 * @throws IllegalArgumentException bei einem Betrag {@code <= 0}: Eine Erstattung lässt sich nicht verteilen, und sie
	 *                                  senkte die eingetragene Summe, gegen die {@link Plan#exceedsOpen()} prüft
	 */
	public static Plan plan(List<Booking> bookings, List<Entry> entries, ToIntFunction<Booking> open) {
		if (entries.stream().anyMatch(entry -> entry.amount() <= 0)) {
			throw new IllegalArgumentException("Gemeinsam bezahlen geht nur mit Beträgen über 0.");
		}
		List<Booking> receiving = new ArrayList<>();
		Map<Booking, Integer> rests = new IdentityHashMap<>();
		long openCents = 0;
		for (Booking booking : bookings) {
			int rest = open.applyAsInt(booking);
			if (rest > 0) {
				receiving.add(booking);
				rests.put(booking, rest);
				openCents += rest;
			}
		}

		List<Share> shares = new ArrayList<>();
		long enteredCents = 0;
		int next = 0;
		for (Entry entry : entries) {
			enteredCents += entry.amount();
			int remaining = entry.amount();
			while (remaining > 0 && next < receiving.size()) {
				Booking booking = receiving.get(next);
				int part = Math.min(remaining, rests.get(booking));
				shares.add(new Share(booking, entry, part));
				rests.merge(booking, -part, Integer::sum);
				remaining -= part;
				if (rests.get(booking) == 0) {
					next++;
				}
			}
		}
		return new Plan(List.copyOf(shares), openCents, enteredCents, rests);
	}

	/**
	 * Legt je Teil eine Zahlung mit eigener Kennung an, mit Art und Datum der eingetragenen Zahlung.
	 *
	 * @throws IllegalStateException wenn mehr eingetragen ist, als offen ist ({@link Plan#exceedsOpen()})
	 */
	public static void apply(Plan plan) {
		if (plan.exceedsOpen()) {
			throw new IllegalStateException("Es ist mehr eingetragen, als offen ist.");
		}
		for (Share share : plan.shares()) {
			add(share.booking(), share.entry().method(), share.amount(), share.entry().date());
		}
	}
	// <-- Gemeinsam bezahlen
}
