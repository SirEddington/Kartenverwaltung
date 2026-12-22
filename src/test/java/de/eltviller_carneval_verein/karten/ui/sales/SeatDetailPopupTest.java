package de.eltviller_carneval_verein.karten.ui.sales;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import de.eltviller_carneval_verein.karten.model.Booking;
import de.eltviller_carneval_verein.karten.model.Event;
import de.eltviller_carneval_verein.karten.model.Payment;
import de.eltviller_carneval_verein.karten.model.PaymentStatus;
import de.eltviller_carneval_verein.karten.model.Presentation;
import de.eltviller_carneval_verein.karten.ui.StatusLabel;
import de.eltviller_carneval_verein.karten.ui.StatusMessage;
import de.eltviller_carneval_verein.karten.util.PaymentState;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextField;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;

/** Die Verdrahtung der Zahlungen im Sitz-Dialog (KARV-199); die Regeln prüft {@link PaymentEditTest}. */
class SeatDetailPopupTest {

	private static final LocalDate DAY = LocalDate.of(2026, 12, 14);

	private final Presentation presentation = new Event().addPresentation("Freitag");
	private final TestBookings places = new TestBookings();

	@BeforeAll
	static void startToolkit() {
		try {
			Platform.startup(() -> {
			});
		} catch (IllegalStateException alreadyStarted) {
			// der Toolkit läuft schon (anderer Test im selben Lauf)
		}
		Platform.setImplicitExit(false);
	}

	private Booking seat(int number, int price) {
		Booking booking = places.booking(presentation, "A", 1, number);
		booking.setLastName("Müller");
		booking.setPrice(price);
		return booking;
	}

	private static List<String> payments(Booking booking) {
		return booking.getPayments().stream().map(p -> p.getMethod() + " " + p.getAmount() + " " + p.getDate()).toList();
	}

	/** Der offene Dialog über einem Fenster mit Fußzeile (ohne sie käme jede Meldung als modaler Dialog). */
	private static final class Dialog implements AutoCloseable {

		private final Stage stage = new Stage();
		private final SeatDetailPopup popup;
		private final AtomicInteger applied = new AtomicInteger();

		Dialog(List<Booking> bookings, boolean editMode) {
			stage.setScene(new Scene(new StackPane(new StatusLabel()), 300, 200));
			stage.show();
			popup = new SeatDetailPopup(bookings, editMode, false, applied::incrementAndGet);
			popup.show(stage, 50, 50);
			layout();
		}

		private void layout() {
			content().applyCss();
			popup.popup().getScene().getRoot().layout();
		}

		Parent content() {
			return (Parent) popup.popup().getContent().get(0);
		}

		Button button(String text) {
			return content().lookupAll(".button").stream().map(Button.class::cast).filter(b -> text.equals(b.getText())).findFirst().orElseThrow();
		}

		void press(String text) {
			button(text).fire();
			layout();
		}

		/** Die Zeilen der Tabelle: jede trägt genau eine Auswahl der Zahlungsart. */
		List<Parent> lines() {
			return content().lookupAll(".combo-box").stream().map(Node::getParent).toList();
		}

		private static <T> List<T> parts(Parent line, Class<T> type) {
			return line.getChildrenUnmodifiable().stream().filter(type::isInstance).map(type::cast).toList();
		}

		TextField date(int line) {
			return parts(lines().get(line), TextField.class).get(0);
		}

		TextField amount(int line) {
			return parts(lines().get(line), TextField.class).get(1);
		}

		@SuppressWarnings("unchecked")
		ComboBox<PaymentStatus> method(int line) {
			return parts(lines().get(line), ComboBox.class).get(0);
		}

		void remove(int line) {
			parts(lines().get(line), Button.class).get(0).fire();
			layout();
		}

		boolean shows(String text) {
			return content().lookupAll(".label").stream().map(Label.class::cast).anyMatch(l -> l.isVisible() && text.equals(l.getText()));
		}

		@SuppressWarnings("unchecked")
		void price(String text) {
			((Spinner<Double>) content().lookup(".spinner")).getEditor().setText(text);
		}

		boolean open() {
			return popup.popup().isShowing();
		}

		@Override
		public void close() {
			popup.popup().hide();
			StatusMessage.getInstance().clear();
			stage.hide();
		}
	}

	private static void onFx(Runnable action) throws Exception {
		CompletableFuture<Void> result = new CompletableFuture<>();
		Platform.runLater(() -> {
			try {
				action.run();
				result.complete(null);
			} catch (Throwable e) {
				result.completeExceptionally(e);
			}
		});
		result.get(20, TimeUnit.SECONDS);
	}

	@Test
	void rowsStayWithTheirPaymentAfterRemoval() throws Exception {
		Booking booking = seat(1, 1800);
		booking.setPayments(List.of(new Payment("a", PaymentStatus.CARD, 1500, DAY), new Payment("b", PaymentStatus.CASH, 200, DAY),
				new Payment("c", PaymentStatus.CASH, 100, DAY)));
		onFx(() -> {
			try (Dialog dialog = new Dialog(List.of(booking), true)) {
				assertEquals(3, dialog.lines().size());
				dialog.date(0).requestFocus();
				dialog.date(0).setText("unlesbar");
				dialog.remove(0);
				dialog.amount(1).setText("4,5");
				dialog.method(0).setValue(PaymentStatus.TRANSFER);
				dialog.date(0).setText("15.12.2026");
				assertTrue(dialog.shows("Noch 11,50 € offen"));
				dialog.press("Zahlung hinzufügen");
				assertEquals("11,50", dialog.amount(2).getText());
				dialog.press("Anwenden");
				assertFalse(dialog.open());
			}
		});

		assertEquals(List.of("TRANSFER 200 2026-12-15", "CASH 450 2026-12-14", "CASH 1150 " + LocalDate.now()), payments(booking));
		assertEquals("b", booking.getPayments().get(0).getId());
	}

