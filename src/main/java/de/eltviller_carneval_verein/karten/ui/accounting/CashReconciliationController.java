package de.eltviller_carneval_verein.karten.ui.accounting;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;

import com.lowagie.text.Document;
import com.lowagie.text.Font;
import com.lowagie.text.FontFactory;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;

import de.eltviller_carneval_verein.karten.model.CashRegisters;
import de.eltviller_carneval_verein.karten.model.Event;
import de.eltviller_carneval_verein.karten.model.Presentation;
import de.eltviller_carneval_verein.karten.repository.ForeignBatch;
import de.eltviller_carneval_verein.karten.repository.RepositoryListener;
import de.eltviller_carneval_verein.karten.repository.StoreEventRepository;
import de.eltviller_carneval_verein.karten.store.UnitKey;
import de.eltviller_carneval_verein.karten.ui.ContentController;
import de.eltviller_carneval_verein.karten.ui.EditingUnits;
import de.eltviller_carneval_verein.karten.ui.EventSaver;
import de.eltviller_carneval_verein.karten.ui.LiveViews;
import de.eltviller_carneval_verein.karten.ui.LiveViews.Registration;
import de.eltviller_carneval_verein.karten.util.MoneyFormat;
import de.eltviller_carneval_verein.karten.ui.UiColors;
import de.eltviller_carneval_verein.karten.ui.accounting.CashFigures.Figures;
import de.eltviller_carneval_verein.karten.ui.accounting.CashFigures.Soll;
import de.eltviller_carneval_verein.karten.ui.input.SpinnerInput;
import de.eltviller_carneval_verein.karten.validation.EntityLabels;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Spinner;
import javafx.scene.control.SpinnerValueFactory;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;

public class CashReconciliationController implements ContentController, Exportable {


	private Event selectedEvent;
	private Presentation selectedPres;
	private boolean editMode = false;

	// Verhindert, dass das programmatische Setzen von Spinner/Kommentarfeld (beim
	// Laden einer Vorstellung) fälschlich als Nutzereingabe interpretiert wird.
	private boolean updatingFromModel = false;

	// true, solange die Ansicht in einem gezeigten Fenster steht (nur dann ist die Vorstellung bei EditingUnits gemeldet)
	private boolean shown = false;
	private final StoreEventRepository eventRepository = StoreEventRepository.getInstance();
	// Fremde Änderungen am gezeigten Event: Die Zahlen werden neu berechnet. Ein neu zusammengesetztes Event (anderes
	// Objekt) bindet die Shell mit setEvent neu
	private final RepositoryListener<Event> foreignChanges = new RepositoryListener<>() {
		private final RepositoryListener<Event> refreshing = LiveViews.onFxThread(
				units -> LiveViews.touches(units, selectedEvent, selectedPres), CashReconciliationController.this::refresh);

		@Override
		public void changedByOthers(Event event, ForeignBatch<Event> batch) {
			refreshing.changedByOthers(event, batch);
		}

		@Override
		public void changedElsewhere(Event event, Set<UnitKey> units) {
			refreshing.changedElsewhere(event, units);
		}
	};

	/** Ohne Ist-Betrag: im Spinner und als Differenz. */
	private static final String NO_AMOUNT = "–";
	/** Nichts zu zeigen (kein Event, oder eines ohne Vorstellung und ohne sichtbare Kasse). */
	private static final Figures NO_FIGURES = new Figures(null, null, false, null, null, false);

	/** Ohne etwas zu zeigen: alles 0. */
	private static final Soll NO_SOLL = CashFigures.soll(List.of());

	// Zuletzt in refresh() berechnete Rohwerte (Cent/Anzahl), damit der Export
	// dieselben Zahlen nutzt wie die Anzeige, ohne formatierte Label-Strings
	// zurückparsen zu müssen.
	private Soll soll = NO_SOLL;
	// Ist-Betrag, Kommentar, Hinweise und Bearbeitbarkeit am wirksamen Stand der Kassen (KARV-144)
	private Figures figures = NO_FIGURES;

