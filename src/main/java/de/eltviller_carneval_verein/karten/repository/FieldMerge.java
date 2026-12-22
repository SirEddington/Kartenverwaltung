package de.eltviller_carneval_verein.karten.repository;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import de.eltviller_carneval_verein.karten.store.ConflictInput;
import de.eltviller_carneval_verein.karten.store.ConflictNote.FieldConflict;
import de.eltviller_carneval_verein.karten.store.Version;

/**
 * Der Dreiwegevergleich zweier Stände einer Einheit gegen ihre gemeinsame Basis, je {@link FieldGroups Feldgruppe}.
 * <p>
 * Ein fehlendes Feld und ein Feld mit dem Wert {@code null} gelten als gleich. Die Strategien arbeiten auf JSON und
 * kennen weder Modell noch Repository; alle Methoden sind zustandslos.
 */
final class FieldMerge {

	/**
	 * Das Ergebnis des Zusammenführens.
	 *
	 * @param merged    der zusammengeführte Inhalt (eine neue Kopie)
	 * @param conflicts die Gruppen, in denen beide Seiten verschieden geändert haben, mit den Gruppenfeldern beider
	 *                  Seiten; in der zusammengeführten Fassung gilt dort der Stand von "Deren", bei den Zahlungen
	 *                  verschiedener Buchungen der der geltenden Buchung
	 */
	record Result(ObjectNode merged, List<FieldConflict> conflicts) {
	}

	private FieldMerge() {
	}

	/**
	 * Führt {@code mine} und {@code theirs} gegen {@code base} zusammen. Je Gruppe gilt: Hat nur eine Seite die Gruppe
	 * gegenüber der Basis geändert, gilt diese; sind beide gleich, ist es kein Konflikt; sonst gilt {@code theirs}, und
	 * die Gruppe kommt als Konflikt in das Ergebnis. Eine Gruppe wird nie gemischt. Ein Feld, das keine Gruppe kennt,
	 * bildet eine eigene Gruppe mit seinem Namen. Die Eingaben bleiben unverändert.
	 * <p>
	 * Ausnahme ist die Liste der Zahlungen ({@link FieldGroups#listKey}, KARV-199): Haben beide Seiten sie verschieden
	 * geändert, gilt dieselbe Regel je Zahlung statt für die Liste ({@link #mergeEntries}); strittig ist dann nur die
	 * einzelne Zahlung, als Gruppe {@link FieldGroups#entryGroup}. Zahlungen verschiedener Buchungen gelten nie als
	 * gleich, denn die Kennung {@code v1} hat jede umgewandelte Buchung ({@link #sameGroup}):
	 * <ul>
	 * <li>Ist nur die Basis eine andere Buchung, zählt sie als Stand ohne Zahlungen: Jede Zahlung beider Seiten ist neu
	 * und bleibt.</li>
	 * <li>Sind {@code mine} und {@code theirs} verschiedene Buchungen, geht die Liste mit der Buchung, deren Kennung das
	 * Ergebnis trägt, nie gemischt ({@link #paymentsOfTheWinner}).</li>
	 * <li>Hat eine der beiden Seiten keine lesbare Kennung, sind nur zwei Listen ohne Einträge gleich; sonst ist die ganze
	 * Liste strittig, wenn beide Seiten sie gegenüber der Basis geändert haben.</li>
	 * </ul>
	 *
	 * @param base   der Stand, auf dem beide Seiten aufbauen; {@code null} gilt als leeres Objekt
	 * @param groups Gruppenname auf Feldnamen, etwa {@link FieldGroups#booking()}
	 */
	static Result merge(ObjectNode base, ObjectNode mine, ObjectNode theirs, Map<String, List<String>> groups) {
		Objects.requireNonNull(mine, "mine");
		Objects.requireNonNull(theirs, "theirs");
		ObjectNode before = orEmpty(base);

		ObjectNode merged = theirs.deepCopy();
		List<FieldConflict> conflicts = new ArrayList<>();
		for (Map.Entry<String, List<String>> group : withUnknownFields(groups, before, mine, theirs).entrySet()) {
			List<String> fields = group.getValue();
			String key = entryKey(groups, group.getKey());
			if (key != null && otherBooking(mine, theirs)) {
				paymentsOfTheWinner(merged, conflicts, group, key, before, mine, theirs);
				continue;
			}
			if (sameGroup(mine, theirs, fields, key) || sameGroup(mine, before, fields, key)) {
				continue; // beide gleich, oder nur "Deren" hat geändert: "Deren" gilt, und die Kopie hat sie schon
			}
			if (sameGroup(theirs, before, fields, key)) {
				copyFields(merged, mine, fields);
			} else if (key == null || !mergeEntries(merged, conflicts, group, key, before, mine, theirs)) {
				conflicts.add(new FieldConflict(group.getKey(), slice(mine, fields), slice(theirs, fields)));
			}
		}
		return new Result(merged, List.copyOf(conflicts));
	}

