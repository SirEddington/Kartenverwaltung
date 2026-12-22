package de.eltviller_carneval_verein.karten.ui.sales;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import de.eltviller_carneval_verein.karten.model.Booking;
import de.eltviller_carneval_verein.karten.model.Event;
import de.eltviller_carneval_verein.karten.model.PaymentStatus;
import de.eltviller_carneval_verein.karten.model.Payments;
import de.eltviller_carneval_verein.karten.model.Presentation;
import de.eltviller_carneval_verein.karten.util.PaymentState;
import javafx.application.Platform;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.TreeTableCell;
import javafx.scene.control.TreeTableColumn;
import javafx.scene.control.TreeTableRow;
import javafx.scene.control.TreeTableView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Stage;

/**
 * Zellen der Kartentabelle (KARV-193, Spec Abschnitte 4 und 9): In Gruppenzeilen zeigen Checkbox und Auswahlliste
 * nichts, und die Checkbox „Abgeholt“ trifft die Buchung ihrer Zeile, auch gruppiert und sortiert.
 */
class TicketCellsTest {

	private static final LocalDate DAY = LocalDate.of(2026, 12, 14);

	private final Event event = new Event();
	private final Presentation presentation = event.addPresentation("Freitag");
	private final TestBookings data = new TestBookings();
	private final List<Booking> bookings = new ArrayList<>();

	private final Booking m1 = booking("Müller", "Anna");
	private final Booking m2 = booking("Müller", "Bernd");
	private final Booking s1 = booking("Schmidt", "Clara");

	private Stage stage;
	private TreeTableView<TicketRow> table;
	private TicketTreeTable tree;
	private TreeTableColumn<TicketRow, String> colFirst;
	private TreeTableColumn<TicketRow, Boolean> colCollected;
	private TreeTableColumn<TicketRow, String> colStatus;
	/** Was die Spalte "Zahlungsart" übernommen hat und was daraus wurde, wie im Commit-Handler des Controllers. */
	private final List<String> committed = new ArrayList<>();
	private final List<PaymentCell.Outcome> outcomes = new ArrayList<>();

	private Booking booking(String lastName, String firstName) {
		Booking booking = data.booking(presentation, 1, bookings.size() + 1);
		booking.setLastName(lastName);
		booking.setFirstName(firstName);
		bookings.add(booking);
		return booking;
	}

	@BeforeAll
	static void startFx() {
		try {
			Platform.startup(() -> {
			});
		} catch (IllegalStateException alreadyStarted) {
			// der Toolkit läuft schon (anderer Test im selben Lauf)
		}
		Platform.setImplicitExit(false);
	}

	private static <T> T onFx(Supplier<T> action) throws Exception {
		CompletableFuture<T> result = new CompletableFuture<>();
		Platform.runLater(() -> {
			try {
				result.complete(action.get());
			} catch (Throwable e) {
				result.completeExceptionally(e);
			}
		});
		return result.get(10, TimeUnit.SECONDS);
	}

	private static void run(Runnable action) throws Exception {
		onFx(() -> {
			action.run();
			return null;
		});
		onFx(() -> null);
		onFx(() -> null);
		onFx(() -> null);
	}

	@AfterEach
	void closeStage() throws Exception {
		if (stage != null) {
			onFx(() -> {
				stage.hide();
				return null;
			});
		}
	}

	private List<TicketNode> nodes() {
		List<BookingDTO> rows = bookings.stream().map(b -> new BookingDTO(event, presentation, b)).toList();
		return TicketGrouping.group(rows, List.of(TicketColumn.LAST_NAME), GroupOrder.VALUE, true, tree.sortComparator(), event.getPresentations());
	}

