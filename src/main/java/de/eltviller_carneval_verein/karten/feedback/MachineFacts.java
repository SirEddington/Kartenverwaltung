package de.eltviller_carneval_verein.karten.feedback;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

import de.eltviller_carneval_verein.karten.update.AppVersion;

/**
 * Die Angaben zu diesem Rechner, die eine Meldung mitbekommt (KARV-139): Version, Betriebssystem und Rechnername.
 *
 * @param version die Version, z. B. {@code 1.2.0}, außerhalb eines Pakets der übergebene Ersatztext
 * @param system  Betriebssystem und dessen Version, z. B. {@code Windows 11 10.0}; leer, wenn beides fehlt
 * @param machine der Rechnername am gemeinsamen Ordner, leer ohne laufenden Abgleichsdienst
 */
public record MachineFacts(String version, String system, Optional<String> machine) {

	/** Was im Dialog ohne Rechnernamen steht. */
	static final String NO_MACHINE = "(unbekannt)";

	/**
	 * Liest die Angaben aus übergebenen Quellen.
	 *
	 * @param properties         Systemeigenschaften nach Namen ({@code null}, wenn nicht gesetzt)
	 * @param developmentVersion was als Version gilt, wenn {@code app.version} fehlt (Eclipse, {@code javafx:run})
	 * @param machineName        der Rechnername; leer, wenn es keinen gibt
	 */
	public static MachineFacts read(Function<String, String> properties, String developmentVersion,
			Supplier<Optional<String>> machineName) {
		String version = AppVersion.from(properties).map(AppVersion::display).orElse(developmentVersion);
		String system = joined(properties.apply("os.name"), properties.apply("os.version"));
		Optional<String> machine = machineName.get().map(String::strip).filter(name -> !name.isEmpty());
		return new MachineFacts(version, system, machine);
	}

	/** Die Angaben in einer Zeile, für den Platzhalter {@code {angaben}}; ohne Rechnernamen ohne dessen Teil. */
	public String oneLine() {
		StringBuilder line = new StringBuilder("Version ").append(version).append(" · System ").append(system);
		machine.ifPresent(name -> line.append(" · Rechner ").append(name));
		return line.toString();
	}

	/**
	 * Der Text für den Dialog und die Zwischenablage, eine Angabe je Zeile.
	 *
	 * @param error der Text eines unerwarteten Fehlers (SYS-001), wenn der Dialog von dort kommt; Zeilenumbrüche darin
	 *              werden zu Leerzeichen. Er steht nur hier, nie in einer Adresse.
	 */
	public String text(Optional<String> error) {
		List<String> lines = new ArrayList<>();
		lines.add("Version: " + version);
		lines.add("System: " + system);
		lines.add("Rechner: " + machine.orElse(NO_MACHINE));
		error.map(text -> text.replaceAll("\\R+", " ").strip()).ifPresent(text -> lines.add("Fehler: " + text));
		return String.join("\n", lines);
	}

	private static String joined(String name, String version) {
		StringBuilder text = new StringBuilder();
		for (String part : new String[] { name, version }) {
			if (part != null && !part.isBlank()) {
				if (!text.isEmpty()) {
					text.append(' ');
				}
				text.append(part.strip());
			}
		}
		return text.toString();
	}
}
