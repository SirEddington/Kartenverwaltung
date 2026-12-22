package de.eltviller_carneval_verein.karten.repository;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

import com.fasterxml.jackson.databind.node.ObjectNode;

import de.eltviller_carneval_verein.karten.store.Change;
import de.eltviller_carneval_verein.karten.store.ConflictInput;
import de.eltviller_carneval_verein.karten.store.ConflictInput.Sibling;
import de.eltviller_carneval_verein.karten.store.ConflictNote;
import de.eltviller_carneval_verein.karten.store.ConflictNote.FieldConflict;
import de.eltviller_carneval_verein.karten.store.ConflictNote.Party;
import de.eltviller_carneval_verein.karten.store.ConflictPolicy;
import de.eltviller_carneval_verein.karten.store.Resolution;
import de.eltviller_carneval_verein.karten.store.TrailUnit;
import de.eltviller_carneval_verein.karten.store.UnitKey;
import de.eltviller_carneval_verein.karten.store.UnitSnapshot;
import de.eltviller_carneval_verein.karten.store.Version;
import de.eltviller_carneval_verein.karten.store.VersionId;
import de.eltviller_carneval_verein.karten.store.VersionMarks;

/**
 * Die Fachregel für Buchungen (Sitz-Einheit oder {@code _<ID>}). Die Regeln gelten in dieser Reihenfolge:
 * <ol start="0">
 * <li>Umzug oder Storno einer Buchung: Hat eine Seite die Buchung der Basis hier weggenommen oder die Strecke eine Buchung
 * hereingeholt, entscheidet die Umzugsspur je Buchung ({@link #moves}, KARV-93: {@link BookingTrail},
 * {@link BookingFate}). Das steht vor "Gleich": Zwei inhaltlich gleiche Fassungen können eine Buchung an verschiedene
 * Ziele geschickt haben.</li>
 * <li>Gleich ({@link #equal}).</li>
 * <li>Löschung gegen Änderung: Trägt "Meine" nicht die Buchung der Basis, gilt sie ({@link #saleOnCancelledSeat}). Sonst
 * gewinnt die Löschung ({@link PolicyRules#deleteWins}), aber nur gegen dieselbe Buchung
 * ({@link #cancelledAnotherBooking}).</li>
 * <li>Verschiedene Buchungen auf dem Sitz: entschieden danach, wer die Buchung der Basis trägt, siehe
 * {@link #otherBooking}.</li>
 * <li>Gleiche Buchung: Dreiwegevergleich je Feldgruppe ({@link FieldGroups#booking()}), bei den Zahlungen je Zahlung
 * ({@link FieldMerge#merge}). Zahlung und Preis sind getrennte Gruppen; ein abweichender Betrag ist kein Konflikt.</li>
 * </ol>
 * Alle Regeln vergleichen in der Normalform ({@link BookingPayments#normalized(ConflictInput)}, KARV-199): Ob ein Inhalt
 * noch im Format von v1.1 steht oder schon {@code requires} trägt, ist kein Unterschied. Geschrieben wird immer das neue
 * Format mit dem Merkmal {@code payments} ({@link BookingPayments#withRequires(Resolution)}).
 * <p>
 * Die Regeln 1 bis 4 erreichen Umzüge nur noch, wenn die Spur sie nicht entscheiden konnte (eine Version darauf ist
 * unlesbar). Eine Buchungs-ID lebt danach nie in zwei Einheiten zugleich. Ein unlesbares oder gesperrtes "Deren" führt nicht zu
 * UNMERGED, sondern zum Doppelverkauf (K1): Die eigene Buchung weicht "ohne Platz" aus, statt zu verschwinden; außer auf
 * einer Einheit {@code _<ID>}, dort kann sie nicht ausweichen, und es bleibt bei UNMERGED. Zustandslos; läuft auf dem
 * Hintergrund-Thread des Versionsspeichers und kennt weder Modell noch Repository, alle Eingaben sind Kopien.
 */
public final class BookingPolicy implements ConflictPolicy {

	private static final Logger LOGGER = Logger.getLogger(BookingPolicy.class.getName());

	private static final String SEAT_ID = "seatId";
	private static final String ROW_LABEL = "rowLabel";
	private static final String TABLE_NUMBER = "tableNumber";
	private static final String SEAT_NUMBER = "seatNumber";
	private static final String UNASSIGNED = "unassigned";
	/** Der Platz im Vermerk eines Doppelverkaufs, für die Anzeige im Dialog. */
	static final List<String> PLACE = List.of(SEAT_ID, ROW_LABEL, TABLE_NUMBER, SEAT_NUMBER);
	/** Die Feldgruppe "Platz". */
	static final String PLACE_GROUP = "place";

	@Override
	public Resolution resolve(ConflictInput given) {
		return BookingPayments.withRequires(decide(withBaseFromChain(BookingPayments.normalized(given))));
	}

	/** Die Regeln in ihrer Reihenfolge (siehe Klasse), auf Inhalten in der Normalform. */
	private static Resolution decide(ConflictInput input) {
		Resolution resolution = moves(input);
		if (resolution == null) {
			resolution = equal(input);
		}
		if (resolution == null) {
			resolution = saleOnCancelledSeat(input);
		}
		if (resolution == null) {
			resolution = PolicyRules.deleteWins(input, theirs -> isSameBooking(input, theirs));
		}
		if (resolution == null) {
			resolution = cancelledAnotherBooking(input);
		}
		if (resolution == null) {
			resolution = otherBooking(input);
		}
		if (resolution == null) {
			// Regel 4 erreichen nur zwei lesbare, nicht gelöschte Fassungen derselben Buchung: PolicyRules.common griffe nie
			resolution = PolicyRules.fromMerge(input, FieldGroups.booking(), ruleFour(input));
		}
		return resolution;
	}

