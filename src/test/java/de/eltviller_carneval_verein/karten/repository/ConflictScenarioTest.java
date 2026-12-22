package de.eltviller_carneval_verein.karten.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.fasterxml.jackson.databind.node.ObjectNode;

import de.eltviller_carneval_verein.karten.model.Booking;
import de.eltviller_carneval_verein.karten.model.BookingMove;
import de.eltviller_carneval_verein.karten.model.BookingSync;
import de.eltviller_carneval_verein.karten.model.Event;
import de.eltviller_carneval_verein.karten.model.Hall;
import de.eltviller_carneval_verein.karten.model.Payment;
import de.eltviller_carneval_verein.karten.model.PaymentStatus;
import de.eltviller_carneval_verein.karten.model.Payments;
import de.eltviller_carneval_verein.karten.model.Presentation;
import de.eltviller_carneval_verein.karten.model.Requires;
import de.eltviller_carneval_verein.karten.model.Seat;
import de.eltviller_carneval_verein.karten.model.SeatingPlan;
import de.eltviller_carneval_verein.karten.model.Syncs;
import de.eltviller_carneval_verein.karten.model.TableRow;
import de.eltviller_carneval_verein.karten.model.TestPayments;
import de.eltviller_carneval_verein.karten.store.Change;
import de.eltviller_carneval_verein.karten.store.ConflictNote;
import de.eltviller_carneval_verein.karten.store.ContentGate;
import de.eltviller_carneval_verein.karten.store.FaultyFileLayer;
import de.eltviller_carneval_verein.karten.store.FutureWriter;
import de.eltviller_carneval_verein.karten.store.NioFileLayer;
import de.eltviller_carneval_verein.karten.store.OpenConflict;
import de.eltviller_carneval_verein.karten.store.SimulatedCloud;
import de.eltviller_carneval_verein.karten.store.StoreMessages;
import de.eltviller_carneval_verein.karten.store.SyncListener;
import de.eltviller_carneval_verein.karten.store.SyncService;
import de.eltviller_carneval_verein.karten.store.SyncState;
import de.eltviller_carneval_verein.karten.store.TestClock;
import de.eltviller_carneval_verein.karten.store.TestSyncServices;
import de.eltviller_carneval_verein.karten.store.UnitKey;
import de.eltviller_carneval_verein.karten.store.UnitSnapshot;
import de.eltviller_carneval_verein.karten.store.UnitState;
import de.eltviller_carneval_verein.karten.store.UnitType;
import de.eltviller_carneval_verein.karten.store.Version;
import de.eltviller_carneval_verein.karten.store.VersionId;
import de.eltviller_carneval_verein.karten.store.VersionMarks;
import de.eltviller_carneval_verein.karten.tracking.ChangeTracker;
import de.eltviller_carneval_verein.karten.ui.ConflictActions;
import de.eltviller_carneval_verein.karten.ui.ConflictList;
import de.eltviller_carneval_verein.karten.ui.EditingUnits;

/**
 * Konflikte Ende zu Ende über zwei oder drei Rechner: Jeder Rechner hat einen eigenen Dienst mit den Strategien aus
 * {@link ConflictPolicies}, speichert über seine Repositories und tauscht über einen gemeinsamen Ordner (oder einen
 * nachgebauten Nextcloud-Ordner, {@link SimulatedCloud}) aus. Geprüft wird der Stand im Speicher (Index, Verlauf, offene
 * Konflikte); das Einarbeiten der Zusammenführungen ins Modell des Verlierers ist Sache der Repositories.
 */
class ConflictScenarioTest {

	/** So viele Runden laufen höchstens, bis Ruhe herrscht; zusammen weniger als die 5 Minuten Wartezeit auf Listen. */
	private static final int MAX_ROUNDS = 8;
	/** Der Abstand zwischen zwei Runden: länger als das Intervall, in dem ein Dienst neue Rechner sucht. */
	private static final Duration ROUND = Duration.ofSeconds(31);

	/**
	 * Zeichnet die Rückmeldungen eines Dienstes auf, die die Szenarien prüfen, und lässt die Repositories des Rechners jede
	 * Meldung einarbeiten wie die App ({@code LiveUpdates}): erst die Hallen, dann die Events. Die Warnungen des
	 * Einarbeitens stehen in {@link #warnings}; zurückgestellte Stände fragen die Szenarien beim Repository ab.
	 */
	private static final class Recorder implements SyncListener {
		final List<String> errors = new ArrayList<>();
		final List<String> warnings = new ArrayList<>();
		/** Die gemeldeten Sperren ({@link SyncListener#locked}): daraus füllt die App „Gesperrte Einträge“ und sperrt Sitze. */
		final List<UnitKey> locked = new ArrayList<>();
		/** Die Repositories, sobald es sie gibt; vor dem Start kommt nichts an, was sie einarbeiten könnten. */
		StoreHallRepository halls;
		StoreEventRepository events;

		@Override
		public void unitsChanged(Set<UnitKey> units) {
			if (halls == null) {
				return;
			}
			warnings.addAll(halls.applyForeign(units).warnings());
			warnings.addAll(events.applyForeign(units).warnings());
		}

		@Override
		public void error(String message) {
			errors.add(message);
		}

		@Override
		public void locked(UnitKey unit, UnitState.Status status) {
			locked.add(unit);
		}
	}

	/**
	 * Ein Rechner: eigener Datenordner, eigener Dienst mit den Strategien, eigene Repositories mit dem geladenen Event.
	 * Mit {@link #down} ist der gemeinsame Ordner für ihn weg: Die Prüfung meldet "nicht erreichbar", und jeder Zugriff
	 * darauf scheitert.
	 */
	private final class Machine {
		final String name;
		final Path sharedDir;
		/** Die Inhaltsprüfung des Dienstes: die Regel dieses Programms, beim 1.2-Rechner die durchlässige. */
		final ContentGate gate;
		final AtomicBoolean down = new AtomicBoolean();
		/** Die Dateischicht des Rechners, damit ein Szenario Haken setzen kann (etwa eine Uhr, die mit jedem Lesen weiterläuft). */
		final FaultyFileLayer layer;
		final Recorder events = new Recorder();
		final SyncService sync;
		final StoreHallRepository halls;
		final StoreEventRepository repository;
		Hall hall;
		Event event;

		Machine(String name, Path sharedDir) {
			this(name, sharedDir, true);
		}

		/** Mit {@code reachable == false} startet der Rechner ohne den gemeinsamen Ordner ({@link #down}). */
		Machine(String name, Path sharedDir, boolean reachable) {
			this(name, sharedDir, reachable, ContentRules.GATE);
		}

		/** Wie {@link #Machine(String, Path, boolean)}, mit der Inhaltsprüfung {@code gate}. */
		Machine(String name, Path sharedDir, boolean reachable, ContentGate gate) {
			this.name = name;
			this.sharedDir = sharedDir;
			this.gate = gate;
			down.set(!reachable);
			layer = new FaultyFileLayer(new NioFileLayer());
			for (String operation : List.of("createNew", "read", "listNames")) {
				layer.failWhen(p -> down.get() && p.startsWith(sharedDir), operation,
						new IOException("Netzlaufwerk getrennt"));
			}
			sync = TestSyncServices.unstarted(dir.resolve("app-" + name), name, layer, p -> !down.get(), clock, gate);
			sync.setListener(events);
			ConflictPolicies.install(sync);
			assertEquals(reachable, sync.startup(sharedDir.toString()));
			halls = TestRepositories.halls(sync);
			repository = TestRepositories.events(sync);
			repository.setHallLookup(id -> hall != null && hall.getId().equals(id) ? hall : null);
			events.halls = halls;
			events.events = repository;
			started.add(this);
		}

		/**
		 * Beendet den Rechner sauber und startet ihn mit demselben Datenordner neu, während der gemeinsame Ordner nicht
		 * erreichbar ist; der neue Rechner hat Halle und Event geladen.
		 */
		Machine restartOffline() {
			sync.closeIndex();
			Machine restarted = new Machine(name, sharedDir, false, gate);
			restarted.load();
			return restarted;
		}

		/** Lädt Halle und Event aus dem Speicher und bereitet das Event vor wie die App (leere Platzhalter). */
		void load() {
			hall = halls.loadHalls().get(0);
			event = repository.loadEvents().get(0);
			for (Presentation presentation : event.getPresentations()) {
				Syncs.sync(presentation, plan());
			}
		}

		SeatingPlan plan() {
			return hall.getSeatingPlans().get(0);
		}

		Presentation friday() {
			return event.getPresentations().get(0);
		}

		/** Die Buchung auf dem n-ten Sitz der Bestuhlung. */
		Booking seat(int n) {
			String seatId = plan().getSeats().get(n).getId();
			return friday().getBookings().stream().filter(b -> seatId.equals(b.getSeatId())).findFirst().orElseThrow();
		}

		/** Verkauft den n-ten Sitz und speichert. */
		Booking sell(int n, String lastName) {
			Booking booking = seat(n);
			booking.setLastName(lastName);
			repository.saveEvent(event);
			return booking;
		}

		void tick() {
			if (cloud != null) {
				cloud.step(name);
			}
			TestSyncServices.tick(sync);
			if (cloud != null) {
				cloud.step(name);
			}
		}

		Map<UnitKey, UnitSnapshot> eventState() {
			return sync.eventSnapshots(event.getId());
		}

		List<OpenConflict> open() {
			return sync.openConflicts();
		}
	}

	@TempDir
	Path dir;

	private final TestClock clock = new TestClock();
	/** Der nachgebaute Nextcloud-Ordner; {@code null}, solange die Rechner einen gemeinsamen Ordner teilen. */
	private SimulatedCloud cloud;
	/** Alle Rechner des Szenarios. */
	private final List<Machine> started = new ArrayList<>();
	private final List<LogRecord> warnings = new ArrayList<>();
	private final Handler capture = new Handler() {
		@Override
		public void publish(LogRecord record) {
			if (record.getLevel().intValue() >= Level.WARNING.intValue()) {
				warnings.add(record);
			}
		}

		@Override
		public void flush() {
		}

		@Override
		public void close() {
		}
	};
	/** Der Dienst und die Repositories, die einarbeiten; je Logger, ob er an die übergeordneten weitergab. */
	private final Map<Logger, Boolean> loggers = new LinkedHashMap<>();

	@BeforeEach
	void captureWarnings() {
		for (Class<?> type : List.of(SyncService.class, StoreEventRepository.class, StoreHallRepository.class)) {
			Logger logger = Logger.getLogger(type.getName());
			loggers.put(logger, logger.getUseParentHandlers());
			logger.addHandler(capture);
			logger.setUseParentHandlers(false);
		}
	}

	/**
	 * Keine Strategie und kein Einarbeiten scheiterte (SEVERE), keine Strecke wurde erst nach 5 Minuten mit dem Vorhandenen
	 * aufgelöst, und kein Rechner meldete einen Fehler.
	 */
	@AfterEach
	void noFailuresAndNoGivingUp() {
		loggers.forEach((logger, parentHandlers) -> {
			logger.removeHandler(capture);
			logger.setUseParentHandlers(parentHandlers);
		});
		for (LogRecord record : warnings) {
			assertTrue(record.getLevel().intValue() < Level.SEVERE.intValue(), "SEVERE: " + record.getMessage());
			assertFalse(record.getMessage().contains("5 Minuten"), record.getMessage());
		}
		for (Machine machine : started) {
			assertTrue(machine.events.errors.isEmpty(), machine.name + ": " + machine.events.errors);
			assertTrue(machine.events.warnings.isEmpty(), machine.name + ": " + machine.events.warnings);
		}
	}

	// Bauteile -->

	/** Rechner im gemeinsamen Ordner {@code shared}. */
	private Machine[] machines(String... names) throws IOException {
		Path shared = Files.createDirectories(dir.resolve("shared"));
		return Arrays.stream(names).map(name -> new Machine(name, shared)).toArray(Machine[]::new);
	}

	/** Rechner, deren Client-Ordner {@link #cloud} abgleicht. */
	private Machine[] cloudMachines(String... names) {
		cloud = new SimulatedCloud(dir.resolve("server"));
		return Arrays.stream(names).map(name -> new Machine(name, cloud.addClient(name))).toArray(Machine[]::new);
	}

	/**
	 * Der erste Rechner legt die Halle (eine Reihe A mit 2 Tischen zu je 3 Sitzen) und das Event "Prunksitzung" mit der
	 * Vorstellung "Freitag" an, "Müller" auf dem ersten Sitz; die anderen holen beides ab und laden es.
	 */
	private void setUp(Machine first, Machine... others) {
		setUp(2, first, others);
	}

	/** Wie {@link #setUp(Machine, Machine...)}, mit {@code tables} Tischen zu je 3 Sitzen in der Reihe A. */
	private void setUp(int tables, Machine first, Machine... others) {
		Hall hall = new Hall();
		hall.setName("Stadthalle");
		SeatingPlan plan = hall.addSeatingPlan();
		TableRow row = plan.addRow();
		row.setLabel("A");
		plan.fillRow(row, tables, 3);
		first.halls.saveHall(hall);
		first.hall = hall;
		Event event = new Event();
		event.setName("Prunksitzung");
		Presentation friday = event.addPresentation("Freitag");
		friday.setHallId(hall.getId());
		friday.setSeatingPlanId(plan.getId());
		Syncs.sync(friday, plan);
		first.event = event;
		first.seat(0).setLastName("Müller");
		first.repository.saveEvent(event);
		first.tick();
		clock.advance(ROUND);
		for (Machine other : others) {
			other.tick();
			other.load();
		}
	}

	/**
	 * Takte alle Rechner reihum, bis zwei Runden nacheinander nichts mehr ändern und kein Rechner noch eine verlorene oder
	 * ausstehende Version hat. Zwei, weil das Hochladen einer Zusammenführung ihren Stand beim Verlierer nicht ändert: Erst
	 * die Runde danach bringt sie zu den anderen.
	 */
	private void untilQuiet(Machine... machines) throws IOException {
		int quiet = 0;
		for (int round = 0; round < MAX_ROUNDS; round++) {
			List<Map<UnitKey, UnitSnapshot>> before = allSnapshots(machines);
			clock.advance(ROUND);
			for (Machine machine : machines) {
				machine.tick();
			}
			quiet = before.equals(allSnapshots(machines)) && settled(machines) ? quiet + 1 : 0;
			if (quiet == 2) {
				return;
			}
		}
		fail("Keine Ruhe nach " + MAX_ROUNDS + " Runden");
	}

	private static List<Map<UnitKey, UnitSnapshot>> allSnapshots(Machine... machines) {
		return Arrays.stream(machines).map(machine -> machine.sync.snapshots()).toList();
	}

	private static boolean settled(Machine... machines) throws IOException {
		for (Machine machine : machines) {
			if (!unsettled(machine).isEmpty()) {
				return false;
			}
		}
		return true;
	}

	/** Die Einheiten des Rechners mit einer verlorenen oder ausstehenden Version. */
	private static List<String> unsettled(Machine machine) throws IOException {
		List<String> units = new ArrayList<>();
		for (UnitKey unit : machine.sync.snapshots().keySet()) {
			UnitState state = machine.sync.unitState(unit);
			if (!state.lost().isEmpty() || !state.pending().isEmpty()) {
				units.add(unit.relativePath());
			}
		}
		return units;
	}

	/** Alle Rechner haben denselben Stand des Events, und keine Einheit ist gegabelt oder steht aus. */
	private static void assertConverged(Machine... machines) throws IOException {
		Map<UnitKey, UnitSnapshot> expected = machines[0].eventState();
		for (Machine machine : machines) {
			assertEquals(List.of(), differences(expected, machine.eventState()), "Stand auf " + machine.name);
			assertEquals(List.of(), unsettled(machine), "verloren oder ausstehend auf " + machine.name);
		}
	}

	/** Die Einheiten, deren Stand sich unterscheidet, kurz beschrieben: Ordner, Version und Name auf beiden Seiten. */
	private static List<String> differences(Map<UnitKey, UnitSnapshot> expected, Map<UnitKey, UnitSnapshot> actual) {
		Set<UnitKey> units = new HashSet<>(expected.keySet());
		units.addAll(actual.keySet());
		return units.stream().filter(unit -> !Objects.equals(expected.get(unit), actual.get(unit)))
				.map(unit -> unit.relativePath() + ": " + brief(expected.get(unit)) + " / " + brief(actual.get(unit)))
				.sorted().toList();
	}

	private static String brief(UnitSnapshot snapshot) {
		if (snapshot == null) {
			return "fehlt";
		}
		String content = snapshot.deleted() ? "gelöscht"
				: snapshot.payload() == null ? "ohne Inhalt"
						: String.valueOf(snapshot.payload().get(snapshot.payload().has("lastName") ? "lastName" : "name"));
		return snapshot.version() + " " + snapshot.status() + " " + content;
	}

	private static UnitKey seatUnit(Machine machine, int n) {
		return UnitKey.booking(machine.event.getId(), machine.friday().getId(),
				machine.plan().getSeats().get(n).getId());
	}

	/**
	 * Die Einheit "ohne Platz" der Buchung mit dieser Kennung. Die Kennung beim Verkauf festhalten: Arbeitet das Repository
	 * des Verlierers die Zusammenführung ein, trägt sein Buchungsobjekt auf dem Sitz danach die des Gewinners.
	 */
	private static UnitKey unassignedUnit(Machine machine, String bookingId) {
		return UnitKey.unassignedBooking(machine.event.getId(), machine.friday().getId(), bookingId);
	}

	private static String lastName(UnitSnapshot snapshot) {
		return snapshot.payload().get("lastName").asText();
	}

	/** Die Buchungen "ohne Platz" (Einheiten {@code _<ID>}) des Events, die leben. */
	private static Map<UnitKey, UnitSnapshot> unassigned(Machine machine) {
		Map<UnitKey, UnitSnapshot> result = new LinkedHashMap<>();
		machine.eventState().forEach((unit, snapshot) -> {
			if (unit.type() == UnitType.BOOKING && unit.bookingDir().startsWith("_") && !snapshot.deleted()) {
				result.put(unit, snapshot);
			}
		});
		return result;
	}

	/** Prüft eine Buchung "ohne Platz": Name, kein Sitz, keine Platzangaben. */
	private static void assertWithoutPlace(UnitSnapshot snapshot, String lastName) {
		assertEquals(lastName, lastName(snapshot));
		assertTrue(snapshot.payload().get("unassigned").asBoolean());
		assertTrue(snapshot.payload().get("seatId").isNull());
		assertEquals("", snapshot.payload().get("rowLabel").asText());
		assertEquals(0, snapshot.payload().get("tableNumber").asInt());
		assertEquals(0, snapshot.payload().get("seatNumber").asInt());
	}

	/** Prüft den einzigen offenen Konflikt eines Verlierers: Doppelverkauf, seine Buchung "ohne Platz" in {@code moved}. */
	private static OpenConflict assertDoubleSale(Machine loser, UnitKey moved, UnitKey seat) {
		List<OpenConflict> open = loser.open();
		assertEquals(1, open.size(), loser.name + ": " + open);
		OpenConflict conflict = open.get(0);
		assertNotNull(conflict.note());
		assertEquals(ConflictNote.Kind.DOUBLE_SALE, conflict.note().kind());
		assertEquals(moved, conflict.note().moved());
		assertEquals(seat, conflict.unit());
		return conflict;
	}

	/** Die Versionen der Einheit mit einem Vermerk. */
	private static long notes(Machine machine, UnitKey unit) throws IOException {
		return machine.sync.history(unit).stream().filter(version -> version.conflict() != null).count();
	}

	/**
	 * Das Modell des Rechners zeigt den Doppelverkauf auf dem n-ten Sitz: dort die Buchung des Gewinners, die des Verlierers
	 * genau einmal "ohne Platz". Der Vergleichsstand des Sitzes ist sein aktueller Stand, nichts gilt als ungespeichert und
	 * nichts ist zurückgestellt.
	 */
	private static void assertModelShowsDoubleSale(Machine machine, int n, String winner, String loserId, String loser)
			throws IOException {
		assertEquals(winner, machine.seat(n).getLastName(), machine.name);
		List<Booking> withoutPlace = machine.friday().getBookings().stream().filter(Booking::isUnassigned).toList();
		assertEquals(1, withoutPlace.size(), machine.name + ": " + withoutPlace);
		assertEquals(loserId, withoutPlace.get(0).getId(), machine.name);
		assertEquals(loser, withoutPlace.get(0).getLastName(), machine.name);
		assertNull(withoutPlace.get(0).getSeatId(), machine.name);
		UnitKey seat = seatUnit(machine, n);
		assertEquals(machine.sync.unitState(seat).current().id(), machine.repository.knownUnit(seat).version(),
				machine.name);
		assertEquals(Set.of(), machine.repository.locallyChangedUnits(), machine.name);
		assertEquals(List.of(), machine.repository.retryDeferred().deferred(), machine.name);
	}

	// <-- Bauteile

	/** A und B verkaufen denselben Platz, B lädt später hoch: Der Sitz bleibt A's, B's Buchung steht "ohne Platz". */
	@Test
	void doubleSaleConvergesWithLoserBookingWithoutPlace() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		a.sell(1, "Anna");
		String bertId = b.sell(1, "Bert").getId();
		a.tick();
		b.tick();

		untilQuiet(a, b);

