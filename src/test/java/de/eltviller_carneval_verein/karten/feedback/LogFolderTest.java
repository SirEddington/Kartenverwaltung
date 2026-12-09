package de.eltviller_carneval_verein.karten.feedback;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.eltviller_carneval_verein.karten.AppLogging;

/** KARV-139: der Log-Ordner, wie ihn Programme außerhalb des MSIX-Pakets sehen. */
class LogFolderTest {

	private static final Path DATA = Path.of("EltvillerCarnevalVerein", "Kartenverwaltung", "logs");

	private final Map<String, String> properties = new HashMap<>(Map.of("user.home", "/home/kasse"));
	private final Map<String, String> environment = new HashMap<>();

	private Path visible() {
		return LogFolder.visible(properties::get, environment::get);
	}

	@Test
	void withoutPackageTheUsualFolder(@TempDir Path local) {
		environment.put("LOCALAPPDATA", local.toString());
		assertEquals(local.resolve(DATA), visible());
	}

	@Test
	void inThePackageTheRedirectedFolderWhenItHoldsTheLog(@TempDir Path root) throws IOException {
		Path local = root.resolve("Local");
		Path packaged = root.resolve("Packages").resolve("LocalCache").resolve("Local");
		environment.put("LOCALAPPDATA", local.toString());
		environment.put("PACKAGE_LOCALAPPDATA", packaged.toString());
		assertEquals(local.resolve(DATA), visible());

		Files.createDirectories(packaged.resolve(DATA));
		Files.writeString(packaged.resolve(DATA).resolve(AppLogging.FIRST_LOG_FILE), "x");
		assertEquals(packaged.resolve(DATA), visible());
	}

	@Test
	void ownDataFolderWins(@TempDir Path root) throws IOException {
		Path own = root.resolve("eigen");
		Files.createDirectories(own.resolve("logs"));
		Files.writeString(own.resolve("logs").resolve(AppLogging.FIRST_LOG_FILE), "x");
		properties.put("karten.appDataDir", own.toString());
		environment.put("LOCALAPPDATA", root.resolve("Local").toString());
		environment.put("PACKAGE_LOCALAPPDATA", root.resolve("Paket").toString());
		assertEquals(own.resolve("logs"), visible());
	}

	@Test
	void withoutLocalAppDataTheHomeFolder() {
		environment.put("PACKAGE_LOCALAPPDATA", "  ");
		assertEquals(Path.of("/home/kasse", ".kartenverwaltung", "logs"), visible());
	}
}