	/**
	 * Die Entscheidung je Buchung (KARV-93, {@link BookingFate}) für die Buchungen, deren Schicksal diese Einheit berührt:
	 * die Buchung der Basis, wenn eine Seite sie hier weggenommen hat (die Einheit ist ihre Quelle), und die Buchung, die
	 * die Strecke mit {@code movedFrom} hereingeholt hat (die Einheit ist ihr Ziel). Die Auflösung schreibt davon, was noch
	 * fehlt:
	 * <ul>
	 * <li>Die Fassung der Einheit ist der Inhalt des Ergebnisses, wenn sie der Träger ist; sonst, was eine Seite hier neu
	 * hingesetzt hat; sonst eine Löschung ({@link #undecided}). Haben beide Seiten je etwas anderes hingesetzt, ist das ein
	 * Doppelverkauf (KARV-201): "Meine" weicht "ohne Platz" aus, statt zu verschwinden.</li>
	 * <li>Ein anderer Träger bekommt den Inhalt als Zusatz-Änderung, wenn sein Stand ihn nicht schon hat; Träger auf der
	 * Spur, die die Buchung nicht mehr tragen dürfen, eine Löschung.</li>
	 * <li>Den Vermerk schreibt die Einheit, die das Ergebnis dafür nennt; einem Vermerk ohne Gegenseite (am Ziel eines
	 * gescheiterten Umzugs) gibt sie die Version, die den Inhalt hier eingebracht hat. Eine Version trägt nur einen
	 * Vermerk: Fallen mehrere an, bleibt der erste, die der Tabelle vor dem des Doppelverkaufs. Nur UNMERGED geht dem der
	 * Tabelle vor (KARV-210): Die eigene Fassung fiele sonst ohne Hinweis weg, ein Vermerk der Tabelle daneben betrifft
	 * nur eine Änderung an der Buchung, die dieser Rechner storniert hat.</li>
	 * </ul>
	 *
	 * @return die Auflösung, oder {@code null}, wenn keine Buchung zu entscheiden ist (oder beide Seiten dieselbe Buchung
	 *         hier tragen: dann Regel 4)
	 */
	private static Resolution moves(ConflictInput input) {
		if (input.trail().isEmpty()) {
			return null;
		}
		UnitKey unit = input.unit();
		Map<String, BookingFate> fates = new LinkedHashMap<>();
		Map<String, Version> bases = new LinkedHashMap<>();
		String baseId = idOf(input.base());
		if (baseId != null) {
			BookingFate fate = fateAt(input, baseId, unit, input.base());
			if (fate != null) {
				fates.put(baseId, fate);
				bases.put(baseId, input.base());
			}
		}
		for (Version version : input.stretch()) {
			UnitKey source = version.marks().movedFrom();
			String id = idOf(version);
			if (source != null && id != null && !fates.containsKey(id)) {
				VersionId sourceBase = BookingTrail.sourceBase(input, source, version);
				TrailUnit at = input.trail().get(source);
				Version base = at == null || sourceBase == null ? null : at.version(sourceBase);
				BookingFate fate = base == null ? null : fateAt(input, id, source, base);
				if (fate != null) {
					fates.put(id, fate);
					bases.put(id, base);
				}
			}
		}
		if (fates.isEmpty()) {
			return null;
		}
		ObjectNode payload = null;
		ConflictNote note = null;
		for (Map.Entry<String, BookingFate> entry : fates.entrySet()) {
			BookingFate fate = entry.getValue();
			if (!unit.equals(fate.carrier())) {
				continue;
			}
			if (fate.content() != null) {
				payload = fate.content();
			} else {
				// E6 hier: beide Umzüge kamen hier an; ihre Fassungen werden wie Regel 4 zusammengeführt
				FieldMerge.Result merged = sameArrival(input, entry.getKey(), bases.get(entry.getKey()));
				payload = merged.merged();
				if (!merged.conflicts().isEmpty()) {
					note = ConflictNote.ofFields(input.ownMachineId(), Party.of(input.theirs()), merged.conflicts(), null,
							input.mine().id());
				}
			}
		}
		Resolution here = payload != null ? new Resolution(payload, false, List.of(), null)
				: undecided(input, fates.keySet());
		List<Change> extra = new ArrayList<>();
		for (Map.Entry<String, BookingFate> entry : fates.entrySet()) {
			BookingFate fate = entry.getValue();
			if (fate.carrier() != null && !unit.equals(fate.carrier()) && fate.content() != null) {
				Change content = contentChange(input, fate.carrier(), fate.content());
				if (content != null) {
					if (fate.carrier().isUnassigned() && !fate.carrier().equals(fate.source())) {
						// geparkt (E9 ohne freie Quelle, E10, E11): das Parken nennt seine Quelle (KARV-98)
						content = content.withMarks(VersionMarks.NONE.withMovedFrom(fate.source()));
					}
					extra.add(content);
				}
			}
			for (UnitKey deletion : fate.deletions()) {
				Sibling sibling = input.siblings().get(deletion);
				if (!unit.equals(deletion) && sibling != null && sibling.snapshot().carriesBooking(entry.getKey())) {
					extra.add(deletionOf(sibling.snapshot()));
				}
			}
			for (BookingFate.Placed placed : fate.notes()) {
				if (unit.equals(placed.writtenAt())) {
					note = firstNote(unit, note, withOther(input, placed.note()));
				}
			}
		}
		// die Vermerke der Tabelle zuerst: Ihre Zeilen ändert der Doppelverkauf daneben nicht; UNMERGED geht vor (KARV-210)
		extra.addAll(here.extra());
		note = here.note() != null && here.note().kind() == ConflictNote.Kind.UNMERGED ? firstNote(unit, here.note(), note)
				: firstNote(unit, note, here.note());
		return new Resolution(here.payload(), here.deleted(), extra, note);
	}

	/** Eine Version trägt nur einen Vermerk: Der erste bleibt, ein weiterer wird nur gemeldet. */
	private static ConflictNote firstNote(UnitKey unit, ConflictNote first, ConflictNote next) {
		if (first == null || next == null) {
			return first == null ? next : first;
		}
		LOGGER.warning("Zwei Vermerke an " + unit.relativePath() + "; nur der erste wird geschrieben.");
		return first;
	}

