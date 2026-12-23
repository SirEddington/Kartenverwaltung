package de.eltviller_carneval_verein.karten.ui.sales;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import de.eltviller_carneval_verein.karten.model.Event;
import de.eltviller_carneval_verein.karten.model.PaymentStatus;
import de.eltviller_carneval_verein.karten.model.Payments;
import de.eltviller_carneval_verein.karten.model.Presentation;
import de.eltviller_carneval_verein.karten.util.MoneyFormat;

class TicketColumnTest {

	private final Event event = new Event();
	private final Presentation first = event.addPresentation("Freitag");
	private final Presentation second = event.addPresentation("Samstag");
	private final TestBookings bookings = new TestBookings();

	private BookingDTO row(Presentation presentation, int table, int seat) {
		return new BookingDTO(event, presentation, bookings.booking(presentation, table, seat));
	}

	private BookingDTO row() {
		return row(first, 1, 1);
	}

	@Test
	void textSpaltenOhneRandUndGrossKlein() {
		BookingDTO a = row();
		a.getBooking().setLastName(" Müller ");
		BookingDTO b = row();
		b.getBooking().setLastName("müller");
		assertEquals(TicketColumn.LAST_NAME.keyOf(a), TicketColumn.LAST_NAME.keyOf(b));
		assertEquals("Müller", TicketColumn.LAST_NAME.textOf(TicketColumn.LAST_NAME.keyOf(a), a));
	}

	@Test
	void leerStehtZuletzt() {
		BookingDTO empty = row();
		BookingDTO filled = row(first, 2, 2);
		filled.getBooking().setLastName("Abel");
		filled.getBooking().setSeatNumber(5);
		filled.getBooking().setPrice(900);
		Payments.add(filled.getBooking(), PaymentStatus.CASH, 900, LocalDate.of(2026, 1, 2));
		filled.getBooking().setReservationDate(LocalDate.of(2026, 1, 2));
		empty.getBooking().setSeatNumber(0);
		for (TicketColumn column : List.of(TicketColumn.LAST_NAME, TicketColumn.SEAT, TicketColumn.PAID_AMOUNT, TicketColumn.RESERVED_ON)) {
			assertSame(TicketColumn.EMPTY, column.keyOf(empty), column.name());
			Comparator<Object> order = column.keyOrder(List.of(first, second));
			assertTrue(order.compare(column.keyOf(filled), TicketColumn.EMPTY) < 0, column.name());
			assertTrue(order.compare(TicketColumn.EMPTY, column.keyOf(filled)) > 0, column.name());
			assertEquals("(leer)", column.textOf(TicketColumn.EMPTY, empty));
		}
		assertEquals("(leer)", TicketColumn.EMPTY.toString());
	}

	@Test
	void ohnePlatzIstEineGruppe() {
		BookingDTO a = row(first, 1, 1);
		a.getBooking().setUnassigned(true);
		BookingDTO b = row(first, 7, 3);
		b.getBooking().setUnassigned(true);
		assertEquals(TicketColumn.TABLE.keyOf(a), TicketColumn.TABLE.keyOf(b));
		assertEquals("Ohne Platz", TicketColumn.TABLE.textOf(TicketColumn.TABLE.keyOf(a), a));
		assertTrue(TicketColumn.TABLE.keyOrder(List.of()).compare(TicketColumn.TABLE.keyOf(a), TicketColumn.TABLE.keyOf(row(first, 2, 1))) < 0);
	}

	@Test
	void sitzNullIstLeer() {
		BookingDTO a = row();
		a.getBooking().setSeatNumber(0);
		assertSame(TicketColumn.EMPTY, TicketColumn.SEAT.keyOf(a));
		a.getBooking().setSeatNumber(4);
		assertEquals(4, TicketColumn.SEAT.keyOf(a));
		assertEquals("4", TicketColumn.SEAT.textOf(4, a));
	}

