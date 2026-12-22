package de.eltviller_carneval_verein.karten.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import de.eltviller_carneval_verein.karten.model.Booking;
import de.eltviller_carneval_verein.karten.model.Hall;
import de.eltviller_carneval_verein.karten.model.Payment;
import de.eltviller_carneval_verein.karten.model.PaymentStatus;
import de.eltviller_carneval_verein.karten.model.TestPayments;
import de.eltviller_carneval_verein.karten.model.Presentation;
import de.eltviller_carneval_verein.karten.model.Seat;
import de.eltviller_carneval_verein.karten.model.SeatingPlan;
import de.eltviller_carneval_verein.karten.model.Syncs;
import de.eltviller_carneval_verein.karten.model.Table;
import de.eltviller_carneval_verein.karten.model.TableRow;
import de.eltviller_carneval_verein.karten.store.Change;
import de.eltviller_carneval_verein.karten.store.ConflictInput;
import de.eltviller_carneval_verein.karten.store.ConflictInput.Sibling;
import de.eltviller_carneval_verein.karten.store.ConflictNote;
import de.eltviller_carneval_verein.karten.store.ConflictNote.Kind;
import de.eltviller_carneval_verein.karten.store.ConflictPolicy;
import de.eltviller_carneval_verein.karten.store.Resolution;
import de.eltviller_carneval_verein.karten.store.Snapshots;
import de.eltviller_carneval_verein.karten.store.TrailCollector;
import de.eltviller_carneval_verein.karten.store.TrailUnit;
import de.eltviller_carneval_verein.karten.store.UnitKey;
import de.eltviller_carneval_verein.karten.store.UnitState.Status;
import de.eltviller_carneval_verein.karten.store.Version;
import de.eltviller_carneval_verein.karten.store.VersionId;
import de.eltviller_carneval_verein.karten.store.VersionMarks;

/** Die Strategie für Buchungen auf JSON, ohne Versionsspeicher. */
class BookingPolicyTest {

	private static final ObjectMapper MAPPER = JsonMapperFactory.createCompact();
	private static final String OWN = "ownmach1";
	private static final String OTHER = "othermac";
	private static final String THIRD = "thirdmac";

	private static final String EVENT = "event-1";
	private static final String PRESENTATION = "pres-1";
	private static final UnitKey S1 = seat("s1");
	private static final UnitKey S2 = seat("s2");
	private static final UnitKey S3 = seat("s3");

	private static final ConflictPolicy POLICY = new BookingPolicy();

	private static int counter;

	private static UnitKey seat(String seatId) {
		return UnitKey.booking(EVENT, PRESENTATION, seatId);
	}

	private static ObjectNode json(String text) {
		try {
			return (ObjectNode) MAPPER.readTree(text);
		} catch (IOException e) {
			throw new IllegalArgumentException(e);
		}
	}

	/**
	 * Eine Buchung so, wie das Repository sie schreibt: Kunde Max Muster auf Reihe A, Tisch 1, Sitz 1, danach die
	 * Änderungen aus {@code edit}.
	 */
	private static ObjectNode booking(String id, String seatId, Consumer<Booking> edit) {
		Booking booking = new Booking();
		booking.setId(id);
		booking.setSeatId(seatId);
		booking.setRowLabel("A");
		booking.setTableNumber(1);
		booking.setSeatNumber(1);
		booking.setCategory("Parkett");
		booking.setLastName("Muster");
		booking.setFirstName("Max");
		booking.setEMail("max@example.org");
		edit.accept(booking);
		return UnitMapper.normalize(booking);
	}

	private static ObjectNode booking(String id, String seatId) {
		return booking(id, seatId, b -> {
		});
	}

	private static Version version(String machine, String saveId, ObjectNode payload) {
		return new Version(1, VersionId.create(1_800_000_000_000L + counter, machine, counter++), List.of(), machine,
				"Kasse " + machine, "Bediener " + machine, Instant.EPOCH, saveId, false, payload);
	}

	private static Version version(String machine, ObjectNode payload) {
		return version(machine, "save-" + counter, payload);
	}

	private static Version deletion(String machine, String saveId) {
		return new Version(1, VersionId.create(1_800_000_000_000L + counter, machine, counter++), List.of(), machine,
				"Kasse " + machine, "Bediener " + machine, Instant.EPOCH, saveId, true, null);
	}

	private static Version deletion(String machine) {
		return deletion(machine, "save-" + counter);
	}

	private static ConflictInput input(UnitKey unit, Version base, Version mine, Version theirs, Version... chain) {
		return new ConflictInput(unit, base, mine, theirs, List.of(chain), OWN, Map.of());
	}

	private static ConflictInput input(UnitKey unit, Version base, Version mine, Version theirs,
			Map<UnitKey, Sibling> siblings, Version... chain) {
		return new ConflictInput(unit, base, mine, theirs, List.of(chain), OWN, siblings);
	}

	/** Eine Geschwister-Einheit, deren gültige Kette mit {@code version} endet und die nur diese Version hat. */
	private static Sibling sibling(UnitKey unit, Version version) {
		return new Sibling(Snapshots.snapshot(unit, version.id(), Status.OK, version.deleted(), version.payload()));
	}

	@SafeVarargs
	private static Map<UnitKey, Sibling> siblings(Map.Entry<UnitKey, Version>... entries) {
		Map<UnitKey, Sibling> siblings = new LinkedHashMap<>();
		for (Map.Entry<UnitKey, Version> entry : entries) {
			siblings.put(entry.getKey(), sibling(entry.getKey(), entry.getValue()));
		}
		return siblings;
	}

	private static ConflictNote.Party party(Version version) {
		return new ConflictNote.Party(version.machine(), version.machineName(), version.operator(), version.id());
	}

	/** Der Inhalt so, wie eine Auflösung ihn schreibt: mit dem Merkmal der Zahlungsliste (KARV-199). */
	private static ObjectNode written(ObjectNode payload) {
		ObjectNode written = payload.deepCopy();
		written.putArray("requires").add("payments");
		return written;
	}

	private static Change deletionOf(UnitKey unit, Version current) {
		return new Change(unit, List.of(current.id()), null, true);
	}

	// Regel 3: Doppelverkauf -->

	@Test
	void doubleSaleKeepsTheirsAndMovesMineWithoutPlace() {
		Version mine = version(OWN, booking("m", "s1", b -> TestPayments.pay(b, PaymentStatus.CASH)));
		Version theirs = version(OTHER, booking("t", "s1", b -> b.setLastName("Schulz")));
		ObjectNode mineBefore = mine.payload().deepCopy();

		Resolution resolution = POLICY.resolve(input(S1, null, mine, theirs, theirs));

		assertFalse(resolution.deleted());
		assertEquals(written(theirs.payload()), resolution.payload());
		UnitKey moved = UnitKey.unassignedBooking(EVENT, PRESENTATION, "m");
		assertEquals(1, resolution.extra().size());
		Change extra = resolution.extra().get(0);
		assertEquals(moved, extra.unit());
		assertTrue(extra.parents().isEmpty());
		assertFalse(extra.deleted());
		ObjectNode payload = extra.payload();
		assertEquals("Muster", payload.get("lastName").asText());
		assertEquals("Max", payload.get("firstName").asText());
		assertEquals(mine.payload().get("email"), payload.get("email"));
		assertEquals("max@example.org", payload.get("email").asText());
		assertEquals("CASH", payload.at("/payments/0/method").asText());
		assertEquals("Parkett", payload.get("category").asText());
		assertTrue(payload.get("unassigned").asBoolean());
		assertTrue(payload.get("seatId").isNull());
		assertEquals("", payload.get("rowLabel").asText());
		assertEquals(0, payload.get("tableNumber").asInt());
		assertEquals(0, payload.get("seatNumber").asInt());
		// die Buchung "ohne Platz" liest das Zusammensetzen dort, wohin sie geschrieben wird
		assertTrue(UnitMapper.isReadable(Snapshots.snapshot(moved, mine.id(), Status.OK, false, payload)));

		ConflictNote note = resolution.note();
		assertEquals(Kind.DOUBLE_SALE, note.kind());
		assertEquals(OWN, note.affected());
		assertEquals(moved, note.moved());
		assertEquals(json("{\"seatId\":\"s1\",\"rowLabel\":\"A\",\"tableNumber\":1,\"seatNumber\":1}"), note.place());
		assertEquals(mine.id(), note.dropped());
		assertEquals(party(theirs), note.other());
		assertTrue(note.fields().isEmpty());
		// die Eingaben bleiben unverändert
		assertEquals(mineBefore, mine.payload());
	}

	@Test
	void doubleSaleOtherIsTheVersionThatIntroducedTheirBooking() {
		Version base = version(THIRD, booking("x", "s1"));
		Version deleted = deletion(THIRD);
		Version sold = version(THIRD, booking("t", "s1"));
		// Deren ist eine spätere Änderung derselben Buchung t durch einen anderen Rechner
		Version theirs = version(OTHER, booking("t", "s1", b -> b.setComment("bezahlt bar")));
		Version mine = version(OWN, booking("m", "s1"));

		Resolution resolution = POLICY.resolve(input(S1, null, mine, theirs, base, deleted, sold, theirs));

		assertEquals(Kind.DOUBLE_SALE, resolution.note().kind());
		assertEquals(party(sold), resolution.note().other());
	}

	@Test
	void doubleSaleRevivesADeletedUnitWithoutPlace() {
		// Die Buchung m stand schon einmal ohne Platz und wurde von dort auf s1 zugewiesen (_m ist gelöscht)
		UnitKey moved = UnitKey.unassignedBooking(EVENT, PRESENTATION, "m");
		Version earlier = deletion(OWN);
		Version mine = version(OWN, booking("m", "s1"));
		Version theirs = version(OTHER, booking("t", "s1"));

		Resolution resolution = POLICY.resolve(input(S1, null, mine, theirs, siblings(Map.entry(moved, earlier)), theirs));

		// eine neue Erstversion übersprünge die Auflösung (die Einheit hat schon Versionen): neue Version auf der Löschung
		Change extra = resolution.extra().get(0);
		assertEquals(moved, extra.unit());
		assertEquals(List.of(earlier.id()), extra.parents());
		assertFalse(extra.deleted());
		assertTrue(extra.payload().get("unassigned").asBoolean());
		assertEquals(Kind.DOUBLE_SALE, resolution.note().kind());
	}

	@Test
	void cancelThenResellAgainstEditIsDeleteWins() {
		Version base = version(THIRD, booking("x", "s1"));
		Version cancelled = deletion(OTHER);
		Version resold = version(OTHER, booking("y", "s1", b -> b.setLastName("Neu")));
		Version mine = version(OWN, booking("x", "s1", b -> TestPayments.pay(b, PaymentStatus.CARD)));

		Resolution resolution = POLICY.resolve(input(S1, base, mine, resold, cancelled, resold));

		assertFalse(resolution.deleted());
		assertEquals(written(resold.payload()), resolution.payload());
		assertTrue(resolution.extra().isEmpty());
		ConflictNote note = resolution.note();
		assertEquals(Kind.DELETE_WINS, note.kind());
		assertEquals(OWN, note.affected());
		assertEquals(party(cancelled), note.other());
		assertEquals(mine.id(), note.dropped());
	}

	@Test
	void cancelAndResellInOneSaveAgainstEditKeepsTheCancellation() {
		// Ergebnis A: Deren storniert x und verkauft y in einem Speichervorgang (s1: x → y, keine Löschversion);
		// Meine ändert x. x lebt nirgends mehr: Die Stornierung gilt, x wird nicht als _x wiederbelebt
		Version base = version(THIRD, booking("x", "s1"));
		Version theirs = version(OTHER, booking("y", "s1"));
		Version mine = version(OWN, booking("x", "s1", b -> b.setComment("Rollstuhl")));

		Resolution resolution = POLICY.resolve(input(S1, base, mine, theirs, theirs));

		assertFalse(resolution.deleted());
		assertEquals(written(theirs.payload()), resolution.payload());
		assertTrue(resolution.extra().isEmpty());
		ConflictNote note = resolution.note();
		assertEquals(Kind.DELETE_WINS, note.kind());
		assertEquals(OWN, note.affected());
		assertEquals(party(theirs), note.other());
		assertEquals(mine.id(), note.dropped());
	}

	@Test
	void myReplacementKeepsTheSeatAndCancelsTheirEditedBooking() {
		// Spiegel zu Ergebnis A: Meine ersetzt x durch y (storniert x), Deren ändert x: y bleibt auf dem Sitz
		Version base = version(THIRD, booking("x", "s1"));
		Version mine = version(OWN, booking("y", "s1", b -> b.setLastName("Neu")));
		Version theirs = version(OTHER, booking("x", "s1", b -> b.setComment("Rollstuhl")));

		Resolution resolution = POLICY.resolve(input(S1, base, mine, theirs, theirs));

		assertFalse(resolution.deleted());
		assertEquals(written(mine.payload()), resolution.payload());
		assertTrue(resolution.extra().isEmpty());
		ConflictNote note = resolution.note();
		assertEquals(Kind.DELETE_WINS, note.kind());
		assertEquals(OTHER, note.affected());
		assertEquals(party(mine), note.other());
		assertEquals(theirs.id(), note.dropped());
	}

	/** Die Buchung m "ohne Platz", wie das Repository sie auf {@code _m} schreibt, danach die Änderungen aus {@code edit}. */
	private static ObjectNode withoutPlace(String id, Consumer<Booking> edit) {
		return booking(id, null, b -> {
			b.setRowLabel("");
			b.setTableNumber(0);
			b.setSeatNumber(0);
			b.setUnassigned(true);
			edit.accept(b);
		});
	}

	// R35: Zuweisen aus "ohne Platz" gegen eine gleichzeitige Änderung, als Matrix -->

	/** Was A mit m macht, während es s1 an t verkauft. */
	enum ForeignAction {
		/** m auf {@code _m} ändern (bezahlt). */
		EDIT,
		/** m stornieren ({@code _m} löschen). */
		CANCEL,
		/** m von {@code _m} nach s4 setzen. */
		MOVE_TO_S4,
		/** m nach s4 setzen und in einem zweiten Speichervorgang weiter nach s5. */
		MOVE_TO_S4_THEN_S5
	}

	/** Wer welche Einheit gewinnt, und wer in welcher Reihenfolge auflöst. */
	enum Course {
		/** A gewinnt beide Einheiten; B löst erst s1, dann {@code _m} auf. */
		A_WINS_BOTH_SEAT_FIRST(false),
		/** A gewinnt beide Einheiten; B löst erst {@code _m}, dann s1 auf. */
		A_WINS_BOTH_UNASSIGNED_FIRST(false),
		/** B gewinnt {@code _m}, A gewinnt s1; B löst s1 auf, bevor A {@code _m} auflöst (und A sieht B's Ergebnis). */
		SPLIT_SEAT_BEFORE_FOREIGN_MERGE(true),
		/** B gewinnt {@code _m}, A gewinnt s1; A löst {@code _m} auf, danach B s1 (und B sieht A's Zusammenführung). */
		SPLIT_SEAT_AFTER_FOREIGN_MERGE(true);

		final boolean split;

		Course(boolean split) {
			this.split = split;
		}
	}

	/**
	 * Ein Versionsspeicher im Kleinen: je Einheit alle Versionen ihres Ordners und die gültige Kette, je Einheit und
	 * Rechner die verlorene Strecke. {@link #resolve} bildet die Eingabe wie {@code ConflictResolver} (Basis, Meine, Deren,
	 * Kette seit der Basis, Speichervorgänge der Strecke, Geschwister mit Speichervorgängen, verlorenem Umzugsziel und
	 * Löschungen) und schreibt die Auflösung (weitere Änderungen, dann die Zusammenführung) in die Ketten. Gabelungen
	 * zwischen Auflösungen gibt es hier nicht: Wer auflöst, sieht alles, was vorher aufgelöst wurde.
	 */
	private static final class World {
		private final Map<UnitKey, List<Version>> chains = new LinkedHashMap<>();
		private final Map<UnitKey, List<Version>> folders = new LinkedHashMap<>();
		private final Map<UnitKey, Map<String, List<Version>>> lost = new LinkedHashMap<>();
		/** Die geschriebenen Vermerke. */
		final List<ConflictNote> notes = new ArrayList<>();
		private int merges;

		void claim(UnitKey unit, Version version) {
			List<Version> chain = chains.computeIfAbsent(unit, key -> new ArrayList<>());
			assertEquals(chain.isEmpty() ? null : chain.get(chain.size() - 1).id(), version.firstParent(),
					"keine Gabelung an " + unit.relativePath());
			chain.add(version);
			folders.computeIfAbsent(unit, key -> new ArrayList<>()).add(version);
		}

		void lose(UnitKey unit, Version version) {
			folders.computeIfAbsent(unit, key -> new ArrayList<>()).add(version);
			lost.computeIfAbsent(unit, key -> new LinkedHashMap<>())
					.computeIfAbsent(version.machine(), key -> new ArrayList<>()).add(version);
		}

		Version head(UnitKey unit) {
			List<Version> chain = chains.getOrDefault(unit, List.of());
			return chain.isEmpty() ? null : chain.get(chain.size() - 1);
		}

		/** Die Einheiten, deren Stand die Buchung trägt. */
		List<UnitKey> carriers(String bookingId) {
			return chains.keySet().stream().filter(unit -> bookingId.equals(idOf(head(unit)))).toList();
		}

		/** Ob kein Rechner mehr eine verlorene Strecke hat. */
		boolean settled() {
			return lost.values().stream().allMatch(Map::isEmpty);
		}

		/** Die Vermerke, die einen Rechner betreffen. */
		List<ConflictNote> notesFor(String machine) {
			return notes.stream().filter(note -> machine.equals(note.affected())).toList();
		}

		/** Löst die verlorene Strecke des Rechners an der Einheit auf, wie der Resolver auf diesem Rechner. */
		void resolve(UnitKey unit, String machine) {
			List<Version> stretch = lost.get(unit).remove(machine);
			ConflictInput input = input(unit, machine, stretch);
			Version mine = input.mine();
			Version theirs = input.theirs();
			Resolution resolution = POLICY.resolve(input);
			String saveId = "merge-" + ++merges;
			for (Change extra : resolution.extra()) {
				Version current = head(extra.unit());
				boolean there = extra.deleted() ? current == null || current.deleted()
						: extra.parents().isEmpty() && current != null;
				if (!there) {
					write(extra.unit(), extra.parents(), machine, saveId, extra.deleted(), extra.payload(), extra.note());
				}
			}
			write(unit, List.of(theirs.id(), mine.id()), machine, saveId, resolution.deleted(), resolution.payload(),
					resolution.note());
		}

		/**
		 * Die Eingabe für die verlorene Strecke des Rechners an der Einheit, wie der Resolver auf diesem Rechner sie bildet:
		 * Basis, Meine, Deren, Kette seit der Basis, Speichervorgänge und Geschwister, Strecke und Umzugsspur
		 * ({@link TrailCollector} über die Ordner dieser Welt).
		 */
		ConflictInput input(UnitKey unit, String machine, List<Version> stretch) {
			Version mine = stretch.get(stretch.size() - 1);
			VersionId baseId = stretch.get(0).firstParent();
			List<Version> chain = chains.get(unit);
			int at = -1;
			for (int i = 0; baseId != null && i < chain.size(); i++) {
				if (chain.get(i).id().equals(baseId)) {
					at = i;
				}
			}
			Version base = at < 0 ? null : chain.get(at);
			Version theirs = head(unit);
			List<Version> since = chain.subList(at + 1, chain.size()).stream().map(BookingPolicyTest::copy).toList();
			Map<UnitKey, TrailUnit> trail;
			try {
				trail = TrailCollector.collect(unit, base, stretch, key -> {
					Version head = head(key);
					return new TrailCollector.Folder(chains.getOrDefault(key, List.of()),
							folders.getOrDefault(key, List.of()), head == null ? null : head.id());
				});
			} catch (IOException e) {
				throw new IllegalStateException(e);
			}
			return new ConflictInput(unit, copy(base), copy(mine), copy(theirs), since, machine,
					siblings(unit), stretch.stream().map(BookingPolicyTest::copy).toList(), trail);
		}

