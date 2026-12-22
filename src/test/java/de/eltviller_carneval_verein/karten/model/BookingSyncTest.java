package de.eltviller_carneval_verein.karten.model;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import de.eltviller_carneval_verein.karten.model.BookingSync.Report;
import de.eltviller_carneval_verein.karten.repository.JsonMapperFactory;
import de.eltviller_carneval_verein.karten.validation.PresentationValidator;

class BookingSyncTest {

	/** Bestuhlung mit Reihe "A": Tisch 1 (Sitze 1, 2) und Tisch 2 (Sitze 1, 2) = 4 Sitze. */
	private static SeatingPlan newPlan() {
		Hall hall = new Hall();
		return planWithRowA(hall, 2, 2);
	}

	private static SeatingPlan planWithRowA(Hall hall, int tableCount, int seatsPerTable) {
		SeatingPlan plan = hall.addSeatingPlan();
		TableRow row = plan.addRow();
		row.setLabel("A");
		plan.fillRow(row, tableCount, seatsPerTable);
		return plan;
	}

	private static Presentation newPresentation(SeatingPlan plan) {
		Presentation presentation = new Presentation();
		presentation.setSeatingPlanId(plan.getId());
		return presentation;
	}

	private static Seat seat(SeatingPlan plan, int tableNumber, int seatNumber) {
		for (Table table : plan.getTables()) {
			if (table.getTableNumber() == tableNumber) {
				for (Seat seat : table.getSeats()) {
					if (seat.getSeatNumber() == seatNumber) {
						return seat;
					}
				}
			}
		}
		throw new IllegalArgumentException("Kein Sitz " + tableNumber + "/" + seatNumber);
	}

	private static Booking bookingOf(Presentation presentation, Seat seat) {
		return presentation.getBookings().stream().filter(b -> seat.getId().equals(b.getSeatId())).findFirst()
				.orElse(null);
	}

	/** Eine Buchung mit Momentaufnahme eines Platzes, der in keiner Bestuhlung stehen muss. */
	private static Booking snapshotBooking(Presentation presentation, String rowLabel, int tableNumber,
			int seatNumber) {
		Booking booking = presentation.addBooking();
		booking.setSeatId("alt-" + rowLabel + tableNumber + "-" + seatNumber);
		booking.setRowLabel(rowLabel);
		booking.setTableNumber(tableNumber);
		booking.setSeatNumber(seatNumber);
		return booking;
	}

	@Test
	void sync_legt_fuer_jeden_Sitz_eine_leere_Buchung_an() {
		SeatingPlan plan = newPlan();
		plan.getTables().get(0).setCategory("Parkett");
		seat(plan, 2, 2).setWheelchairAccessible(true);
		Presentation presentation = newPresentation(plan);

		Report report = Syncs.sync(presentation, plan);

		assertEquals(new Report(0, 4, 0, 0), report);
		assertEquals(4, presentation.getBookings().size());
		assertFalse(presentation.isPlanMissing());
		Set<String> seatIds = new HashSet<>();
		for (Seat seat : plan.getSeats()) {
			Booking booking = bookingOf(presentation, seat);
			assertNotNull(booking);
			assertSame(presentation, booking.getParent());
			assertEquals("A", booking.getRowLabel());
			assertEquals(seat.getParent().getTableNumber(), booking.getTableNumber());
			assertEquals(seat.getSeatNumber(), booking.getSeatNumber());
			assertEquals(seat.getParent().getCategory(), booking.getCategory());
			assertEquals(seat.isWheelchairAccessible(), booking.isWheelchairAccessible());
			assertFalse(booking.hasData());
			assertFalse(booking.isUnassigned());
			seatIds.add(booking.getSeatId());
		}
		assertEquals(4, seatIds.size());
	}

	@Test
	void zweiter_sync_aendert_nichts_und_zaehlt_alle_als_getroffen() {
		SeatingPlan plan = newPlan();
		Presentation presentation = newPresentation(plan);
		Syncs.sync(presentation, plan);
		List<Booking> before = List.copyOf(presentation.getBookings());

		Report report = Syncs.sync(presentation, plan);

		assertEquals(new Report(4, 0, 0, 0), report);
		assertEquals(before, presentation.getBookings());
	}

	@Test
	void sync_folgt_dem_Sitz_beim_Umnummerieren() {
		SeatingPlan plan = newPlan();
		Presentation presentation = newPresentation(plan);
		Syncs.sync(presentation, plan);
		Seat seat = seat(plan, 2, 1);
		Booking booking = bookingOf(presentation, seat);
		booking.setLastName("Müller");
		String seatId = booking.getSeatId();

		seat.getParent().setTableNumber(7);
		Report report = Syncs.sync(presentation, plan);

		assertEquals(new Report(4, 0, 0, 0), report);
		assertEquals(4, presentation.getBookings().size());
		assertSame(booking, bookingOf(presentation, seat));
		assertEquals(seatId, booking.getSeatId());
		assertEquals("Müller", booking.getLastName());
		assertEquals(7, booking.getTableNumber());
		assertFalse(booking.isUnassigned());
	}

