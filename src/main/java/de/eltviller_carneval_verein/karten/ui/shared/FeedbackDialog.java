package de.eltviller_carneval_verein.karten.ui.shared;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import de.eltviller_carneval_verein.karten.AppLogging;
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

	/**
	 * Was der Dialog nach außen braucht.
	 *
	 * @param desktop   öffnet Browser und Ordner; nie auf dem FX-Thread aufgerufen
	 * @param clipboard legt Text in die Zwischenablage; im Programm die von JavaFX, in Tests eine Attrappe
	 * @param worker    führt eine Aufgabe auf einem Hintergrund-Thread aus
	 * @param ui        führt eine Aufgabe auf dem FX-Thread aus
	 */
	public record Services(DesktopOps desktop, Consumer<String> clipboard, Executor worker, Executor ui) {
	}

	/** Ein Aufruf an den Desktop, der scheitern kann. */
	private interface DesktopCall {
		void run() throws IOException;
	}

	private final FeedbackLinks links;
	private final MachineFacts facts;
	private final Supplier<Path> logFolder;
	private final Services services;
	private final Stage stage = new Stage();
	private final Label problem = new Label();
	private final TextField problemDetail = new TextField();
	private final VBox problemBox = new VBox(4, problem, problemDetail);

	/**
	 * @param owner     das Elternfenster; {@code null} ohne
	 * @param links     die Formulare
	 * @param facts     die Angaben zu diesem Rechner
	 * @param error     der Text eines unerwarteten Fehlers (SYS-001), wenn der Dialog von dort kommt
	 * @param logFolder der Log-Ordner, wie ihn der Explorer sieht; erst beim Klick und auf dem Hintergrund-Thread gefragt
	 * @param services  Desktop, Zwischenablage und Threads
	 */
	FeedbackDialog(Window owner, FeedbackLinks links, MachineFacts facts, Optional<String> error, Supplier<Path> logFolder,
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
		// eine Zeile Luft: Mit genau so vielen Zeilen wie Text zeigt die TextArea schon einen Rollbalken (Handtest)
		factsField.setPrefRowCount((int) text.lines().count() + 1);
		HBox.setHgrow(factsField, Priority.ALWAYS);
		Label copied = new Label();
		copied.setId("feedback-copied");
		Button copy = new Button(FeedbackTexts.COPY);
		copy.setId("feedback-copy");
		copy.setMinWidth(Region.USE_PREF_SIZE);
		copy.setOnAction(event -> {
			services.clipboard().accept(text);
			copied.setText(FeedbackTexts.COPIED);
		});
		HBox factsRow = new HBox(8, factsField, copy);
		factsRow.setAlignment(Pos.TOP_LEFT);

		problemBox.setId("feedback-problem-box");
		problem.setId("feedback-problem");
		problem.setWrapText(true);
		problemDetail.setId("feedback-problem-detail");
		problemDetail.setEditable(false);
		hideProblem();

		HBox buttons = new HBox(10);
		buttons.setAlignment(Pos.CENTER_RIGHT);
		for (FeedbackForm form : FeedbackForm.values()) {
			if (links.isConfigured(form)) {
				boolean suggestion = form == FeedbackForm.SUGGESTION;
				Button report = new Button(suggestion ? FeedbackTexts.SUGGESTION : FeedbackTexts.ERROR);
				report.setId(suggestion ? "feedback-suggestion" : "feedback-error");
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

		VBox root = new VBox(8, hint, factsTitle, factsRow, copied, problemBox, buttons);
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
	 * Öffnet den Dialog im Programm. Nur aufrufen, wenn {@link FeedbackLinks#system()} mindestens ein Formular eingestellt
	 * hat; das entscheiden die Einstiege („Info und Updates“, Fehlerdialog SYS-001).
	 *
	 * @param owner das Elternfenster; {@code null} ohne
	 * @param error der Text eines unerwarteten Fehlers (SYS-001), wenn der Dialog von dort kommt
	 */
	public static void open(Window owner, Optional<String> error) {
		MachineFacts facts = MachineFacts.read(System::getProperty, UpdateTexts.DEVELOPMENT_VERSION, FeedbackDialog::machineName);
		Services services = new Services(new AwtDesktopOps(), FeedbackDialog::toSystemClipboard, task -> {
			Thread thread = new Thread(task, "feedback-desktop");
			thread.setDaemon(true);
			thread.start();
		}, Platform::runLater);
		new FeedbackDialog(owner, FeedbackLinks.system(), facts, error, LogFolder::visible, services).show();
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
		links.address(form, facts).ifPresent(uri -> inBackground(() -> attempt(() -> services.desktop().browse(uri),
				"Formular zum Melden ließ sich nicht öffnen: " + form.property(), FeedbackTexts.BROWSER_FAILED,
				uri.toString())));
	}

	private void openLogFolder() {
		inBackground(() -> {
			Path folder;
			try {
				folder = logFolder.get();
			} catch (RuntimeException e) {
				// etwa ein unlesbarer Pfad in PACKAGE_LOCALAPPDATA: dann der Ordner, in den das Programm selbst schreibt
				LOG.log(Level.WARNING, "Log-Ordner außerhalb des Pakets nicht bestimmbar", e);
				folder = AppLogging.logDir().toPath();
			}
			Path target = folder;
			attempt(() -> {
				if (!Files.isDirectory(target)) {
					throw new IOException("Ordner fehlt: " + target);
				}
				services.desktop().open(target);
			}, "Log-Ordner ließ sich nicht öffnen: " + target, FeedbackTexts.FOLDER_FAILED, target.toString());
		});
	}

	/** Blendet einen alten Fehler aus und führt {@code task} auf dem Hintergrund-Thread aus. */
	private void inBackground(Runnable task) {
		hideProblem();
		services.worker().execute(task);
	}

	/** Führt {@code call} aus; scheitert er, kommen Grund ins Log und {@code text} mit {@code detail} in den Dialog. */
	private void attempt(DesktopCall call, String logText, String text, String detail) {
		try {
			call.run();
		} catch (Throwable e) {
			LOG.log(Level.WARNING, logText, e);
			services.ui().execute(() -> showProblem(text, detail));
		}
	}

	/** Zeigt einen Fehler mit Adresse bzw. Pfad zum Kopieren. */
	private void showProblem(String text, String detail) {
		problem.setText(text);
		problemDetail.setText(detail);
		problemBox.setVisible(true);
		problemBox.setManaged(true);
		stage.sizeToScene();
	}

	private void hideProblem() {
		problemBox.setVisible(false);
		problemBox.setManaged(false);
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