		private void write(UnitKey unit, List<VersionId> parents, String machine, String saveId, boolean deleted,
				ObjectNode payload, ConflictNote note) {
			claim(unit, new Version(1, VersionId.create(1_800_000_000_000L + counter, machine, counter++), parents, machine,
					"Kasse " + machine, "Bediener " + machine, Instant.EPOCH, saveId, deleted, deleted ? null : payload,
					note, Map.of(), VersionMarks.RESOLUTION));
			if (note != null) {
				notes.add(note);
			}
		}

		/** Die Geschwister wie {@code ConflictResolver.siblings}: Stand und Kettenende jeder anderen Einheit. */
		private Map<UnitKey, Sibling> siblings(UnitKey unit) {
			Map<UnitKey, Sibling> siblings = new LinkedHashMap<>();
			for (UnitKey other : chains.keySet()) {
				Version head = head(other);
				if (!other.equals(unit)) {
					siblings.put(other, new Sibling(Snapshots.snapshot(other, head.id(), Status.OK, head.deleted(),
							head.deleted() ? null : head.payload().deepCopy())));
				}
			}
			return siblings;
		}
	}

	/** Eine Kopie der Version, wie der Resolver sie der Strategie gibt. */
	private static Version copy(Version version) {
		return version == null ? null
				: new Version(version.format(), version.id(), version.parents(), version.machine(), version.machineName(),
						version.operator(), version.at(), version.saveId(), version.deleted(),
						version.payload() == null ? null : version.payload().deepCopy(), version.conflict(), version.seen(),
						version.marks());
	}

	/** Die Buchungs-ID einer Version mit Inhalt; {@code null} ohne Version oder bei einer Löschung. */
	private static String idOf(Version version) {
		return version == null || version.deleted() ? null : version.payload().path("id").asText(null);
	}

	/** Eine Version auf einem Vorgänger; ohne Inhalt eine Löschung. */
	private static Version child(String machine, String saveId, Version parent, ObjectNode payload) {
		return child(machine, saveId, parent, payload, VersionMarks.NONE);
	}

	/** Eine Version auf einem Vorgänger mit Angaben zum Umzug; ohne Inhalt eine Löschung. */
	private static Version child(String machine, String saveId, Version parent, ObjectNode payload, VersionMarks marks) {
		return new Version(1, VersionId.create(1_800_000_000_000L + counter, machine, counter++), List.of(parent.id()),
				machine, "Kasse " + machine, "Bediener " + machine, Instant.EPOCH, saveId, payload == null, payload, null,
				Map.of(), marks);
	}

	/** Eine erste Version mit Angaben zum Umzug. */
	private static Version version(String machine, String saveId, ObjectNode payload, VersionMarks marks) {
		return new Version(1, VersionId.create(1_800_000_000_000L + counter, machine, counter++), List.of(), machine,
				"Kasse " + machine, "Bediener " + machine, Instant.EPOCH, saveId, false, payload, null, Map.of(), marks);
	}

	/**
	 * Der Fall aus R35: m steht "ohne Platz" ({@code _m}). B (dieser Rechner, OWN) weist m dem Sitz s1 zu und ändert dabei die
	 * E-Mail (save-a: Löschung von {@code _m}, m auf s1), bei zwei Speichervorgängen danach noch den Kommentar an m auf s1
	 * (save-c). A (OTHER) verkauft s1 an t und ändert, storniert oder verschiebt m im selben Speichervorgang (save-b);
	 * weitergeschoben nach s5 wird in save-d. A gewinnt s1, {@code _m} gewinnt je nach Verlauf A oder B; danach lösen die
	 * Verlierer in der Reihenfolge des Verlaufs auf.
	 */
	private static World assignmentAgainst(ForeignAction action, int ownSaves, Course course) {
		return assignmentAgainst(action, ownSaves, course, Source.UNASSIGNED, false);
	}

	/** Wo m vor B's Umzug steht. */
	enum Source {
		/** "ohne Platz" ({@code _m}): B weist einen Platz zu. */
		UNASSIGNED,
		/** auf s3: B setzt m um (R34 (2), "Sitz als Quelle"). */
		SEAT;

		UnitKey unit() {
			return this == UNASSIGNED ? UnitKey.unassignedBooking(EVENT, PRESENTATION, "m") : S3;
		}

		/** m an der Quelle, danach die Änderungen aus {@code edit}. */
		ObjectNode booking(Consumer<Booking> edit) {
			return this == UNASSIGNED ? withoutPlace("m", edit) : BookingPolicyTest.booking("m", "s3", edit);
		}
	}

	/**
	 * Wie {@link #assignmentAgainst(ForeignAction, int, Course)}, mit m an der Quelle {@code source} (in {@link Course}
	 * steht {@code _m} für die Quelle); mit {@code editFirst} ändert B m dort zuerst in einem eigenen Speichervorgang
	 * (Kommentar "vorher") und setzt es erst danach um.
	 */
	private static World assignmentAgainst(ForeignAction action, int ownSaves, Course course, Source source,
			boolean editFirst) {
		World world = new World();
		UnitKey unassigned = source.unit();
		UnitKey s4 = seat("s4");
		Version base = version(THIRD, "save-0", source.booking(b -> {
		}));
		world.claim(unassigned, base);
		List<Version> mySource = new ArrayList<>();
		if (editFirst) {
			mySource.add(child(OWN, "save-e", base, source.booking(b -> b.setComment("vorher"))));
		}
		mySource.add(child(OWN, "save-a", editFirst ? mySource.get(0) : base, null, VersionMarks.NONE.withMovedTo(S1)));
		List<Version> mySeat = new ArrayList<>(List.of(version(OWN, "save-a", booking("m", "s1", b -> {
			b.setEMail("neu@example.org");
			if (editFirst) {
				b.setComment("vorher");
			}
		}), VersionMarks.NONE.withMovedFrom(unassigned))));
		if (ownSaves == 2) {
			mySeat.add(child(OWN, "save-c", mySeat.get(0), booking("m", "s1", b -> {
				b.setEMail("neu@example.org");
				b.setComment("Fenster");
			})));
		}
		Version theirSeat = version(OTHER, "save-b", booking("t", "s1", b -> b.setLastName("Tom")));
		boolean moves = action == ForeignAction.MOVE_TO_S4 || action == ForeignAction.MOVE_TO_S4_THEN_S5;
		Version theirM = switch (action) {
		case EDIT -> child(OTHER, "save-b", base, source.booking(b -> TestPayments.pay(b, PaymentStatus.CARD)));
		case CANCEL -> child(OTHER, "save-b", base, null);
		case MOVE_TO_S4, MOVE_TO_S4_THEN_S5 -> child(OTHER, "save-b", base, null, VersionMarks.NONE.withMovedTo(s4));
		};
		world.claim(S1, theirSeat);
		mySeat.forEach(version -> world.lose(S1, version));
		if (moves) {
			Version theirS4 = version(OTHER, "save-b", booking("m", "s4", b -> b.setSeatNumber(4)),
					VersionMarks.NONE.withMovedFrom(unassigned));
			world.claim(s4, theirS4);
			if (action == ForeignAction.MOVE_TO_S4_THEN_S5) {
				world.claim(s4, child(OTHER, "save-d", theirS4, null, VersionMarks.NONE.withMovedTo(seat("s5"))));
				world.claim(seat("s5"), version(OTHER, "save-d", booking("m", "s5", b -> b.setSeatNumber(5)),
						VersionMarks.NONE.withMovedFrom(s4)));
			}
		}
		if (course.split) {
			mySource.forEach(version -> world.claim(unassigned, version));
			world.lose(unassigned, theirM);
		} else {
			world.claim(unassigned, theirM);
			mySource.forEach(version -> world.lose(unassigned, version));
		}
		switch (course) {
		case A_WINS_BOTH_SEAT_FIRST -> {
			world.resolve(S1, OWN);
			world.resolve(unassigned, OWN);
		}
		case A_WINS_BOTH_UNASSIGNED_FIRST -> {
			world.resolve(unassigned, OWN);
			world.resolve(S1, OWN);
		}
		case SPLIT_SEAT_BEFORE_FOREIGN_MERGE -> {
			world.resolve(S1, OWN);
			world.resolve(unassigned, OTHER);
		}
		case SPLIT_SEAT_AFTER_FOREIGN_MERGE -> {
			world.resolve(unassigned, OTHER);
			world.resolve(S1, OWN);
		}
		}
		assertTrue(world.settled());
		return world;
	}

	/**
	 * Die Zellen, die die Matrix nicht halten kann: A verschiebt m nach s4, die Gewinner sind getrennt, und A löst
	 * {@code _m} auf, bevor B's Auflösung von s1 bei ihm ist.
	 */
	private static boolean heldOpen(ForeignAction action, Course course) {
		return action == ForeignAction.MOVE_TO_S4 && course == Course.SPLIT_SEAT_AFTER_FOREIGN_MERGE;
	}

	static Stream<Arguments> assignmentCells() {
		return cells(cell -> !heldOpen(cell.action(), cell.course()));
	}

	static Stream<Arguments> heldOpenCells() {
		return cells(cell -> heldOpen(cell.action(), cell.course()));
	}

	private record Cell(ForeignAction action, int ownSaves, Course course) {
	}

	private static Stream<Arguments> cells(Predicate<Cell> filter) {
		List<Arguments> cells = new ArrayList<>();
		for (ForeignAction action : ForeignAction.values()) {
			for (int ownSaves = 1; ownSaves <= 2; ownSaves++) {
				for (Course course : Course.values()) {
					if (filter.test(new Cell(action, ownSaves, course))) {
						cells.add(Arguments.of(action, ownSaves, course));
					}
				}
			}
		}
		return cells.stream();
	}

	/**
	 * R35: In jeder Variante und jeder Reihenfolge lebt m höchstens einmal, und nirgends genau dann, wenn A storniert hat;
	 * A's Umzug gilt, eine Änderung von A weicht nie still; B weicht mit genau einem Vermerk (Änderung: Doppelverkauf,
	 * Storno: DELETE_WINS, Umzug: FIELDS "Platz"), A hat nur dann einen, wenn seine Änderung weicht; s1 trägt t.
	 */
	@ParameterizedTest(name = "{0}, B speichert {1}x, {2}")
	@MethodSource("assignmentCells")
	void assignmentFromUnassignedAgainstConcurrentChangeKeepsInvariants(ForeignAction action, int ownSaves,
			Course course) {
		assertInvariants(assignmentAgainst(action, ownSaves, course), action);
	}

	/**
	 * Dieselben Invarianten für die Zellen aus Ruling R36 (getrennte Gewinner, A löst {@code _m} auf, bevor B's Auflösung
	 * von s1 bei ihm ist): Mit {@code movedTo} sieht A B's Löschung als Umzug, dessen Ziel verloren hat (KARV-93).
	 */
	@ParameterizedTest(name = "{0}, B speichert {1}x, {2}")
	@MethodSource("heldOpenCells")
	void foreignMoveAgainstAssignmentWithSplitWinnersKeepsInvariants(ForeignAction action, int ownSaves,
			Course course) {
		assertInvariants(assignmentAgainst(action, ownSaves, course), action);
	}

	/** Setzen beide Rechner dieselbe Buchung gleich um (H3), gibt es keinen Vermerk, und sie lebt einmal am Ziel. */
	@Test
	void sameMoveOnBothMachinesLeavesNoNote() {
		for (boolean seatFirst : new boolean[] { true, false }) {
			World world = new World();
			Version base = version(THIRD, "save-0", booking("m", "s1"));
			world.claim(S1, base);
			world.claim(S1, child(OTHER, "save-a", base, null, VersionMarks.NONE.withMovedTo(S2)));
			world.lose(S1, child(OWN, "save-b", base, null, VersionMarks.NONE.withMovedTo(S2)));
			world.claim(S2, version(OTHER, "save-a", booking("m", "s2"), VersionMarks.NONE.withMovedFrom(S1)));
			world.lose(S2, version(OWN, "save-b", booking("m", "s2"), VersionMarks.NONE.withMovedFrom(S1)));
			if (seatFirst) {
				world.resolve(S2, OWN);
				world.resolve(S1, OWN);
			} else {
				world.resolve(S1, OWN);
				world.resolve(S2, OWN);
			}

			assertEquals(List.of(S2), world.carriers("m"));
			assertEquals(List.of(), world.notes, "keine Vermerke");
		}
	}

	static Stream<Arguments> allCells() {
		return cells(cell -> true);
	}

	/** R34 (2), Sitz als Quelle: B setzt m von s3 nach s1 und verliert s1 an t; A ändert, storniert oder verschiebt m. */
	@ParameterizedTest(name = "{0}, B speichert {1}x, {2}")
	@MethodSource("allCells")
	void seatAsSourceKeepsInvariants(ForeignAction action, int ownSaves, Course course) {
		assertInvariants(assignmentAgainst(action, ownSaves, course, Source.SEAT, false), action, Source.SEAT);
	}

	/** B ändert m zuerst auf {@code _m} und weist es im nächsten Speichervorgang zu: Die ganze Strecke zählt. */
	@ParameterizedTest(name = "{0}, B speichert {1}x, {2}")
	@MethodSource("allCells")
	void severalSavesBeforeAssignmentKeepInvariants(ForeignAction action, int ownSaves, Course course) {
		World world = assignmentAgainst(action, ownSaves, course, Source.UNASSIGNED, true);
		assertInvariants(world, action);
		if (action != ForeignAction.CANCEL && ownSaves == 1) {
			assertEquals("vorher", world.head(world.carriers("m").get(0)).payload().path("comment").asText(),
					"B's erste Änderung erreicht den Träger");
		}
	}

	/** Ersetzen: B setzt y auf s1 und m nach s2; A ändert m auf s1. Die Änderung geht nach s2 (E5), s1 trägt y. */
	@ParameterizedTest(name = "B gewinnt s1: {0}")
	@ValueSource(booleans = { false, true })
	void replacementAgainstEditTransfersTheEdit(boolean ownWinsSeat) {
		World world = new World();
		Version m = version(THIRD, "save-0", booking("m", "s1"));
		world.claim(S1, m);
		Version replaced = child(OWN, "save-r", m, booking("y", "s1"), VersionMarks.NONE.withMovedTo(S2));
		Version edited = child(OTHER, "save-e", m, booking("m", "s1", b -> TestPayments.pay(b, PaymentStatus.CARD)));
		world.claim(S2, version(OWN, "save-r", booking("m", "s2"), VersionMarks.NONE.withMovedFrom(S1)));
		world.claim(S1, ownWinsSeat ? replaced : edited);
		world.lose(S1, ownWinsSeat ? edited : replaced);

		world.resolve(S1, ownWinsSeat ? OTHER : OWN);

		assertEquals(List.of(S2), world.carriers("m"));
		assertEquals("CARD", world.head(S2).payload().at("/payments/0/method").asText());
		assertEquals("y", idOf(world.head(S1)));
		assertEquals(List.of(), world.notes);
	}

	/**
	 * KARV-135: A setzt m von s1 nach s2; die Ankunft dort schrieb ein neueres Programm (inhaltlich zu neu, nur sie trägt
	 * {@code movedFrom}), danach folgt eine lesbare Version ohne Umzugsangabe. B ändert m auf s1. Die Spur zählt die
	 * gesperrte Ankunft mit: m kommt auf s2 an und lebt nicht an der Quelle wieder auf.
	 */
	@Test
	void trailSeesArrivalOnContentLockedSeat() {
		World world = new World();
		Version m = version(THIRD, "save-0", booking("m", "s1"));
		world.claim(S1, m);
		world.claim(S1, child(OTHER, "save-a", m, null, VersionMarks.NONE.withMovedTo(S2)));
		ObjectNode newer = booking("m", "s2");
		newer.putArray("requires").add("x-test-merkmal");
		Version arrival = version(OTHER, "save-a", newer, VersionMarks.NONE.withMovedFrom(S1)).withNewerContent(true);
		world.claim(S2, arrival);
		world.claim(S2, child(OTHER, "save-b", arrival, booking("m", "s2", b -> b.setComment("Fenster"))));
		world.lose(S1, child(OWN, "save-c", m, booking("m", "s1", b -> b.setEMail("neu@example.org"))));

		world.resolve(S1, OWN);

		assertEquals(List.of(S2), world.carriers("m"), "keine doppelte Buchung");
		assertNull(idOf(world.head(S1)), "s1 bleibt geräumt");
	}

	/**
	 * Wie beim Ersetzen, aber B ändert y danach noch in einem zweiten Speichervorgang: Die Umzugsangaben stehen nur an der
	 * ersten Version der Strecke, A's Änderung geht trotzdem nach s2.
	 */
	@Test
	void replacementFollowedByAnEditOfTheNewSaleStillTransfers() {
		World world = new World();
		Version m = version(THIRD, "save-0", booking("m", "s1"));
		world.claim(S1, m);
		Version replaced = child(OWN, "save-a", m, booking("y", "s1"), VersionMarks.NONE.withMovedTo(S2));
		Version editedY = child(OWN, "save-b", replaced, booking("y", "s1", b -> b.setComment("geändert")));
		world.claim(S2, version(OWN, "save-a", booking("m", "s2"), VersionMarks.NONE.withMovedFrom(S1)));
		world.claim(S1, child(OTHER, "save-e", m, booking("m", "s1", b -> TestPayments.pay(b, PaymentStatus.CARD))));
		world.lose(S1, replaced);
		world.lose(S1, editedY);

		world.resolve(S1, OWN);

		assertEquals("geändert", world.head(S1).payload().path("comment").asText());
		assertEquals(List.of(S2), world.carriers("m"));
		assertEquals("CARD", world.head(S2).payload().at("/payments/0/method").asText());
		assertEquals(List.of(), world.notes);
	}

	/**
	 * B setzt m von s3 nach s1 und verliert s1 an t; danach verkauft ein dritter Rechner z auf dem geräumten s3. A hatte m
	 * auf s3 geändert. z ist kein Storno von m, und s3 ist nicht mehr frei: m geht mit A's Änderung "ohne Platz", z bleibt.
	 */
	@ParameterizedTest(name = "erst s3: {0}")
	@ValueSource(booleans = { false, true })
	void saleOnTheVacatedSourceIsNoCancellationAndStays(boolean sourceFirst) {
		World world = new World();
		Version m = version(THIRD, "save-0", booking("m", "s3"));
		world.claim(S3, m);
		Version moved = child(OWN, "save-a", m, null, VersionMarks.NONE.withMovedTo(S1));
		world.claim(S3, moved);
		world.claim(S3, child(THIRD, "save-z", moved, booking("z", "s3")));
		world.lose(S3, child(OTHER, "save-e", m, booking("m", "s3", b -> TestPayments.pay(b, PaymentStatus.CARD))));
		world.claim(S1, version(OTHER, "save-t", booking("t", "s1")));
		world.lose(S1, version(OWN, "save-a", booking("m", "s1"), VersionMarks.NONE.withMovedFrom(S3)));

		if (sourceFirst) {
			world.resolve(S3, OTHER);
			world.resolve(S1, OWN);
		} else {
			world.resolve(S1, OWN);
			world.resolve(S3, OTHER);
		}

		assertEquals("z", idOf(world.head(S3)), "der Verkauf auf s3 bleibt");
		UnitKey unassigned = UnitKey.unassignedBooking(EVENT, PRESENTATION, "m");
		assertEquals(List.of(unassigned), world.carriers("m"));
		assertEquals("CARD", world.head(unassigned).payload().at("/payments/0/method").asText());
		assertEquals(List.of(), world.notesFor(OTHER), "A's Änderung weicht nicht");
		assertEquals(1, world.notesFor(OWN).size(), world.notes.toString());
	}

	/** Tausch: B tauscht m (s1) und n (s2); A ändert m auf s1. Danach n auf s1, m mit A's Änderung auf s2. */
	@ParameterizedTest(name = "B gewinnt s1: {0}")
	@ValueSource(booleans = { false, true })
	void swapAgainstEditKeepsBothBookingsOnce(boolean ownWinsSeat) {
		World world = new World();
		Version m = version(THIRD, "save-0", booking("m", "s1"));
		Version n = version(THIRD, "save-0", booking("n", "s2"));
		world.claim(S1, m);
		world.claim(S2, n);
		Version nOnS1 = child(OWN, "save-t", m, booking("n", "s1"), new VersionMarks(S2, S2, false));
		Version edited = child(OTHER, "save-e", m, booking("m", "s1", b -> TestPayments.pay(b, PaymentStatus.CARD)));
		world.claim(S2, child(OWN, "save-t", n, booking("m", "s2"), new VersionMarks(S1, S1, false)));
		world.claim(S1, ownWinsSeat ? nOnS1 : edited);
		world.lose(S1, ownWinsSeat ? edited : nOnS1);

		world.resolve(S1, ownWinsSeat ? OTHER : OWN);

		assertEquals(List.of(S1), world.carriers("n"));
		assertEquals(List.of(S2), world.carriers("m"));
		assertEquals("CARD", world.head(S2).payload().at("/payments/0/method").asText());
		assertEquals(List.of(), world.notes);
	}

