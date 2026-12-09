package de.eltviller_carneval_verein.karten.ui.shared;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.logging.Level;
import java.util.logging.Logger;

import de.eltviller_carneval_verein.karten.feedback.FeedbackForm;
import de.eltviller_carneval_verein.karten.feedback.FeedbackLinks;
import de.eltviller_carneval_verein.karten.feedback.LogFolder;
import de.eltviller_carneval_verein.karten.feedback.MachineFacts;
import de.eltviller_carneval_verein.karten.store.SyncService;
import de.eltviller_carneval_verein.karten.update.AwtDesktopOps;
import de.eltviller_carneval_verein.karten.update.DesktopOps;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.image.Image;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;

/**
 * Der Dialog „Vorschlag oder Fehler melden“ (KARV-139): öffnet das passende Formular im Browser, zeigt die Angaben zu
 * diesem Rechner zum Kopieren und öffnet den Log-Ordner. Browser und Ordner öffnet ein Hintergrund-Thread; ein Fehler
 * kommt als Text mit Adresse bzw. Pfad in den Dialog. Der Dialog bleibt nach dem Öffnen des Formulars offen, damit sich die
 * Angaben noch kopieren lassen. Alle Aufrufe im JavaFX-Thread.
 */
public final class FeedbackDialog {

	private static final Logger LOG = Logger.getLogger(FeedbackDialog.class.getName());
	private static final String STYLESHEET = "/de/eltviller_carneval_verein/karten/ui/style.css";
	private static final String ICON = "/de/eltviller_carneval_verein/karten/ui/images/harlekin_logo.png";

	/** Legt Text in die Zwischenablage; im Programm die von JavaFX, in Tests eine Attrappe. */
	public interface TextClipboard {
		void put(String text);
	}

	/**
	 * Was der Dialog nach außen braucht.
	 *
	 * @param desktop   öffnet Browser und Ordner; nie auf dem FX-Thread aufgerufen
	 * @param clipboard die Zwischenablage
	 * @param worker    führt eine Aufgabe auf einem Hintergrund-Thread aus
	 * @param ui        führt eine Aufgabe auf dem FX-Thread aus
	 */
	public record Services(DesktopOps desktop, TextClipboard clipboard, Executor worker, Executor ui) {
	}

	private final FeedbackLinks links;
	private final MachineFacts facts;
	private final Path logFolder;
	private final Services services;
	private final Stage stage = new Stage();
	private final Label copied = new Label();
	private final Label problem = new Label();
	private final TextField problemDetail = new TextField();

	/**
	 * @param owner     das Elternfenster; {@code null} ohne
	 * @param links     die Formulare
	 * @param facts     die Angaben zu diesem Rechner
	 * @param error     der Text eines unerwarteten Fehlers (SYS-001), wenn der Dialog von dort kommt
	 * @param logFolder der Log-Ordner, wie ihn der Explorer sieht
	 * @param services  Desktop, Zwischenablage und Threads
	 */
	FeedbackDialog(Window owner, FeedbackLinks links, MachineFacts facts, Optional<String> error, Path logFolder,
			Services services) {
		this.links = links;
		this.facts = facts;
		this.logFolder = logFolder;
		this.services = services;
		stage.setTitle(FeedbackTexts.TITLE);
		if (owner != null) {
			stage.initOwner(owner);
			stage.initModality(Modality.WINDOW_MODAL);
		} else {
			stage.initModality(Modality.APPLICATION_MODAL);
		}
		try {
			stage.getIcons().add(new Image(FeedbackDialog.class.getResourceAsStream(ICON)));
		} catch (RuntimeException e) {
			LOG.log(Level.FINE, "Symbol des Meldedialogs nicht ladbar", e);
		}

		Label hint = new Label(FeedbackTexts.HINT);
		hint.setWrapText(true);
		Label factsTitle = new Label(FeedbackTexts.FACTS);
		factsTitle.setStyle("-fx-font-weight: bold;");
		String text = facts.text(error);
		TextArea factsField = new TextArea(text);
		factsField.setId("feedback-facts");
		factsField.setEditable(false);
		factsField.setWrapText(true);
		factsField.setPrefRowCount((int) text.lines().count());
		HBox.setHgrow(factsField, Priority.ALWAYS);
		Button copy = new Button(FeedbackTexts.COPY);
		copy.setId("feedback-copy");
		copy.setMinWidth(Region.USE_PREF_SIZE);
		copy.setOnAction(event -> {
			services.clipboard().put(text);
			copied.setText(FeedbackTexts.COPIED);
		});
		HBox factsRow = new HBox(8, factsField, copy);
		factsRow.setAlignment(Pos.TOP_LEFT);
		copied.setId("feedback-copied");

		problem.setId("feedback-problem");
		problem.setWrapText(true);
		problemDetail.setId("feedback-problem-detail");
		problemDetail.setEditable(false);
		showProblem(null, null);

		HBox buttons = new HBox(10);
		buttons.setAlignment(Pos.CENTER_RIGHT);
		for (FeedbackForm form : FeedbackForm.values()) {
			if (links.isConfigured(form)) {
				Button report = new Button(form == FeedbackForm.SUGGESTION ? FeedbackTexts.SUGGESTION : FeedbackTexts.ERROR);
				report.setId(form == FeedbackForm.SUGGESTION ? "feedback-suggestion" : "feedback-error");
				report.setOnAction(event -> openForm(form));
				buttons.getChildren().add(report);
			}
		}
		Button logs = new Button(FeedbackTexts.LOG_FOLDER);
		logs.setId("feedback-logs");
		logs.setOnAction(event -> openLogFolder());
		Button close = new Button(FeedbackTexts.CLOSE);
		close.setId("feedback-close");
		close.setCancelButton(true);
		close.setOnAction(event -> stage.close());
		buttons.getChildren().addAll(logs, close);

		VBox root = new VBox(8, hint, factsTitle, factsRow, copied, problem, problemDetail, buttons);
		root.setPadding(new Insets(14));
		root.setPrefWidth(560);
		Scene scene = new Scene(root);
		try {
			scene.getStylesheets().add(FeedbackDialog.class.getResource(STYLESHEET).toExternalForm());
		} catch (RuntimeException e) {
			LOG.log(Level.FINE, "Stylesheet des Meldedialogs nicht ladbar", e);
		}
		stage.setScene(scene);
	}

