package de.eltviller_carneval_verein.karten.ui.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import de.eltviller_carneval_verein.karten.model.Booking;
import de.eltviller_carneval_verein.karten.model.PaymentStatus;
import de.eltviller_carneval_verein.karten.model.Payments;
import de.eltviller_carneval_verein.karten.model.Presentation;
import de.eltviller_carneval_verein.karten.util.PaymentState;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.ComboBox;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;

/** Die Zelle "Zahlungsart" der Sitz-Tabelle im Event-Editor (KARV-199). */
class PaymentMethodCellTest {

	private static final LocalDate DAY = LocalDate.of(2026, 12, 14);

	private final Presentation presentation = new Presentation();
	private final List<String> committed = new ArrayList<>();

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

	/** Zeile 0 mit Bar 3 € und Karte 15 €, Zeile 1 unbezahlt, je Preis 18 €. */
	private TableView<Booking> table() {
		Booking split = presentation.addBooking();
		split.setPrice(1800);
		Payments.add(split, PaymentStatus.CASH, 300, DAY);
		Payments.add(split, PaymentStatus.CARD, 1500, DAY);
		Booking unpaid = presentation.addBooking();
		unpaid.setPrice(1800);

		TableView<Booking> table = new TableView<>();
		table.setEditable(true);
		TableColumn<Booking, String> column = new TableColumn<>("Zahlungsart");
		column.setCellValueFactory(cell -> new SimpleStringProperty(PaymentState.methodsText(cell.getValue())));
		column.setCellFactory(col -> new PaymentMethodCell());
		column.setOnEditCommit(commit -> committed.add(commit.getNewValue()));
		table.getColumns().add(column);
		table.getItems().setAll(List.of(split, unpaid));
		new Scene(table, 300, 200);
		table.applyCss();
		table.layout();
		return table;
	}

	private static PaymentMethodCell cell(TableView<Booking> table, int row) {
		for (Node node : table.lookupAll(".table-cell")) {
			if (node instanceof PaymentMethodCell cell && cell.getIndex() == row && !cell.isEmpty()) {
				return cell;
			}
		}
		throw new AssertionError("keine Zelle in Zeile " + row);
	}

	private static ComboBox<?> edit(TableView<Booking> table, int row) {
		table.edit(row, table.getColumns().get(0));
		return (ComboBox<?>) cell(table, row).getGraphic();
	}

	@Test
	void choicesAndTooltipFollowTheBooking() throws Exception {
		onFx(() -> {
			TableView<Booking> table = table();
			assertEquals("Bar + Karte", cell(table, 0).getText());
			assertEquals("Arten in den Sitzdetails ändern", cell(table, 0).getTooltip().getText());
			assertNull(cell(table, 1).getTooltip());
			assertEquals(List.of("Offen"), List.copyOf(edit(table, 0).getItems()));
			assertEquals(List.of("Offen", "Bar", "Karte", "Überweisung"), List.copyOf(edit(table, 1).getItems()));
			return null;
		});
	}

	@Test
	void enterWithoutChoosingNeverMeansOpen() throws Exception {
		onFx(() -> {
			Event.fireEvent(edit(table(), 0), new KeyEvent(KeyEvent.KEY_RELEASED, "", "", KeyCode.ENTER, false, false, false, false));
			return null;
		});
		assertFalse(committed.contains("Offen"), committed.toString());
	}
}
