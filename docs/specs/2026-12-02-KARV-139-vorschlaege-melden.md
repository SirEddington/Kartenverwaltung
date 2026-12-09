# Vorschläge und Fehler aus dem Programm melden (KARV-139)

Stand: Entscheidung vom 02.12.2026. Ein Spec ist eine Momentaufnahme und wird nach dem Merge nicht gepflegt; was
dauerhaft gilt, steht in `docs/decisions.md` und der übrigen Dokumentation.

## Anlass und Ziel

Rückmeldungen aus dem Verkauf kommen heute nur auf Umwegen beim Entwickler an (gesammelt im Gespräch, dann von Hand als
Ticket). Das Programm bietet keinen Weg zum Melden; der Fehlerdialog SYS-001 nennt nur den Log-Ordner.
`docs/roadmap.md` führt ein Formular für Vorschläge und Fehler als Idee, „spätestens zum Testlauf nützlich“.

Ziel: Aus dem Programm heraus öffnet die Kasse ein Formular im Browser (Kundenportal von Jira Service Management), um
einen Vorschlag oder einen Fehler zu melden. Das Programm kennt dafür nur die im Paket eingestellte Adresse des
Formulars und gibt Version, Betriebssystem und Rechnername mit, aber keine Zugangsdaten.

## Ziele, Nicht-Ziele, Anti-Ziele

**Ziele:**

- Ein Dialog „Vorschlag oder Fehler melden“ öffnet das passende Formular im Browser, zeigt die Angaben zu diesem
  Rechner zum Kopieren und öffnet auf Wunsch den Log-Ordner.
- Einstiege: „Info und Updates“ in den Einstellungen und der Fehlerdialog SYS-001.
- Die Adressen der beiden Formulare (Vorschlag, Fehler) werden im Paket eingestellt (Systemeigenschaften aus
  `conveyor.conf`; die Einträge selbst kommen mit dem Folgeticket) und enthalten Platzhalter für Version,
  Betriebssystem und Rechnername, die das Programm einsetzt.
- Ohne eingestellte Adresse ändert sich am Programm nichts Sichtbares.
- `docs/installation.md` beschreibt, wie das Portal eingerichtet und die Adresse eingestellt wird.

**Nicht-Ziele:**

- Kein Formular im Programm, kein Versand aus dem Programm (weder Mail noch API). Das Grundgerüst für Mailversand
  bleibt bei v1.5.
- Kein GitHub als Ziel (Entscheidung des Maintainers, siehe „Betrachtete Wege“).
- Keine automatische Übernahme der Meldungen aus dem Service-Projekt nach KARV.
- Kein Log-Upload: Das Programm hängt nichts an; die Kassenkraft hängt im Portal von Hand an, wenn sie will.
- Kein Einstellungsfeld für die Adresse, kein Menü „Hilfe“, keine Warteschlange für Meldungen ohne Internet.
- Das Einrichten des Portals in Jira ist Aufgabe des Maintainers und kein Teil der Umsetzung. Ebenso die Einträge in
  `conveyor.conf` und der Handtest im installierten Paket: Beides gehört in ein Folgeticket (siehe „Einstellung im
  Paket“). Der Merge dieses Pull Requests wartet nicht auf das Portal.
- Der Text des Fehlerdialogs SYS-001 nennt im MSIX-Paket weiter den umgeleiteten Pfad aus `AppLogging.logDir()`, den
  der Explorer nicht findet. Das ist ein Altfehler und bleibt hier unverändert; er bekommt ein eigenes Ticket.

**Anti-Ziele:**

- Zugangsdaten (Token, Passwort) im Code, im Paket oder in `conveyor.conf`.
- Kundendaten oder Log-Inhalte, die ohne Zutun der Kassenkraft das Programm verlassen.
- Ein Knopf zum Melden, der ins Leere führt, weil keine gültige Adresse eingestellt ist.
- Ein Fehlerdialog SYS-001, der sich ohne eingestellte Adresse anders verhält als heute.
- Ein Einfrieren der Oberfläche beim Öffnen von Browser oder Ordner.

## Randbedingungen

- Das Repository ist öffentlich. Die Adresse des Portals darf öffentlich sein (das Portal ist für alle offen),
  Zugangsdaten nicht.
- Leitplanke aus `docs/roadmap.md`: keine neuen ECV-spezifischen Namen, Logos oder Pfade im Code. Die ECV-Adresse steht
  nur in `conveyor.conf`, wie heute schon Anzeigename und `vcs-url`.