	/**
	 * Der Schlüssel der Einträge, wenn die Gruppe aus genau einer Liste mit Schlüssel besteht
	 * ({@link FieldGroups#listKey}); sonst {@code null}, auch bei einem Feld, das keine Gruppe kennt.
	 */
	private static String entryKey(Map<String, List<String>> groups, String group) {
		List<String> fields = groups.get(group);
		return fields != null && fields.size() == 1 ? FieldGroups.listKey(fields.get(0)).orElse(null) : null;
	}

	/**
	 * Ob beide Stände in der Gruppe übereinstimmen. Bei einer Liste mit Schlüssel ({@code key} gesetzt) gilt das für zwei
	 * Listen ohne Einträge immer, sonst nur zwischen Ständen derselben Buchung.
	 */
	private static boolean sameGroup(ObjectNode a, ObjectNode b, List<String> fields, String key) {
		if (key == null) {
			return same(a, b, fields);
		}
		String field = fields.get(0);
		return hasNoEntries(a, field) && hasNoEntries(b, field) || sameBooking(a, b) && same(a, b, fields);
	}

	private static boolean hasNoEntries(ObjectNode node, String field) {
		JsonNode list = valueOf(node, field);
		return list == null || list.isArray() && list.isEmpty();
	}

	/**
	 * Die Zahlungen, wenn "Meine" und "Deren" verschiedene Buchungen sind: Es gilt die ganze Liste der Seite, deren
	 * Buchungs-ID das Ergebnis trägt. Das ist wie beim Feld der ID "Meine", wenn "Deren" noch die Buchung der Basis ist,
	 * sonst "Deren". Strittig ist die Gruppe als Ganzes, wenn die weichende Seite die Zahlungen der Buchung der Basis
	 * geändert hat oder wenn sie eine andere Buchung mit Zahlungen ist.
	 */
	private static void paymentsOfTheWinner(ObjectNode merged, List<FieldConflict> conflicts,
			Map.Entry<String, List<String>> group, String key, ObjectNode base, ObjectNode mine, ObjectNode theirs) {
		List<String> fields = group.getValue();
		boolean mineWins = sameBooking(theirs, base);
		if (mineWins) {
			copyFields(merged, mine, fields);
		}
		ObjectNode loser = mineWins ? theirs : mine;
		boolean changed = sameBooking(loser, base) ? !sameGroup(loser, base, fields, key)
				: !hasNoEntries(loser, fields.get(0));
		if (changed) {
			conflicts.add(new FieldConflict(group.getKey(), slice(mine, fields), slice(theirs, fields)));
		}
	}

