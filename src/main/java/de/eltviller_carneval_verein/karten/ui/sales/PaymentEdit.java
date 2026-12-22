package de.eltviller_carneval_verein.karten.ui.sales;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import de.eltviller_carneval_verein.karten.model.Booking;
import de.eltviller_carneval_verein.karten.model.Payment;
import de.eltviller_carneval_verein.karten.model.PaymentStatus;
import de.eltviller_carneval_verein.karten.model.Payments;
import de.eltviller_carneval_verein.karten.ui.input.InputIssue;
import de.eltviller_carneval_verein.karten.ui.input.NumberInput;
import de.eltviller_carneval_verein.karten.util.MoneyFormat;
import de.eltviller_carneval_verein.karten.util.PaymentState;
import de.eltviller_carneval_verein.karten.validation.EntityLabels;
import de.eltviller_carneval_verein.karten.validation.ValidationIssue;

/**
 * Die Tabelle der Zahlungen im Sitz-Dialog (KARV-199), ohne JavaFX. {@link SeatBulkEdit} erzeugt sie und überträgt sie
 * mit den übrigen Feldern; bis dahin ändert sie keine Buchung.
 *
 * <p>
 * Bei <strong>einem Sitz</strong> zeigt sie die Zahlungen der Buchung, alle bearbeitbar; ein negativer Betrag ist eine
 * Erstattung. Eine Zahlung ohne Betrag (aus v1.1) zeigt den Preis beim Öffnen und bleibt ohne Betrag, solange ihr
 * Betrag nicht geändert wird. Bei <strong>mehreren Sitzen</strong> beginnt sie leer und nimmt nur neue Zahlungen mit
 * positivem Betrag auf, die {@link Payments#plan} auf die Sitze verteilt.
 *
 * <p>
 * Den Preis je Buchung nach dem Übernehmen gibt der Aufrufer mit, denn er kann im selben Schritt geändert werden.
 * Vorschau und Übernehmen verteilen in derselben Reihenfolge; sie steht beim Öffnen fest.
 */
public final class PaymentEdit {

	/**
	 * Eine Zeile der Tabelle.
	 *
	 * @param id           Kennung der vorhandenen Zahlung; {@code null}: neu
	 * @param amount       der gezeigte Betrag in Cent; {@code null}: leer oder nicht lesbar
	 * @param amountEdited ob der Betrag vom Ausgang abweicht (bei einer neuen Zeile: ob einer dasteht)
	 * @param unreadable   der getippte Text, wenn er keine Zahl ist, sonst {@code null}
	 */
	public record Row(String id, PaymentStatus method, Integer amount, LocalDate date, boolean amountEdited, String unreadable) {

		private boolean isNew() {
			return id == null;
		}
	}

	private final List<Booking> bookings;
	private final boolean single;
	private final boolean severalPresentations;
	/** Der gezeigte Preis je Buchung vor einer Änderung im Dialog: der Betrag einer Zahlung ohne Betrag. */
	private final ToIntFunction<Booking> priceShown;
	/**
	 * Bei mehreren Sitzen die Reihenfolge der Verteilung ({@link Payments#DISTRIBUTION_ORDER}) als Stellen in
	 * {@code bookings}. Beim Übernehmen darf sie nicht neu entstehen: Eine freie Buchung mit Resten bekommt dabei eine neue
	 * Kennung.
	 */
	private final List<Integer> order;
	/** Bei einem Sitz der gezeigte Preis beim Öffnen. */
	private final int priceBefore;
	/** Bei einem Sitz die Zahlungen beim Öffnen, je Kennung. */
	private final Map<String, Payment> before = new LinkedHashMap<>();
	private final List<Row> rows = new ArrayList<>();

	PaymentEdit(List<Booking> bookings, ToIntFunction<Booking> priceShown) {
		this.bookings = List.copyOf(bookings);
		this.priceShown = priceShown;
		single = bookings.size() == 1;
		severalPresentations = bookings.stream().map(Booking::getParent).distinct().count() > 1;
		order = IntStream.range(0, bookings.size()).boxed().sorted(Comparator.comparing(bookings::get, Payments.DISTRIBUTION_ORDER)).toList();
		priceBefore = single ? priceShown.applyAsInt(bookings.get(0)) : 0;
		if (single) {
			bookings.get(0).getPayments().forEach(payment -> before.put(payment.getId(), payment));
			rows.addAll(rowsBefore());
		}
	}

	private List<Row> rowsBefore() {
		return before.values().stream()
				.map(payment -> new Row(payment.getId(), payment.getMethod(), amountBefore(payment.getId()), payment.getDate(), false, null)).toList();
	}

	/** Der Betrag, den die Zeile beim Öffnen zeigte; {@code null} bei einer neuen. */
	private Integer amountBefore(String id) {
		Payment payment = before.get(id);
		if (payment == null) {
			return null;
		}
		return payment.getAmount() != null ? payment.getAmount() : Integer.valueOf(priceBefore);
	}

	// ---- Zeilen ----

	public List<Row> rows() {
		return List.copyOf(rows);
	}