- Schichtregeln aus `docs/structure.md`, „Layer rules“: Logik, die ohne JavaFX testbar sein soll, steht in einfachen
  Klassen mit dünner JavaFX-Hülle.
- Keine Änderung am Datenformat, am Versionsspeicher oder am gemeinsamen Ordner. Rechner verschiedener Versionen
  arbeiten weiter zusammen.
- Windows und Linux. Texte im Programm deutsch, Ansprache mit „Sie“ wie in den Patchnotes.

## Ausgangslage

Geprüft am 02.12.2026 auf `release/1.2.0`, Stand `3a8c184`.

**Programm**

- Fehlerdialog SYS-001: `GlobalErrorHandler.showDialog` (`GlobalErrorHandler.java`, Zeile 41) ruft
  `MainApp.showAlert("Unerwarteter Fehler", …, AlertType.ERROR)` (Zeile 47) mit dem Text aus `describe(error)` und dem
  Pfad aus `AppLogging.logDir()`. `MainApp.showAlert` (`MainApp.java`, Zeile 1432) baut einen `Alert` ohne Owner mit
  App-Icon und wartet mit `showAndWait`. Ein Merker `DIALOG_OPEN` verhindert gestapelte Dialoge.
- „Info und Updates“: `InfoSection.build` (`ui/settings/InfoSection.java`, Zeile 59) baut die Zeilen Version,
  „Was ist neu“ (`UpdateTexts.PATCH_NOTES_ROW`), Updates und unter Windows im Paket die Adresse der Update-Datei. Aufgerufen wird es aus
  `SettingsController.buildSections` (Zeile 68). Getestet in `InfoSectionTest` mit gestartetem FX-Toolkit.
- Browser und Dateien öffnen: `update.DesktopOps` mit `open(Path)` und `browse(URI)`, „nie auf dem FX-Thread
  aufrufen“; die Umsetzung `update.AwtDesktopOps` macht aus jedem Fehler eine `IOException`. `MainApp` erzeugt eine
  Instanz für den `UpdateFlow`.
- Version: `AppVersion.current()` liest `app.version` und `app.revision` aus den Systemeigenschaften, die Conveyor
  setzt; außerhalb eines Pakets leer. `AppVersion.display()` liefert `1.2.0` bzw. `1.2.0 (Rev. 1)`. Für den leeren Fall
  zeigt „Info und Updates“ `UpdateTexts.DEVELOPMENT_VERSION` („Entwicklungsversion“).
- Rechnername: `SyncService.machineName()` (öffentlich, `store/SyncService.java`, Zeile 3827) liefert den Anzeigenamen
  dieser Kasse; ohne eigenen Namen fällt er auf den Computernamen bzw. „Rechner“ zurück (`MachineIdentity`, Zeile 175 f.).
  `SyncService.getInstance()` legt den Dienst an, wenn er fehlt (Sperre, Kennung, Zeile 602 ff.);
  `SyncService.instanceIfCreated()` (Zeile 654) legt nie einen an. `store.ComputerName` ist nicht öffentlich.
- Log-Ordner: `AppLogging.logDir()` (Zeile 30), Dateien `kartenverwaltung-%g.log`, unter `AppPaths.appDataDir()`
  (`%LOCALAPPDATA%\EltvillerCarnevalVerein\Kartenverwaltung`, Zeile 27 ff.). Im MSIX-Paket leitet Windows diesen Pfad
  in das virtualisierte `…\Packages\<family>\LocalCache\Local\…` um (`docs/decisions.md`, Zeile 474 f. und 531);
  `PACKAGE_LOCALAPPDATA` ist `…\Packages\<family>\LocalCache\Local` (Zeile 631 f.). Programme außerhalb des Pakets
  (Explorer) sehen den umgeleiteten Ordner unter dem echten Pfad, nicht unter `%LOCALAPPDATA%\EltvillerCarnevalVerein\…`.
  Der Update-Weg übergibt deshalb für `Desktop.open` ausdrücklich einen Pfad im Paket (`java.io.tmpdir`, Zeile 613).
- `Desktop.browse` startet den Browser im Paket als Kindprozess mit eigenem Profil (`docs/decisions.md`, Zeile 636 f.);
  der Link „Was ist neu in Version …?“ nutzt das schon heute.
- Eigene Systemeigenschaften heißen `karten.…` (`karten.appDataDir`, `AppPaths.java`, Zeile 12;
  `docs/installation.md`, Zeile 86).