	/**
	 * Was auf der Einheit neben den entschiedenen Buchungen steht; die Spur sagt dazu nichts.
	 * <ul>
	 * <li>Hat "Meine" hier nichts hingesetzt ({@link #placed}): "Deren", wenn sie etwas hingesetzt hat, sonst wird die
	 * Einheit gelöscht.</li>
	 * <li>"Meine" hat Inhalt ohne Kennung (KARV-206): Er lässt sich keiner Buchung zuordnen und nicht parken. Es bleibt wie
	 * ohne "Meine", der Vermerk UNMERGED sagt es diesem Rechner; ohne Vermerk, wenn "Deren" denselben Inhalt trägt. Das
	 * gilt auch auf dem geräumten Sitz: Anders als {@link #saleOnCancelledSeat} ohne Spur setzt die Auflösung hier keinen
	 * Inhalt ohne Kennung als neuen Verkauf hin.</li>
	 * <li>Nur "Meine" hat etwas hingesetzt: ein neuer Verkauf auf dem geräumten Sitz, er gilt. Ist "Meine" unlesbar
	 * (KARV-210), bleibt es wie ohne "Meine", mit dem Vermerk UNMERGED; so auch ohne Spur ({@link #saleOnCancelledSeat}).
	 * Er geht einem Vermerk der Tabelle vor (etwa DELETE_WINS an die andere Seite, die die Buchung geändert hat).</li>
	 * <li>Beide Seiten haben je etwas anderes hingesetzt (KARV-201), etwa weil beide die Buchung der Basis storniert und
	 * den Sitz neu verkauft haben (E1): Regel 3 wie ohne Spur, {@link #doubleSale Doppelverkauf}, mit einer unlesbaren
	 * "Meine" UNMERGED. Nur für eine Buchung, die dieser Rechner hier selbst hingesetzt hat
	 * ({@link BookingTrail#placedByOwn}): Ist "Meine" eine verlorene Auflösung, trägt sie sonst die Buchung der anderen
	 * Seite, und die lebte "ohne Platz" wieder auf, obwohl jene sie inzwischen ersetzt hat; dann bleibt "Deren".</li>
	 * <li>Beide Seiten tragen hier dieselbe neue Buchung: "Deren". Hat dieser Rechner sie hier selbst hingesetzt
	 * ({@link BookingTrail#placedByOwn}), kommen die Zahlungen von "Meine" dazu ({@link #withPaymentsOfMine}, KARV-199); eine
	 * Zahlung, die beide verschieden tragen, steht im Vermerk FIELDS. Hat er sie hier nicht selbst hingesetzt (die Spitze
	 * der verlorenen Strecke trägt sie nur aus einer Auflösung), kommen sie nicht dazu: Eine Zahlung, die die andere Seite
	 * inzwischen entfernt hat, lebte sonst wieder auf.</li>
	 * </ul>
	 */
	private static Resolution undecided(ConflictInput input, Set<String> decided) {
		Version mine = input.mine();
		Version theirs = input.theirs();
		boolean theirsPlaced = placed(theirs, decided);
		Resolution withoutMine = new Resolution(theirsPlaced ? theirs.payload() : null, !theirsPlaced, List.of(), null);
		if (!placed(mine, decided)) {
			return withoutMine;
		}
		String mineId = idOf(mine);
		if (mineId == null) {
			return PolicyRules.sameContent(mine, theirs) ? withoutMine : unmergedWithout(input, withoutMine);
		}
		if (!theirsPlaced) {
			// eine unlesbare "Meine" (KARV-210) setzt die Auflösung nicht hin; das Ergebnis der Tabelle bleibt
			return PolicyRules.isReadable(input, mine) ? new Resolution(mine.payload(), false, List.of(), null)
					: unmergedWithout(input, withoutMine);
		}
		if (!BookingTrail.placedByOwn(input, mineId)) {
			return withoutMine;
		}
		if (mineId.equals(idOf(theirs))) {
			return PolicyRules.isReadable(input, mine) && PolicyRules.isReadable(input, theirs) ? withPaymentsOfMine(input)
					: withoutMine;
		}
		return PolicyRules.isReadable(input, mine) ? doubleSale(input, mineId) : unmergedWithout(input, withoutMine);
	}

	/**
	 * "Deren" mit den Zahlungen beider Seiten, die dieselbe Buchung tragen (KARV-199): verglichen je Zahlung ohne Basis,
	 * denn die Basis war eine andere Buchung. Alle übrigen Felder bleiben "Deren", auch wenn "Meine" abweicht.
	 */
	private static Resolution withPaymentsOfMine(ConflictInput input) {
		ObjectNode theirs = input.theirs().payload();
		ObjectNode mine = theirs.deepCopy();
		FieldMerge.copyFields(mine, input.mine().payload(), FieldGroups.booking().get(FieldGroups.PAYMENT));
		return PolicyRules.fromMerge(input, FieldGroups.booking(), mergeBooking(null, mine, theirs));
	}

	/**
	 * Das Ergebnis ohne "Meine" mit dem Vermerk UNMERGED an diesen Rechner. Anders als {@link PolicyRules#unmerged} bleibt
	 * nicht unbedingt "Deren", sondern was ohne "Meine" gilt: Trägt "Deren" eine entschiedene Buchung, lebte sie sonst
	 * wieder auf.
	 */
	private static Resolution unmergedWithout(ConflictInput input, Resolution withoutMine) {
		return new Resolution(withoutMine.payload(), withoutMine.deleted(), List.of(), PolicyRules.unmerged(input).note());
	}

	/**
	 * Ob die Seite auf der Einheit etwas hingesetzt hat, das die Spur nicht entschieden hat: Inhalt, der keine der
	 * entschiedenen Buchungen ist. Inhalt ohne lesbare Kennung zählt dazu (KARV-205): Er ist keine von ihnen, und eine
	 * Seite, die ihn trägt, hat den Sitz nicht geräumt.
	 */
	private static boolean placed(Version side, Set<String> decided) {
		String id = idOf(side);
		return !side.deleted() && (id == null || !decided.contains(id));
	}

	/**
	 * "Gleich" ({@link PolicyRules#equal}), ohne die {@linkplain #removedPayments entfernten Zahlungen}: Gleicht "Meine" einer
	 * abgesenkten Basis, kann sie trotzdem eine Zahlung entfernt haben, die erst nach dieser Basis dazukam (KARV-199).
	 */
	private static Resolution equal(ConflictInput input) {
		Resolution equal = PolicyRules.equal(input);
		if (equal == null || equal.deleted()) {
			return equal;
		}
		return new Resolution(FieldMerge.withoutPayments(equal.payload(), removedPayments(input)), false, List.of(), null);
	}

