package de.eltviller_carneval_verein.karten.ui.sales;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.stream.Stream;

import de.eltviller_carneval_verein.karten.model.Booking;
import de.eltviller_carneval_verein.karten.model.BookingCancellation;
import de.eltviller_carneval_verein.karten.model.PaymentStatus;
import de.eltviller_carneval_verein.karten.ui.EditingUnits;
import de.eltviller_carneval_verein.karten.ui.StatusMessage;
import de.eltviller_carneval_verein.karten.ui.input.DateTimeInput;
import de.eltviller_carneval_verein.karten.ui.input.InputFeedback;
import de.eltviller_carneval_verein.karten.ui.input.InputIssue;
import de.eltviller_carneval_verein.karten.ui.input.SpinnerInput;
import de.eltviller_carneval_verein.karten.util.MoneyFormat;
import de.eltviller_carneval_verein.karten.validation.EntityLabels;
import de.eltviller_carneval_verein.karten.validation.Severity;
import de.eltviller_carneval_verein.karten.validation.ValidationIssue;
import javafx.beans.InvalidationListener;
import javafx.beans.binding.Bindings;
import javafx.beans.value.ObservableValue;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.shape.SVGPath;
import javafx.scene.shape.StrokeLineCap;
import javafx.stage.Popup;
import javafx.stage.Window;
import javafx.stage.WindowEvent;
import javafx.util.StringConverter;

/**
 * Kartendetails einer Buchung oder mehrerer Buchungen in einem Popup. Der Dialog ändert das Modell erst mit
 * "Anwenden" (bei "Buchungen sofort speichern" heißt der Knopf "Speichern" und speichert auch gleich); "Abbrechen"
 * (oder Esc) verwirft die Eingaben. Bei mehreren Buchungen stehen ihre Plätze oben (kurz,
 * Tooltip mit jedem Platz), die Felder zeigen den gemeinsamen Wert oder "verschieden", und nur geänderte Felder gelten
 * für alle (siehe {@link SeatBulkEdit}). Der Preis ist der effektive Preis; der Rollstuhlplatz gehört zur Bestuhlung
 * und steht nur als Hinweis da. Ohne Bearbeitungsmodus sind die Felder gesperrt und der Dialog hat nur "Schließen".
 *
 * <p>
 * Die Zahlungen stehen in einer Tabelle ({@link PaymentEdit}, KARV-199): bei einer Buchung ihre Zahlungen mit dem Stand,
 * bei mehreren nur neue, die auf die Sitze verteilt werden. Ist ein Betrag abgelehnt, übernimmt "Anwenden" nichts.
 */
public final class SeatDetailPopup {

	private static final String MIXED = "verschieden";
	private static final double SUMMARY_MAX_WIDTH = 340;
	private static final double SUMMARY_MAX_HEIGHT = 90;
	/** Breite von Datum, Art und Betrag in der Tabelle der Zahlungen (Zeilen und Überschrift). */
	private static final double[] PAYMENT_WIDTHS = { 95, 125, 85 };

	private final SeatBulkEdit edit;
	private final boolean editMode;
	private final boolean saveImmediately;
	private final Runnable onApplied;
	private final Popup popup = new Popup();
	/** Je Datumsfeld: löst einen nicht lesbaren Text auf (siehe {@link #dateField}); läuft vor "Anwenden" bzw. "Speichern". */
	private final List<Runnable> dateResolvers = new ArrayList<>();
	private Label totalValue;
	/** Die Zeilen der Zahlungen, in derselben Reihenfolge wie {@link PaymentEdit#rows()}. */
	private final VBox paymentLines = new VBox(4);
	/** Bei einer Buchung der Stand, bei mehreren "bezahlt X von Y". */
	private final Label paymentState = new Label();
	/** Bei mehreren Buchungen die Verteilung der neuen Zahlungen oder warum sie sich nicht anwenden lassen. */
	private final Label paymentPreview = new Label();

