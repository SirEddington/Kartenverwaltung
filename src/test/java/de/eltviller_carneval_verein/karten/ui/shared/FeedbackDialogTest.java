package de.eltviller_carneval_verein.karten.ui.shared;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.eltviller_carneval_verein.karten.AppLogging;
import de.eltviller_carneval_verein.karten.feedback.FeedbackForm;
import de.eltviller_carneval_verein.karten.feedback.FeedbackLinks;
import de.eltviller_carneval_verein.karten.feedback.MachineFacts;
import de.eltviller_carneval_verein.karten.update.DesktopOps;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;

/** KARV-139: der Dialog „Vorschlag oder Fehler melden“. */
class FeedbackDialogTest {

	private static final String PORTAL = "https://beispiel.atlassian.net/servicedesk/customer/portal/1/create/";
	private static final String ERROR_FORM = PORTAL + "11?d={angaben}";
	private static final MachineFacts FACTS = new MachineFacts("1.2.0", "Windows 11 10.0", Optional.of("Kasse 1"));

	private final Map<String, String> properties = new HashMap<>();
	private final List<String> calls = new ArrayList<>();
	private final List<String> clipboard = new ArrayList<>();
	private boolean desktopFails;
	private FeedbackDialog dialog;

	@TempDir
	Path logs;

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

	@AfterEach
	void close() throws Exception {
		if (dialog != null) {
			onFx(() -> {
				dialog.stage().close();
				return null;
			});
		}
	}

	private final DesktopOps desktop = new DesktopOps() {
		@Override
		public void open(Path file) throws IOException {
			calls.add("open " + file);
			if (desktopFails) {
				throw new IOException("kein Explorer");
			}
		}

		@Override
		public void browse(URI uri) throws IOException {
			calls.add("browse " + uri);
			if (desktopFails) {
				throw new IOException("kein Browser");
			}
		}
	};

	private void show(Optional<String> error, Path logFolder) throws Exception {
		FeedbackLinks links = new FeedbackLinks(properties::get);
		FeedbackDialog.Services services = new FeedbackDialog.Services(desktop, clipboard::add, Runnable::run, Runnable::run);
		dialog = onFx(() -> {
			FeedbackDialog shown = new FeedbackDialog(null, links, FACTS, error, () -> logFolder, services);
			shown.show();
			return shown;
		});
	}

	private Node node(String id) throws Exception {
		return onFx(() -> dialog.stage().getScene().lookup("#" + id));
	}

	private void fire(String id) throws Exception {
		Button button = (Button) node(id);
		onFx(() -> {
			button.fire();
			return null;
		});
	}

	private boolean shown(String id) throws Exception {
		Node node = node(id);
		return node != null && node.isVisible() && node.isManaged();
	}

	@Test
	void buttonsFollowTheConfiguredForms() throws Exception {
		properties.put(FeedbackForm.SUGGESTION.property(), PORTAL + "10?d={angaben}");
		show(Optional.empty(), logs);
		assertTrue(shown("feedback-suggestion"));
		assertNull(node("feedback-error"));
		assertTrue(shown("feedback-logs"));
		assertTrue(shown("feedback-close"));
		assertFalse(shown("feedback-problem-box"));
		assertEquals(FeedbackTexts.TITLE, dialog.stage().getTitle());
	}

	@Test
	void reportOpensTheFormWithTheFacts() throws Exception {
		properties.put(FeedbackForm.SUGGESTION.property(), PORTAL + "10?r={rechner}");
		properties.put(FeedbackForm.ERROR.property(), PORTAL + "11?v={version}");
		show(Optional.empty(), logs);
		fire("feedback-suggestion");
		fire("feedback-error");
		assertEquals(List.of("browse " + PORTAL + "10?r=Kasse%201", "browse " + PORTAL + "11?v=1.2.0"), calls);
		assertFalse(shown("feedback-problem-box"));
	}

	@Test
	void failingBrowserShowsTheAddress() throws Exception {
		properties.put(FeedbackForm.ERROR.property(), PORTAL + "11?v={version}");
		desktopFails = true;
		show(Optional.empty(), logs);
		fire("feedback-error");
		assertTrue(shown("feedback-problem-box"));
		assertEquals(FeedbackTexts.BROWSER_FAILED, ((Label) node("feedback-problem")).getText());
		assertEquals(PORTAL + "11?v=1.2.0", ((TextField) node("feedback-problem-detail")).getText());
	}

	@Test
	void copyPutsTheFactsIntoTheClipboard() throws Exception {
		properties.put(FeedbackForm.ERROR.property(), ERROR_FORM);
		show(Optional.of("SYS-001: kaputt"), logs);
		String text = "Version: 1.2.0\nSystem: Windows 11 10.0\nRechner: Kasse 1\nFehler: SYS-001: kaputt";
		assertEquals(text, ((TextArea) node("feedback-facts")).getText());
		fire("feedback-copy");
		assertEquals(List.of(text), clipboard);
		assertEquals(FeedbackTexts.COPIED, ((Label) node("feedback-copied")).getText());
		fire("feedback-error");
		assertFalse(calls.get(0).contains("kaputt"), calls.get(0));
	}

	@Test
	void logFolderOpensOrShowsItsPath() throws Exception {
		properties.put(FeedbackForm.ERROR.property(), ERROR_FORM);
		show(Optional.empty(), logs);
		fire("feedback-logs");
		assertEquals(List.of("open " + logs), calls);
		assertFalse(shown("feedback-problem-box"));

		desktopFails = true;
		fire("feedback-logs");
		assertTrue(shown("feedback-problem-box"));
		assertEquals(FeedbackTexts.FOLDER_FAILED, ((Label) node("feedback-problem")).getText());
		assertEquals(logs.toString(), ((TextField) node("feedback-problem-detail")).getText());
	}

	@Test
	void unresolvableLogFolderFallsBackToTheAppsOwnFolder() throws Exception {
		properties.put(FeedbackForm.ERROR.property(), ERROR_FORM);
		FeedbackLinks links = new FeedbackLinks(properties::get);
		FeedbackDialog.Services services = new FeedbackDialog.Services(desktop, clipboard::add, Runnable::run, Runnable::run);
		dialog = onFx(() -> {
			FeedbackDialog shown = new FeedbackDialog(null, links, FACTS, Optional.empty(), () -> {
				throw new InvalidPathException("x", "ungültig");
			}, services);
			shown.show();
			return shown;
		});
		fire("feedback-logs");
		Path own = AppLogging.logDir().toPath();
		if (Files.isDirectory(own)) {
			assertEquals(List.of("open " + own), calls);
		} else {
			assertEquals(own.toString(), ((TextField) node("feedback-problem-detail")).getText());
		}
	}

	@Test
	void missingLogFolderShowsItsPathWithoutOpening() throws Exception {
		properties.put(FeedbackForm.ERROR.property(), ERROR_FORM);
		Path missing = logs.resolve("fehlt");
		show(Optional.empty(), missing);
		fire("feedback-logs");
		assertTrue(calls.isEmpty());
		assertEquals(missing.toString(), ((TextField) node("feedback-problem-detail")).getText());
	}
}