	@Test
	void wechsel_uebertraegt_ueber_die_Momentaufnahme() {
		Hall hall = new Hall();
		SeatingPlan newPlan = planWithRowA(hall, 3, 2);
		Presentation presentation = new Presentation();
		presentation.setSeatingPlanId("alte-bestuhlung");
		Booking booking = snapshotBooking(presentation, "A", 3, 2);
		booking.setLastName("Meier");
		booking.setPrice(1800);
		String oldSeatId = booking.getSeatId();

		Report report = Syncs.switchPlan(presentation, newPlan);

		assertEquals(newPlan.getId(), presentation.getSeatingPlanId());
		assertEquals(6, presentation.getBookings().size());
		assertSame(booking, bookingOf(presentation, seat(newPlan, 3, 2)));
		assertNotEquals(oldSeatId, booking.getSeatId());
		assertEquals("Meier", booking.getLastName());
		assertEquals(Integer.valueOf(1800), booking.getPrice());
		assertFalse(booking.isUnassigned());
		assertEquals(new Report(1, 5, 0, 0), report);
	}

	@Test
	void wechsel_laesst_Buchung_mit_Daten_ohne_Treffer_ohne_Platz() {
		SeatingPlan plan = newPlan();
		Presentation presentation = newPresentation(plan);
		Syncs.sync(presentation, plan);
		Booking lost = snapshotBooking(presentation, "Z", 9, 9);
		lost.setLastName("Schmidt");

		Report report = Syncs.sync(presentation, plan);

		assertTrue(presentation.getBookings().contains(lost));
		assertTrue(lost.isUnassigned());
		assertEquals("Schmidt", lost.getLastName());
		assertEquals(new Report(4, 0, 0, 1), report);
		assertEquals(5, presentation.getBookings().size());
	}

	@Test
	void unassigned_wird_bei_jedem_Lauf_neu_gesetzt() {
		SeatingPlan plan = newPlan();
		Presentation presentation = newPresentation(plan);
		Booking lost = snapshotBooking(presentation, "A", 5, 1);
		lost.setLastName("Schmidt");

		Syncs.sync(presentation, plan);
		assertTrue(lost.isUnassigned());

		// die Bestuhlung bekommt den Platz A5/1 nachträglich: der nächste Lauf ordnet die Buchung zu
		TableRow row = plan.getRows().get(0);
		Table table = plan.addTable(row);
		table.setTableNumber(5);
		table.addSeat();
		Report report = Syncs.sync(presentation, plan);

		assertFalse(lost.isUnassigned());
		assertEquals(table.getSeats().get(0).getId(), lost.getSeatId());
		assertEquals(0, report.unassigned());
	}

	@Test
	void geleerte_Buchung_ohne_Platz_wird_entfernt_andere_bleiben() {
		SeatingPlan plan = newPlan();
		Presentation presentation = newPresentation(plan);
		Booking cleared = snapshotBooking(presentation, "Z", 9, 9);
		cleared.setLastName("Storno");
		cleared.setPrice(2000);
		Booking kept = snapshotBooking(presentation, "Z", 9, 8);
		kept.setComment("bleibt");
		Booking otherEmpty = snapshotBooking(presentation, "Z", 9, 7);
		otherEmpty.setLastName("Fremd");
		Syncs.sync(presentation, plan);
		int before = presentation.getBookings().size();
		cleared.setLastName(null);
		otherEmpty.setLastName(null);

		boolean removed = BookingSync.removeIfCancelled(cleared);

		assertTrue(removed);
		assertFalse(presentation.getBookings().contains(cleared));
		assertTrue(presentation.getBookings().contains(kept));
		assertTrue(presentation.getBookings().contains(otherEmpty), "nur die genannte Buchung wird entfernt");
		assertEquals(before - 1, presentation.getBookings().size());
		assertFalse(BookingSync.removeIfCancelled(kept), "eine Buchung mit Daten bleibt");
	}

	@Test
	void leere_Buchung_auf_einem_Sitz_bleibt() {
		SeatingPlan plan = newPlan();
		Presentation presentation = newPresentation(plan);
		Syncs.sync(presentation, plan);
		Booking placeholder = presentation.getBookings().get(0);

		assertFalse(BookingSync.removeIfCancelled(placeholder));
		assertTrue(presentation.getBookings().contains(placeholder));
	}

	@Test
	void wechsel_entfernt_leere_Buchung_ohne_Treffer() {
		SeatingPlan plan = newPlan();
		Presentation presentation = newPresentation(plan);
		Booking empty = snapshotBooking(presentation, "Z", 9, 9);
		Booking onlyPrice = snapshotBooking(presentation, "Z", 9, 8);
		onlyPrice.setPrice(2000);

		Report report = Syncs.sync(presentation, plan);

		assertFalse(presentation.getBookings().contains(empty));
		assertFalse(presentation.getBookings().contains(onlyPrice));
		assertEquals(new Report(0, 4, 2, 0), report);
		assertEquals(4, presentation.getBookings().size());
	}