	/**
	 * @param bookings  die Buchungen, die der Dialog zeigt und ändert (mindestens eine)
	 * @param editMode  {@code false}: nur ansehen
	 * @param saveImmediately {@code true} bei "Buchungen sofort speichern": Der Knopf heißt "Speichern" statt "Anwenden" und
	 *                  speichert gleich nach dem Übernehmen ({@link BookingAutoSave#flushActive()}), ohne die Wartezeit des
	 *                  {@code ChangeTrigger} abzuwarten
	 * @param onApplied wird nach dem Übernehmen aufgerufen, damit die Ansicht sich neu zeichnet
	 */
	public SeatDetailPopup(List<Booking> bookings, boolean editMode, boolean saveImmediately, Runnable onApplied) {
		this.edit = new SeatBulkEdit(bookings);
		this.editMode = editMode;
		this.saveImmediately = saveImmediately;
		this.onApplied = onApplied;
		popup.setAutoHide(!editMode); // Mit Eingaben im Dialog soll ein Klick daneben sie nicht verwerfen
		popup.setHideOnEscape(true);
		popup.getContent().add(buildContent());
	}

	public Popup popup() {
		return popup;
	}

	/**
	 * Zeigt den Dialog. Mit Eingabemöglichkeit zählen seine Buchungen als in Bearbeitung ({@link EditingUnits}), bis der
	 * Dialog schließt (Anwenden, Abbrechen, Esc, Fenster zu): Ein fremder Stand dafür wird zurückgestellt, statt die
	 * Eingaben zu überschreiben. Ohne Bearbeitungsmodus gibt es nichts einzugeben.
	 */
	public void show(Window owner, double screenX, double screenY) {
		if (editMode) {
			EditingUnits.getInstance().begin(this, edit.bookings());
			// Ein Handler statt setOnHidden: Die Saalansicht setzt den Handler beim Schließen auf null
			popup.addEventHandler(WindowEvent.WINDOW_HIDDEN, event -> EditingUnits.getInstance().end(this));
		}
		try {
			popup.show(owner, screenX, screenY);
		} catch (RuntimeException e) {
			// Nie gezeigt, also nie geschlossen: Die Buchungen blieben sonst bis zum Neustart "in Bearbeitung"
			EditingUnits.getInstance().end(this);
			throw e;
		}
		// Ein Popup bekommt die Stylesheets der Haupt-Szene nicht mit: Buttons, Felder usw. sähen sonst anders aus
		popup.getScene().getStylesheets().add(HallOverviewController.APP_STYLESHEET);
	}

	private GridPane buildContent() {
		GridPane grid = new GridPane();
		grid.setHgap(8);
		grid.setVgap(6);
		grid.setStyle(HallOverviewController.DETAIL_POPUP_STYLE);
		int row = 0;

		grid.add(buildHeader(), 0, row++, 2, 1);

		List<Booking> seats = edit.bookings();
		TextField lastNameField = textField(edit.lastName(), "Nachname");
		DateInput reservedOn = dateField(edit.reservationDate(), "Reservierungsdatum");
		CheckBox collectedBox = checkBox("Abgeholt", edit.collected());
		DateInput collectedOn = dateField(edit.collectionDate(), "Abholdatum");
		// Wird eine Aktion im Dialog gesetzt, zeigt ihr Datum gleich den heutigen Tag (wie es "Anwenden" einträgt)
		prefillOnAction(reservedOn, seats.stream().noneMatch(Booking::isReserved), () -> !lastNameField.getText().isBlank(), lastNameField.textProperty());
		prefillOnAction(collectedOn, seats.stream().noneMatch(Booking::isCollected), () -> collectedBox.isSelected() && !collectedBox.isIndeterminate(),
				collectedBox.selectedProperty());

		grid.addRow(row++, new Label("Nachname:"), lastNameField);
		grid.addRow(row++, new Label("Vorname:"), textField(edit.firstName(), "Vorname"));
		grid.addRow(row++, new Label("Reserviert am:"), reservedOn.box());
		grid.addRow(row++, new Label("Preis (€):"), priceSpinner());

		if (seats.size() > 1) {
			totalValue = boldLabel("");
			grid.addRow(row++, new Label("Gesamt:"), totalValue);
		}
		grid.add(paymentBlock(), 0, row++, 2, 1);
		lastNameField.textProperty().addListener((obs, oldVal, newVal) -> refreshAmounts()); // der Stand nennt "Reserviert"
		refreshAmounts();

		HBox checkboxRow = new HBox(12, collectedBox);
		checkboxRow.setAlignment(Pos.CENTER_LEFT);
		// Rollstuhlplatz: nur lesbar aus der Momentaufnahme (geändert wird er im Hallen-Editor)
		if (edit.bookings().stream().allMatch(Booking::isWheelchairAccessible)) {
			checkboxRow.getChildren().add(new Label(edit.bookings().size() == 1 ? "Rollstuhlplatz" : "Alle Rollstuhlplätze"));
		}
		grid.add(checkboxRow, 0, row++, 2, 1);
		grid.addRow(row++, new Label("Abgeholt am:"), collectedOn.box());

		grid.addRow(row++, new Label("Kommentar:"), textField(edit.comment(), "Kommentar"));
		grid.add(buildButtonBar(), 0, row, 2, 1);
		return grid;
	}