	/**
	 * Der Dreiwegevergleich von Regel 4. Baut die Absicht einer Seite auf einer Auflösung auf (KARV-98, Spec Abschnitt 1b),
	 * rechnet er gegen deren Inhalt; sonst gälte eine Änderung, die die Seite schon vor der Auflösung machte und danach
	 * weiterführte, als Konflikt gegen sich selbst, und das Ergebnis hinge davon ab, wer auflöst. Die andere Seite gilt dann
	 * in einer Feldgruppe nur als geändert, wenn sie sich von ihrer Basis und von der Auflösung unterscheidet: Was ihr fehlt,
	 * weil sie älter ist als die Auflösung, hat sie nicht zurückgesetzt. Bauen beide auf verschiedenen Auflösungen auf,
	 * oder keine, bleibt es beim Vergleich gegen die Basis der Eingabe. Das gilt auch für die Zahlungen, wenn beide Seiten
	 * noch die Buchung der Basis tragen, die Auflösung aber eine andere ({@link #withPaymentsOfBase}). Vorher entfallen auf
	 * beiden Seiten die Zahlungen, die ein Nutzer nach dem gemeinsamen Stand entfernt hat ({@link #removedPayments}).
	 */
	private static FieldMerge.Result ruleFour(ConflictInput input) {
		ObjectNode base = PolicyRules.basePayload(input);
		Set<String> removed = removedPayments(input);
		ObjectNode mine = FieldMerge.withoutPayments(input.mine().payload(), removed);
		ObjectNode theirs = FieldMerge.withoutPayments(input.theirs().payload(), removed);
		String bookingId = idOf(input.base());
		if (bookingId == null || input.trail().isEmpty()) {
			return mergeBooking(base, mine, theirs);
		}
		Version own = BookingTrail.of(input, bookingId, input.unit(), input.base().id(), true).after();
		Version foreign = BookingTrail.of(input, bookingId, input.unit(), input.base().id(), false).after();
		Version after = own != null ? own : foreign;
		if (after == null || after.deleted() || own != null && foreign != null && !own.id().equals(foreign.id())) {
			return mergeBooking(base, mine, theirs);
		}
		ObjectNode resolved = after.payload();
		if (bookingId.equals(idOf(input.mine())) && !bookingId.equals(idOf(after))) {
			resolved = withPaymentsOfBase(resolved, base);
		}
		if (own == null) {
			mine = unchangedTaken(mine, base, resolved);
		} else if (foreign == null) {
			theirs = unchangedTaken(theirs, base, resolved);
		}
		return mergeBooking(resolved, mine, theirs);
	}

	/**
	 * Die Zahlungen, die eine Seite entfernt hat, obwohl der Vergleich gegen die Basis sie für neu hält (KARV-199). Verliert
	 * eine Auflösung, senkt der Speicher die Basis unter die Änderungen, die sie zusammengeführt hat (KARV-98): Eine Zahlung
	 * daraus fehlt der Basis und käme von der Seite, die sie noch trägt, ohne Vermerk zurück. Der jüngste gemeinsame Stand
	 * beider Seiten ist aber das Glied der Kette, auf dem die Strecke aufbaut. Eine Zahlung dieses Glieds gilt nur als
	 * entfernt, wenn alles davon stimmt; sonst bleibt sie, denn eine Zahlung zu viel ist sichtbar, eine fehlende nicht:
	 * <ul>
	 * <li>Eine Seite trägt sie nicht mehr, und die andere hat sie seit dem Glied in jeder Version unverändert.</li>
	 * <li>Auf beiden Seiten baut jede Version auf der davor auf und trägt dieselbe Buchung. Dazwischen liegt also kein
	 * Storno, kein Umzug und keine beschädigte Version.</li>
	 * <li>Eine Nutzer-Version hat sie ihrem Vorgänger weggenommen ({@link #userEdits}). Dass sie nur einer Auflösung fehlt,
	 * genügt nicht.</li>
	 * </ul>
	 * Beginnt die Strecke mit einer Nutzer-Version, ist das Glied die Basis selbst und steht nicht in der Kette seit ihr:
	 * Dann ist das Ergebnis leer.
	 */
	private static Set<String> removedPayments(ConflictInput input) {
		VersionId sharedId = input.stretch().get(0).firstParent();
		List<Version> chain = input.chainSinceBase();
		int shared = 0;
		while (shared < chain.size() && !chain.get(shared).id().equals(sharedId)) {
			shared++;
		}
		if (shared == chain.size()) {
			return Set.of();
		}
		List<Version> foreign = chain.subList(shared, chain.size());
		List<Version> own = new ArrayList<>(List.of(chain.get(shared)));
		own.addAll(input.stretch());
		String bookingId = idOf(chain.get(shared));
		if (bookingId == null || !unbroken(own, bookingId) || !unbroken(foreign, bookingId)) {
			return Set.of();
		}
		return FieldMerge.removedPayments(PolicyRules.basePayload(input), payloads(own), payloads(foreign),
				userEdits(input, bookingId));
	}

	/** Ob jede Version auf der davor aufbaut und alle diese Buchung tragen, keine davon inhaltlich zu neu. */
	private static boolean unbroken(List<Version> versions, String bookingId) {
		for (int i = 0; i < versions.size(); i++) {
			if (versions.get(i).newerContent() || !bookingId.equals(idOf(versions.get(i)))
					|| i > 0 && !versions.get(i - 1).id().equals(versions.get(i).firstParent())) {
				return false;
			}
		}
		return true;
	}

	private static List<ObjectNode> payloads(List<Version> versions) {
		return versions.stream().map(Version::payload).toList();
	}

	/**
	 * Was Nutzer an dieser Buchung in dieser Einheit geändert haben: je Nutzer-Version der Inhalt ihres Vorgängers und ihr
	 * eigener. Auch Versionen neben der Kette zählen: Die Entfernung kann in einer Auflösung aufgegangen sein. Ein Vorgänger,
	 * den die Eingabe nicht enthält (eine Auflösung neben Kette und Strecke), belegt nichts.
	 */
	private static List<FieldMerge.Edit> userEdits(ConflictInput input, String bookingId) {
		Map<VersionId, Version> known = new LinkedHashMap<>();
		input.chainSinceBase().forEach(version -> known.put(version.id(), version));
		input.stretch().forEach(version -> known.put(version.id(), version));
		TrailUnit here = input.trail().get(input.unit());
		if (here != null) {
			here.versions().forEach(version -> known.put(version.id(), version));
		}
		List<FieldMerge.Edit> edits = new ArrayList<>();
		for (Version version : known.values()) {
			Version parent = version.firstParent() == null ? null : known.get(version.firstParent());
			if (!version.marks().resolution() && bookingId.equals(idOf(version)) && bookingId.equals(idOf(parent))) {
				edits.add(new FieldMerge.Edit(parent.payload(), version.payload()));
			}
		}
		return edits;
	}