	/** Hängt eine neue Zeile an: bar, {@code today}, mit dem Vorschlag als Betrag (bei 0 oder weniger leer). */
	public void add(LocalDate today, int suggestion) {
		Integer amount = suggestion > 0 ? suggestion : null;
		rows.add(new Row(null, PaymentStatus.CASH, amount, today, amount != null, null));
	}

	public void setMethod(int index, PaymentStatus method) {
		Row row = rows.get(index);
		rows.set(index, new Row(row.id(), method, row.amount(), row.date(), row.amountEdited(), row.unreadable()));
	}

	/** Setzt das Datum; {@code null}: keines. */
	public void setDate(int index, LocalDate date) {
		Row row = rows.get(index);
		rows.set(index, new Row(row.id(), row.method(), row.amount(), date, row.amountEdited(), row.unreadable()));
	}

	/**
	 * Setzt den Betrag aus dem Text des Feldes (Euro). Ein Text, der keine Zahl ist, macht die Zeile fehlerhaft
	 * ({@link #rowError}), er gilt nie als "ohne Betrag".
	 */
	public void setAmountText(int index, String text) {
		Row row = rows.get(index);
		OptionalDouble euros = NumberInput.parseDecimal(text);
		Integer amount = euros.isPresent() ? MoneyFormat.toCents(euros.getAsDouble()) : null;
		String unreadable = euros.isPresent() || text == null || text.isBlank() ? null : text.trim();
		boolean edited = unreadable != null || !Objects.equals(amount, amountBefore(row.id()));
		rows.set(index, new Row(row.id(), row.method(), amount, row.date(), edited, unreadable));
	}

	public void remove(int index) {
		rows.remove(index);
	}

	public boolean hasChanges() {
		return !rows.equals(rowsBefore());
	}

	/**
	 * Warum sich die Zeile nicht übernehmen lässt: unlesbarer Betrag, bei einer neuen Zeile oder einem geänderten Betrag
	 * leer oder 0, bei mehreren Sitzen auch negativ. Eine vorhandene Zahlung über 0 € oder ohne Betrag ist kein Fehler,
	 * solange nur Art oder Datum geändert werden.
	 *
	 * @param label Bezeichnung des Feldes für die Meldung
	 */
	public Optional<ValidationIssue> rowError(int index, String label) {
		Row row = rows.get(index);
		if (row.unreadable() != null) {
			return Optional.of(InputIssue.NOT_A_NUMBER.toIssue(label, row.unreadable()));
		}
		if (!row.isNew() && !row.amountEdited()) {
			return Optional.empty();
		}
		if (row.amount() == null || row.amount() == 0) {
			return Optional.of(InputIssue.ZERO_AMOUNT.toIssue(label));
		}
		return !single && row.amount() < 0 ? Optional.of(InputIssue.NEGATIVE_AMOUNT.toIssue(label)) : Optional.empty();
	}

	// ---- Ein Sitz ----

	/** Der Stand mit den Zeilen der Tabelle ({@link PaymentState}); eine Zeile ohne lesbaren Betrag zählt nicht. */
	public String state(boolean reserved, int priceCents) {
		List<Payment> payments = rows.stream().filter(row -> row.amount() != null)
				.map(row -> new Payment(row.id(), row.method(), isAmountless(row) ? null : row.amount(), row.date())).toList();
		return PaymentState.text(reserved, priceCents, payments, priceBefore);
	}

	private boolean isAmountless(Row row) {
		return !row.isNew() && !row.amountEdited() && before.get(row.id()).getAmount() == null;
	}

	/** Der offene Rest als Vorschlag für eine neue Zeile; 0 oder negativ, wenn nichts offen ist. */
	public int suggestionSingle(int priceCents) {
		return toInt(priceCents - enteredCents());
	}

	// ---- Mehrere Sitze ----

	/** "bezahlt X von Y": was schon gezahlt ist und die Summe der Preise, ohne die neuen Zeilen. */
	public String header(ToIntFunction<Booking> price) {
		return "bezahlt " + MoneyFormat.formatCents(bookings.stream().mapToLong(this::paidShown).sum()) + " von "
				+ MoneyFormat.formatCents(bookings.stream().mapToLong(price::applyAsInt).sum());
	}

	/** Gezahlt wie {@link Booking#getPaidCents()}, eine Zahlung ohne Betrag aber mit dem gezeigten Preis. */
	private int paidShown(Booking booking) {
		return booking.getPayments().stream()
				.mapToInt(payment -> payment.getAmount() != null ? payment.getAmount() : priceShown.applyAsInt(booking)).sum();
	}

	/** Die offenen Reste über 0 abzüglich der neuen Zeilen, mindestens 0. */
	public int suggestionBulk(ToIntFunction<Booking> price) {
		Payments.Plan plan = plan(price);
		return toInt(Math.max(0, plan.openCents() - plan.enteredCents()));
	}