	/**
	 * Führt eine Gruppe aus genau einem Listenfeld mit Schlüssel je Eintrag zusammen. Je Kennung gilt wie bei einer Gruppe:
	 * Hat nur eine Seite den Eintrag geändert, ergänzt oder entfernt, gilt diese; sind beide gleich, ist es kein Konflikt;
	 * sonst gilt "Deren" (der Eintrag oder sein Fehlen), und der Eintrag kommt als Konflikt in das Ergebnis. Die
	 * Reihenfolge ist auf jedem Rechner dieselbe: die Einträge der Basis wie dort, dann die neuen beider Seiten nach Datum
	 * (ohne Datum zuletzt), dann nach Kennung. Fehlt die Basis oder ist sie eine andere Buchung als die beiden Seiten,
	 * zählt sie als leere Liste: Alle Einträge sind neu, und strittig ist nur eine Kennung, die beide verschieden tragen.
	 *
	 * @param merged    bekommt die Liste; ohne Einträge entfällt das Feld
	 * @param conflicts bekommt die strittigen Einträge
	 * @return {@code false}, ohne etwas zu ändern, wenn die Gruppe als Ganzes strittig ist: "Meine" oder "Deren" hat keine
	 *         lesbare Buchungs-ID, oder eine Liste lässt sich nicht je Kennung lesen
	 */
	private static boolean mergeEntries(ObjectNode merged, List<FieldConflict> conflicts,
			Map.Entry<String, List<String>> group, String key, ObjectNode base, ObjectNode mine, ObjectNode theirs) {
		if (!sameBooking(mine, theirs)) {
			return false;
		}
		String field = group.getValue().get(0);
		Map<String, ObjectNode> before = sameBooking(base, theirs) ? entriesOf(base, field, key) : Map.of();
		Map<String, ObjectNode> own = entriesOf(mine, field, key);
		Map<String, ObjectNode> foreign = entriesOf(theirs, field, key);
		if (before == null || own == null || foreign == null) {
			return false;
		}
		Set<String> ids = new LinkedHashSet<>(before.keySet());
		ids.addAll(own.keySet());
		ids.addAll(foreign.keySet());
		List<ObjectNode> kept = new ArrayList<>();
		List<ObjectNode> added = new ArrayList<>();
		for (String id : ids) {
			ObjectNode start = before.get(id);
			ObjectNode ours = own.get(id);
			ObjectNode others = foreign.get(id);
			ObjectNode entry = others;
			if (!sameEntry(ours, others) && !sameEntry(ours, start)) {
				if (sameEntry(others, start)) {
					entry = ours;
				} else {
					conflicts.add(new FieldConflict(FieldGroups.entryGroup(group.getKey(), id), entrySlice(field, ours),
							entrySlice(field, others)));
				}
			}
			if (entry != null) {
				(start != null ? kept : added).add(entry);
			}
		}
		added.sort(Comparator
				.comparing((ObjectNode entry) -> textOf(entry, BookingPayments.DATE),
						Comparator.nullsLast(Comparator.naturalOrder()))
				.thenComparing(entry -> textOf(entry, key)));
		kept.addAll(added);
		if (kept.isEmpty()) {
			merged.remove(field);
		} else {
			ArrayNode list = merged.putArray(field);
			kept.forEach(entry -> list.add(entry.deepCopy()));
		}
		return true;
	}

	/** Eine Änderung an einer Buchung: ihr Inhalt davor und danach. */
	record Edit(ObjectNode before, ObjectNode after) {
	}

	/**
	 * Die Kennungen der Zahlungen, die eine Seite nach dem gemeinsamen Stand entfernt hat, obwohl sie der Basis fehlen
	 * (KARV-199, Regel und Begründung bei {@link BookingPolicy}): Der gemeinsame Stand trägt die Zahlung, ein Ende trägt sie
	 * nicht, jeder Stand der anderen Seite trägt sie unverändert, und eine der Änderungen hat sie entfernt. Die Kennung
	 * {@link BookingPayments#V1_ID} zählt nie dazu, denn zwei Rechner können unter ihr verschiedene Zahlungen eingetragen
	 * haben. Eine Basis, die eine andere Buchung ist, zählt wie in {@link #mergeEntries} als leer.
	 *
	 * @param own     die Stände der eigenen Seite, zuerst der gemeinsame, zuletzt "Meine"; alle dieselbe Buchung
	 * @param foreign die der anderen, zuerst derselbe gemeinsame, zuletzt "Deren"
	 * @param edits   was Nutzer an der Buchung geändert haben
	 * @return leer auch, wenn sich eine Liste der Basis oder einer Seite nicht je Kennung lesen lässt
	 */
	static Set<String> removedPayments(ObjectNode base, List<ObjectNode> own, List<ObjectNode> foreign, List<Edit> edits) {
		Map<String, ObjectNode> before = base != null && sameBooking(base, own.get(0)) ? paymentsOf(base) : Map.of();
		List<Map<String, ObjectNode>> mine = own.stream().map(FieldMerge::paymentsOf).toList();
		List<Map<String, ObjectNode>> theirs = foreign.stream().map(FieldMerge::paymentsOf).toList();
		if (before == null || mine.stream().anyMatch(Objects::isNull) || theirs.stream().anyMatch(Objects::isNull)) {
			return Set.of();
		}
		Set<String> removed = new HashSet<>();
		for (Map.Entry<String, ObjectNode> payment : mine.get(0).entrySet()) {
			String id = payment.getKey();
			boolean byMine = !mine.getLast().containsKey(id) && allCarry(theirs, payment);
			boolean byTheirs = !theirs.getLast().containsKey(id) && allCarry(mine, payment);
			if ((byMine || byTheirs) && !BookingPayments.V1_ID.equals(id) && !before.containsKey(id)
					&& edits.stream().anyMatch(edit -> removes(edit, id))) {
				removed.add(id);
			}
		}
		return removed;
	}