	/**
	 * Eine Kopie von {@code resolved} mit Buchungs-ID und Zahlungen von {@code base} (KARV-199): Eine Auflösung, die eine
	 * andere Buchung auf den Sitz setzte, sagt über die Zahlungen an der Buchung der Basis nichts.
	 */
	private static ObjectNode withPaymentsOfBase(ObjectNode resolved, ObjectNode base) {
		ObjectNode copy = resolved.deepCopy();
		FieldMerge.copyFields(copy, base, List.of(ConflictInput.BOOKING_ID));
		FieldMerge.copyFields(copy, base, FieldGroups.booking().get(FieldGroups.PAYMENT));
		return copy;
	}

	/**
	 * Eine Kopie von {@code side}, in der jede Feldgruppe, die sie gegenüber {@code base} nicht änderte, die von
	 * {@code resolved} ist; bei den Zahlungen gilt das je Zahlung, auch für eine, die erst die Auflösung ergänzte.
	 */
	private static ObjectNode unchangedTaken(ObjectNode side, ObjectNode base, ObjectNode resolved) {
		return mergeBooking(base, resolved, side).merged();
	}

	/**
	 * Beide Seiten haben die Buchung hierher umgezogen (E6): Dreiwegevergleich von "Meine" und "Deren" gegen die Basis an
	 * der Quelle, deren Platz als der von "Deren" gilt (der Umzug selbst ist kein Unterschied). Trägt eine Seite die Buchung
	 * hier nicht, gilt "Deren".
	 */
	private static FieldMerge.Result sameArrival(ConflictInput input, String bookingId, Version base) {
		Version mine = input.mine();
		Version theirs = input.theirs();
		if (!bookingId.equals(idOf(mine)) || !bookingId.equals(idOf(theirs))) {
			return new FieldMerge.Result(theirs.payload(), List.of());
		}
		return mergeBooking(withPlaceOf(base.payload(), theirs.payload()), mine.payload(), theirs.payload());
	}

	/**
	 * Die Entscheidung für eine Buchung an ihrer Quelle, oder {@code null}, wenn keine Seite sie weggenommen hat. Inhalt
	 * ohne Kennung zählt nur neben einem Storno der anderen Seite als Storno ({@link BookingTrail#against}, KARV-209):
	 * Dann ist die Buchung ohnehin weg, und {@link #undecided} sagt diesem Rechner, was aus dem Inhalt wird. Hat die andere
	 * Seite die Buchung behalten oder umgezogen, nimmt ihn die Spur nicht als Storno; es entscheiden die Regeln ohne Spur.
	 */
	private static BookingFate fateAt(ConflictInput input, String bookingId, UnitKey source, Version base) {
		BookingTrail ownRead = BookingTrail.of(input, bookingId, source, base.id(), true);
		BookingTrail foreignRead = BookingTrail.of(input, bookingId, source, base.id(), false);
		BookingTrail own = ownRead.against(foreignRead);
		BookingTrail foreign = foreignRead.against(ownRead);
		if (!removed(own) && !removed(foreign)) {
			return null;
		}
		Boolean ownWins = BookingTrail.ownWinsAt(input, source, base.id());
		return BookingFate.decide(bookingId, source, base, own, foreign, ownWins, input.ownMachineId(),
				BookingTrail.freeFor(input, source, bookingId), parkedUnchanged(input, bookingId, source, base));
	}

	/**
	 * Ob eine Auflösung die Buchung in ihrer Einheit {@code _<ID>} geparkt und seitdem niemand sie geändert hat (E13,
	 * KARV-124): Die Einheit lebt mit der Fassung der Basis an der Quelle, bis auf die Gruppe "Platz". Nicht, wenn die
	 * Quelle selbst {@code _<ID>} ist. Eine geänderte Kopie zählt nicht: Die Änderung kam nach dem Parken.
	 */
	private static boolean parkedUnchanged(ConflictInput input, String bookingId, UnitKey source, Version base) {
		UnitKey parked = BookingTrail.parkedUnit(source, bookingId);
		Sibling sibling = input.siblings().get(parked);
		return !parked.equals(source) && sibling != null && sibling.snapshot().carriesBooking(bookingId)
				&& sameExceptPlace(sibling.snapshot().payload(), base.payload());
	}

	/** Ob die Fassung bis auf die Gruppe "Platz" die der Basis ist. */
	static boolean sameExceptPlace(ObjectNode payload, ObjectNode base) {
		return withPlaceOf(payload, base).equals(base);
	}

	/** Eine Kopie von {@code payload} mit der Gruppe "Platz" von {@code placeFrom}. */
	private static ObjectNode withPlaceOf(ObjectNode payload, ObjectNode placeFrom) {
		ObjectNode copy = payload.deepCopy();
		FieldMerge.copyFields(copy, placeFrom, FieldGroups.booking().get(PLACE_GROUP));
		return copy;
	}

	private static boolean removed(BookingTrail trail) {
		return trail.kind() == BookingTrail.Kind.CANCELLED || trail.kind() == BookingTrail.Kind.ARRIVED
				|| trail.kind() == BookingTrail.Kind.FAILED;
	}

	/**
	 * Der Inhalt für einen anderen Träger auf seinem aktuellen Stand (wiederbelebt, wenn er gelöscht ist; als erste
	 * Version, wenn es ihn nicht gibt); {@code null}, wenn sein Stand den Inhalt schon hat.
	 */
	private static Change contentChange(ConflictInput input, UnitKey carrier, ObjectNode content) {
		Sibling sibling = input.siblings().get(carrier);
		UnitSnapshot current = sibling == null ? null : sibling.snapshot();
		if (current != null && current.isLive() && content.equals(current.payload())) {
			return null;
		}
		List<VersionId> parents = current != null && current.version() != null ? List.of(current.version())
				: List.of();
		return new Change(carrier, parents, content, false);
	}