	@FXML
	private Label lblScopeHeader;
	@FXML
	private Label lblCountCash;
	@FXML
	private Label lblSollCash;
	@FXML
	private Label lblCountCard;
	@FXML
	private Label lblSollCard;
	@FXML
	private Label lblCountTransfer;
	@FXML
	private Label lblSollTransfer;
	@FXML
	private Label lblCountTotal;
	@FXML
	private Label lblSollTotal;
	@FXML
	private Spinner<Double> actualCashSpinner;
	@FXML
	private Label lblDifference;
	@FXML
	private Label lblIstHint;
	@FXML
	private TextArea txtDifferenceComment;
	@FXML
	private HBox secondAmountBox;
	@FXML
	private Label lblSecondAmount;
	@FXML
	private Button btnDiscardSecondAmount;

	@FXML
	public void initialize() {
		actualCashSpinner.setValueFactory(SpinnerInput.doubleFactory(0.0, 5));
		actualCashSpinner.setEditable(true);
		SpinnerInput.install(actualCashSpinner, "Ist-Betrag", () -> selectedPres == null ? null : EntityLabels.presentation(selectedPres));
		// Eine Eingabe holt die Kasse der Vorstellung zum Ändern und setzt den Wert dort (KARV-144)
		actualCashSpinner.valueProperty().addListener((obs, oldVal, newVal) -> {
			if (updatingFromModel || selectedPres == null || newVal == null) {
				return;
			}
			CashRegisters.setActualCash(selectedEvent, selectedPres, MoneyFormat.toCents(newVal));
			updateFigures();
		});

		txtDifferenceComment.textProperty().addListener((obs, oldVal, newVal) -> {
			if (updatingFromModel || selectedPres == null) {
				return;
			}
			CashRegisters.setComment(selectedEvent, selectedPres, newVal);
			updateFigures();
		});

		applyEditMode();

		// Fremde Änderungen nur, solange die Kasse zu sehen ist; im Bearbeitungsmodus ist die Vorstellung dann in Bearbeitung
		LiveViews.whileShown(actualCashSpinner, Registration.of(eventRepository::addListener, eventRepository::removeListener, foreignChanges), new Registration(() -> {
			shown = true;
			reportEditing();
		}, () -> {
			shown = false;
			reportEditing();
		}));
	}

	/**
	 * Im Bearbeitungsmodus (und nur in einem gezeigten Fenster) ist die gewählte Vorstellung in Bearbeitung: Ein fremder Stand
	 * für sie wird zurückgestellt und kommt, sobald der Bearbeitungsmodus, die Vorstellung oder die Ansicht verlassen ist. Die
	 * Meldung endet auf jedem Weg hinaus, sonst bliebe die Vorstellung für fremde Stände gesperrt. Die Kasse der Vorstellung
	 * gilt damit ebenfalls als in Bearbeitung, auch ohne eigenes Objekt ({@code StoreEventRepository.touchedByUser}).
	 */
	private void reportEditing() {
		EditingUnits.getInstance().report(this, shown && editMode, selectedPres);
	}

	/**
	 * Ist-Betrag und Kommentar am wirksamen Stand der Kassen ({@link CashFigures}); ohne etwas zu zeigen ({@link CashFigures#shown})
	 * nichts.
	 */
	private Figures currentFigures() {
		if (!CashFigures.shown(selectedEvent)) {
			return NO_FIGURES;
		}
		String eventId = selectedEvent.getId();
		return CashFigures.of(selectedEvent, selectedPres, eventRepository.lockedCashRegisters(eventId),
				eventRepository.cashRegistersPending(eventId), editMode);
	}

	/**
	 * Rechnet Ist-Betrag und Kommentar neu und zeigt Differenz, Hinweise und Bearbeitbarkeit, ohne die Felder neu zu setzen
	 * (nach einer Eingabe, „Verwerfen" und einem Wechsel des Bearbeiten-Modus).
	 */
	private void updateFigures() {
		figures = currentFigures();
		updateEditableControlsState();
		updateDifference();
	}