	@Test
	void vorstellungenInEventReihenfolge() {
		BookingDTO a = row(second, 1, 1);
		BookingDTO b = row(first, 1, 2);
		List<Presentation> order = event.getPresentations();
		Comparator<Object> keys = TicketColumn.PRESENTATION.keyOrder(order);
		assertTrue(keys.compare(TicketColumn.PRESENTATION.keyOf(b), TicketColumn.PRESENTATION.keyOf(a)) < 0);
		assertEquals("Samstag", TicketColumn.PRESENTATION.textOf(TicketColumn.PRESENTATION.keyOf(a), a));
		List<BookingDTO> rows = new ArrayList<>(List.of(a, b));
		rows.sort(TicketColumn.baseOrder(order));
		assertEquals(List.of(b, a), rows);
	}

	@Test
	void zahlungsartAlsText() {
		BookingDTO split = row();
		split.getBooking().setPrice(1800);
		Payments.add(split.getBooking(), PaymentStatus.CASH, 300, LocalDate.of(2026, 1, 2));
		Object bar = TicketColumn.PAYMENT_STATUS.keyOf(split);
		Payments.add(split.getBooking(), PaymentStatus.CARD, 1500, LocalDate.of(2026, 1, 2));
		Object barKarte = TicketColumn.PAYMENT_STATUS.keyOf(split);
		assertEquals("Bar + Karte", TicketColumn.PAYMENT_STATUS.textOf(barKarte, split));
		assertEquals("Zahlungsart", TicketColumn.PAYMENT_STATUS.header());

		BookingDTO free = row();
		free.getBooking().setLastName("Abel");
		free.getBooking().setPrice(0);
		Object freikarte = TicketColumn.PAYMENT_STATUS.keyOf(free);
		free.getBooking().setPrice(1800);
		Object offen = TicketColumn.PAYMENT_STATUS.keyOf(free);
		assertEquals("Freikarte", TicketColumn.PAYMENT_STATUS.textOf(freikarte, free));
		assertEquals("Offen", TicketColumn.PAYMENT_STATUS.textOf(offen, free));

		List<Object> keys = new ArrayList<>(List.of(offen, barKarte, freikarte, bar));
		keys.sort(TicketColumn.PAYMENT_STATUS.keyOrder(List.of()));
		assertEquals(List.of("Bar", "Bar + Karte", "Freikarte", "Offen"), keys, "nach dem angezeigten Text");
	}

	@Test
	void standSortiertNachText() {
		BookingDTO row = row();
		row.getBooking().setPrice(1800);
		assertEquals("Frei", TicketColumn.PAYMENT_STATE.keyOf(row));
		row.getBooking().setLastName("Abel");
		Object reserved = TicketColumn.PAYMENT_STATE.keyOf(row);
		Payments.add(row.getBooking(), PaymentStatus.CARD, 1500, LocalDate.of(2026, 1, 2));
		Object open = TicketColumn.PAYMENT_STATE.keyOf(row);
		assertEquals("Noch 3,00 € offen", TicketColumn.PAYMENT_STATE.textOf(open, row));
		Payments.payRest(row.getBooking(), PaymentStatus.CASH, LocalDate.of(2026, 1, 2));
		Object paid = TicketColumn.PAYMENT_STATE.keyOf(row);

		List<Object> keys = new ArrayList<>(List.of(reserved, open, paid));
		keys.sort(TicketColumn.PAYMENT_STATE.keyOrder(List.of()));
		assertEquals(List.of("Bezahlt", "Noch 3,00 € offen", "Reserviert"), keys);
	}

	@Test
	void jaVorNein() {
		BookingDTO a = row();
		a.getBooking().setWheelchairAccessible(true);
		Comparator<Object> order = TicketColumn.WHEELCHAIR.keyOrder(List.of());
		assertTrue(order.compare(TicketColumn.WHEELCHAIR.keyOf(a), TicketColumn.WHEELCHAIR.keyOf(row())) < 0);
		assertEquals("Ja", TicketColumn.WHEELCHAIR.textOf(true, a));
		assertEquals("Nein", TicketColumn.COLLECTED.textOf(false, a));
	}