	/** Zeilen mit Gruppierung nach Nachname: 0 Müller (2), 1 m1, 2 m2, 3 Schmidt (1), 4 s1. */
	private void show() throws Exception {
		run(() -> {
			table = new TreeTableView<>();
			table.setEditable(true);
			TreeTableColumn<TicketRow, String> colTree = new TreeTableColumn<>("");
			colFirst = new TreeTableColumn<>("Vorname");
			colFirst.setCellValueFactory(TicketCells.value(dto -> new SimpleStringProperty(dto.getBooking().getFirstName())));
			colCollected = new TreeTableColumn<>("Abgeholt");
			colCollected.setCellValueFactory(TicketCells.value(dto -> new SimpleBooleanProperty(dto.getBooking().isCollected())));
			colCollected.setCellFactory(TicketCells.checkBox(dto -> {
				SimpleBooleanProperty state = new SimpleBooleanProperty(dto.getBooking().isCollected());
				state.addListener((property, was, now) -> dto.getBooking().setCollected(now));
				return state;
			}));
			colCollected.setEditable(true);
			colStatus = new TreeTableColumn<>("Zahlungsart");
			colStatus.setCellValueFactory(TicketCells.value(dto -> new SimpleStringProperty(PaymentState.methodsText(dto.getBooking()))));
			colStatus.setCellFactory(TicketCells.comboBox(dto -> PaymentCell.choiceTexts(dto.getBooking()), dto -> PaymentCell.tooltip(dto.getBooking())));
			colStatus.setOnEditCommit(commit -> {
				committed.add(commit.getNewValue());
				outcomes.add(PaymentCell.apply(TicketCells.bookingOf(commit.getRowValue()), commit.getNewValue(), DAY));
			});
			colStatus.setEditable(true);
			table.getColumns().setAll(List.of(colTree, colFirst, colCollected, colStatus));
			tree = new TicketTreeTable(table, colTree);
			tree.setRebuild(() -> tree.show(nodes()));
			tree.show(nodes());
			stage = new Stage();
			stage.setScene(new Scene(table, 700, 400));
			stage.show();
			table.applyCss();
			table.layout();
		});
	}

	private TreeTableCell<?, ?> cell(int row, TreeTableColumn<TicketRow, ?> column) {
		table.layout();
		for (Node node : table.lookupAll(".tree-table-row-cell")) {
			if (node instanceof TreeTableRow<?> tableRow && tableRow.getIndex() == row && !tableRow.isEmpty()) {
				for (Node cell : tableRow.lookupAll(".tree-table-cell")) {
					if (cell instanceof TreeTableCell<?, ?> candidate && candidate.getTableColumn() == column) {
						return candidate;
					}
				}
			}
		}
		throw new AssertionError("keine Zelle in Zeile " + row);
	}

	@Test
	void gruppenzeileZeigtKeineCheckbox() throws Exception {
		show();

		assertNull(onFx(() -> cell(0, colCollected).getGraphic()), "der Gruppenkopf zeigt keine Checkbox");
		assertTrue(onFx(() -> cell(1, colCollected).getGraphic() instanceof CheckBox), "die Buchung zeigt ihre Checkbox");
		assertNull(onFx(() -> cell(3, colCollected).getGraphic()));
	}

	@Test
	void gruppenzeileZeigtKeineAuswahlliste() throws Exception {
		show();

		run(() -> table.edit(0, colStatus));
		assertFalse(onFx(() -> cell(0, colStatus).isEditing()), "ein Gruppenkopf lässt sich nicht bearbeiten");
		assertNull(onFx(() -> cell(0, colStatus).getGraphic()));
		assertEquals("", onFx(() -> cell(0, colStatus).getText() == null ? "" : cell(0, colStatus).getText()));

		run(() -> table.edit(1, colStatus));
		assertTrue(onFx(() -> cell(1, colStatus).getGraphic() instanceof ComboBox), "die Buchung zeigt die Auswahlliste");
	}

	/** Beginnt das Bearbeiten der Zahlungsart in der Zeile und liefert ihre Auswahlliste. */
	@SuppressWarnings("unchecked")
	private ComboBox<String> editMethod(int row) throws Exception {
		run(() -> table.edit(row, colStatus));
		return onFx(() -> (ComboBox<String>) cell(row, colStatus).getGraphic());
	}

	/** Enter in der Auswahlliste, wie JavaFX es zum Übernehmen auswertet. */
	private static void pressEnter(ComboBox<String> combo) throws Exception {
		run(() -> javafx.event.Event.fireEvent(combo, new KeyEvent(KeyEvent.KEY_RELEASED, "", "", KeyCode.ENTER, false, false, false, false)));
	}

	/** m1 mit Karte 15 € und Bar 3 €, m2 mit Bar 15 €, je Preis 18 €. */
	private void payments() {
		m1.setPrice(1800);
		Payments.add(m1, PaymentStatus.CARD, 1500, DAY);
		Payments.add(m1, PaymentStatus.CASH, 300, DAY);
		m2.setPrice(1800);
		Payments.add(m2, PaymentStatus.CASH, 1500, DAY);
	}

