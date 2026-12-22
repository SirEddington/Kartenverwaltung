package de.eltviller_carneval_verein.karten.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Das Feld {@code requires} als Menge von Merkmalen ({@link Requires}). */
class RequiresTest {

	private static final ObjectMapper MAPPER = new ObjectMapper();

	private static ObjectNode json(String text) {
		try {
			return (ObjectNode) MAPPER.readTree(text);
		} catch (IOException e) {
			throw new IllegalArgumentException(e);
		}
	}

	/** Beide Merkmale kennt diese Version (KARV-144, KARV-199). */
	@Test
	void knowsCashRegistersAndPayments() {
		assertEquals(Set.of(Requires.CASH_REGISTERS, Requires.PAYMENTS), Requires.KNOWN);
		assertTrue(Requires.satisfied(json("{\"r\":[\"payments\",\"cashRegisters\"]}").get("r")));
		assertFalse(Requires.satisfied(json("{\"r\":[\"payments\",\"x-unbekannt\"]}").get("r")));
	}

	@Test
	void featuresAreTheTextsOfTheArray() {
		assertEquals(Set.of(), Requires.features(null));
		assertEquals(Set.of(), Requires.features(json("{\"r\":null}").get("r")));
		assertEquals(Set.of(), Requires.features(json("{\"r\":[]}").get("r")));
		assertEquals(Set.of(), Requires.features(json("{\"r\":\"payments\"}").get("r")));
		assertEquals(Set.of("cashRegisters", "payments"),
				Requires.features(json("{\"r\":[\"payments\",\"cashRegisters\"]}").get("r")));
	}

	/** Setzen und Entfernen ändern nur das eine Merkmal; die Ausgabe ist alphabetisch, eine leere Menge fehlt. */
	@Test
	void withKeepsOtherFeatures() {
		ObjectNode cash = json("{\"id\":\"e1\",\"requires\":[\"cashRegisters\"]}");

		ObjectNode both = Requires.with(cash, Requires.PAYMENTS, true);
		ObjectNode cashAgain = Requires.with(both, Requires.PAYMENTS, false);
		ObjectNode none = Requires.with(cashAgain, Requires.CASH_REGISTERS, false);

		assertEquals("[\"cashRegisters\",\"payments\"]", both.get("requires").toString());
		assertEquals("[\"cashRegisters\",\"payments\"]",
				Requires.with(json("{\"requires\":[\"payments\"]}"), Requires.CASH_REGISTERS, true).get("requires").toString(),
				"alphabetisch, gleich in welcher Reihenfolge gesetzt");
		assertEquals("[\"cashRegisters\",\"payments\"]", Requires.with(both, Requires.PAYMENTS, true).get("requires").toString(),
				"ein Merkmal steht nur einmal darin");
		assertEquals(json("{\"id\":\"e1\",\"requires\":[\"cashRegisters\"]}"), cashAgain);
		assertEquals(json("{\"id\":\"e1\"}"), none, "ohne Merkmal fehlt das Feld");
		assertEquals(json("{\"id\":\"e1\"}"), Requires.with(json("{\"id\":\"e1\"}"), Requires.PAYMENTS, false));
		assertEquals(json("{\"id\":\"e1\",\"requires\":[\"cashRegisters\"]}"), cash, "die Eingabe bleibt unverändert");
	}
}