	// Tausch und Kette aus einem Speichervorgang (KARV-140, Spec Abschnitt 8) -->

	/**
	 * „Muss gelten“ im Kleinen: Die Buchung lebt genau einmal. Auf einem Sitz nennt ihr Inhalt diesen Sitz; ohne Sitz steht
	 * sie in ihrer Einheit „ohne Platz“ ({@code _<id>}).
	 *
	 * @return die Einheit, die sie trägt
	 */
	private static UnitKey assertLivesOnce(World world, String bookingId) {
		List<UnitKey> carriers = world.carriers(bookingId);
		assertEquals(1, carriers.size(), bookingId + " lebt genau einmal: " + carriers);
		UnitKey carrier = carriers.get(0);
		ObjectNode payload = world.head(carrier).payload();
		if (carrier.isUnassigned()) {
			assertEquals(UnitKey.unassignedBooking(EVENT, PRESENTATION, bookingId), carrier);
			assertTrue(payload.path("unassigned").asBoolean(), bookingId + " ohne Platz");
		} else {
			assertEquals(carrier.bookingDir(), payload.path("seatId").asText(), bookingId + " nennt ihren Sitz");
			assertFalse(payload.path("unassigned").asBoolean(), bookingId + " hat einen Platz");
		}
		return carrier;
	}

	private static UnitKey unassignedUnit(String bookingId) {
		return UnitKey.unassignedBooking(EVENT, PRESENTATION, bookingId);
	}

	/** Die Welt hat genau einen Vermerk: von dieser Art und an diesen Rechner; bei FIELDS nennt er nur die Gruppe „Platz“. */
	private static ConflictNote assertOnlyNote(World world, Kind kind, String affected) {
		assertEquals(1, world.notes.size(), world.notes.toString());
		ConflictNote note = world.notes.get(0);
		assertEquals(kind, note.kind(), note.toString());
		assertEquals(affected, note.affected(), note.toString());
		if (kind == Kind.FIELDS) {
			assertEquals(List.of("place"), note.fields().stream().map(ConflictNote.FieldConflict::group).toList());
		}
		return note;
	}

	/**
	 * Tausch gegen Storno: B tauscht m (s1) und n (s2); A storniert m auf s1. Das Storno gilt für beide Gewinner, B bekommt
	 * den Vermerk „Gelöscht“ mit s2 als Ort zum Wiederherstellen, und n lebt genau einmal.
	 * <p>
	 * Festgehaltener Stand, der offen bleiben darf: Gewinnt A s1, steht n „ohne Platz“, obwohl s1 und s2 frei sind, und
	 * dafür gibt es keinen eigenen Vermerk (eine Version trägt nur einen).
	 */
	@ParameterizedTest(name = "B gewinnt s1: {0}")
	@ValueSource(booleans = { false, true })
	void swapAgainstCancellationKeepsTheOtherBookingOnce(boolean ownWinsSeat) {
		World world = new World();
		Version m = version(THIRD, "save-0", booking("m", "s1"));
		Version n = version(THIRD, "save-0", booking("n", "s2"));
		world.claim(S1, m);
		world.claim(S2, n);
		Version nOnS1 = child(OWN, "save-t", m, booking("n", "s1"), new VersionMarks(S2, S2, false));
		Version cancelled = child(OTHER, "save-c", m, null);
		world.claim(S2, child(OWN, "save-t", n, booking("m", "s2"), new VersionMarks(S1, S1, false)));
		world.claim(S1, ownWinsSeat ? nOnS1 : cancelled);
		world.lose(S1, ownWinsSeat ? cancelled : nOnS1);

		world.resolve(S1, ownWinsSeat ? OTHER : OWN);

		assertTrue(world.settled());
		assertEquals(List.of(), world.carriers("m"), "das Storno gilt");
		assertEquals(ownWinsSeat ? S1 : unassignedUnit("n"), assertLivesOnce(world, "n"));
		assertNull(idOf(world.head(S2)), "s2 ist geräumt");
		assertEquals(S2, assertOnlyNote(world, Kind.DELETE_WINS, OWN).moved());
	}

	/**
	 * Tausch gegen weiteren Umzug: B tauscht m (s1) und n (s2); A setzt m von s1 auf den freien s3. m lebt genau einmal, am
	 * Ziel des Gewinners von s1 (A: s3, B: s2); der Verlierer bekommt den Vermerk „Platz“. n lebt genau einmal.
	 * <p>
	 * Festgehaltener Stand, der offen bleiben darf: Gewinnt A s1, steht n „ohne Platz“, obwohl s1 und s2 frei sind, und
	 * dafür gibt es keinen eigenen Vermerk.
	 */
	@ParameterizedTest(name = "B gewinnt s1: {0}")
	@ValueSource(booleans = { false, true })
	void swapAgainstFurtherMoveKeepsBothBookingsOnce(boolean ownWinsSeat) {
		World world = new World();
		Version m = version(THIRD, "save-0", booking("m", "s1"));
		Version n = version(THIRD, "save-0", booking("n", "s2"));
		world.claim(S1, m);
		world.claim(S2, n);
		Version nOnS1 = child(OWN, "save-t", m, booking("n", "s1"), new VersionMarks(S2, S2, false));
		Version movedAway = child(OTHER, "save-v", m, null, VersionMarks.NONE.withMovedTo(S3));
		world.claim(S2, child(OWN, "save-t", n, booking("m", "s2"), new VersionMarks(S1, S1, false)));
		world.claim(S3, version(OTHER, "save-v", booking("m", "s3"), VersionMarks.NONE.withMovedFrom(S1)));
		world.claim(S1, ownWinsSeat ? nOnS1 : movedAway);
		world.lose(S1, ownWinsSeat ? movedAway : nOnS1);

		world.resolve(S1, ownWinsSeat ? OTHER : OWN);

		assertTrue(world.settled());
		assertEquals(ownWinsSeat ? S2 : S3, assertLivesOnce(world, "m"));
		assertEquals(ownWinsSeat ? S1 : unassignedUnit("n"), assertLivesOnce(world, "n"));
		assertOnlyNote(world, Kind.FIELDS, ownWinsSeat ? OTHER : OWN);
	}

	/**
	 * Kette gegen Feldänderung: B setzt m von s1 auf s2 und n von s2 auf den freien s3; A ändert n auf s2, dem mittleren
	 * Glied. Für beide Gewinner gilt die Kette, A's Änderung folgt n nach s3, und es gibt keinen Vermerk.
	 */
	@ParameterizedTest(name = "B gewinnt s2: {0}")
	@ValueSource(booleans = { false, true })
	void chainAgainstEditKeepsEveryBookingOnce(boolean ownWinsSeat) {
		World world = new World();
		Version m = version(THIRD, "save-0", booking("m", "s1"));
		Version n = version(THIRD, "save-0", booking("n", "s2"));
		world.claim(S1, m);
		world.claim(S2, n);
		Version mOnS2 = child(OWN, "save-k", n, booking("m", "s2"), new VersionMarks(S3, S1, false));
		Version edited = child(OTHER, "save-e", n, booking("n", "s2", b -> TestPayments.pay(b, PaymentStatus.CARD)));
		world.claim(S1, child(OWN, "save-k", m, null, VersionMarks.NONE.withMovedTo(S2)));
		world.claim(S3, version(OWN, "save-k", booking("n", "s3"), VersionMarks.NONE.withMovedFrom(S2)));
		world.claim(S2, ownWinsSeat ? mOnS2 : edited);
		world.lose(S2, ownWinsSeat ? edited : mOnS2);

		world.resolve(S2, ownWinsSeat ? OTHER : OWN);

		assertTrue(world.settled());
		assertEquals(S2, assertLivesOnce(world, "m"));
		assertEquals(S3, assertLivesOnce(world, "n"));
		assertEquals("CARD", world.head(S3).payload().at("/payments/0/method").asText(), "A's Änderung bleibt");
		assertNull(idOf(world.head(S1)), "s1 ist geräumt");
		assertEquals(List.of(), world.notes);
	}

	/**
	 * Überlappende Täusche: B tauscht m (s1) und n (s2), A tauscht n (s2) und o (s3). Strittig ist nur s2; n steht davor
	 * bei B auf s1 und bei A auf s3. Der Tausch des Gewinners von s2 gilt ganz, und jede der drei Buchungen lebt genau
	 * einmal: Die Buchung, die der Verlierer nach s2 gesetzt hat, steht „ohne Platz“, und der Verlierer bekommt den Vermerk
	 * „Platz“ zu n.
	 * <p>
	 * Festgehaltener Stand, der offen bleiben darf: Der Sitz, von dem die geparkte Buchung kam (s1 oder s3), ist frei, und
	 * das Parken hat keinen eigenen Vermerk.
	 */
	@ParameterizedTest(name = "B gewinnt s2: {0}")
	@ValueSource(booleans = { false, true })
	void overlappingSwapsKeepEveryBookingOnce(boolean ownWinsSeat) {
		World world = new World();
		Version m = version(THIRD, "save-0", booking("m", "s1"));
		Version n = version(THIRD, "save-0", booking("n", "s2"));
		Version o = version(THIRD, "save-0", booking("o", "s3"));
		world.claim(S1, m);
		world.claim(S2, n);
		world.claim(S3, o);
		Version mOnS2 = child(OWN, "save-t", n, booking("m", "s2"), new VersionMarks(S1, S1, false));
		Version oOnS2 = child(OTHER, "save-u", n, booking("o", "s2"), new VersionMarks(S3, S3, false));
		world.claim(S1, child(OWN, "save-t", m, booking("n", "s1"), new VersionMarks(S2, S2, false)));
		world.claim(S3, child(OTHER, "save-u", o, booking("n", "s3"), new VersionMarks(S2, S2, false)));
		world.claim(S2, ownWinsSeat ? mOnS2 : oOnS2);
		world.lose(S2, ownWinsSeat ? oOnS2 : mOnS2);

		world.resolve(S2, ownWinsSeat ? OTHER : OWN);

		assertTrue(world.settled());
		assertEquals(ownWinsSeat ? S2 : unassignedUnit("m"), assertLivesOnce(world, "m"));
		assertEquals(ownWinsSeat ? S1 : S3, assertLivesOnce(world, "n"));
		assertEquals(ownWinsSeat ? unassignedUnit("o") : S2, assertLivesOnce(world, "o"));
		assertNull(idOf(world.head(ownWinsSeat ? S3 : S1)), "der Sitz der geparkten Buchung ist frei");
		assertOnlyNote(world, Kind.FIELDS, ownWinsSeat ? OTHER : OWN);
	}

	/**
	 * Tausch gegen Storno und Neuverkauf des Zielsitzes: B tauscht m (s1) und n (s2); A storniert n und verkauft s2 an x,
	 * in einem Speichervorgang. Strittig ist s2, dort treffen m und x aufeinander. Das Storno von n gilt für beide
	 * Gewinner, auch auf s1, wohin B sie getauscht hat. Wer s2 gewinnt, behält den Sitz; die andere Buchung lebt genau
	 * einmal „ohne Platz“. B bekommt den Vermerk „Gelöscht“ mit s1 als Ort zum Wiederherstellen.
	 * <p>
	 * Festgehaltener Stand, der offen bleiben darf: Der Vermerk „Doppelverkauf“ zur geparkten Buchung fehlt für beide
	 * Gewinner (eine Version trägt nur einen), und sie steht „ohne Platz“, obwohl s1 frei ist.
	 */
	@ParameterizedTest(name = "B gewinnt s2: {0}")
	@ValueSource(booleans = { false, true })
	void swapAgainstCancelAndResellKeepsEveryBookingOnce(boolean ownWinsSeat) {
		World world = new World();
		Version m = version(THIRD, "save-0", booking("m", "s1"));
		Version n = version(THIRD, "save-0", booking("n", "s2"));
		world.claim(S1, m);
		world.claim(S2, n);
		Version mOnS2 = child(OWN, "save-t", n, booking("m", "s2"), new VersionMarks(S1, S1, false));
		Version resold = child(OTHER, "save-r", n, booking("x", "s2"));
		world.claim(S1, child(OWN, "save-t", m, booking("n", "s1"), new VersionMarks(S2, S2, false)));
		world.claim(S2, ownWinsSeat ? mOnS2 : resold);
		world.lose(S2, ownWinsSeat ? resold : mOnS2);

		world.resolve(S2, ownWinsSeat ? OTHER : OWN);

		assertTrue(world.settled());
		assertEquals(List.of(), world.carriers("n"), "das Storno gilt");
		assertEquals(ownWinsSeat ? S2 : unassignedUnit("m"), assertLivesOnce(world, "m"));
		assertEquals(ownWinsSeat ? unassignedUnit("x") : S2, assertLivesOnce(world, "x"));
		assertNull(idOf(world.head(S1)), "s1 ist frei");
		assertEquals(S1, assertOnlyNote(world, Kind.DELETE_WINS, OWN).moved());
	}

	// <-- Tausch und Kette aus einem Speichervorgang

	/**
	 * Beide setzen y von s9 auf s1 und ziehen m an verschiedene Ziele (A nach s2, B nach s3): s1 ist inhaltlich gleich,
	 * trotzdem lebt m danach einmal, am Ziel des Gewinners von s1 (E7 vor der Regel "Gleich").
	 */
	@ParameterizedTest(name = "B gewinnt s1: {0}")
	@ValueSource(booleans = { false, true })
	void differentTargetsWithEqualNewContentLeaveOneCarrier(boolean ownWinsSeat) {
		World world = new World();
		UnitKey s9 = seat("s9");
		Version y = version(THIRD, "save-0", booking("y", "s9"));
		Version m = version(THIRD, "save-0", booking("m", "s1"));
		world.claim(s9, y);
		world.claim(S1, m);
		Version theirsAtS1 = child(OTHER, "save-a", m, booking("y", "s1"), new VersionMarks(S2, s9, false));
		Version mineAtS1 = child(OWN, "save-b", m, booking("y", "s1"), new VersionMarks(S3, s9, false));
		world.claim(s9, child(OTHER, "save-a", y, null, VersionMarks.NONE.withMovedTo(S1)));
		world.lose(s9, child(OWN, "save-b", y, null, VersionMarks.NONE.withMovedTo(S1)));
		world.claim(S2, version(OTHER, "save-a", booking("m", "s2"), VersionMarks.NONE.withMovedFrom(S1)));
		world.claim(S3, version(OWN, "save-b", booking("m", "s3"), VersionMarks.NONE.withMovedFrom(S1)));
		world.claim(S1, ownWinsSeat ? mineAtS1 : theirsAtS1);
		world.lose(S1, ownWinsSeat ? theirsAtS1 : mineAtS1);

		world.resolve(S1, ownWinsSeat ? OTHER : OWN);
		world.resolve(s9, OWN);

		assertEquals(List.of(ownWinsSeat ? S3 : S2), world.carriers("m"));
		assertEquals(List.of(S1), world.carriers("y"));
		String loser = ownWinsSeat ? OTHER : OWN;
		assertEquals(1, world.notesFor(loser).size(), world.notes.toString());
		assertEquals(List.of(), world.notesFor(ownWinsSeat ? OWN : OTHER));
	}

	/** Eine zweite Auflösung mit derselben Strecke findet ihr Ergebnis vor und schreibt nichts noch einmal. */
	@Test
	void repeatedResolutionWritesNothingTwice() {
		World world = assignmentAgainst(ForeignAction.EDIT, 1, Course.SPLIT_SEAT_BEFORE_FOREIGN_MERGE);
		Version mine = world.folders.get(S1).stream().filter(v -> OWN.equals(v.machine()) && !v.marks().resolution())
				.findFirst().orElseThrow();

		Resolution again = POLICY.resolve(world.input(S1, OWN, List.of(mine)));

		assertEquals(List.of(), again.extra());
	}

	private static void assertInvariants(World world, ForeignAction action) {
		assertInvariants(world, action, Source.UNASSIGNED);
	}

	/**
	 * R35 mit KARV-93: wie oben; dazu bleibt A's Änderung immer (E9: m bleibt an der Quelle, B's Umzug ist gescheitert), und
	 * B weicht bei einer Änderung von A auf einem Sitz mit dem Vermerk "Platz" statt dem Doppelverkauf.
	 */
	private static void assertInvariants(World world, ForeignAction action, Source source) {
		List<UnitKey> carriers = world.carriers("m");
		assertTrue(carriers.size() <= 1, "1: m lebt höchstens einmal: " + carriers);
		assertEquals(action == ForeignAction.CANCEL ? 0 : 1, carriers.size(),
				"2: m lebt genau dann nirgends, wenn A storniert hat: " + carriers);
		boolean theirChangeYields = false;
		switch (action) {
		case MOVE_TO_S4 -> assertEquals(List.of(seat("s4")), carriers, "3: A's Umzug gilt");
		case MOVE_TO_S4_THEN_S5 -> assertEquals(List.of(seat("s5")), carriers, "3: A's Umzug gilt");
		case EDIT -> {
			assertEquals(List.of(source.unit()), carriers, "3: m bleibt an der Quelle");
			assertEquals("CARD", world.head(carriers.get(0)).payload().at("/payments/0/method").asText(),
					"3: A's Änderung bleibt");
		}
		case CANCEL -> {
		}
		}
		if (action != ForeignAction.CANCEL) {
			assertEquals("neu@example.org", world.head(carriers.get(0)).payload().path("email").asText(),
					"R34 (1): B's E-Mail erreicht den Träger");
		}
		List<ConflictNote> mine = world.notesFor(OWN);
		assertEquals(1, mine.size(), "4: B weicht mit genau einem Vermerk: " + mine);
		Kind expected = switch (action) {
		case EDIT -> source == Source.UNASSIGNED ? Kind.DOUBLE_SALE : Kind.FIELDS;
		case CANCEL -> Kind.DELETE_WINS;
		case MOVE_TO_S4, MOVE_TO_S4_THEN_S5 -> Kind.FIELDS;
		};
		assertEquals(expected, mine.get(0).kind(), "4: Art von B's Vermerk");
		if (expected == Kind.FIELDS) {
			assertEquals(List.of("place"), mine.get(0).fields().stream().map(ConflictNote.FieldConflict::group).toList());
		}
		List<ConflictNote> theirs = world.notesFor(OTHER);
		assertEquals(theirChangeYields ? 1 : 0, theirs.size(),
				"3/4: A hat genau dann einen Vermerk, wenn seine Änderung weicht: " + theirs);
		if (theirChangeYields) {
			assertEquals(Kind.DELETE_WINS, theirs.get(0).kind());
		}
		assertEquals("t", idOf(world.head(S1)), "5: s1 trägt t");
	}

	@Test
	void bothReplacedWithDifferentBookingsIsADoubleSale() {
		// keine Seite trägt mehr x: zwei neue Verkäufe auf demselben Sitz
		Version base = version(THIRD, booking("x", "s1"));
		Version mine = version(OWN, booking("m", "s1"));
		Version theirs = version(OTHER, booking("t", "s1"));

		Resolution resolution = POLICY.resolve(input(S1, base, mine, theirs, theirs));

		assertEquals(written(theirs.payload()), resolution.payload());
		assertEquals(Kind.DOUBLE_SALE, resolution.note().kind());
		assertEquals(UnitKey.unassignedBooking(EVENT, PRESENTATION, "m"), resolution.extra().get(0).unit());
	}