- `conveyor.conf` setzt JVM-Optionen unter `app.jvm` mit `options += "…"` (Zeile 44).
- Im Hauptcode gibt es bisher keine Zwischenablage (`grep Clipboard` ohne Treffer).
- `docs/usage.md`, Tabelle „Messages“ (Zeile 397): SYS-001 „Report it with the log file from `<AppData>/logs`“.

**Jira**

- Auf der Site gibt es kein Service-Projekt, nur KARV und ein Beispielprojekt (`listJiraProjects`, 02.12.2026).
- Laut Atlassian-Hilfe (gelesen, nicht ausprobiert) können Personen ohne Konto im Kundenportal melden, wenn der
  Site-Admin den Zugriff auf das Help Center ohne Anmeldung erlaubt und im Service-Projekt unter „Space settings ›
  Access › Customer permissions“ der „Channel access“ auf „Open“ steht. Die Person gibt eine E-Mail-Adresse an; Jira
  legt dafür ein Kundenkonto an.
- Laut Community-Beiträgen lassen sich Felder eines Anfrageformulars über die Adresse vorbelegen
  (`…/servicedesk/customer/portal/<n>/create/<id>?summary=…&description=…`, eigene Felder über `customfield_<id>`).
  Berichtet wird auch, dass die Werte verloren gehen können, wenn das Portal nach der E-Mail-Adresse fragt, und dass
  Zeilenumbrüche in der Beschreibung wegfallen. Eine offizielle Cloud-Dokumentation dazu wurde nicht gefunden.

## Betrachtete Wege

1. **Formular im Browser (Jira-Service-Management-Portal).** Wenig Code, keine Zugangsdaten im Programm, Meldungen
   landen in Jira und sind nicht öffentlich. Braucht Internet und ein eingerichtetes Portal; die meldende Person gibt
   eine E-Mail-Adresse an.
2. **Mail.** Mit `mailto:` braucht es ein eingerichtetes Mailprogramm an der Kasse; mit Versand aus dem Programm
   (SMTP) Zugangsdaten je Installation, dafür ein Grundgerüst für v1.5. 16 bis 24 h.
3. **Datei im gemeinsamen Ordner.** Geht offline, aber jemand muss einsammeln, und bei Nextcloud liegen die Meldungen
   auf allen Kassen.
4. **GitHub-Issues** (am 02.12.2026 nachgeprüft): Vorbelegen ist dokumentiert, aber jede Meldung braucht ein
   GitHub-Konto und ist öffentlich, weil das Repository öffentlich ist. Nach Jira nur über eine eigene Automation.

Gewählt: **Weg 1**, vom Maintainer am 02.12.2026 (Kommentar an KARV-139). GitHub als zweites Ziel über eine allgemeine
Adressvorlage hat der Maintainer am selben Tag abgelehnt („Nur Jira-Portal“).

## Entwurf

### Einstellung im Paket

Zwei Systemeigenschaften, je eine Adressvorlage:

| Eigenschaft | Formular |
|---|---|
| `karten.meldung.vorschlag` | Vorschlag/Idee |
| `karten.meldung.fehler` | Fehler melden |

Gesetzt in `conveyor.conf` unter `app.jvm`, zum Beispiel:

```
options += "-Dkarten.meldung.vorschlag=https://<site>.atlassian.net/servicedesk/customer/portal/1/create/10?description={angaben}"
```

Dieser Pull Request ändert `conveyor.conf` nicht. Die Einträge kommen mit einem **Folgeticket**, sobald der Maintainer
das Portal eingerichtet hat. Dazu gehört dort ein Handtest im installierten Windows-Paket: Formular öffnen und
Vorbelegung im Portal ansehen, „Log-Ordner öffnen“ im Paket, Browserprofil des Pakets, und ob Conveyor eine
`-D`-Option mit `{`, `}`, `&` und `%` unverändert an die JVM gibt (sonst dort auf `app.jvm.system-properties`
ausweichen). Bis dahin fehlen die Einträge im Paket, und das ausgelieferte Programm verhält sich wie heute. In
Eclipse lassen sie sich als VM-Argument (`-D…`) setzen, ebenso beim Start mit eigenem Classpath (Handtest-Treiber);
so wird dieser Pull Request geprüft (Abnahme 11). `./mvnw javafx:run` gibt `-D` nicht an die App weiter (das Plugin
startet eine eigene JVM mit den `<options>` aus der `pom.xml`).