	private Node buildHeader() {
		List<Booking> bookings = edit.bookings();
		if (bookings.size() == 1) {
			Booking booking = bookings.get(0);
			return boldLabel(booking.getTableLabel() + " · Sitz " + booking.getSeatNumber() + (booking.isUnassigned() ? " (ohne Platz)" : ""));
		}
		Label summary = new Label(SeatListSummary.headline(bookings));
		summary.setWrapText(true);
		summary.setMaxWidth(SUMMARY_MAX_WIDTH);
		summary.setMaxHeight(SUMMARY_MAX_HEIGHT); // Bei der ganzen Halle wäre der Text höher als der Dialog: abgeschnitten mit "…"
		Tooltip.install(summary, new Tooltip(SeatListSummary.tooltip(bookings)));
		return new VBox(2, boldLabel(bookings.size() + " Sitze"), summary);
	}

	private static Label boldLabel(String text) {
		Label label = new Label(text);
		label.setStyle("-fx-font-weight: bold;");
		return label;
	}

	private TextField textField(SeatBulkEdit.Field<String> field, String prompt) {
		Optional<String> common = field.common();
		TextField textField = new TextField(common.orElse(""));
		textField.setPromptText(common.isPresent() ? prompt : MIXED);
		textField.setDisable(!editMode);
		textField.textProperty().addListener((obs, oldVal, newVal) -> field.change(newVal));
		return textField;
	}

	/**
	 * Datumsfeld einer Aktion (Reservierung, Abholung) mit Knopf "×" zum Löschen. Ein leeres Feld bei vorhandenem
	 * gemeinsamem Datum löscht es; bei "verschieden" heißt leer "nicht geändert", gelöscht wird dort nur mit "×". Ein nicht
	 * lesbarer Text wird wie in {@link DateText} aufgelöst.
	 */
	private DateInput dateField(SeatBulkEdit.Field<LocalDate> field, String name) {
		TextField textField = new TextField(field.common().map(DateTimeInput::formatDate).orElse(""));
		textField.setPromptText(field.common().isEmpty() && !field.allEmpty() ? MIXED : "tt.mm.jjjj");
		textField.setPrefWidth(115); // breit genug für "verschieden"
		textField.setAlignment(Pos.CENTER_LEFT); // Text senkrecht mittig, waagerecht links
		textField.setDisable(!editMode);
		String initialText = textField.getText();
		DateText date = new DateText(textField, name, field.allEmpty(), typed -> {
			if (typed != null) {
				field.change(typed);
			} else if (field.common().isPresent()) {
				field.clear();
			} else {
				field.change(null);
			}
		});
		dateResolvers.add(date::resolve);

		Button clearButton = crossButton(textField, "Datum löschen");
		clearButton.setOnAction(event -> {
			textField.clear(); // zuerst: der Text-Listener meldet "leer" und darf das Löschen nicht wieder zurücknehmen
			field.clear();
			date.accepted = ""; // bewusst gelöscht: Dahin springt ein nicht lesbarer Text danach zurück
			textField.setPromptText("tt.mm.jjjj");
		});
		HBox box = new HBox(4, textField, clearButton);
		box.setAlignment(Pos.CENTER_LEFT);
		return new DateInput(box, textField, initialText);
	}

	/**
	 * Liest den Text eines Datumsfelds, streng im Format {@code dd.MM.yyyy}. Ein nicht lesbarer Text meldet {@code INP-002}
	 * (bei Fokusverlust und vor "Anwenden"): Hatte das Feld noch nie ein Datum, gilt dann heute, sonst springt der Text auf
	 * das letzte lesbare Datum zurück.
	 */
	private final class DateText {

		private final TextField textField;
		private final String name;
		/** Beim Öffnen hatte keine der Buchungen bzw. Zahlungen im Feld ein Datum. */
		private final boolean noDateYet;
		/** Der Text, der zum Stand des Feldes gehört: Dahin springt ein nicht lesbarer Text zurück. */
		private String accepted;

