package de.eltviller_carneval_verein.karten.model;

import java.util.Set;
import java.util.TreeSet;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Das Feld {@code requires} oben in einer Einheit (Halle, Event, Vorstellung, Buchung): Eine neuere Programmversion nennt
 * dort die Merkmale, die ein Programm verstehen muss, um die Einheit sicher zu verarbeiten. Diese Klasse sagt, ob die
 * Merkmale ausreichen.
 */
public final class Requires {

	/** Name des Feldes in der Datei. Reserviert; kein Modellfeld darf so heißen. */
	public static final String KEY = "requires";

	/**
	 * Das Merkmal am Event-Kopf, solange das Event Kassen-Einheiten hat (KARV-144): Version 1.1 kennt es nicht und sperrt
	 * das Event, statt die Kassen zu übergehen.
	 */
	public static final String CASH_REGISTERS = "cashRegisters";

	/**
	 * Das Merkmal der Zahlungen als Liste {@code payments} (KARV-199): an jeder Buchung, die 1.2 schreibt, und am Event-Kopf,
	 * sobald ein Rechner mit 1.2 im Event gespeichert hat.
	 */
	public static final String PAYMENTS = "payments";

	/** Die Merkmale, die diese Programmversion versteht. Version 1.1 kannte keine. */
	public static final Set<String> KNOWN = Set.of(CASH_REGISTERS, PAYMENTS);

	private Requires() {
	}

	/**
	 * Ob eine Einheit mit diesem Wert von {@code requires} verarbeitet werden darf: wenn das Feld fehlt ({@code null}),
	 * JSON-{@code null} ist oder ein Array aus Texten ist, die alle in {@link #KNOWN} stehen (also auch das leere Array).
	 * Jeder andere Wert (Zahl, Text, Objekt, Array mit unbekanntem oder nicht-textuellem Eintrag) gilt als nicht erfüllt.
	 */
	public static boolean satisfied(JsonNode value) {
		if (value == null || value.isNull()) {
			return true;
		}
		if (!value.isArray()) {
			return false;
		}
		for (JsonNode feature : value) {
			if (!feature.isTextual() || !KNOWN.contains(feature.asText())) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Ob dieser Wert von {@code requires} das Merkmal nennt: ein Array mit dem Text {@code feature}. Fehlend
	 * ({@code null}), JSON-{@code null}, ein anderer Wert und {@code []} heißen nein.
	 */
	public static boolean contains(JsonNode value, String feature) {
		if (value == null || !value.isArray()) {
			return false;
		}
		for (JsonNode entry : value) {
			if (feature.equals(entry.textValue())) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Die Texte im Array {@code value} als neue, alphabetisch geordnete Menge; fehlend, {@code null}, ein anderer Wert und
	 * {@code []} ergeben die leere Menge.
	 */
	public static Set<String> features(JsonNode value) {
		Set<String> features = new TreeSet<>();
		if (value != null && value.isArray()) {
			for (JsonNode entry : value) {
				if (entry.isTextual()) {
					features.add(entry.asText());
				}
			}
		}
		return features;
	}

	/**
	 * Eine Kopie des Inhalts, in deren {@code requires} das Merkmal steht bzw. fehlt; die anderen Merkmale bleiben
	 * ({@link #features}), alphabetisch geordnet. Ohne Merkmal fehlt das Feld. Für einen Inhalt, dessen {@code requires}
	 * fehlt oder erfüllt ist ({@link #satisfied}): Andere Werte als Texte im Array fielen weg.
	 */
	public static ObjectNode with(ObjectNode payload, String feature, boolean present) {
		ObjectNode copy = payload.deepCopy();
		Set<String> features = features(copy.get(KEY));
		if (present) {
			features.add(feature);
		} else {
			features.remove(feature);
		}
		if (features.isEmpty()) {
			copy.remove(KEY);
		} else {
			features.forEach(copy.putArray(KEY)::add);
		}
		return copy;
	}
}
