package de.eltviller_carneval_verein.karten.repository;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.node.ObjectNode;

import de.eltviller_carneval_verein.karten.model.Booking;
import de.eltviller_carneval_verein.karten.model.CashRegister;
import de.eltviller_carneval_verein.karten.model.Event;
import de.eltviller_carneval_verein.karten.model.Payment;
import de.eltviller_carneval_verein.karten.model.PaymentStatus;
import de.eltviller_carneval_verein.karten.model.TestPayments;
import de.eltviller_carneval_verein.karten.model.Presentation;

/** Die Feldgruppen müssen genau die Felder abdecken, die {@link UnitMapper} speichert. */
class FieldGroupsTest {

	private static Set<String> grouped(Map<String, List<String>> groups) {
		Set<String> fields = new HashSet<>();
		groups.values().forEach(fields::addAll);
		return fields;
	}

	private static Set<String> names(ObjectNode node) {
		Set<String> names = new HashSet<>();
		node.fieldNames().forEachRemaining(names::add);
		return names;
	}

	private static Booking fullBooking() {
		Booking booking = new Booking();
		booking.setSeatId("seat-1");
		booking.setRowLabel("A");
		booking.setTableNumber(2);
		booking.setSeatNumber(3);
		booking.setCategory("Parkett");
		booking.setWheelchairAccessible(true);
		booking.setPrice(1500);
		TestPayments.pay(booking, Payment.V1_ID, PaymentStatus.CASH, 1500, LocalDate.of(2026, 10, 2));
		booking.setCollected(true);
		booking.setReservationDate(LocalDate.of(2026, 10, 1));
		booking.setCollectionDate(LocalDate.of(2026, 10, 3));
		booking.setLastName("Müller");
		booking.setFirstName("Anna");
		booking.setEMail("anna@example.org");
		booking.setComment("Hinweis");
		booking.setUnassigned(true);
		return booking;
	}

	private static Presentation fullPresentation() {
		Presentation presentation = new Presentation();
		presentation.setName("Freitag");
		presentation.setDate(LocalDate.of(2026, 11, 6));
		presentation.setTime(LocalTime.of(19, 11));
		presentation.setDescription("Prunksitzung");
		presentation.setHallId("hall-1");
		presentation.setSeatingPlanId("plan-1");
		presentation.setPrice(2000);
		presentation.setActualCashAmount(5000);
		presentation.setCashDifferenceComment("Wechselgeld");
		presentation.setBookings(new ArrayList<>(List.of(fullBooking())));
		return presentation;
	}

	private static CashRegister fullCashRegister() {
		CashRegister register = new CashRegister(CashRegister.newFreeId());
		register.setName("Bar");
		register.setAllPresentations(true);
		register.setPresentationIds(new ArrayList<>(List.of("pres-1")));
		register.setActualCashAmount(5000);
		register.setCashDifferenceComment("Wechselgeld");
		return register;
	}

	private static Event fullEvent() {
		Event event = new Event();
		event.setName("Session");
		event.setDescription("Beschreibung");
		event.setArchived(true);
		event.setPresentations(new ArrayList<>(List.of(fullPresentation())));
		event.putCashRegister(fullCashRegister());
		return event;
	}

	/** Der Kopf, wie {@link UnitMapper#decompose} ihn schreibt: das Event ohne Vorstellungen und Kassen. */
	private static ObjectNode head(Event event) {
		return UnitMapper.decompose(event, unit -> false).get(0).payload();
	}

	private static ObjectNode head() {
		return head(fullEvent());
	}

	@Test
	void headIsTheEventWithoutPresentationsAndCashRegisters() {
		Event event = fullEvent();
		ObjectNode expected = UnitMapper.normalize(event);
		expected.remove("presentations");
		expected.remove("cashRegisters");

		assertEquals(expected, head(event));
	}

	@Test
	void everyStoredBookingFieldBelongsToAGroup() {
		Set<String> stored = names(UnitMapper.normalize(fullBooking()));

		Set<String> missing = new HashSet<>(stored);
		missing.removeAll(grouped(FieldGroups.booking()));
		assertTrue(missing.isEmpty(), "Felder ohne Gruppe: " + missing);
	}

	@Test
	void everyStoredPresentationFieldBelongsToAGroup() {
		ObjectNode stored = UnitMapper.normalize(fullPresentation());
		stored.remove("bookings");

		Set<String> missing = new HashSet<>(names(stored));
		missing.removeAll(grouped(FieldGroups.presentation()));
		assertTrue(missing.isEmpty(), "Felder ohne Gruppe: " + missing);
	}

	@Test
	void everyStoredEventHeadFieldBelongsToAGroup() {
		Set<String> missing = new HashSet<>(names(head()));
		missing.removeAll(grouped(FieldGroups.eventHead()));
		assertTrue(missing.isEmpty(), "Felder ohne Gruppe: " + missing);
	}

	@Test
	void everyStoredCashRegisterFieldBelongsToAGroup() {
		Set<String> missing = new HashSet<>(names(UnitMapper.normalize(fullCashRegister())));
		missing.removeAll(grouped(FieldGroups.cashRegister()));
		assertTrue(missing.isEmpty(), "Felder ohne Gruppe: " + missing);
	}

	@Test
	void everyGroupFieldIsStored() {
		ObjectNode presentation = UnitMapper.normalize(fullPresentation());
		presentation.remove("bookings");

		assertEquals(names(UnitMapper.normalize(fullBooking())), grouped(FieldGroups.booking()));
		assertEquals(names(presentation), grouped(FieldGroups.presentation()));
		assertEquals(names(head()), grouped(FieldGroups.eventHead()));
		assertEquals(names(UnitMapper.normalize(fullCashRegister())), grouped(FieldGroups.cashRegister()));
	}

	@Test
	void noFieldBelongsToTwoGroups() {
		for (Map<String, List<String>> groups : List.of(FieldGroups.booking(), FieldGroups.presentation(),
				FieldGroups.eventHead(), FieldGroups.cashRegister())) {
			Collection<List<String>> lists = groups.values();
			int total = lists.stream().mapToInt(List::size).sum();
			assertEquals(total, grouped(groups).size(), "Ein Feld steht in zwei Gruppen: " + groups);
		}
	}

	@Test
	void onlyPaymentsAreAKeyedList() {
		assertEquals(Optional.of("id"), FieldGroups.listKey("payments"));
		for (Map<String, List<String>> groups : List.of(FieldGroups.booking(), FieldGroups.presentation(),
				FieldGroups.eventHead(), FieldGroups.cashRegister())) {
			for (String field : grouped(groups)) {
				assertEquals(field.equals("payments"), FieldGroups.listKey(field).isPresent(), field);
			}
		}
	}

	@Test
	void entryGroupNamesOnePayment() {
		assertEquals("payment:v1", FieldGroups.entryGroup("payment", "v1"));
		assertArrayEquals(new String[] { "payment", "v1" }, FieldGroups.splitEntryGroup("payment:v1").orElseThrow());
		// die Kennung reicht bis zum Ende, auch mit Doppelpunkt
		assertArrayEquals(new String[] { "payment", "a:b" }, FieldGroups.splitEntryGroup("payment:a:b").orElseThrow());
		// keine Zahlung: die ganze Gruppe, eine Gruppe ohne Liste, ein unbekanntes Feld, keine Kennung
		for (String group : List.of("payment", "customer:v1", "price:v1", "x-neu:v1", "payment:", ":v1", "")) {
			assertTrue(FieldGroups.splitEntryGroup(group).isEmpty(), group);
		}
	}
}