		/** @param onDate bekommt jedes lesbare Datum und {@code null}, wenn das Feld leer ist */
		DateText(TextField textField, String name, boolean noDateYet, Consumer<LocalDate> onDate) {
			this.textField = textField;
			this.name = name;
			this.noDateYet = noDateYet;
			accepted = textField.getText();
			textField.textProperty().addListener((obs, oldVal, newVal) -> {
				if (newVal == null || newVal.isBlank()) {
					onDate.accept(null);
					return; // Leer ist nur ein Zwischenstand beim Tippen: "accepted" bleibt das letzte lesbare Datum
				}
				DateTimeInput.parseDate(newVal).ifPresent(date -> {
					onDate.accept(date);
					accepted = newVal;
				});
			});
			textField.focusedProperty().addListener((obs, wasFocused, isFocused) -> {
				if (!isFocused) {
					resolve();
				}
			});
		}

		void resolve() {
			String text = textField.getText();
			if (text == null || text.isBlank() || DateTimeInput.parseDate(text).isPresent()) {
				return;
			}
			ValidationIssue issue = InputIssue.NOT_A_DATE.toIssue(fieldLabel(name), InputFeedback.displayText(text));
			// Wie in den Tabellen: Hatte das Feld noch nie ein Datum (beim Öffnen keins, und es wurde auch keins gelesen),
			// gilt heute; sonst springt der Text auf das letzte lesbare Datum zurück ("" nach "×")
			if (accepted.isEmpty() && noDateYet) {
				InputFeedback.reportAfterChange(issue, textField);
				textField.setText(DateTimeInput.formatDate(LocalDate.now()));
			} else {
				InputFeedback.report(issue, textField);
				textField.setText(accepted);
			}
		}
	}

	/** Bezeichnung eines Feldes in Meldungen: mit dem Platz, bei mehreren Buchungen mit der Anzahl ("Preis von 12 Sitzen"). */
	private String fieldLabel(String name) {
		List<Booking> bookings = edit.bookings();
		return InputFeedback.label(name, bookings.size() == 1 ? EntityLabels.booking(bookings.get(0)) : bookings.size() + " Sitzen");
	}

	/** Ein Knopf mit Kreuz, so hoch wie das Eingabefeld daneben. */
	private Button crossButton(TextField textField, String tooltip) {
		// Das Kreuz ist gezeichnet, nicht als Zeichen "×" gesetzt: Das Zeichen sitzt in der Schrift tiefer als die Mitte
		Button clearButton = new Button();
		SVGPath cross = new SVGPath();
		cross.setContent("M0,0 L8,8 M8,0 L0,8");
		cross.setFill(null);
		cross.setStrokeWidth(1.6);
		cross.setStrokeLineCap(StrokeLineCap.BUTT);
		cross.strokeProperty().bind(clearButton.textFillProperty()); // Farbe wie der Text des Knopfes (auch wenn gesperrt)
		clearButton.setGraphic(cross);
		clearButton.getStyleClass().add("button-default");
		clearButton.setTooltip(new Tooltip(tooltip));
		clearButton.setDisable(!editMode);
		// Genauso hoch wie das Eingabefeld daneben (der Knopf wäre sonst mit seinem Innenabstand höher)
		clearButton.setStyle("-fx-padding: 0 10px;");
		clearButton.minHeightProperty().bind(textField.heightProperty());
		clearButton.prefHeightProperty().bind(textField.heightProperty());
		clearButton.maxHeightProperty().bind(textField.heightProperty());
		return clearButton;
	}

	/** Ein Datumsfeld des Dialogs: die Zeile, das Textfeld und der Text beim Öffnen. */
	private record DateInput(HBox box, TextField text, String initialText) {
	}

