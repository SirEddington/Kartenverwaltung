package de.eltviller_carneval_verein.karten.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import de.eltviller_carneval_verein.karten.model.Booking;
import de.eltviller_carneval_verein.karten.model.Event;
import de.eltviller_carneval_verein.karten.model.Payment;
import de.eltviller_carneval_verein.karten.model.PaymentStatus;
import de.eltviller_carneval_verein.karten.model.Presentation;
import de.eltviller_carneval_verein.karten.model.Requires;
import de.eltviller_carneval_verein.karten.store.ContentGate;
import de.eltviller_carneval_verein.karten.store.ForeignVersions;
import de.eltviller_carneval_verein.karten.store.NioFileLayer;
import de.eltviller_carneval_verein.karten.store.StoreMessages;
import de.eltviller_carneval_verein.karten.store.SyncService;
import de.eltviller_carneval_verein.karten.store.TestClock;
import de.eltviller_carneval_verein.karten.store.TestSyncServices;
import de.eltviller_carneval_verein.karten.store.UnitKey;
import de.eltviller_carneval_verein.karten.store.UnitState.Status;
import de.eltviller_carneval_verein.karten.store.Version;

/**
 * Die Sperre für v1.1 über das Merkmal {@code payments} an Buchung und Event-Kopf (KARV-199), am echten
 * Versionsspeicher: Bestand aus v1.1 wird nur geschrieben, wenn jemand ihn ändert, der Kopf bekommt das Merkmal beim
 * ersten Speichervorgang, der im Event etwas schreibt.
 */
class StoreEventRepositoryPaymentsLockTest {

	@TempDir
	Path dir;

	// Bauteile -->

	/** Ein Bestand aus v1.1: Event mit der Vorstellung "Freitag", unbezahlter Buchung Müller und bar bezahlter Buchung Meier. */
	private record OldStock(SyncService sync, Path appData, ForeignVersions foreign, UnitKey head, UnitKey mueller,
			UnitKey meier) {
	}

	private static Booking booking(Presentation presentation, String seatId, int seat, String lastName) {
		Booking booking = presentation.addBooking();
		booking.setSeatId(seatId);
		booking.setRowLabel("A");
		booking.setTableNumber(1);
		booking.setSeatNumber(seat);
		booking.setLastName(lastName);
		return booking;
	}

	/**
	 * Legt das Event mit diesem Programm an und schreibt danach jede Einheit so um, wie v1.1 sie geschrieben hätte: der Kopf
	 * ohne {@code requires}, die Buchungen ohne {@code requires} und Liste, mit {@code paymentStatus} (und Betrag und Datum
	 * bei Meier).
	 */
	private OldStock oldStock() throws IOException {
		Path appData = dir.resolve("a");
		SyncService sync = TestSyncServices.singleMode(appData);
		sync.startup(null, p -> {
		});
		Event event = new Event();
		event.setName("Prunksitzung");
		Presentation friday = event.addPresentation("Freitag");
		booking(friday, "seat-1", 1, "Müller");
		booking(friday, "seat-2", 2, "Meier")
				.setPayments(List.of(new Payment(null, PaymentStatus.CASH, 1500, LocalDate.of(2026, 12, 1))));
		TestRepositories.events(sync).saveEvent(event);
		UnitKey head = UnitKey.event(event.getId());
		UnitKey mueller = UnitKey.booking(event.getId(), friday.getId(), "seat-1");
		UnitKey meier = UnitKey.booking(event.getId(), friday.getId(), "seat-2");

		ForeignVersions old = new ForeignVersions(sync, appData);
		old.write(head, "Kasse mit 1.1", payload -> payload.remove(Requires.KEY));
		old.write(mueller, "Kasse mit 1.1", payload -> {
			payload.remove(Requires.KEY);
			payload.remove("payments");
			payload.put("paymentStatus", "NONE");
		});
		old.write(meier, "Kasse mit 1.1", payload -> {
			payload.remove(Requires.KEY);
			payload.remove("payments");
			payload.put("paymentStatus", "CASH");
			payload.put("paidAmount", 1500);
			payload.put("paymentDate", "2026-12-01");
		});
		for (UnitKey unit : List.of(head, mueller, meier)) {
			assertFalse(current(sync, unit).payload().has(Requires.KEY), unit.relativePath());
		}
		return new OldStock(sync, appData, old, head, mueller, meier);
	}

	private static Version current(SyncService sync, UnitKey unit) throws IOException {
		return sync.unitState(unit).current();
	}

