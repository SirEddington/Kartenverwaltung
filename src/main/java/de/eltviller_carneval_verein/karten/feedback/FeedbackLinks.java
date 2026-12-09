package de.eltviller_carneval_verein.karten.feedback;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Die Adressen der Formulare zum Melden (KARV-139). Jede steht als Vorlage in einer Systemeigenschaft
 * ({@link FeedbackForm#property()}), die das Paket setzt. Das Programm ersetzt darin {@code {version}}, {@code {system}},
 * {@code {rechner}} und {@code {angaben}} durch die kodierten {@link MachineFacts}; die Vorlage selbst ist schon fertig
 * kodiert.
 * <p>
 * Ob eine Vorlage gilt, entscheidet diese Klasse einmal je Instanz beim ersten Gebrauch: gesetzt und nicht leer,
 * Platzhalter nur im Query-Teil, und mit {@code x} für jeden Platzhalter eine {@code https}-Adresse mit Host. Fehlt die
 * Eigenschaft, bleibt das still; ist sie ungültig, steht einmal eine Warnung mit Eigenschaft und Grund im Log, nicht mit
 * dem Wert. Keine Methode wirft: Jede Ausnahme gilt als „nicht eingestellt“ (der Fehlerdialog SYS-001 fragt hier).
 */
public final class FeedbackLinks {

	private static final Logger LOG = Logger.getLogger(FeedbackLinks.class.getName());

	static final String VERSION = "{version}";
	static final String SYSTEM = "{system}";
	static final String MACHINE = "{rechner}";
	static final String FACTS = "{angaben}";
	private static final List<String> PLACEHOLDERS = List.of(VERSION, SYSTEM, MACHINE, FACTS);

	/** Die eine Instanz des Programms, über die Systemeigenschaften; damit warnt jede Vorlage nur einmal je Lauf. */
	private static FeedbackLinks system;

	private final Function<String, String> properties;
	/** Die gültigen Vorlagen; ein Formular ohne Eintrag ist nicht eingestellt. {@code null} bis zum ersten Gebrauch. */
	private Map<FeedbackForm, String> valid;

	/** @param properties Systemeigenschaften nach Namen ({@code null}, wenn nicht gesetzt) */
	public FeedbackLinks(Function<String, String> properties) {
		this.properties = properties;
	}

	/** Die Adressen dieses Programms, aus den Systemeigenschaften. */
	public static synchronized FeedbackLinks system() {
		if (system == null) {
			system = new FeedbackLinks(System::getProperty);
		}
		return system;
	}

	/** Ob die Vorlage von {@code form} gilt. */
	public boolean isConfigured(FeedbackForm form) {
		return templates().containsKey(form);
	}

	/** Ob mindestens eins der beiden Formulare eingestellt ist. */
	public boolean anyConfigured() {
		return !templates().isEmpty();
	}

	/** Die fertige Adresse von {@code form} mit den eingesetzten Angaben; leer, wenn das Formular nicht eingestellt ist. */
	public Optional<URI> address(FeedbackForm form, MachineFacts facts) {
		String template = templates().get(form);
		if (template == null) {
			return Optional.empty();
		}
		try {
			return Optional.of(new URI(expand(template, facts)));
		} catch (URISyntaxException | RuntimeException e) {
			// kann bei einer gültigen Vorlage nicht vorkommen: Die Werte sind kodiert und stehen nur im Query-Teil
			LOG.log(Level.WARNING, "Adresse für " + form.property() + " nicht bildbar", e);
			return Optional.empty();
		}
	}

	private synchronized Map<FeedbackForm, String> templates() {
		if (valid == null) {
			Map<FeedbackForm, String> found = new EnumMap<>(FeedbackForm.class);
			for (FeedbackForm form : FeedbackForm.values()) {
				read(form).ifPresent(template -> found.put(form, template));
			}
			valid = found;
		}
		return valid;
	}

	private Optional<String> read(FeedbackForm form) {
		try {
			String value = properties.apply(form.property());
			if (value == null || value.isBlank()) {
				return Optional.empty();
			}
			String template = value.strip();
			Optional<String> problem = problem(template);
			if (problem.isPresent()) {
				LOG.warning("Formular zum Melden nicht eingestellt, " + form.property() + ": " + problem.get());
				return Optional.empty();
			}
			return Optional.of(template);
		} catch (RuntimeException e) {
			LOG.log(Level.WARNING, "Formular zum Melden nicht eingestellt, " + form.property(), e);
			return Optional.empty();
		}
	}

	/** Warum {@code template} nicht gilt; leer, wenn sie gilt. */
	static Optional<String> problem(String template) {
		int fragment = template.indexOf('#');
		int query = template.indexOf('?');
		if (fragment >= 0 && query > fragment) {
			query = -1; // ein „?“ hinter dem „#“ gehört zum Fragment, nicht zur Query
		}
		for (String placeholder : PLACEHOLDERS) {
			for (int at = template.indexOf(placeholder); at >= 0; at = template.indexOf(placeholder, at + 1)) {
				if (query < 0 || at < query || (fragment >= 0 && at > fragment)) {
					return Optional.of("Platzhalter " + placeholder + " steht nicht im Query-Teil der Adresse");
				}
			}
		}
		String sample = template;
		for (String placeholder : PLACEHOLDERS) {
			sample = sample.replace(placeholder, "x");
		}
		URI uri;
		try {
			uri = new URI(sample);
		} catch (URISyntaxException e) {
			return Optional.of("keine gültige Adresse (unbekannter Platzhalter oder nicht kodiertes Zeichen an Stelle "
					+ e.getIndex() + ")");
		}
		if (!"https".equalsIgnoreCase(uri.getScheme())) {
			return Optional.of("die Adresse beginnt nicht mit https://");
		}
		if (uri.getHost() == null || uri.getHost().isEmpty()) {
			return Optional.of("die Adresse hat keinen Host");
		}
		return Optional.empty();
	}

	/** Setzt die kodierten Angaben in {@code template} ein. */
	static String expand(String template, MachineFacts facts) {
		return template.replace(VERSION, encoded(facts.version()))
				.replace(SYSTEM, encoded(facts.system()))
				.replace(MACHINE, encoded(facts.machine().orElse("")))
				.replace(FACTS, encoded(facts.oneLine()));
	}

	/** UTF-8, Leerzeichen als {@code %20} statt {@code +}. */
	static String encoded(String value) {
		return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
	}
}