	/**
	 * Zeigt im Datumsfeld gleich den heutigen Tag, sobald die zugehörige Aktion im Dialog gesetzt wird (Name eingetragen,
	 * "Abgeholt" angehakt), und stellt den Text von vorhin wieder her, wenn sie zurückgenommen wird.
	 * Das gilt nur, wenn keine der Buchungen die Aktion schon hat (sonst trägt "Anwenden" das Datum je Buchung ein) und
	 * nur, solange der Nutzer das Datum nicht selbst geändert hat. Das Datum bleibt wie jedes Datum änderbar.
	 */
	private void prefillOnAction(DateInput date, boolean nothingDoneYet, BooleanSupplier actionDone, ObservableValue<?> trigger) {
		if (!editMode || !nothingDoneYet) {
			return;
		}
		String[] prefilled = { null };
		trigger.addListener((obs, oldVal, newVal) -> {
			if (actionDone.getAsBoolean()) {
				if (prefilled[0] == null && date.text().getText().equals(date.initialText())) {
					prefilled[0] = DateTimeInput.formatDate(LocalDate.now());
					date.text().setText(prefilled[0]);
				}
			} else if (prefilled[0] != null) {
				if (prefilled[0].equals(date.text().getText())) {
					date.text().setText(date.initialText());
				}
				prefilled[0] = null;
			}
		});
	}

	/** Das Preisfeld (Euro mit Komma). */
	private Spinner<Double> priceSpinner() {
		SeatBulkEdit.Field<Integer> field = edit.price();
		PriceSpinnerValueFactory factory = new PriceSpinnerValueFactory(field.common().map(cents -> cents / 100.0).orElse(null));
		Spinner<Double> spinner = new Spinner<>();
		spinner.setValueFactory(factory);
		spinner.setEditable(true);
		spinner.setDisable(!editMode);
		// Nicht übernommene Eingaben (unlesbar): Meldung in der Fußzeile, Editor-Text zurück
		factory.setFieldLabel(fieldLabel("Preis"));
		factory.setRejectionHandler(issue -> SpinnerInput.reject(spinner, issue));
		spinner.setPrefWidth(115); // breit genug für "verschieden"
		spinner.getEditor().setPromptText(field.common().isPresent() ? "" : MIXED);
		// Auf den Text hören (nicht auf den bestätigten Wert): So stimmen die Beträge und "Anwenden"/"Speichern" auch mit
		// noch nicht bestätigter Eingabe. Still lesen: Halb getippte Preise sollen keine Meldung auslösen.
		spinner.getEditor().textProperty().addListener((obs, oldVal, newVal) -> {
			Double euros = factory.parseQuietly(newVal);
			field.change(euros == null ? null : MoneyFormat.toCents(euros));
			refreshAmounts();
		});
		return spinner;
	}

	private CheckBox checkBox(String text, SeatBulkEdit.Field<Boolean> field) {
		CheckBox box = new CheckBox(text);
		Optional<Boolean> common = field.common();
		if (common.isPresent()) {
			box.setSelected(common.get());
		} else {
			box.setAllowIndeterminate(true);
			box.setIndeterminate(true); // "verschieden"
		}
		box.setDisable(!editMode);
		InvalidationListener sync = obs -> field.change(box.isIndeterminate() ? null : box.isSelected());
		box.selectedProperty().addListener(sync);
		box.indeterminateProperty().addListener(sync);
		return box;
	}

	// ---- Zahlungen (KARV-199) ----

	/**
	 * Der Block "Zahlungen": bei mehreren Buchungen oben "bezahlt X von Y", dann die Tabelle, darunter "Zahlung hinzufügen",
	 * bei einer Buchung mit dem Stand rechts, bei mehreren mit der Verteilung darunter.
	 */
	private Node paymentBlock() {
		boolean single = edit.bookings().size() == 1;
		paymentState.setStyle("-fx-font-weight: bold;");
		Button addButton = new Button("Zahlung hinzufügen");
		addButton.getStyleClass().add("button-default");
		addButton.setDisable(!editMode);
		addButton.setOnAction(event -> {
			edit.addPayment(LocalDate.now());
			List<PaymentEdit.Row> rows = edit.payments().rows();
			PaymentLine line = new PaymentLine(rows.get(rows.size() - 1));
			paymentLines.getChildren().add(line);
			refreshAmounts();
			line.amount.requestFocus();
		});
		edit.payments().rows().forEach(row -> paymentLines.getChildren().add(new PaymentLine(row)));

		HBox columns = new HBox(4, columnLabel("Datum", 0), columnLabel("Art", 1), columnLabel("Betrag (€)", 2));
		columns.visibleProperty().bind(Bindings.isNotEmpty(paymentLines.getChildren()));
		columns.managedProperty().bind(columns.visibleProperty());
		HBox title = new HBox(8, new Label("Zahlungen:"));
		HBox footer = new HBox(8, addButton);
		footer.setAlignment(Pos.CENTER_LEFT);
		Region space = new Region();
		HBox.setHgrow(space, Priority.ALWAYS);
		(single ? footer : title).getChildren().addAll(space, paymentState);

		paymentPreview.setWrapText(true);
		paymentPreview.setMaxWidth(SUMMARY_MAX_WIDTH);
		paymentPreview.setMaxHeight(SUMMARY_MAX_HEIGHT); // wie die Plätze oben: abgeschnitten mit "…", ganz im Tooltip
		paymentPreview.visibleProperty().bind(paymentPreview.textProperty().isNotEmpty());
		paymentPreview.managedProperty().bind(paymentPreview.visibleProperty());
		Tooltip fullPreview = new Tooltip();
		fullPreview.setWrapText(true);
		fullPreview.setMaxWidth(2 * SUMMARY_MAX_WIDTH);
		fullPreview.textProperty().bind(paymentPreview.textProperty());
		paymentPreview.setTooltip(fullPreview);
		return new VBox(4, title, columns, paymentLines, footer, paymentPreview);
	}