	/** Wie verteilt wird: "A1-3 Bar 15,00 · A1-4 Bar 5,00 + Karte 10,00"; leer ohne Beträge. */
	public String preview(ToIntFunction<Booking> price) {
		Map<Booking, List<Payments.Share>> byBooking = plan(price).shares().stream()
				.collect(Collectors.groupingBy(Payments.Share::booking, LinkedHashMap::new, Collectors.toList()));
		return byBooking.entrySet().stream().map(entry -> place(entry.getKey()) + " " + entry.getValue().stream()
				.map(share -> share.entry().method().getDisplayName() + " " + MoneyFormat.formatAmount(share.amount()))
				.collect(Collectors.joining(" + "))).collect(Collectors.joining(" · "));
	}

	/**
	 * Der Platz in Kurzform: Tisch und Sitz ("A3-2"), bei Buchungen aus mehreren Vorstellungen mit deren Namen davor wie in
	 * {@link SeatListSummary#tooltip} ("Freitag, A3-2"), denn denselben Platz gibt es an jedem Abend.
	 */
	private String place(Booking booking) {
		String place = TableLabel.placeOf(booking) + "-" + booking.getSeatNumber();
		String named = booking.isUnassigned() ? EntityLabels.UNASSIGNED_TEXT + " (bisher " + place + ")" : place;
		return severalPresentations ? SeatListSummary.nameOf(booking.getParent()) + ", " + named : named;
	}

	/** Die Meldung, wenn bei mehreren Sitzen mehr eingetragen als offen ist; bei einem Sitz ist das erlaubt. */
	public Optional<String> applyError(ToIntFunction<Booking> price) {
		if (single) {
			return Optional.empty();
		}
		Payments.Plan plan = plan(price);
		return plan.exceedsOpen() ? Optional.of("Es sind nur " + MoneyFormat.formatCents(plan.openCents()) + " offen.") : Optional.empty();
	}

	/** Verteilt die Zeilen mit einem Betrag über 0; die übrigen sind Fehler ({@link #rowError}) und zählen nicht. */
	private Payments.Plan plan(ToIntFunction<Booking> price) {
		return Payments.plan(inOrder(bookings), entries(), booking -> price.applyAsInt(booking) - paidShown(booking));
	}

	/** Die Buchungen oder ihre Kopien (gleiche Stellen wie {@code bookings}) in der beim Öffnen festgelegten Reihenfolge. */
	private List<Booking> inOrder(List<Booking> targets) {
		return order.stream().map(targets::get).toList();
	}

	private List<Payments.Entry> entries() {
		return rows.stream().filter(row -> row.amount() != null && row.amount() > 0)
				.map(row -> new Payments.Entry(row.method(), row.amount(), row.date())).toList();
	}

	// ---- Übernehmen ----

	/**
	 * Vor jeder Änderung an den Buchungen zu rufen, damit nichts halb übernommen wird.
	 *
	 * @throws IllegalStateException wenn eine Zeile oder die Summe abgelehnt ist
	 */
	void requireApplicable(ToIntFunction<Booking> price) {
		if (IntStream.range(0, rows.size()).anyMatch(index -> rowError(index, "").isPresent()) || applyError(price).isPresent()) {
			throw new IllegalStateException("Die Zahlungen des Dialogs lassen sich so nicht übernehmen.");
		}
	}

	/**
	 * Überträgt die Tabelle auf die Buchung (oder eine Kopie davon), deren übrige Felder schon übernommen sind. Geändert
	 * werden nur die Zahlungen, deren Zeile geändert oder entfernt ist; was inzwischen dazukam, bleibt. Ist der Betrag
	 * nicht geändert, gilt der, den die Buchung jetzt trägt: Bei einer Preisänderung hat eine Zahlung ohne Betrag gerade
	 * den bisherigen Preis bekommen ({@link Payments#keepAmountlessAtPrice}).
	 */
	void applyTo(Booking booking) {
		for (Row old : rowsBefore()) {
			Optional<Row> kept = rows.stream().filter(row -> old.id().equals(row.id())).findFirst();
			if (kept.isEmpty()) {
				Payments.remove(booking, old.id());
			} else if (!kept.get().equals(old)) {
				change(booking, kept.get());
			}
		}
		rows.stream().filter(Row::isNew).forEach(row -> Payments.add(booking, row.method(), row.amount(), row.date()));
	}

	private static void change(Booking booking, Row row) {
		booking.getPayments().stream().filter(payment -> payment.getId().equals(row.id())).findFirst().ifPresent(
				now -> Payments.change(booking, row.id(), row.method(), row.amountEdited() ? row.amount() : now.getAmount(), row.date()));
	}

	/**
	 * Verteilt die Zeilen auf die Buchungen (oder Kopien davon, an denselben Stellen), deren übrige Felder schon übernommen
	 * sind.
	 */
	void applyBulk(List<Booking> targets) {
		Payments.apply(Payments.plan(inOrder(targets), entries(), Booking::getOpenCents));
	}

	private long enteredCents() {
		return rows.stream().filter(row -> row.amount() != null).mapToLong(Row::amount).sum();
	}

	private static int toInt(long cents) {
		return (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, cents));
	}
}