	@Test
	void zwei_Buchungen_mit_gleicher_Momentaufnahme_belegen_nur_einen_Sitz() {
		SeatingPlan plan = newPlan();
		Presentation presentation = newPresentation(plan);
		Booking first = snapshotBooking(presentation, "A", 1, 2);
		first.setLastName("Erste");
		Booking second = snapshotBooking(presentation, "A", 1, 2);
		second.setLastName("Zweite");

		Report report = Syncs.sync(presentation, plan);

		Seat target = seat(plan, 1, 2);
		assertEquals(target.getId(), first.getSeatId());
		assertFalse(first.isUnassigned());
		assertTrue(second.isUnassigned());
		assertEquals("Zweite", second.getLastName());
		assertEquals(new Report(1, 3, 0, 1), report);
		assertEquals(1, presentation.getBookings().stream().filter(b -> target.getId().equals(b.getSeatId()))
				.count());
	}

	@Test
	void zwei_Sitze_mit_gleicher_Nummer_nehmen_nie_dieselbe_Buchung() {
		SeatingPlan plan = newPlan();
		// zweiter Sitz 2 an Tisch 1: dieselbe Momentaufnahme (A, 1, 2) bei zwei Sitzen
		Seat duplicate = plan.getTables().get(0).addSeat();
		duplicate.setSeatNumber(2);
		Presentation presentation = newPresentation(plan);
		Booking first = snapshotBooking(presentation, "A", 1, 2);
		first.setLastName("Erste");
		Booking second = snapshotBooking(presentation, "A", 1, 2);
		second.setLastName("Zweite");

		Report report = Syncs.sync(presentation, plan);

		assertFalse(first.isUnassigned());
		assertFalse(second.isUnassigned());
		assertNotEquals(first.getSeatId(), second.getSeatId());
		Set<String> seatIds = new HashSet<>();
		for (Booking booking : presentation.getBookings()) {
			assertTrue(seatIds.add(booking.getSeatId()), "Sitz doppelt belegt: " + booking.getSeatId());
		}
		assertEquals(5, plan.getSeats().size());
		assertEquals(5, presentation.getBookings().size());
		assertEquals(new Report(2, 3, 0, 0), report);
	}

	@Test
	void zwei_Buchungen_gleicher_seatId_belegen_nur_einen_Sitz() {
		SeatingPlan plan = newPlan();
		Presentation presentation = newPresentation(plan);
		Seat target = seat(plan, 1, 1);
		Booking first = presentation.addBooking();
		first.setSeatId(target.getId());
		first.setLastName("Erste");
		Booking second = presentation.addBooking();
		second.setSeatId(target.getId());
		second.setLastName("Zweite");

		Syncs.sync(presentation, plan);

		assertSame(first, bookingOf(presentation, target));
		assertTrue(second.isUnassigned());
		assertNull(second.getSeatId());
		assertEquals(1, presentation.getBookings().stream().filter(b -> target.getId().equals(b.getSeatId())).count());
	}

	/** Zwei Buchungen mit der {@code seatId} des Sitzes; ein Name {@code null} heißt: diese Buchung ist leer. */
	private static Booking[] twoBookingsOnSeat(Presentation presentation, Seat target, String firstName, String secondName) {
		Booking first = presentation.addBooking();
		first.setSeatId(target.getId());
		first.setLastName(firstName);
		Booking second = presentation.addBooking();
		second.setSeatId(target.getId());
		second.setLastName(secondName);
		return new Booking[] { first, second };
	}

	private static boolean hasSeatDouble(Presentation presentation) {
		return PresentationValidator.validate(presentation).getIssues().stream().anyMatch(i -> "SEA-011".equals(i.code()));
	}

	@Test
	void gleiche_seatId_die_Buchung_mit_Daten_gewinnt_auch_als_zweite() {
		SeatingPlan plan = newPlan();
		Presentation presentation = newPresentation(plan);
		Seat target = seat(plan, 1, 1);
		Booking[] pair = twoBookingsOnSeat(presentation, target, null, "Zweite");

		Report report = Syncs.sync(presentation, plan);

		assertSame(pair[1], bookingOf(presentation, target));
		assertFalse(pair[1].isUnassigned());
		assertFalse(presentation.getBookings().contains(pair[0]));
		assertEquals(new Report(1, 3, 1, 0), report);
		assertEquals(4, presentation.getBookings().size());
		assertFalse(hasSeatDouble(presentation));
	}

	@Test
	void gleiche_seatId_die_leere_zweite_Buchung_wird_entfernt() {
		SeatingPlan plan = newPlan();
		Presentation presentation = newPresentation(plan);
		Seat target = seat(plan, 1, 1);
		Booking[] pair = twoBookingsOnSeat(presentation, target, "Erste", null);

		Report report = Syncs.sync(presentation, plan);

		assertSame(pair[0], bookingOf(presentation, target));
		assertFalse(pair[0].isUnassigned());
		assertFalse(presentation.getBookings().contains(pair[1]));
		assertEquals(new Report(1, 3, 1, 0), report);
		assertEquals(4, presentation.getBookings().size());
		assertFalse(hasSeatDouble(presentation));
	}