	@Test
	void doubleSaleWithAnAliveUnassignedCopyCreatesNoSecondUnit() {
		// die Buchung m lebt schon ohne Platz: keine zweite lebende Einheit mit derselben Buchungs-ID
		UnitKey moved = UnitKey.unassignedBooking(EVENT, PRESENTATION, "m");
		Version alive = version(OTHER, booking("m", null, b -> {
			b.setRowLabel("");
			b.setTableNumber(0);
			b.setSeatNumber(0);
			b.setUnassigned(true);
		}));
		Version mine = version(OWN, booking("m", "s1"));
		Version theirs = version(OTHER, booking("t", "s1"));

		Resolution resolution = POLICY.resolve(input(S1, null, mine, theirs, siblings(Map.entry(moved, alive)), theirs));

		assertEquals(written(theirs.payload()), resolution.payload());
		assertTrue(resolution.extra().isEmpty());
		assertEquals(Kind.DOUBLE_SALE, resolution.note().kind());
		assertEquals(moved, resolution.note().moved());
		assertEquals(mine.id(), resolution.note().dropped());
	}

	@Test
	void unchangedMineTakesTheirsWithoutMovingIt() {
		Version base = version(THIRD, booking("x", "s1"));
		Version mine = version(OWN, booking("x", "s1"));
		Version theirs = version(OTHER, booking("y", "s1"));

		Resolution resolution = POLICY.resolve(input(S1, base, mine, theirs, theirs));

		assertEquals(written(theirs.payload()), resolution.payload());
		assertNull(resolution.note());
		assertTrue(resolution.extra().isEmpty());
	}

	@Test
	void unreadableTheirsIsTreatedAsDoubleSale() {
		Version mine = version(OWN, booking("m", "s1"));
		// Deren lässt sich nicht lesen: Der Zahlstatus ist keiner; die ID ist sogar dieselbe
		ObjectNode broken = booking("m", "s1");
		broken.put("paymentStatus", "KAPUTT");
		Version theirs = version(OTHER, broken);

		Resolution resolution = POLICY.resolve(input(S1, null, mine, theirs, theirs));

		assertFalse(resolution.deleted());
		// "Deren" in der Normalform (KARV-199), weiter gesperrt: Die Auflösung wartet, statt den Zahlstatus zu verlieren
		assertEquals(written(BookingPayments.normalized(theirs.payload())), resolution.payload());
		assertEquals("KAPUTT", resolution.payload().get("paymentStatus").asText());
		assertTrue(ContentRules.GATE.isNewer(S1, resolution.payload()));
		assertEquals(UnitKey.unassignedBooking(EVENT, PRESENTATION, "m"), resolution.extra().get(0).unit());
		assertEquals(Kind.DOUBLE_SALE, resolution.note().kind());
		assertEquals(OWN, resolution.note().affected());
		assertEquals(party(theirs), resolution.note().other());

		// gesperrt (kein Inhalt): ebenso
		Version locked = version(OTHER, null);
		Resolution lockedResolution = POLICY.resolve(input(S1, null, mine, locked, locked));
		assertEquals(Kind.DOUBLE_SALE, lockedResolution.note().kind());
		assertEquals(1, lockedResolution.extra().size());
		assertNull(lockedResolution.payload());
	}

	@Test
	void unreadableTheirsOnAnUnassignedUnitIsUnmerged() {
		// Eine Buchung ohne Platz kann nicht weiter ausweichen: Deren bleibt, der Vermerk sagt es diesem Rechner
		UnitKey unit = UnitKey.unassignedBooking(EVENT, PRESENTATION, "m");
		Version mine = version(OWN, booking("m", null, b -> b.setUnassigned(true)));
		ObjectNode broken = booking("m", null, b -> b.setUnassigned(true));
		broken.put("tableNumber", "keine Zahl");
		Version theirs = version(OTHER, broken);

		Resolution resolution = POLICY.resolve(input(unit, null, mine, theirs, theirs));

		assertEquals(written(theirs.payload()), resolution.payload());
		assertTrue(resolution.extra().isEmpty());
		assertEquals(Kind.UNMERGED, resolution.note().kind());
		assertEquals(OWN, resolution.note().affected());
		assertEquals(mine.id(), resolution.note().dropped());
	}

	@Test
	void unreadableMineIsUnmerged() {
		Version base = version(THIRD, booking("x", "s1"));
		ObjectNode broken = booking("x", "s1");
		broken.put("seatNumber", "keine Zahl");
		Version mine = version(OWN, broken);
		Version theirs = version(OTHER, booking("x", "s1", b -> b.setComment("neu")));

		Resolution resolution = POLICY.resolve(input(S1, base, mine, theirs, theirs));

		assertEquals(written(theirs.payload()), resolution.payload());
		assertTrue(resolution.extra().isEmpty());
		assertEquals(Kind.UNMERGED, resolution.note().kind());
		assertEquals(OWN, resolution.note().affected());
	}

	@Test
	void doubleSaleSurvivesBookingSyncInAnyOrder() throws IOException {
		Hall hall = new Hall();
		SeatingPlan plan = hall.addSeatingPlan();
		TableRow row = plan.addRow();
		row.setLabel("A");
		plan.fillRow(row, 1, 2);
		Table table = plan.getTables().get(0);
		Seat seat = table.getSeats().get(0);
		UnitKey unit = seat(seat.getId());
		Version mine = version(OWN, booking("m", seat.getId(), b -> b.takeSnapshot(table, seat)));
		Version theirs = version(OTHER, booking("t", seat.getId(), b -> {
			b.takeSnapshot(table, seat);
			b.setLastName("Schulz");
		}));

		Resolution resolution = POLICY.resolve(input(unit, null, mine, theirs, theirs));

		for (boolean winnerFirst : new boolean[] { true, false }) {
			Booking winner = MAPPER.treeToValue(resolution.payload(), Booking.class);
			Booking loser = MAPPER.treeToValue(resolution.extra().get(0).payload(), Booking.class);
			Presentation presentation = new Presentation();
			presentation.setSeatingPlanId(plan.getId());
			presentation.setBookings(new ArrayList<>(winnerFirst ? List.of(winner, loser) : List.of(loser, winner)));

			Syncs.sync(presentation, plan);

			assertEquals(seat.getId(), winner.getSeatId(), "Reihenfolge Gewinner zuerst: " + winnerFirst);
			assertFalse(winner.isUnassigned());
			assertTrue(loser.isUnassigned());
			assertNull(loser.getSeatId());

			// der Gewinner wird storniert: Der Verlierer rückt nicht still auf den frei gewordenen Sitz
			winner.clearCustomerData();
			Syncs.sync(presentation, plan);

			assertTrue(loser.isUnassigned(), "Reihenfolge Gewinner zuerst: " + winnerFirst);
			assertNull(loser.getSeatId());
			assertEquals("Muster", loser.getLastName());
			assertTrue(presentation.getBookings().contains(loser));
		}
	}

	// <-- Regel 3

	// Regel 2: Löschen gewinnt -->

	@Test
	void deletionAgainstEditBothDirections() {
		Version base = version(THIRD, booking("x", "s1"));

		// Deren hat storniert, Meine geändert
		Version mine = version(OWN, booking("x", "s1", b -> b.setComment("Abholung Freitag")));
		Version theirDeletion = deletion(OTHER);
		Resolution lost = POLICY.resolve(input(S1, base, mine, theirDeletion, theirDeletion));

		assertTrue(lost.deleted());
		assertTrue(lost.extra().isEmpty());
		assertEquals(Kind.DELETE_WINS, lost.note().kind());
		assertEquals(OWN, lost.note().affected());
		assertEquals(party(theirDeletion), lost.note().other());
		assertEquals(mine.id(), lost.note().dropped());

		// Meine hat storniert, Deren dieselbe Buchung geändert
		Version myDeletion = deletion(OWN);
		Version theirEdit = version(OTHER, booking("x", "s1", b -> TestPayments.pay(b, PaymentStatus.CASH)));
		Resolution won = POLICY.resolve(input(S1, base, myDeletion, theirEdit, theirEdit));

		assertTrue(won.deleted());
		assertTrue(won.extra().isEmpty());
		assertEquals(Kind.DELETE_WINS, won.note().kind());
		assertEquals(OTHER, won.note().affected());
		assertEquals(party(myDeletion), won.note().other());
		assertEquals(theirEdit.id(), won.note().dropped());
	}

	@Test
	void newSaleOnASeatTheirsCancelledWins() {
		// Deren storniert x; Meine verkauft auf dem Sitz eine andere Buchung y: Die Stornierung trifft y nicht
		Version base = version(THIRD, booking("x", "s1"));
		Version theirDeletion = deletion(OTHER);
		Version mine = version(OWN, booking("y", "s1", b -> b.setLastName("Neu")));

		Resolution resolution = POLICY.resolve(input(S1, base, mine, theirDeletion, theirDeletion));

		assertFalse(resolution.deleted());
		assertEquals(written(mine.payload()), resolution.payload());
		assertNull(resolution.note());
		assertTrue(resolution.extra().isEmpty());
	}

	@Test
	void newSaleWithoutBaseAgainstACancelledSaleWins() {
		// zwei Erstverkäufe auf einem freien Sitz; Deren hat seinen Verkauf t inzwischen storniert
		Version sold = version(OTHER, booking("t", "s1"));
		Version theirDeletion = deletion(OTHER);
		Version mine = version(OWN, booking("m", "s1"));

		Resolution resolution = POLICY.resolve(input(S1, null, mine, theirDeletion, sold, theirDeletion));

		assertFalse(resolution.deleted());
		assertEquals(written(mine.payload()), resolution.payload());
		assertNull(resolution.note());
		assertTrue(resolution.extra().isEmpty());
	}

	@Test
	void firstVersionOfTheCancelledBookingIsAnEditThatLosesToTheCancellation() {
		// KARV-118: Meine kennt x nur abgeleitet (ohne Version) und ändert es; Deren hat x angelegt und dann storniert
		Version sold = version(THIRD, booking("x", "s1"));
		Version theirDeletion = deletion(OTHER);
		Version mine = version(OWN, booking("x", "s1", b -> b.setFirstName("Hans")));

		Resolution resolution = POLICY.resolve(input(S1, null, mine, theirDeletion, sold, theirDeletion));

		assertTrue(resolution.deleted());
		assertTrue(resolution.extra().isEmpty());
		ConflictNote note = resolution.note();
		assertEquals(Kind.DELETE_WINS, note.kind());
		assertEquals(OWN, note.affected());
		assertEquals(party(theirDeletion), note.other());
		assertEquals(mine.id(), note.dropped());
	}

	@Test
	void unreadableFirstVersionOfTheCancelledBookingIsUnmerged() {
		Version sold = version(THIRD, booking("x", "s1"));
		Version theirDeletion = deletion(OTHER);
		ObjectNode broken = booking("x", "s1");
		broken.put("seatNumber", "keine Zahl");
		Version mine = version(OWN, broken);

		Resolution resolution = POLICY.resolve(input(S1, null, mine, theirDeletion, sold, theirDeletion));

		assertTrue(resolution.deleted());
		assertEquals(Kind.UNMERGED, resolution.note().kind());
		assertEquals(mine.id(), resolution.note().dropped());
	}

	@Test
	void twoFirstVersionsOfTheSameBookingDoNotDropTheirChangeSilently() {
		// beide setzen x nach einem Hallenwechsel auf denselben neuen Sitz (H3); nur Deren hat dabei den Kommentar geändert
		Version theirs = version(OTHER, booking("x", "s1", b -> b.setComment("Fenster")));
		Version mine = version(OWN, booking("x", "s1"));

		Resolution resolution = POLICY.resolve(input(S1, null, mine, theirs, theirs));

		assertFalse(resolution.deleted());
		assertEquals("Fenster", resolution.payload().get("comment").asText(), "Deren's Änderung bleibt");
	}

	@Test
	void unreadableNewSaleOnACancelledSeatIsUnmerged() {
		Version base = version(THIRD, booking("x", "s1"));
		Version theirDeletion = deletion(OTHER);
		ObjectNode broken = booking("y", "s1");
		broken.put("seatNumber", "keine Zahl");
		Version mine = version(OWN, broken);

		Resolution resolution = POLICY.resolve(input(S1, base, mine, theirDeletion, theirDeletion));

		assertTrue(resolution.deleted());
		assertTrue(resolution.extra().isEmpty());
		assertEquals(Kind.UNMERGED, resolution.note().kind());
		assertEquals(OWN, resolution.note().affected());
		assertEquals(mine.id(), resolution.note().dropped());
	}

	@Test
	void cancellationAgainstAnotherBookingKeepsIt() {
		// Meine storniert x; auf dem Sitz steht inzwischen die Buchung y: Die Stornierung trifft y nicht
		Version base = version(THIRD, booking("x", "s1"));
		Version cancelled = deletion(OTHER);
		Version resold = version(OTHER, booking("y", "s1"));
		Version myDeletion = deletion(OWN);

		Resolution resolution = POLICY.resolve(input(S1, base, myDeletion, resold, cancelled, resold));

		assertFalse(resolution.deleted());
		assertEquals(written(resold.payload()), resolution.payload());
		assertNull(resolution.note());
		assertTrue(resolution.extra().isEmpty());
	}

	// <-- Regel 2

	// Regel 0: beide gelöscht -->

	@Test
	void bothCancelledIsSilent() {
		Version base = version(THIRD, booking("x", "s1"));
		Version myDeletion = deletion(OWN, "save-mine");
		Version theirDeletion = deletion(OTHER, "save-theirs");
		// x lebt noch auf s4, aber aus einem anderen Speichervorgang: keine Verschiebung dieser Löschungen
		Version elsewhere = version(THIRD, "save-older", booking("x", "s4"));
		Version unrelated = version(OTHER, "save-theirs", booking("z", "s3"));
		Map<UnitKey, Sibling> siblings = siblings(Map.entry(seat("s4"), elsewhere), Map.entry(S3, unrelated));

		Resolution resolution = POLICY.resolve(input(S1, base, myDeletion, theirDeletion, siblings, theirDeletion));

		assertTrue(resolution.deleted());
		assertNull(resolution.note());
		assertTrue(resolution.extra().isEmpty());
	}

	// <-- Regel 0

	// Regel 4: gleiche Buchung -->

	@Test
	void sameBookingMergesByGroup() {
		Version base = version(THIRD, booking("x", "s1"));
		Version mine = version(OWN, booking("x", "s1", b -> TestPayments.pay(b, PaymentStatus.CASH)));
		Version theirs = version(OTHER, booking("x", "s1", b -> b.setComment("Rollstuhl mitbringen")));

		Resolution resolution = POLICY.resolve(input(S1, base, mine, theirs, theirs));

		assertFalse(resolution.deleted());
		assertEquals(written(booking("x", "s1", b -> {
			TestPayments.pay(b, PaymentStatus.CASH);
			b.setComment("Rollstuhl mitbringen");
		})), resolution.payload());
		assertNull(resolution.note());
		assertTrue(resolution.extra().isEmpty());
	}

	@Test
	void sameBookingConflictingCustomerReportsCustomerGroup() {
		Version base = version(THIRD, booking("x", "s1"));
		Version mine = version(OWN, booking("x", "s1", b -> b.setLastName("Meier")));
		Version theirs = version(OTHER, booking("x", "s1", b -> b.setLastName("Schulz")));

		Resolution resolution = POLICY.resolve(input(S1, base, mine, theirs, theirs));

		assertEquals(written(theirs.payload()), resolution.payload());
		assertTrue(resolution.extra().isEmpty());
		ConflictNote note = resolution.note();
		assertEquals(Kind.FIELDS, note.kind());
		assertEquals(OWN, note.affected());
		assertEquals(party(theirs), note.other());
		assertEquals(mine.id(), note.dropped());
		assertEquals(1, note.fields().size());
		assertEquals("customer", note.fields().get(0).group());
		assertEquals("Meier", note.fields().get(0).mine().get("lastName").asText());
		assertEquals("Schulz", note.fields().get(0).theirs().get("lastName").asText());
	}

	// <-- Regel 4

	// Zahlung und Preis -->

	/** Bar bezahlt mit dem Betrag {@code paidAmount}. */
	private static Consumer<Booking> paid(int paidAmount) {
		// feste Kennung: unabhängig gebaute Buchungen müssen gleich sein
		return b -> TestPayments.pay(b, Payment.V1_ID, PaymentStatus.CASH, paidAmount, null);
	}

	private static Consumer<Booking> price(Integer cents) {
		return b -> b.setPrice(cents);
	}

	private static Consumer<Booking> both(Consumer<Booking> first, Consumer<Booking> second) {
		return first.andThen(second);
	}

	/** Der Vermerk FIELDS an diesen Rechner mit genau der Gruppe "Preis", meins gegen deren. */
	private static void assertPriceNote(Resolution resolution, Version mine, Integer myPrice, Integer theirPrice) {
		ConflictNote note = resolution.note();
		assertEquals(Kind.FIELDS, note.kind());
		assertEquals(OWN, note.affected());
		assertEquals(mine.id(), note.dropped());
		assertEquals(1, note.fields().size(), note.fields().toString());
		assertEquals("price", note.fields().get(0).group());
		assertEquals(myPrice, priceIn(note.fields().get(0).mine()));
		assertEquals(theirPrice, priceIn(note.fields().get(0).theirs()));
	}

	private static Integer priceIn(ObjectNode slice) {
		return slice.hasNonNull("price") ? slice.get("price").asInt() : null;
	}

	/** Zahlung und Preis sind getrennte Gruppen: Auch ein abweichender Betrag ist kein Konflikt, er zählt als Rest. */
	@ParameterizedTest(name = "neuer Preis: {0}")
	@NullSource
	@ValueSource(ints = { 1500, 2000, 2500 })
	void priceAndPaymentChangedSeparatelyNoConflict(Integer newPrice) {
		Version base = version(THIRD, booking("x", "s1", price(1000)));
		ObjectNode paid = booking("x", "s1", both(price(1000), paid(2000)));
		ObjectNode priced = booking("x", "s1", price(newPrice));
		ObjectNode expected = written(booking("x", "s1", both(price(newPrice), paid(2000))));

		for (boolean minePays : new boolean[] { true, false }) {
			Version mine = version(OWN, minePays ? paid : priced);
			Version theirs = version(OTHER, minePays ? priced : paid);

			Resolution resolution = POLICY.resolve(input(S1, base, mine, theirs, theirs));

			assertEquals(expected, resolution.payload());
			assertNull(resolution.note());
		}
	}

	/** Haben beide den Preis geändert, ist nur er strittig; die eigene Zahlung bleibt, die Gegenseite ist, wer ihn setzte. */
	@Test
	void differentPricesConflictAndKeepMyPayment() {
		Version base = version(THIRD, booking("x", "s1", price(2000)));
		Version mine = version(OWN, booking("x", "s1", both(price(3000), paid(3000))));
		Version priced = version(OTHER, booking("x", "s1", price(2500)));
		Version theirs = version(THIRD, booking("x", "s1", both(price(2500), b -> b.setComment("Fenster"))));

		Resolution resolution = POLICY.resolve(input(S1, base, mine, theirs, priced, theirs));

		assertEquals(written(booking("x", "s1", both(both(price(2500), paid(3000)), b -> b.setComment("Fenster")))),
				resolution.payload());
		assertPriceNote(resolution, mine, 3000, 2500);
		assertEquals(party(priced), resolution.note().other());
	}

	@Test
	void paymentMethodChangeAgainstPriceChangeKeepsMyPrice() {
		// schon bezahlt: Meine ändert den Preis (die Abweichung meldet SEA-020), Deren nur die Zahlart
		Version base = version(THIRD, booking("x", "s1", both(price(2000), paid(2000))));
		Version mine = version(OWN, booking("x", "s1", both(price(2500), paid(2000))));
		Version theirs = version(OTHER, booking("x", "s1", both(price(2000), both(paid(2000), b -> TestPayments.pay(b, PaymentStatus.CARD)))));

		Resolution resolution = POLICY.resolve(input(S1, base, mine, theirs, theirs));

		assertEquals(
				written(booking("x", "s1", both(price(2500), both(paid(2000), b -> TestPayments.pay(b, PaymentStatus.CARD))))),
				resolution.payload());
		assertNull(resolution.note());
	}

