package de.eltviller_carneval_verein.karten.ui.input;

import de.eltviller_carneval_verein.karten.validation.Issue;
import de.eltviller_carneval_verein.karten.validation.Severity;

/**
 * Fehler bei der Eingabe in Tabellenzellen und Spinnern (Kürzel INP): Der getippte Text ist keine Zahl, kein Datum
 * oder keine Uhrzeit, oder der Betrag einer Zahlung ist 0 bzw. negativ, wo es keine Erstattung gibt. Anders als die
 * Plausibilitätsfehler der Entitäten erreichen diese Werte das Modell nie: Die Eingabe wird nicht übernommen, der alte
 * Wert bleibt. Wertebereiche (zu klein, zu groß) prüft der Validator, nicht die Eingabe; {@code INP-004} wurde dafür
 * vorgesehen und nie ausgegeben, er bleibt unvergeben. Codes sind stabil und werden nie wiederverwendet.
 *
 * <p>
 * {@code &1} steht für die Bezeichnung des Feldes samt Zeile (siehe {@link InputFeedback#label}), {@code &2} für den
 * getippten Text.
 */
public enum InputIssue implements Issue {
	/** &1 = Feld, &2 = getippter Text. */
	NOT_A_NUMBER("INP-001", Severity.ERROR, "&1: „&2“ ist keine gültige Zahl."),
	/** &1 = Feld, &2 = getippter Text. */
	NOT_A_DATE("INP-002", Severity.ERROR, "&1: „&2“ ist kein gültiges Datum, z. B. 31.12.2026."),
	/** &1 = Feld, &2 = getippter Text. */
	NOT_A_TIME("INP-003", Severity.ERROR, "&1: „&2“ ist keine gültige Uhrzeit, z. B. 19:30."),
	/** &1 = Feld. */
	ZERO_AMOUNT("INP-005", Severity.ERROR, "&1: Der Betrag darf nicht 0 sein."),
	/** &1 = Feld; beim gemeinsamen Bezahlen mehrerer Sitze (KARV-199). */
	NEGATIVE_AMOUNT("INP-006", Severity.ERROR,
			"&1: Der Betrag muss größer als 0 sein, eine Erstattung geht nur im Dialog eines einzelnen Sitzes.");

	private final String code;
	private final Severity severity;
	private final String template;

	InputIssue(String code, Severity severity, String template) {
		this.code = code;
		this.severity = severity;
		this.template = template;
	}

	@Override
	public String getCode() {
		return code;
	}

	@Override
	public Severity getSeverity() {
		return severity;
	}

	@Override
	public String getTemplate() {
		return template;
	}
}
