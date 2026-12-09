package de.eltviller_carneval_verein.karten.feedback;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Function;

import de.eltviller_carneval_verein.karten.AppLogging;
import de.eltviller_carneval_verein.karten.AppPaths;

/**
 * Der Ordner der Log-Dateien, wie ihn Programme außerhalb des MSIX-Pakets sehen, etwa der Explorer (KARV-139). Im Paket
 * leitet Windows neue Dateien unter {@code %LOCALAPPDATA%} in {@code …\Packages\<family>\LocalCache\Local} um
 * ({@code PACKAGE_LOCALAPPDATA}); der Explorer findet sie nur dort. Eine Datei, die es am echten Ort schon gab (etwa aus
 * einer früheren ZIP-Installation), schreibt das Paket dagegen am echten Ort weiter. Deshalb gilt der Ordner im Paket nur,
 * wenn dort die erste Log-Datei liegt.
 */
public final class LogFolder {

	private LogFolder() {
	}

	/**
	 * @param properties  Systemeigenschaften nach Namen ({@code null}, wenn nicht gesetzt)
	 * @param environment Umgebungsvariablen nach Namen ({@code null}, wenn nicht gesetzt)
	 */
	public static Path visible(Function<String, String> properties, Function<String, String> environment) {
		File usual = AppLogging.logDir(AppPaths.appDataDir(properties, environment));
		String packaged = environment.apply("PACKAGE_LOCALAPPDATA");
		if (packaged == null || packaged.isBlank()) {
			return usual.toPath();
		}
		Function<String, String> packageEnvironment = name -> "LOCALAPPDATA".equals(name) ? packaged : environment.apply(name);
		Path candidate = AppLogging.logDir(AppPaths.appDataDir(properties, packageEnvironment)).toPath();
		return Files.isRegularFile(candidate.resolve(AppLogging.FIRST_LOG_FILE)) ? candidate : usual.toPath();
	}

	/** Der Ordner für dieses Programm. */
	public static Path visible() {
		return visible(System::getProperty, System::getenv);
	}
}
