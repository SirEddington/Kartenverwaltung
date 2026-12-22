package de.eltviller_carneval_verein.karten.feedback;

/**
 * Die beiden Formulare, über die eine Kasse etwas meldet (KARV-139). Die Adresse jedes Formulars steht als Vorlage in
 * einer Systemeigenschaft, die das Paket setzt (siehe {@link FeedbackLinks}).
 */
public enum FeedbackForm {

	/** „Vorschlag/Idee“. */
	SUGGESTION("karten.meldung.vorschlag"),
	/** „Fehler melden“. */
	ERROR("karten.meldung.fehler");

	private final String property;

	FeedbackForm(String property) {
		this.property = property;
	}

	/** Der Name der Systemeigenschaft mit der Adressvorlage. */
	public String property() {
		return property;
	}
}