### Platzhalter

Das Programm ersetzt in der Vorlage genau diese vier Platzhalter:

| Platzhalter | Wert |
|---|---|
| `{version}` | `AppVersion.current().map(AppVersion::display)`, sonst `UpdateTexts.DEVELOPMENT_VERSION` (die JavaFX-Seite übergibt diesen Text, siehe „Logik ohne JavaFX“) |
| `{system}` | `os.name` und `os.version`, durch ein Leerzeichen getrennt, z. B. `Windows 11 10.0` |
| `{rechner}` | `SyncService.instanceIfCreated().map(SyncService::machineName)`; leer, wenn der Dienst nicht angelegt ist (etwa bei einem SYS-001 vor dem Start des Dienstes) |
| `{angaben}` | eine Zeile: `Version 1.2.0 · System Windows 11 10.0 · Rechner Kasse 1`; ohne Rechnername entfällt der letzte Teil |

Jeder eingesetzte Wert wird mit UTF-8 kodiert (`URLEncoder.encode`, danach `+` durch `%20` ersetzt). Die Vorlage selbst
wird nicht kodiert: Sie muss eine fertig kodierte Adresse sein, wie sie der Browser beim Öffnen des Formulars zeigt.

**Gültigkeit.** Ob eine Vorlage eingestellt ist, entscheidet das Programm einmal je Programmlauf, beim ersten Gebrauch,
unabhängig von den aktuellen Werten. Sie ist eingestellt, wenn alle Bedingungen gelten:

1. Die Eigenschaft ist gesetzt und nach `strip()` nicht leer.
2. Platzhalter stehen nur im Query-Teil, also nach dem ersten `?` und vor einem `#`, falls es eins gibt.
3. Mit dem Text `x` für jeden der vier Platzhalter ergibt sich eine Adresse, die `new URI(…)` ohne Fehler liest, mit
   Schema `https` und nicht leerem Host. Ein unbekannter Platzhalter (etwa der Tippfehler `{Version}`) lässt diese
   Prüfung scheitern, weil `{` und `}` in einer `URI` unzulässig sind; ebenso Leerzeichen, `|`, `"` und ein `%` ohne
   zwei Hex-Ziffern. Nicht-ASCII-Zeichen wie Umlaute lässt `URI` im Query-Teil zu; sie machen die Vorlage nicht
   ungültig.

Fehlt die Eigenschaft (Bedingung 1), bleibt das still. Scheitert Bedingung 2 oder 3, schreibt das Programm einmal je
Lauf eine Warnung ins Log: Name der Eigenschaft und welche Bedingung scheitert, nicht ihr Wert. Die Vorlage gilt dann
als nicht eingestellt. Die Prüfung wirft nie: Jede Ausnahme dabei gilt ebenfalls als „nicht eingestellt“. Das zählt
besonders im Fehlerdialog SYS-001, wo eine Ausnahme wieder beim `GlobalErrorHandler` landen würde.

Weil die eingesetzten Werte kodiert sind und nur im Query-Teil stehen, ergibt eine gültige Vorlage mit den echten
Werten immer eine gültige Adresse mit demselben Host.

### Logik ohne JavaFX

Neues Paket `feedback` (ohne JavaFX, ohne `ui`, ohne `store`; es nutzt nur `update.AppVersion` und aus dem
Wurzelpaket `AppPaths` und `AppLogging`; so in `docs/structure.md`, „Layer rules“, ergänzen):

- Die beiden Formulare als Aufzählung (Vorschlag, Fehler) mit dem Namen der Eigenschaft.
- Die Angaben zu diesem Rechner (Version, System, Rechnername) als Wert, gebildet aus übergebenen Quellen:
  Systemeigenschaften als `Function<String, String>`, der Ersatztext für die Version als `String`, der Rechnername
  als `Supplier<Optional<String>>`. So kennt das Paket weder `ui` noch `store`, und Tests legen die Werte fest.
- Die Prüfung der Gültigkeit (siehe „Platzhalter“) und das Einsetzen: aus Vorlage und Angaben die fertige Adresse;
  eine ungültige Vorlage ergibt leer.
