package de.eltviller_carneval_verein.karten.feedback;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** KARV-139: Adressvorlagen der Formulare zum Melden. */
class FeedbackLinksTest {

	private static final String SUGGESTION = FeedbackForm.SUGGESTION.property();
	private static final String ERROR = FeedbackForm.ERROR.property();
	private static final String PORTAL = "https://beispiel.atlassian.net/servicedesk/customer/portal/1/create/10";
	private static final MachineFacts FACTS = new MachineFacts("1.2.0", "Windows 11 10.0", Optional.of("Kasse 1"));

	private final Map<String, String> properties = new HashMap<>();
	private final List<LogRecord> warnings = new ArrayList<>();
	private final Logger logger = Logger.getLogger(FeedbackLinks.class.getName());
	private final Handler handler = new Handler() {
		@Override
		public void publish(LogRecord logRecord) {
			if (logRecord.getLevel().intValue() >= Level.WARNING.intValue()) {
				warnings.add(logRecord);
			}
		}

		@Override
		public void flush() {
		}

		@Override
		public void close() {
		}
	};

	@BeforeEach
	void listen() {
		logger.addHandler(handler);
	}

	@AfterEach
	void stopListening() {
		logger.removeHandler(handler);
	}

	private FeedbackLinks links() {
		return new FeedbackLinks(properties::get);
	}

	@Test
	void withoutPropertiesNothingIsConfiguredAndNothingLogged() {
		FeedbackLinks links = links();
		assertFalse(links.anyConfigured());
		assertFalse(links.isConfigured(FeedbackForm.SUGGESTION));
		assertEquals(Optional.empty(), links.address(FeedbackForm.ERROR, FACTS));
		properties.put(SUGGESTION, "   ");
		assertFalse(links().anyConfigured());
		assertTrue(warnings.isEmpty());
	}

	@Test
	void validTemplateGetsEncodedValues() {
		properties.put(SUGGESTION, " " + PORTAL + "?summary=Vorschlag&description={angaben}&v={version}&s={system}&r={rechner} ");
		FeedbackLinks links = links();
		assertTrue(links.anyConfigured());
		assertTrue(links.isConfigured(FeedbackForm.SUGGESTION));
		assertFalse(links.isConfigured(FeedbackForm.ERROR));
		URI address = links.address(FeedbackForm.SUGGESTION, FACTS).orElseThrow();
		assertEquals(PORTAL + "?summary=Vorschlag&description=Version%201.2.0%20%C2%B7%20System%20Windows%2011%2010.0"
				+ "%20%C2%B7%20Rechner%20Kasse%201&v=1.2.0&s=Windows%2011%2010.0&r=Kasse%201", address.toString());
		assertEquals("beispiel.atlassian.net", address.getHost());
		assertEquals(Optional.empty(), links.address(FeedbackForm.ERROR, FACTS));
		assertTrue(warnings.isEmpty());
	}

	@Test
	void specialCharactersInTheMachineNameAreEncoded() {
		properties.put(ERROR, PORTAL + "?r={rechner}#oben");
		MachineFacts facts = new MachineFacts("1.2.0", "Linux 6.1", Optional.of("Kasse & Büro #2?{version}"));
		URI address = links().address(FeedbackForm.ERROR, facts).orElseThrow();
		assertEquals(PORTAL + "?r=Kasse%20%26%20B%C3%BCro%20%232%3F%7Bversion%7D#oben", address.toString());
		assertEquals("r=Kasse & Büro #2?{version}", address.getQuery());
	}

	@Test
	void withoutMachineNameThePlaceholderIsEmpty() {
		properties.put(ERROR, PORTAL + "?r={rechner}&d={angaben}");
		MachineFacts facts = new MachineFacts("Entwicklungsversion", "Windows 11 10.0", Optional.empty());
		assertEquals(PORTAL + "?r=&d=Version%20Entwicklungsversion%20%C2%B7%20System%20Windows%2011%2010.0",
				links().address(FeedbackForm.ERROR, facts).orElseThrow().toString());
	}

	@Test
	void invalidTemplatesAreNotConfiguredAndWarnOnce() {
		for (String template : List.of("http://beispiel.atlassian.net/p?d={angaben}", "https:///p?d={angaben}",
				"https://beispiel.atlassian.net/{version}/p", PORTAL + "?d={Version}", PORTAL + "?d=mit Leerzeichen",
				PORTAL + "#teil?d={angaben}", PORTAL + "?a=1#d={angaben}", "kein Link", "https://%zz")) {
			warnings.clear();
			properties.put(ERROR, template);
			FeedbackLinks links = links();
			assertFalse(links.isConfigured(FeedbackForm.ERROR), template);
			assertFalse(links.anyConfigured(), template);
			assertEquals(Optional.empty(), links.address(FeedbackForm.ERROR, FACTS), template);
			assertEquals(1, warnings.size(), template);
			String message = warnings.get(0).getMessage();
			assertTrue(message.contains(ERROR), message);
			assertFalse(message.contains(template), message);
		}
	}

	@Test
	void umlautsInTheTemplateAreAllowed() {
		properties.put(SUGGESTION, PORTAL + "?summary=Vorschläge&d={angaben}");
		assertTrue(links().isConfigured(FeedbackForm.SUGGESTION));
	}

	@Test
	void aFailingPropertySourceCountsAsNotConfigured() {
		FeedbackLinks links = new FeedbackLinks(name -> {
			throw new SecurityException("verboten");
		});
		assertFalse(links.anyConfigured());
		assertFalse(links.isConfigured(FeedbackForm.ERROR));
		assertEquals(2, warnings.size());
	}

	@Test
	void problemNamesTheCause() {
		assertEquals(Optional.empty(), FeedbackLinks.problem(PORTAL + "?d={angaben}"));
		assertTrue(FeedbackLinks.problem("http://a.de/?d=x").orElseThrow().contains("https"));
		assertTrue(FeedbackLinks.problem("https://a.de/{system}").orElseThrow().contains("{system}"));
	}
}