	private static String requiresOf(Version version) {
		return version.payload().path(Requires.KEY).toString();
	}

	private static long filesIn(Path appData) throws IOException {
		try (Stream<Path> walk = Files.walk(appData.resolve("data"))) {
			return walk.filter(Files::isRegularFile).count();
		}
	}

	private static Booking bookingNamed(Event event, String lastName) {
		return event.getPresentations().get(0).getBookings().stream().filter(b -> lastName.equals(b.getLastName()))
				.findFirst().orElseThrow();
	}

	/** Prüft, dass die Versionen in dieser Reihenfolge in einem Speichervorgang geschrieben wurden. */
	private static void assertWrittenInOrder(Version... versions) {
		for (int i = 1; i < versions.length; i++) {
			assertEquals(versions[0].saveId(), versions[i].saveId(), "ein Speichervorgang");
			assertTrue(versions[i - 1].id().compareTo(versions[i].id()) < 0,
					"Version " + (i - 1) + " vor Version " + i + ": " + versions[i - 1].id() + ", " + versions[i].id());
		}
	}

	/**
	 * Die Inhaltsprüfung eines Rechners, der {@code payments} nicht kennt (Stand vor KARV-199): {@code requires} ist nur mit
	 * {@code cashRegisters} erfüllt.
	 */
	private static final ContentGate WITHOUT_PAYMENTS = new ContentGate() {
		@Override
		public boolean isNewer(UnitKey unit, ObjectNode payload) {
			JsonNode requires = payload.get(Requires.KEY);
			if (requires == null || requires.isNull()) {
				return false;
			}
			if (!requires.isArray()) {
				return true;
			}
			for (JsonNode feature : requires) {
				if (!Requires.CASH_REGISTERS.equals(feature.textValue())) {
					return true;
				}
			}
			return false;
		}

		@Override
		public String rulesId() {
			return "test-ohne-payments";
		}
	};

	// <-- Bauteile

	/** Bestand aus v1.1, unverändert geladen: Speichern schreibt nichts, auch nicht den Kopf. */
	@Test
	void savingUnchangedOldStockWritesNothing() throws IOException {
		OldStock stock = oldStock();
		StoreEventRepository repository = TestRepositories.events(stock.sync());
		Event loaded = repository.loadEvents().get(0);
		assertEquals(List.of(new Payment(BookingPayments.V1_ID, PaymentStatus.CASH, 1500, LocalDate.of(2026, 12, 1))),
				bookingNamed(loaded, "Meier").getPayments());
		assertEquals(Set.of(), repository.locallyChangedUnits());
		long before = filesIn(stock.appData());

		repository.saveEvent(loaded);

		assertEquals(before, filesIn(stock.appData()), "Speichern ohne Änderung schreibt nichts");
		assertFalse(current(stock.sync(), stock.head()).payload().has(Requires.KEY));
		assertEquals(Set.of(), repository.locallyChangedUnits());
	}

	/**
	 * Die erste Änderung im Event: Der Kopf bekommt {@code payments} (vor der Buchung, auf seiner bekannten Version), die
	 * geänderte Buchung wird im neuen Format mit {@code requires} geschrieben, die unveränderte bleibt im alten Format.
	 */
	@Test
	void firstSaveWithChangeLocksHeadWithoutRewritingBookings() throws IOException {
		OldStock stock = oldStock();
		SyncService sync = stock.sync();
		StoreEventRepository repository = TestRepositories.events(sync);
		Event loaded = repository.loadEvents().get(0);
		Version headBefore = current(sync, stock.head());
		int meierVersions = sync.history(stock.meier()).size();

		bookingNamed(loaded, "Müller").setComment("Rollstuhl");
		repository.saveEvent(loaded);

		Version headNow = current(sync, stock.head());
		Version muellerNow = current(sync, stock.mueller());
		assertEquals("[\"payments\"]", requiresOf(headNow));
		assertEquals(List.of(headBefore.id()), headNow.parents());
		assertEquals("[\"payments\"]", requiresOf(muellerNow));
		assertFalse(muellerNow.payload().has("paymentStatus"), "im neuen Format");
		assertWrittenInOrder(headNow, muellerNow);
		assertEquals(meierVersions, sync.history(stock.meier()).size(), "Meier wird nicht neu geschrieben");
		assertEquals("CASH", current(sync, stock.meier()).payload().get("paymentStatus").asText());
		assertEquals(Set.of(), repository.locallyChangedUnits());

		long before = filesIn(stock.appData());
		repository.saveEvent(loaded);
		assertEquals(before, filesIn(stock.appData()), "danach schreibt ein Speichern ohne Änderung nichts mehr");
	}

