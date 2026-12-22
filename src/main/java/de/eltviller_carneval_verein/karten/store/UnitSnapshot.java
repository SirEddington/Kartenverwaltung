package de.eltviller_carneval_verein.karten.store;

import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Der aktuelle Stand einer Einheit in der Form, in der Repositorys und Start-Index ihn weitergeben: die Daten der
 * aktuellen Version samt Zustand der Kette.
 *
 * @param unit          die Einheit
 * @param version       die aktuelle Version; {@code null}, wenn die Einheit keine gültige Version hat
 * @param status        Zustand der Kette (siehe {@link UnitState.Status})
 * @param deleted       ob die aktuelle Version die Einheit als gelöscht kennzeichnet
 * @param payload       die Daten der aktuellen Version; {@code null}, wenn es keine gibt, bei einer gelöschten Version
 *                      leer
 * @param contentLocked ob die aktuelle Version inhaltlich zu neu ist ({@link UnitState#contentLocked()},
 *                      {@link Version#newerContent()}); jede Kopie eines Stands übernimmt das Merkmal
 */
public record UnitSnapshot(UnitKey unit, VersionId version, UnitState.Status status, boolean deleted,
		ObjectNode payload, boolean contentLocked) {

	/**
	 * Der Stand aus dem ermittelten Zustand: {@link UnitState#current()} liefert Version und Daten,
	 * {@link UnitState#contentLocked()} das Merkmal.
	 */
	public static UnitSnapshot of(UnitState state) {
		Version current = state.current();
		if (current == null) {
			return new UnitSnapshot(state.unit(), null, state.status(), false, null, false);
		}
		return new UnitSnapshot(state.unit(), current.id(), state.status(), current.deleted(), current.payload(),
				state.contentLocked());
	}

	/**
	 * Der Stand, den der Aufrufer für die Einheit als aktuell nimmt (Zustand {@code OK}): ein Glied der gültigen Kette oder
	 * eine gerade geschriebene eigene Version, die im gemeinsamen Betrieb noch vorläufig sein kann. Das Merkmal
	 * „inhaltlich zu neu“ kommt aus der Version.
	 */
	public static UnitSnapshot of(UnitKey unit, Version version) {
		return new UnitSnapshot(unit, version.id(), UnitState.Status.OK, version.deleted(), version.payload(),
				version.newerContent());
	}

	/** Derselbe Stand mit anderem Inhalt, für den Vergleich in einer Konfliktstrategie. */
	public UnitSnapshot withPayload(ObjectNode payload) {
		return new UnitSnapshot(unit, version, status, deleted, payload, contentLocked);
	}

	/** Ob die Einheit lebt: Sie hat eine aktuelle Version, und die ist keine Löschung. */
	public boolean isLive() {
		return version != null && !deleted;
	}

	/** Ob die Einheit lebt und die Buchung mit dieser ID trägt ({@link ConflictInput#bookingIdOf}). */
	public boolean carriesBooking(String bookingId) {
		return isLive() && bookingId.equals(ConflictInput.bookingIdOf(payload));
	}
}