	/**
	 * Ein Vermerk ohne Gegenseite (gescheiterter Umzug, geschrieben an seinem Ziel) bekommt die Version, die den Inhalt von
	 * "Deren" hier eingebracht hat.
	 */
	private static ConflictNote withOther(ConflictInput input, ConflictNote note) {
		if (note.other() != null) {
			return note;
		}
		Party other = Party.of(introducerOf(input, idOf(input.theirs()), input.theirs()));
		return new ConflictNote(note.kind(), note.affected(), other, note.fields(), note.moved(), note.place(),
				note.dropped());
	}

	/**
	 * Hat "Meine" keine Basis, ist "Deren" eine Löschung und trägt ein Glied der gültigen Kette davor dieselbe Buchung (ID)
	 * wie "Meine", ist "Meine" kein neuer Verkauf, sondern eine Änderung der stornierten Buchung (KARV-118): Ein neuer
	 * Verkauf bekommt immer eine neue Kennung. Der Rechner kannte die Buchung nur abgeleitet, ohne ihre Version, etwa
	 * versetzt von einem fremden Wechsel der Bestuhlung, und sein Speichern legte eine Erstfassung an. Dann gilt das älteste
	 * solche Glied als Basis, die Kette beginnt nach ihm, und die Löschung gewinnt mit Vermerk; sonst gälte "Meine" als
	 * neuer Verkauf ({@link #saleOnCancelledSeat}), und das Storno ginge still verloren.
	 * <p>
	 * Gegen eine lebende Erstfassung derselben Buchung gilt das nicht: Welche Seite dort etwas geändert hat, lässt sich ohne
	 * gemeinsame Basis nicht sagen (beide setzen etwa dieselbe Buchung nach einem Hallenwechsel um), es bleibt beim
	 * Feldkonflikt. Eine unlesbare "Meine" bleibt bei {@link #saleOnCancelledSeat} (UNMERGED): Wiederherstellen ließe sie
	 * sich ohnehin nicht.
	 */
	private static ConflictInput withBaseFromChain(ConflictInput input) {
		String bookingId = idOf(input.mine());
		if (input.base() != null || !input.theirs().deleted() || bookingId == null) {
			return input;
		}
		List<Version> chain = input.chainSinceBase();
		for (int i = 0; i < chain.size(); i++) {
			if (bookingId.equals(idOf(chain.get(i)))) {
				// erst bei einem Treffer lesen: ohne ihn bleibt es ohnehin bei saleOnCancelledSeat
				if (!PolicyRules.isReadable(input, input.mine())) {
					return input;
				}
				return new ConflictInput(input.unit(), chain.get(i), input.mine(), input.theirs(),
						chain.subList(i + 1, chain.size()), input.ownMachineId(), input.siblings(), input.stretch(),
						input.trail());
			}
		}
		return input;
	}

	/**
	 * Der Dreiwegevergleich zweier Fassungen einer Buchung ({@link FieldMerge#merge} mit {@link FieldGroups#booking()}).
	 *
	 * @param base der Inhalt der Basis; {@code null} gilt als leeres Objekt
	 */
	static FieldMerge.Result mergeBooking(ObjectNode base, ObjectNode mine, ObjectNode theirs) {
		return FieldMerge.merge(base, mine, theirs, FieldGroups.booking());
	}

	/**
	 * Trägt die Felder von {@code change} per Dreiwegevergleich gegen {@code base} auf {@code keeper} über: Die Gruppe
	 * "Platz" bleibt die von {@code keeper}, bei strittigen Gruppen gilt {@code keeper} ({@link #mergeBooking}).
	 *
	 * @param base der Inhalt der Basis; {@code null} gilt als leeres Objekt
	 */
	static FieldMerge.Result carryOnto(ObjectNode base, ObjectNode change, ObjectNode keeper) {
		return mergeBooking(base, withPlaceOf(change, keeper), keeper);
	}

	/** Der Konflikt der Gruppe "Platz" zwischen zwei Fassungen der Buchung (je die Felder der Gruppe als Kopie). */
	static FieldConflict placeConflict(ObjectNode mine, ObjectNode theirs) {
		List<String> place = FieldGroups.booking().get(PLACE_GROUP);
		return new FieldConflict(PLACE_GROUP, FieldMerge.slice(mine, place), FieldMerge.slice(theirs, place));
	}

	/** Die Löschung einer Geschwister-Einheit auf ihrem aktuellen Stand. */
	private static Change deletionOf(UnitSnapshot sibling) {
		return new Change(sibling.unit(), List.of(sibling.version()), null, true);
	}

	/**
	 * Regel 2 nur für dieselbe Buchung (Ruling R23): "Deren" ist eine Löschung, "Meine" aber nicht die Buchung der Basis
	 * (andere Buchungs-ID, oder keine Basis): "Meine" ist ein neuer Verkauf auf dem Sitz, den "Deren" storniert oder frei
	 * gemacht hat. Die Stornierung trifft ihn nicht; "Meine" gilt ohne Vermerk. Ist "Meine" unlesbar, bleibt die Löschung
	 * mit dem Vermerk UNMERGED.
	 *
	 * @return die Auflösung, oder {@code null}, wenn "Deren" nicht gelöscht ist oder "Meine" die Buchung der Basis trägt
	 */
	private static Resolution saleOnCancelledSeat(ConflictInput input) {
		Version mine = input.mine();
		if (!input.theirs().deleted() || mine.deleted()) {
			return null;
		}
		String bookingId = idOf(input.base());
		if (bookingId != null && bookingId.equals(idOf(mine))) {
			return null;
		}
		if (!PolicyRules.isReadable(input, mine)) {
			return PolicyRules.unmerged(input);
		}
		return new Resolution(mine.payload(), false, List.of(), null);
	}

	/**
	 * Ob "Deren" dieselbe Buchung ist wie die Basis (gleiche Buchungs-ID); nur dann darf eine eigene Stornierung sie
	 * löschen. Ein unlesbares "Deren" ist es nicht.
	 */
	private static boolean isSameBooking(ConflictInput input, Version theirs) {
		String bookingId = idOf(input.base());
		return bookingId != null && PolicyRules.isReadable(input, theirs) && bookingId.equals(idOf(theirs));
	}

