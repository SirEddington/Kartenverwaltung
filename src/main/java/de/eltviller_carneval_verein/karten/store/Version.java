package de.eltviller_carneval_verein.karten.store;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Der Inhalt einer Versionsdatei: ein unveränderlicher Stand einer Einheit samt Herkunft.
 *
 * @param format      Dateiformat, derzeit {@link StoreCodec#FORMAT}
 * @param id          ID dieser Version (zugleich der Dateiname ohne Endung)
 * @param parents     IDs der Vorgänger; leer bei der ersten Version, mehrere nach einem Zusammenführen
 * @param machine     ID des Rechners, der die Version geschrieben hat
 * @param machineName Anzeigename dieses Rechners
 * @param operator    Name des Bedieners
 * @param at          Zeitpunkt des Speicherns
 * @param saveId      ID des Speichervorgangs, um Wiederholungen desselben Speicherns zu erkennen
 * @param deleted     ob die Einheit mit dieser Version gelöscht wurde
 * @param payload     die Daten der Einheit; bei einer gelöschten Version leer
 * @param conflict    der Konfliktvermerk, wenn diese Version einen Konflikt aufgelöst hat, sonst {@code null}
 * @param seen        Rechner-ID auf die Nummer der zuletzt gelesenen Liste dieses Rechners; leer, wenn nichts
 *                    festgehalten ist (nie {@code null})
 * @param marks       Umzug und Herkunft aus einer Auflösung ({@link VersionMarks}); nie {@code null}
 * @param newerContent ob der Inhalt von einem neueren Programm stammt, das dieses nicht sicher verarbeiten kann (siehe
 *                    {@link ContentGate}); setzt der Store beim Lesen. Eine frisch geschriebene Version ist nie neuer.
 *                    Jede Kopie einer gelesenen Version übernimmt das Merkmal.
 */
public record Version(int format, VersionId id, List<VersionId> parents, String machine, String machineName,
		String operator, Instant at, String saveId, boolean deleted, ObjectNode payload, ConflictNote conflict,
		Map<String, Long> seen, VersionMarks marks, boolean newerContent) {

	/** Macht aus einer fehlenden Liste der gelesenen Stände eine leere, unveränderliche, aus fehlenden Angaben keine. */
	public Version {
		seen = seen == null ? Map.of() : Map.copyOf(seen);
		marks = marks == null ? VersionMarks.NONE : marks;
	}

	/** Eine Version ohne Umzugsangaben. */
	public Version(int format, VersionId id, List<VersionId> parents, String machine, String machineName,
			String operator, Instant at, String saveId, boolean deleted, ObjectNode payload, ConflictNote conflict,
			Map<String, Long> seen) {
		this(format, id, parents, machine, machineName, operator, at, saveId, deleted, payload, conflict, seen,
				VersionMarks.NONE, false);
	}

	/** Eine frische eigene Version mit Umzugsangaben; inhaltlich nie zu neu. */
	public Version(int format, VersionId id, List<VersionId> parents, String machine, String machineName,
			String operator, Instant at, String saveId, boolean deleted, ObjectNode payload, ConflictNote conflict,
			Map<String, Long> seen, VersionMarks marks) {
		this(format, id, parents, machine, machineName, operator, at, saveId, deleted, payload, conflict, seen, marks,
				false);
	}

	/** Dieselbe Version mit anderem Merkmal „inhaltlich zu neu“. */
	public Version withNewerContent(boolean newerContent) {
		return new Version(format, id, parents, machine, machineName, operator, at, saveId, deleted, payload, conflict,
				seen, marks, newerContent);
	}

	/** Dieselbe Version mit anderem Inhalt, für den Vergleich in einer Konfliktstrategie; nie zum Schreiben. */
	public Version withPayload(ObjectNode payload) {
		return new Version(format, id, parents, machine, machineName, operator, at, saveId, deleted, payload, conflict,
				seen, marks, newerContent);
	}

	/** Eine Version ohne Konfliktvermerk und ohne gelesene Listen. */
	public Version(int format, VersionId id, List<VersionId> parents, String machine, String machineName,
			String operator, Instant at, String saveId, boolean deleted, ObjectNode payload) {
		this(format, id, parents, machine, machineName, operator, at, saveId, deleted, payload, null, Map.of());
	}

	/** Der erste Vorgänger, oder {@code null} bei der ersten Version. */
	public VersionId firstParent() {
		return parents.isEmpty() ? null : parents.get(0);
	}

	/** Name der Anspruchsdatei dieser Version ohne Endung: {@code "root"} oder die ID des ersten Vorgängers. */
	public String claimName() {
		VersionId first = firstParent();
		return first == null ? "root" : first.value();
	}
}