- Der Text für den Dialog und die Zwischenablage, drei Zeilen:

  ```
  Version: 1.2.0
  System: Windows 11 10.0
  Rechner: Kasse 1
  ```

  Ohne Rechnername steht dort `Rechner: (unbekannt)`. Kommt der Dialog vom Fehlerdialog SYS-001, folgt eine vierte
  Zeile `Fehler: <Text aus GlobalErrorHandler.describe>`; Zeilenumbrüche darin werden durch Leerzeichen ersetzt. Sie steht nur im Dialog und in der Zwischenablage, nie in
  `{angaben}` oder einem anderen Platzhalter: Der Text einer Ausnahme kann Daten enthalten, und die Kassenkraft soll
  sehen, was sie weitergibt.
- Der Log-Ordner, wie ihn Programme außerhalb des Pakets sehen:
  - `AppPaths` bekommt eine Variante `appDataDir(Eigenschaften, Umgebung)` mit übergebenen Quellen; die bisherige
    Methode ruft sie mit `System::getProperty` und `System::getenv`. `AppLogging` bekommt eine Variante
    `logDir(File appData)`, die bisherige ruft sie. So stehen Namensteile, `logs` und die Regel zu
    `karten.appDataDir` weiter nur an einer Stelle.
  - Ist `PACKAGE_LOCALAPPDATA` gesetzt und nicht leer, bildet `feedback` den Kandidaten
    `logDir(appDataDir(Eigenschaften, Umgebung mit LOCALAPPDATA = PACKAGE_LOCALAPPDATA))`. Liegt dort die Datei
    `kartenverwaltung-0.log`, ist das der Log-Ordner. Sonst, und ohne `PACKAGE_LOCALAPPDATA`, gilt `AppLogging.logDir()`.
    Die Prüfung auf die Datei deckt den Fall ab, dass Windows im Paket ein schon bestehendes Log am echten Ort
    weiterschreibt (etwa nach einer früheren ZIP-Installation); ist `karten.appDataDir` gesetzt, ergeben beide Wege
    denselben Ordner.
  - Tests prüfen mit festen Quellen und einem temporären Ordner: ohne `PACKAGE_LOCALAPPDATA`, mit und ohne Log-Datei
    im Paketordner, mit `karten.appDataDir`.

Den Rechnernamen holt die JavaFX-Seite über `SyncService.instanceIfCreated()` und gibt ihn als `Supplier` weiter.

### Dialog „Vorschlag oder Fehler melden“

Ein modaler Dialog mit App-Icon (wie `MainApp.showAlert`), Titel „Vorschlag oder Fehler melden“. Inhalt von oben nach
unten:

1. Hinweis: „Das Formular öffnet sich im Browser und fragt nach Ihrer E-Mail-Adresse. Bitte tragen Sie keine
   Kundendaten ein (Namen, Telefonnummern, E-Mail-Adressen von Kunden).“
2. „Angaben zu diesem Rechner“: die drei Zeilen in einem nicht bearbeitbaren, markierbaren Textfeld, daneben
   „Kopieren“. „Kopieren“ legt den Text in die Zwischenablage und zeigt darunter „Kopiert.“ Die Zwischenablage bekommt
   der Dialog als kleine Schnittstelle übergeben (im Programm die JavaFX-Zwischenablage), damit Tests eine Attrappe
   nutzen und die echte Zwischenablage nicht anfassen.
3. Knöpfe: „Vorschlag melden…“ und „Fehler melden…“, je nur, wenn das Formular eingestellt ist; „Log-Ordner öffnen“;
   „Schließen“ (auch mit Esc).

Verhalten:

- **Melden:** öffnet die fertige Adresse mit `DesktopOps.browse` auf einem Hintergrund-Thread. Der Dialog bleibt
  offen, damit die Angaben kopiert werden können. Schlägt das Öffnen fehl, zeigt der Dialog: „Der Browser ließ sich
  nicht öffnen. Die Adresse zum Kopieren:“ und darunter die Adresse in einem markierbaren Textfeld. Die Ausnahme
  kommt ins Log.
- **Log-Ordner öffnen:** öffnet den Log-Ordner, wie ihn Programme außerhalb des Pakets sehen (siehe „Logik ohne
  JavaFX“), mit `DesktopOps.open` auf einem Hintergrund-Thread. Existiert er nicht oder schlägt das Öffnen fehl, zeigt
  der Dialog: „Der Log-Ordner ließ sich nicht öffnen:“ mit diesem Pfad in einem markierbaren Textfeld. Das Programm legt
  den Ordner hier nicht an; `AppLogging` legt ihn beim Start an.
- Der Browser läuft im Paket als Kindprozess mit eigenem Profil und kann beim ersten Mal die Ersteinrichtung des
  Browsers zeigen. Das nimmt dieser Entwurf hin; der Handtest (Abnahme 11) zeigt, ob es stört.