	@Test
	void gleiche_seatId_beide_mit_Daten_die_zweite_bleibt_ohne_Platz_ohne_seatId() {
		SeatingPlan plan = newPlan();
		Presentation presentation = newPresentation(plan);
		Seat target = seat(plan, 1, 1);
		Booking[] pair = twoBookingsOnSeat(presentation, target, "Erste", "Zweite");
		Payment cash = TestPayments.pay(pair[1], PaymentStatus.CASH);
		assertTrue(hasSeatDouble(presentation));

		Report report = Syncs.sync(presentation, plan);

		assertSame(pair[0], bookingOf(presentation, target));
		assertFalse(pair[0].isUnassigned());
		assertTrue(presentation.getBookings().contains(pair[1]));
		assertTrue(pair[1].isUnassigned());
		assertNull(pair[1].getSeatId());
		assertEquals("Zweite", pair[1].getLastName());
		assertEquals(List.of(cash), pair[1].getPayments());
		assertEquals(new Report(1, 3, 0, 1), report);
		assertEquals(5, presentation.getBookings().size());
		assertFalse(hasSeatDouble(presentation));
	}

	@Test
	void gleiche_seatId_ein_zweiter_sync_aendert_nichts() {
		SeatingPlan plan = newPlan();
		Presentation presentation = newPresentation(plan);
		Seat target = seat(plan, 1, 1);
		Booking[] pair = twoBookingsOnSeat(presentation, target, "Erste", "Zweite");
		Syncs.sync(presentation, plan);
		List<Booking> before = List.copyOf(presentation.getBookings());
		String rowLabel = pair[1].getRowLabel();
		int tableNumber = pair[1].getTableNumber();
		int seatNumber = pair[1].getSeatNumber();

		Report report = Syncs.sync(presentation, plan);

		assertEquals(before, presentation.getBookings());
		assertEquals(new Report(4, 0, 0, 1), report);
		assertSame(pair[0], bookingOf(presentation, target));
		assertTrue(pair[1].isUnassigned());
		assertNull(pair[1].getSeatId());
		assertEquals(rowLabel, pair[1].getRowLabel());
		assertEquals(tableNumber, pair[1].getTableNumber());
		assertEquals(seatNumber, pair[1].getSeatNumber());
		assertFalse(hasSeatDouble(presentation));
	}

	@Test
	void verlierer_ohne_seatId_uebersteht_Speichern_und_Laden() throws IOException {
		SeatingPlan plan = newPlan();
		Presentation presentation = newPresentation(plan);
		twoBookingsOnSeat(presentation, seat(plan, 1, 1), "Erste", "Zweite");
		Syncs.sync(presentation, plan);

		ObjectMapper mapper = JsonMapperFactory.create();
		Presentation loaded = mapper.readValue(mapper.writeValueAsString(presentation), Presentation.class);
		Report report = Syncs.sync(loaded, plan);

		assertEquals(new Report(4, 0, 0, 1), report);
		Booking loser = loaded.getBookings().stream().filter(b -> "Zweite".equals(b.getLastName())).findFirst().orElseThrow();
		assertNull(loser.getSeatId());
		assertTrue(loser.isUnassigned());
		assertNull(loser.copy().getSeatId());
		assertFalse(hasSeatDouble(loaded));
	}

	@Test
	void Treffer_ueber_seatId_hat_Vorrang_vor_der_Momentaufnahme_einer_anderen_Buchung() {
		SeatingPlan plan = newPlan();
		Presentation presentation = newPresentation(plan);
		Seat target = seat(plan, 1, 1);
		// die erste Buchung hat nur die Momentaufnahme von A1/1, die zweite besitzt den Sitz über die Id
		Booking byKey = snapshotBooking(presentation, "A", 1, 1);
		byKey.setLastName("PerNummer");
		Booking byId = presentation.addBooking();
		byId.takeSnapshot(target.getParent(), target);
		byId.setLastName("PerId");

		Syncs.sync(presentation, plan);

		assertSame(byId, bookingOf(presentation, target));
		assertFalse(byId.isUnassigned());
		assertTrue(byKey.isUnassigned());
	}