	/**
	 * Öffnet den Dialog im Programm, wenn mindestens ein Formular eingestellt ist.
	 *
	 * @param owner das Elternfenster; {@code null} ohne
	 * @param error der Text eines unerwarteten Fehlers (SYS-001), wenn der Dialog von dort kommt
	 */
	public static void open(Window owner, Optional<String> error) {
		FeedbackLinks links = FeedbackLinks.system();
		if (!links.anyConfigured()) {
			return;
		}
		MachineFacts facts = MachineFacts.read(System::getProperty, UpdateTexts.DEVELOPMENT_VERSION, FeedbackDialog::machineName);
		Services services = new Services(new AwtDesktopOps(), FeedbackDialog::toSystemClipboard, task -> {
			Thread thread = new Thread(task, "feedback-desktop");
			thread.setDaemon(true);
			thread.start();
		}, Platform::runLater);
		new FeedbackDialog(owner, links, facts, error, LogFolder.visible(), services).show();
	}

	/** Zeigt den Dialog, ohne zu warten. */
	void show() {
		stage.show();
		stage.toFront();
	}

	/** Das Fenster, für Tests. */
	Stage stage() {
		return stage;
	}

	private void openForm(FeedbackForm form) {
		Optional<URI> address = links.address(form, facts);
		if (address.isEmpty()) {
			return;
		}
		URI uri = address.get();
		showProblem(null, null);
		services.worker().execute(() -> {
			try {
				services.desktop().browse(uri);
			} catch (Throwable e) {
				LOG.log(Level.WARNING, "Formular zum Melden ließ sich nicht öffnen: " + form.property(), e);
				services.ui().execute(() -> showProblem(FeedbackTexts.BROWSER_FAILED, uri.toString()));
			}
		});
	}

	private void openLogFolder() {
		showProblem(null, null);
		services.worker().execute(() -> {
			try {
				if (!Files.isDirectory(logFolder)) {
					throw new IOException("Ordner fehlt: " + logFolder);
				}
				services.desktop().open(logFolder);
			} catch (Throwable e) {
				LOG.log(Level.WARNING, "Log-Ordner ließ sich nicht öffnen: " + logFolder, e);
				services.ui().execute(() -> showProblem(FeedbackTexts.FOLDER_FAILED, logFolder.toString()));
			}
		});
	}

	/** Zeigt einen Fehler mit Adresse bzw. Pfad zum Kopieren; {@code null} blendet beides aus. */
	private void showProblem(String text, String detail) {
		boolean shown = text != null;
		problem.setText(shown ? text : "");
		problemDetail.setText(shown ? detail : "");
		for (Node node : new Node[] { problem, problemDetail }) {
			node.setVisible(shown);
			node.setManaged(shown);
		}
		if (shown) {
			stage.sizeToScene();
		}
	}

	private static Optional<String> machineName() {
		try {
			return SyncService.instanceIfCreated().map(SyncService::machineName);
		} catch (RuntimeException e) {
			return Optional.empty();
		}
	}

	private static void toSystemClipboard(String text) {
		ClipboardContent content = new ClipboardContent();
		content.putString(text);
		Clipboard.getSystemClipboard().setContent(content);
	}
}