- Rückmeldungen aus dem Hintergrund-Thread setzt der Dialog über `Platform.runLater`; ist er inzwischen geschlossen,
  passiert nichts.
- Ist keins der beiden Formulare eingestellt, wird der Dialog nirgends angeboten.

Den Dialog erzeugt eine JavaFX-Klasse in `ui/shared`. Die `DesktopOps` bekommt sie übergeben (im Programm eine
`AwtDesktopOps`, in Tests eine Attrappe).

### Einstieg „Info und Updates“

`InfoSection` bekommt eine Zeile „Rückmeldung“ mit dem Knopf „Vorschlag oder Fehler melden…“, der den Dialog öffnet.
Die Zeile erscheint nur, wenn mindestens ein Formular eingestellt ist, und steht nach „Was ist neu“. Die Suche der
Einstellungen findet sie wie die übrigen Zeilen über ihren Titel.

### Einstieg Fehlerdialog SYS-001

Ist das Fehler-Formular eingestellt, bekommt der Dialog in `GlobalErrorHandler.showDialog` neben „OK“ den Knopf
„Fehler melden…“. „OK“ trägt dann `ButtonData.CANCEL_CLOSE`, damit Esc und das Schließkreuz den Dialog weiter schließen
(JavaFX schließt einen Dialog mit mehr als einem Knopf nur so), und bleibt Standardknopf (`setDefaultButton(true)`),
damit Enter wie heute schließt; beim Öffnen hat „OK“ den Fokus. „Fehler melden…“ trägt `ButtonData.OTHER`. „Fehler melden…“ schließt den Fehlerdialog und öffnet
danach den Dialog „Vorschlag oder Fehler melden“ mit der Zeile `Fehler: …` in den Angaben. Text, Titel und der Merker
`DIALOG_OPEN` bleiben wie heute; der Merker wird freigegeben, sobald der Fehlerdialog geschlossen ist, auch wenn danach
der Meldedialog offen ist. Ist das Fehler-Formular nicht eingestellt, ist der Fehlerdialog genau wie
heute (auch dann, wenn nur das Vorschlag-Formular eingestellt ist).

`MainApp.showAlert` bleibt unverändert; der Fehlerdialog baut seinen `Alert` mit zusätzlichem Knopf selbst oder über
eine neue Hilfsmethode.

### Texte und Dokumentation

- `docs/usage.md`: Tabelle „Settings“, Zeile „Info und Updates“, um „Vorschlag oder Fehler melden“ ergänzen; kurzer
  Abschnitt, was der Dialog tut und dass im Portal eine E-Mail-Adresse nötig ist; Tabelle „Messages“, SYS-001: „Report
  it with ‚Fehler melden…‘ in the dialog if offered, or with the log file from `<AppData>/logs`“.
- `docs/installation.md`: neuer Abschnitt „Feedback form (optional)“: Service-Projekt anlegen (team-managed),
  Anfragetypen „Vorschlag/Idee“ und „Fehler melden“, Zugriff ohne Anmeldung (Site-Einstellung und „Channel access:
  Open“), Adresse des Anfrageformulars kopieren, Platzhalter anhängen, Einträge in `conveyor.conf`. Mit dem Hinweis,
  dass Vorbelegen im Portal unzuverlässig sein kann und deshalb „Kopieren“ existiert.
- `docs/decisions.md`: Eintrag „Feedback through a Jira Service Management portal (KARV-139)“: warum Portal, keine
  Zugangsdaten, Adresse im Paket, warum nicht GitHub und nicht Mail.
- `docs/structure.md`: Paket `feedback` und seine Schichtregel; `docs/architecture.md`, soweit es dort Pakete aufzählt.
- `docs/testing.md`: neue Testklassen in der Tabelle je Paket.
- `docs/roadmap.md`: das Formular aus „Ideen ohne Entscheidung“ (Zeile 264) streichen.
- Patchnotes: Ein Eintrag unter „Neu“ erst mit dem Folgeticket, wenn das Paket eine eingestellte Adresse hat; vorher
  sieht die Kasse nichts davon. Das weicht bewusst von `.github/CONTRIBUTING.md`, „Nach der Entwicklung“, Schritt 3,
  ab (ausgelieferter Code ohne Eintrag) und steht so mit Begründung im Pull Request.

### Tests