	/** Auch ein Speichervorgang, der nur eine Buchung löscht (Storno), setzt das Merkmal am Kopf. */
	@Test
	void cancellationAloneLocksHead() throws IOException {
		OldStock stock = oldStock();
		SyncService sync = stock.sync();
		StoreEventRepository repository = TestRepositories.events(sync);
		Event loaded = repository.loadEvents().get(0);

		loaded.getPresentations().get(0).getBookings().remove(bookingNamed(loaded, "Müller"));
		repository.saveEvent(loaded);

		Version headNow = current(sync, stock.head());
		Version deletion = current(sync, stock.mueller());
		assertTrue(deletion.deleted());
		assertEquals("[\"payments\"]", requiresOf(headNow));
		assertWrittenInOrder(headNow, deletion);
	}

	/** Ist der Kopf im Versionsspeicher inhaltlich zu neu, scheitert das Speichern wie bisher ganz (SYS-009). */
	@Test
	void headWithTooNewContentFailsSave() throws IOException {
		OldStock stock = oldStock();
		StoreEventRepository repository = TestRepositories.events(stock.sync());
		Event loaded = repository.loadEvents().get(0);
		stock.foreign().write(stock.head(), "Fremd",
				payload -> payload.putArray(Requires.KEY).add("x-test-neu"));
		assertTrue(stock.sync().unitState(stock.head()).contentLocked());
		bookingNamed(loaded, "Müller").setComment("Rollstuhl");
		long before = filesIn(stock.appData());

		LockedUnitException refused = assertThrows(LockedUnitException.class, () -> repository.saveEvent(loaded));

		assertTrue(refused.getMessage().startsWith(StoreMessages.SYS_NEWER_FORMAT), refused.getMessage());
		assertEquals(before, filesIn(stock.appData()), "nichts geschrieben");
	}

	/** Ein Kopf, der nur {@code payments} trägt, lässt keine Kassen als unterwegs gelten (KARV-144). */
	@Test
	void cashRegistersPendingIgnoresPaymentsOnlyHead() throws IOException {
		Path folder = Files.createDirectories(dir.resolve("shared"));
		SyncService sync = TestSyncServices.unstarted(dir.resolve("a"), "a", new NioFileLayer(), path -> false,
				new TestClock());
		sync.startup(folder.toString());
		StoreEventRepository repository = TestRepositories.events(sync);
		Event event = new Event();
		event.setName("Prunksitzung");
		event.addPresentation("Freitag");
		repository.saveEvent(event);
		Version head = current(sync, UnitKey.event(event.getId()));
		assertEquals("[\"payments\"]", requiresOf(head));
		assertFalse(sync.fullSyncCompletedSinceStart());

		assertFalse(repository.cashRegistersPending(event.getId()));
	}

	/**
	 * Ein Rechner, der {@code payments} nicht kennt, sperrt nach dem ersten Speichervorgang mit 1.2 das Event (Kopf) und die
	 * neu geschriebene Buchung ({@code LOCKED_FORMAT}); die unveränderte Buchung aus v1.1 bleibt für ihn lesbar.
	 */
	@Test
	void oldMachineGateLocksBookingAndEvent() throws IOException {
		OldStock stock = oldStock();
		StoreEventRepository repository = TestRepositories.events(stock.sync());
		Event loaded = repository.loadEvents().get(0);
		bookingNamed(loaded, "Müller").setComment("Rollstuhl");
		repository.saveEvent(loaded);
		stock.sync().closeIndex();

		SyncService older = TestSyncServices.unstarted(stock.appData(), "test", new NioFileLayer(), path -> true,
				new TestClock(), WITHOUT_PAYMENTS);
		assertTrue(older.startup(""));

		assertEquals(Status.LOCKED_FORMAT, older.unitState(stock.head()).status());
		assertTrue(older.unitState(stock.head()).contentLocked());
		assertEquals(Status.LOCKED_FORMAT, older.unitState(stock.mueller()).status());
		assertTrue(older.unitState(stock.mueller()).contentLocked());
		assertEquals(Status.OK, older.unitState(stock.meier()).status());
		assertFalse(older.unitState(stock.meier()).contentLocked());
		assertEquals(List.of(), TestRepositories.events(older).loadEvents(), "das Event fehlt dem älteren Rechner");
	}
}