	private void refresh() {
		// Leer nur ohne Vorstellung und ohne sichtbare Kasse; mit einer Kasse zeigt die Gesamtbilanz ein Soll von 0
		if (!CashFigures.shown(selectedEvent)) {
			clear();
			return;
		}
		List<Presentation> presentations = CashFigures.scope(selectedEvent, selectedPres);

		soll = CashFigures.soll(presentations);
		figures = currentFigures();

		if (selectedPres != null) {
			lblScopeHeader.setText("Soll-Einnahmen nach Zahlungsart – " + EntityLabels.nameOrPlaceholder(selectedPres.getName()));
		} else {
			int count = presentations.size();
			lblScopeHeader.setText("Soll-Einnahmen nach Zahlungsart – Gesamtbilanz (" + count + " Vorstellung" + (count == 1 ? "" : "en") + ")");
		}

		showSoll();

		updatingFromModel = true;
		showActualCash(figures.actualCents());
		String comment = figures.comment() != null ? figures.comment() : "";
		// Nur bei anderem Text: Eine fremde Änderung an einer Buchung darf nicht den Cursor in einem getippten Kommentar verrücken
		if (!comment.equals(txtDifferenceComment.getText())) {
			txtDifferenceComment.setText(comment);
		}
		updatingFromModel = false;

		updateEditableControlsState();
		updateDifference();
	}

	/** Anzahl und Soll je Zahlungsart und gesamt. */
	private void showSoll() {
		lblCountCash.setText(String.valueOf(soll.cashCount()));
		lblSollCash.setText(formatCents(soll.cashCents()));
		lblCountCard.setText(String.valueOf(soll.cardCount()));
		lblSollCard.setText(formatCents(soll.cardCents()));
		lblCountTransfer.setText(String.valueOf(soll.transferCount()));
		lblSollTransfer.setText(formatCents(soll.transferCents()));
		lblCountTotal.setText(String.valueOf(soll.totalCount()));
		lblSollTotal.setText(formatCents(soll.totalCents()));
	}

	/**
	 * Setzt den Ist-Betrag in den Spinner; ohne Betrag steht dort „–". Der Text wird sonst nur gesetzt, wenn sich der Wert
	 * ändert oder vorher „–" dastand: Eine fremde Änderung an einer Buchung darf eine getippte Eingabe nicht überschreiben.
	 */
	private void showActualCash(Long cents) {
		SpinnerValueFactory<Double> factory = actualCashSpinner.getValueFactory();
		boolean wasDash = NO_AMOUNT.equals(actualCashSpinner.getEditor().getText());
		factory.setValue(cents == null ? 0.0 : cents / 100.0);
		if (cents == null) {
			actualCashSpinner.getEditor().setText(NO_AMOUNT);
		} else if (wasDash) {
			actualCashSpinner.getEditor().setText(factory.getConverter().toString(factory.getValue()));
		}
	}

	/** Die Differenz des Ist-Betrags ({@link CashFigures}) zum Bar-Soll; ohne Ist-Betrag „–". */
	private void updateDifference() {
		Long istCents = figures.actualCents();
		if (istCents == null) {
			lblDifference.setText(NO_AMOUNT);
			lblDifference.setTextFill(UiColors.TEXT_DARK.getFxColor());
			return;
		}
		long diffCents = istCents - soll.cashCents();

		lblDifference.setText((diffCents > 0 ? "+" : "") + formatCents(diffCents));
		lblDifference.setTextFill(diffCents == 0 ? UiColors.STATUS_SUCCESS.getFxColor() : UiColors.STATUS_DANGER.getFxColor());
	}