	@Test
	void unknownPaymentStatusIsUnmergedWithoutFailing() {
		Version base = version(THIRD, booking("x", "s1", price(2000)));
		ObjectNode voucher = booking("x", "s1", both(price(2000), paid(2000)));
		// im alten Format ohne Liste: Der unbekannte Zahlstatus wird zur Zahlart einer Zahlung, und die ist unlesbar
		voucher.remove("payments");
		voucher.put("paymentStatus", "VOUCHER");
		Version mine = version(OWN, voucher);
		Version theirs = version(OTHER, booking("x", "s1", price(2500)));

		Resolution resolution = POLICY.resolve(input(S1, base, mine, theirs, theirs));

		assertEquals(Kind.UNMERGED, resolution.note().kind());
		assertEquals(written(theirs.payload()), resolution.payload());
	}

	// <-- Zahlung und Preis

	// Mehrere Zahlungen je Buchung (KARV-199) -->

	private static Payment payment(String id, int amount, String date) {
		return new Payment(id, PaymentStatus.CASH, amount, date == null ? null : LocalDate.parse(date));
	}

	private static Consumer<Booking> payments(Payment... payments) {
		return b -> b.setPayments(List.of(payments));
	}

	private static final Payment V1 = payment("v1", 1000, "2026-12-01");
	private static final Payment MINE_ADDED = payment("m1", 500, "2026-12-14");
	private static final Payment THEIRS_ADDED = payment("a1", 700, "2026-12-15");
	private static final Payment EARLIER = payment("y1", 300, "2026-12-10");

	/** Dieselbe Buchung, wie v1.1 sie schrieb: höchstens eine Zahlung, in drei Feldern an der Buchung. */
	private static ObjectNode oldFormat(ObjectNode booking) {
		ObjectNode old = booking.deepCopy();
		JsonNode payment = old.path("payments").path(0);
		old.remove("payments");
		old.put("paymentStatus", payment.path("method").asText("NONE"));
		old.set("paidAmount", payment.get("amount"));
		old.set("paymentDate", payment.get("date"));
		return old;
	}

	private static List<String> paymentIds(ObjectNode payload) {
		List<String> ids = new ArrayList<>();
		payload.path("payments").forEach(payment -> ids.add(payment.get("id").asText()));
		return ids;
	}

	/** Zwei Rechner wandeln dieselbe alte Buchung um und tragen je eine Zahlung nach: drei Zahlungen, nicht vier. */
	@Test
	void twoMachinesConvertSameOldBookingAndAddOne() {
		Version base = version(THIRD, oldFormat(booking("x", "s1", payments(V1))));
		Version mine = version(OWN, written(booking("x", "s1", payments(V1, MINE_ADDED))));
		Version theirs = version(OTHER, written(booking("x", "s1", payments(V1, THEIRS_ADDED))));

		Resolution resolution = POLICY.resolve(input(S1, base, mine, theirs, theirs));

		assertEquals(written(booking("x", "s1", payments(V1, MINE_ADDED, THEIRS_ADDED))), resolution.payload());
		assertNull(resolution.note());
	}

	/** Die andere Kasse speicherte noch im Format von v1.1; es zählt nur, was sie wirklich geändert hat. */
	@Test
	void oneSideStillOldFormat() {
		Version base = version(THIRD, oldFormat(booking("x", "s1", payments(V1))));
		Version mine = version(OWN, written(booking("x", "s1", payments(V1, MINE_ADDED))));
		Version comment = version(OTHER,
				oldFormat(booking("x", "s1", both(payments(V1), b -> b.setComment("Fenster")))));

		Resolution onlyComment = POLICY.resolve(input(S1, base, mine, comment, comment));

		assertEquals(written(booking("x", "s1", both(payments(V1, MINE_ADDED), b -> b.setComment("Fenster")))),
				onlyComment.payload());
		assertNull(onlyComment.note());

		Payment corrected = payment("v1", 1200, "2026-12-01");
		Version amount = version(OTHER, oldFormat(booking("x", "s1", payments(corrected))));

		Resolution both = POLICY.resolve(input(S1, base, mine, amount, amount));

		assertEquals(written(booking("x", "s1", payments(corrected, MINE_ADDED))), both.payload());
		assertNull(both.note());
	}

	/** Beide Kassen kassierten noch mit v1.1: gleich ergibt eine Zahlung, verschieden einen Konflikt der Zahlung v1. */
	@Test
	void bothSidesOld() {
		Version base = version(THIRD, oldFormat(booking("x", "s1")));
		Version mine = version(OWN, oldFormat(booking("x", "s1", payments(V1))));
		Version same = version(OTHER, oldFormat(booking("x", "s1", both(payments(V1), b -> b.setComment("Fenster")))));

		Resolution equal = POLICY.resolve(input(S1, base, mine, same, same));

		assertEquals(written(booking("x", "s1", both(payments(V1), b -> b.setComment("Fenster")))), equal.payload());
		assertNull(equal.note());

		Payment theirPayment = payment("v1", 1200, "2026-12-02");
		Version theirs = version(OTHER, oldFormat(booking("x", "s1", payments(theirPayment))));

		Resolution different = POLICY.resolve(input(S1, base, mine, theirs, theirs));

		assertEquals(written(booking("x", "s1", payments(theirPayment))), different.payload());
		ConflictNote note = different.note();
		assertEquals(Kind.FIELDS, note.kind());
		assertEquals(OWN, note.affected());
		assertEquals(mine.id(), note.dropped());
		assertEquals(List.of("payment:v1"), note.fields().stream().map(ConflictNote.FieldConflict::group).toList());
		assertEquals(1000, note.fields().get(0).mine().at("/payments/0/amount").asInt());
		assertEquals(1200, note.fields().get(0).theirs().at("/payments/0/amount").asInt());
	}

	/** Zwei Buchungen auf einem Sitz, beide mit einer Zahlung v1: Jede behält ihre, sie werden nie gleichgesetzt. */
	@Test
	void doubleSaleOfTwoBookingsKeepsEachPayment() {
		Payment theirPayment = payment("v1", 1200, "2026-12-02");
		Version mine = version(OWN, oldFormat(booking("m", "s1", payments(V1))));
		Version theirs = version(OTHER, oldFormat(booking("t", "s1", payments(theirPayment))));

		Resolution resolution = POLICY.resolve(input(S1, null, mine, theirs, theirs));

		assertEquals(Kind.DOUBLE_SALE, resolution.note().kind());
		assertEquals(written(booking("t", "s1", payments(theirPayment))), resolution.payload());
		assertEquals(written(withoutPlace("m", payments(V1))), resolution.extra().get(0).payload());
	}

	/**
	 * Beide Kassen verkaufen denselben freien Sitz, also dieselbe Buchung, und kassieren: Strittig ist nur der Kunde, die
	 * Zahlungen bleiben beide, auch ohne gemeinsame Basis.
	 */
	@ParameterizedTest(name = "mit Basis: {0}")
	@ValueSource(booleans = { true, false })
	void doubleSaleKeepsBothPayments(boolean withBase) {
		Version base = withBase ? version(THIRD, booking("x", "s1")) : null;
		Version mine = version(OWN, booking("x", "s1", both(payments(MINE_ADDED), b -> b.setLastName("Meier"))));
		Version theirs = version(OTHER, booking("x", "s1", both(payments(THEIRS_ADDED), b -> b.setLastName("Schulz"))));

		Resolution resolution = POLICY.resolve(input(S1, base, mine, theirs, theirs));

		assertEquals(List.of("m1", "a1"), paymentIds(resolution.payload()));
		assertEquals("Schulz", resolution.payload().get("lastName").asText());
		assertEquals(List.of("customer"),
				resolution.note().fields().stream().map(ConflictNote.FieldConflict::group).toList());
	}

	/**
	 * Die Basis des Sitzes ist eine andere Buchung mit der gleichen Zahlung v1: Die Zahlung an der jetzigen Buchung ist
	 * trotzdem neu und bleibt, gleich welche Seite sie trägt und in welchem Format.
	 */
	@Test
	void paymentSurvivesWhenTheBaseIsAnotherBooking() {
		ObjectNode paid = booking("b", "s1", payments(V1));
		for (UnaryOperator<ObjectNode> form : List.<UnaryOperator<ObjectNode>>of(ObjectNode::deepCopy,
				BookingPolicyTest::oldFormat)) {
			Version base = version(THIRD, form.apply(booking("x", "s1", payments(V1))));
			for (boolean minePaid : new boolean[] { true, false }) {
				Version mine = version(OWN, form.apply(minePaid ? paid : booking("b", "s1")));
				Version theirs = version(OTHER, form.apply(minePaid ? booking("b", "s1") : paid));

				Resolution resolution = POLICY.resolve(input(S1, base, mine, theirs, theirs));

				assertEquals(written(paid), resolution.payload(), "Zahlung bei Meine: " + minePaid);
				assertNull(resolution.note());
				assertEquals(List.of(), resolution.extra());
			}
		}
	}

	/**
	 * s1 trug x ohne Zahlung, eine Auflösung ergänzte an x die Zahlung Y. Eine Seite baut darauf auf und hat x storniert und
	 * b verkauft, die andere ist eine Auflösung, die ebenfalls b trägt, ohne von Y zu wissen: Y gehört zu x und kommt nicht
	 * an b, gleich welche Seite b mit welcher Zahlung trägt.
	 */
	@ParameterizedTest(name = "Meine baut auf der Auflösung auf: {0}")
	@ValueSource(booleans = { true, false })
	void paymentOfTheReplacedBookingStaysOffTheNewOne(boolean ownInformed) {
		UnitKey s1 = TrailFixture.seat("s1");
		for (ObjectNode sold : List.of(TrailFixture.booking("b", "s1", payments(THEIRS_ADDED)),
				TrailFixture.booking("b", "s1"))) {
			TrailFixture world = new TrailFixture();
			Version base = world.claim(s1, world.version(TrailFixture.THIRD, null, TrailFixture.booking("x", "s1")));
			ObjectNode bare = TrailFixture.booking("b", "s1");
			Version resolved = world.merge(TrailFixture.THIRD, "save-r", List.of(base),
					TrailFixture.booking("x", "s1", payments(EARLIER)));
			ConflictInput input;
			if (ownInformed) {
				world.claim(s1, world.merge(TrailFixture.OTHER, "save-q", List.of(base), bare));
				world.beside(s1, resolved);
				Version sale = world.beside(s1, world.version(TrailFixture.OWN, resolved, sold));
				input = world.input(s1, base, List.of(resolved, sale));
			} else {
				world.claim(s1, resolved);
				world.claim(s1, world.version(TrailFixture.OTHER, resolved, sold));
				Version lost = world.beside(s1, world.merge(TrailFixture.OWN, "save-q", List.of(base), bare));
				input = world.input(s1, base, List.of(lost));
			}

			Resolution resolution = POLICY.resolve(input);

			assertEquals(written(sold), resolution.payload());
			assertNull(resolution.note());
			assertEquals(List.of(), resolution.extra());
		}
	}

	/**
	 * Beide Seiten tragen x wie die Basis und ergänzten je eine Zahlung; dazwischen setzte eine Auflösung b auf den Sitz, und
	 * eine Seite speicherte darauf auf ihrem alten Stand mit x weiter. Die Auflösung sagt über die Zahlungen an x nichts:
	 * Verglichen wird gegen die Basis, beide Zahlungen bleiben.
	 */
	@ParameterizedTest(name = "Meine baut auf der Auflösung auf: {0}")
	@ValueSource(booleans = { true, false })
	void resolutionWithAnotherBookingHidesNoPayment(boolean ownInformed) {
		TrailFixture world = new TrailFixture();
		UnitKey s1 = TrailFixture.seat("s1");
		Version base = world.claim(s1,
				world.version(TrailFixture.THIRD, null, TrailFixture.booking("x", "s1", payments(V1))));
		Version resolved = world.merge(TrailFixture.THIRD, "save-r", List.of(base),
				TrailFixture.booking("b", "s1", payments(V1, EARLIER)));
		ObjectNode informed = TrailFixture.booking("x", "s1", payments(V1, MINE_ADDED));
		ObjectNode stale = TrailFixture.booking("x", "s1", payments(V1, THEIRS_ADDED));
		ConflictInput input;
		if (ownInformed) {
			world.claim(s1, world.version(TrailFixture.OTHER, base, stale));
			world.beside(s1, resolved);
			Version edit = world.beside(s1, world.version(TrailFixture.OWN, resolved, informed));
			input = world.input(s1, base, List.of(resolved, edit));
		} else {
			world.claim(s1, resolved);
			world.claim(s1, world.version(TrailFixture.OTHER, resolved, informed));
			Version edit = world.beside(s1, world.version(TrailFixture.OWN, base, stale));
			input = world.input(s1, base, List.of(edit));
		}

		Resolution resolution = POLICY.resolve(input);

		assertEquals(List.of("v1", "m1", "a1"), paymentIds(resolution.payload()));
		assertEquals("x", ConflictInput.bookingIdOf(resolution.payload()));
		assertNull(resolution.note());
	}

	/** s1 trägt x (Zahlung v1); beide Rechner haben x ersetzt, beide durch die Buchung b, mit diesen Inhalten. */
	private static Resolution bothPlacedTheSameBooking(ObjectNode mine, ObjectNode theirs) {
		TrailFixture world = new TrailFixture();
		UnitKey s1 = TrailFixture.seat("s1");
		Version base = world.claim(s1,
				world.version(TrailFixture.THIRD, null, TrailFixture.booking("x", "s1", payments(V1))));
		world.claim(s1, world.version(TrailFixture.OTHER, base, theirs));
		Version own = world.beside(s1, world.version(TrailFixture.OWN, base, mine));
		return POLICY.resolve(world.input(s1, base, List.of(own)));
	}

	/**
	 * Auch mit Spur bleibt eine Zahlung an b, die nur eine Seite kennt, obwohl die ersetzte Buchung die gleiche v1 hatte;
	 * alles andere an b bleibt "Deren".
	 */
	@Test
	void sameBookingPlacedOnBothSidesKeepsThePaymentsOfBoth() {
		ObjectNode paid = TrailFixture.booking("b", "s1", payments(V1));
		ObjectNode bare = TrailFixture.booking("b", "s1", b -> b.setLastName("Schulz"));
		ObjectNode barePaid = TrailFixture.booking("b", "s1", b -> {
			b.setLastName("Schulz");
			b.setPayments(List.of(V1));
		});

		Resolution minePaid = bothPlacedTheSameBooking(paid, bare);
		assertEquals(written(barePaid), minePaid.payload());
		assertNull(minePaid.note());
		assertEquals(List.of(), minePaid.extra());

		Resolution theirsPaid = bothPlacedTheSameBooking(bare, paid);
		assertEquals(written(paid), theirsPaid.payload());
		assertNull(theirsPaid.note());

		Resolution oldFormat = bothPlacedTheSameBooking(oldFormat(paid), oldFormat(bare));
		assertEquals(written(barePaid), oldFormat.payload());
		assertNull(oldFormat.note());
	}

	/** Ebenso, wenn beide v1 verschieden tragen: "Deren" gilt, der Vermerk nennt nur diese Zahlung. */
	@Test
	void sameBookingPlacedOnBothSidesNotesTheDisputedPayment() {
		Payment theirPayment = payment("v1", 1200, "2026-12-02");
		ObjectNode mine = TrailFixture.booking("b", "s1", payments(V1, MINE_ADDED));
		ObjectNode theirs = TrailFixture.booking("b", "s1", payments(theirPayment));

		Resolution resolution = bothPlacedTheSameBooking(mine, theirs);

		assertEquals(written(TrailFixture.booking("b", "s1", payments(theirPayment, MINE_ADDED))), resolution.payload());
		ConflictNote note = resolution.note();
		assertEquals(Kind.FIELDS, note.kind());
		assertEquals(TrailFixture.OWN, note.affected());
		assertEquals(TrailFixture.OTHER, note.other().machine());
		assertEquals(List.of("payment:v1"), note.fields().stream().map(ConflictNote.FieldConflict::group).toList());
		assertEquals(1000, note.fields().get(0).mine().get("payments").get(0).get("amount").asInt());
		assertEquals(1200, note.fields().get(0).theirs().get("payments").get(0).get("amount").asInt());
	}

	/**
	 * Hat dieser Rechner b hier nicht selbst hingesetzt, sondern nur eine verlorene Auflösung von ihm (sie übernahm den
	 * Verkauf der anderen Seite), bleibt "Deren": Die andere Seite hat die Zahlung inzwischen entfernt.
	 */
	@Test
	void lostResolutionDoesNotBringBackARemovedPayment() {
		TrailFixture world = new TrailFixture();
		UnitKey s1 = TrailFixture.seat("s1");
		Version base = world.claim(s1, world.version(TrailFixture.THIRD, null, TrailFixture.booking("x", "s1")));
		ObjectNode paid = TrailFixture.booking("b", "s1", payments(V1));
		Version sold = world.claim(s1, world.version(TrailFixture.OTHER, base, paid));
		Version lost = world.beside(s1, world.version(TrailFixture.OWN, base, TrailFixture.booking("m", "s1")));
		Version merged = world.beside(s1, world.merge(TrailFixture.OWN, "save-r", List.of(sold, lost), paid));
		Version removed = world.claim(s1, world.version(TrailFixture.OTHER, sold, TrailFixture.booking("b", "s1")));

		Resolution resolution = POLICY.resolve(world.input(s1, base, List.of(lost, merged)));

		assertEquals(written(removed.payload()), resolution.payload());
		assertNull(resolution.note());
	}

	// Entfernte Zahlung gegen eine verlorene Auflösung mit abgesenkter Basis -->

	/**
	 * Eine verlorene Auflösung mit abgesenkter Basis: Basis ohne Zahlung, die andere Seite trägt {@code seen} ein
	 * ({@code known}), dieser Rechner änderte zur gleichen Zeit die E-Mail und führte beides zusammen ({@code merged}).
	 */
	private static final class LostMerge {
		final TrailFixture world = new TrailFixture();
		final Version base = world.claim(S1, world.version(THIRD, null, TrailFixture.booking("b", "s1")));
		final Version known;
		final Version email;
		final Version merged;

		LostMerge(Payment seen) {
			known = world.claim(S1, world.version(OTHER, base, with(seen)));
			email = world.beside(S1, world.version(OWN, base, withEmail()));
			merged = world.merge(OWN, "save-r", List.of(known, email), withEmail(seen));
		}

		static ObjectNode with(Payment... payments) {
			return TrailFixture.booking("b", "s1", payments(payments));
		}

		static ObjectNode withEmail(Payment... payments) {
			return TrailFixture.booking("b", "s1", both(payments(payments), b -> b.setEMail("neu@example.org")));
		}

		/** Löst die Strecke aus der Auflösung und diesen eigenen Versionen darauf gegen die Kette auf. */
		Resolution resolve(Version... onTop) {
			return POLICY.resolve(world.input(S1, base, Stream.concat(Stream.of(merged), Stream.of(onTop)).toList()));
		}
	}

	/** Die Auflösung kannte die Zahlung aus der Kette, die Kette hat sie danach entfernt: Sie bleibt entfernt. */
	@Test
	void paymentRemovedAfterTheLostResolutionSawItStaysRemoved() {
		LostMerge at = new LostMerge(THEIRS_ADDED);
		at.world.claim(S1, at.world.version(OTHER, at.known, LostMerge.with()));

		Resolution resolution = at.resolve();

		assertEquals(written(LostMerge.withEmail()), resolution.payload());
		assertNull(resolution.note());
	}

	/**
	 * Nicht dieselbe Zahlung: Die Kennung {@code v1} hat jede umgewandelte Zahlung, auch eine zweite, die ein anderer Rechner
	 * eintrug. Sie bleibt sichtbar.
	 */
	@Test
	void removedConvertedPaymentIsNotDropped() {
		LostMerge at = new LostMerge(V1);
		at.world.claim(S1, at.world.version(OTHER, at.known, LostMerge.with()));

		assertEquals(List.of("v1"), paymentIds(at.resolve().payload()));
	}

	/** Dieser Rechner hat die Zahlung nach der Auflösung geändert, entfernt und wieder eingetragen: Sie bleibt. */
	@Test
	void paymentTouchedAgainOnTheLostResolutionIsNotDropped() {
		LostMerge at = new LostMerge(THEIRS_ADDED);
		at.world.claim(S1, at.world.version(OTHER, at.known, LostMerge.with()));
		Version without = at.world.beside(S1, at.world.version(OWN, at.merged, LostMerge.withEmail()));
		Version again = at.world.beside(S1, at.world.version(OWN, without, LostMerge.withEmail(THEIRS_ADDED)));

		assertEquals(List.of("a1"), paymentIds(at.resolve(without, again).payload()));
	}