	@Test
	void fehlender_Reihenbuchstabe_zaehlt_als_leer_und_Buchstaben_werden_exakt_verglichen() {
		Hall hall = new Hall();
		SeatingPlan plan = hall.addSeatingPlan();
		TableRow plain = plan.addRow();
		plain.setLabel(null);
		plan.fillRow(plain, 1, 1);
		TableRow lower = plan.addRow();
		lower.setLabel("a");
		plan.fillRow(lower, 1, 1);
		Presentation presentation = newPresentation(plan);
		Booking noLabel = snapshotBooking(presentation, null, 1, 1);
		noLabel.setLastName("Ohne");
		Booking upper = snapshotBooking(presentation, "A", 1, 1);
		upper.setLastName("Gross");

		Syncs.sync(presentation, plan);

		assertFalse(noLabel.isUnassigned());
		assertEquals(plain.getId(), plan.findSeat(noLabel.getSeatId()).getParent().getRowId());
		assertTrue(upper.isUnassigned());
	}

	@Test
	void fehlende_Bestuhlung_friert_ein() {
		SeatingPlan plan = newPlan();
		Presentation presentation = newPresentation(plan);
		Syncs.sync(presentation, plan);
		Booking filled = presentation.getBookings().get(0);
		filled.setLastName("Müller");
		List<Booking> before = List.copyOf(presentation.getBookings());

		Report report = Syncs.sync(presentation, null);

		assertTrue(presentation.isPlanMissing());
		assertEquals(new Report(0, 0, 0, 0), report);
		assertEquals(before, presentation.getBookings());
		assertEquals("Müller", filled.getLastName());
		assertFalse(filled.isUnassigned());
		assertEquals(plan.getId(), presentation.getSeatingPlanId());

		// ist die Bestuhlung wieder da, hebt der nächste Lauf die Markierung auf
		Syncs.sync(presentation, plan);
		assertFalse(presentation.isPlanMissing());
	}

	@Test
	void fehlende_Bestuhlung_laesst_gespeichertes_ohne_Platz_stehen() throws IOException {
		SeatingPlan plan = newPlan();
		Presentation presentation = newPresentation(plan);
		Syncs.sync(presentation, plan);
		Booking seated = bookingOf(presentation, seat(plan, 1, 1));
		seated.setLastName("Meier");
		Booking lost = snapshotBooking(presentation, "A", 7, 1);
		lost.setLastName("Müller");
		TestPayments.pay(lost, PaymentStatus.CASH);
		Syncs.sync(presentation, plan);
		assertTrue(lost.isUnassigned());

		// gespeichert und neu geladen, die Bestuhlung gibt es inzwischen nicht mehr
		ObjectMapper mapper = JsonMapperFactory.create();
		Presentation loaded = mapper.readValue(mapper.writeValueAsString(presentation), Presentation.class);
		Report report = Syncs.sync(loaded, null);

		assertEquals(new Report(0, 0, 0, 0), report);
		assertTrue(loaded.isPlanMissing());
		assertEquals(presentation.getBookings().size(), loaded.getBookings().size());
		Booking loadedLost = loaded.getBookings().stream().filter(b -> "Müller".equals(b.getLastName())).findFirst().orElseThrow();
		Booking loadedSeated = loaded.getBookings().stream().filter(b -> "Meier".equals(b.getLastName())).findFirst().orElseThrow();
		assertTrue(loadedLost.isUnassigned());
		assertEquals(7, loadedLost.getTableNumber());
		assertFalse(loadedSeated.isUnassigned());
		assertTrue(loaded.getBookings().stream().filter(b -> b != loadedLost).noneMatch(Booking::isUnassigned));
	}

	@Test
	void ohne_Bestuhlung_bleiben_Buchungen_mit_Daten_ohne_Platz_und_leere_entfallen() {
		Presentation presentation = new Presentation();
		Booking booking = presentation.addBooking();
		booking.setLastName("Müller");
		booking.setSeatId("sitz-1");
		booking.setTableNumber(3);
		booking.setSeatNumber(2);
		Booking empty = presentation.addBooking();
		Booking onlyPrice = presentation.addBooking();
		onlyPrice.setPrice(2000);
		presentation.setPlanMissing(true);

		Report report = Syncs.sync(presentation, null);

		assertEquals(new Report(0, 0, 2, 1), report);
		assertFalse(presentation.isPlanMissing());
		assertEquals(List.of(booking), presentation.getBookings());
		assertFalse(presentation.getBookings().contains(empty));
		assertFalse(presentation.getBookings().contains(onlyPrice));
		assertTrue(booking.isUnassigned());
		assertEquals("sitz-1", booking.getSeatId());
		assertEquals(3, booking.getTableNumber());
		assertEquals(2, booking.getSeatNumber());
		assertEquals("Müller", booking.getLastName());
		assertNull(presentation.getSeatingPlanId());
	}

	@Test
	void ohne_Bestuhlung_zaehlt_eine_leere_Id_wie_keine() {
		Presentation presentation = new Presentation();
		presentation.setSeatingPlanId("  ");
		Booking booking = presentation.addBooking();
		booking.setLastName("Müller");
		presentation.addBooking();

		Syncs.sync(presentation, null);

		assertFalse(presentation.isPlanMissing());
		assertEquals(List.of(booking), presentation.getBookings());
		assertTrue(booking.isUnassigned());
	}