	/**
	 * "Meine" ist eine Stornierung, "Deren" aber nicht dieselbe Buchung (sonst hätte Regel 2 gegriffen): Auf dem Sitz steht
	 * inzwischen eine andere Buchung, die die Stornierung nicht trifft; sie bleibt ohne Vermerk. Ist "Deren" unlesbar, ist
	 * das nicht zu entscheiden: "Deren" bleibt, der Vermerk UNMERGED sagt es diesem Rechner.
	 *
	 * @return die Auflösung, oder {@code null}, wenn "Meine" nicht gelöscht ist
	 */
	private static Resolution cancelledAnotherBooking(ConflictInput input) {
		if (!input.mine().deleted()) {
			return null;
		}
		if (!PolicyRules.isReadable(input, input.theirs())) {
			return PolicyRules.unmerged(input);
		}
		return new Resolution(input.theirs().payload(), false, List.of(), null);
	}

	/**
	 * Regel 3, beide Seiten mit Inhalt, entschieden danach, wer die Buchung der Basis trägt (Ruling R25). Gespeichert wird
	 * je Event; "x stornieren und y verkaufen" oder "x verschieben und y verkaufen" in einem Speichervorgang schreibt den
	 * Sitz ohne Löschversion von x auf y.
	 * <ul>
	 * <li>Ist "Meine" unlesbar, lässt sich nichts verschieben oder übertragen: "Deren" bleibt, Vermerk UNMERGED.</li>
	 * <li>"Deren" unlesbar oder gesperrt (K1): {@link #doubleSale Doppelverkauf}.</li>
	 * <li>Gleiche Buchungs-ID: {@code null}, Regel 4.</li>
	 * <li>"Meine" trägt die Buchung der Basis, "Deren" hat sie ersetzt: {@link #replacedByTheirs}.</li>
	 * <li>"Deren" trägt die Buchung der Basis, "Meine" hat sie ersetzt: {@link #replacedByMine}.</li>
	 * <li>Keine Seite trägt sie (keine Basis, oder beide haben sie durch verschiedene neue Buchungen ersetzt):
	 * Doppelverkauf.</li>
	 * </ul>
	 *
	 * @return die Auflösung, oder {@code null} bei derselben Buchung auf beiden Seiten (Regel 4)
	 */
	private static Resolution otherBooking(ConflictInput input) {
		Version mine = input.mine();
		Version theirs = input.theirs();
		String mineId = idOf(mine);
		if (mineId == null || !PolicyRules.isReadable(input, mine)) {
			return PolicyRules.unmerged(input);
		}
		if (!PolicyRules.isReadable(input, theirs)) {
			return doubleSale(input, mineId);
		}
		String theirsId = idOf(theirs);
		if (mineId.equals(theirsId)) {
			return null;
		}
		String bookingId = idOf(input.base());
		if (mineId.equals(bookingId)) {
			return replacedByTheirs(input, bookingId, theirsId);
		}
		if (bookingId != null && bookingId.equals(theirsId)) {
			return replacedByMine(input, bookingId);
		}
		return doubleSale(input, mineId);
	}

	/**
	 * "Deren" hat die Buchung der Basis auf dem Sitz durch eine andere ersetzt, "Meine" hat sie geändert, und die
	 * Umzugsspur hat das nicht entschieden ({@link #moves}): Eine Auflösung hat die Buchung weggesetzt (Doppelverkauf, dann
	 * speicherte dieser Rechner auf seinem alten Stand weiter), oder eine Version auf der Spur ist unlesbar. Der Sitz behält
	 * "Deren". Lebt die Buchung in einer Geschwister-Einheit, geht die eigene Änderung dorthin ({@link #transfer}, betroffen
	 * bei strittigen Gruppen ist dieser Rechner); sonst gilt die Stornierung: Vermerk DELETE_WINS an diesen Rechner, die
	 * eigene Fassung bleibt zum Wiederherstellen.
	 */
	private static Resolution replacedByTheirs(ConflictInput input, String bookingId, String theirsId) {
		Version theirs = input.theirs();
		Version replacement = introducerOf(input, theirsId, theirs);
		UnitSnapshot copy = carrierOf(input, bookingId);
		if (copy != null) {
			return transfer(input, theirs.payload(), copy, input.mine().payload(), input.ownMachineId(),
					Party.of(replacement), input.mine().id());
		}
		Version deletion = PolicyRules.introducerOr(input.chainSinceBase(), Version::deleted, replacement);
		ConflictNote note = ConflictNote.deleteWins(input.ownMachineId(), Party.of(deletion), input.mine().id());
		return new Resolution(theirs.payload(), false, List.of(), note);
	}

	/**
	 * Eine Geschwister-Einheit, deren Stand die Buchung trägt (bei mehreren, was nicht vorkommen sollte, die erste nach
	 * Pfad); {@code null}, wenn keine.
	 */
	private static UnitSnapshot carrierOf(ConflictInput input, String bookingId) {
		UnitSnapshot found = null;
		for (Sibling sibling : input.siblings().values()) {
			UnitSnapshot snapshot = sibling.snapshot();
			if (snapshot.carriesBooking(bookingId)
					&& (found == null || snapshot.unit().relativePath().compareTo(found.unit().relativePath()) < 0)) {
				found = snapshot;
			}
		}
		return found;
	}

	/**
	 * Überträgt eine Änderung der Buchung auf ihre Kopie in einer anderen Einheit, statt sie zu verwerfen: Dreiwegevergleich
	 * gegen die Basis mit {@code change} auf der einen und der Kopie auf der anderen Seite; die Gruppe "Platz" bleibt die der
	 * Kopie, bei strittigen Gruppen gilt die Kopie. Ergibt das einen anderen Inhalt, bekommt die Kopie eine neue Version auf
	 * ihrem aktuellen Stand. Strittige Gruppen kommen in einen Vermerk FIELDS mit {@code moved} = Einheit der Kopie.
	 *
	 * @param payload  die Fassung der Einheit selbst
	 * @param copy     die Kopie
	 * @param change   der Inhalt, dessen Änderung übertragen wird
	 * @param affected der Rechner, dessen Änderung bei strittigen Gruppen weicht
	 * @param other    die Gegenseite des Vermerks
	 * @param dropped  die Version mit der weichenden Änderung
	 */
	private static Resolution transfer(ConflictInput input, ObjectNode payload, UnitSnapshot copy, ObjectNode change,
			String affected, Party other, VersionId dropped) {
		FieldMerge.Result result = carryOnto(PolicyRules.basePayload(input), change, copy.payload());
		List<Change> extra = result.merged().equals(copy.payload()) ? List.of()
				: List.of(new Change(copy.unit(), List.of(copy.version()), result.merged(), false));
		ConflictNote note = result.conflicts().isEmpty() ? null
				: ConflictNote.ofFields(affected, other, result.conflicts(), copy.unit(), dropped);
		return new Resolution(payload, false, extra, note);
	}