	private static boolean allCarry(List<Map<String, ObjectNode>> states, Map.Entry<String, ObjectNode> payment) {
		return states.stream().allMatch(state -> sameEntry(state.get(payment.getKey()), payment.getValue()));
	}

	private static boolean removes(Edit edit, String id) {
		Map<String, ObjectNode> before = paymentsOf(edit.before());
		Map<String, ObjectNode> after = paymentsOf(edit.after());
		return before != null && after != null && before.containsKey(id) && !after.containsKey(id);
	}

	/** Die Zahlungen je Kennung ({@link #entriesOf}). */
	private static Map<String, ObjectNode> paymentsOf(ObjectNode booking) {
		return entriesOf(booking, BookingPayments.PAYMENTS, BookingPayments.ID);
	}

	/** Eine Kopie der Buchung ohne diese Zahlungen; sie selbst, wenn sie keine davon trägt. */
	static ObjectNode withoutPayments(ObjectNode booking, Set<String> ids) {
		Map<String, ObjectNode> payments = ids.isEmpty() ? Map.of() : paymentsOf(booking);
		if (payments.keySet().stream().noneMatch(ids::contains)) {
			return booking;
		}
		payments.keySet().removeAll(ids);
		ObjectNode result = booking.deepCopy();
		result.remove(BookingPayments.PAYMENTS);
		if (!payments.isEmpty()) {
			ArrayNode list = result.putArray(BookingPayments.PAYMENTS);
			payments.values().forEach(entry -> list.add(entry.deepCopy()));
		}
		return result;
	}

	/** Ob beide Stände verschiedene Buchungen sind; ohne lesbare ID auf einer Seite lässt sich das nicht sagen. */
	private static boolean otherBooking(ObjectNode a, ObjectNode b) {
		String id = ConflictInput.bookingIdOf(a);
		String other = ConflictInput.bookingIdOf(b);
		return id != null && other != null && !id.equals(other);
	}

	/** Ob beide Stände dieselbe Buchung sind (gleiche Buchungs-ID); ohne lesbare ID nicht. */
	private static boolean sameBooking(ObjectNode a, ObjectNode b) {
		String id = ConflictInput.bookingIdOf(a);
		return id != null && id.equals(ConflictInput.bookingIdOf(b));
	}

	/**
	 * Die Einträge der Liste je Kennung, in ihrer Reihenfolge; leer ohne Liste. {@code null}, wenn sich die Liste nicht
	 * eindeutig je Kennung lesen lässt (keine Liste, ein Eintrag ohne Kennung oder eine Kennung doppelt): Dann bliebe beim
	 * Vergleich je Eintrag still etwas weg.
	 */
	private static Map<String, ObjectNode> entriesOf(ObjectNode node, String field, String key) {
		Map<String, ObjectNode> entries = new LinkedHashMap<>();
		JsonNode list = valueOf(node, field);
		if (list == null) {
			return entries;
		}
		if (!list.isArray()) {
			return null;
		}
		for (JsonNode element : list) {
			String id = element instanceof ObjectNode entry ? textOf(entry, key) : null;
			if (id == null || id.isEmpty() || entries.put(id, (ObjectNode) element) != null) {
				return null;
			}
		}
		return entries;
	}

