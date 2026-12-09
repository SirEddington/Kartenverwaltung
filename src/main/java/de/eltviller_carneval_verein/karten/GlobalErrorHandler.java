package de.eltviller_carneval_verein.karten;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

import de.eltviller_carneval_verein.karten.feedback.FeedbackForm;
import de.eltviller_carneval_verein.karten.feedback.FeedbackLinks;
import de.eltviller_carneval_verein.karten.ui.shared.FeedbackDialog;
import de.eltviller_carneval_verein.karten.ui.shared.FeedbackTexts;
import javafx.application.Platform;
import javafx.scene.control.Alert;
import javafx.scene.control.Alert.AlertType;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar.ButtonData;
import javafx.scene.control.ButtonType;

/**
 * Auffangnetz für unerwartete, technische Fehler (SYS-001): jede Ausnahme, die sonst niemand
 * behandelt - auch auf dem JavaFX-Thread, z. B. ein fehlgeschlagenes Speichern - wird ins Log
 * geschrieben und dem Nutzer als Dialog gezeigt, statt unbemerkt in der Konsole zu enden.
 * Fachliche Fehler (negativer Preis o. ä.) gehören nicht hierher, sondern in die Validatoren.
 */
public final class GlobalErrorHandler {

	/** Fehlercode für unerwartete technische Fehler. */
	public static final String CODE = "SYS-001";

	private static final String TITLE = "Unerwarteter Fehler";

	private static final Logger LOG = Logger.getLogger(GlobalErrorHandler.class.getName());
	private static final AtomicBoolean DIALOG_OPEN = new AtomicBoolean(false);

	private GlobalErrorHandler() {
	}

	/** Registriert den Handler für alle Threads. */
	public static void install() {
		Thread.setDefaultUncaughtExceptionHandler((thread, error) -> handle(thread.getName(), error));
	}

	static void handle(String threadName, Throwable error) {
		LOG.log(Level.SEVERE, CODE + ": Unbehandelter Fehler im Thread '" + threadName + "'", error);
		try {
			Platform.runLater(() -> showDialog(error));
		} catch (IllegalStateException toolkitNotRunning) {
			// Noch vor dem Start der Oberfläche: nur das Log bleibt.
		}
	}

	private static void showDialog(Throwable error) {
		// Folgefehler, während schon ein Dialog offen ist, nur loggen und nicht stapeln.
		if (!DIALOG_OPEN.compareAndSet(false, true)) {
			return;
		}
		boolean report = false;
		String description = null;
		try {
			// im try, damit der finally-Block den Merker auch dann zurücksetzt, wenn schon der Text scheitert
			description = describe(error);
			String text = description + "\n\nDetails stehen in der Log-Datei:\n" + AppLogging.logDir();
			if (offersReport(FeedbackLinks.system())) {
				report = showWithReport(text);
			} else {
				MainApp.showAlert(TITLE, text, AlertType.ERROR);
			}
		} finally {
			DIALOG_OPEN.set(false);
		}
		if (report) {
			// ohne Elternfenster und damit anwendungsmodal wie der Fehlerdialog: Der Fehler kann in einem anderen modalen
			// Dialog entstanden sein, der das Hauptfenster noch sperrt
			FeedbackDialog.open(null, Optional.of(description));
		}
	}

	/**
	 * Ob der Fehlerdialog „Fehler melden…“ anbietet (KARV-139): nur mit eingestelltem Fehler-Formular. Das wirft nie
	 * ({@link FeedbackLinks} fängt jeden Fehler beim Lesen ab); eine Ausnahme hier käme wieder bei diesem Handler an.
	 */
	static boolean offersReport(FeedbackLinks links) {
		return links.isConfigured(FeedbackForm.ERROR);
	}

	/**
	 * Der Fehlerdialog mit „OK“ und „Fehler melden…“. „OK“ schließt auch mit Esc, Enter und dem Schließkreuz und hat beim
	 * Öffnen den Fokus.
	 *
	 * @return ob „Fehler melden…“ gewählt wurde
	 */
	private static boolean showWithReport(String text) {
		ButtonType ok = new ButtonType(ButtonType.OK.getText(), ButtonData.CANCEL_CLOSE);
		ButtonType report = new ButtonType(FeedbackTexts.ERROR, ButtonData.OTHER);
		Alert alert = new Alert(AlertType.ERROR, text, ok, report);
		alert.setTitle(TITLE);
		alert.setHeaderText(null);
		MainApp.applyAppIcon(alert);
		Button okButton = (Button) alert.getDialogPane().lookupButton(ok);
		okButton.setDefaultButton(true);
		alert.setOnShown(event -> okButton.requestFocus());
		return alert.showAndWait().filter(report::equals).isPresent();
	}

	/** Text für den Dialog: "SYS-001: <Meldung der Ausnahme>". */
	static String describe(Throwable error) {
		String message = error.getMessage();
		return CODE + ": " + ((message == null || message.isBlank()) ? error.getClass().getSimpleName() : message);
	}
}