	/**
	 * Die Kette hat die Buchung storniert und in einer Fassung ohne die Zahlung wiederhergestellt: Dass jemand die Zahlung
	 * entfernte, ist nicht gesagt. Sie bleibt.
	 */
	@Test
	void paymentMissingInARestoredBookingIsNotDropped() {
		LostMerge at = new LostMerge(THEIRS_ADDED);
		Version cancelled = at.world.claim(S1, at.world.version(THIRD, at.known, null));
		at.world.claim(S1, at.world.version(OTHER, cancelled, LostMerge.with()));

		Resolution resolution = POLICY.resolve(new ConflictInput(S1, at.base, at.merged,
				at.world.chain(S1).get(3), at.world.chain(S1).subList(1, 4), OWN, Map.of(), List.of(at.merged), null));

		assertEquals(List.of("a1"), paymentIds(resolution.payload()));
	}

	/**
	 * Zwischen zwei Gliedern fehlt ein beschädigtes: Was es enthielt, ist nicht bekannt. Die Zahlung bleibt, auch wenn ein
	 * Dritter sie neben der Kette entfernt hat.
	 */
	@Test
	void paymentMissingAfterADamagedLinkIsNotDropped() {
		LostMerge at = new LostMerge(THEIRS_ADDED);
		at.world.beside(S1, at.world.version(THIRD, at.known, LostMerge.with()));
		Version damaged = at.world.version(OTHER, at.known, LostMerge.with());
		at.world.claim(S1, at.world.version(OTHER, damaged, LostMerge.with()));

		assertEquals(List.of("a1"), paymentIds(at.resolve().payload()));
	}

	/** "Deren" stammt von einem neueren Programm: Ihr Inhalt bleibt, wie er ist, auch die hier entfernte Zahlung. */
	@Test
	void paymentInNewerContentIsNotDropped() {
		LostMerge at = new LostMerge(THEIRS_ADDED);
		at.world.claim(S1, at.world.version(OTHER, at.known, LostMerge.with(THEIRS_ADDED)).withNewerContent(true));
		Version without = at.world.beside(S1, at.world.version(OWN, at.merged, LostMerge.with()));

		assertEquals(List.of("a1"), paymentIds(at.resolve(without).payload()));
	}

	/** Die Basis kennt die Zahlung mit einem anderen Betrag: Es bleibt beim Dreiwegevergleich, entfernt mit Vermerk. */
	@Test
	void removedPaymentOfTheBaseIsStillNoted() {
		TrailFixture world = new TrailFixture();
		Payment changed = THEIRS_ADDED.with(THEIRS_ADDED.getMethod(), 777, THEIRS_ADDED.getDate());
		Version base = world.claim(S1, world.version(THIRD, null, LostMerge.with(THEIRS_ADDED)));
		Version known = world.claim(S1, world.version(OTHER, base, LostMerge.with(changed)));
		Version email = world.beside(S1, world.version(OWN, base, LostMerge.withEmail(THEIRS_ADDED)));
		Version merged = world.merge(OWN, "save-r", List.of(known, email), LostMerge.withEmail(changed));
		world.claim(S1, world.version(OTHER, known, LostMerge.with()));

		Resolution resolution = POLICY.resolve(world.input(S1, base, List.of(merged)));

		assertEquals(written(LostMerge.withEmail()), resolution.payload());
		assertEquals(List.of("payment:a1"), resolution.note().fields().stream().map(f -> f.group()).toList());
	}

	/** Eine eigene Zahlung, die kein Glied der Kette je trug, bleibt, auch wenn eine andere der Kette entfällt. */
	@Test
	void paymentUnknownToTheChainIsNotDropped() {
		LostMerge at = new LostMerge(THEIRS_ADDED);
		at.world.claim(S1, at.world.version(OTHER, at.known, LostMerge.with()));
		Version added = at.world.beside(S1,
				at.world.version(OWN, at.merged, LostMerge.withEmail(THEIRS_ADDED, MINE_ADDED)));

		Resolution resolution = at.resolve(added);

		assertEquals(List.of("m1"), paymentIds(resolution.payload()));
		assertNull(resolution.note());
	}

	/** Der umgekehrte Fall: Dieser Rechner entfernt die Zahlung auf seiner Auflösung, die Kette ändert etwas anderes. */
	@Test
	void paymentRemovedOnTheLostResolutionStaysRemoved() {
		LostMerge at = new LostMerge(THEIRS_ADDED);
		at.world.claim(S1, at.world.version(OTHER, at.known, LostMerge.with(THEIRS_ADDED)));
		Version without = at.world.beside(S1, at.world.version(OWN, at.merged, LostMerge.withEmail()));

		Resolution resolution = at.resolve(without);

		assertEquals(written(LostMerge.withEmail()), resolution.payload());
		assertNull(resolution.note());
	}

	/** Dieser Rechner nimmt auch seine andere Änderung zurück: "Meine" gleicht der Basis, die Entfernung gilt trotzdem. */
	@Test
	void paymentRemovedOnTheLostResolutionStaysRemovedWhenMineEqualsTheBase() {
		LostMerge at = new LostMerge(THEIRS_ADDED);
		ObjectNode comment = TrailFixture.booking("b", "s1", both(payments(THEIRS_ADDED), b -> b.setComment("Fenster")));
		at.world.claim(S1, at.world.version(OTHER, at.known, comment));
		Version without = at.world.beside(S1, at.world.version(OWN, at.merged, LostMerge.with()));

		Resolution resolution = at.resolve(without);

		assertEquals(written(TrailFixture.booking("b", "s1", b -> b.setComment("Fenster"))), resolution.payload());
		assertNull(resolution.note());
	}

	/**
	 * Eine eigene Zahlung steht in der Kette und in der Auflösung des anderen Rechners; dieser entfernte sie, bevor er die
	 * kannte, und seine Auflösung dagegen verlor. Die Entfernung steht neben Kette und Strecke, sie gilt trotzdem.
	 */
	@Test
	void paymentRemovedBeforeTheLostResolutionStaysRemoved() {
		TrailFixture world = new TrailFixture();
		Version base = world.claim(S1, world.version(THIRD, null, TrailFixture.booking("b", "s1")));
		Version added = world.claim(S1, world.version(OWN, base, LostMerge.with(MINE_ADDED)));
		Version email = world.beside(S1, world.version(OTHER, base, LostMerge.withEmail()));
		Version removed = world.beside(S1, world.version(OWN, added, LostMerge.with()));
		Version foreign = world.claim(S1, world.merge(OTHER, "save-f", List.of(added, email), LostMerge.withEmail(MINE_ADDED)));
		Version lost = world.merge(OWN, "save-r", List.of(foreign, removed), LostMerge.withEmail());
		world.claim(S1, world.version(OTHER, foreign, LostMerge.withEmail(MINE_ADDED, THEIRS_ADDED)));

		Resolution resolution = POLICY.resolve(world.input(S1, base, List.of(lost)));

		assertEquals(List.of("a1"), paymentIds(resolution.payload()));
		assertNull(resolution.note());
	}

	/** Die Kette hat die Zahlung geändert, während dieser Rechner sie entfernte: Sie bleibt mit dem neuen Betrag. */
	@Test
	void paymentChangedByTheChainIsNotDropped() {
		LostMerge at = new LostMerge(THEIRS_ADDED);
		Payment changed = THEIRS_ADDED.with(THEIRS_ADDED.getMethod(), 777, THEIRS_ADDED.getDate());
		at.world.claim(S1, at.world.version(OTHER, at.known, LostMerge.with(changed)));
		Version without = at.world.beside(S1, at.world.version(OWN, at.merged, LostMerge.withEmail()));

		assertEquals(written(LostMerge.withEmail(changed)), at.resolve(without).payload());
	}

	/** Die Zahlung fehlt nur in einer Auflösung, kein Nutzer hat sie entfernt: Sie bleibt, gleich auf welcher Seite. */
	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	void paymentMissingWithoutAUserRemovingItIsNotDropped(boolean missingInTheChain) {
		LostMerge at = new LostMerge(THEIRS_ADDED);
		if (missingInTheChain) {
			Version other = at.world.beside(S1, at.world.version(THIRD, at.base, LostMerge.with()));
			at.world.claim(S1, at.world.merge(OTHER, "save-f", List.of(at.known, other), LostMerge.with()));
			assertEquals(List.of("a1"), paymentIds(at.resolve().payload()));
			return;
		}
		at.world.claim(S1, at.world.version(OTHER, at.known, LostMerge.with(THEIRS_ADDED)));
		Version lost = at.world.merge(OWN, "save-l", List.of(at.known, at.email), LostMerge.withEmail());
		assertEquals(List.of("a1"), paymentIds(POLICY.resolve(at.world.input(S1, at.base, List.of(lost))).payload()));
	}

	// <-- Entfernte Zahlung gegen eine verlorene Auflösung mit abgesenkter Basis

	/** Die Gegenseite einer strittigen Zahlung ist nicht, wer die gleiche v1 an einer anderen Buchung des Sitzes hatte. */
	@Test
	void counterpartOfAPaymentIsNotAnotherBookingOfTheSeat() {
		Payment theirPayment = payment("v1", 1200, "2026-12-02");
		Version base = version(THIRD, booking("b", "s1"));
		Version mine = version(OWN, booking("b", "s1", payments(V1)));
		Version between = version(THIRD, booking("x", "s1", payments(theirPayment)));
		Version theirs = version(OTHER, booking("b", "s1", payments(theirPayment)));

		Resolution resolution = POLICY.resolve(input(S1, base, mine, theirs, between, theirs));

		assertEquals(List.of("payment:v1"),
				resolution.note().fields().stream().map(ConflictNote.FieldConflict::group).toList());
		assertEquals(party(theirs), resolution.note().other());
	}

	/** Jedes Ergebnis mit Inhalt sperrt v1.1, gleich welche Regel es liefert und ob die Eingaben das Merkmal trugen. */
	@Test
	void resultCarriesRequires() {
		Version base = version(THIRD, booking("x", "s1"));
		Version edited = version(OWN, booking("x", "s1", b -> b.setComment("Fenster")));
		Version otherEdit = version(OTHER, booking("x", "s1", b -> b.setLastName("Schulz")));
		Version sold = version(OTHER, booking("t", "s1"));
		Map<String, ConflictInput> inputs = new LinkedHashMap<>();
		inputs.put("Regel 1", input(S1, base, edited, version(OTHER, edited.payload())));
		inputs.put("Regel 2, neuer Verkauf", input(S1, null, edited, deletion(OTHER)));
		inputs.put("Regel 2, andere Buchung", input(S1, base, deletion(OWN), sold, sold));
		inputs.put("Regel 3", input(S1, null, edited, sold, sold));
		inputs.put("Regel 4", input(S1, base, edited, otherEdit, otherEdit));

		inputs.forEach((rule, input) -> {
			Resolution resolution = POLICY.resolve(input);
			assertFalse(resolution.deleted(), rule);
			assertEquals(json("{\"requires\":[\"payments\"]}").get("requires"), resolution.payload().get("requires"), rule);
		});

		Resolution deleted = POLICY.resolve(input(S1, base, deletion(OWN), edited, edited));
		assertTrue(deleted.deleted());
		assertNull(deleted.payload());
	}

	/** Ein Merkmal, das dieses Programm nicht kennt, bleibt am Ergebnis: Die Auflösung muss damit warten. */
	@Test
	void unknownRequiresStaysOnTheResult() {
		for (String requires : List.of("[\"x-neu\"]", "[1]", "\"x\"")) {
			ObjectNode newer = booking("t", "s1");
			newer.set("requires", json("{\"requires\":" + requires + "}").get("requires"));
			Version theirs = version(OTHER, newer).withNewerContent(true);

			Resolution resolution = POLICY.resolve(input(S1, null, version(OWN, booking("m", "s1")), theirs, theirs));

			assertEquals(newer, resolution.payload());
			assertTrue(ContentRules.GATE.isNewer(S1, resolution.payload()), requires);
		}
	}

	/** Auch jede Zusatz-Änderung mit Inhalt trägt das Merkmal; eine Löschung bleibt ohne Inhalt. */
	@Test
	void extraChangesCarryRequires() {
		Resolution parked = POLICY.resolve(input(S1, null, version(OWN, booking("m", "s1")), version(OTHER, booking("t", "s1"))));

		assertEquals(written(withoutPlace("m", b -> {
		})), parked.extra().get(0).payload());
		assertEquals(S1, parked.extra().get(0).marks().movedFrom(), "die Umzugsangabe bleibt");

		TrailFixture world = new TrailFixture();
		Version base = world.claim(S1, world.version(THIRD, null, TrailFixture.booking("x", "s1")));
		world.claim(S1, world.version(OTHER, "save-b", base, null, TrailFixture.to(S3)));
		Version arrived = world.claim(S3, world.version(OTHER, "save-b", null, TrailFixture.booking("x", "s3"),
				TrailFixture.from(S1)));
		Version mine = world.beside(S1, world.version(OWN, base, null));

		Resolution cancelled = POLICY.resolve(world.input(S1, base, List.of(mine), siblings(Map.entry(S3, arrived))));

		assertEquals(List.of(deletionOf(S3, arrived)), cancelled.extra());
	}

	/**
	 * Regel 4 mit informierter Absicht: Basis {@code [v1]}, die Auflösung ergänzte Y, "Meine" baut darauf auf und ergänzt M,
	 * "Deren" ist älter und ergänzte T. Y fehlt "Deren" nur, weil sie älter ist: Alle vier Zahlungen bleiben, gleich
	 * welche Seite auf der Auflösung aufbaut.
	 */
	@ParameterizedTest(name = "Meine baut auf der Auflösung auf: {0}")
	@ValueSource(booleans = { true, false })
	void informedPaymentKeepsThePaymentOfTheResolution(boolean ownInformed) {
		TrailFixture world = new TrailFixture();
		UnitKey mia = TrailFixture.unassigned("m");
		String informed = ownInformed ? OWN : OTHER;
		String stale = ownInformed ? OTHER : OWN;
		Version m0 = world.claim(mia, world.version(THIRD, null, TrailFixture.withoutPlace("m", payments(V1))));
		Version removal = world.claim(mia, world.version(informed, m0, null, TrailFixture.to(S1)));
		ObjectNode resolved = TrailFixture.withoutPlace("m", payments(V1, EARLIER));
		ObjectNode added = TrailFixture.withoutPlace("m", payments(V1, EARLIER, MINE_ADDED));
		ObjectNode older = TrailFixture.withoutPlace("m", payments(V1, THEIRS_ADDED));
		ConflictInput input;
		if (ownInformed) {
			world.claim(mia, world.version(stale, removal, older, VersionMarks.RESOLUTION));
			world.beside(mia, world.version(stale, m0, older));
			Version revival = world.beside(mia, world.version(informed, removal, resolved, VersionMarks.RESOLUTION));
			Version edit = world.beside(mia, world.version(informed, revival, added));
			input = world.input(mia, m0, List.of(revival, edit));
		} else {
			Version revival = world.claim(mia, world.version(informed, removal, resolved, VersionMarks.RESOLUTION));
			world.claim(mia, world.version(informed, revival, added));
			Version edit = world.beside(mia, world.version(stale, m0, older));
			Version merged = world.beside(mia, world.version(stale, edit, older, VersionMarks.RESOLUTION));
			input = world.input(mia, m0, List.of(merged));
		}

		Resolution resolution = POLICY.resolve(input);

		assertEquals(List.of("v1", "y1", "m1", "a1"), paymentIds(resolution.payload()));
		assertNull(resolution.note());
	}

	/** E6: Beide setzten die Buchung auf denselben Sitz und trugen je eine Zahlung ein; am Ziel bleiben beide. */
	@Test
	void sameArrivalKeepsPaymentsOfBothSides() {
		TrailFixture world = new TrailFixture();
		Version seated = world.claim(S3, world.version(THIRD, null, oldFormat(TrailFixture.booking("m", "s3", payments(V1)))));
		world.claim(S3, world.version(OTHER, "save-a", seated, null, TrailFixture.to(S1)));
		world.beside(S3, world.version(OWN, "save-b", seated, null, TrailFixture.to(S1)));
		world.claim(S1, world.version(OTHER, "save-a", null, TrailFixture.booking("m", "s1", payments(V1, THEIRS_ADDED)),
				TrailFixture.from(S3)));
		Version arrival = world.beside(S1, world.version(OWN, "save-b", null,
				TrailFixture.booking("m", "s1", payments(V1, MINE_ADDED)), TrailFixture.from(S3)));

		Resolution resolution = POLICY.resolve(world.input(S1, null, List.of(arrival)));

		assertEquals(written(TrailFixture.booking("m", "s1", payments(V1, MINE_ADDED, THEIRS_ADDED))), resolution.payload());
		assertNull(resolution.note());
		assertEquals(List.of(), resolution.extra());
	}

	/** Zieht die andere Kasse die Buchung um, kommen eigene Zahlung und fremder Preis am Ziel zusammen an. */
	@Test
	void paymentMovesAlongWithAForeignMove() {
		TrailFixture world = new TrailFixture();
		Version seated = world.claim(S3, world.version(THIRD, null, TrailFixture.booking("m", "s3", both(price(2000), payments(V1)))));
		world.claim(S3, world.version(OTHER, "save-a", seated, null, TrailFixture.to(S1)));
		Version arrived = world.claim(S1, world.version(OTHER, "save-a", null,
				TrailFixture.booking("m", "s1", both(price(2500), payments(V1, THEIRS_ADDED))), TrailFixture.from(S3)));
		Version mine = world.beside(S3, world.version(OWN, seated,
				TrailFixture.booking("m", "s3", both(price(2000), payments(V1, MINE_ADDED)))));

		Resolution resolution = POLICY.resolve(world.input(S3, seated, List.of(mine), siblings(Map.entry(S1, arrived))));

		assertTrue(resolution.deleted(), "die Quelle ist geräumt");
		assertEquals(
				written(TrailFixture.booking("m", "s1", both(price(2500), payments(V1, MINE_ADDED, THEIRS_ADDED)))),
				extraAt(resolution, S1).payload());
		assertNull(resolution.note());
	}

	/** Ohne lesbare Spur ({@code transfer}): Die eigene Zahlung geht auf die Kopie über, deren Preis und Zahlung bleiben. */
	@Test
	void transferKeepsPaymentsOfBothSides() {
		Version base = version(THIRD, booking("m", "s1", both(price(2000), payments(V1))));
		Version mine = version(OWN, booking("m", "s1", both(price(2000), payments(V1, MINE_ADDED))));
		Version theirs = version(OTHER, booking("t", "s1"));
		Version copy = version(OTHER, booking("m", "s2", both(price(2500), payments(V1, THEIRS_ADDED))));

		Resolution resolution = POLICY.resolve(input(S1, base, mine, theirs, siblings(Map.entry(S2, copy)), theirs));

		assertEquals(written(booking("m", "s2", both(price(2500), payments(V1, MINE_ADDED, THEIRS_ADDED)))),
				extraAt(resolution, S2).payload());
		assertNull(resolution.note());
	}