	private static Label columnLabel(String text, int column) {
		Label label = new Label(text);
		label.setPrefWidth(PAYMENT_WIDTHS[column]);
		return label;
	}

	/** Eine Zeile der Zahlungen: Datum, Art, Betrag und ein Knopf zum Entfernen. */
	private final class PaymentLine extends HBox {

		private final DateText date;
		private final TextField amount;

		PaymentLine(PaymentEdit.Row row) {
			super(4);
			setAlignment(Pos.CENTER_LEFT);
			TextField dateField = new TextField(row.date() == null ? "" : DateTimeInput.formatDate(row.date()));
			dateField.setPromptText("tt.mm.jjjj");
			dateField.setPrefWidth(PAYMENT_WIDTHS[0]);
			dateField.setDisable(!editMode);
			date = new DateText(dateField, "Bezahldatum", row.date() == null, typed -> change(index -> edit.payments().setDate(index, typed)));

			ComboBox<PaymentStatus> method = methodCombo(row.method());
			method.valueProperty().addListener((obs, oldVal, newVal) -> change(index -> edit.payments().setMethod(index, newVal)));

			amount = new TextField(row.amount() == null ? "" : MoneyFormat.formatAmount(row.amount()));
			amount.setPrefWidth(PAYMENT_WIDTHS[2]);
			amount.setAlignment(Pos.CENTER_RIGHT);
			amount.setDisable(!editMode);
			amount.textProperty().addListener((obs, oldVal, newVal) -> change(index -> edit.payments().setAmountText(index, newVal)));
			amount.focusedProperty().addListener((obs, wasFocused, isFocused) -> {
				if (!isFocused) {
					change(this::confirmAmount);
				}
			});

			Button removeButton = crossButton(amount, "Zahlung entfernen");
			removeButton.setOnAction(event -> {
				// zuerst die Zeile: Verliert dabei eines ihrer Felder den Fokus, findet es keine fremde Zahlung mehr
				int index = paymentLines.getChildren().indexOf(this);
				paymentLines.getChildren().remove(index);
				edit.payments().remove(index);
				refreshAmounts();
			});
			getChildren().addAll(dateField, method, amount, removeButton);
		}

		/** Ändert die Zahlung dieser Zeile; ihre Stelle verschiebt sich, wenn eine Zeile darüber entfernt wird. */
		private void change(IntConsumer action) {
			int index = paymentLines.getChildren().indexOf(this);
			if (index >= 0) {
				action.accept(index);
				refreshAmounts();
			}
		}

		/** Beim Verlassen des Feldes: meldet einen unlesbaren Betrag und schreibt einen lesbaren als "15,00". */
		private void confirmAmount(int index) {
			PaymentEdit.Row row = edit.payments().rows().get(index);
			if (row.unreadable() != null) {
				reportError(index);
			} else if (row.amount() != null) {
				amount.setText(MoneyFormat.formatAmount(row.amount()));
			}
		}

		/** Meldet, warum sich die Zeile nicht übernehmen lässt; {@code false}, wenn nichts dagegen spricht. */
		private boolean reportError(int index) {
			Optional<ValidationIssue> issue = edit.payments().rowError(index, fieldLabel("Betrag"));
			issue.ifPresent(rejected -> InputFeedback.report(rejected, amount));
			return issue.isPresent();
		}
	}