		assertConverged(a, b);
		UnitKey seat = seatUnit(a, 1);
		assertEquals("Anna", lastName(a.eventState().get(seat)));
		UnitKey moved = unassignedUnit(b, bertId);
		assertEquals(Set.of(moved), unassigned(a).keySet());
		assertWithoutPlace(unassigned(a).get(moved), "Bert");
		assertDoubleSale(b, moved, seat);
		assertTrue(a.open().isEmpty(), "der Gewinner hat keinen Konflikt: " + a.open());
		// beide Repositories haben die Zusammenführung eingearbeitet
		assertModelShowsDoubleSale(a, 1, "Anna", bertId, "Bert");
		assertModelShowsDoubleSale(b, 1, "Anna", bertId, "Bert");
	}

	/**
	 * KARV-201: Sitz 1 trägt Nora. Beide Rechner stornieren sie und verkaufen den Sitz neu, je in einem Speichervorgang:
	 * ein Doppelverkauf, auch wenn der Sitz eine Vorgeschichte hat.
	 */
	@ParameterizedTest(name = "zuerst hochgeladen: {0}")
	@ValueSource(strings = { "a", "b" })
	void bothCancelAndResellIsADoubleSale(String first) throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		String noraId = a.sell(1, "Nora").getId();
		untilQuiet(a, b);
		assertEquals(noraId, b.seat(1).getId(), "B kennt Nora auf Sitz 1");

		a.seat(1).clearCustomerData();
		String xaverId = a.sell(1, "Xaver").getId();
		b.seat(1).clearCustomerData();
		String yvonneId = b.sell(1, "Yvonne").getId();
		assertNotEquals(noraId, xaverId, "ein neuer Verkauf hat eine neue Kennung");
		assertNotEquals(noraId, yvonneId, "ein neuer Verkauf hat eine neue Kennung");

		assertDoubleSaleInUploadOrder(a, b, first, xaverId, yvonneId);
	}

	/**
	 * KARV-201: Sitz 1 ist frei, seine Buchung trägt aber einen Rest (einen alten Kommentar, KARV-121) und hat deshalb eine
	 * Einheit. Beide Rechner verkaufen den Sitz: ein Doppelverkauf wie auf einem ganz freien Sitz.
	 */
	@ParameterizedTest(name = "zuerst hochgeladen: {0}")
	@ValueSource(strings = { "a", "b" })
	void doubleSaleOnASeatWithLeftoversKeepsBothBookings(String first) throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		a.seat(1).setComment("alter Kommentar");
		a.repository.saveEvent(a.event);
		String leftoverId = a.seat(1).getId();
		untilQuiet(a, b);
		assertFalse(a.eventState().get(seatUnit(a, 1)).deleted(), "der Sitz mit Rest hat eine Einheit");
		assertTrue(b.seat(1).hasLeftovers(), "B kennt den Rest");
		assertEquals(leftoverId, b.seat(1).getId());

		a.seat(1).clearLeftovers();
		String xaverId = a.sell(1, "Xaver").getId();
		b.seat(1).clearLeftovers();
		String yvonneId = b.sell(1, "Yvonne").getId();
		assertNotEquals(leftoverId, xaverId, "ein neuer Verkauf hat eine neue Kennung");
		assertNotEquals(leftoverId, yvonneId, "ein neuer Verkauf hat eine neue Kennung");

		assertDoubleSaleInUploadOrder(a, b, first, xaverId, yvonneId);
	}

	/**
	 * A hat Sitz 1 an Xaver verkauft, B an Yvonne; {@code first} lädt zuerst hoch. Seine Buchung behält den Sitz. Die des
	 * anderen lebt genau einmal, "ohne Platz" mit dem Sitz als Herkunft; sein Rechner hat den Vermerk, und beide Rechner
	 * laufen zusammen.
	 */
	private void assertDoubleSaleInUploadOrder(Machine a, Machine b, String first, String xaverId, String yvonneId)
			throws IOException {
		Machine winner = "a".equals(first) ? a : b;
		Machine loser = winner == a ? b : a;
		String winnerName = winner == a ? "Xaver" : "Yvonne";
		String loserName = winner == a ? "Yvonne" : "Xaver";
		String winnerId = winner == a ? xaverId : yvonneId;
		String loserId = winner == a ? yvonneId : xaverId;
		winner.tick();
		loser.tick();

		untilQuiet(a, b);

		assertConverged(a, b);
		UnitKey seat = seatUnit(a, 1);
		UnitKey moved = unassignedUnit(a, loserId);
		assertEquals(winnerName, lastName(a.eventState().get(seat)));
		assertEquals(Set.of(seat), carriers(a, winnerId));
		assertEquals(Set.of(moved), carriers(a, loserId));
		assertEquals(Set.of(moved), unassigned(a).keySet());
		assertWithoutPlace(unassigned(a).get(moved), loserName);
		assertEquals(seat, a.sync.unitState(moved).current().marks().movedFrom(), "das Parken nennt den Sitz");
		assertDoubleSale(loser, moved, seat);
		assertTrue(winner.open().isEmpty(), "der Gewinner hat keinen Konflikt: " + winner.open());
		assertModelShowsDoubleSale(a, 1, winnerName, loserId, loserName);
		assertModelShowsDoubleSale(b, 1, winnerName, loserId, loserName);
	}

	/**
	 * KARV-201 neben einem Umzug: Müller sitzt auf Sitz 0, Nora auf Sitz 1. B tauscht die beiden, A storniert Nora und
	 * verkauft Sitz 1 an Xaver, je in einem Speichervorgang. Das Storno gilt (E3); auf Sitz 1 treffen danach Müller und
	 * Xaver aufeinander. Wer zuerst hochlädt, behält den Sitz, die andere Buchung lebt genau einmal "ohne Platz".
	 * <p>
	 * Die Vermerke prüft der Test nicht: An Sitz 1 fallen zwei an (das Storno gegen den Umzug und der Doppelverkauf), eine
	 * Version trägt aber nur einen.
	 */
	@ParameterizedTest(name = "zuerst hochgeladen: {0}")
	@ValueSource(strings = { "a", "b" })
	void swapAgainstCancelAndResellKeepsBothBookingsOnce(String first) throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		String muellerId = a.seat(0).getId();
		String noraId = a.sell(1, "Nora").getId();
		untilQuiet(a, b);
		assertEquals(noraId, b.seat(1).getId(), "B kennt Nora auf Sitz 1");

		Booking mueller = b.seat(0);
		Booking nora = b.seat(1);
		List<Seat> seats = b.plan().getSeats();
		mueller.takeSnapshot(seats.get(1).getParent(), seats.get(1));
		nora.takeSnapshot(seats.get(0).getParent(), seats.get(0));
		b.repository.saveEvent(b.event);
		assertEquals(muellerId, b.seat(1).getId(), "B: Müller auf Sitz 1");
		a.seat(1).clearCustomerData();
		String xaverId = a.sell(1, "Xaver").getId();
		Machine winner = "a".equals(first) ? a : b;
		winner.tick();
		(winner == a ? b : a).tick();

		untilQuiet(a, b);

		assertConverged(a, b);
		UnitKey seat = seatUnit(a, 1);
		String winnerId = winner == a ? xaverId : muellerId;
		String loserId = winner == a ? muellerId : xaverId;
		for (Machine machine : m) {
			assertEquals(Set.of(seat), carriers(machine, winnerId), machine.name);
			assertEquals(Set.of(unassignedUnit(a, loserId)), carriers(machine, loserId), machine.name);
			assertEquals(Set.of(), carriers(machine, noraId), machine.name + ": das Storno gilt");
			assertEquals(Set.of(seat.bookingDir()), carriersInModel(machine, winnerId), machine.name);
			assertEquals(Set.of("null"), carriersInModel(machine, loserId), machine.name);
			assertEquals(Set.of(), carriersInModel(machine, noraId), machine.name);
		}
		assertSettled(m);
	}

	// Verschieben mit BookingMove: Tausch und Kette aus einem Speichervorgang (KARV-140, Spec Abschnitt 8) -->

	/** A verkauft Sitz 1 an Nora, und B kennt sie dort; Müller sitzt seit {@link #setUp} auf Sitz 0, Sitz 2 ist frei. */
	private String noraOnSeatOne(Machine a, Machine b) throws IOException {
		String noraId = a.sell(1, "Nora").getId();
		untilQuiet(a, b);
		assertEquals(noraId, b.seat(1).getId(), "B kennt Nora auf Sitz 1");
		return noraId;
	}

	/**
	 * {@code first} lädt zuerst hoch, dann der andere; danach takten beide, bis Ruhe herrscht.
	 *
	 * @return der Rechner, der zuerst hochgeladen hat
	 */
	private Machine uploadInOrder(String first, Machine a, Machine b) throws IOException {
		Machine winner = "a".equals(first) ? a : b;
		winner.tick();
		(winner == a ? b : a).tick();
		untilQuiet(a, b);
		return winner;
	}

	/**
	 * „Muss gelten“ für eine Buchung (KARV-140, Spec Abschnitt 8): Auf jedem Rechner lebt sie genau einmal, im Speicher in
	 * der Einheit {@code unit} und im Modell an deren Platz, also auf dem Sitz der Einheit oder „ohne Platz“.
	 */
	private static void assertLivesOnceAt(UnitKey unit, String bookingId, Machine... machines) {
		for (Machine machine : machines) {
			assertEquals(Set.of(unit), carriers(machine, bookingId), machine.name);
			ObjectNode payload = machine.eventState().get(unit).payload();
			assertEquals(unit.isUnassigned(), payload.get("unassigned").asBoolean(), machine.name);
			assertEquals(unit.isUnassigned() ? "null" : unit.bookingDir(), payload.get("seatId").asText(), machine.name);
			assertEquals(Set.of(unit.isUnassigned() ? "null" : unit.bookingDir()), carriersInModel(machine, bookingId),
					machine.name);
		}
	}

	/** Die Buchung lebt auf keinem Rechner mehr, weder im Speicher noch im Modell. */
	private static void assertGone(String bookingId, Machine... machines) {
		for (Machine machine : machines) {
			assertEquals(Set.of(), carriers(machine, bookingId), machine.name);
			assertEquals(Set.of(), carriersInModel(machine, bookingId), machine.name);
		}
	}

	/** „Muss gelten“: Im Modell keines Rechners teilen sich zwei Buchungen mit Daten einen Sitz. */
	private static void assertNoSeatCarriesTwoBookings(Machine... machines) {
		for (Machine machine : machines) {
			Map<String, Long> perSeat = machine.friday().getBookings().stream()
					.filter(x -> x.hasData() && !x.isUnassigned())
					.collect(Collectors.groupingBy(Booking::getSeatId, Collectors.counting()));
			perSeat.forEach((seatId, count) -> assertEquals(1, count, machine.name + ": Sitz " + seatId));
		}
	}

	/** Die Vermerke im Verlauf aller Einheiten des Events, wie der Rechner sie kennt. */
	private static long noteCount(Machine machine) throws IOException {
		long count = 0;
		for (UnitKey unit : machine.eventState().keySet()) {
			count += notes(machine, unit);
		}
		return count;
	}

	/** Kein Rechner hat einen offenen Konflikt, und keine Einheit des Events trägt einen Vermerk. */
	private static void assertNoNotes(Machine... machines) throws IOException {
		for (Machine machine : machines) {
			assertEquals(List.of(), machine.open(), machine.name);
			assertEquals(0, noteCount(machine), machine.name);
		}
	}

	/** Der einzige offene Konflikt des Rechners: ein Vermerk dieser Art an dieser Einheit. */
	private static ConflictNote assertOnlyOpen(Machine machine, ConflictNote.Kind kind, UnitKey unit) {
		List<OpenConflict> open = machine.open();
		assertEquals(1, open.size(), machine.name + ": " + open);
		assertNotNull(open.get(0).note(), open.toString());
		assertEquals(kind, open.get(0).note().kind(), open.toString());
		assertEquals(unit, open.get(0).unit(), open.toString());
		return open.get(0).note();
	}

	/** Die Umzugsangaben am Stand der Einheit, wie der Rechner sie kennt. */
	private static VersionMarks marks(Machine machine, UnitKey unit) throws IOException {
		return machine.sync.unitState(unit).current().marks();
	}

	/**
	 * B tauscht Müller (Sitz 0) und Nora (Sitz 1) in einem Speichervorgang, A hat nichts geändert: A übernimmt den Tausch
	 * ohne Vermerk. Beide Einheiten nennen den Umzug in beide Richtungen.
	 */
	@Test
	void swapByBookingMoveIsAdoptedWithoutConflict() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		String muellerId = a.seat(0).getId();
		String noraId = noraOnSeatOne(a, b);

		moveWith(b, List.of(0), List.of(1));
		b.tick();

		untilQuiet(a, b);

		assertConverged(a, b);
		UnitKey seat0 = seatUnit(a, 0);
		UnitKey seat1 = seatUnit(a, 1);
		assertLivesOnceAt(seat1, muellerId, a, b);
		assertLivesOnceAt(seat0, noraId, a, b);
		assertEquals(new VersionMarks(seat1, seat1, false), marks(a, seat0));
		assertEquals(new VersionMarks(seat0, seat0, false), marks(a, seat1));
		assertNoNotes(a, b);
		assertNoSeatCarriesTwoBookings(a, b);
		assertSettled(m);
	}

	/**
	 * B setzt Müller von Sitz 0 auf Sitz 1 und Nora von Sitz 1 auf den freien Sitz 2, in einem Speichervorgang; A hat nichts
	 * geändert und übernimmt die Kette ohne Vermerk. Sitz 0 ist danach frei, jedes Glied nennt seinen Umzug.
	 */
	@Test
	void chainByBookingMoveIsAdoptedWithoutConflict() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		String muellerId = a.seat(0).getId();
		String noraId = noraOnSeatOne(a, b);

		moveWith(b, List.of(0, 1), List.of(1, 2));
		b.tick();

		untilQuiet(a, b);

		assertConverged(a, b);
		UnitKey seat0 = seatUnit(a, 0);
		UnitKey seat1 = seatUnit(a, 1);
		UnitKey seat2 = seatUnit(a, 2);
		assertLivesOnceAt(seat1, muellerId, a, b);
		assertLivesOnceAt(seat2, noraId, a, b);
		assertTrue(a.eventState().get(seat0).deleted(), "Sitz 0 ist frei");
		assertEquals(new VersionMarks(seat1, null, false), marks(a, seat0));
		assertEquals(new VersionMarks(seat2, seat0, false), marks(a, seat1));
		assertEquals(new VersionMarks(null, seat1, false), marks(a, seat2));
		assertNoNotes(a, b);
		assertNoSeatCarriesTwoBookings(a, b);
		assertSettled(m);
	}

	/**
	 * B tauscht Müller (Sitz 0) und Nora (Sitz 1), A ändert gleichzeitig Noras Kommentar auf Sitz 1. In beiden
	 * Reihenfolgen gilt der Tausch, A's Änderung folgt Nora auf Sitz 0, und niemand bekommt einen Vermerk.
	 */
	@ParameterizedTest(name = "zuerst hochgeladen: {0}")
	@ValueSource(strings = { "a", "b" })
	void swapAgainstEditKeepsBothAndTheEdit(String first) throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		String muellerId = a.seat(0).getId();
		String noraId = noraOnSeatOne(a, b);

		moveWith(b, List.of(0), List.of(1));
		a.seat(1).setComment("Fenster");
		a.repository.saveEvent(a.event);
		uploadInOrder(first, a, b);

		assertConverged(a, b);
		assertLivesOnceAt(seatUnit(a, 1), muellerId, a, b);
		assertLivesOnceAt(seatUnit(a, 0), noraId, a, b);
		for (Machine machine : m) {
			assertEquals("Fenster", machine.eventState().get(seatUnit(a, 0)).payload().get("comment").asText(),
					machine.name + ": A's Änderung bleibt");
			assertEquals("Fenster", booking(machine, noraId).getComment(), machine.name);
		}
		assertNoNotes(a, b);
		assertNoSeatCarriesTwoBookings(a, b);
		assertSettled(m);
	}

	/**
	 * B tauscht Müller (Sitz 0) und Nora (Sitz 1), A storniert gleichzeitig Nora. In beiden Reihenfolgen gilt das Storno,
	 * Müller lebt genau einmal, und B hat den Vermerk „Gelöscht“ an Sitz 1 mit Sitz 0 als Ort zum Wiederherstellen.
	 * <p>
	 * Festgehaltener Stand, der offen bleiben darf (Spec Abschnitt 8): Lädt A zuerst hoch, steht Müller „ohne Platz“,
	 * obwohl beide Sitze frei sind, und für das Parken gibt es keinen eigenen Vermerk (eine Version trägt nur einen). Lädt
	 * B zuerst hoch, sitzt Müller auf Sitz 1.
	 */
	@ParameterizedTest(name = "zuerst hochgeladen: {0}")
	@ValueSource(strings = { "a", "b" })
	void swapAgainstCancellationConverges(String first) throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		String muellerId = a.seat(0).getId();
		String noraId = noraOnSeatOne(a, b);

		moveWith(b, List.of(0), List.of(1));
		a.seat(1).clearCustomerData();
		a.repository.saveEvent(a.event);
		Machine winner = uploadInOrder(first, a, b);

		assertConverged(a, b);
		UnitKey seat0 = seatUnit(a, 0);
		UnitKey seat1 = seatUnit(a, 1);
		assertGone(noraId, a, b);
		UnitKey mueller = winner == a ? unassignedUnit(a, muellerId) : seat1;
		assertLivesOnceAt(mueller, muellerId, a, b);
		assertTrue(a.eventState().get(seat0).deleted(), "Sitz 0 ist frei");
		if (winner == a) {
			assertTrue(a.eventState().get(seat1).deleted(), "Sitz 1 ist frei");
			assertEquals(seat0, marks(a, mueller).movedFrom(), "das Parken nennt Müllers Sitz vor dem Tausch");
		}
		assertEquals(List.of(), a.open(), "A");
		assertEquals(seat0, assertOnlyOpen(b, ConflictNote.Kind.DELETE_WINS, seat1).moved());
		for (Machine machine : m) {
			assertEquals(1, noteCount(machine), machine.name + ": nur der Vermerk zum Storno");
		}
		assertNoSeatCarriesTwoBookings(a, b);
		assertSettled(m);
	}

	/**
	 * Wie {@link #swapAgainstCancelAndResellKeepsBothBookingsOnce}, der Tausch aber mit {@link BookingMove}: B tauscht Müller
	 * (Sitz 0) und Nora (Sitz 1), A storniert Nora und verkauft Sitz 1 an Xaver. Das Storno gilt; wer zuerst hochlädt,
	 * behält Sitz 1, die andere Buchung lebt genau einmal „ohne Platz“.
	 * <p>
	 * Festgehaltener Stand, der offen bleiben darf (Spec Abschnitt 8): In beiden Reihenfolgen gibt es nur B's Vermerk
	 * „Gelöscht“ zu Nora; der Vermerk „Doppelverkauf“ für die geparkte Buchung fehlt (eine Version trägt nur einen), auch
	 * bei A, wenn Xaver parkt. Sitz 0 ist frei, die geparkte Buchung landet trotzdem „ohne Platz“.
	 */
	@ParameterizedTest(name = "zuerst hochgeladen: {0}")
	@ValueSource(strings = { "a", "b" })
	void swapByBookingMoveAgainstCancelAndResellKeepsBothBookingsOnce(String first) throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		String muellerId = a.seat(0).getId();
		String noraId = noraOnSeatOne(a, b);

		moveWith(b, List.of(0), List.of(1));
		assertEquals(muellerId, b.seat(1).getId(), "B: Müller auf Sitz 1");
		a.seat(1).clearCustomerData();
		String xaverId = a.sell(1, "Xaver").getId();
		Machine winner = uploadInOrder(first, a, b);

		assertConverged(a, b);
		UnitKey seat0 = seatUnit(a, 0);
		UnitKey seat1 = seatUnit(a, 1);
		String winnerId = winner == a ? xaverId : muellerId;
		String loserId = winner == a ? muellerId : xaverId;
		UnitKey parked = unassignedUnit(a, loserId);
		assertGone(noraId, a, b);
		assertLivesOnceAt(seat1, winnerId, a, b);
		assertLivesOnceAt(parked, loserId, a, b);
		assertEquals(Set.of(parked), unassigned(a).keySet());
		assertTrue(a.eventState().get(seat0).deleted(), "Sitz 0 ist frei");
		assertEquals(winner == a ? seat0 : seat1, marks(a, parked).movedFrom(),
				"das Parken nennt Müllers Sitz vor dem Tausch oder Xavers Sitz");
		assertEquals(List.of(), a.open(), "A");
		assertEquals(seat0, assertOnlyOpen(b, ConflictNote.Kind.DELETE_WINS, seat1).moved());
		for (Machine machine : m) {
			assertEquals(1, noteCount(machine), machine.name + ": nur der Vermerk zum Storno");
			assertModelShowsDoubleSale(machine, 1, winner == a ? "Xaver" : "Müller", loserId,
					winner == a ? "Müller" : "Xaver");
		}
		assertNoSeatCarriesTwoBookings(a, b);
	}

	/**
	 * Sitz 1 ist frei, seine Buchung trägt aber einen Rest (einen alten Kommentar, KARV-121). B verschiebt Müller mit
	 * {@link BookingMove} von Sitz 0 dorthin, A verkauft den Sitz gleichzeitig an Xaver: ein Doppelverkauf. Wer zuerst
	 * hochlädt, behält Sitz 1; die andere Buchung lebt genau einmal „ohne Platz“, und ihr Rechner hat den Vermerk.
	 * <p>
	 * Festgehaltener Stand, der offen bleiben darf (Spec Abschnitt 8): Lädt A zuerst hoch, steht Müller „ohne Platz“,
	 * obwohl sein alter Sitz 0 frei ist; das Parken nennt Sitz 0 als Herkunft.
	 */
	@ParameterizedTest(name = "zuerst hochgeladen: {0}")
	@ValueSource(strings = { "a", "b" })
	void moveOntoSeatWithLeftoversAgainstSaleOfThatSeatKeepsBothBookings(String first) throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		String muellerId = a.seat(0).getId();
		a.seat(1).setComment("alter Kommentar");
		a.repository.saveEvent(a.event);
		String leftoverId = a.seat(1).getId();
		untilQuiet(a, b);
		assertFalse(a.eventState().get(seatUnit(a, 1)).deleted(), "der Sitz mit Rest hat eine Einheit");
		assertTrue(b.seat(1).hasLeftovers(), "B kennt den Rest");

		moveWith(b, List.of(0), List.of(1));
		assertEquals(muellerId, b.seat(1).getId(), "B: Müller auf Sitz 1");
		a.seat(1).clearLeftovers();
		String xaverId = a.sell(1, "Xaver").getId();
		assertNotEquals(leftoverId, xaverId, "ein neuer Verkauf hat eine neue Kennung");
		Machine winner = uploadInOrder(first, a, b);

		assertConverged(a, b);
		Machine loser = winner == a ? b : a;
		UnitKey seat0 = seatUnit(a, 0);
		UnitKey seat1 = seatUnit(a, 1);
		String winnerId = winner == a ? xaverId : muellerId;
		String loserId = winner == a ? muellerId : xaverId;
		UnitKey parked = unassignedUnit(a, loserId);
		assertGone(leftoverId, a, b);
		assertLivesOnceAt(seat1, winnerId, a, b);
		assertLivesOnceAt(parked, loserId, a, b);
		assertEquals(Set.of(parked), unassigned(a).keySet());
		assertTrue(a.eventState().get(seat0).deleted(), "Sitz 0 ist frei");
		assertEquals(winner == a ? seat0 : seat1, marks(a, parked).movedFrom(),
				"das Parken nennt Müllers Sitz vor dem Umzug oder Xavers Sitz");
		assertDoubleSale(loser, parked, seat1);
		assertTrue(winner.open().isEmpty(), "der Gewinner hat keinen Konflikt: " + winner.open());
		for (Machine machine : m) {
			assertEquals(1, noteCount(machine), machine.name + ": nur der Doppelverkauf");
			assertModelShowsDoubleSale(machine, 1, winner == a ? "Xaver" : "Müller", loserId,
					winner == a ? "Müller" : "Xaver");
		}
		assertNoSeatCarriesTwoBookings(a, b);
	}

	// <-- Verschieben mit BookingMove

	/**
	 * B verkauft zwei Plätze in einem Speichervorgang, A hat beide schon verkauft: Jede Zusammenführung hat ihren eigenen
	 * Speichervorgang, die Vermerke nennen aber B's verlorenen, und der Dialog zeigt beide Zeilen in einer Gruppe.
	 */
	@Test
	void doubleSalesOfOneSaveFormOneGroupInTheDialog() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		a.seat(1).setLastName("Anna");
		a.sell(2, "Anna");
		b.seat(1).setLastName("Bert");
		b.sell(2, "Bert");
		String bertSave = b.sync.unitState(seatUnit(b, 1)).current().saveId();
		a.tick();
		b.tick();

		untilQuiet(a, b);

		assertConverged(a, b);
		List<OpenConflict> open = b.open();
		assertEquals(2, open.size(), open.toString());
		assertEquals(Set.of(seatUnit(b, 1), seatUnit(b, 2)), Set.of(open.get(0).unit(), open.get(1).unit()));
		assertNotEquals(open.get(0).saveId(), open.get(1).saveId(), "jede Zusammenführung hat ihren Speichervorgang");
		List<ConflictList.Row> rows = new ConflictList(b::open, unit -> unit.relativePath(), (conflict, group) -> false,
				hallId -> null).rows();
		assertEquals(List.of(bertSave, bertSave), rows.stream().map(ConflictList.Row::group).toList());
	}

	/**
	 * Der Verlierer arbeitet seine eigene Zusammenführung ein, sobald sie geschrieben ist, noch bevor der Gewinner sie hat:
	 * Auf dem Sitz steht A's Buchung, B's Buchung "ohne Platz", und nichts gilt als ungespeichert.
	 */
	@Test
	void loserIncorporatesOwnMergeAndShowsBookingWithoutPlace() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		a.sell(1, "Anna");
		String bertId = b.sell(1, "Bert").getId();
		a.tick();
		b.tick();
		UnitKey seat = seatUnit(a, 1);

		for (int round = 0; round < MAX_ROUNDS && notes(b, seat) == 0; round++) {
			clock.advance(ROUND);
			b.tick();
		}

		assertEquals(1, notes(b, seat), "B hat zusammengeführt");
		assertEquals(0, notes(a, seat), "A hat die Zusammenführung noch nicht");
		assertModelShowsDoubleSale(b, 1, "Anna", bertId, "Bert");
	}

	/**
	 * Review Focus 2: Der Gewinner ändert den Kommentar seiner Buchung, ohne zu speichern. Die Zusammenführung des Verlierers
	 * hat auf dem Sitz denselben Inhalt wie sein Stand: Sie geht still in den Vergleichsstand, ohne Zurückstellen und ohne
	 * das Modell anzufassen, und sein nächstes Speichern baut auf ihr auf, statt erneut zu gabeln.
	 */
	@Test
	void winnerWithUnsavedEditAdoptsTheLosersMergeSilently() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		Booking anna = a.sell(1, "Anna");
		b.sell(1, "Bert");
		anna.setComment("Notiz");
		a.tick();
		b.tick();

		untilQuiet(a, b);

		UnitKey seat = seatUnit(a, 1);
		VersionId merge = a.sync.unitState(seat).head().id();
		assertEquals(1, notes(a, seat), "B's Zusammenführung ist beim Gewinner");
		assertNotNull(a.sync.unitState(seat).head().conflict(), "das letzte Glied ist die Zusammenführung");
		assertEquals(merge, a.repository.knownUnit(seat).version(), "der Vergleichsstand hat die Zusammenführung");
		assertEquals(List.of(), a.repository.retryDeferred().deferred(), "nichts zurückgestellt, kein Hinweis");
		assertEquals("Anna", anna.getLastName());
		assertEquals("Notiz", anna.getComment(), "die Eingabe bleibt");
		assertEquals(Set.of(seat), a.repository.locallyChangedUnits(), "ungespeichert ist nur der Kommentar");

		a.repository.saveEvent(a.event);

		Version saved = a.sync.unitState(seat).current();
		assertEquals(List.of(merge), saved.parents(), "auf der Zusammenführung, nicht auf der alten Version");
		assertEquals("Notiz", saved.payload().get("comment").asText());
		untilQuiet(a, b);
		assertConverged(a, b);
		assertTrue(a.open().isEmpty(), a.open().toString());
	}

	/**
	 * Der Verlierer ändert seine Buchung, ohne zu speichern, als seine Zusammenführung eintrifft: Sie wird zurückgestellt,
	 * aber still; den Konflikt zeigt der Dialog, nicht die Fußzeile ("auf Rechner b geändert" wäre falsch).
	 */
	@Test
	void deferredOwnMergeShowsNoHint() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		a.sell(1, "Anna");
		Booking bert = b.sell(1, "Bert");
		bert.setComment("Notiz");
		a.tick();
		b.tick();

		untilQuiet(a, b);

		UnitKey seat = seatUnit(a, 1);
		List<Deferral> deferred = b.repository.retryDeferred().deferred();
		assertEquals(1, deferred.size(), deferred.toString());
		assertEquals(seat, deferred.get(0).unit());
		assertEquals(b.sync.unitState(seat).current().id(), deferred.get(0).version());
		assertTrue(deferred.get(0).silent(), "eine eigene Zusammenführung bekommt keinen Hinweis");
		assertEquals("Bert", bert.getLastName(), "die Eingabe bleibt");
		assertEquals("Notiz", bert.getComment());
		String bertId = bert.getId();
		UnitKey moved = unassignedUnit(b, bertId);
		OpenConflict sale = assertDoubleSale(b, moved, seat);
		// solange zurückgestellt, zeigt B's Modell Bert zweimal: auf dem Sitz (mit der Eingabe) und "ohne Platz"
		assertEquals(2, b.friday().getBookings().stream().filter(booking -> bertId.equals(booking.getId())).count());

		// B speichert seine Eingabe auf der alten Version; sie tritt gegen die Zusammenführung an
		b.repository.saveEvent(b.event);
		untilQuiet(a, b);

		assertConverged(a, b);
		assertEquals("Anna", lastName(a.eventState().get(seat)));
		assertEquals(Set.of(moved), carriers(a, bertId), "Bert lebt in genau einer Einheit");
		assertEquals("Notiz", a.eventState().get(moved).payload().get("comment").asText(), "die Eingabe ist gespeichert");
		assertEquals(List.of(sale.key()), b.open().stream().map(OpenConflict::key).toList(), b.open().toString());
		assertTrue(a.open().isEmpty(), a.open().toString());
		assertModelShowsDoubleSale(b, 1, "Anna", bertId, "Bert");
	}

	/**
	 * KARV-97: Der Verlierer eines Doppelverkaufs verschiebt seine Buchung ungespeichert auf einen anderen Sitz, als seine
	 * Zusammenführung eintrifft. Ihr "ohne Platz" wartet dann still mit dem Sitz (die Buchung ist versetzt), statt sie ein
	 * zweites Mal zu zeigen.
	 */
	@Test
	void doubleSaleLoserWhoMovedTheBookingSeesItOnce() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		String bertId = doubleSaleWhileTheLoserMoves(a, b);

		List<Deferral> deferred = b.repository.retryDeferred().deferred();
		assertTrue(deferred.stream().anyMatch(d -> d.unit().equals(unassignedUnit(b, bertId))), deferred.toString());
		assertTrue(deferred.stream().allMatch(Deferral::silent), "eine eigene Zusammenführung bekommt keinen Hinweis");
		assertEquals(1, b.friday().getBookings().stream().filter(booking -> bertId.equals(booking.getId())).count(),
				"Bert steht einmal, auf dem Sitz, auf den B ihn verschoben hat");
		assertEquals("Bert", b.seat(2).getLastName());
	}

	/**
	 * Wie {@link #doubleSaleLoserWhoMovedTheBookingSeesItOnce}, dann speichert B: Bert soll genau einmal leben, Anna behält
	 * den Sitz, nichts geht verloren.
	 */
	@Test
	void doubleSaleLoserWhoMovedTheBookingKeepsItOnceAfterSaving() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		String bertId = doubleSaleWhileTheLoserMoves(a, b);

		b.repository.saveEvent(b.event);
		untilQuiet(a, b);

		assertConverged(a, b);
		assertEquals("Anna", lastName(a.eventState().get(seatUnit(a, 1))));
		assertEquals(1, carriers(a, bertId).size(), "Bert lebt in genau einer Einheit: " + carriers(a, bertId));
		for (Machine machine : m) {
			assertEquals(1, carriersInModel(machine, bertId).size(), machine.name);
			assertEquals("Anna", machine.seat(1).getLastName(), machine.name);
			assertEquals(Set.of(), machine.repository.locallyChangedUnits(), machine.name);
			assertEquals(List.of(), machine.repository.retryDeferred().deferred(), machine.name);
		}
	}

	/**
	 * KARV-124: Der Verlierer eines Doppelverkaufs storniert seine Buchung ungespeichert, als seine Zusammenführung
	 * eintrifft, und speichert danach. Das Storno gilt: Die Kopie, die die Zusammenführung "ohne Platz" geparkt hat, fällt
	 * weg, statt still weiterzuleben.
	 */
	@Test
	void doubleSaleLoserWhoCancelledTheBookingCancelsItAfterSaving() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		String bertId = doubleSaleWhileTheLoserCancels(a, b);

		b.repository.saveEvent(b.event);
		untilQuiet(a, b);

		assertConverged(a, b);
		assertEquals("Anna", lastName(a.eventState().get(seatUnit(a, 1))));
		assertEquals(Set.of(), carriers(a, bertId), "Bert bleibt storniert");
		for (Machine machine : m) {
			assertEquals(Set.of(), carriersInModel(machine, bertId), machine.name);
			assertEquals("Anna", machine.seat(1).getLastName(), machine.name);
			assertEquals(Set.of(), machine.repository.locallyChangedUnits(), machine.name);
			assertEquals(List.of(), machine.repository.retryDeferred().deferred(), machine.name);
		}
		assertTrue(a.open().isEmpty(), a.open().toString());
	}

	/**
	 * Wie {@link #doubleSaleLoserWhoCancelledTheBookingCancelsItAfterSaving}, aber B ändert Bert "ohne Platz", nachdem er
	 * dort erschienen ist: Die Kopie ist nicht mehr die geparkte, die Änderung kam nach dem Storno und hält Bert am Leben.
	 */
	@Test
	void doubleSaleLoserWhoEditsTheParkedCopyAfterCancellingKeepsIt() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		String bertId = doubleSaleWhileTheLoserCancels(a, b);
		booking(b, bertId).setComment("Notiz");

		b.repository.saveEvent(b.event);
		untilQuiet(a, b);

		assertConverged(a, b);
		UnitKey parked = unassignedUnit(a, bertId);
		assertEquals("Anna", lastName(a.eventState().get(seatUnit(a, 1))));
		assertEquals(Set.of(parked), carriers(a, bertId), "Bert lebt einmal, ohne Platz");
		assertEquals("Notiz", a.eventState().get(parked).payload().get("comment").asText());
	}

	/**
	 * A verkauft Sitz 1 an "Anna", B denselben Sitz an "Bert"; beide speichern. B verschiebt Bert ungespeichert auf Sitz 2,
	 * dann takten beide, bis Ruhe herrscht: Bert verliert den Doppelverkauf.
	 *
	 * @return Berts Kennung
	 */
	private String doubleSaleWhileTheLoserMoves(Machine a, Machine b) throws IOException {
		a.sell(1, "Anna");
		Booking bert = b.sell(1, "Bert");
		assertTrue(BookingSync.assign(b.friday(), b.plan(), bert, b.plan().getSeats().get(2)));
		a.tick();
		b.tick();
		untilQuiet(a, b);
		return bert.getId();
	}

	/**
	 * Wie {@link #doubleSaleWhileTheLoserMoves}, aber B storniert Bert ungespeichert. Danach steht Bert in B's Modell "ohne
	 * Platz", wie ihn die Zusammenführung geparkt hat.
	 *
	 * @return Berts Kennung
	 */
	private String doubleSaleWhileTheLoserCancels(Machine a, Machine b) throws IOException {
		a.sell(1, "Anna");
		Booking bert = b.sell(1, "Bert");
		String bertId = bert.getId();
		bert.clearCustomerData();
		a.tick();
		b.tick();
		untilQuiet(a, b);
		assertEquals(Set.of("null"), carriersInModel(b, bertId), "Bert steht bei B ohne Platz");
		return bertId;
	}

	/**
	 * Absicherung Aufgabe 14: Während B's Zusammenführung zurückgestellt ist, zeigt B's Modell Bert zweimal (auf dem Sitz mit
	 * der Eingabe und "ohne Platz"). A storniert Bert "ohne Platz". Nach dem Einarbeiten und B's Speichern lebt keine falsche
	 * Kopie von Bert, B's Eingabe geht nicht still verloren (Vermerk an B), und nichts bleibt gegabelt.
	 */
	@Test
	void foreignCancellationDuringDeferralLeavesNoFalseCopy() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		a.sell(1, "Anna");
		Booking bert = b.sell(1, "Bert");
		String bertId = bert.getId();
		bert.setComment("Notiz");
		a.tick();
		b.tick();
		untilQuiet(a, b);
		UnitKey seat = seatUnit(a, 1);
		UnitKey moved = unassignedUnit(b, bertId);
		assertEquals(1, b.repository.retryDeferred().deferred().size(), "B's Zusammenführung ist zurückgestellt");
		assertEquals(2, b.friday().getBookings().stream().filter(booking -> bertId.equals(booking.getId())).count());

		Booking aBert = a.friday().getBookings().stream().filter(booking -> bertId.equals(booking.getId())).findFirst()
				.orElseThrow();
		a.friday().getBookings().remove(aBert);
		a.repository.saveEvent(a.event);
		untilQuiet(a, b);
		// die Stornierung trifft bei B die Kopie "ohne Platz"; die Eingabe auf dem Sitz bleibt, weiter zurückgestellt
		List<Booking> bBerts = b.friday().getBookings().stream().filter(booking -> bertId.equals(booking.getId())).toList();
		assertEquals(1, bBerts.size(), bBerts.toString());
		assertFalse(bBerts.get(0).isUnassigned());
		assertEquals("Notiz", bBerts.get(0).getComment(), "die ungespeicherte Eingabe bleibt");
		assertEquals(1, b.repository.retryDeferred().deferred().size());
		b.repository.saveEvent(b.event);
		untilQuiet(a, b);

		assertConverged(a, b);
		assertTrue(a.eventState().get(moved).deleted(), "A's Stornierung gilt");
		assertEquals("Anna", lastName(a.eventState().get(seat)));
		assertEquals(Set.of(), carriers(a, bertId), "keine falsche Kopie von Bert");
		assertTrue(b.open().stream().anyMatch(conflict -> conflict.note() != null
				&& conflict.note().kind() == ConflictNote.Kind.DELETE_WINS && conflict.unit().equals(seat)),
				"B's Eingabe weicht mit Vermerk: " + b.open());
		for (Machine machine : m) {
			assertEquals(0, machine.friday().getBookings().stream().filter(booking -> bertId.equals(booking.getId())).count(),
					machine.name);
			assertEquals("Anna", machine.seat(1).getLastName(), machine.name);
			assertEquals(Set.of(), machine.repository.locallyChangedUnits(), machine.name);
			assertEquals(List.of(), machine.repository.retryDeferred().deferred(), machine.name);
		}
	}

	/**
	 * KARV-118, zwei Rechner: A verschiebt Müller von Hand und ändert ihn (ungespeichert), B storniert ihn auf dem alten
	 * Sitz. Das Storno wird bei A zurückgestellt und beim Speichern vergessen; die Auflösung am alten Sitz (verschoben gegen
	 * storniert) lässt es trotzdem gelten.
	 */
	@Test
	void moveByHandAgainstACancellationLosesWithANoteAfterSaving() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		Booking muller = a.seat(0);
		String mullerId = muller.getId();
		assertTrue(BookingSync.assign(a.friday(), a.plan(), muller, a.plan().getSeats().get(1)));
		muller.setFirstName("Hans");
		b.seat(0).clearCustomerData();
		b.repository.saveEvent(b.event);
		for (int round = 0; round < 4 && a.repository.retryDeferred().deferred().isEmpty(); round++) {
			clock.advance(ROUND);
			b.tick();
			clock.advance(ROUND);
			a.tick();
		}
		assertEquals(List.of(seatUnit(a, 0)), a.repository.retryDeferred().deferred().stream().map(Deferral::unit).toList(),
				"das Storno wartet auf A's Eingabe");

		a.repository.saveEvent(a.event);
		untilQuiet(a, b);

		assertCancellationWinsWithRestorableNote(a, mullerId, m);
		for (Machine machine : m) {
			assertEquals(mullerId, machine.seat(1).getId(), machine.name + ": wiederhergestellt auf A's neuem Sitz");
		}
	}

	/**
	 * KARV-118, zwei Rechner: B storniert Müller und stellt danach die Vorstellung auf eine andere Halle um. A bekommt zuerst
	 * nur die Umstellung (Müller wird versetzt, ohne Sitz in der neuen Bestuhlung "ohne Platz") und ändert Müller
	 * ungespeichert; das Storno wird zurückgestellt, dann speichert A.
	 */
	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	void editOfABookingMovedByASwitchLosesToTheCancellationBeforeIt(boolean withSeats) throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		Hall other = secondHall(withSeats, m);
		String mullerId = a.seat(0).getId();
		UnitKey presentation = UnitKey.presentation(a.event.getId(), a.friday().getId());
		b.seat(0).clearCustomerData();
		b.repository.saveEvent(b.event);
		b.friday().setHallId(other.getId());
		Syncs.switchPlan(b.friday(), other.getSeatingPlans().get(0));
		b.repository.saveEvent(b.event);
		clock.advance(ROUND);
		b.tick();
		// A arbeitet die Meldungen von Hand ein, um das Zeitfenster zu treffen
		a.events.halls = null;
		clock.advance(ROUND);
		a.tick();
		Booking moved = editMovedBooking(a, mullerId, presentation);
		assertEquals(!withSeats, moved.isUnassigned());
		String newSeatId = moved.getSeatId();

		saveAfterDeferral(a, m);

		assertCancellationWinsWithRestorableNote(a, mullerId, m);
		for (Machine machine : m) {
			Booking restored = booking(machine, mullerId);
			assertEquals(!withSeats, restored.isUnassigned(), machine.name);
			if (withSeats) {
				assertEquals(newSeatId, restored.getSeatId(), machine.name + ": wiederhergestellt auf A's neuem Sitz");
			}
		}
	}

	/**
	 * KARV-118, zwei Rechner: A ändert Müller auf seinem Sitz (ungespeichert). B storniert Müller und löscht danach dessen
	 * Tisch aus der Halle. Bei A kommt zuerst die Halle an, und der Abgleich setzt Müller "ohne Platz"; dann kommt das
	 * Storno und wird zurückgestellt, und A speichert.
	 */
	@Test
	void editOfABookingDerivedAwayAfterwardsLosesToTheCancellation() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		Booking muller = a.seat(0);
		String mullerId = muller.getId();
		muller.setFirstName("Hans");
		b.seat(0).clearCustomerData();
		b.repository.saveEvent(b.event);
		b.plan().deleteTable(b.plan().getTables().get(0));
		b.halls.saveHall(b.hall);
		clock.advance(ROUND);
		b.tick();
		// A arbeitet die Meldungen von Hand ein: zuerst die Halle samt Abgleich wie die App, dann das Event
		a.events.halls = null;
		clock.advance(ROUND);
		a.tick();
		a.hall = a.halls.reloadHalls().get(0);
		a.repository.deriving(a.event, () -> Syncs.sync(a.friday(), a.plan()));
		assertTrue(muller.isUnassigned(), "der Abgleich setzt Müller ohne Platz");
		assertEquals("Hans", muller.getFirstName());

		saveAfterDeferral(a, m);

		assertCancellationWinsWithRestorableNote(a, mullerId, m);
		for (Machine machine : m) {
			assertTrue(booking(machine, mullerId).isUnassigned(), machine.name + ": wiederhergestellt ohne Platz");
		}
	}

	/**
	 * KARV-118, drei Rechner: C stellt die Vorstellung auf eine andere Halle um, B kennt die Umstellung nicht und storniert
	 * Müller auf dem alten Sitz. A bekommt zuerst nur die Umstellung (Müller wird versetzt) und ändert Müller ungespeichert;
	 * C's neuer Sitz und das Storno werden zurückgestellt, dann speichert A. Mit {@code othersResolveFirst} sind B und C sich
	 * am alten Sitz schon einig (die Kopie ist gelöscht), bevor A speichert; früher galt A's Erstfassung am neuen Sitz dann
	 * als neuer Verkauf, und das Storno ging verloren. Sonst speichert A vorher, und A's Eingabe wich mit dem falschen
	 * Vermerk.
	 */
	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void editOfABookingMovedByAForeignSwitchLosesToACancellationWithNote(boolean othersResolveFirst) throws IOException {
		Machine[] m = machines("a", "b", "c");
		Machine a = m[0];
		Machine b = m[1];
		Machine c = m[2];
		setUp(a, b, c);
		Hall other = secondHall(true, m);
		String mullerId = a.seat(0).getId();
		String oldSeatId = a.seat(0).getSeatId();
		UnitKey presentation = UnitKey.presentation(a.event.getId(), a.friday().getId());
		// A arbeitet die Meldungen von Hand ein, um das Zeitfenster zu treffen
		a.events.halls = null;
		c.friday().setHallId(other.getId());
		Syncs.switchPlan(c.friday(), other.getSeatingPlans().get(0));
		c.repository.saveEvent(c.event);
		b.seat(0).clearCustomerData();
		b.repository.saveEvent(b.event);
		clock.advance(ROUND);
		c.tick();
		b.tick();
		if (othersResolveFirst) {
			untilQuiet(b, c);
		}
		for (int round = 0; round < 3; round++) {
			clock.advance(ROUND);
			a.tick();
		}
		Booking moved = editMovedBooking(a, mullerId, presentation);
		assertNotEquals(oldSeatId, moved.getSeatId(), "Müller ist versetzt");
		UnitKey newSeat = UnitKey.booking(a.event.getId(), a.friday().getId(), moved.getSeatId());

		saveAfterDeferral(a, m);

		// KARV-93: je nach Verlauf steht der Vermerk am alten Sitz (gegabelte Quelle) oder am neuen; er wirkt am neuen
		assertEquals(List.of(newSeat), a.open().stream().map(OpenConflict::target).toList(), a.open().toString());
		assertCancellationWinsWithRestorableNote(a, mullerId, m);
		for (Machine machine : m) {
			assertEquals(newSeat.bookingDir(), booking(machine, mullerId).getSeatId(), machine.name);
		}
	}

	/**
	 * Zwei Rechner: B stellt die Vorstellung auf eine andere Halle um. A bekommt zuerst nur die Umstellung (Müller wird
	 * versetzt) und storniert Müller auf dem neuen Sitz, bevor dessen Einheit eintrifft. Mit {@code saveFirst} speichert A
	 * vorher, sonst trifft der Rest erst ein und A speichert danach.
	 */
	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	void cancellationOfABookingMovedByAForeignSwitchSurvives(boolean saveFirst) throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		Hall other = secondHall(true, m);
		String mullerId = a.seat(0).getId();
		UnitKey presentation = UnitKey.presentation(a.event.getId(), a.friday().getId());
		b.friday().setHallId(other.getId());
		Syncs.switchPlan(b.friday(), other.getSeatingPlans().get(0));
		b.repository.saveEvent(b.event);
		clock.advance(ROUND);
		b.tick();
		// A arbeitet die Meldungen von Hand ein, um das Zeitfenster zu treffen
		a.events.halls = null;
		clock.advance(ROUND);
		a.tick();
		a.repository.applyForeign(List.of(presentation));
		Booking moved = booking(a, mullerId);
		UnitKey newSeat = UnitKey.booking(a.event.getId(), a.friday().getId(), moved.getSeatId());
		moved.clearCustomerData();
		assertEquals(Set.of(), carriersInModel(a, mullerId), "storniert");

		if (saveFirst) {
			a.repository.saveEvent(a.event);
			a.repository.applyForeign(List.copyOf(a.eventState().keySet()));
		} else {
			a.repository.applyForeign(List.copyOf(a.eventState().keySet()));
			assertEquals(Set.of(), carriersInModel(a, mullerId), "das Storno bleibt im Modell");
			a.repository.saveEvent(a.event);
		}
		a.events.halls = a.halls;
		untilQuiet(m);

		assertConverged(m);
		assertEquals(Set.of(), carriers(a, mullerId), "das Storno gilt");
		assertEquals(List.of(), a.open(), "A");
		if (saveFirst) {
			// A's Löschung am alten Sitz gabelt gegen B's Umstellung: verschoben gegen storniert, das Storno gewinnt
			List<OpenConflict> open = b.open();
			assertEquals(1, open.size(), open.toString());
			assertEquals(ConflictNote.Kind.DELETE_WINS, open.get(0).note().kind());
			assertEquals(newSeat, open.get(0).note().moved(), "B kann Müller auf dem neuen Sitz wiederherstellen");
		} else {
			assertEquals(List.of(), b.open(), "die Löschung setzt auf B's Fassung auf: keine Gabelung");
		}
		for (Machine machine : m) {
			assertEquals(Set.of(), carriersInModel(machine, mullerId), machine.name);
			assertEquals(Set.of(), machine.repository.locallyChangedUnits(), machine.name);
			assertEquals(List.of(), machine.repository.retryDeferred().deferred(), machine.name);
		}
	}

	/**
	 * KARV-119, wie {@link #cancellationOfABookingMovedByAForeignSwitchSurvives}, aber B ändert Müller nach der Umstellung
	 * noch einmal und speichert erneut: Mit {@code moved} setzt B ihn von Hand auf den anderen neuen Sitz, sonst heißt er
	 * danach "Meier". Bei A trifft also nicht der Stand ein, den der Abgleich abgeleitet hat. "Meier" weicht mit Vermerk bei
	 * B. Das Versetzen von Hand geht im Storno auf, wenn A nach dem Eintreffen speichert; speichert A vorher, folgt die
	 * Auflösung am alten Sitz dem zweiten Umzug (KARV-120), und es weicht ebenfalls mit Vermerk.
	 */
	@ParameterizedTest
	@CsvSource({ "false,false", "false,true", "true,false", "true,true" })
	void cancellationOfABookingMovedByAForeignSwitchSurvivesALaterForeignChange(boolean moved, boolean saveFirst)
			throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		Hall other = secondHall(true, m);
		SeatingPlan otherPlan = other.getSeatingPlans().get(0);
		String mullerId = a.seat(0).getId();
		UnitKey presentation = UnitKey.presentation(a.event.getId(), a.friday().getId());
		b.friday().setHallId(other.getId());
		Syncs.switchPlan(b.friday(), otherPlan);
		b.repository.saveEvent(b.event);
		Booking atB = booking(b, mullerId);
		if (moved) {
			String target = otherPlan.getSeats().stream().map(seat -> seat.getId())
					.filter(id -> !id.equals(atB.getSeatId())).findFirst().orElseThrow();
			assertTrue(BookingSync.assign(b.friday(), otherPlan, atB, otherPlan.findSeat(target)));
		} else {
			atB.setLastName("Meier");
		}
		b.repository.saveEvent(b.event);
		clock.advance(ROUND);
		b.tick();
		// A arbeitet die Meldungen von Hand ein, um das Zeitfenster zu treffen
		a.events.halls = null;
		clock.advance(ROUND);
		a.tick();
		a.repository.applyForeign(List.of(presentation));
		booking(a, mullerId).clearCustomerData();

		if (saveFirst) {
			a.repository.saveEvent(a.event);
			a.repository.applyForeign(List.copyOf(a.eventState().keySet()));
		} else {
			a.repository.applyForeign(List.copyOf(a.eventState().keySet()));
			assertEquals(Set.of(), carriersInModel(a, mullerId), "das Storno bleibt im Modell");
			a.repository.saveEvent(a.event);
		}
		a.repository.retryDeferred();
		a.events.halls = a.halls;
		untilQuiet(m);

		assertConverged(m);
		assertEquals(Set.of(), carriers(a, mullerId), "das Storno gilt");
		assertEquals(List.of(), a.open(), "A");
		List<OpenConflict> open = b.open();
		assertEquals(moved && !saveFirst ? 0 : 1, open.size(), open.toString());
		if (!open.isEmpty()) {
			assertEquals(ConflictNote.Kind.DELETE_WINS, open.get(0).note().kind(), "B's Änderung weicht mit Vermerk");
		}
		for (Machine machine : m) {
			assertEquals(Set.of(), carriersInModel(machine, mullerId), machine.name);
			assertEquals(Set.of(), machine.repository.locallyChangedUnits(), machine.name);
			assertEquals(List.of(), machine.repository.retryDeferred().deferred(), machine.name);
		}
	}

	/**
	 * KARV-97, zwei Rechner: B wechselt die Halle, mit {@code foreignChange} heißt Müller dabei mit Vornamen "Hans". Bei A
	 * kommt erst nur die Vorstellung an; der Abgleich setzt Müller auf denselben neuen Sitz wie bei B, und der Nutzer
	 * verschiebt ihn auf den anderen, bevor Bs Buchungsstände eintreffen. Diese warten gemeinsam; A's Speichern zieht vom
	 * alten Sitz um und gabelt dort gegen Bs Umstellung. Beide umgezogen (E7): B hat zuerst gespeichert, Müller bleibt auf
	 * Bs Sitz, mit Bs Feldern; A's Platzwahl weicht mit Vermerk "Platz". Mit {@code saveFirst} speichert A, bevor Bs
	 * Buchungsstände eintreffen.
	 */
	@ParameterizedTest
	@CsvSource({ "false,false", "false,true", "true,false", "true,true" })
	void userMoveOfADerivedBookingMeetsTheForeignSwitch(boolean foreignChange, boolean saveFirst) throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		Hall other = secondHall(true, m);
		SeatingPlan otherPlan = other.getSeatingPlans().get(0);
		String mullerId = a.seat(0).getId();
		UnitKey presentation = UnitKey.presentation(a.event.getId(), a.friday().getId());
		b.friday().setHallId(other.getId());
		Syncs.switchPlan(b.friday(), otherPlan);
		if (foreignChange) {
			booking(b, mullerId).setFirstName("Hans");
		}
		b.repository.saveEvent(b.event);
		String bSeat = booking(b, mullerId).getSeatId();
		clock.advance(ROUND);
		b.tick();
		// A arbeitet die Meldungen von Hand ein, um das Zeitfenster zu treffen
		a.events.halls = null;
		clock.advance(ROUND);
		a.tick();
		a.repository.applyForeign(List.of(presentation));
		Booking atA = booking(a, mullerId);
		assertEquals(bSeat, atA.getSeatId(), "der Abgleich setzt Müller wie B");
		Seat chosen = otherPlan.getSeats().stream().filter(seat -> !seat.getId().equals(bSeat)).findFirst().orElseThrow();
		assertTrue(BookingSync.assign(a.friday(), otherPlan, atA, chosen));
		UnitKey bUnit = UnitKey.booking(a.event.getId(), a.friday().getId(), bSeat);

		if (saveFirst) {
			a.repository.saveEvent(a.event);
			a.repository.applyForeign(List.copyOf(a.eventState().keySet()));
		} else {
			assertEquals(Set.of(seatUnit(a, 0), bUnit), a.repository.applyForeign(List.copyOf(a.eventState().keySet()))
					.deferred().stream().map(Deferral::unit).collect(Collectors.toSet()),
					"alter und abgeleiteter Sitz warten gemeinsam auf die Platzwahl");
			assertEquals(Set.of(chosen.getId()), carriersInModel(a, mullerId), "Müller steht einmal, auf dem gewählten Sitz");
			a.repository.saveEvent(a.event);
		}
		a.repository.retryDeferred();
		a.events.halls = a.halls;
		untilQuiet(m);

		assertConverged(m);
		assertEquals(Set.of(bUnit), carriers(a, mullerId), "Bs Umzug gilt, B hat zuerst gespeichert");
		List<OpenConflict> open = a.open();
		assertEquals(1, open.size(), open.toString());
		assertEquals(ConflictNote.Kind.FIELDS, open.get(0).note().kind(), open.toString());
		assertTrue(open.get(0).note().fields().stream().anyMatch(f -> BookingPolicy.PLACE_GROUP.equals(f.group())),
				"A's Platzwahl weicht mit Vermerk: " + open);
		assertEquals(List.of(), b.open(), "B");
		assertTrue(a.sync.history(bUnit).stream().noneMatch(v -> v.deleted() && v.marks().movedTo() == null),
				"Bs Sitz wird nie wie storniert gelöscht");
		for (Machine machine : m) {
			assertEquals(Set.of(bSeat), carriersInModel(machine, mullerId), machine.name);
			assertEquals(foreignChange ? "Hans" : null, booking(machine, mullerId).getFirstName(),
					machine.name + ": Bs Änderung geht nicht verloren");
			assertEquals(Set.of(), machine.repository.locallyChangedUnits(), machine.name);
			assertEquals(List.of(), machine.repository.retryDeferred().deferred(), machine.name);
		}
	}

	/**
	 * KARV-120, zwei Rechner: A storniert Müller und speichert. B verschiebt ihn zur gleichen Zeit zweimal hintereinander und
	 * speichert jedes Mal. Das Storno gilt auf beiden Rechnern; Bs Verschieben weicht mit Vermerk.
	 */
	@Test
	void cancellationWinsAgainstTwoMoves() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		String mullerId = a.seat(0).getId();
		a.seat(0).clearCustomerData();
		a.repository.saveEvent(a.event);
		Booking atB = booking(b, mullerId);
		assertTrue(BookingSync.assign(b.friday(), b.plan(), atB, b.plan().getSeats().get(1)));
		b.repository.saveEvent(b.event);
		assertTrue(BookingSync.assign(b.friday(), b.plan(), atB, b.plan().getSeats().get(2)));
		b.repository.saveEvent(b.event);

		untilQuiet(m);

		assertConverged(m);
		assertEquals(Set.of(), carriers(a, mullerId), "das Storno gilt");
		assertEquals(List.of(), a.open(), "A");
		List<OpenConflict> open = b.open();
		assertEquals(1, open.size(), open.toString());
		assertEquals(ConflictNote.Kind.DELETE_WINS, open.get(0).note().kind());
		assertEquals(seatUnit(b, 2), open.get(0).note().moved(), "B stellt Müller auf dem letzten Sitz wieder her");
		for (Machine machine : m) {
			assertEquals(Set.of(), carriersInModel(machine, mullerId), machine.name);
			assertEquals(Set.of(), machine.repository.locallyChangedUnits(), machine.name);
			assertEquals(List.of(), machine.repository.retryDeferred().deferred(), machine.name);
		}
	}

	/** Die Sitze (bzw. "ohne Platz") der Buchungen mit Daten und dieser Kennung im Modell des Rechners. */
	private static Set<String> carriersInModel(Machine machine, String bookingId) {
		Set<String> seats = new HashSet<>();
		machine.friday().getBookings().stream().filter(x -> x.hasData() && bookingId.equals(x.getId()))
				.forEach(x -> seats.add(String.valueOf(x.getSeatId())));
		return seats;
	}

	/**
	 * Das Storno der Buchung gilt auf allen Rechnern. {@code loser} hat genau einen offenen Konflikt, den Vermerk
	 * "Gelöscht" mit seinem Stand (Vorname "Hans"), und nichts ist ungespeichert oder zurückgestellt. "Buchung
	 * wiederherstellen" bringt diesen Stand auf allen Rechnern zurück.
	 */
	private void assertCancellationWinsWithRestorableNote(Machine loser, String bookingId, Machine... machines)
			throws IOException {
		assertConverged(machines);
		assertEquals(Set.of(), carriers(loser, bookingId), "das Storno gilt");
		List<OpenConflict> open = loser.open();
		assertEquals(1, open.size(), open.toString());
		OpenConflict conflict = open.get(0);
		assertEquals(ConflictNote.Kind.DELETE_WINS, conflict.note().kind(), open.toString());
		// die verworfene Version liegt auf dem Ziel des Vermerks; dort sucht und schreibt das Wiederherstellen
		assertEquals("Hans", loser.sync.version(conflict.target(), conflict.note().dropped()).payload().get("firstName")
				.asText(), "der Vermerk trägt den eigenen Stand zum Wiederherstellen");
		for (Machine machine : machines) {
			assertTrue(machine.friday().getBookings().stream().noneMatch(x -> bookingId.equals(x.getId())), machine.name);
			assertEquals(Set.of(), machine.repository.locallyChangedUnits(), machine.name);
			assertEquals(List.of(), machine.repository.retryDeferred().deferred(), machine.name);
		}

		List<ConflictList.Row> rows = new ConflictList(loser::open, unit -> unit.relativePath(),
				(adopted, group) -> false, hallId -> null).rows();
		assertEquals(1, rows.size(), rows.toString());
		ConflictList.Row row = rows.get(0);
		assertEquals(ConflictList.Action.RESTORE_BOOKING, row.action());
		new ConflictActions(loser.repository, loser.halls, new ChangeTracker<>(Event::getId),
				new ChangeTracker<>(Hall::getId), new EditingUnits(), loser.sync, event -> {
					loser.repository.saveEvent(event);
					return true;
				}, hall -> true).restoreBooking(row);
		untilQuiet(machines);

		assertConverged(machines);
		assertEquals(List.of(), loser.open());
		for (Machine machine : machines) {
			assertEquals("Hans", booking(machine, bookingId).getFirstName(), machine.name);
		}
	}

	/** Die Buchung mit dieser Kennung im Modell des Rechners. */
	private static Booking booking(Machine machine, String bookingId) {
		return machine.friday().getBookings().stream().filter(x -> bookingId.equals(x.getId())).findFirst()
				.orElseThrow(() -> new AssertionError(machine.name + ": die Buchung fehlt"));
	}

	/**
	 * Bei {@code machine} kommt nur die Vorstellung an (der Abgleich versetzt die Buchung), dann ändert der Nutzer den
	 * Vornamen der Buchung ungespeichert in "Hans". Der Rechner arbeitet nichts selbsttätig ein ({@code events.halls} ist
	 * {@code null}).
	 */
	private static Booking editMovedBooking(Machine machine, String bookingId, UnitKey presentation) {
		machine.repository.applyForeign(List.of(presentation));
		Booking moved = booking(machine, bookingId);
		moved.setFirstName("Hans");
		return moved;
	}

	/**
	 * Bei {@code machine} kommt alles Übrige an und wartet auf die Eingabe des Nutzers; dann speichert er, arbeitet wieder
	 * selbsttätig ein, und alle Rechner takten, bis Ruhe herrscht.
	 */
	private void saveAfterDeferral(Machine machine, Machine... machines) throws IOException {
		assertFalse(machine.repository.applyForeign(List.copyOf(machine.eventState().keySet())).deferred().isEmpty(),
				"die fremden Stände warten auf die Eingabe");
		assertEquals("Hans", machine.friday().getBookings().stream().filter(Booking::hasData).findFirst().orElseThrow()
				.getFirstName(), "die Eingabe bleibt");
		machine.repository.saveEvent(machine.event);
		machine.events.halls = machine.halls;
		untilQuiet(machines);
	}

	/**
	 * Eine zweite Halle "Bürgerhaus", angelegt vom ersten Rechner und bei allen angekommen; die Repositories aller Rechner
	 * finden ihre Hallen über ihr Hallen-Repository. Mit {@code withSeats} hat ihre Bestuhlung eine Reihe A mit einem Tisch
	 * zu 2 Sitzen, sonst keinen Sitz.
	 */
	private Hall secondHall(boolean withSeats, Machine... machines) {
		Hall other = new Hall();
		other.setName("Bürgerhaus");
		SeatingPlan plan = other.addSeatingPlan();
		if (withSeats) {
			TableRow row = plan.addRow();
			row.setLabel("A");
			plan.fillRow(row, 1, 2);
		}
		machines[0].halls.saveHall(other);
		machines[0].tick();
		clock.advance(ROUND);
		for (Machine machine : machines) {
			if (machine != machines[0]) {
				machine.tick();
			}
			machine.repository.setHallLookup(machine.halls::findById);
		}
		return other;
	}

	/** Die lebenden Einheiten des Events, deren Buchung diese Kennung trägt. */
	private static Set<UnitKey> carriers(Machine machine, String bookingId) {
		Set<UnitKey> carriers = new HashSet<>();
		machine.eventState().forEach((unit, snapshot) -> {
			if (!snapshot.deleted() && snapshot.payload() != null && snapshot.payload().has("id")
					&& bookingId.equals(snapshot.payload().get("id").asText())) {
				carriers.add(unit);
			}
		});
		return carriers;
	}

	/**
	 * B kennt die Niederlage schon (sie steht in seinem Index), wird beendet und startet neu, während der gemeinsame Ordner
	 * fehlt: Der Start löst lokal auf, binnen der 5 Minuten ist genau ein Doppelverkauf offen und das Modell zeigt ihn. Nach
	 * der Rückkehr bleibt es ein Vermerk und ein offener Konflikt, und alle Rechner laufen zusammen.
	 */
	@Test
	void offlineStartWithKnownLossResolvesAndShowsOneConflict() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		a.sell(1, "Anna");
		String bertId = b.sell(1, "Bert").getId();
		a.tick();
		clock.advance(ROUND);
		b.tick();
		UnitKey seat = seatUnit(a, 1);
		assertEquals(1, b.sync.unitState(seat).lost().size(), "B hat verloren und wartet noch auf A's Liste");
		assertTrue(b.open().isEmpty());

		Machine restarted = b.restartOffline();

		UnitKey moved = unassignedUnit(restarted, bertId);
		OpenConflict conflict = assertDoubleSale(restarted, moved, seat);
		assertModelShowsDoubleSale(restarted, 1, "Anna", bertId, "Bert");
		clock.advance(ROUND);
		restarted.tick();
		assertEquals(SyncState.OFFLINE, restarted.sync.syncState().get());
		assertEquals(List.of(conflict), restarted.open(), "ohne Verbindung bleibt es ein Konflikt");

		restarted.down.set(false);
		untilQuiet(a, restarted);

		assertConverged(a, restarted);
		assertEquals(List.of(conflict.key()), restarted.open().stream().map(OpenConflict::key).toList());
		assertEquals(1, notes(restarted, seat));
		assertEquals(1, notes(a, seat));
		assertTrue(a.open().isEmpty(), a.open().toString());
		assertModelShowsDoubleSale(a, 1, "Anna", bertId, "Bert");
		assertModelShowsDoubleSale(restarted, 1, "Anna", bertId, "Bert");
	}

	/**
	 * Beide ändern dasselbe Feld des Event-Kopfs und dieselbe Feldgruppe der Vorstellung verschieden: Je Einheit entsteht ein
	 * FIELDS-Vermerk aus ihrer eigenen Strategie. Die Gruppe "schedule" (Datum und Uhrzeit) kennt nur
	 * {@link PresentationPolicy}; fehlte eine Strategie, gäbe es nur "Deren" mit einem UNMERGED-Vermerk.
	 */
	@Test
	void headAndPresentationFieldConflictsUseTheirPolicies() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		a.event.setDescription("Annas Beschreibung");
		a.friday().setTime(LocalTime.of(19, 11));
		a.repository.saveEvent(a.event);
		b.event.setDescription("Berts Beschreibung");
		b.friday().setTime(LocalTime.of(20, 11));
		b.repository.saveEvent(b.event);
		a.tick();
		b.tick();

		untilQuiet(a, b);

		assertConverged(a, b);
		UnitKey head = UnitKey.event(a.event.getId());
		UnitKey presentation = UnitKey.presentation(a.event.getId(), a.friday().getId());
		Map<UnitKey, ConflictNote> notes = new HashMap<>();
		b.open().forEach(conflict -> notes.put(conflict.unit(), conflict.note()));
		assertEquals(Set.of(head, presentation), notes.keySet(), b.open().toString());
		ConflictNote headNote = notes.get(head);
		assertEquals(ConflictNote.Kind.FIELDS, headNote.kind());
		assertEquals(List.of("description"), headNote.fields().stream().map(ConflictNote.FieldConflict::group).toList());
		assertEquals("Berts Beschreibung", headNote.fields().get(0).mine().get("description").asText());
		assertEquals("Annas Beschreibung", headNote.fields().get(0).theirs().get("description").asText());
		ConflictNote presentationNote = notes.get(presentation);
		assertEquals(ConflictNote.Kind.FIELDS, presentationNote.kind());
		assertEquals(List.of("schedule"),
				presentationNote.fields().stream().map(ConflictNote.FieldConflict::group).toList());
		assertTrue(a.open().isEmpty(), a.open().toString());
		// beide Modelle zeigen die Werte des Gewinners
		for (Machine machine : m) {
			assertEquals("Annas Beschreibung", machine.event.getDescription(), machine.name);
			assertEquals(LocalTime.of(19, 11), machine.friday().getTime(), machine.name);
			assertEquals(Set.of(), machine.repository.locallyChangedUnits(), machine.name);
		}
	}

	/**
	 * Drei Rechner verkaufen denselben Platz. Die Zusammenführungen der beiden Verlierer gabeln ihrerseits; die zweite
	 * Runde läuft ohne neuen Vermerk zusammen. Jeder Verlierer hat genau seine eigene Buchung "ohne Platz".
	 */
	@Test
	void threeMachinesSellingOneSeatConverge() throws IOException {
		Machine[] m = machines("a", "b", "c");
		Machine a = m[0];
		Machine b = m[1];
		Machine c = m[2];
		setUp(a, b, c);
		a.sell(1, "Anna");
		String bertId = b.sell(1, "Bert").getId();
		String carlaId = c.sell(1, "Carla").getId();
		a.tick();
		b.tick();
		c.tick();

		untilQuiet(a, b, c);

		assertConverged(a, b, c);
		UnitKey seat = seatUnit(a, 1);
		assertEquals("Anna", lastName(a.eventState().get(seat)));
		UnitKey bertMoved = unassignedUnit(b, bertId);
		UnitKey carlaMoved = unassignedUnit(c, carlaId);
		Map<UnitKey, UnitSnapshot> withoutPlace = unassigned(a);
		assertEquals(Set.of(bertMoved, carlaMoved), withoutPlace.keySet());
		assertWithoutPlace(withoutPlace.get(bertMoved), "Bert");
		assertWithoutPlace(withoutPlace.get(carlaMoved), "Carla");
		assertDoubleSale(b, bertMoved, seat);
		assertDoubleSale(c, carlaMoved, seat);
		assertTrue(a.open().isEmpty(), "der Gewinner hat keinen Konflikt: " + a.open());
		// die Zusammenführungen beider Verlierer gabelten; die zweite Runde führte sie ohne neuen Vermerk zusammen
		Version head = a.sync.unitState(seat).head();
		assertNull(head.conflict());
		assertEquals(2, head.parents().size());
		Map<VersionId, Version> byId = new HashMap<>();
		a.sync.history(seat).forEach(version -> byId.put(version.id(), version));
		for (VersionId parent : head.parents()) {
			assertEquals(ConflictNote.Kind.DOUBLE_SALE, byId.get(parent).conflict().kind());
		}
		assertEquals(2, notes(a, seat));
	}

	/**
	 * KARV-201 mit drei Rechnern: Sitz 1 trägt Nora, alle drei stornieren sie und verkaufen den Sitz neu. A lädt zuerst
	 * hoch und behält ihn; die Buchungen von B und C leben je genau einmal "ohne Platz", jede mit ihrem Vermerk. Die
	 * Zusammenführungen der beiden Verlierer gabeln und werden gegeneinander aufgelöst, ohne dass eine Buchung dazukommt.
	 */
	@Test
	void threeMachinesResellingOneSeatKeepAllBookings() throws IOException {
		Machine[] m = machines("a", "b", "c");
		Machine a = m[0];
		Machine b = m[1];
		Machine c = m[2];
		setUp(a, b, c);
		a.sell(1, "Nora");
		untilQuiet(a, b, c);
		Map<Machine, String> sold = new LinkedHashMap<>();
		for (Machine machine : m) {
			machine.seat(1).clearCustomerData();
			sold.put(machine, machine.sell(1, "Kunde " + machine.name).getId());
		}
		a.tick();
		b.tick();
		c.tick();

		untilQuiet(a, b, c);

		assertConverged(a, b, c);
		UnitKey seat = seatUnit(a, 1);
		UnitKey bMoved = unassignedUnit(a, sold.get(b));
		UnitKey cMoved = unassignedUnit(a, sold.get(c));
		assertEquals("Kunde a", lastName(a.eventState().get(seat)));
		Map<UnitKey, UnitSnapshot> withoutPlace = unassigned(a);
		assertEquals(Set.of(bMoved, cMoved), withoutPlace.keySet());
		assertWithoutPlace(withoutPlace.get(bMoved), "Kunde b");
		assertWithoutPlace(withoutPlace.get(cMoved), "Kunde c");
		assertDoubleSale(b, bMoved, seat);
		assertDoubleSale(c, cMoved, seat);
		assertTrue(a.open().isEmpty(), "der Gewinner hat keinen Konflikt: " + a.open());
		for (Machine machine : m) {
			assertEquals(Set.of(String.valueOf(seat.bookingDir())), carriersInModel(machine, sold.get(a)), machine.name);
			assertEquals(Set.of("null"), carriersInModel(machine, sold.get(b)), machine.name);
			assertEquals(Set.of("null"), carriersInModel(machine, sold.get(c)), machine.name);
		}
		assertSettled(m);
	}

	/**
	 * B erkennt die Niederlage noch online, der gemeinsame Ordner fällt weg, bevor B zusammenführt: Die Auflösung läuft
	 * lokal, der Konflikt ist sofort offen. Nach der Rückkehr wird die Zusammenführung hochgeladen; es entsteht weder ein
	 * zweiter Vermerk noch ein zweiter offener Konflikt.
	 */
	@Test
	void offlineLossIsResolvedLocallyAndStaysOneConflict() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		a.sell(1, "Anna");
		String bertId = b.sell(1, "Bert").getId();
		a.tick();
		clock.advance(ROUND);
		b.tick();
		UnitKey seat = seatUnit(a, 1);
		assertEquals(1, b.sync.unitState(seat).lost().size(), "B hat verloren und wartet noch auf A's Liste");
		assertTrue(b.open().isEmpty());

		b.down.set(true);
		clock.advance(Duration.ofSeconds(2));
		b.tick();

		assertEquals(SyncState.OFFLINE, b.sync.syncState().get());
		UnitState offline = b.sync.unitState(seat);
		assertTrue(offline.lost().isEmpty(), "lokal aufgelöst");
		assertEquals(1, offline.pending().size(), "die Zusammenführung steht aus");
		UnitKey moved = unassignedUnit(b, bertId);
		assertTrue(b.sync.unitState(moved).provisional());
		OpenConflict conflict = assertDoubleSale(b, moved, seat);
		assertEquals(offline.pending().get(0).id(), conflict.id());

		clock.advance(ROUND);
		b.tick();
		assertEquals(List.of(conflict), b.open(), "ohne Verbindung bleibt es ein Konflikt");

		b.down.set(false);
		untilQuiet(a, b);

		assertConverged(a, b);
		assertEquals(List.of(conflict.key()), b.open().stream().map(OpenConflict::key).toList());
		assertEquals(1, notes(b, seat));
		assertEquals(1, notes(a, seat));
		assertEquals(conflict.id(), a.sync.unitState(seat).head().id());
		assertEquals(Set.of(moved), unassigned(a).keySet());
		assertWithoutPlace(unassigned(a).get(moved), "Bert");
		assertTrue(a.open().isEmpty());
	}

	/** Beide ändern den Namen derselben Buchung verschieden: Der Wert des Gewinners gilt, der Vermerk hat beide Werte. */
	@Test
	void fieldConflictKeepsWinnerValueAndNotesBoth() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		a.sell(0, "Meier");
		b.sell(0, "Maier");
		a.tick();
		b.tick();

		untilQuiet(a, b);

		assertConverged(a, b);
		UnitKey seat = seatUnit(a, 0);
		assertEquals("Meier", lastName(a.eventState().get(seat)));
		assertTrue(unassigned(a).isEmpty(), "dieselbe Buchung: kein Doppelverkauf");
		List<OpenConflict> open = b.open();
		assertEquals(1, open.size(), open.toString());
		ConflictNote note = open.get(0).note();
		assertEquals(ConflictNote.Kind.FIELDS, note.kind());
		assertEquals(seat, open.get(0).unit());
		assertEquals(1, note.fields().size());
		ConflictNote.FieldConflict customer = note.fields().get(0);
		assertEquals("customer", customer.group());
		assertEquals("Maier", customer.mine().get("lastName").asText());
		assertEquals("Meier", customer.theirs().get("lastName").asText());
		assertTrue(a.open().isEmpty(), a.open().toString());
	}

	/** KARV-199: Beide Kassen tragen gleichzeitig eine Zahlung derselben Buchung ein: Beide haben danach beide. */
	@Test
	void twoMachinesAddPaymentConcurrently() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		Payment first = Payments.add(a.seat(0), PaymentStatus.CASH, 1000, LocalDate.of(2026, 12, 14));
		a.repository.saveEvent(a.event);
		Payment second = Payments.add(b.seat(0), PaymentStatus.CARD, 500, LocalDate.of(2026, 12, 15));
		b.repository.saveEvent(b.event);

		untilQuiet(a, b);

		assertPaymentsEverywhere(List.of(first, second), a, b);
	}

	/**
	 * KARV-199: Wie {@link #twoMachinesAddPaymentConcurrently}, auf einer Buchung, die v1.1 bezahlt gespeichert hat: Beide
	 * Kassen wandeln sie für sich um, es bleiben drei Zahlungen, nicht vier.
	 */
	@Test
	void twoMachinesAddPaymentToAnOldBookingConcurrently() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		UnitKey seat = seatUnit(a, 0);
		ObjectNode old = a.eventState().get(seat).payload().deepCopy();
		old.remove(Requires.KEY);
		old.put("paymentStatus", "CASH").put("paidAmount", 1000).put("paymentDate", "2026-12-01");
		a.sync.append("Kasse mit 1.1", List.of(new Change(seat, List.of(a.eventState().get(seat).version()), old, false)));
		untilQuiet(a, b);
		a.load();
		b.load();
		Payment converted = new Payment("v1", PaymentStatus.CASH, 1000, LocalDate.of(2026, 12, 1));
		assertEquals(List.of(converted), b.seat(0).getPayments());

		Payment first = Payments.add(a.seat(0), PaymentStatus.CASH, 200, LocalDate.of(2026, 12, 14));
		a.repository.saveEvent(a.event);
		Payment second = Payments.add(b.seat(0), PaymentStatus.CARD, 500, LocalDate.of(2026, 12, 15));
		b.repository.saveEvent(b.event);
		untilQuiet(a, b);

		assertPaymentsEverywhere(List.of(converted, first, second), a, b);
	}

	/** Der erste Sitz trägt auf jedem Rechner diese Zahlungen, im Speicher (gesperrt für v1.1) und im Modell, ohne Konflikt. */
	private static void assertPaymentsEverywhere(List<Payment> expected, Machine... machines) throws IOException {
		assertConverged(machines);
		for (Machine machine : machines) {
			ObjectNode payload = machine.eventState().get(seatUnit(machine, 0)).payload();
			List<String> stored = new ArrayList<>();
			payload.path("payments").forEach(payment -> stored.add(payment.get("id").asText()));
			assertEquals(expected.stream().map(Payment::getId).toList(), stored, machine.name);
			assertTrue(Requires.contains(payload.get(Requires.KEY), Requires.PAYMENTS), machine.name);
			assertEquals(expected, machine.seat(0).getPayments(), machine.name);
			assertEquals(List.of(), machine.open(), machine.name);
		}
	}

	// Eine Auflösung verliert, während der andere Rechner weiterarbeitet (KARV-199, abgesenkte Basis aus KARV-98) -->

	/** Die zwei Rechner einer verlorenen Auflösung am ersten Sitz: {@code resolver} löst auf, {@code other} war schneller. */
	private record LostResolution(Machine resolver, Machine other) {
	}

	/** Zwei Rechner im Nextcloud-Ordner mit der Buchung am ersten Sitz; {@code resolver} nennt den, der auflösen wird. */
	private LostResolution lostResolution(String resolver) throws IOException {
		Machine[] m = cloudMachines("a", "b");
		setUp(m[0], m[1]);
		untilQuiet(m);
		return "a".equals(resolver) ? new LostResolution(m[0], m[1]) : new LostResolution(m[1], m[0]);
	}

	/** Ändert die Buchung am ersten Sitz und speichert, nur im eigenen Client-Ordner. */
	private void edit(Machine machine, Consumer<Booking> change) {
		change.accept(machine.seat(0));
		machine.repository.saveEvent(machine.event);
		localTick(machine);
	}

	/**
	 * Beide ändern die Buchung am ersten Sitz gleichzeitig. Der andere Rechner ist zuerst auf dem Server; der auflösende
	 * holt dessen Fassung und führt zusammen, seine Auflösung liegt aber erst in seinem Client-Ordner.
	 */
	private void forkAndResolve(LostResolution at, Consumer<Booking> onResolver, Consumer<Booking> onOther)
			throws IOException {
		edit(at.other(), onOther);
		edit(at.resolver(), onResolver);
		cloud.step(at.other().name);
		cloud.step(at.resolver().name);
		for (int round = 0; round < 3; round++) {
			localTick(at.resolver());
		}
		UnitKey seat = seatUnit(at.resolver(), 0);
		assertTrue(at.resolver().sync.unitState(seat).current().marks().resolution(), "die Auflösung ist geschrieben");
		assertFalse(at.other().sync.unitState(seat).current().marks().resolution(), "der andere Rechner kennt sie nicht");
	}

	/** Der andere Rechner ändert weiter, ohne die Auflösung zu kennen, und ist wieder schneller: Sie verliert. */
	private void overtake(LostResolution at, Consumer<Booking> onOther) throws IOException {
		edit(at.other(), onOther);
		cloud.step(at.other().name);
		cloud.step(at.resolver().name);
		untilQuiet(at.resolver(), at.other());
	}

	private static Consumer<Booking> adds(Payment payment) {
		return booking -> {
			List<Payment> payments = new ArrayList<>(booking.getPayments());
			payments.add(payment);
			booking.setPayments(payments);
		};
	}

	private static Consumer<Booking> removes(Payment payment) {
		return booking -> assertTrue(Payments.remove(booking, payment.getId()), "die Zahlung ist da");
	}

	private static final LocalDate PAID_ON = LocalDate.of(2026, 12, 14);

	/**
	 * Der andere Rechner trägt eine Zahlung ein und entfernt sie wieder, bevor er die Auflösung des ersten (der nur die
	 * E-Mail änderte) kennt: Sie bleibt entfernt, obwohl die verlorene Auflösung sie trägt und die abgesenkte Basis nicht.
	 */
	@ParameterizedTest(name = "löst auf: {0}")
	@ValueSource(strings = { "a", "b" })
	void removedPaymentStaysRemovedAfterALostResolution(String resolver) throws IOException {
		LostResolution at = lostResolution(resolver);
		Payment payment = new Payment(null, PaymentStatus.CARD, 500, PAID_ON);

		forkAndResolve(at, booking -> booking.setEMail("neu@example.org"), adds(payment));
		overtake(at, removes(payment));

		assertPaymentsEverywhere(List.of(), at.resolver(), at.other());
		assertEquals("neu@example.org", at.other().seat(0).getEMail(), "die andere Änderung bleibt");
	}

	/** Beide tragen eine Zahlung ein, der andere Rechner entfernt seine wieder: Es bleibt nur die des auflösenden. */
	@ParameterizedTest(name = "löst auf: {0}")
	@ValueSource(strings = { "a", "b" })
	void onlyTheRemovedOfTwoPaymentsIsGoneAfterALostResolution(String resolver) throws IOException {
		LostResolution at = lostResolution(resolver);
		Payment kept = new Payment(null, PaymentStatus.CASH, 1000, PAID_ON);
		Payment removed = new Payment(null, PaymentStatus.CARD, 500, PAID_ON);

		forkAndResolve(at, adds(kept), adds(removed));
		overtake(at, removes(removed));

		assertPaymentsEverywhere(List.of(kept), at.resolver(), at.other());
	}

	/** Wie oben, der auflösende Rechner ändert auf seiner Auflösung noch etwas anderes: Die Zahlung bleibt entfernt. */
	@ParameterizedTest(name = "löst auf: {0}")
	@ValueSource(strings = { "a", "b" })
	void removedPaymentStaysRemovedWhenTheResolverEditsSomethingElse(String resolver) throws IOException {
		LostResolution at = lostResolution(resolver);
		Payment payment = new Payment(null, PaymentStatus.CARD, 500, PAID_ON);

		forkAndResolve(at, booking -> booking.setEMail("neu@example.org"), adds(payment));
		assertEquals(List.of(payment), at.resolver().seat(0).getPayments());
		edit(at.resolver(), booking -> booking.setComment("Fenster"));
		overtake(at, removes(payment));

		assertPaymentsEverywhere(List.of(), at.resolver(), at.other());
		assertEquals("Fenster", at.other().seat(0).getComment(), "die andere Änderung bleibt");
	}

	/** Der auflösende Rechner entfernt die Zahlung des anderen auf seiner Auflösung: Auch dann bleibt sie entfernt. */
	@ParameterizedTest(name = "löst auf: {0}")
	@ValueSource(strings = { "a", "b" })
	void paymentRemovedByTheResolverStaysRemovedAfterALostResolution(String resolver) throws IOException {
		LostResolution at = lostResolution(resolver);
		Payment payment = new Payment(null, PaymentStatus.CARD, 500, PAID_ON);

		forkAndResolve(at, booking -> booking.setEMail("neu@example.org"), adds(payment));
		edit(at.resolver(), removes(payment));
		overtake(at, booking -> booking.setComment("Fenster"));

		assertPaymentsEverywhere(List.of(), at.resolver(), at.other());
		assertEquals("Fenster", at.resolver().seat(0).getComment(), "die andere Änderung bleibt");
	}

	/** Die Zahlung des auflösenden Rechners kennt niemand sonst: Sie fehlt dem anderen, weil er sie nie sah, und bleibt. */
	@ParameterizedTest(name = "löst auf: {0}")
	@ValueSource(strings = { "a", "b" })
	void newPaymentStaysAfterALostResolution(String resolver) throws IOException {
		LostResolution at = lostResolution(resolver);
		Payment first = new Payment("p1", PaymentStatus.CASH, 1000, PAID_ON);
		Payment second = new Payment("p2", PaymentStatus.CARD, 700, PAID_ON);

		forkAndResolve(at, adds(first), booking -> booking.setEMail("neu@example.org"));
		edit(at.resolver(), adds(second));
		overtake(at, booking -> booking.setComment("Fenster"));

		assertPaymentsEverywhere(List.of(first, second), at.resolver(), at.other());
	}

	/** Der andere Rechner kennt die Zahlung, ändert etwas anderes und behält sie: Sie bleibt. */
	@ParameterizedTest(name = "löst auf: {0}")
	@ValueSource(strings = { "a", "b" })
	void keptPaymentStaysAfterALostResolution(String resolver) throws IOException {
		LostResolution at = lostResolution(resolver);
		Payment known = new Payment("p1", PaymentStatus.CASH, 1000, PAID_ON);
		Payment added = new Payment("p2", PaymentStatus.CARD, 700, PAID_ON);
		edit(at.resolver(), adds(known));
		untilQuiet(at.resolver(), at.other());
		assertEquals(List.of(known), at.other().seat(0).getPayments(), "der andere Rechner kennt sie");

		forkAndResolve(at, booking -> booking.setEMail("neu@example.org"), adds(added));
		overtake(at, booking -> booking.setComment("Fenster"));

		assertPaymentsEverywhere(List.of(known, added), at.resolver(), at.other());
	}

	/** Entfernt gegen geändert, beide kannten die Zahlung: Sie ist entfernt, der Vermerk trägt die geänderte Fassung. */
	@ParameterizedTest(name = "löst auf: {0}")
	@ValueSource(strings = { "a", "b" })
	void changedPaymentAgainstItsRemovalIsNoted(String resolver) throws IOException {
		LostResolution at = lostResolution(resolver);
		Payment known = new Payment("p1", PaymentStatus.CASH, 1000, PAID_ON);
		edit(at.resolver(), adds(known));
		untilQuiet(at.resolver(), at.other());

		forkAndResolve(at, booking -> Payments.change(booking, "p1", PaymentStatus.CASH, 1200, PAID_ON), removes(known));
		overtake(at, booking -> booking.setComment("Fenster"));

		assertConverged(at.resolver(), at.other());
		assertEquals(List.of(), at.other().seat(0).getPayments());
		ConflictNote note = assertOnlyOpen(at.resolver(), ConflictNote.Kind.FIELDS, seatUnit(at.resolver(), 0));
		assertEquals(List.of("payment:p1"), note.fields().stream().map(ConflictNote.FieldConflict::group).toList());
		assertEquals(1200, note.fields().get(0).mine().at("/payments/0/amount").asInt());
	}

	/** Der auflösende Rechner ändert die Zahlung auf seiner Auflösung, der andere entfernt sie: Sie verschwindet nicht. */
	@ParameterizedTest(name = "löst auf: {0}")
	@ValueSource(strings = { "a", "b" })
	void paymentChangedOnTheLostResolutionStays(String resolver) throws IOException {
		LostResolution at = lostResolution(resolver);
		Payment payment = new Payment("p1", PaymentStatus.CARD, 500, PAID_ON);

		forkAndResolve(at, booking -> booking.setEMail("neu@example.org"), adds(payment));
		edit(at.resolver(), booking -> Payments.change(booking, "p1", PaymentStatus.CARD, 700, PAID_ON));
		overtake(at, removes(payment));

		assertPaymentsEverywhere(List.of(new Payment("p1", PaymentStatus.CARD, 700, PAID_ON)), at.resolver(), at.other());
	}

	// <-- Eine Auflösung verliert, während der andere Rechner weiterarbeitet

	/**
	 * A löscht die Vorstellung, B verkauft darin gleichzeitig einen Platz: Nichts gabelt, der Verkauf bleibt im Speicher, und
	 * B hat die Elternlöschung als offenen Konflikt.
	 */
	@Test
	void deletionOfPresentationAgainstConcurrentSaleIsOpenForSeller() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		UnitKey presentation = UnitKey.presentation(a.event.getId(), a.friday().getId());
		UnitKey seat = seatUnit(a, 1);
		a.event.deletePresentation(a.friday());
		a.repository.saveEvent(a.event);
		b.sell(1, "Bert");
		a.tick();
		b.tick();

		untilQuiet(a, b);

		assertConverged(a, b);
		assertTrue(a.eventState().get(presentation).deleted());
		assertEquals("Bert", lastName(a.eventState().get(seat)));
		List<OpenConflict> open = b.open();
		assertEquals(1, open.size(), open.toString());
		OpenConflict.ParentDeletion deletion = open.get(0).deletion();
		assertNotNull(deletion);
		assertEquals(presentation, deletion.parent());
		assertEquals(List.of(seat), deletion.affected());
		assertEquals("a", deletion.machineName());
		assertTrue(a.open().isEmpty(), a.open().toString());
	}

	/** Beide benennen die Halle verschieden um: Der Name des Gewinners gilt, der Vermerk nennt den eigenen. */
	@Test
	void hallConflictKeepsWinnerAndNotesMine() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		a.hall.setName("Anna-Halle");
		a.halls.saveHall(a.hall);
		b.hall.setName("Bert-Halle");
		b.halls.saveHall(b.hall);
		a.tick();
		b.tick();

		untilQuiet(a, b);

		UnitKey unit = UnitKey.hall(a.hall.getId());
		for (Machine machine : m) {
			UnitState state = machine.sync.unitState(unit);
			assertEquals("Anna-Halle", state.head().payload().get("name").asText(), machine.name);
			assertTrue(state.lost().isEmpty());
			assertTrue(state.pending().isEmpty());
		}
		assertEquals(a.sync.unitState(unit).head().id(), b.sync.unitState(unit).head().id());
		List<OpenConflict> open = b.open();
		assertEquals(1, open.size(), open.toString());
		ConflictNote note = open.get(0).note();
		assertEquals(ConflictNote.Kind.FIELDS, note.kind());
		assertEquals(unit, open.get(0).unit());
		assertEquals(1, note.fields().size());
		assertEquals(HallPolicy.GROUP, note.fields().get(0).group());
		assertEquals("Bert-Halle", note.fields().get(0).mine().get("name").asText());
		assertEquals("Anna-Halle", note.fields().get(0).theirs().get("name").asText());
		assertTrue(a.open().isEmpty(), a.open().toString());
	}

	/**
	 * Beide verkaufen denselben Platz und gewinnen zunächst nur im eigenen Client-Ordner. Der Server nimmt A's Anspruch;
	 * B's Client legt seinen als Konfliktkopie beiseite. B erkennt die späte Niederlage und führt zusammen.
	 */
	@Test
	void lateLossAfterConflictedCopyIsResolved() throws IOException {
		Machine[] m = cloudMachines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		a.sell(1, "Anna");
		String bertId = b.sell(1, "Bert").getId();
		clock.advance(Duration.ofSeconds(2));
		TestSyncServices.tick(a.sync);
		TestSyncServices.tick(b.sync);
		UnitKey seat = seatUnit(a, 1);
		assertTrue(b.sync.unitState(seat).lost().isEmpty(), "B gewinnt zunächst im eigenen Client-Ordner");

		untilQuiet(a, b);

		assertTrue(warnings.stream().anyMatch(r -> r.getMessage().contains("Späte Niederlage")),
				"der Weg über die späte Niederlage");
		assertConverged(a, b);
		assertEquals("Anna", lastName(a.eventState().get(seat)));
		UnitKey moved = unassignedUnit(b, bertId);
		assertEquals(Set.of(moved), unassigned(a).keySet());
		assertWithoutPlace(unassigned(a).get(moved), "Bert");
		assertDoubleSale(b, moved, seat);
		assertTrue(a.open().isEmpty(), a.open().toString());
	}

	/** Setzt die Buchung des Sitzes {@code from} auf den freien Sitz {@code to} um und speichert (ein Speichervorgang). */
	private static Booking move(Machine machine, int from, int to) {
		Booking booking = machine.seat(from);
		assertTrue(BookingSync.assign(machine.friday(), machine.plan(), booking, machine.plan().getSeats().get(to)));
		Syncs.sync(machine.friday(), machine.plan());
		machine.repository.saveEvent(machine.event);
		return booking;
	}

	/**
	 * Verschiebt die Buchungen der Sitze {@code fromSeats} mit {@link BookingMove} auf die Sitze {@code toSeats}, wie die
	 * Oberfläche (KARV-140): Zuordnung nach der Reihenfolge der Plätze, eine belegende Buchung am Ziel zieht im Gegenzug
	 * um. Danach wird in einem Speichervorgang gespeichert.
	 */
	private static void moveWith(Machine machine, List<Integer> fromSeats, List<Integer> toSeats) {
		List<BookingMove.Source> sources = fromSeats.stream().map(n -> BookingMove.Source.of(machine.seat(n))).toList();
		List<String> targets = toSeats.stream().map(n -> machine.plan().getSeats().get(n).getId()).toList();
		BookingMove.Plan plan = BookingMove.plan(machine.friday(), machine.plan(), sources, targets, Set.of());
		assertNull(plan.refusal(), "der Plan ist ausführbar");
		assertTrue(BookingMove.apply(machine.friday(), machine.plan(), sources, targets, Set.of(), plan));
		Syncs.sync(machine.friday(), machine.plan());
		machine.repository.saveEvent(machine.event);
	}

	/** Die neueste Änderungsliste des Rechners im gemeinsamen Ordner. */
	private static Path newestFeed(Machine machine) throws IOException {
		Path folder = machine.sharedDir.resolve("data").resolve("feeds").resolve(machine.sync.machineId());
		try (var feeds = Files.list(folder)) {
			return feeds.max((x, y) -> Long.compare(feedNumber(x), feedNumber(y))).orElseThrow();
		}
	}

	private static long feedNumber(Path feed) {
		String name = feed.getFileName().toString();
		return Long.parseLong(name.substring(0, name.length() - ".json".length()));
	}

	/**
	 * M4: A setzt Müller um, seine Liste kommt bei B nicht an. B ändert Müller auf dem alten Sitz und verliert gegen A's
	 * Löschung; die Strecke wartet auf die Liste. Nach den 5 Minuten bringt erst ein Vollabgleich A's neuen Sitz, im selben
	 * Takt läuft die Auflösung: Sie sieht den neuen Geschwisterstand und überträgt B's Änderung auf die umgesetzte Buchung,
	 * statt sie als Stornierung zu behandeln (DELETE_WINS).
	 */
	@Test
	void fullSyncBringsForeignMoveBeforeTheLossIsResolved() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		UnitKey oldSeat = seatUnit(a, 0);
		UnitKey newSeat = seatUnit(a, 2);
		String muellerId = move(a, 0, 2).getId();
		a.tick();
		Path feed = newestFeed(a);
		Path hidden = Files.move(feed, dir.resolve("versteckt.json"));
		b.seat(0).setComment("Notiz");
		b.repository.saveEvent(b.event);
		clock.advance(Duration.ofSeconds(2));
		b.tick();
		assertEquals(1, b.sync.unitState(oldSeat).lost().size(), "B's Änderung hat gegen A's Löschung verloren");
		assertNull(b.sync.unitState(newSeat).current(), "A's neuer Sitz ist bei B noch nicht angekommen");

		// die Wartezeit auf Listen (5 Minuten) ist um, der regelmäßige Vollabgleich (10 Minuten) noch nicht fällig
		clock.advance(Duration.ofMinutes(5).plusSeconds(1));
		b.sync.syncNow();

		assertTrue(warnings.removeIf(record -> record.getMessage().contains("5 Minuten")), "die Strecke wartete aus");
		Files.move(hidden, feed);
		untilQuiet(a, b);
		assertConverged(a, b);
		assertTrue(a.eventState().get(oldSeat).deleted());
		assertEquals(Set.of(newSeat), carriers(a, muellerId), "Müller lebt nur auf dem neuen Sitz");
		assertEquals("Notiz", a.eventState().get(newSeat).payload().get("comment").asText(), "B's Änderung ist übertragen");
		assertTrue(b.open().isEmpty(), "keine Stornierung, die niemand gemacht hat: " + b.open());
		assertTrue(a.open().isEmpty(), a.open().toString());
	}

	/**
	 * Wie M4, aber die Vorstellung hat so viele Buchungen, dass der Vollabgleich sie in zwei Blöcken über zwei Takte abgleicht:
	 * A setzt eine Buchung vom Ordner mit dem kleinsten Namen (1. Block) auf den mit dem größten (2. Block) um. Nach dem
	 * 1. Block kennt B die Löschung der Quelle, aber noch nicht das Ziel; die Wartezeit auf die Liste ist um. Die Auflösung
	 * von B's verlorener Änderung darf nicht in diesem Takt laufen, sonst sähe das Umsetzen wie eine Stornierung aus
	 * (DELETE_WINS); sie kommt im Takt nach dem letzten Block dran und überträgt B's Änderung auf das Ziel.
	 */
	@Test
	void foreignMoveAcrossTwoBlocksIsNotResolvedAsCancellation() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		// 180 Tische zu 3 Sitzen: mit einem freien Sitz mehr, als ein Block (500) Buchungen fasst
		int seats = 540;
		setUp(seats / 3, a, b);
		List<Integer> byFolder = IntStream.range(0, seats).boxed()
				.sorted(Comparator.comparing(n -> a.plan().getSeats().get(n).getId())).toList();
		int from = byFolder.get(0);
		// das Ziel ist der letzte Ordner (nie Müllers Sitz 0, den setUp schon verkauft hat): Es liegt sicher im 2. Block
		int to = byFolder.get(byFolder.size() - 1) != 0 ? byFolder.get(byFolder.size() - 1) : byFolder.get(seats - 2);
		for (int n = 1; n < seats; n++) {
			if (n != to) {
				a.seat(n).setLastName("Gast " + n);
			}
		}
		a.repository.saveEvent(a.event);
		untilQuiet(a, b);
		UnitKey oldSeat = seatUnit(a, from);
		UnitKey newSeat = seatUnit(a, to);
		assertNull(b.sync.unitState(newSeat).current(), "das Ziel ist noch frei");

		String movedId = move(a, from, to).getId();
		a.tick();
		Path feed = newestFeed(a);
		Path hidden = Files.move(feed, dir.resolve("versteckt.json"));
		b.seat(from).setComment("Notiz");
		b.repository.saveEvent(b.event);
		clock.advance(Duration.ofSeconds(2));
		b.tick();
		assertEquals(1, b.sync.unitState(oldSeat).lost().size(), "B's Änderung hat gegen A's Löschung verloren");
		assertNull(b.sync.unitState(newSeat).current(), "A's neuer Sitz ist bei B noch nicht angekommen");

		// die Wartezeit auf Listen (5 Minuten) ist um; jedes Lesen kostet B Zeit, damit ein Takt nach einem Block endet
		clock.advance(Duration.ofMinutes(5).plusSeconds(1));
		AtomicBoolean slow = new AtomicBoolean(true);
		b.layer.onEach("read", () -> {
			if (slow.get()) {
				clock.advance(Duration.ofMillis(20));
			}
		});
		b.sync.syncNow();
		assertNotNull(b.sync.fullSyncProgress().get(), "der 2. Block der Vorstellung steht noch aus");
		assertNull(b.sync.unitState(newSeat).current(), "das Ziel liegt im 2. Block");
		assertEquals(1, b.sync.unitState(oldSeat).lost().size(), "die Auflösung wartet auf den Rest der Vorstellung");
		int ticks = 1;
		while (b.sync.fullSyncProgress().get() != null) {
			TestSyncServices.tick(b.sync);
			assertTrue(++ticks < 20, "der Lauf endet nicht");
		}
		slow.set(false);

		assertTrue(warnings.removeIf(record -> record.getMessage().contains("5 Minuten")), "die Strecke wartete aus");
		Files.move(hidden, feed);
		untilQuiet(a, b);
		assertConverged(a, b);
		assertTrue(a.eventState().get(oldSeat).deleted());
		assertEquals(Set.of(newSeat), carriers(a, movedId), "die Buchung lebt nur auf dem neuen Sitz");
		assertEquals("Notiz", a.eventState().get(newSeat).payload().get("comment").asText(), "B's Änderung ist übertragen");
		assertTrue(b.open().isEmpty(), "keine Stornierung, die niemand gemacht hat: " + b.open());
		assertTrue(a.open().isEmpty(), a.open().toString());
	}

	/**
	 * I1, Platz zuweisen gegen Änderung plus Verkauf (Ruling R31): Mia steht "ohne Platz". B weist ihr Sitz 1 zu und ändert
	 * dabei den Kommentar (ein Speichervorgang: Löschung von {@code _Mia}, Mia auf Sitz 1); A setzt Mia gleichzeitig auf
	 * "bezahlt" und verkauft Sitz 1 an Tom, A lädt zuerst hoch. B verliert auf beiden Einheiten. Danach lebt Mia genau
	 * einmal, "ohne Platz", mit A's und B's Änderung; Sitz 1 trägt Tom; B hat den Doppelverkauf offen (auf {@code _Mia}), A
	 * keinen Konflikt.
	 */
	@Test
	void assigningAPlaceAgainstEditPlusSaleKeepsTheBookingWithoutPlace() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		Booking mia = a.friday().addBooking();
		mia.setLastName("Mia");
		mia.setUnassigned(true);
		a.repository.saveEvent(a.event);
		String miaId = mia.getId();
		UnitKey miaUnit = unassignedUnit(a, miaId);
		untilQuiet(a, b);
		Booking bMia = b.friday().getBookings().stream().filter(booking -> miaId.equals(booking.getId())).findFirst()
				.orElseThrow();

		assertTrue(BookingSync.assign(b.friday(), b.plan(), bMia, b.plan().getSeats().get(1)));
		bMia.setComment("Fenster");
		b.repository.saveEvent(b.event);
		TestPayments.pay(mia, PaymentStatus.CARD);
		a.seat(1).setLastName("Tom");
		a.repository.saveEvent(a.event);
		a.tick();
		b.tick();

		untilQuiet(a, b);

		assertConverged(a, b);
		UnitKey seat = seatUnit(a, 1);
		assertEquals("Tom", lastName(a.eventState().get(seat)));
		assertEquals(Set.of(miaUnit), carriers(a, miaId), "Mia lebt genau einmal");
		UnitSnapshot kept = a.eventState().get(miaUnit);
		assertWithoutPlace(kept, "Mia");
		assertEquals("CARD", kept.payload().at("/payments/0/method").asText(), "A's Änderung");
		assertEquals("Fenster", kept.payload().get("comment").asText(), "B's Änderung beim Zuweisen");
		// KARV-93: der Vermerk steht an der gegabelten Quelle
		assertDoubleSale(b, miaUnit, miaUnit);
		assertTrue(a.open().isEmpty(), "keine Stornierung, die niemand gemacht hat: " + a.open());
		assertModelShowsDoubleSale(a, 1, "Tom", miaId, "Mia");
		assertModelShowsDoubleSale(b, 1, "Tom", miaId, "Mia");
	}

	/**
	 * R31a, Platz zuweisen gegen Stornierung plus Verkauf: Mia steht "ohne Platz". B weist ihr Sitz 1 zu; A storniert Mia
	 * gleichzeitig und verkauft Sitz 1 an Tom, A lädt zuerst hoch. Storno gewinnt: Mia lebt nirgends, Sitz 1 trägt Tom. B
	 * hat genau einen offenen Konflikt, DELETE_WINS auf {@code _Mia} mit A als Gegenseite (kein Doppelverkauf), A keinen.
	 */
	@Test
	void cancellationWinsAgainstAssigningAPlace() throws IOException {
		cancellationAgainstAssigningAPlace(1);
	}

	/**
	 * N2 (R35): wie {@link #cancellationWinsAgainstAssigningAPlace}, aber B ändert Mia auf Sitz 1 in einem zweiten
	 * Speichervorgang, bevor es hochlädt. Die Stornierung gilt trotzdem und kehrt nicht still zurück.
	 */
	@Test
	void cancellationWinsAgainstAssigningAPlaceSavedTwice() throws IOException {
		cancellationAgainstAssigningAPlace(2);
	}

	/** Mia steht "ohne Platz"; B weist ihr Sitz 1 zu (bei zwei Speichervorgängen danach noch ein Kommentar). */
	private static void assignOnB(Machine b, String miaId, int ownSaves) {
		Booking bMia = b.friday().getBookings().stream().filter(booking -> miaId.equals(booking.getId())).findFirst()
				.orElseThrow();
		assertTrue(BookingSync.assign(b.friday(), b.plan(), bMia, b.plan().getSeats().get(1)));
		b.repository.saveEvent(b.event);
		if (ownSaves == 2) {
			bMia.setComment("Fenster");
			b.repository.saveEvent(b.event);
		}
	}

	private void cancellationAgainstAssigningAPlace(int ownSaves) throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		Booking mia = a.friday().addBooking();
		mia.setLastName("Mia");
		mia.setUnassigned(true);
		a.repository.saveEvent(a.event);
		String miaId = mia.getId();
		UnitKey miaUnit = unassignedUnit(a, miaId);
		untilQuiet(a, b);

		assignOnB(b, miaId, ownSaves);
		a.friday().getBookings().remove(mia);
		a.seat(1).setLastName("Tom");
		a.repository.saveEvent(a.event);
		a.tick();
		b.tick();

		untilQuiet(a, b);

		assertConverged(a, b);
		UnitKey seat = seatUnit(a, 1);
		assertEquals("Tom", lastName(a.eventState().get(seat)));
		assertTrue(a.eventState().get(miaUnit).deleted(), "_Mia bleibt storniert");
		assertEquals(Set.of(), carriers(a, miaId), "Mia lebt nirgends");
		List<OpenConflict> open = b.open();
		assertEquals(1, open.size(), open.toString());
		ConflictNote note = open.get(0).note();
		assertEquals(ConflictNote.Kind.DELETE_WINS, note.kind());
		// KARV-93: an der gegabelten Quelle, nicht am Sitz, an dem B verlor
		assertEquals(miaUnit, open.get(0).unit());
		assertEquals(a.sync.machineId(), note.other().machine());
		assertTrue(a.open().isEmpty(), a.open().toString());
		for (Machine machine : m) {
			assertEquals(0, machine.friday().getBookings().stream().filter(booking -> miaId.equals(booking.getId())).count(),
					machine.name);
			assertEquals("Tom", machine.seat(1).getLastName(), machine.name);
			assertEquals(Set.of(), machine.repository.locallyChangedUnits(), machine.name);
			assertEquals(List.of(), machine.repository.retryDeferred().deferred(), machine.name);
		}

		// "Buchung wiederherstellen" findet B's Fassung (sie liegt am Sitz, an dem das Zuweisen scheiterte) und legt Mia
		// ohne Platz zurück, weil Tom den Sitz hat (Handtest KARV-93: vorher "(Kunde unbekannt)", nicht ausführbar)
		List<ConflictList.Row> rows = new ConflictList(b::open, unit -> unit.relativePath(), (adopted, group) -> false,
				hallId -> null).rows();
		assertEquals(1, rows.size(), rows.toString());
		assertEquals(ConflictList.Action.RESTORE_BOOKING, rows.get(0).action());
		new ConflictActions(b.repository, b.halls, new ChangeTracker<>(Event::getId), new ChangeTracker<>(Hall::getId),
				new EditingUnits(), b.sync, event -> {
					b.repository.saveEvent(event);
					return true;
				}, hall -> true).restoreBooking(rows.get(0));
		untilQuiet(a, b);

		assertConverged(a, b);
		assertEquals(Set.of(miaUnit), carriers(a, miaId), "Mia lebt wieder, ohne Platz");
		assertEquals(List.of(), b.open());
	}

	/**
	 * R31b, Platz zuweisen gegen fremden Umzug plus Verkauf: Mia steht "ohne Platz". B weist ihr Sitz 1 zu; A setzt sie
	 * gleichzeitig auf Sitz 4 und verkauft Sitz 1 an Tom, A lädt zuerst hoch. A's Umzug gilt: Mia lebt genau einmal, auf
	 * Sitz 4; Sitz 1 trägt Tom. B hat genau einen offenen Konflikt (FIELDS "place"), A keinen.
	 */
	@Test
	void foreignMoveWinsAgainstAssigningAPlace() throws IOException {
		foreignMoveAgainstAssigningAPlace(1);
	}

	/**
	 * N2 (R35): wie {@link #foreignMoveWinsAgainstAssigningAPlace}, aber B ändert Mia auf Sitz 1 in einem zweiten
	 * Speichervorgang, bevor es hochlädt. A's Umzug gilt trotzdem, und Mia lebt nicht zweimal.
	 */
	@Test
	void foreignMoveWinsAgainstAssigningAPlaceSavedTwice() throws IOException {
		foreignMoveAgainstAssigningAPlace(2);
	}

	private void foreignMoveAgainstAssigningAPlace(int ownSaves) throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		Booking mia = a.friday().addBooking();
		mia.setLastName("Mia");
		mia.setUnassigned(true);
		a.repository.saveEvent(a.event);
		String miaId = mia.getId();
		UnitKey miaUnit = unassignedUnit(a, miaId);
		untilQuiet(a, b);

		assignOnB(b, miaId, ownSaves);
		assertTrue(BookingSync.assign(a.friday(), a.plan(), mia, a.plan().getSeats().get(4)));
		a.seat(1).setLastName("Tom");
		a.repository.saveEvent(a.event);
		a.tick();
		b.tick();

		untilQuiet(a, b);

		assertConverged(a, b);
		UnitKey seat = seatUnit(a, 1);
		UnitKey seat4 = seatUnit(a, 4);
		assertEquals("Tom", lastName(a.eventState().get(seat)));
		assertTrue(a.eventState().get(miaUnit).deleted(), "_Mia bleibt gelöscht");
		assertEquals(Set.of(seat4), carriers(a, miaId), "Mia lebt genau einmal, auf A's Sitz");
		assertEquals("Mia", lastName(a.eventState().get(seat4)));
		List<OpenConflict> open = b.open();
		assertEquals(1, open.size(), open.toString());
		ConflictNote note = open.get(0).note();
		assertEquals(ConflictNote.Kind.FIELDS, note.kind());
		assertEquals(List.of("place"), note.fields().stream().map(ConflictNote.FieldConflict::group).toList());
		assertTrue(a.open().isEmpty(), a.open().toString());
		for (Machine machine : m) {
			List<Booking> mias = machine.friday().getBookings().stream().filter(booking -> miaId.equals(booking.getId()))
					.toList();
			assertEquals(1, mias.size(), machine.name + ": " + mias);
			assertFalse(mias.get(0).isUnassigned(), machine.name);
			assertEquals("Mia", machine.seat(4).getLastName(), machine.name);
			assertEquals("Tom", machine.seat(1).getLastName(), machine.name);
			assertEquals(Set.of(), machine.repository.locallyChangedUnits(), machine.name);
			assertEquals(List.of(), machine.repository.retryDeferred().deferred(), machine.name);
		}
	}

	/**
	 * N1, getrennte Gewinner (R35): Mia steht "ohne Platz". A verkauft Sitz 1 an Tom und lädt hoch; seine Liste kommt bei B
	 * vorerst nicht an. B weist Mia Sitz 1 zu (mit Kommentar) und lädt hoch: B gewinnt {@code _Mia} und verliert Sitz 1,
	 * die Strecke wartet auf A's Liste. Inzwischen setzt A Mia auf "bezahlt", verliert auf {@code _Mia} gegen B's Löschung
	 * und löst auf: B's Löschung war ein Umzug, dessen Ziel verloren hat (KARV-93, E9), also bleibt Mia auf {@code _Mia},
	 * bezahlt und mit B's Kommentar; B bekommt den Doppelverkauf dort. Erst danach löst B Sitz 1 auf und findet das Ergebnis
	 * schon vor. Niemand hat storniert, Mia lebt genau einmal "ohne Platz", A's Änderung weicht nicht.
	 */
	@Test
	void assigningAPlaceWithSplitWinnersKeepsTheBookingOnce() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		Booking mia = a.friday().addBooking();
		mia.setLastName("Mia");
		mia.setUnassigned(true);
		a.repository.saveEvent(a.event);
		String miaId = mia.getId();
		UnitKey miaUnit = unassignedUnit(a, miaId);
		UnitKey seat = seatUnit(a, 1);
		untilQuiet(a, b);

		a.seat(1).setLastName("Tom");
		a.repository.saveEvent(a.event);
		a.tick();
		Path feed = newestFeed(a);
		Path hidden = Files.move(feed, dir.resolve("versteckt.json"));
		Booking bMia = b.friday().getBookings().stream().filter(booking -> miaId.equals(booking.getId())).findFirst()
				.orElseThrow();
		assertTrue(BookingSync.assign(b.friday(), b.plan(), bMia, b.plan().getSeats().get(1)));
		bMia.setComment("Fenster");
		b.repository.saveEvent(b.event);
		clock.advance(Duration.ofSeconds(2));
		b.tick();
		assertEquals(1, b.sync.unitState(seat).lost().size(), "B hat Sitz 1 verloren, die Strecke wartet auf A's Liste");
		assertTrue(b.sync.unitState(miaUnit).current().deleted(), "B's Löschung von _Mia gilt");

		TestPayments.pay(mia, PaymentStatus.CARD);
		a.repository.saveEvent(a.event);
		for (int round = 0; round < 3; round++) {
			clock.advance(ROUND);
			a.tick();
		}
		assertTrue(a.sync.unitState(miaUnit).lost().isEmpty(), "A hat _Mia aufgelöst");
		assertFalse(a.sync.unitState(miaUnit).current().deleted(), "B's Umzug ist gescheitert, Mia bleibt auf _Mia");

		// die Wartezeit auf Listen ist um: B löst Sitz 1 mit dem auf, was der Vollabgleich bringt (A's Zusammenführung)
		clock.advance(Duration.ofMinutes(5).plusSeconds(1));
		b.sync.syncNow();
		assertTrue(warnings.removeIf(record -> record.getMessage().contains("5 Minuten")), "die Strecke wartete aus");
		Files.move(hidden, feed);
		untilQuiet(a, b);

		assertConverged(a, b);
		assertEquals("Tom", lastName(a.eventState().get(seat)));
		assertEquals(Set.of(miaUnit), carriers(a, miaId), "Mia lebt genau einmal, niemand hat storniert");
		UnitSnapshot kept = a.eventState().get(miaUnit);
		assertWithoutPlace(kept, "Mia");
		assertEquals("Fenster", kept.payload().get("comment").asText(), "B's Änderung beim Zuweisen");
		assertEquals("CARD", kept.payload().at("/payments/0/method").asText(), "A's Änderung bleibt");
		assertDoubleSale(b, miaUnit, miaUnit);
		assertEquals(List.of(), a.open(), "A's Änderung weicht nicht");
		assertModelShowsDoubleSale(a, 1, "Tom", miaId, "Mia");
		assertModelShowsDoubleSale(b, 1, "Tom", miaId, "Mia");
	}

	/**
	 * R36 über den ganzen Ablauf (KARV-93): Mia steht "ohne Platz". A verkauft Sitz 1 an Tom und lädt hoch; seine Liste
	 * kommt bei B vorerst nicht an. B weist Mia Sitz 1 zu und lädt hoch: B gewinnt {@code _Mia} und verliert Sitz 1. A setzt
	 * Mia auf Sitz 4, ohne B's Zuweisen zu kennen, und verliert auf {@code _Mia}. A löst zuerst auf, B danach. A's Umzug
	 * gilt (E8): Mia lebt einmal auf Sitz 4, B's Kommentar kommt mit, B hat einen Vermerk "Platz", A keinen. Die
	 * Versionsdateien tragen die Umzugsangaben, die Zusammenführungen {@code resolution}.
	 */
	@Test
	void splitWinnersMoveAgainstAssignmentKeepsTheMove() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		Booking mia = a.friday().addBooking();
		mia.setLastName("Mia");
		mia.setUnassigned(true);
		a.repository.saveEvent(a.event);
		String miaId = mia.getId();
		UnitKey miaUnit = unassignedUnit(a, miaId);
		UnitKey seat = seatUnit(a, 1);
		UnitKey fourth = seatUnit(a, 4);
		untilQuiet(a, b);

		a.seat(1).setLastName("Tom");
		a.repository.saveEvent(a.event);
		a.tick();
		Path feed = newestFeed(a);
		Path hidden = Files.move(feed, dir.resolve("versteckt.json"));
		Booking bMia = b.friday().getBookings().stream().filter(booking -> miaId.equals(booking.getId())).findFirst()
				.orElseThrow();
		assertTrue(BookingSync.assign(b.friday(), b.plan(), bMia, b.plan().getSeats().get(1)));
		bMia.setComment("Fenster");
		b.repository.saveEvent(b.event);
		clock.advance(Duration.ofSeconds(2));
		b.tick();
		assertTrue(b.sync.unitState(miaUnit).current().deleted(), "B's Löschung von _Mia gilt");
		Version bAssign = b.sync.unitState(miaUnit).current();
		assertEquals(seat, bAssign.marks().movedTo(), "B's Zuweisen trägt sein Ziel");

		assertTrue(BookingSync.assign(a.friday(), a.plan(), mia, a.plan().getSeats().get(4)));
		a.repository.saveEvent(a.event);
		for (int round = 0; round < 3; round++) {
			clock.advance(ROUND);
			a.tick();
		}
		assertTrue(a.sync.unitState(miaUnit).lost().isEmpty(), "A hat _Mia aufgelöst");

		clock.advance(Duration.ofMinutes(5).plusSeconds(1));
		b.sync.syncNow();
		warnings.removeIf(record -> record.getMessage().contains("5 Minuten"));
		Files.move(hidden, feed);
		untilQuiet(a, b);

		assertConverged(a, b);
		assertEquals("Tom", lastName(a.eventState().get(seat)));
		assertEquals(Set.of(fourth), carriers(a, miaId), "A's Umzug gilt, Mia lebt einmal");
		assertEquals("Fenster", a.eventState().get(fourth).payload().get("comment").asText(), "B's Änderung kommt mit");
		List<OpenConflict> open = b.open();
		assertEquals(1, open.size(), open.toString());
		assertEquals(ConflictNote.Kind.FIELDS, open.get(0).note().kind());
		assertEquals(List.of("place"), open.get(0).note().fields().stream().map(ConflictNote.FieldConflict::group).toList());
		assertEquals(List.of(), a.open(), "A's Umzug weicht nicht");
		Version merge = a.sync.unitState(miaUnit).head();
		assertTrue(merge.marks().resolution(), "die Zusammenführung trägt resolution");
		assertEquals(miaUnit, a.sync.unitState(fourth).chain().get(0).marks().movedFrom(), "A's Umzug trägt seine Quelle");
	}

	/**
	 * H3: Nach einer Hallenänderung (Reihe A neu angelegt, die Sitze haben neue IDs) setzen beide Rechner Müller gleich um
	 * und speichern. Alter Sitz (zwei Löschungen), neuer Sitz (zwei Erstversionen derselben Buchung) und keine Einheit
	 * bekommt einen Vermerk.
	 */
	@Test
	void sameReseatingOnBothMachinesIsNoConflict() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		UnitKey oldSeat = seatUnit(a, 0);
		String muellerId = a.seat(0).getId();
		SeatingPlan plan = a.plan();
		plan.deleteRow(plan.getRows().get(0));
		TableRow row = plan.addRow();
		row.setLabel("A");
		plan.fillRow(row, 2, 3);
		a.halls.saveHall(a.hall);
		a.tick();
		clock.advance(ROUND);
		b.tick();
		b.hall = b.halls.reloadHalls().get(0);
		assertEquals(a.plan().getSeats().get(0).getId(), b.plan().getSeats().get(0).getId());

		for (Machine machine : m) {
			Syncs.sync(machine.friday(), machine.plan());
			assertEquals(muellerId, machine.seat(0).getId(), "Müller sitzt auf " + machine.name + " auf dem neuen Sitz");
			machine.repository.saveEvent(machine.event);
		}
		a.tick();
		b.tick();
		UnitKey newSeat = seatUnit(a, 0);
		assertEquals(1, b.sync.unitState(oldSeat).lost().size(), "B's Löschung am alten Sitz hat verloren");
		assertEquals(1, b.sync.unitState(newSeat).lost().size(), "B's Erstversion am neuen Sitz hat verloren");

		untilQuiet(a, b);

		assertConverged(a, b);
		assertTrue(a.eventState().get(oldSeat).deleted());
		assertEquals("Müller", lastName(a.eventState().get(newSeat)));
		assertEquals(muellerId, a.eventState().get(newSeat).payload().get("id").asText());
		assertEquals(Set.of(newSeat), carriers(a, muellerId), "Müller lebt nur auf dem neuen Sitz");
		for (Machine machine : m) {
			assertTrue(machine.open().isEmpty(), machine.name + ": " + machine.open());
			for (UnitKey unit : machine.eventState().keySet()) {
				assertEquals(0, notes(machine, unit), machine.name + ": Vermerk an " + unit.relativePath());
			}
		}
	}

	/**
	 * KARV-98, Fall 1 und 2 (getrennte Gewinner, gleichzeitige Auflösung): Mia steht "ohne Platz". A verkauft Sitz 1 an Tom
	 * und lädt zuerst hoch. B weist Mia Sitz 1 zu (mit Kommentar), A ändert Mia auf {@code _Mia} ({@code EDIT}: bezahlt)
	 * oder storniert sie, keiner kennt den anderen. B lädt zuerst hoch: B gewinnt {@code _Mia} und verliert Sitz 1, A
	 * verliert {@code _Mia}. Jeder löst für sich auf, ohne die Zusammenführung des anderen zu kennen: B belebt {@code _Mia}
	 * wieder, A führt dort zusammen. Die beiden Auflösungen gabeln an {@code _Mia}; {@code forkWinner} lädt zuerst hoch.
	 * Danach gilt R35: Mia lebt nach einer Änderung genau einmal "ohne Platz" mit beiden Änderungen, nach dem Storno
	 * nirgends; B hat genau einen offenen Eintrag zu Mia, A keinen.
	 */
	@ParameterizedTest(name = "A: {0}, die Gabel an _Mia gewinnt {1}")
	@CsvSource({ "EDIT, a", "EDIT, b", "CANCEL, a", "CANCEL, b" })
	void concurrentResolutionsOfSplitWinnersKeepInvariants(String action, String forkWinner) throws IOException {
		Machine[] m = cloudMachines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		String miaId = concurrentResolutions(a, b, action, forkWinner, null);
		UnitKey miaUnit = unassignedUnit(a, miaId);
		UnitKey seat = seatUnit(a, 1);

		assertConverged(a, b);
		assertEquals("Tom", lastName(a.eventState().get(seat)));
		if (action.equals("EDIT")) {
			assertEquals(Set.of(miaUnit), carriers(a, miaId), "Mia lebt genau einmal, ohne Platz");
			UnitSnapshot kept = a.eventState().get(miaUnit);
			assertWithoutPlace(kept, "Mia");
			assertEquals("Fenster", kept.payload().get("comment").asText(), "B's Änderung beim Zuweisen");
			assertEquals("CARD", kept.payload().at("/payments/0/method").asText(), "A's Änderung");
		} else {
			assertEquals(Set.of(), carriers(a, miaId), "Mia bleibt storniert");
		}
		assertEquals(1, b.open().size(), "B hat genau einen Eintrag zu Mia: " + b.open());
		assertEquals(List.of(), a.open(), "A's Änderung weicht nicht");
		assertSettled(m);
	}

	/**
	 * Wie {@link #concurrentResolutionsOfSplitWinnersKeepInvariants}, aber B bearbeitet die wiederbelebte Mia, bevor die
	 * Gabel an {@code _Mia} aufgelöst ist: den Kommentar, den er beim Zuweisen gesetzt hat, weiter auf "Fenster2" (KARV-98,
	 * Spec 1b). Nach A's Änderung leben beide Änderungen ohne Feldkonflikt; nach A's Storno bleibt Mia storniert, und B hat
	 * genau einen Eintrag "Löschung gilt" mit seiner Bearbeitung als weichender Fassung.
	 */
	@ParameterizedTest(name = "A: {0}, die Gabel an _Mia gewinnt {1}")
	@CsvSource({ "EDIT, a", "EDIT, b", "CANCEL, a", "CANCEL, b" })
	void informedEditOfTheRevivalSurvivesConcurrentResolutions(String action, String forkWinner) throws IOException {
		Machine[] m = cloudMachines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		VersionId[] edit = new VersionId[1];
		String miaId = concurrentResolutions(a, b, action, forkWinner, edit);
		UnitKey miaUnit = unassignedUnit(a, miaId);

		assertConverged(a, b);
		assertEquals("Tom", lastName(a.eventState().get(seatUnit(a, 1))));
		List<OpenConflict> open = b.open();
		assertEquals(1, open.size(), "B hat genau einen Eintrag zu Mia: " + open);
		if (action.equals("EDIT")) {
			assertEquals(Set.of(miaUnit), carriers(a, miaId), "Mia lebt genau einmal, ohne Platz");
			UnitSnapshot kept = a.eventState().get(miaUnit);
			assertEquals("Fenster2", kept.payload().get("comment").asText(), "Bs Bearbeitung der Wiederbelebung");
			assertEquals("CARD", kept.payload().at("/payments/0/method").asText(), "A's Änderung");
			assertEquals(ConflictNote.Kind.DOUBLE_SALE, open.get(0).note().kind());
		} else {
			assertEquals(Set.of(), carriers(a, miaId), "Mia bleibt storniert");
			assertEquals(ConflictNote.Kind.DELETE_WINS, open.get(0).note().kind());
			assertEquals(edit[0], open.get(0).note().dropped(), "Bs Bearbeitung weicht");
		}
		assertEquals(List.of(), a.open(), "A's Änderung weicht nicht");
		assertSettled(m);
	}

	/**
	 * Der Ablauf von {@link #concurrentResolutionsOfSplitWinnersKeepInvariants} bis zur Ruhe. Mit {@code edit} bearbeitet B
	 * die wiederbelebte Mia, nachdem er für sich aufgelöst hat (Kommentar "Fenster2"); {@code edit[0]} ist dann diese
	 * Version.
	 *
	 * @return Mias Kennung
	 */
	private String concurrentResolutions(Machine a, Machine b, String action, String forkWinner, VersionId[] edit)
			throws IOException {
		Booking mia = a.friday().addBooking();
		mia.setLastName("Mia");
		mia.setUnassigned(true);
		a.repository.saveEvent(a.event);
		String miaId = mia.getId();
		UnitKey miaUnit = unassignedUnit(a, miaId);
		UnitKey seat = seatUnit(a, 1);
		untilQuiet(a, b);

		a.seat(1).setLastName("Tom");
		a.repository.saveEvent(a.event);
		localTick(a);
		cloud.step(a.name);
		Booking bMia = booking(b, miaId);
		assertTrue(BookingSync.assign(b.friday(), b.plan(), bMia, b.plan().getSeats().get(1)));
		bMia.setComment("Fenster");
		b.repository.saveEvent(b.event);
		localTick(b);
		if (action.equals("EDIT")) {
			TestPayments.pay(mia, PaymentStatus.CARD);
		} else {
			a.friday().getBookings().remove(mia);
		}
		a.repository.saveEvent(a.event);
		localTick(a);
		cloud.step(b.name);
		cloud.step(a.name);
		for (int round = 0; round < 3; round++) {
			localTick(a);
			localTick(b);
		}
		assertTrue(a.sync.unitState(miaUnit).lost().isEmpty(), "A hat _Mia für sich aufgelöst");
		assertTrue(b.sync.unitState(seat).lost().isEmpty(), "B hat Sitz 1 für sich aufgelöst");
		if (edit != null) {
			booking(b, miaId).setComment("Fenster2");
			b.repository.saveEvent(b.event);
			localTick(b);
			Version edited = b.sync.unitState(miaUnit).current();
			assertEquals("Fenster2", edited.payload().get("comment").asText(), "B hat die Wiederbelebung bearbeitet");
			edit[0] = edited.id();
		}

		Machine first = forkWinner.equals(a.name) ? a : b;
		cloud.step(first.name);
		cloud.step((first == a ? b : a).name);
		untilQuiet(a, b);
		return miaId;
	}

	/**
	 * KARV-98 mit den Resten aus KARV-124 (späte Auflösung gegen eine geparkte Kopie): A verkauft Sitz 1 an Anna, B an Bert;
	 * B verschiebt Bert ungespeichert auf Sitz 2 ({@code MOVE}) oder storniert ihn ({@code CANCEL}), dann trifft die
	 * Zusammenführung ein und parkt Bert "ohne Platz". A ändert die geparkte Kopie ({@code EDIT}) oder setzt sie auf Sitz 3
	 * ({@code RESEAT}) und speichert; erst danach speichert B. Danach gilt R35: Nach einem Storno lebt Bert nirgends, und
	 * A's Änderung weicht mit Vermerk an A; sonst lebt Bert genau einmal, und A's Kommentar geht nicht verloren.
	 */
	@ParameterizedTest(name = "B: {0}, A an der geparkten Kopie: {1}")
	@CsvSource({ "MOVE, EDIT", "MOVE, RESEAT", "CANCEL, EDIT", "CANCEL, RESEAT" })
	void lateChangeAgainstAnAlteredParkedCopyKeepsInvariants(String loser, String parked) throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		a.sell(1, "Anna");
		Booking bert = b.sell(1, "Bert");
		String bertId = bert.getId();
		if (loser.equals("MOVE")) {
			assertTrue(BookingSync.assign(b.friday(), b.plan(), bert, b.plan().getSeats().get(2)));
		} else {
			bert.clearCustomerData();
		}
		a.tick();
		b.tick();
		untilQuiet(a, b);
		UnitKey parkedUnit = unassignedUnit(a, bertId);
		assertEquals(Set.of(parkedUnit), carriers(a, bertId), "die Zusammenführung hat Bert geparkt");

		Booking aBert = booking(a, bertId);
		aBert.setComment("von A");
		if (parked.equals("RESEAT")) {
			assertTrue(BookingSync.assign(a.friday(), a.plan(), aBert, a.plan().getSeats().get(3)));
		}
		a.repository.saveEvent(a.event);
		untilQuiet(a, b);
		b.repository.saveEvent(b.event);
		untilQuiet(a, b);

		assertConverged(a, b);
		assertEquals("Anna", lastName(a.eventState().get(seatUnit(a, 1))));
		Set<UnitKey> carriers = carriers(a, bertId);
		String state = "Träger " + carriers + ", A offen " + a.open() + ", B offen " + b.open();
		if (loser.equals("CANCEL")) {
			assertEquals(Set.of(), carriers, "B's Storno gilt: " + state);
			assertEquals(List.of(ConflictNote.Kind.DELETE_WINS), a.open().stream().map(c -> c.note().kind()).toList(),
					"A's Änderung weicht mit Vermerk: " + state);
		} else {
			// E5: Bs Umzug gilt gegen die geänderte Kopie; E7: gegen das Umsetzen gilt A's Sitz (die Seite des Parkwegs)
			UnitKey winner = seatUnit(a, parked.equals("EDIT") ? 2 : 3);
			assertEquals(Set.of(winner), carriers, "Bert lebt genau einmal: " + state);
			assertEquals("von A", a.eventState().get(winner).payload().get("comment").asText(),
					"A's Kommentar bleibt: " + state);
			if (parked.equals("RESEAT")) {
				assertTrue(b.open().stream().anyMatch(c -> c.note().kind() == ConflictNote.Kind.FIELDS
						&& c.note().fields().stream().anyMatch(f -> f.group().equals("place"))),
						"B's Sitz 2 weicht mit Vermerk \"Platz\": " + state);
			}
		}
		assertSettled(m);
	}

	/**
	 * KARV-98, Ursache 3: B verliert den Doppelverkauf um Sitz 1 und storniert Bert dort ungespeichert; die Zusammenführung
	 * parkt ihn "ohne Platz". A setzt ihn von dort auf Sitz 3. B's Vergleichsstand kennt Sitz 1 noch mit Bert (die
	 * Auflösung dort wartet auf B's Speichern), das Modell nicht mehr: A's Löschung von {@code _Bert} räumt die Buchung
	 * trotzdem. Bert steht in B's Modell nur einmal, auf Sitz 3, und B's Speichern belebt {@code _Bert} nicht wieder.
	 */
	@Test
	void foreignAssignmentOfTheParkedCopyReachesTheModelOfTheCancellingLoserOnce() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		String bertId = doubleSaleWhileTheLoserCancels(a, b);
		UnitKey parked = unassignedUnit(a, bertId);
		assertTrue(BookingSync.assign(a.friday(), a.plan(), booking(a, bertId), a.plan().getSeats().get(3)));
		a.repository.saveEvent(a.event);
		untilQuiet(a, b);

		List<Booking> berts = b.friday().getBookings().stream().filter(x -> bertId.equals(x.getId())).toList();
		assertEquals(1, berts.size(), "Bert steht in B's Modell einmal: " + berts);
		assertEquals(Set.of(b.plan().getSeats().get(3).getId()), carriersInModel(b, bertId));

		b.repository.saveEvent(b.event);
		untilQuiet(a, b);

		assertConverged(a, b);
		assertTrue(a.eventState().get(parked).deleted(), "_Bert bleibt gelöscht");
	}

	/**
	 * B verliert den Doppelverkauf um Sitz 1, nachdem er Bert ungespeichert storniert ({@code move == false}) oder mit
	 * Kommentar "B" auf Sitz 2 verschoben hat; die Zusammenführung parkt Bert. A setzt den Kommentar der geparkten Kopie auf
	 * "von A" und speichert, danach speichert B.
	 *
	 * @return Berts Kennung
	 */
	private String lateSaveAgainstAnEditedParkedCopy(Machine a, Machine b, boolean move) throws IOException {
		a.sell(1, "Anna");
		Booking bert = b.sell(1, "Bert");
		String bertId = bert.getId();
		if (move) {
			assertTrue(BookingSync.assign(b.friday(), b.plan(), bert, b.plan().getSeats().get(2)));
			bert.setComment("B");
		} else {
			bert.clearCustomerData();
		}
		a.tick();
		b.tick();
		untilQuiet(a, b);
		booking(a, bertId).setComment("von A");
		a.repository.saveEvent(a.event);
		untilQuiet(a, b);
		b.repository.saveEvent(b.event);
		untilQuiet(a, b);
		return bertId;
	}

	/** Die Aktionen des Konflikt-Dialogs eines Rechners, die gleich speichern. */
	private static ConflictActions actions(Machine machine) {
		return new ConflictActions(machine.repository, machine.halls, new ChangeTracker<>(Event::getId),
				new ChangeTracker<>(Hall::getId), new EditingUnits(), machine.sync, event -> {
					machine.repository.saveEvent(event);
					return true;
				}, hall -> true);
	}

	/** E2 gegen die geänderte Kopie: Bs Storno gilt; A stellt seine Fassung von {@code _Bert} wieder her. */
	@Test
	void restoreFindsTheDroppedCopyOnTheUnassignedUnit() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		String bertId = lateSaveAgainstAnEditedParkedCopy(a, b, false);
		assertEquals(Set.of(), carriers(a, bertId), "Bs Storno gilt");

		List<ConflictList.Row> rows = new ConflictList(a::open, unit -> unit.relativePath(), (adopted, group) -> false,
				hallId -> null).rows();
		assertEquals(1, rows.size(), rows.toString());
		assertEquals(ConflictList.Action.RESTORE_BOOKING, rows.get(0).action());
		actions(a).restoreBooking(rows.get(0));
		untilQuiet(a, b);

		assertConverged(a, b);
		assertEquals("von A", booking(a, bertId).getComment(), "A's Fassung ist zurück");
		assertEquals(Set.of(unassignedUnit(a, bertId)), carriers(a, bertId));
	}

	/** E5 gegen die geänderte Kopie mit strittigem Kommentar: Bs Umzug gilt; A übernimmt seinen Kommentar auf Sitz 2. */
	@Test
	void takeMyValueFindsTheDroppedCopyOnTheUnassignedUnit() throws IOException {
		Machine[] m = machines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		String bertId = lateSaveAgainstAnEditedParkedCopy(a, b, true);
		UnitKey seat2 = seatUnit(a, 2);
		assertEquals(Set.of(seat2), carriers(a, bertId), "Bs Umzug gilt");
		assertEquals("B", a.eventState().get(seat2).payload().get("comment").asText(), "strittig gilt der Umzug");

		List<ConflictList.Row> rows = new ConflictList(a::open, unit -> unit.relativePath(), (adopted, group) -> false,
				hallId -> null).rows();
		assertEquals(1, rows.size(), rows.toString());
		assertEquals(ConflictList.Action.TAKE_MY_VALUE, rows.get(0).action());
		actions(a).takeMyValue(rows.get(0), "comment");
		untilQuiet(a, b);

		assertConverged(a, b);
		assertEquals(Set.of(seat2), carriers(a, bertId));
		assertEquals("von A", a.eventState().get(seat2).payload().get("comment").asText(), "A's Kommentar auf Sitz 2");
	}

	/**
	 * KARV-98: B storniert Bert ungespeichert, die Zusammenführung parkt ihn. A setzt die Kopie auf Sitz 3; die Dateien von
	 * Sitz 3 kommen bei B erst später an, B speichert dazwischen. Am Ende gilt Bs Storno, und A hat "Löschung gilt". (Das
	 * Warten der Auflösung selbst prüft {@code ConflictResolverTest}: Hier hält die Änderungsliste beide Teile zurück.)
	 */
	@Disabled("KARV-98, nicht enthalten: B löst auf, bevor er A's Umsetzen kennen kann (E13 löscht die Kopie); A's Umsetzen "
			+ "gabelt danach gegen diese Löschung, und Bert lebt auf Sitz 3; nach v1.0")
	@Test
	void foreignReseatArrivingInTwoPartsStillLosesToTheCancellation() throws IOException {
		Machine[] m = cloudMachines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		a.sell(1, "Anna");
		Booking bert = b.sell(1, "Bert");
		String bertId = bert.getId();
		bert.clearCustomerData();
		untilQuiet(a, b);
		UnitKey seat1 = seatUnit(a, 1);
		UnitKey seat3 = seatUnit(a, 3);

		assertTrue(BookingSync.assign(a.friday(), a.plan(), booking(a, bertId), a.plan().getSeats().get(3)));
		a.repository.saveEvent(a.event);
		localTick(a);
		cloud.stepFilesOnly(a.name, rel -> !rel.contains(seat3.bookingDir()));
		cloud.step(b.name);
		b.repository.saveEvent(b.event);
		for (int round = 0; round < 3; round++) {
			localTick(b);
		}
		assertEquals(0, b.sync.unitState(seat3).chain().size(), "die Ankunft auf Sitz 3 ist bei B noch nicht da");

		untilQuiet(a, b);

		assertConverged(a, b);
		assertEquals("Anna", lastName(a.eventState().get(seat1)));
		assertEquals(Set.of(), carriers(a, bertId), "Bs Storno gilt: " + carriers(a, bertId));
		assertEquals(List.of(ConflictNote.Kind.DELETE_WINS), a.open().stream().map(c -> c.note().kind()).toList(),
				a.open().toString());
		assertSettled(m);
	}

	/**
	 * Probe (Spec "Nicht enthalten"): Bert steht auf Sitz 3. B setzt ihn auf Sitz 4, A verkauft Sitz 4 an Tom und ändert
	 * Bert auf Sitz 3; die Gewinner sind getrennt (A Sitz 4, B Sitz 3). Jeder löst für sich auf: B parkt Bert (E11), A
	 * belebt Sitz 3 wieder (E9). Es entsteht keine Gabel; Bert soll trotzdem genau einmal leben.
	 */
	@Disabled("KARV-98, nicht enthalten: gleichzeitige Auflösungen in verschiedenen Einheiten (E11 parkt, E9 belebt die "
			+ "Quelle wieder); Bert lebt doppelt; nach v1.0")
	@Test
	void concurrentResolutionsInDifferentUnitsKeepTheBookingOnce() throws IOException {
		Machine[] m = cloudMachines("a", "b");
		Machine a = m[0];
		Machine b = m[1];
		setUp(a, b);
		String bertId = a.sell(3, "Bert").getId();
		untilQuiet(a, b);

		a.seat(4).setLastName("Tom");
		a.repository.saveEvent(a.event);
		localTick(a);
		cloud.step(a.name);
		assertTrue(BookingSync.assign(b.friday(), b.plan(), booking(b, bertId), b.plan().getSeats().get(4)));
		b.repository.saveEvent(b.event);
		localTick(b);
		booking(a, bertId).setComment("A");
		a.repository.saveEvent(a.event);
		localTick(a);
		cloud.step(b.name);
		cloud.step(a.name);
		for (int round = 0; round < 3; round++) {
			localTick(a);
			localTick(b);
		}
		cloud.step(b.name);
		cloud.step(a.name);
		untilQuiet(a, b);

		assertConverged(a, b);
		assertEquals("Tom", lastName(a.eventState().get(seatUnit(a, 4))));
		assertEquals(1, carriers(a, bertId).size(), "Bert lebt genau einmal: " + carriers(a, bertId));
		assertSettled(m);
	}

	/** Ein Takt nur im eigenen Client-Ordner, ohne den Sync-Client: Der Rechner sieht nichts Neues von den anderen. */
	private void localTick(Machine machine) {
		clock.advance(Duration.ofSeconds(2));
		TestSyncServices.tick(machine.sync);
	}

	/** Kein Rechner hat noch etwas ungespeichert Geändertes oder Zurückgestelltes. */
	private static void assertSettled(Machine... machines) {
		for (Machine machine : machines) {
			assertEquals(Set.of(), machine.repository.locallyChangedUnits(), machine.name);
			assertEquals(List.of(), machine.repository.retryDeferred().deferred(), machine.name);
		}
	}

	// Ein Rechner mit neuerer Programmversion (KARV-136) -->

	/**
	 * Der simulierte 1.2-Rechner im gemeinsamen Ordner {@code shared}: ein eigener Dienst mit der durchlässigen
	 * Inhaltsprüfung ({@link ContentGate#NONE}), der nicht sperrt, was er selbst geschrieben hat. Er schreibt roh über
	 * {@link FutureWriter} und arbeitet nichts in ein Modell ein: Sein Modell wäre das dieses Programms und kennt die
	 * Testwerte nicht (etwa einen unbekannten Zahlstatus).
	 */
	private Machine newerMachine(String name) throws IOException {
		Machine machine = new Machine(name, Files.createDirectories(dir.resolve("shared")), true, ContentGate.NONE);
		machine.events.halls = null;
		machine.events.events = null;
		return machine;
	}

	/**
	 * Der 1.2-Rechner schreibt eine Version der Einheit auf ihren Kopf, wie er ihn sieht; {@code changes} ändert dessen
	 * Daten.
	 */
	private static Version writeNewer(Machine newer, UnitKey unit, Consumer<ObjectNode> changes) throws IOException {
		Version parent = newer.sync.unitState(unit).head();
		ObjectNode payload = parent.payload().deepCopy();
		changes.accept(payload);
		return FutureWriter.write(newer.sharedDir, unit, payload, parent);
	}

	/**
	 * Der 1.2-Rechner schreibt Felder und einen Formwert, die dieses Programm nicht kennt, in ein Hallenobjekt und eine
	 * Buchung: Dieses Programm hält danach nichts für lokal verändert und stellt nichts zurück. Ändert es ein anderes Feld
	 * und speichert, stehen die fremden Felder unverändert in der neuen Version.
	 */
	@Test
	void newerMachineFieldsSurviveEditsOnOlderMachine() throws IOException {
		Machine a = machines("a")[0];
		setUp(a);
		a.hall.addHallObject("Bühne");
		a.halls.saveHall(a.hall);
		Machine newer = newerMachine("neu");
		untilQuiet(a, newer);
		String hallId = a.hall.getId();
		UnitKey hall = UnitKey.hall(hallId);
		UnitKey seat = seatUnit(a, 0);
		writeNewer(newer, hall, payload -> {
			ObjectNode object = (ObjectNode) payload.get("hallObjects").get(0);
			object.put("x-test-neu", "Notausgang");
			object.put("shape", "x-test-ellipse");
		});
		writeNewer(newer, seat, payload -> payload.put("x-test-telefon", "06123 4567"));

		untilQuiet(a, newer);

		assertEquals(FutureWriter.MACHINE, a.sync.unitState(hall).head().machine(), "der Stand des 1.2-Rechners ist da");
		assertEquals(FutureWriter.MACHINE, a.sync.unitState(seat).head().machine(), "der Stand des 1.2-Rechners ist da");
		assertEquals(UnitState.Status.OK, a.sync.unitState(hall).status());
		assertEquals(UnitState.Status.OK, a.sync.unitState(seat).status());
		a.hall = a.halls.findById(hallId);
		assertTrue(a.halls.isCurrent(hallId), "die Halle gilt nicht als verändert");
		assertEquals(List.of(), a.halls.retryDeferred().deferred());
		assertSettled(a);
		assertEquals("Müller", a.seat(0).getLastName());

		a.hall.getHallObjects().get(0).setPosX(42);
		a.halls.saveHall(a.hall);
		a.seat(0).setComment("Rollstuhlplatz");
		a.repository.saveEvent(a.event);
		untilQuiet(a, newer);

		Version ownHall = newer.sync.unitState(hall).head();
		assertNotEquals(FutureWriter.MACHINE, ownHall.machine(), "die neue Version der Halle ist die von a");
		ObjectNode object = (ObjectNode) ownHall.payload().get("hallObjects").get(0);
		assertEquals(42.0, object.get("posX").asDouble());
		assertEquals("Notausgang", object.path("x-test-neu").asText());
		assertEquals("x-test-ellipse", object.path("shape").asText());
		Version ownBooking = newer.sync.unitState(seat).head();
		assertNotEquals(FutureWriter.MACHINE, ownBooking.machine(), "die neue Version der Buchung ist die von a");
		assertEquals("Rollstuhlplatz", ownBooking.payload().get("comment").asText());
		assertEquals("06123 4567", ownBooking.payload().path("x-test-telefon").asText());
		assertSettled(a);
	}

	/**
	 * Der 1.2-Rechner schreibt eine Buchung mit einem Zahlstatus, den dieses Programm nicht kennt: Sie ist gesperrt, fehlt im
	 * Modell, ihr Sitz ist gesperrt, und ein Verkauf darauf scheitert mit SYS-009, ohne etwas zu schreiben. Schreibt der
	 * 1.2-Rechner wieder einen bekannten Wert, ist die Buchung zurück und der Sitz belegt.
	 */
	@Test
	void unknownPaymentStatusLocksSeatUntilKnownValue() throws IOException {
		Machine a = machines("a")[0];
		setUp(a);
		Machine newer = newerMachine("neu");
		untilQuiet(a, newer);
		UnitKey seat = seatUnit(a, 0);
		String seatId = a.plan().getSeats().get(0).getId();
		writeNewer(newer, seat, payload -> payload.put("paymentStatus", "x-test-voucher"));

		// nur die Takte, ohne die Prüfungen von untilQuiet (die fragen den Stand ab und lösten die Meldung selbst aus):
		// gemeldet wird schon beim Abholen, sonst fehlte die Einheit bis zum Neustart in „Gesperrte Einträge“, und ihr
		// Sitz wirkte frei
		for (int round = 0; round < 10; round++) {
			clock.advance(ROUND);
			a.tick();
			newer.tick();
		}
		assertEquals(List.of(seat), a.events.locked, "die abgeholte Sperre ist gemeldet");
		untilQuiet(a, newer);

		assertEquals(UnitState.Status.LOCKED_FORMAT, a.sync.unitState(seat).status());
		assertTrue(a.sync.unitState(seat).contentLocked());
		assertEquals(UnitState.Status.OK, newer.sync.unitState(seat).status(), "der 1.2-Rechner sperrt nicht");
		assertFalse(newer.sync.unitState(seat).contentLocked());
		assertFalse(a.seat(0).hasData(), "auf dem Sitz liegt der leere Platzhalter, nicht der alte Stand");
		assertTrue(a.friday().getBookings().stream().noneMatch(b -> "Müller".equals(b.getLastName())),
				"die Buchung fehlt im Modell");
		assertEquals(Set.of(seatId), a.repository.lockedSeatIds(a.event.getId(), a.friday().getId()));
		assertEquals(List.of(StoreMessages.newerFormat(seat.relativePath())), a.events.warnings,
				"die Sperre, keine Unlesbar-Warnung");
		a.events.warnings.clear();
		assertSettled(a);
		int versions = newer.sync.history(seat).size();
		String before = a.seat(0).getLastName();

		LockedUnitException refused = assertThrows(LockedUnitException.class, () -> a.sell(0, "Neu"));

		assertTrue(refused.getMessage().startsWith(StoreMessages.SYS_NEWER_FORMAT), refused.getMessage());
		// der Nutzer verwirft den gescheiterten Verkauf
		a.seat(0).setLastName(before);
		untilQuiet(a, newer);
		assertEquals(versions, newer.sync.history(seat).size(), "nichts geschrieben");
		assertSettled(a);

		writeNewer(newer, seat, payload -> payload.put("paymentStatus", "CASH"));
		untilQuiet(a, newer);

		assertEquals(UnitState.Status.OK, a.sync.unitState(seat).status());
		assertFalse(a.sync.unitState(seat).contentLocked());
		Booking back = a.seat(0);
		assertEquals("Müller", back.getLastName());
		assertEquals(List.of(PaymentStatus.CASH), back.getPaymentMethods());
		assertTrue(back.isTaken(), "der Sitz ist belegt");
		assertEquals(Set.of(), a.repository.lockedSeatIds(a.event.getId(), a.friday().getId()));
		assertSettled(a);
	}

	/**
	 * Der 1.2-Rechner verlangt an einer Vorstellung ein Merkmal, das dieses Programm nicht kennt ({@code requires}): Sie ist
	 * gesperrt und fehlt samt ihren Buchungen im Modell. Speichert dieses Programm das Event, bleiben die Vorstellung und
	 * ihre Buchungen unberührt. Ohne {@code requires} ist sie zurück.
	 */
	@Test
	void requiresOnPresentationLocksItForOlderMachine() throws IOException {
		Machine a = machines("a")[0];
		setUp(a);
		Machine newer = newerMachine("neu");
		untilQuiet(a, newer);
		String fridayId = a.friday().getId();
		UnitKey presentation = UnitKey.presentation(a.event.getId(), fridayId);
		UnitKey seat = seatUnit(a, 0);
		writeNewer(newer, presentation, payload -> payload.set("requires",
				JsonMapperFactory.create().createArrayNode().add("x-test-merkmal")));

		untilQuiet(a, newer);

		assertEquals(UnitState.Status.LOCKED_FORMAT, a.sync.unitState(presentation).status());
		assertTrue(a.sync.unitState(presentation).contentLocked());
		assertEquals(UnitState.Status.OK, newer.sync.unitState(presentation).status(), "der 1.2-Rechner sperrt nicht");
		a.event = a.repository.loadEvents().get(0);
		assertNull(a.event.findPresentation(fridayId), "die Vorstellung fehlt samt Buchungen");
		assertEquals(List.of(StoreMessages.newerFormat(presentation.relativePath())), a.events.warnings,
				"die Sperre, keine Unlesbar-Warnung");
		a.events.warnings.clear();
		assertSettled(a);
		int presentationVersions = newer.sync.history(presentation).size();
		int seatVersions = newer.sync.history(seat).size();
		a.event.setName("Prunksitzung 2027");
		a.repository.saveEvent(a.event);
		untilQuiet(a, newer);

		assertEquals("Prunksitzung 2027",
				newer.sync.unitState(UnitKey.event(a.event.getId())).head().payload().get("name").asText());
		assertEquals(presentationVersions, newer.sync.history(presentation).size(), "die Vorstellung bleibt unberührt");
		assertEquals(seatVersions, newer.sync.history(seat).size(), "ihre Buchungen ebenso");

		writeNewer(newer, presentation, payload -> payload.remove("requires"));
		untilQuiet(a, newer);

		assertEquals(UnitState.Status.OK, a.sync.unitState(presentation).status());
		a.event = a.repository.loadEvents().get(0);
		assertNotNull(a.event.findPresentation(fridayId), "die Vorstellung ist zurück");
		assertEquals("Müller", a.seat(0).getLastName());
		assertSettled(a);
	}

	// <-- Ein Rechner mit neuerer Programmversion
}