	@Test
	void ohne_Bestuhlung_wirft_nicht_bei_fehlender_Liste_und_fehlendem_Plan() {
		Presentation presentation = new Presentation();
		presentation.setBookings(null);

		assertDoesNotThrow(() -> Syncs.sync(presentation, null));
		assertFalse(presentation.isPlanMissing());
	}

	@Test
	void ohne_Bestuhlung_aendert_ein_zweiter_Lauf_nichts() {
		Presentation presentation = new Presentation();
		Booking booking = presentation.addBooking();
		booking.setLastName("Müller");
		presentation.addBooking();
		Syncs.sync(presentation, null);
		List<Booking> before = List.copyOf(presentation.getBookings());

		Syncs.sync(presentation, null);

		assertEquals(before, presentation.getBookings());
		assertTrue(booking.isUnassigned());
		assertFalse(presentation.isPlanMissing());
	}

	@Test
	void zurueck_zur_alten_Bestuhlung_stellt_jede_Buchung_am_Sitz_wieder_her() {
		SeatingPlan plan = newPlan();
		Presentation presentation = newPresentation(plan);
		Syncs.sync(presentation, plan);
		Seat paidSeat = seat(plan, 2, 1);
		Booking paid = bookingOf(presentation, paidSeat);
		paid.setLastName("Müller");
		Payment cash = TestPayments.pay(paid, PaymentStatus.CASH);
		// Hallenwechsel: die Vorstellung verliert ihre Bestuhlung
		presentation.setSeatingPlanId(null);
		Syncs.sync(presentation, null);
		assertEquals(List.of(paid), presentation.getBookings());
		assertTrue(paid.isUnassigned());

		// zurück zur alten Halle und Bestuhlung
		presentation.setSeatingPlanId(plan.getId());
		Report report = Syncs.sync(presentation, plan);

		assertEquals(new Report(1, 3, 0, 0), report);
		assertEquals(4, presentation.getBookings().size());
		assertSame(paid, bookingOf(presentation, paidSeat));
		assertFalse(paid.isUnassigned());
		assertEquals("Müller", paid.getLastName());
		assertEquals(List.of(cash), paid.getPayments());
		for (Seat seat : plan.getSeats()) {
			Booking booking = bookingOf(presentation, seat);
			assertNotNull(booking, "Keine Buchung für " + seat.getId());
			assertFalse(booking.isUnassigned());
			assertSame(presentation, booking.getParent());
		}
	}

	@Test
	void preview_veraendert_nichts_und_liefert_denselben_Report_wie_switchPlan() {
		SeatingPlan oldPlan = newPlan();
		Presentation presentation = newPresentation(oldPlan);
		Syncs.sync(presentation, oldPlan);
		Booking filled = bookingOf(presentation, seat(oldPlan, 1, 2));
		filled.setLastName("Meier");
		Booking lost = snapshotBooking(presentation, "Z", 9, 9);
		lost.setLastName("Ohne Platz");
		Booking empty = snapshotBooking(presentation, "Z", 9, 8);
		SeatingPlan other = planWithRowA(oldPlan.getParent(), 1, 3);

		List<Booking> bookingsBefore = List.copyOf(presentation.getBookings());
		String seatIdBefore = filled.getSeatId();

		Report preview = Syncs.preview(presentation, other);

		assertEquals(oldPlan.getId(), presentation.getSeatingPlanId());
		assertEquals(bookingsBefore, presentation.getBookings());
		assertEquals(seatIdBefore, filled.getSeatId());
		assertFalse(lost.isUnassigned());
		assertTrue(presentation.getBookings().contains(empty));
		assertEquals(new Report(2, 1, 3, 1), preview);

		Report actual = Syncs.switchPlan(presentation, other);

		assertEquals(preview, actual);
		assertEquals(other.getId(), presentation.getSeatingPlanId());
		assertTrue(lost.isUnassigned());
		assertEquals(4, presentation.getBookings().size());
	}

	/**
	 * Die Vorschau rechnet auf Kopien; die kennen den Standardpreis der Vorstellung (KARV-199). Eine Buchung ohne
	 * Einzelpreis mit einer Zahlung über den Standardpreis ist belegt und bezahlt und bleibt ohne Platz erhalten, wie beim
	 * Wechsel selbst.
	 */
	@Test
	void previewKeepsPaidBookingAtStandardPrice() {
		SeatingPlan oldPlan = newPlan();
		Presentation presentation = newPresentation(oldPlan);
		presentation.setPrice(1500);
		Syncs.sync(presentation, oldPlan);
		Booking paid = snapshotBooking(presentation, "Z", 9, 9);
		paid.setPayments(List.of(new Payment(Payment.newId(), PaymentStatus.CASH, 1500, null)));
		assertTrue(paid.isPaid());
		Booking copy = paid.copy();
		assertTrue(copy.isTaken(), "die Kopie ist belegt");
		assertTrue(copy.isPaid(), "die Kopie ist bezahlt");
		SeatingPlan other = planWithRowA(oldPlan.getParent(), 1, 3);
		List<Booking> bookingsBefore = List.copyOf(presentation.getBookings());

		Report preview = Syncs.preview(presentation, other);

		assertEquals(bookingsBefore, presentation.getBookings(), "die Kopien stehen nicht in der Vorstellung");
		assertEquals(1, preview.unassigned());
		assertEquals(preview, Syncs.switchPlan(presentation, other));
		assertTrue(paid.isUnassigned());
		assertTrue(paid.isPaid());
	}

