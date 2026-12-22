package de.eltviller_carneval_verein.karten.feedback;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

/** KARV-139: Angaben zu diesem Rechner. */
class MachineFactsTest {

	@Test
	void readsVersionSystemAndMachine() {
		Map<String, String> properties = Map.of("app.version", "1.2.0", "app.revision", "1", "os.name", "Windows 11",
				"os.version", "10.0");
		MachineFacts facts = MachineFacts.read(properties::get, "Entwicklungsversion", () -> Optional.of(" Kasse 1 "));
		assertEquals(new MachineFacts("1.2.0 (Rev. 1)", "Windows 11 10.0", Optional.of("Kasse 1")), facts);
	}

	@Test
	void outsideAPackageTheDevelopmentTextIsTheVersion() {
		Map<String, String> properties = Map.of("os.name", "Linux");
		MachineFacts facts = MachineFacts.read(properties::get, "Entwicklungsversion", () -> Optional.of("  "));
		assertEquals(new MachineFacts("Entwicklungsversion", "Linux", Optional.empty()), facts);
	}

	@Test
	void oneLineWithAndWithoutMachine() {
		assertEquals("Version 1.2.0 · System Windows 11 10.0 · Rechner Kasse 1",
				new MachineFacts("1.2.0", "Windows 11 10.0", Optional.of("Kasse 1")).oneLine());
		assertEquals("Version 1.2.0 · System Windows 11 10.0",
				new MachineFacts("1.2.0", "Windows 11 10.0", Optional.empty()).oneLine());
	}

	@Test
	void textForTheDialog() {
		MachineFacts facts = new MachineFacts("1.2.0", "Windows 11 10.0", Optional.empty());
		assertEquals("Version: 1.2.0\nSystem: Windows 11 10.0\nRechner: (unbekannt)", facts.text(Optional.empty()));
		assertEquals("Version: 1.2.0\nSystem: Windows 11 10.0\nRechner: (unbekannt)\nFehler: SYS-001: erste zweite",
				facts.text(Optional.of("SYS-001: erste\r\n\nzweite\n")));
	}
}