	@Test
	void auswahlFolgtDerBuchungDerZeile() throws Exception {
		payments();
		show();

		assertEquals(List.of("Offen"), List.copyOf(editMethod(1).getItems()), "mehrere Zahlungen");
		assertEquals(List.of("Offen", "Bar", "Karte", "Überweisung"), List.copyOf(editMethod(2).getItems()), "eine Zahlung");
		assertEquals(List.of("Offen"), List.copyOf(editMethod(1).getItems()), "auch beim zweiten Mal");
	}

	@Test
	void tooltipNurBeiEingeschraenkterAuswahl() throws Exception {
		payments();
		show();

		assertEquals("Arten in den Sitzdetails ändern", onFx(() -> cell(1, colStatus).getTooltip().getText()));
		assertNull(onFx(() -> cell(2, colStatus).getTooltip()));
		assertNull(onFx(() -> cell(0, colStatus).getTooltip()), "der Gruppenkopf hat keinen");

		run(() -> {
			Payments.remove(m1, m1.getPayments().get(1).getId());
			tree.show(nodes());
		});
		assertNull(onFx(() -> cell(1, colStatus).getTooltip()), "mit einer Zahlung ist die Auswahl wieder frei");
	}

	/** Öffnen und Enter ohne Auswahl darf keine Zahlung entfernen, auch wenn nur "Offen" zur Wahl steht. */
	@Test
	void enterOhneAuswahlLaesstDieZahlungenStehen() throws Exception {
		payments();
		show();

		pressEnter(editMethod(1));
		pressEnter(editMethod(2));

		assertFalse(committed.contains("Offen"), committed.toString());
		assertTrue(outcomes.stream().allMatch(outcome -> outcome == PaymentCell.Outcome.UNCHANGED), outcomes.toString());
		assertEquals(2, m1.getPayments().size());
		assertEquals(1, m2.getPayments().size());
	}

	/** "Offen" bei mehreren Zahlungen fragt erst; nach dem Abbruch zeigt die neu gezeichnete Zelle wieder den alten Wert. */
	@Test
	void nachAbgebrochenerRueckfrageZeigtDieZelleDenAltenWert() throws Exception {
		payments();
		show();

		ComboBox<String> combo = editMethod(1);
		run(() -> combo.setValue("Offen"));
		pressEnter(combo);

		assertEquals(List.of(PaymentCell.Outcome.CONFIRM_REMOVAL), outcomes);
		run(() -> tree.show(nodes())); // wie der Neuaufbau, den der Controller danach anfordert
		assertEquals("Karte + Bar", onFx(() -> cell(1, colStatus).getText()));
		assertEquals(2, m1.getPayments().size());
	}

	@Test
	void gewaehlteArtZahltDenRest() throws Exception {
		payments();
		show();

		ComboBox<String> combo = editMethod(2);
		run(() -> combo.setValue("Karte"));
		pressEnter(combo);

		assertEquals(List.of("Karte"), committed);
		assertEquals(List.of(PaymentStatus.CASH, PaymentStatus.CARD), m2.getPaymentMethods());
		assertEquals(0, m2.getOpenCents());
		run(() -> tree.show(nodes()));
		assertEquals("Bar + Karte", onFx(() -> cell(2, colStatus).getText()));
	}

	@Test
	void abgeholtTrifftRichtigeBuchungInGruppierterSortierterTabelle() throws Exception {
		show();
		run(() -> {
			colFirst.setSortType(TreeTableColumn.SortType.DESCENDING);
			table.getSortOrder().setAll(List.of(colFirst));
		});
		// jetzt: 0 Müller (2), 1 m2, 2 m1, 3 Schmidt (1), 4 s1
		assertSame(m2, onFx(() -> ((TicketRow.BookingRow) table.getTreeItem(1).getValue()).dto().getBooking()));

		run(() -> ((CheckBox) cell(2, colCollected).getGraphic()).fire());

		assertTrue(m1.isCollected(), "die Buchung der Zeile ist abgeholt");
		assertFalse(m2.isCollected());
		assertFalse(s1.isCollected());
	}
}