	@Test
	void preview_ohne_Bestuhlung_liefert_nur_Nullen() {
		Presentation presentation = new Presentation();
		presentation.addBooking().setLastName("Müller");

		assertEquals(new Report(0, 0, 0, 0), Syncs.preview(presentation, null));
		assertEquals(1, presentation.getBookings().size());
	}

	@Test
	void assign_ersetzt_die_leere_Buchung_des_freien_Sitzes() {
		SeatingPlan plan = newPlan();
		Presentation presentation = newPresentation(plan);
		Syncs.sync(presentation, plan);
		Booking lost = snapshotBooking(presentation, "Z", 9, 9);
		lost.setLastName("Schmidt");
		Syncs.sync(presentation, plan);
		assertTrue(lost.isUnassigned());
		Seat target = seat(plan, 2, 1);
		Booking emptyOfSeat = bookingOf(presentation, target);

		boolean assigned = BookingSync.assign(presentation, plan, lost, target);

		assertTrue(assigned);
		assertFalse(presentation.getBookings().contains(emptyOfSeat));
		assertSame(lost, bookingOf(presentation, target));
		assertFalse(lost.isUnassigned());
		assertEquals("A", lost.getRowLabel());
		assertEquals(2, lost.getTableNumber());
		assertEquals(1, lost.getSeatNumber());
		assertEquals("Schmidt", lost.getLastName());
		assertEquals(4, presentation.getBookings().size());
	}

	@Test
	void assign_lehnt_belegten_Sitz_ab() {
		SeatingPlan plan = newPlan();
		Presentation presentation = newPresentation(plan);
		Syncs.sync(presentation, plan);
		Seat target = seat(plan, 1, 1);
		Booking occupant = bookingOf(presentation, target);
		occupant.setLastName("Besetzt");
		Booking lost = snapshotBooking(presentation, "Z", 9, 9);
		lost.setLastName("Schmidt");
		lost.setUnassigned(true);
		int sizeBefore = presentation.getBookings().size();

		boolean assigned = BookingSync.assign(presentation, plan, lost, target);

		assertFalse(assigned);
		assertEquals(sizeBefore, presentation.getBookings().size());
		assertSame(occupant, bookingOf(presentation, target));
		assertTrue(lost.isUnassigned());
		assertEquals(9, lost.getTableNumber());
	}

	/** KARV-121: Reste einer alten Buchung (kein Nachname, nicht bezahlt) belegen den Sitz nicht und gehen verloren. */
	@Test
	void assign_ersetzt_den_Platzhalter_mit_Resten() {
		SeatingPlan plan = newPlan();
		Presentation presentation = newPresentation(plan);
		Syncs.sync(presentation, plan);
		Seat target = seat(plan, 2, 1);
		Booking leftovers = bookingOf(presentation, target);
		leftovers.setComment("storniert");
		Booking lost = snapshotBooking(presentation, "Z", 9, 9);
		lost.setLastName("Schmidt");
		lost.setUnassigned(true);

		boolean assigned = BookingSync.assign(presentation, plan, lost, target);

		assertTrue(assigned);
		assertFalse(presentation.getBookings().contains(leftovers));
		assertSame(lost, bookingOf(presentation, target));
	}

	@Test
	void assign_lehnt_bezahlten_Sitz_ohne_Namen_ab() {
		SeatingPlan plan = newPlan();
		Presentation presentation = newPresentation(plan);
		Syncs.sync(presentation, plan);
		Seat target = seat(plan, 1, 2);
		Booking occupant = bookingOf(presentation, target);
		TestPayments.pay(occupant, PaymentStatus.CARD);
		Booking lost = snapshotBooking(presentation, "Z", 9, 9);
		lost.setLastName("Schmidt");
		lost.setUnassigned(true);

		assertFalse(BookingSync.assign(presentation, plan, lost, target));
		assertSame(occupant, bookingOf(presentation, target));
	}

	// Gesperrte Sitze (KARV-135) -->

	/** Alle Buchungen der Vorstellung, deren Sitzkennung auf den Sitz zeigt. */
	private static List<Booking> bookingsOn(Presentation presentation, Seat seat) {
		return presentation.getBookings().stream().filter(b -> seat.getId().equals(b.getSeatId())).toList();
	}

