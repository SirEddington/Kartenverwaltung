module Kartenverwaltung {
    requires javafx.controls;
    requires javafx.fxml;
    requires org.controlsfx.controls;
    requires com.fasterxml.jackson.databind;
    requires com.fasterxml.jackson.annotation;
    requires com.fasterxml.jackson.datatype.jsr310;
    requires com.github.librepdf.openpdf;
    requires java.prefs;
    requires java.desktop;
    requires java.logging;
    requires java.xml;

    // Hauptpaket für JavaFX (für MainApp)
    opens de.eltviller_carneval_verein.karten to javafx.fxml, javafx.graphics;
    exports de.eltviller_carneval_verein.karten;

    // Model-Paket für Jackson & JavaFX TableView Properties
    opens de.eltviller_carneval_verein.karten.model to com.fasterxml.jackson.databind, javafx.base;
    exports de.eltviller_carneval_verein.karten.model;

    // UI-Pakete für FXML-Reflection öffnen (je Unterpaket, seit die Controller
    // nach Zuständigkeit aufgeteilt wurden statt alle in einem Paket zu liegen)
    opens de.eltviller_carneval_verein.karten.ui to javafx.fxml;
    exports de.eltviller_carneval_verein.karten.ui;

    opens de.eltviller_carneval_verein.karten.ui.menu to javafx.fxml;
    exports de.eltviller_carneval_verein.karten.ui.menu;

    opens de.eltviller_carneval_verein.karten.ui.event to javafx.fxml;
    exports de.eltviller_carneval_verein.karten.ui.event;

    opens de.eltviller_carneval_verein.karten.ui.hall to javafx.fxml;
    exports de.eltviller_carneval_verein.karten.ui.hall;

    opens de.eltviller_carneval_verein.karten.ui.sales to javafx.fxml;
    exports de.eltviller_carneval_verein.karten.ui.sales;

    opens de.eltviller_carneval_verein.karten.ui.accounting to javafx.fxml;
    exports de.eltviller_carneval_verein.karten.ui.accounting;

    // Wiederherstellen aus Backups (Dialog und Kataloge)
    exports de.eltviller_carneval_verein.karten.ui.backup;

    // Eingabe in Tabellenzellen und Spinnern (Zellen, Leser, Rückmeldung)
    exports de.eltviller_carneval_verein.karten.ui.input;

    // Einstellungsbildschirm (Abschnitte, Zeilen und Suche)
    opens de.eltviller_carneval_verein.karten.ui.settings to javafx.fxml;
    exports de.eltviller_carneval_verein.karten.ui.settings;

    // Repository-Paket exportieren
    exports de.eltviller_carneval_verein.karten.repository;

    // Änderungserkennung (Vergleich mit dem gespeicherten Stand)
    exports de.eltviller_carneval_verein.karten.tracking;

    // Plausibilitätsprüfungen (ohne JavaFX, von UI und Tests genutzt)
    exports de.eltviller_carneval_verein.karten.validation;

    // Einstellungen (AppSettings für Jackson, SettingsStore für UI und Start)
    opens de.eltviller_carneval_verein.karten.settings to com.fasterxml.jackson.databind;
    exports de.eltviller_carneval_verein.karten.settings;

    // Update-Prüfung (KARV-131, ohne JavaFX)
    exports de.eltviller_carneval_verein.karten.update;

    // Vorschläge und Fehler melden (KARV-139, ohne JavaFX)
    exports de.eltviller_carneval_verein.karten.feedback;
}