package de.eltviller_carneval_verein.karten.repository;

import java.util.Set;
import java.util.TreeSet;

import com.fasterxml.jackson.databind.node.ObjectNode;

import de.eltviller_carneval_verein.karten.model.Requires;
import de.eltviller_carneval_verein.karten.store.ConflictInput;
import de.eltviller_carneval_verein.karten.store.ConflictPolicy;
import de.eltviller_carneval_verein.karten.store.Resolution;
import de.eltviller_carneval_verein.karten.store.Version;

/**
 * Die Fachregel für den Event-Kopf (das Event ohne seine Vorstellungen): "Gleich" und "Löschen gewinnt", sonst der
 * Dreiwegevergleich, jedes Feld eine Gruppe ({@link FieldGroups#eventHead()}). {@code requires} steht außerhalb davon
 * (KARV-144, KARV-199): Das Ergebnis trägt jedes bekannte Merkmal ({@link HeadRequires}), das "Meine" oder "Deren" trägt
 * (Vereinigung), ohne Vermerk dafür. Zustandslos; läuft auf dem Hintergrund-Thread des Versionsspeichers und kennt weder
 * Modell noch Repository.
 */
public final class EventHeadPolicy implements ConflictPolicy {

	@Override
	public Resolution resolve(ConflictInput input) {
		Set<String> required = new TreeSet<>();
		for (Version side : new Version[] { input.mine(), input.theirs() }) {
			if (!side.deleted() && side.payload() != null) {
				required.addAll(Requires.features(side.payload().get(Requires.KEY)));
			}
		}
		required.retainAll(Requires.KNOWN);
		// Die Inhalte sind Kopien, die Strategie darf sie verändern (ConflictInput). Ein unbekanntes Merkmal bleibt stehen:
		// Es macht das Ergebnis inhaltlich zu neu, und die Auflösung wartet (ConflictResolver), statt es zu verlieren.
		for (Version version : new Version[] { input.base(), input.mine(), input.theirs() }) {
			if (version != null && version.payload() != null && Requires.satisfied(version.payload().get(Requires.KEY))) {
				HeadRequires.withoutRequires(version.payload());
			}
		}
		Resolution resolution = PolicyRules.mergeFields(input, FieldGroups.eventHead());
		if (required.isEmpty() || resolution.deleted() || resolution.payload() == null
				|| !Requires.satisfied(resolution.payload().get(Requires.KEY))) {
			return resolution;
		}
		ObjectNode payload = resolution.payload();
		for (String feature : required) {
			payload = HeadRequires.with(payload, feature, true);
		}
		return new Resolution(payload, false, resolution.extra(), resolution.note());
	}
}