	private ComboBox<PaymentStatus> methodCombo(PaymentStatus method) {
		ComboBox<PaymentStatus> combo = new ComboBox<>();
		combo.getItems().setAll(Stream.of(PaymentStatus.values()).filter(PaymentStatus::isMethod).toList());
		combo.setConverter(new StringConverter<PaymentStatus>() {
			@Override
			public String toString(PaymentStatus status) {
				return status == null ? "" : status.getDisplayName();
			}

			@Override
			public PaymentStatus fromString(String string) {
				return null; // Bei fixer ComboBox-Auswahl nicht erforderlich
			}
		});
		combo.setValue(method);
		combo.setPrefWidth(PAYMENT_WIDTHS[1]);
		combo.setDisable(!editMode);
		return combo;
	}

	/** Meldet die erste abgelehnte Zahlung; {@code true}, wenn "Anwenden" nichts übernehmen darf. */
	private boolean paymentsRejected() {
		for (int index = 0; index < paymentLines.getChildren().size(); index++) {
			PaymentLine line = (PaymentLine) paymentLines.getChildren().get(index);
			if (line.reportError(index)) {
				line.amount.requestFocus();
				return true;
			}
		}
		Optional<String> error = edit.paymentError();
		error.ifPresent(text -> StatusMessage.getInstance().show(Severity.ERROR, text));
		return error.isPresent();
	}

	/** Gesamtpreis, Stand und Verteilung folgen den Eingaben. */
	private void refreshAmounts() {
		if (totalValue == null) {
			paymentState.setText(edit.paymentState());
			return;
		}
		totalValue.setText(MoneyFormat.formatCents(edit.totalCents()));
		paymentState.setText(edit.paymentHeader());
		Optional<String> error = edit.paymentError();
		paymentPreview.setText(error.orElseGet(edit::paymentPreview));
		paymentPreview.setStyle(error.isPresent() ? "-fx-text-fill: -fx-status-error-text;" : "");
	}

	private HBox buildButtonBar() {
		HBox buttonBar = new HBox(8);
		buttonBar.setAlignment(Pos.CENTER_RIGHT);
		if (editMode) {
			Button cancelButton = new Button("Abbrechen");
			cancelButton.getStyleClass().add("button-default");
			cancelButton.setOnAction(event -> popup.hide());
			Button applyButton = new Button(saveImmediately ? "Speichern" : "Anwenden");
			applyButton.getStyleClass().add("button-primary");
			applyButton.setOnAction(event -> {
				// Eine abgelehnte Eingabe (der Klick auf "Anwenden" bzw. "Speichern" löst sie aus): nichts übernehmen, der Dialog und die Auswahl bleiben
				if (SpinnerInput.blockSaveIfScreenInputRejected(applyButton)) {
					return;
				}
				// Nicht lesbare Daten zuerst auflösen (heute bzw. alter Stand), der Klick löst den Fokusverlust nicht immer aus
				dateResolvers.forEach(Runnable::run);
				paymentLines.getChildren().forEach(line -> ((PaymentLine) line).date.resolve());
				if (paymentsRejected()) {
					return;
				}
				// Ein gelöschter Nachname, bei dem andere Daten bleiben: stornieren oder nur den Namen löschen (KARV-121)
				Map<Booking, Booking> removals = edit.nameRemovalsLeavingData();
				NameRemovalDialog.Choice choice = removals.isEmpty() ? NameRemovalDialog.Choice.NAME_ONLY
						: NameRemovalDialog.ask(List.copyOf(removals.values()), popup);
				if (choice == NameRemovalDialog.Choice.ABORT) {
					return;
				}
				edit.apply();
				if (choice == NameRemovalDialog.Choice.CANCEL_BOOKINGS) {
					BookingCancellation.cancel(List.copyOf(removals.keySet()));
				}
				popup.hide();
				onApplied.run();
				if (saveImmediately) {
					BookingAutoSave.flushActive();
				}
			});
			buttonBar.getChildren().addAll(cancelButton, applyButton);
		} else {
			Button closeButton = new Button("Schließen");
			closeButton.getStyleClass().add("button-primary");
			closeButton.setOnAction(event -> popup.hide());
			buttonBar.getChildren().add(closeButton);
		}
		return buttonBar;
	}
}