	/** Ob zwei Einträge gleich sind; {@code null} steht für "gibt es nicht", im Eintrag zählen fehlend und {@code null} gleich. */
	private static boolean sameEntry(ObjectNode a, ObjectNode b) {
		return a == null || b == null ? a == b : same(a, b, fieldNames(a, b));
	}

	/** Die Liste mit nur diesem Eintrag, für den Vermerk; ohne Eintrag die leere Liste. */
	private static ObjectNode entrySlice(String field, ObjectNode entry) {
		ObjectNode slice = JsonNodeFactory.instance.objectNode();
		ArrayNode list = slice.putArray(field);
		if (entry != null) {
			list.add(entry.deepCopy());
		}
		return slice;
	}

	private static String textOf(ObjectNode node, String field) {
		JsonNode value = node.get(field);
		return value != null && value.isTextual() ? value.asText() : null;
	}

	/** Die Feldnamen beider Stände. */
	private static List<String> fieldNames(ObjectNode a, ObjectNode b) {
		Set<String> names = new LinkedHashSet<>();
		a.fieldNames().forEachRemaining(names::add);
		b.fieldNames().forEachRemaining(names::add);
		return List.copyOf(names);
	}

	/**
	 * Die Version, die einen Inhalt eingebracht hat: der Anfang der jüngsten ununterbrochenen Reihe von Versionen, die
	 * {@code has} erfüllen. Wurde ein Wert gesetzt, überschrieben und wieder gesetzt (V, W, V), zählt das zweite V, nicht
	 * das erste. Für den Vermerk ("Gegenseite"): Ist "Deren" selbst die Zusammenführung eines dritten Rechners, ist es
	 * dessen ursprüngliche Version.
	 *
	 * @param chainSinceBase die Glieder der Kette seit der Basis, ältestes zuerst
	 * @return die Version, oder {@code null}, wenn keine passt
	 */
	static Version introducedBy(List<Version> chainSinceBase, Predicate<Version> has) {
		for (int end = chainSinceBase.size() - 1; end >= 0; end--) {
			if (has.test(chainSinceBase.get(end))) {
				int start = end;
				while (start > 0 && has.test(chainSinceBase.get(start - 1))) {
					start--;
				}
				return chainSinceBase.get(start);
			}
		}
		return null;
	}

	/**
	 * Die Version für die Gegenseite eines Vermerks FIELDS. Ein Vermerk nennt nur eine Gegenseite: Je strittiger Gruppe
	 * zählt der Anfang der jüngsten Reihe von Versionen, die den Wert von "Deren" tragen ({@link #introducedBy}); bei
	 * mehreren strittigen Gruppen gilt davon die jüngste, also die Version, die zuletzt einen gewinnenden Wert gesetzt hat.
	 * Bei Zahlungen zählen nur Versionen derselben Buchung wie "Deren": Die Kette eines Sitzes kann auch eine andere
	 * enthalten, mit der gleichen Kennung {@code v1}.
	 *
	 * @param theirs der Stand von "Deren", aus dem die Konflikte stammen
	 * @return die Version, oder {@code null}, wenn keine passt
	 */
	static Version introducedByConflict(List<Version> chainSinceBase, Map<String, List<String>> groups,
			List<FieldConflict> conflicts, ObjectNode theirs) {
		Version latest = null;
		int latestIndex = -1;
		for (FieldConflict conflict : conflicts) {
			Version start = introducedBy(chainSinceBase, carriesTheirs(groups, conflict, theirs));
			int index = start == null ? -1 : chainSinceBase.indexOf(start);
			if (index > latestIndex) {
				latest = start;
				latestIndex = index;
			}
		}
		return latest;
	}