	private void clear() {
		lblScopeHeader.setText("Soll-Einnahmen nach Zahlungsart");
		soll = NO_SOLL;
		showSoll();

		figures = NO_FIGURES;
		updatingFromModel = true;
		showActualCash(0L);
		txtDifferenceComment.setText("");
		updatingFromModel = false;

		lblDifference.setText(NO_AMOUNT);
		lblDifference.setTextFill(UiColors.TEXT_DARK.getFxColor());
		updateEditableControlsState();
	}

	private String formatCents(long cents) {
		return MoneyFormat.formatCents(cents);
	}

	/**
	 * Ist-Kasseninhalt und Differenz-Kommentar lassen sich nur für eine konkrete Vorstellung eintragen, nicht für die
	 * Gesamtbilanz, und nur, wenn ihre Kasse nicht gesperrt ist und keine gemeinsame Kasse gilt ({@link CashFigures}). Darunter
	 * stehen der Hinweis, der zweite Ist-Betrag und im Bearbeiten-Modus „Verwerfen".
	 */
	private void updateEditableControlsState() {
		actualCashSpinner.setDisable(!figures.editable());
		txtDifferenceComment.setDisable(!figures.editable());
		lblIstHint.setText(figures.hint() != null ? figures.hint() : "");
		boolean second = figures.secondAmountHint() != null;
		lblSecondAmount.setText(second ? figures.secondAmountHint() : "");
		secondAmountBox.setVisible(second);
		secondAmountBox.setManaged(second);
		btnDiscardSecondAmount.setVisible(figures.discardable());
		btnDiscardSecondAmount.setManaged(figures.discardable());
	}

	/** „Verwerfen": leert die alten Felder der Vorstellung; danach gilt nur noch die Kasse (behebt KAS-005). */
	@FXML
	private void discardSecondAmount() {
		if (selectedPres == null) {
			return;
		}
		CashRegisters.discardSecondAmount(selectedPres);
		updateFigures();
	}

	private void applyEditMode() {
		updateFigures();
	}

	@Override
	public boolean canExport() {
		return selectedEvent != null;
	}

	@Override
	public String suggestedFileBaseName() {
		if (selectedEvent == null) {
			return "Kassenbericht";
		}
		String baseName = selectedPres != null ? selectedEvent.getName() + "_" + selectedPres.getName() : selectedEvent.getName() + "_Gesamtbilanz";
		return "Kassenbericht_" + baseName;
	}

	@Override
	public void exportCsv(File file) throws IOException {
		StringBuilder csv = new StringBuilder();
		csv.append("Zahlungsart;Anzahl;Soll\n");
		csv.append("Bar;").append(soll.cashCount()).append(';').append(formatCents(soll.cashCents())).append('\n');
		csv.append("Karte;").append(soll.cardCount()).append(';').append(formatCents(soll.cardCents())).append('\n');
		csv.append("Überweisung;").append(soll.transferCount()).append(';').append(formatCents(soll.transferCents())).append('\n');
		csv.append("Gesamt;").append(soll.totalCount()).append(';').append(formatCents(soll.totalCents())).append('\n');

		if (selectedPres != null) {
			csv.append('\n');
			csv.append("Tatsächlicher Kasseninhalt (Bar);;").append(exportedActualCash()).append('\n');
			csv.append("Differenz zum Bar-Soll;;").append(exportedDifference()).append('\n');
			String comment = figures.comment();
			csv.append("Kommentar;;").append(comment != null ? comment.replace(';', ',').replace("\n", " ") : "").append('\n');
		}

		Files.writeString(file.toPath(), csv.toString(), StandardCharsets.UTF_8);
	}