	/** Eine Lage der Normalform: baut die Eingabe, wobei {@code form} die Fassungen liefert, die umgeformt sein können. */
	private enum FormCase {
		/** Storno gegen eine Fassung, die gegenüber der Basis unverändert ist: kein Vermerk. */
		CANCELLED {
			@Override
			ConflictInput input(UnaryOperator<ObjectNode> form) {
				TrailFixture world = new TrailFixture();
				ObjectNode content = TrailFixture.booking("m", "s1", payments(V1));
				Version base = world.claim(S1, world.version(THIRD, null, form.apply(content)));
				world.claim(S1, world.version(OTHER, base, content));
				Version mine = world.beside(S1, world.version(OWN, base, null));
				return world.input(S1, base, List.of(mine));
			}

			@Override
			void check(Resolution resolution) {
				assertTrue(resolution.deleted());
				assertNull(resolution.note(), "die andere Seite hat nichts geändert");
			}
		},
		/** Die geparkte Kopie ist unverändert (E13): Sie fällt weg. */
		PARKED_UNCHANGED {
			@Override
			ConflictInput input(UnaryOperator<ObjectNode> form) {
				TrailFixture world = new TrailFixture();
				Version base = world.claim(S1, world.version(THIRD, null, TrailFixture.booking("m", "s1", payments(V1))));
				world.claim(S1, world.version(OTHER, base, TrailFixture.booking("t", "s1"), VersionMarks.RESOLUTION));
				Version mine = world.beside(S1, world.version(OWN, base, null));
				UnitKey unit = TrailFixture.unassigned("m");
				Version parked = world.claim(unit, world.version(THIRD, null,
						form.apply(TrailFixture.withoutPlace("m", payments(V1))), VersionMarks.RESOLUTION.withMovedFrom(S1)));
				return world.input(S1, base, List.of(mine), siblings(Map.entry(unit, parked)));
			}

			@Override
			void check(Resolution resolution) {
				assertEquals("t", resolution.payload().get("id").asText());
				assertEquals(1, resolution.extra().size());
				assertEquals(TrailFixture.unassigned("m"), resolution.extra().get(0).unit());
				assertTrue(resolution.extra().get(0).deleted());
			}
		},
		/** Der Träger hat den Inhalt schon: keine Zusatz-Änderung. */
		CONTENT_CHANGE {
			@Override
			ConflictInput input(UnaryOperator<ObjectNode> form) {
				TrailFixture world = new TrailFixture();
				Version base = world.claim(S3, world.version(THIRD, null, form.apply(TrailFixture.booking("m", "s3", payments(V1)))));
				world.claim(S3, world.version(OTHER, "save-a", base, null, TrailFixture.to(S1)));
				Version arrived = world.claim(S1, world.version(OTHER, "save-a", null,
						form.apply(TrailFixture.booking("m", "s1", payments(V1))), TrailFixture.from(S3)));
				Version mine = world.beside(S3, world.version(OWN, base, TrailFixture.booking("m", "s3", payments(V1))));
				return world.input(S3, base, List.of(mine), siblings(Map.entry(S1, arrived)));
			}

			@Override
			void check(Resolution resolution) {
				assertTrue(resolution.deleted());
				assertEquals(List.of(), resolution.extra(), "am Ziel ist nichts zu schreiben");
				assertNull(resolution.note());
			}
		},
		/** Die Kopie ohne lesbare Spur hat den Inhalt schon: keine Zusatz-Änderung. */
		TRANSFER {
			@Override
			ConflictInput input(UnaryOperator<ObjectNode> form) {
				TrailFixture world = new TrailFixture();
				Version base = world.version(THIRD, null, form.apply(TrailFixture.booking("m", "s1", payments(V1))));
				Version mine = world.version(OWN, base, TrailFixture.booking("m", "s1", payments(V1)));
				Version theirs = world.version(OTHER, base, form.apply(TrailFixture.booking("t", "s1")));
				Version copy = world.version(OTHER, null, form.apply(TrailFixture.booking("m", "s2", payments(V1))));
				return BookingPolicyTest.input(S1, base, mine, theirs, siblings(Map.entry(S2, copy)), theirs);
			}

			@Override
			void check(Resolution resolution) {
				assertEquals(List.of(), resolution.extra(), "auf der Kopie ist nichts zu schreiben");
				assertNull(resolution.note());
			}
		};

		abstract ConflictInput input(UnaryOperator<ObjectNode> form);

		abstract void check(Resolution resolution);
	}

	/** Das Format und das Merkmal sind keine Änderung: Jede Lage entscheidet wie bei gleichen Inhalten. */
	@ParameterizedTest
	@EnumSource(FormCase.class)
	void formAndRequiresAreNoDifference(FormCase given) {
		Resolution same = POLICY.resolve(given.input(ObjectNode::deepCopy));
		given.check(same);

		assertEquals(same, POLICY.resolve(given.input(BookingPolicyTest::oldFormat)), "im Format von v1.1");
		assertEquals(same, POLICY.resolve(given.input(BookingPolicyTest::written)), "mit requires");
	}

	/** Die Eingaben gehören dem Speicher: Die Normalform arbeitet auf Kopien. */
	@Test
	void normalFormLeavesTheInputsUnchanged() {
		Version base = version(THIRD, oldFormat(booking("x", "s1", payments(V1))));
		Version mine = version(OWN, written(booking("x", "s1", payments(V1, MINE_ADDED))));
		Version theirs = version(OTHER, oldFormat(booking("x", "s1", b -> b.setComment("Fenster"))));
		List<ObjectNode> before = Stream.of(base, mine, theirs).map(version -> version.payload().deepCopy()).toList();

		POLICY.resolve(input(S1, base, mine, theirs, theirs));

		assertEquals(before, Stream.of(base, mine, theirs).map(Version::payload).toList());
	}

	// <-- Mehrere Zahlungen je Buchung

	// Regel 4 mit informierter Absicht (KARV-98, Spec Abschnitt 1b) -->

	/**
	 * B gab Mia beim Zuweisen "Fenster" (Br, Bs Wiederbelebung) und änderte danach weiter auf "Fenster2" (Be auf Br); A's
	 * Zusammenführung Am hat CARD und "Fenster". Gegen Br hat B nur den Kommentar geändert, A nur die Zahlung: kein
	 * Feldkonflikt, gleich wer auflöst.
	 */
	@ParameterizedTest(name = "B löst auf: {0}")
	@ValueSource(booleans = { true, false })
	void ruleFourWithAnInformedEditMergesAgainstTheResolution(boolean bResolves) {
		TrailFixture world = new TrailFixture();
		UnitKey mia = TrailFixture.unassigned("m");
		String b = bResolves ? TrailFixture.OWN : TrailFixture.OTHER;
		String a = bResolves ? TrailFixture.OTHER : TrailFixture.OWN;
		Version m0 = world.claim(mia, world.version(TrailFixture.THIRD, null, TrailFixture.withoutPlace("m", x -> {
		})));
		Version bd = world.claim(mia, world.version(b, m0, null, TrailFixture.to(TrailFixture.seat("s1"))));
		Version ae = world.beside(mia, world.version(a, m0, TrailFixture.withoutPlace("m",
				x -> TestPayments.pay(x, PaymentStatus.CARD))));
		ObjectNode merged = TrailFixture.withoutPlace("m", x -> {
			TestPayments.pay(x, PaymentStatus.CARD);
			x.setComment("Fenster");
		});
		ObjectNode revived = TrailFixture.withoutPlace("m", x -> x.setComment("Fenster"));
		ObjectNode edited = TrailFixture.withoutPlace("m", x -> x.setComment("Fenster2"));
		ConflictInput input;
		if (bResolves) {
			world.claim(mia, world.version(a, bd, merged, VersionMarks.RESOLUTION));
			Version br = world.beside(mia, world.version(b, bd, revived, VersionMarks.RESOLUTION));
			Version be = world.beside(mia, world.version(b, br, edited));
			input = world.input(mia, m0, List.of(br, be));
		} else {
			Version br = world.claim(mia, world.version(b, bd, revived, VersionMarks.RESOLUTION));
			world.claim(mia, world.version(b, br, edited));
			Version am = world.beside(mia, world.version(a, ae, merged, VersionMarks.RESOLUTION));
			input = world.input(mia, m0, List.of(am));
		}

		Resolution resolution = new BookingPolicy().resolve(input);

		assertEquals("Fenster2", resolution.payload().get("comment").asText());
		assertEquals("CARD", resolution.payload().at("/payments/0/method").asText());
		assertNull(resolution.note(), "kein Feldkonflikt gegen sich selbst");
	}

	// Parken nennt seine Quelle (KARV-98, Spec Abschnitt 3a) -->

	/** Die Zusatz-Änderung an der Einheit, oder {@code null}. */
	private static Change extraAt(Resolution resolution, UnitKey unit) {
		return resolution.extra().stream().filter(change -> change.unit().equals(unit)).findFirst().orElse(null);
	}

	/** Regel 3: Zwei Erstverkäufe auf s1; "Meine" weicht nach {@code _m} und nennt s1 als Quelle. */
	@Test
	void doubleSaleParksWithMovedFrom() {
		TrailFixture world = new TrailFixture();
		UnitKey s1 = TrailFixture.seat("s1");
		world.claim(s1, world.version(TrailFixture.OTHER, null, TrailFixture.booking("t", "s1")));
		Version mine = world.beside(s1, world.version(TrailFixture.OWN, null, TrailFixture.booking("m", "s1")));

		Resolution resolution = new BookingPolicy().resolve(world.input(s1, null, List.of(mine)));

		Change parked = extraAt(resolution, TrailFixture.unassigned("m"));
		assertEquals(s1, parked.marks().movedFrom());
	}

	/**
	 * Die Welt zu KARV-201: s1 trägt x, die andere Seite hat x durch t ersetzt (gilt), diese durch m (verloren). Mit der
	 * Basis x gibt es eine Spur, und beide Seiten haben x storniert (E1).
	 */
	private static final class BothReplaced {
		final TrailFixture world = new TrailFixture();
		final UnitKey s1 = TrailFixture.seat("s1");
		final UnitKey parkedUnit = TrailFixture.unassigned("m");
		final Version base = world.claim(s1, world.version(TrailFixture.THIRD, null, TrailFixture.booking("x", "s1")));
		final Version theirs;
		final Version mine;

		BothReplaced(boolean theirsLocked, boolean mineLocked) {
			this(TrailFixture.booking("t", "s1"), theirsLocked, TrailFixture.booking("m", "s1"), mineLocked);
		}

		/** Mit diesen Inhalten statt t und m; ohne Inhalt eine Löschung. */
		BothReplaced(ObjectNode theirsPayload, boolean theirsLocked, ObjectNode minePayload, boolean mineLocked) {
			theirs = world.claim(s1, world.version(TrailFixture.OTHER, base, theirsPayload).withNewerContent(theirsLocked));
			mine = world.beside(s1, world.version(TrailFixture.OWN, base, minePayload).withNewerContent(mineLocked));
		}

		/** Eine Buchung auf s1 ohne Kennung: Inhalt, wie ihn dieses Programm nicht schreibt (beschädigt oder fremd). */
		static ObjectNode withoutId(String lastName) {
			ObjectNode payload = TrailFixture.booking("ohne", "s1", b -> b.setLastName(lastName));
			payload.remove(ConflictInput.BOOKING_ID);
			return payload;
		}

		Resolution resolve(Map<UnitKey, Sibling> siblings) {
			return new BookingPolicy().resolve(world.input(s1, base, List.of(mine), siblings));
		}
	}

	/** KARV-201: Zwei neue Verkäufe auf dem Sitz sind auch mit Spur ein Doppelverkauf; "Meine" weicht nach {@code _m}. */
	@Test
	void bothReplacedWithDifferentBookingsIsADoubleSaleWithATrail() {
		BothReplaced given = new BothReplaced(false, false);

		Resolution resolution = given.resolve(Map.of());

		assertFalse(resolution.deleted());
		assertEquals(written(given.theirs.payload()), resolution.payload());
		assertEquals(1, resolution.extra().size(), resolution.extra().toString());
		Change parked = extraAt(resolution, given.parkedUnit);
		assertEquals(written(BookingPolicy.withoutPlace(given.mine.payload())), parked.payload());
		assertEquals(List.of(), parked.parents());
		assertEquals(given.s1, parked.marks().movedFrom());
		ConflictNote note = resolution.note();
		assertEquals(Kind.DOUBLE_SALE, note.kind());
		assertEquals(TrailFixture.OWN, note.affected());
		assertEquals(party(given.theirs), note.other());
		assertEquals(given.parkedUnit, note.moved());
		assertEquals(given.mine.id(), note.dropped());
	}

	/** KARV-201: Lebt {@code _m} schon, entsteht keine zweite Fassung; der Vermerk bleibt. */
	@Test
	void bothReplacedWithATrailAndAnAliveUnassignedCopyCreatesNoSecondUnit() {
		BothReplaced given = new BothReplaced(false, false);
		Version alive = version(OTHER, TrailFixture.withoutPlace("m", b -> {
		}));

		Resolution resolution = given.resolve(siblings(Map.entry(given.parkedUnit, alive)));

		assertEquals(written(given.theirs.payload()), resolution.payload());
		assertTrue(resolution.extra().isEmpty(), resolution.extra().toString());
		assertEquals(Kind.DOUBLE_SALE, resolution.note().kind());
		assertEquals(given.parkedUnit, resolution.note().moved());
	}

	/** KARV-201: Ist {@code _m} gelöscht, lebt sie als Nachfolger der Löschung wieder auf. */
	@Test
	void bothReplacedWithATrailRevivesADeletedUnassignedUnit() {
		BothReplaced given = new BothReplaced(false, false);
		Version gone = deletion(OTHER);

		Resolution resolution = given.resolve(siblings(Map.entry(given.parkedUnit, gone)));

		Change parked = extraAt(resolution, given.parkedUnit);
		assertEquals(List.of(gone.id()), parked.parents());
		assertFalse(parked.deleted());
		assertEquals(Kind.DOUBLE_SALE, resolution.note().kind());
	}

	/** KARV-201, K1: Ein inhaltlich zu neues "Deren" bleibt unangetastet, "Meine" weicht trotzdem aus. */
	@Test
	void bothReplacedWithATrailAndLockedTheirsIsADoubleSale() {
		BothReplaced given = new BothReplaced(true, false);

		Resolution resolution = given.resolve(Map.of());

		assertEquals(written(given.theirs.payload()), resolution.payload());
		assertEquals(given.s1, extraAt(resolution, given.parkedUnit).marks().movedFrom());
		assertEquals(Kind.DOUBLE_SALE, resolution.note().kind());
	}

	/** KARV-201: Eine unlesbare "Meine" lässt sich nicht parken; "Deren" bleibt, der Vermerk UNMERGED sagt es. */
	@Test
	void bothReplacedWithATrailAndUnreadableMineIsUnmerged() {
		BothReplaced given = new BothReplaced(false, true);

		Resolution resolution = given.resolve(Map.of());

		assertEquals(written(given.theirs.payload()), resolution.payload());
		assertTrue(resolution.extra().isEmpty(), resolution.extra().toString());
		assertEquals(Kind.UNMERGED, resolution.note().kind());
		assertEquals(TrailFixture.OWN, resolution.note().affected());
		assertEquals(given.mine.id(), resolution.note().dropped());
	}

	/** KARV-205: Ein lebendes "Deren" ohne Kennung bleibt auch mit Spur stehen; "Meine" weicht nach {@code _m}. */
	@Test
	void bothReplacedWithATrailAndTheirsWithoutAnIdIsADoubleSale() {
		BothReplaced given = new BothReplaced(BothReplaced.withoutId("Fremd"), false, TrailFixture.booking("m", "s1"),
				false);

		Resolution resolution = given.resolve(Map.of());

		assertFalse(resolution.deleted());
		assertEquals(written(given.theirs.payload()), resolution.payload());
		assertEquals(Kind.DOUBLE_SALE, resolution.note().kind());
		assertEquals(given.s1, extraAt(resolution, given.parkedUnit).marks().movedFrom());
		assertEquals(given.mine.id(), resolution.note().dropped());
	}

	/** KARV-205: Ebenso, wenn "Deren" inhaltlich zu neu ist und seine Kennung sich nicht lesen lässt. */
	@Test
	void bothReplacedWithATrailAndLockedTheirsWithoutAnIdIsADoubleSale() {
		BothReplaced given = new BothReplaced(BothReplaced.withoutId("Fremd"), true, TrailFixture.booking("m", "s1"),
				false);

		Resolution resolution = given.resolve(Map.of());

		assertFalse(resolution.deleted());
		assertEquals(written(given.theirs.payload()), resolution.payload());
		assertEquals(Kind.DOUBLE_SALE, resolution.note().kind());
		assertEquals(given.s1, extraAt(resolution, given.parkedUnit).marks().movedFrom());
	}

	/** KARV-205: Hat "Meine" die Buchung der Basis nur storniert, bleibt ein lebendes "Deren" ohne Kennung stehen. */
	@Test
	void bothReplacedWithATrailAndMyCancellationKeepsTheirsWithoutAnId() {
		BothReplaced given = new BothReplaced(BothReplaced.withoutId("Fremd"), false, null, false);

		Resolution resolution = given.resolve(Map.of());

		assertFalse(resolution.deleted());
		assertEquals(written(given.theirs.payload()), resolution.payload());
		assertTrue(resolution.extra().isEmpty(), resolution.extra().toString());
		assertNull(resolution.note());
	}

	/**
	 * KARV-205: Hat "Meine" die Buchung der Basis nur geändert, gilt das Storno der anderen Seite (E2), und ihr Inhalt ohne
	 * Kennung bleibt auf dem Sitz.
	 */
	@Test
	void myEditAgainstTheirsWithoutAnIdKeepsTheirsAndIsDeleteWins() {
		BothReplaced given = new BothReplaced(BothReplaced.withoutId("Fremd"), false,
				TrailFixture.booking("x", "s1", b -> b.setComment("Rollstuhl")), false);

		Resolution resolution = given.resolve(Map.of());

		assertFalse(resolution.deleted());
		assertEquals(written(given.theirs.payload()), resolution.payload());
		assertTrue(resolution.extra().isEmpty(), resolution.extra().toString());
		assertEquals(Kind.DELETE_WINS, resolution.note().kind());
		assertEquals(TrailFixture.OWN, resolution.note().affected());
		assertEquals(given.mine.id(), resolution.note().dropped());
	}

	/** KARV-205, E11: Scheitert der eigene Umzug an einem Inhalt ohne Kennung, bleibt der stehen; m parkt. */
	@Test
	void aloneFailedAgainstTheirsWithoutAnIdKeepsTheirs() {
		TrailFixture world = new TrailFixture();
		UnitKey s1 = TrailFixture.seat("s1");
		UnitKey s3 = TrailFixture.seat("s3");
		Version seated = world.claim(s3, world.version(TrailFixture.THIRD, null, TrailFixture.booking("m", "s3")));
		world.claim(s3, world.version(TrailFixture.OWN, "save-b", seated, null, TrailFixture.to(s1)));
		Version theirs = world.claim(s1, world.version(TrailFixture.OTHER, null, BothReplaced.withoutId("Fremd")));
		Version arrival = world.beside(s1, world.version(TrailFixture.OWN, "save-b", null, TrailFixture.booking("m", "s1"),
				TrailFixture.from(s3)));

		Resolution resolution = new BookingPolicy().resolve(world.input(s1, null, List.of(arrival)));

		assertFalse(resolution.deleted());
		assertEquals(written(theirs.payload()), resolution.payload());
		assertEquals(s3, extraAt(resolution, TrailFixture.unassigned("m")).marks().movedFrom());
	}

	/**
	 * KARV-205: Die verlorene Strecke ist eine Auflösung, die nur den Inhalt der anderen Seite trägt (a); die hat den Sitz
	 * inzwischen mit einem Inhalt ohne Kennung überschrieben. Kein Verkauf dieses Rechners: "Deren" bleibt ohne Vermerk.
	 */
	@Test
	void lostResolutionCarryingTheirBookingKeepsTheirsWithoutAnId() {
		TrailFixture world = new TrailFixture();
		UnitKey s1 = TrailFixture.seat("s1");
		Version base = world.claim(s1, world.version(TrailFixture.THIRD, null, TrailFixture.booking("x", "s1")));
		Version sold = world.claim(s1, world.version(TrailFixture.OTHER, base, TrailFixture.booking("a", "s1")));
		Version lost = world.beside(s1, world.version(TrailFixture.OWN, base, TrailFixture.booking("b", "s1")));
		Version merged = world.beside(s1,
				world.merge(TrailFixture.OWN, "save-r", List.of(sold, lost), TrailFixture.booking("a", "s1")));
		Version overwritten = world.claim(s1, world.version(TrailFixture.OTHER, sold, BothReplaced.withoutId("Fremd")));

		Resolution resolution = new BookingPolicy().resolve(world.input(s1, base, List.of(merged)));

		assertFalse(resolution.deleted());
		assertEquals(written(overwritten.payload()), resolution.payload());
		assertTrue(resolution.extra().isEmpty(), resolution.extra().toString());
		assertNull(resolution.note());
	}