	/**
	 * Ob eine Version in der strittigen Gruppe den Wert von "Deren" trägt. Bei einer strittigen Zahlung zählt nur diese,
	 * auf dem umgewandelten Stand der Version; Änderungen an anderen Zahlungen setzen den Wert nicht neu. Eine Version
	 * einer anderen Buchung trägt den Wert bei Zahlungen nie.
	 */
	private static Predicate<Version> carriesTheirs(Map<String, List<String>> groups, FieldConflict conflict,
			ObjectNode theirs) {
		String[] entry = FieldGroups.splitEntryGroup(conflict.group()).filter(parts -> groups.containsKey(parts[0]))
				.orElse(null);
		if (entry == null) {
			List<String> fields = fieldsOf(groups, conflict);
			boolean payments = entryKey(groups, conflict.group()) != null;
			return version -> !version.deleted() && (!payments || sameBooking(version.payload(), theirs))
					&& same(version.payload(), conflict.theirs(), fields);
		}
		String field = groups.get(entry[0]).get(0);
		String key = FieldGroups.listKey(field).orElseThrow();
		ObjectNode expected = entriesOf(conflict.theirs(), field, key).get(entry[1]);
		return version -> {
			if (version.deleted() || !sameBooking(version.payload(), theirs)) {
				return false;
			}
			Map<String, ObjectNode> entries = entriesOf(BookingPayments.normalized(version.payload()), field, key);
			return entries != null && sameEntry(entries.get(entry[1]), expected);
		};
	}

	/** Die Felder der strittigen Gruppe: die der Gruppe, bei einem unbekannten Feld die Felder im Konflikt. */
	private static List<String> fieldsOf(Map<String, List<String>> groups, FieldConflict conflict) {
		List<String> fields = groups.get(conflict.group());
		return fields != null ? fields : fieldNames(conflict.mine(), conflict.theirs());
	}

	/**
	 * Die Gruppen und dazu eine eigene Gruppe je Feld in einem der Stände, das keine Gruppe kennt. Sie heißt wie das Feld;
	 * trägt schon eine Gruppe diesen Namen, hängt ein Stern an, denn das Feld gehört nicht zu dieser Gruppe.
	 */
	private static Map<String, List<String>> withUnknownFields(Map<String, List<String>> groups, ObjectNode... nodes) {
		Map<String, List<String>> all = new LinkedHashMap<>(groups);
		Set<String> known = new HashSet<>();
		groups.values().forEach(known::addAll);
		for (ObjectNode node : nodes) {
			for (Iterator<String> names = node.fieldNames(); names.hasNext();) {
				String name = names.next();
				if (known.add(name)) {
					String key = name;
					while (all.containsKey(key)) {
						key += "*";
					}
					all.put(key, List.of(name));
				}
			}
		}
		return all;
	}

	/** Die Basis eines Vergleichs; ohne Basis ein leeres Objekt. */
	private static ObjectNode orEmpty(ObjectNode base) {
		return base != null ? base : JsonNodeFactory.instance.objectNode();
	}

	/** Ob beide Stände in allen Feldern übereinstimmen; fehlend und {@code null} zählen gleich. */
	static boolean same(ObjectNode a, ObjectNode b, List<String> fields) {
		for (String field : fields) {
			if (!Objects.equals(valueOf(a, field), valueOf(b, field))) {
				return false;
			}
		}
		return true;
	}

	private static JsonNode valueOf(ObjectNode node, String field) {
		JsonNode value = node.get(field);
		return value == null || value.isNull() ? null : value;
	}

	/**
	 * Übernimmt die Felder aus {@code from} als Kopie nach {@code to}; ein Feld, das {@code from} fehlt, entfällt in
	 * {@code to}.
	 */
	static void copyFields(ObjectNode to, ObjectNode from, List<String> fields) {
		for (String field : fields) {
			JsonNode value = from.get(field);
			if (value == null) {
				to.remove(field);
			} else {
				to.set(field, value.deepCopy());
			}
		}
	}

	/** Die Felder der Gruppe, die der Stand enthält, als Kopie. */
	static ObjectNode slice(ObjectNode node, List<String> fields) {
		ObjectNode slice = JsonNodeFactory.instance.objectNode();
		for (String field : fields) {
			if (node.has(field)) {
				slice.set(field, node.get(field).deepCopy());
			}
		}
		return slice;
	}
}