	/**
	 * Eine Buchung mit Daten, deren Sitzkennung auf einen gesperrten Sitz zeigt, gewinnt ihn nicht: Sie bleibt ohne Platz
	 * und ohne Sitzkennung, auf dem Sitz liegt ein leerer Platzhalter.
	 */
	@Test
	void dataBookingDoesNotWinLockedSeat() {
		SeatingPlan plan = newPlan();
		Presentation presentation = newPresentation(plan);
		Syncs.sync(presentation, plan);
		Seat locked = seat(plan, 1, 1);
		Booking sold = bookingOf(presentation, locked);
		sold.setLastName("Müller");

		Report report = BookingSync.sync(presentation, plan, Set.of(locked.getId()));

		assertNull(sold.getSeatId(), "die Sitzkennung entfällt");
		assertTrue(sold.isUnassigned());
		assertEquals("Müller", sold.getLastName());
		assertEquals(1, report.unassigned());
		List<Booking> onLocked = bookingsOn(presentation, locked);
		assertEquals(1, onLocked.size());
		assertFalse(onLocked.get(0).hasData(), "der gesperrte Sitz trägt nur den leeren Platzhalter");
		assertEquals(5, presentation.getBookings().size());
	}

	/** Schritt 2 setzt keine Buchung auf einen gesperrten Sitz, auch wenn Reihe, Tisch und Nummer genau seine sind. */
	@Test
	void step2SkipsLockedSeatEvenForOwnKey() {
		SeatingPlan plan = newPlan();
		Presentation presentation = newPresentation(plan);
		Seat locked = seat(plan, 1, 1);
		Booking lost = presentation.addBooking();
		lost.setLastName("Schmidt");
		lost.setRowLabel("A");
		lost.setTableNumber(1);
		lost.setSeatNumber(1);
		lost.setUnassigned(true);

		Report shown = BookingSync.preview(presentation, plan, Set.of(locked.getId()));
		Report report = BookingSync.sync(presentation, plan, Set.of(locked.getId()));

		assertEquals(report, shown, "die Vorschau rechnet genauso");
		assertNull(lost.getSeatId());
		assertTrue(lost.isUnassigned(), "die Buchung bleibt ohne Platz");
		assertEquals(new Report(0, 4, 0, 1), report);
		List<Booking> onLocked = bookingsOn(presentation, locked);
		assertEquals(1, onLocked.size());
		assertFalse(onLocked.get(0).hasData());
	}

	/**
	 * Der leere Platzhalter auf dem gesperrten Sitz bleibt bei jedem Abgleich derselbe, mit derselben Kennung, auch gegen
	 * eine Buchung mit Daten auf derselben Sitzkennung: Sonst fiele er weg, ein neuer entstünde, und das Event sähe ständig
	 * verändert aus.
	 */
	@Test
	void emptyPlaceholderKeepsLockedSeatAndItsId() {
		SeatingPlan plan = newPlan();
		Presentation presentation = newPresentation(plan);
		Seat locked = seat(plan, 2, 2);
		BookingSync.sync(presentation, plan, Set.of(locked.getId()));
		Booking placeholder = bookingOf(presentation, locked);
		String id = placeholder.getId();
		Booking rival = snapshotBooking(presentation, "A", 2, 2);
		rival.setSeatId(locked.getId());
		rival.setLastName("Schmidt");

		Report report = BookingSync.sync(presentation, plan, Set.of(locked.getId()));
		Report again = BookingSync.sync(presentation, plan, Set.of(locked.getId()));

		assertEquals(new Report(4, 0, 0, 1), report);
		assertEquals(new Report(4, 0, 0, 1), again);
		assertSame(placeholder, bookingOf(presentation, locked));
		assertEquals(id, placeholder.getId());
		assertEquals(List.of(placeholder), bookingsOn(presentation, locked));
		assertTrue(rival.isUnassigned());
		assertNull(rival.getSeatId());
	}

	/**
	 * Beim ersten Abgleich nach dem Laden bekommt der gesperrte Sitz genau einen leeren Platzhalter (daran hängt die
	 * Sperre), auch wenn eine Buchung mit Daten seine Sitzkennung trägt; danach keinen weiteren.
	 */
	@Test
	void placeholderIsCreatedOnceOnFirstLoad() {
		SeatingPlan plan = newPlan();
		Presentation presentation = newPresentation(plan);
		Seat locked = seat(plan, 1, 2);
		Booking kept = snapshotBooking(presentation, "A", 1, 2);
		kept.setSeatId(locked.getId());
		kept.setLastName("Schmidt");
		kept.setUnassigned(true);

		Report first = BookingSync.sync(presentation, plan, Set.of(locked.getId()));
		Report second = BookingSync.sync(presentation, plan, Set.of(locked.getId()));

		assertEquals(new Report(0, 4, 0, 1), first);
		assertEquals(new Report(4, 0, 0, 1), second, "kein zweiter Platzhalter");
		List<Booking> onLocked = bookingsOn(presentation, locked);
		assertEquals(1, onLocked.size());
		assertFalse(onLocked.get(0).hasData());
		assertFalse(onLocked.get(0).isUnassigned());
		assertTrue(kept.isUnassigned());
	}

	// <-- Gesperrte Sitze
}