	/**
	 * Die Version, die die Buchung mit dieser ID in die Kette seit der Basis eingebracht hat
	 * ({@link PolicyRules#introducerOr}); ohne ID oder ohne solche Version {@code fallback}.
	 */
	private static Version introducerOf(ConflictInput input, String bookingId, Version fallback) {
		return bookingId == null ? fallback
				: PolicyRules.introducerOr(input.chainSinceBase(), version -> bookingId.equals(idOf(version)), fallback);
	}

	/**
	 * "Meine" hat die Buchung der Basis auf dem Sitz durch eine andere ersetzt, "Deren" hat sie geändert, und die
	 * Umzugsspur hat das nicht entschieden ({@link #moves}). Der Sitz behält "Meine". Lebt die Buchung in einer
	 * Geschwister-Einheit, geht die Änderung von "Deren" dorthin ({@link #transfer}, betroffen bei strittigen Gruppen ist der
	 * Rechner von "Deren"); sonst gilt die Stornierung: Vermerk DELETE_WINS an den Rechner von "Deren", wenn er sie
	 * gegenüber der Basis geändert hatte.
	 */
	private static Resolution replacedByMine(ConflictInput input, String bookingId) {
		Version mine = input.mine();
		Version theirs = input.theirs();
		UnitSnapshot copy = carrierOf(input, bookingId);
		if (copy != null) {
			return transfer(input, mine.payload(), copy, theirs.payload(), theirs.machine(), Party.of(mine), theirs.id());
		}
		ConflictNote note = PolicyRules.sameContent(theirs, input.base()) ? null
				: ConflictNote.deleteWins(theirs.machine(), Party.of(mine), theirs.id());
		return new Resolution(mine.payload(), false, List.of(), note);
	}

	/**
	 * Doppelverkauf: Der Sitz behält "Deren" unangetastet. "Meine" wird als neue Einheit {@code _<meine ID>} geschrieben,
	 * mit allen Kundendaten, aber "ohne Platz": {@code unassigned}, Sitz-ID, Reihe, Tisch und Sitz geleert wie bei einer
	 * neuen Buchung. Sonst ordnete {@code BookingSync} den Sitz je nach Reihenfolge der Verlierer-Buchung zu, und sobald er
	 * frei wird, setzte es sie still dorthin zurück. Der bisherige Platz steht nur im Vermerk DOUBLE_SALE.
	 * <p>
	 * Der Schlüssel {@code _<ID>} ist fest, damit eine Wiederholung nach einem Absturz dieselbe Einheit trifft. Ist sie
	 * schon gelöscht (die Buchung stand früher ohne Platz und wurde von dort zugewiesen), baut die neue Version auf der
	 * Löschung auf; eine Erstversion übersprünge die Auflösung, weil die Einheit schon Versionen hat. Lebt {@code _<ID>}
	 * schon, entsteht keine zweite Fassung darauf (der eigene Inhalt steht nur noch in "Meine"). Ein Umzug der Buchung
	 * hierher kommt hier nicht an: Ihn entscheidet {@link #moves} (KARV-93); hierher gelangen nur zwei verschiedene neue
	 * Verkäufe auf demselben Sitz, mit Spur über {@link #undecided}.
	 * <p>
	 * Ist die Einheit selbst schon {@code _<ID>}, kann die Buchung nicht weiter ausweichen: "Deren" bleibt, Vermerk UNMERGED.
	 */
	private static Resolution doubleSale(ConflictInput input, String mineId) {
		Version mine = input.mine();
		Version theirs = input.theirs();
		UnitKey unit = input.unit();
		UnitKey moved = UnitKey.unassignedBooking(unit.eventId(), unit.presentationId(), mineId);
		if (moved.equals(unit)) {
			return PolicyRules.unmerged(input);
		}
		Party other = Party.of(introducerOf(input, idOf(theirs), theirs));
		Sibling existing = input.siblings().get(moved);
		UnitSnapshot current = existing == null ? null : existing.snapshot();
		// das Parken nennt seine Quelle (KARV-98): Eine spätere Auflösung an der Quelle findet den Parkweg
		List<Change> extra = current != null && current.isLive() ? List.of()
				: List.of(withoutPlace(mine, moved, current).withMarks(VersionMarks.NONE.withMovedFrom(unit)));

		ConflictNote note = ConflictNote.doubleSale(input.ownMachineId(), other, moved,
				FieldMerge.slice(mine.payload(), PLACE), mine.id());
		return new Resolution(theirs.payload(), false, extra, note);
	}

	/**
	 * "Meine" als Einheit {@code _<ID>} "ohne Platz": mit allen Kundendaten, {@code unassigned}, Sitz-ID, Reihe, Tisch und
	 * Sitz geleert wie bei einer neuen Buchung; als Nachfolger ihres aktuellen Stands, wenn sie schon einen hat.
	 */
	private static Change withoutPlace(Version mine, UnitKey moved, UnitSnapshot current) {
		List<VersionId> parents = current != null && current.version() != null ? List.of(current.version()) : List.of();
		return new Change(moved, parents, withoutPlace(mine.payload()), false);
	}

	/** Eine Kopie der Buchung "ohne Platz": {@code unassigned}, Sitz-ID, Reihe, Tisch und Sitz geleert. */
	static ObjectNode withoutPlace(ObjectNode booking) {
		ObjectNode withoutPlace = booking.deepCopy();
		withoutPlace.put(UNASSIGNED, true);
		withoutPlace.putNull(SEAT_ID);
		withoutPlace.put(ROW_LABEL, "");
		withoutPlace.put(TABLE_NUMBER, 0);
		withoutPlace.put(SEAT_NUMBER, 0);
		return withoutPlace;
	}

	/** Die Buchungs-ID einer Version mit Inhalt; {@code null} ohne Version, bei einer Löschung oder ohne ID. */
	static String idOf(Version version) {
		return version == null || version.deleted() ? null : ConflictInput.bookingIdOf(version.payload());
	}
}