- `feedback`: keine Eigenschaft, leere Eigenschaft, `http`, Adresse ohne Host, unlesbare Adresse, Platzhalter vor dem
  `?`, unbekannter Platzhalter (`{Version}`), nicht kodiertes Leerzeichen in der Vorlage → nicht eingestellt, Warnung
  nur bei gesetzter Eigenschaft und höchstens einmal; gültige Vorlage → Platzhalter eingesetzt; Kodierung von
  Leerzeichen (`%20`), Umlauten, `&`, `#` und `?` im Rechnernamen; nur eins der beiden Formulare eingestellt;
  `{angaben}` und Dialogtext mit und ohne Rechnername, mit und ohne Zeile `Fehler: …` (die nie in `{angaben}` steht);
  Version außerhalb eines Pakets; Log-Ordner mit und ohne `PACKAGE_LOCALAPPDATA` und mit `karten.appDataDir`.
- `InfoSectionTest`: Zeile „Rückmeldung“ nur mit mindestens einem eingestellten Formular; der Knopf ruft die
  übergebene Aktion.
- Dialog (mit FX-Toolkit wie `InfoSectionTest`, `DesktopOps`-Attrappe): Knöpfe je nach Einstellung; „Kopieren“ füllt die
  Zwischenablage; „Vorschlag melden…“ ruft `browse` mit der fertigen Adresse; ein Fehler von `browse` bzw. `open` zeigt
  den Fehlertext mit Adresse bzw. Pfad.
- Fehlerdialog: Die Entscheidung, ob „Fehler melden…“ angeboten wird, ist ohne Oberfläche testbar und getestet.
- Handtest unter Windows aus Eclipse oder mit eigenem Classpath, beide Eigenschaften per `-D` auf eine beliebige
  `https`-Testadresse mit allen vier Platzhaltern gesetzt (das Portal muss dafür nicht existieren): Dialog aus „Info und
  Updates“, beide Melden-Knöpfe (Adresse in der Adresszeile des Browsers mit kodierten Werten), „Kopieren“,
  „Log-Ordner öffnen“, Fehlerdialog SYS-001 mit „Fehler melden…“ (ausgelöst über den Handtest-Treiber oder eine
  vorübergehende, nicht committete Auslösung). Unter Linux dasselbe, wenn ein Linux-Rechner bereitsteht; sonst steht
  im Pull Request, dass Linux nicht von Hand geprüft ist. Ergebnis im Pull Request.

## Der Umsetzung überlassen

- Klassennamen im Paket `feedback` und in `ui/shared`; wie `InfoSection.build` die neue Aktion bekommt.
- Welcher Hintergrund-Thread oder Executor `browse` und `open` ausführt.
- Aufbau und Abstände des Dialogs.
- Wie die Gültigkeit einmal je Lauf zwischengespeichert wird.

## Abnahme

1. Ohne die Eigenschaften `karten.meldung.vorschlag` und `karten.meldung.fehler` zeigen „Info und Updates“ und der
   Fehlerdialog SYS-001 dasselbe wie vor der Änderung.
2. Mit gültiger `karten.meldung.vorschlag` (per `-D` gesetzt) zeigt „Info und Updates“ die Zeile „Rückmeldung“; der
   Dialog bietet „Vorschlag melden…“, aber nicht „Fehler melden…“, und der Fehlerdialog SYS-001 bleibt wie heute.
3. Mit gültiger `karten.meldung.fehler` bietet der Fehlerdialog SYS-001 „Fehler melden…“; das öffnet den Meldedialog.
4. „Vorschlag melden…“ öffnet im Browser die Adresse aus der Vorlage mit eingesetzten und kodierten Werten.
5. Eine Vorlage mit `http://`, ohne Host, mit Platzhalter vor dem `?` oder mit unbekanntem Platzhalter gilt als nicht
   eingestellt, und das Log nennt die Eigenschaft und den Grund einmal. Ohne gesetzte Eigenschaft steht nichts im Log.
6. „Kopieren“ legt die Zeilen der Angaben in die Zwischenablage; vom Fehlerdialog aus mit der Zeile `Fehler: …`, die
   in der geöffneten Adresse nicht vorkommt.