	/** KARV-205, KARV-206: Tragen beide Seiten denselben Inhalt ohne Kennung, bleibt er stehen, ohne Vermerk. */
	@Test
	void bothReplacedWithATrailAndTheSameContentWithoutAnIdKeepsIt() {
		BothReplaced given = new BothReplaced(BothReplaced.withoutId("Gleich"), false, BothReplaced.withoutId("Gleich"),
				false);

		Resolution resolution = given.resolve(Map.of());

		assertFalse(resolution.deleted());
		assertEquals(written(given.theirs.payload()), resolution.payload());
		assertTrue(resolution.extra().isEmpty(), resolution.extra().toString());
		assertNull(resolution.note());
	}

	/** KARV-206: Eine "Meine" mit Inhalt, aber ohne Kennung, weicht "Deren" nicht still: Vermerk UNMERGED. */
	@Test
	void bothReplacedWithATrailAndMineWithoutAnIdIsUnmerged() {
		BothReplaced given = new BothReplaced(TrailFixture.booking("t", "s1"), false, BothReplaced.withoutId("Eigen"),
				false);

		Resolution resolution = given.resolve(Map.of());

		assertFalse(resolution.deleted());
		assertEquals(written(given.theirs.payload()), resolution.payload());
		assertTrue(resolution.extra().isEmpty(), resolution.extra().toString());
		assertEquals(Kind.UNMERGED, resolution.note().kind());
		assertEquals(TrailFixture.OWN, resolution.note().affected());
		assertEquals(given.mine.id(), resolution.note().dropped());
	}

	/** KARV-206: Ebenso gegen eine Löschung: Die Einheit bleibt gelöscht, aber dieser Rechner erfährt es. */
	@Test
	void bothReplacedWithATrailAndMineWithoutAnIdAgainstADeletionIsUnmerged() {
		BothReplaced given = new BothReplaced(null, false, BothReplaced.withoutId("Eigen"), false);

		Resolution resolution = given.resolve(Map.of());

		assertTrue(resolution.deleted());
		assertNull(resolution.payload());
		assertTrue(resolution.extra().isEmpty(), resolution.extra().toString());
		assertEquals(Kind.UNMERGED, resolution.note().kind());
		assertEquals(TrailFixture.OWN, resolution.note().affected());
		assertEquals(given.mine.id(), resolution.note().dropped());
	}

	/**
	 * KARV-209: Hat "Deren" die Buchung der Basis nur geändert und hat "Meine" Inhalt ohne Kennung, ist "Meine" kein Storno:
	 * Wie ohne Spur bleibt "Deren" mit x, der Vermerk UNMERGED sagt es diesem Rechner.
	 */
	@Test
	void theirEditAgainstMineWithoutAnIdKeepsTheirsAndIsUnmerged() {
		BothReplaced given = new BothReplaced(TrailFixture.booking("x", "s1", b -> b.setComment("Rollstuhl")), false,
				BothReplaced.withoutId("Eigen"), false);

		Resolution resolution = given.resolve(Map.of());

		assertFalse(resolution.deleted());
		assertEquals(written(given.theirs.payload()), resolution.payload());
		assertTrue(resolution.extra().isEmpty(), resolution.extra().toString());
		assertEquals(Kind.UNMERGED, resolution.note().kind());
		assertEquals(TrailFixture.OWN, resolution.note().affected());
		assertEquals(given.mine.id(), resolution.note().dropped());
	}

	/**
	 * KARV-209, Spiegelfall mit Umzug: Hat "Meine" x nach s2 verschoben und "Deren" nur Inhalt ohne Kennung auf s1, ist
	 * "Deren" kein Storno, das den Umzug zurücknimmt: Der Inhalt bleibt auf s1, x in s2, ohne Vermerk.
	 */
	@Test
	void myMoveAgainstTheirsWithoutAnIdKeepsBoth() {
		TrailFixture world = new TrailFixture();
		UnitKey s1 = TrailFixture.seat("s1");
		UnitKey s2 = TrailFixture.seat("s2");
		Version base = world.claim(s1, world.version(TrailFixture.THIRD, null, TrailFixture.booking("x", "s1")));
		Version theirs = world.claim(s1, world.version(TrailFixture.OTHER, base, BothReplaced.withoutId("Fremd")));
		Version moved = world.beside(s1, world.version(TrailFixture.OWN, "save-m", base, null, TrailFixture.to(s2)));
		world.claim(s2, world.version(TrailFixture.OWN, "save-m", null, TrailFixture.booking("x", "s2"),
				TrailFixture.from(s1)));

		Resolution resolution = new BookingPolicy().resolve(world.input(s1, base, List.of(moved)));

		assertFalse(resolution.deleted());
		assertEquals(written(theirs.payload()), resolution.payload());
		assertTrue(resolution.extra().isEmpty(), resolution.extra().toString());
		assertNull(resolution.note());
	}

	/**
	 * KARV-209 mit zwei anderen Rechnern: Der eine hat auf s1 nur Inhalt ohne Kennung, der andere hat x nach s2 verschoben.
	 * Der Inhalt ohne Kennung verdrängt den Umzug nicht, gleich in welcher Reihenfolge die Rechner gelesen werden: Die
	 * eigene Änderung an x folgt ihm nach s2, s1 behält den Inhalt.
	 */
	@Test
	void foreignMoveIsNotHiddenByAnotherMachinesContentWithoutAnId() {
		TrailFixture world = new TrailFixture();
		UnitKey s1 = TrailFixture.seat("s1");
		UnitKey s2 = TrailFixture.seat("s2");
		Version base = world.claim(s1, world.version(TrailFixture.OWN, null, TrailFixture.booking("x", "s1")));
		Version theirs = world.claim(s1, world.version(TrailFixture.OTHER, base, BothReplaced.withoutId("Fremd")));
		world.beside(s1, world.version(TrailFixture.THIRD, "save-t", base, null, TrailFixture.to(s2)));
		world.claim(s2, world.version(TrailFixture.THIRD, "save-t", null, TrailFixture.booking("x", "s2"),
				TrailFixture.from(s1)));
		Version mine = world.beside(s1, world.version(TrailFixture.OWN, base,
				TrailFixture.booking("x", "s1", b -> b.setComment("Rollstuhl"))));

		Resolution resolution = new BookingPolicy().resolve(world.input(s1, base, List.of(mine)));

		assertFalse(resolution.deleted());
		assertEquals(written(theirs.payload()), resolution.payload());
		assertEquals("Rollstuhl", extraAt(resolution, s2).payload().get("comment").asText());
		assertNull(resolution.note());
	}

	/**
	 * KARV-210: Hat "Deren" die Buchung der Basis storniert und "Meine" sie durch eine inhaltlich zu neue Fassung ersetzt,
	 * setzt die Auflösung die nicht hin: Wie ohne Spur ({@code saleOnCancelledSeat}) bleibt die Löschung, Vermerk UNMERGED.
	 */
	@Test
	void myUnreadableSaleAgainstTheirCancellationIsUnmerged() {
		BothReplaced given = new BothReplaced(null, false, TrailFixture.booking("m", "s1"), true);

		Resolution resolution = given.resolve(Map.of());

		assertTrue(resolution.deleted());
		assertNull(resolution.payload());
		assertTrue(resolution.extra().isEmpty(), resolution.extra().toString());
		assertEquals(Kind.UNMERGED, resolution.note().kind());
		assertEquals(TrailFixture.OWN, resolution.note().affected());
		assertEquals(given.mine.id(), resolution.note().dropped());
	}

	/**
	 * KARV-210: Hat "Deren" die Buchung der Basis nur geändert, gilt das eigene Storno (E2), auch wenn die neue Fassung von
	 * "Meine" inhaltlich zu neu ist: Der Sitz wird geleert, nicht mit ihr belegt, und x lebt nicht wieder auf. Eine Version
	 * trägt nur einen Vermerk: UNMERGED an diesen Rechner geht dem DELETE_WINS der Tabelle an die andere Seite vor, denn
	 * sonst fiele der eigene Verkauf ohne Hinweis weg.
	 */
	@Test
	void myUnreadableSaleAgainstTheirEditClearsTheSeatAndIsUnmerged() {
		BothReplaced given = new BothReplaced(TrailFixture.booking("x", "s1", b -> b.setComment("Rollstuhl")), false,
				TrailFixture.booking("m", "s1"), true);

		Resolution resolution = given.resolve(Map.of());

		assertTrue(resolution.deleted());
		assertNull(resolution.payload());
		assertTrue(resolution.extra().isEmpty(), resolution.extra().toString());
		assertEquals(Kind.UNMERGED, resolution.note().kind());
		assertEquals(TrailFixture.OWN, resolution.note().affected());
		assertEquals(given.mine.id(), resolution.note().dropped());
	}

	/**
	 * KARV-201: Die verlorene Strecke ist eine Auflösung, die den Sitz der anderen Seite ließ (a) und b parkte; die andere
	 * Seite hat a inzwischen storniert und den Sitz an a2 verkauft. Die Auflösung trägt a nur als deren Inhalt: kein
	 * Verkauf dieses Rechners, a lebt nicht "ohne Platz" wieder auf.
	 */
	@Test
	void lostResolutionCarryingTheirCancelledBookingIsNoSale() {
		TrailFixture world = new TrailFixture();
		UnitKey s1 = TrailFixture.seat("s1");
		Version base = world.claim(s1, world.version(TrailFixture.THIRD, null, TrailFixture.booking("x", "s1")));
		Version sold = world.claim(s1, world.version(TrailFixture.OTHER, base, TrailFixture.booking("a", "s1")));
		Version lost = world.beside(s1, world.version(TrailFixture.OWN, base, TrailFixture.booking("b", "s1")));
		Version merged = world.beside(s1,
				world.merge(TrailFixture.OWN, "save-r", List.of(sold, lost), TrailFixture.booking("a", "s1")));
		Version resold = world.claim(s1, world.version(TrailFixture.OTHER, sold, TrailFixture.booking("a2", "s1")));

		Resolution resolution = new BookingPolicy().resolve(world.input(s1, base, List.of(merged)));

		assertEquals(written(resold.payload()), resolution.payload());
		assertTrue(resolution.extra().isEmpty(), resolution.extra().toString());
		assertNull(resolution.note());
	}

	/**
	 * KARV-201: Die verlorene Strecke ist eine Auflösung, die den eigenen Verkauf m auf den stornierten Sitz setzte; die
	 * andere Seite hat ihn inzwischen an a2 verkauft. m ist ein Verkauf dieses Rechners: Doppelverkauf.
	 */
	@Test
	void lostResolutionCarryingTheOwnSaleIsADoubleSale() {
		TrailFixture world = new TrailFixture();
		UnitKey s1 = TrailFixture.seat("s1");
		Version base = world.claim(s1, world.version(TrailFixture.THIRD, null, TrailFixture.booking("x", "s1")));
		Version cancelled = world.claim(s1, world.version(TrailFixture.OTHER, base, null));
		Version sale = world.beside(s1, world.version(TrailFixture.OWN, base, TrailFixture.booking("m", "s1")));
		Version merged = world.beside(s1,
				world.merge(TrailFixture.OWN, "save-r", List.of(cancelled, sale), TrailFixture.booking("m", "s1")));
		Version resold = world.claim(s1, world.version(TrailFixture.OTHER, cancelled, TrailFixture.booking("a2", "s1")));

		Resolution resolution = new BookingPolicy().resolve(world.input(s1, base, List.of(merged)));

		assertEquals(written(resold.payload()), resolution.payload());
		assertEquals(s1, extraAt(resolution, TrailFixture.unassigned("m")).marks().movedFrom());
		assertEquals(Kind.DOUBLE_SALE, resolution.note().kind());
		assertEquals(merged.id(), resolution.note().dropped());
	}

	/**
	 * KARV-201 neben einer Zeile der Tabelle: Die andere Seite zieht x nach s3 und verkauft s1 an t, diese storniert x und
	 * verkauft s1 an m. E3 gilt unverändert (x fällt an s3 weg, Vermerk DELETE_WINS an die andere Seite), dazu weicht m
	 * nach {@code _m} aus. Eine Version trägt nur einen Vermerk: Der der Tabelle bleibt, der Doppelverkauf hat keinen.
	 */
	@Test
	void doubleSaleNextToACancellationAgainstAMoveKeepsTheRowOfTheTable() {
		TrailFixture world = new TrailFixture();
		UnitKey s1 = TrailFixture.seat("s1");
		UnitKey s3 = TrailFixture.seat("s3");
		Version base = world.claim(s1, world.version(TrailFixture.THIRD, null, TrailFixture.booking("x", "s1")));
		Version theirs = world.claim(s1, world.version(TrailFixture.OTHER, "save-b", base, TrailFixture.booking("t", "s1"),
				TrailFixture.to(s3)));
		Version arrived = world.claim(s3, world.version(TrailFixture.OTHER, "save-b", null, TrailFixture.booking("x", "s3"),
				TrailFixture.from(s1)));
		Version mine = world.beside(s1, world.version(TrailFixture.OWN, base, TrailFixture.booking("m", "s1")));

		Resolution resolution = new BookingPolicy()
				.resolve(world.input(s1, base, List.of(mine), siblings(Map.entry(s3, arrived))));

		assertEquals(written(theirs.payload()), resolution.payload());
		assertEquals(2, resolution.extra().size(), resolution.extra().toString());
		assertEquals(deletionOf(s3, arrived), extraAt(resolution, s3));
		Change parked = extraAt(resolution, TrailFixture.unassigned("m"));
		assertEquals(written(BookingPolicy.withoutPlace(mine.payload())), parked.payload());
		assertEquals(s1, parked.marks().movedFrom());
		assertEquals(Kind.DELETE_WINS, resolution.note().kind());
		assertEquals(TrailFixture.OTHER, resolution.note().affected());
	}

	/** E11: Bs Umzug von s3 nach s1 scheitert an t, die andere Seite ist unberührt; m parkt mit Quelle s3. */
	@Test
	void aloneFailedParksWithMovedFromTheSource() {
		TrailFixture world = new TrailFixture();
		UnitKey s1 = TrailFixture.seat("s1");
		UnitKey s3 = TrailFixture.seat("s3");
		Version seated = world.claim(s3, world.version(TrailFixture.THIRD, null, TrailFixture.booking("m", "s3")));
		world.claim(s3, world.version(TrailFixture.OWN, "save-b", seated, null, TrailFixture.to(s1)));
		world.claim(s1, world.version(TrailFixture.OTHER, null, TrailFixture.booking("t", "s1")));
		Version arrival = world.beside(s1, world.version(TrailFixture.OWN, "save-b", null, TrailFixture.booking("m", "s1"),
				TrailFixture.from(s3)));

		Resolution resolution = new BookingPolicy().resolve(world.input(s1, null, List.of(arrival)));

		Change parked = extraAt(resolution, TrailFixture.unassigned("m"));
		assertEquals(s3, parked.marks().movedFrom());
	}

	/** E9 mit freier Quelle: Die Buchung kommt an ihre Quelle zurück, ohne Umzugsangabe. */
	@Test
	void freeSourceRevivalHasNoMovedFrom() {
		TrailFixture world = new TrailFixture();
		UnitKey s1 = TrailFixture.seat("s1");
		UnitKey s3 = TrailFixture.seat("s3");
		Version seated = world.claim(s3, world.version(TrailFixture.THIRD, null, TrailFixture.booking("m", "s3")));
		world.claim(s3, world.version(TrailFixture.OWN, "save-b", seated, null, TrailFixture.to(s1)));
		world.beside(s3, world.version(TrailFixture.OTHER, seated, TrailFixture.booking("m", "s3",
				x -> TestPayments.pay(x, PaymentStatus.CARD))));
		world.claim(s1, world.version(TrailFixture.OTHER, null, TrailFixture.booking("t", "s1")));
		Version arrival = world.beside(s1, world.version(TrailFixture.OWN, "save-b", null, TrailFixture.booking("m", "s1"),
				TrailFixture.from(s3)));

		Resolution resolution = new BookingPolicy().resolve(world.input(s1, null, List.of(arrival)));

		Change revived = extraAt(resolution, s3);
		assertEquals(null, revived.marks().movedFrom());
		assertNull(extraAt(resolution, TrailFixture.unassigned("m")));
	}

	/**
	 * Aus dem abschließenden Review: A ändert die Zahlung (Ae1), B den Kommentar (Be1); Bs Zusammenführung R hat beides, C
	 * bearbeitet darauf (F). A's zweite, veraltete Änderung S (Preis, auf Ae1) verliert. S fehlt Bs Kommentar, weil sie
	 * älter ist, nicht weil A ihn zurücksetzte: Alle drei Änderungen bleiben, ohne Vermerk.
	 */
	@Test
	void ruleFourKeepsWhatTheResolutionMergedAgainstAStaleVersion() {
		TrailFixture world = new TrailFixture();
		UnitKey s1 = TrailFixture.seat("s1");
		Version m0 = world.claim(s1, world.version(TrailFixture.THIRD, null, TrailFixture.booking("m", "s1")));
		Version ae1 = world.claim(s1, world.version(TrailFixture.OWN, m0, TrailFixture.booking("m", "s1",
				x -> TestPayments.pay(x, PaymentStatus.CARD))));
		Version be1 = world.beside(s1, world.version(TrailFixture.OTHER, m0, TrailFixture.booking("m", "s1",
				x -> x.setComment("B"))));
		Version r = world.claim(s1, world.merge(TrailFixture.OTHER, "save-r", List.of(ae1, be1),
				TrailFixture.booking("m", "s1", x -> {
					TestPayments.pay(x, PaymentStatus.CARD);
					x.setComment("B");
				})));
		world.claim(s1, world.version(TrailFixture.THIRD, r, TrailFixture.booking("m", "s1", x -> {
			TestPayments.pay(x, PaymentStatus.CARD);
			x.setComment("B");
			x.setFirstName("C");
		})));
		Version stale = world.beside(s1, world.version(TrailFixture.OWN, ae1, TrailFixture.booking("m", "s1", x -> {
			TestPayments.pay(x, PaymentStatus.CARD);
			x.setPrice(2500);
		})));

		Resolution resolution = new BookingPolicy().resolve(world.input(s1, ae1, List.of(stale)));

		assertEquals("B", resolution.payload().get("comment").asText(), "Bs Kommentar aus der Zusammenführung bleibt");
		assertEquals("C", resolution.payload().get("firstName").asText(), "Cs Änderung bleibt");
		assertEquals(2500, resolution.payload().get("price").asInt(), "A's Änderung bleibt");
		assertNull(resolution.note());
	}

	/**
	 * 1b ohne Absenkung (benannte Verhaltensänderung): Ein fremder Umzug scheiterte, E9 belebte die Quelle wieder (R), ein
	 * anderer Rechner bearbeitete die Buchung dort (F). Ein eigener veralteter Stand verliert dagegen: Fs Änderung bleibt.
	 */
	@Test
	void editOnARevivalSurvivesAgainstAStaleOwnVersion() {
		TrailFixture world = new TrailFixture();
		UnitKey s1 = TrailFixture.seat("s1");
		UnitKey s4 = TrailFixture.seat("s4");
		Version base = world.claim(s1, world.version(TrailFixture.THIRD, null, TrailFixture.booking("m", "s1")));
		Version removal = world.claim(s1, world.version(TrailFixture.OTHER, base, null, TrailFixture.to(s4)));
		world.claim(s4, world.version(TrailFixture.THIRD, null, TrailFixture.booking("y", "s4")));
		world.beside(s4, world.version(TrailFixture.OTHER, null, TrailFixture.booking("m", "s4"), TrailFixture.from(s1)));
		Version revival = world.claim(s1, world.version(TrailFixture.OTHER, removal, TrailFixture.booking("m", "s1"),
				VersionMarks.RESOLUTION));
		world.claim(s1, world.version(TrailFixture.THIRD, revival, TrailFixture.booking("m", "s1",
				x -> x.setComment("F"))));
		Version mine = world.beside(s1, world.version(TrailFixture.OWN, base, TrailFixture.booking("m", "s1",
				x -> TestPayments.pay(x, PaymentStatus.CARD))));

		Resolution resolution = new BookingPolicy().resolve(world.input(s1, base, List.of(mine)));

		assertEquals("F", resolution.payload().get("comment").asText(), "Fs Bearbeitung bleibt");
		assertEquals("CARD", resolution.payload().at("/payments/0/method").asText(), "die eigene Änderung auch");
	}
}