	@Test
	void rejectedAmountAppliesNothingAndASecondClickAddsNothing() throws Exception {
		Booking booking = seat(1, 1500);
		onFx(() -> {
			try (Dialog dialog = new Dialog(List.of(booking), true)) {
				dialog.price("18");
				assertTrue(dialog.shows("Reserviert"));
				dialog.press("Zahlung hinzufügen");
				assertEquals("18,00", dialog.amount(0).getText(), "mit dem im Dialog geänderten Preis");
				for (String rejected : List.of("abc", "", "0")) {
					dialog.amount(0).setText(rejected);
					dialog.press("Anwenden");
					assertTrue(dialog.open(), "abgelehnt: " + rejected);
					assertEquals(1500, booking.getEffectivePrice(), "auch der Preis ist nicht übernommen");
					assertEquals(List.of(), payments(booking));
				}
				assertEquals("INP-005", StatusMessage.getInstance().currentProperty().get().text().substring(0, 7));

				dialog.amount(0).setText("18");
				Button apply = dialog.button("Anwenden");
				apply.fire();
				apply.fire();
				assertFalse(dialog.open());
			}
		});

		assertEquals(List.of("CASH 1800 " + LocalDate.now()), payments(booking));
		assertTrue(booking.isPaid());
	}

	@Test
	void severalSeatsShowHeaderDistributionAndLimit() throws Exception {
		List<Booking> seats = List.of(seat(3, 1500), seat(4, 1500), seat(5, 1500), seat(6, 1500));
		onFx(() -> {
			try (Dialog dialog = new Dialog(seats, true)) {
				assertTrue(dialog.shows("bezahlt 0,00 € von 60,00 €"));
				double height = dialog.popup.popup().getHeight();
				dialog.press("Zahlung hinzufügen");
				assertEquals("60,00", dialog.amount(0).getText());
				dialog.amount(0).setText("50");
				dialog.press("Zahlung hinzufügen");
				assertEquals("10,00", dialog.amount(1).getText());
				dialog.method(1).setValue(PaymentStatus.CARD);
				assertTrue(dialog.shows("A1-3 Bar 15,00 · A1-4 Bar 15,00 · A1-5 Bar 15,00 · A1-6 Bar 5,00 + Karte 10,00"));
				dialog.layout();
				assertTrue(dialog.popup.popup().getHeight() > height, "das Popup wächst mit den Zeilen");

				dialog.amount(1).setText("10,01");
				assertTrue(dialog.shows("Es sind nur 60,00 € offen."));
				dialog.press("Anwenden");
				assertTrue(dialog.open());
				assertTrue(seats.stream().noneMatch(Booking::hasPayments));

				dialog.amount(1).setText("10");
				dialog.press("Anwenden");
			}
		});

		assertTrue(seats.stream().allMatch(Booking::isPaid));
		assertEquals(List.of("CASH 500 " + LocalDate.now(), "CARD 1000 " + LocalDate.now()), payments(seats.get(3)));
	}

	/** Kommt der Standardpreis eines anderen Rechners an, ohne dass jemand tippt, gilt weiter, was der Dialog zeigt. */
	@Test
	void resultMatchesTheShownStateWhenTheStandardPriceChanges() throws Exception {
		presentation.setPrice(1500);
		Booking booking = places.booking(presentation, "A", 1, 1);
		booking.setLastName("Müller");
		onFx(() -> {
			try (Dialog dialog = new Dialog(List.of(booking), true)) {
				dialog.press("Zahlung hinzufügen");
				assertTrue(dialog.shows("Bezahlt"));
				presentation.setPrice(2000);
				dialog.press("Anwenden");
				assertFalse(dialog.open());
			}
		});

		assertEquals("Bezahlt", PaymentState.text(booking));
	}

	@Test
	void sameSeatOnTwoEveningsNamesTheEvening() throws Exception {
		Booking friday = seat(3, 2000);
		Booking saturday = places.booking(new Event().addPresentation("Samstag"), "A", 1, 3);
		saturday.setPrice(1500);
		friday.setId("a");
		saturday.setId("b");
		onFx(() -> {
			try (Dialog dialog = new Dialog(List.of(friday, saturday), true)) {
				dialog.press("Zahlung hinzufügen");
				assertTrue(dialog.shows("Freitag, A1-3 Bar 20,00 · Samstag, A1-3 Bar 15,00"));
			}
		});
	}

	@Test
	void withoutEditModeThePaymentsAreLocked() throws Exception {
		Booking booking = seat(1, 1500);
		booking.setPayments(List.of(new Payment("a", PaymentStatus.CARD, 1500, DAY)));
		onFx(() -> {
			try (Dialog dialog = new Dialog(List.of(booking), false)) {
				assertTrue(dialog.date(0).isDisabled());
				assertTrue(dialog.amount(0).isDisabled());
				assertTrue(dialog.method(0).isDisabled());
				assertTrue(dialog.button("Zahlung hinzufügen").isDisabled());
				assertTrue(dialog.shows("Bezahlt"));
			}
		});
	}
}