7. „Log-Ordner öffnen“ öffnet den Ordner der Log-Dateien; schlägt es fehl, zeigt der Dialog den Pfad.
8. Kein Aufruf von `browse` oder `open` läuft auf dem FX-Thread.
9. Weder Code noch `conveyor.conf` enthalten Zugangsdaten; das Programm verschickt nichts selbst.
10. Im Fehlerdialog mit „Fehler melden…“ schließen Esc, Enter und das Schließkreuz den Dialog wie „OK“.
11. Der Handtest aus „Tests“ ist unter Windows gelaufen und im Pull Request beschrieben. Der Log-Ordner im Paket ist
    durch Tests mit `PACKAGE_LOCALAPPDATA` abgedeckt; von Hand im Paket geprüft wird er im Folgeticket.
12. Die Tests aus „Tests“ sind grün, die Suite ist grün, und die Dokumentation aus „Texte und Dokumentation“ ist
    nachgezogen.

## Prüfvermerk

**Runde 1 (02.12.2026):** Umsetzer 0 kritisch, 1 groß, 5 klein; Gegenprüfer 0 kritisch, 1 groß, 5 klein.

- Groß (Umsetzer): „fremde `{…}` bleiben“ widersprach der Prüfung mit `URI`. Behoben: Vorlage muss fertig kodiert sein,
  unbekannte Platzhalter und nicht kodierte Zeichen machen sie ungültig, mit Grund im Log; Platzhalter nur im
  Query-Teil; Gültigkeit einmal je Lauf mit festen Werten statt mit den aktuellen.
- Groß (Gegenprüfer): Im MSIX-Paket sieht der Explorer den Log-Ordner unter einem anderen Pfad. Behoben: Pfad über
  `PACKAGE_LOCALAPPDATA`, Handtest im Paket als Abnahme 11.
- Klein, übernommen: Ersatztext der Version wird übergeben (Paket ohne `ui`); fehlende Eigenschaft bleibt still;
  `ButtonData.CANCEL_CLOSE` für „OK“; Zeile `Fehler: …` im Meldedialog, nicht in der Adresse; `instanceIfCreated()`
  statt `getInstance()`; Zeile heißt „Was ist neu“; `docs/testing.md` und `docs/roadmap.md` ergänzt; Browserprofil
  im Paket erwähnt und im Handtest geprüft.

**Runde 2 (02.12.2026):** Umsetzer 0 kritisch, 1 groß, 4 klein; Gegenprüfer 0 kritisch, 1 groß, 4 klein.

- Groß (beide): Handtest im MSIX-Paket mit Portal war nicht erfüllbar, weil Portal und `conveyor.conf` nicht zur
  Umsetzung gehören und es keinen Workflow für Testpakete gibt. Behoben: Dieser Pull Request ändert `conveyor.conf`
  nicht und wartet nicht auf das Portal; Handtest mit `-D` und Testadresse; Einträge, Handtest im Paket und die Frage
  nach Conveyor und `{`, `}`, `&` gehen in ein Folgeticket.
- Klein, übernommen: Umlaute machen eine Vorlage nicht ungültig (Text berichtigt); Enter und Standardknopf im
  Fehlerdialog; `karten.appDataDir` mit der Regel aus `AppPaths` und eine `AppPaths`-Variante mit übergebenen Quellen;
  Zeilenumbrüche in `Fehler: …`; „if offered“ in `docs/usage.md`; Zwischenablage als übergebene Schnittstelle; Linux
  im Handtest, wenn verfügbar; SYS-001-Pfad im Paket als Altfehler in den Nicht-Zielen.

**Runde 3 (02.12.2026):** Umsetzer 0 kritisch, 0 groß, 5 klein; Gegenprüfer 0 kritisch, 0 groß, 5 klein. Damit ist
die Prüfung beendet. Alle kleinen Befunde übernommen: `javafx:run` gibt `-D` nicht weiter (Handtest aus Eclipse oder
mit eigenem Classpath); Log-Ordner über Varianten von `AppPaths` und `AppLogging` mit Prüfung auf die Log-Datei im
Paketordner; Fokus auf „OK“; Platzhalter nicht im Fragment; erlaubte Abhängigkeiten von `feedback`; die Prüfung
der Vorlage wirft nie; Abweichung bei den Patchnotes benannt.

**Freigabe:** vom Maintainer im Gespräch am 09.12.2026.

Nicht belegt (Stand 02.12.2026): das Verhalten des Kundenportals ohne Anmeldung und das Vorbelegen über die Adresse
(nur Atlassian-Hilfe und Community-Beiträge gelesen, nicht ausprobiert); dass Conveyor eine `-D`-Option mit `{`, `}`
und `&` in einem Wert unverändert an die JVM weitergibt.