	@Test
	void preisAlsEuroText() {
		BookingDTO a = row();
		a.getBooking().setPrice(1250);
		Object key = TicketColumn.PRICE.keyOf(a);
		assertEquals(1250, key);
		assertEquals(MoneyFormat.formatCents(1250), TicketColumn.PRICE.textOf(key, a));
		assertTrue(TicketColumn.PRICE.keyOrder(List.of()).compare(900, 1250) < 0);
	}

	@Test
	void datumAlsTTMMJJJJ() {
		BookingDTO a = row();
		Payments.add(a.getBooking(), PaymentStatus.CASH, 900, LocalDate.of(2026, 1, 2));
		Payments.add(a.getBooking(), PaymentStatus.CASH, 100, LocalDate.of(2026, 2, 3)); // das späteste Datum gilt (KARV-199)
		Object key = TicketColumn.PAID_ON.keyOf(a);
		assertEquals("03.02.2026", TicketColumn.PAID_ON.textOf(key, a));
		assertTrue(TicketColumn.PAID_ON.keyOrder(List.of()).compare(LocalDate.of(2026, 1, 1), key) < 0);
	}

	@Test
	void bezahltOhneZahlungIstLeer() {
		BookingDTO row = row();
		assertSame(TicketColumn.EMPTY, TicketColumn.PAID_AMOUNT.keyOf(row));
		assertSame(TicketColumn.EMPTY, TicketColumn.PAID_ON.keyOf(row));
		Payments.add(row.getBooking(), PaymentStatus.CARD, 1800, LocalDate.of(2026, 1, 2));
		Payments.add(row.getBooking(), PaymentStatus.CASH, -300, LocalDate.of(2026, 1, 2));
		assertEquals(1500, TicketColumn.PAID_AMOUNT.keyOf(row), "die Summe der Zahlungen");
	}

	@Test
	void namenStabil() {
		assertEquals(TicketColumn.LAST_NAME, TicketColumn.valueOf("LAST_NAME"));
		assertEquals("Nachname", TicketColumn.LAST_NAME.header());
		assertEquals(TicketColumn.PAYMENT_STATUS, TicketColumn.valueOf("PAYMENT_STATUS"));
		assertEquals(TicketColumn.PAYMENT_STATE, TicketColumn.valueOf("PAYMENT_STATE"));
		assertEquals(17, TicketColumn.values().length);
	}

	/** Die Spalten der Tabelle: dieselben Überschriften in derselben Reihenfolge, alle sichtbar. */
	@Test
	void fxmlZeigtDieselbenSpalten() throws Exception {
		List<String> headers = new ArrayList<>();
		try (InputStream fxml = TicketColumn.class.getResourceAsStream("/de/eltviller_carneval_verein/karten/ui/TicketTableView.fxml")) {
			NodeList columns = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(fxml).getElementsByTagName("TreeTableColumn");
			for (int i = 0; i < columns.getLength(); i++) {
				Element column = (Element) columns.item(i);
				if (!column.getAttribute("fx:id").equals("colTree")) { // die Spalte mit dem Pfeil der Gruppen
					assertNotEquals("false", column.getAttribute("visible"), column.getAttribute("fx:id"));
					headers.add(column.getAttribute("text"));
				}
			}
		}
		assertEquals(Arrays.stream(TicketColumn.values()).map(TicketColumn::header).toList(), headers);
	}

	@Test
	void textOrdnungOhneGrossKlein() {
		Comparator<Object> order = TicketColumn.CATEGORY.keyOrder(List.of());
		assertTrue(order.compare("a", "b") < 0);
		assertTrue(order.compare("ä", "b") < 0);
	}

}
