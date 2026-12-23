package de.eltviller_carneval_verein.karten.ui.input;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import de.eltviller_carneval_verein.karten.validation.Severity;
import de.eltviller_carneval_verein.karten.validation.ValidationIssue;

class InputIssueTest {

	@Test
	void notANumberNamesFieldAndText() {
		ValidationIssue issue = InputIssue.NOT_A_NUMBER.toIssue("Preis von Tisch 4, Sitz 2", "abc");

		assertEquals("INP-001", issue.code());
		assertEquals(Severity.ERROR, issue.severity());
		assertEquals("Preis von Tisch 4, Sitz 2: „abc“ ist keine gültige Zahl.", issue.message());
	}

	@Test
	void notADateGivesAnExample() {
		ValidationIssue issue = InputIssue.NOT_A_DATE.toIssue("Datum von Vorstellung Prunksitzung", "31.02.2026");

		assertEquals("INP-002", issue.code());
		assertEquals("Datum von Vorstellung Prunksitzung: „31.02.2026“ ist kein gültiges Datum, z. B. 31.12.2026.", issue.message());
	}

	@Test
	void notATimeGivesAnExample() {
		ValidationIssue issue = InputIssue.NOT_A_TIME.toIssue("Uhrzeit von Vorstellung Prunksitzung", "25:00");

		assertEquals("INP-003", issue.code());
		assertEquals("Uhrzeit von Vorstellung Prunksitzung: „25:00“ ist keine gültige Uhrzeit, z. B. 19:30.", issue.message());
	}

	@Test
	void zeroAmountNamesTheField() {
		ValidationIssue issue = InputIssue.ZERO_AMOUNT.toIssue("Bezahlt von Tisch 4, Sitz 2", "0,00");

		assertEquals("INP-005", issue.code());
		assertEquals(Severity.ERROR, issue.severity());
		assertEquals("Bezahlt von Tisch 4, Sitz 2: Der Betrag darf nicht 0 sein.", issue.message());
	}

	@Test
	void negativeAmountNamesTheWayToRefund() {
		ValidationIssue issue = InputIssue.NEGATIVE_AMOUNT.toIssue("Betrag von 4 Sitzen");

		assertEquals("INP-006", issue.code());
		assertEquals(Severity.ERROR, issue.severity());
		assertEquals("Betrag von 4 Sitzen: Der Betrag muss größer als 0 sein, eine Erstattung geht nur im Dialog eines einzelnen Sitzes.",
				issue.message());
	}

	@Test
	void thereAreOnlyFiveInputCodes() {
		// Wertebereiche prüft der Validator (HLL-002 usw.); INP-004 (außerhalb des Bereichs) gibt es nicht mehr
		assertEquals(5, InputIssue.values().length);
	}
}