	@Override
	public void exportPdf(File file) throws IOException {
		Document document = new Document(PageSize.A4);
		try {
			PdfWriter.getInstance(document, new FileOutputStream(file));
			document.open();

			Font titleFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 18);
			Font headerFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 11);
			Font cellFont = FontFactory.getFont(FontFactory.HELVETICA, 11);
			Font boldCellFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 11);

			String scope = selectedPres != null ? selectedEvent.getName() + " – " + selectedPres.getName() : selectedEvent.getName() + " – Gesamtbilanz";
			Paragraph title = new Paragraph("Kassenbericht: " + scope, titleFont);
			title.setSpacingAfter(4f);
			document.add(title);

			Paragraph dateLine = new Paragraph("Erstellt am " + LocalDate.now().format(DateTimeFormatter.ofPattern("dd.MM.yyyy")), cellFont);
			dateLine.setSpacingAfter(16f);
			document.add(dateLine);

			PdfPTable table = new PdfPTable(3);
			table.setWidthPercentage(100);
			table.setWidths(new float[] { 2f, 1f, 1.5f });

			table.addCell(PdfCellUtils.headerCell("Zahlungsart", headerFont));
			table.addCell(PdfCellUtils.headerCell("Anzahl", headerFont));
			table.addCell(PdfCellUtils.headerCell("Soll", headerFont));

			addRow(table, "Bar", String.valueOf(soll.cashCount()), formatCents(soll.cashCents()), cellFont);
			addRow(table, "Karte", String.valueOf(soll.cardCount()), formatCents(soll.cardCents()), cellFont);
			addRow(table, "Überweisung", String.valueOf(soll.transferCount()), formatCents(soll.transferCents()), cellFont);
			addRow(table, "Gesamt", String.valueOf(soll.totalCount()), formatCents(soll.totalCents()), boldCellFont);

			document.add(table);

			if (selectedPres != null) {
				Paragraph spacer = new Paragraph(" ");
				spacer.setSpacingAfter(12f);
				document.add(spacer);

				document.add(new Paragraph("Tatsächlicher Kasseninhalt (Bar): " + exportedActualCash(), cellFont));
				document.add(new Paragraph("Differenz zum Bar-Soll: " + exportedDifference(), cellFont));

				String comment = figures.comment();
				if (comment != null && !comment.isBlank()) {
					Paragraph commentParagraph = new Paragraph("Kommentar: " + comment, cellFont);
					commentParagraph.setSpacingBefore(8f);
					document.add(commentParagraph);
				}
			}
		} finally {
			document.close();
		}
	}

	/** Der Ist-Betrag für CSV und PDF, am wirksamen Stand wie in der Anzeige; ohne Ist-Betrag („–") leer. */
	private String exportedActualCash() {
		Long istCents = figures.actualCents();
		return istCents == null ? "" : formatCents(istCents);
	}

	/** Die Differenz zum Bar-Soll für CSV und PDF; ohne Ist-Betrag („–") leer. */
	private String exportedDifference() {
		Long istCents = figures.actualCents();
		return istCents == null ? "" : formatCents(istCents - soll.cashCents());
	}

	private void addRow(PdfPTable table, String label, String count, String soll, Font font) {
		table.addCell(PdfCellUtils.bodyCell(label, font));
		table.addCell(PdfCellUtils.bodyCell(count, font));
		table.addCell(PdfCellUtils.bodyCell(soll, font));
	}

	@Override
	public void setEvent(Event event) {
		this.selectedEvent = event;
		this.selectedPres = null;
		refresh();
		reportEditing();
	}

	@Override
	public void setPresentation(Presentation presentation) {
		this.selectedPres = presentation;
		if (selectedPres != null) {
			this.selectedEvent = presentation.getParent();
		}
		refresh();
		reportEditing();
	}

	@Override
	public void save() {
		// Eine abgelehnte Eingabe im Ist-Betrag nicht mit "Gespeichert" überschreiben
		if (SpinnerInput.blockSaveIfScreenInputRejected(actualCashSpinner)) {
			return;
		}
		if (selectedEvent != null) {
			EventSaver.save(selectedEvent);
		}
	}

	@Override
	public void filter(String query) {
		// Kein Suchfeld-Bezug in dieser Ansicht
	}

	@Override
	public void setEditMode(boolean enabled) {
		editMode = enabled;
		applyEditMode();
		reportEditing();
	}
}
