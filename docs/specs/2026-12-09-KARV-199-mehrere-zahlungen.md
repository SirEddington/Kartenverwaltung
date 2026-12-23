# Mehrere Zahlungen je Buchung (KARV-199)

Stand: Entscheidungen vom 02.12. und 09.12.2026. Ein Spec ist eine Momentaufnahme und wird nach dem Merge nicht
gepflegt; was dauerhaft gilt, steht in `docs/decisions.md` und der übrigen Dokumentation.

## Anlass und Ziel

Eine Buchung kennt heute genau eine Zahlung: Zahlungsart, gezahlten Betrag und Bezahldatum. Zwei Fälle aus dem Betrieb
lassen sich damit nicht richtig erfassen:

- **Geteilt zahlen:** Ein Kunde zahlt einen Teil bar und den Rest mit Karte, auch für mehrere Karten zusammen
  (vier Karten zu 15 €, 50 € bar und 10 € mit Karte).
- **Ausgleich nach einem Platzwechsel** (KARV-200, später KARV-66): Kostet der neue Platz mehr oder weniger, kommt
  eine Nachzahlung oder Erstattung dazu, oft an einem anderen Tag, an einer anderen Kasse und mit einem anderen
  Zahlungsmittel. Mit einer Zahlung je Buchung stünde eine mit Karte bezahlte und bar nachbezahlte Buchung ganz auf
  „Karte“: Die Barkasse hätte im Kassensturz zu viel, die Kartenzahlungen zu wenig.

Ziel: Eine Buchung trägt beliebig viele Zahlungen, jede mit Betrag, Zahlungsart und Datum. Bezahlt ist eine Buchung,
wenn die Summe ihrer Zahlungen ihren Preis deckt. Kassenabgleich und Statistik rechnen je Zahlung.

## Ziele, Nicht-Ziele, Anti-Ziele

**Ziele:**

- An einer Buchung lassen sich mehrere Zahlungen mit eigener Zahlungsart, eigenem Betrag und eigenem Datum führen;
  eine Erstattung ist eine Zahlung mit negativem Betrag.
- Der Saalplan behält seine drei Farben, mit neuer Bedeutung für die Kasse: grün frei, orange „noch etwas zu tun“
  (reserviert, teilweise bezahlt, Erstattung offen), rot „fertig“ (Summe der Zahlungen gleich Preis).
- Im Dialog „Sitz verkaufen…“ / „Ausgewählte Sitze verkaufen… (n)“ wird das Feld „Bezahlt“ zu einer Tabelle der
  Zahlungen. Bei mehreren Sitzen verteilt das Programm die eingetragenen Zahlungen auf die Sitze.
- Der schnelle Weg über die Spalte Zahlungsart in den Tabellen bleibt.
- Zahlungen, die zwei Rechner gleichzeitig an derselben Buchung anlegen, bleiben beide erhalten.
- Ein Bestand aus v1.1 wird gelesen und zeigt dieselben Summen wie vorher, ohne dass beim Laden etwas geschrieben wird.
- Sobald ein Rechner mit 1.2 in einem Event etwas speichert, sperrt es sich für Rechner mit v1.1 (gemeinsamer
  Umstieg; Begründung unter „Sperre für v1.1“).

**Nicht-Ziele:**

- Die Kasse an der Zahlung (KARV-145). Das Format lässt dafür Platz.
- Der Ausgleich beim Wechsel in eine andere Vorstellung (KARV-200) und die Rückfrage beim Ändern des Standardpreises
  (KARV-225).
- Ein Storno-Eintrag mit Erstattung (KARV-149/KARV-173). Ein Storno leert die Buchung samt Zahlungen wie heute.
- Ein Einkauf als Klammer über mehrere Buchungen (KARV-226, Idee für ein späteres Release).
- Teilzahlungen als eigener Ablauf (Anzahlung, Rest später). Sie sind möglich, weil die Liste sie zulässt, bekommen
  aber keine eigene Oberfläche.
- Die Zahlungsart mehrerer gewählter Sitze auf einmal ändern oder auf „Offen“ setzen, wie es heute der Dialog über
  `SeatBulkEdit` kann. Mit mehreren Zahlungen je Buchung ist nicht eindeutig, welche Zahlung gemeint ist; das geht
  künftig je Sitz (Dialog oder Spalte „Zahlungsart“). Die Patchnotes nennen das unter „Geändert“.

**Anti-Ziele:**

- Eine Zahlung geht beim Zusammenführen zweier Rechner verloren oder wird verdoppelt.
- Nach dem Update ändern sich Soll und Anzahl je Zahlungsart im Kassenabgleich oder die Einnahmen eines unveränderten
  Bestands aus v1.1. Sitzfarben und die Zahl der bezahlten Sitze ändern sich nur in den zwei gewollten Fällen unter
  „Folgen für den Bestand“.
- Das erste Speichern nach dem Update schreibt jede Buchung neu, nur weil sich das Format im Modell geändert hat.
- Ein Rechner mit v1.1 zeigt eine Buchung mit Zahlungsliste als unbezahlt und verkauft ihren Sitz neu.

## Randbedingungen

- Formatregeln aus `docs/decisions.md`, „Forward-compatible data format“: kein neues `StoreCodec.FORMAT`, keine
  abgeleiteten Felder, Enum-Werte werden nie entfernt, eine neue Bedeutung für Geld braucht `requires`.
- Version 1.2 darf den gemeinsamen Umstieg aller Rechner eines gemeinsamen Ordners verlangen
  (`.github/CONTRIBUTING.md`, „Versionen“); die Patchnotes sagen es.
- Schichtregeln aus `docs/structure.md`: Modell ohne Oberfläche (Properties aus `javafx.beans` wie in `Booking`
  erlaubt), Regeln für Konflikte in `repository/` ohne Modell.
- Code, Meldungen und Spec deutsch; die beschreibende Dokumentation unter `docs/` englisch.

## Ausgangslage

Geprüft am 09.12.2026 auf `release/1.2.0`, Stand `3a8c184` (KARV-144 gemergt).

**Modell**

1. `Booking` hat drei Zahlungsfelder: `paymentStatus` (`PaymentStatus`, Vorgabe `NONE`, Zeile 59), `paidAmount`
   (Cent, `null` heißt nicht bezahlt oder älterer Stand ohne Betrag, Zeile 65) und `paymentDate` (Zeile 74).
2. `PaymentStatus` hat `NONE("Offen")`, `CASH("Bar")`, `CARD("Karte")`, `TRANSFER("Überweisung")`; `isPaid()` ist
   wahr für alle außer `NONE`.
3. `Booking.isPaid()` ist `getPaymentStatus().isPaid()` (Zeile 321–324). `getStatus()` liefert `SOLD`, wenn bezahlt,
   sonst `RESERVED`, wenn reserviert, sonst `FREE` (Zeile 326–335). `isReserved()` heißt: Nachname nicht leer
   (Zeile 316–319).
4. `Booking.getPaidCents()` liefert für eine bezahlte Buchung `paidAmount`, bei einem älteren Stand ohne Betrag den
   geltenden Preis, sonst `null` (Zeile 296–304).
5. `hasData()` zählt einen Zahlstatus ungleich `NONE` als Daten (Zeile 352–356); `copyFrom` kopiert die drei Felder
   (Zeile 421–442); `clearCustomerData` setzt sie zurück und vergibt eine neue Kennung (Zeile 449–464).
6. `SaleDates.change` setzt beim Wechsel auf bezahlt Bezahldatum und gezahlten Betrag (geltender Preis) und löscht
   den Betrag, wenn die Buchung danach offen ist; ändert sich der Preis einer bezahlten Buchung ohne Betrag, hält es
   den bisherigen Preis fest (`SaleDates`, Zeile 40–70).
7. `Presentation.changePrice` hält für jede Buchung mit Daten den bisherigen Standardpreis als Einzelpreis fest
   (Zeile 235–246).
8. Saalplanfarben: `SeatStatus` FREE/RESERVED/SOLD/BLOCKED, `UiColors` Zeile 22 (`SEAT_FREE` success, `SEAT_RESERVED`
   warning, `SEAT_SOLD` danger). Die Saalansicht nimmt `booking.getStatus()` (`HallOverviewController`, Zeile 617
   und 627).

**Speicher und Konflikte**

9. Eine Buchung ist eine eigene Einheit (`UnitType.BOOKING`). Ihr Inhalt wird beim Konflikt je Feldgruppe
   zusammengeführt; die Gruppe `payment` umfasst `paymentStatus`, `paymentDate`, `paidAmount` (`FieldGroups`,
   Zeile 20). Eine Gruppe wird nie gemischt; ändern beide Seiten sie verschieden, gilt „Deren“, und die Gruppe kommt
   als Konflikt in den Vermerk (`FieldMerge.merge`).
10. `BookingPolicy.mergeBooking` (Zeile 449, Javadoc ab 438) kennt eine Koppelregel: Hat eine Seite nur „Zahlung“ geändert und zum
    eigenen Preis kassiert, die andere nur „Preis“, und weicht das Ergebnis ab, wird „Preis“ strittig.
    `BookingPolicy.PAID_STATUSES` (Zeile 74) spiegelt `PaymentStatus.isPaid()`.
11. `ContentRules.STRICT_FIELDS = Set.of("Booking.paymentStatus")` (Zeile 35): Ein unbekannter Zahlstatus sperrt die
    Buchungs-Einheit wie eine neuere Programmversion (SYS-009).
12. `Requires.KNOWN = Set.of(CASH_REGISTERS)` (Zeile 23–26). `HeadRequires` leitet das Merkmal `cashRegisters` am
    Event-Kopf aus dem Versionsspeicher ab und ordnet den Speichervorgang so, dass der Kopf mit Merkmal vor den
    Kassen-Einheiten steht; es ist fest auf dieses eine Merkmal geschrieben (`carries`, `with`). Version 1.1 speichert
    unter einem Kopf, den sie für zu neu hält, nichts (`docs/decisions.md`, „Cash registers as units“).
13. Schutztests: `JsonKeysTest` (Zeile 47–48) zählt die Schlüssel einer frischen `Booking` auf, darunter
    `paymentStatus`, `paidAmount`, `paymentDate`; `FormatGuardTest` (Zeile 53) hält die Werte von `PaymentStatus`
    fest; `FormatSamplesTest` lädt Beispieldaten der Versionen 1.0.1 bis 1.1.2 (`src/test/resources/format-samples`).

**Rechnungen**

14. `BookingTotals.of` zählt bezahlte Buchungen und summiert als Einnahmen `getPaidCents()` der bezahlten Buchungen;
    `paidCount`/`paidCents` je Zahlungsart filtern auf `isPaid() && getPaymentStatus() == status` (Zeile 25–52).
15. Der Kassenabgleich summiert je Vorstellung Soll und Anzahl je Zahlungsart über `BookingTotals.paidCents` und
    `paidCount` (`CashReconciliationController`, Zeile 215–220) und exportiert sie als „Zahlungsart;Anzahl;Soll“
    (Zeile 362–365).
16. Die Statistik zählt nur bezahlte Buchungen, „dieselbe Definition wie im Kassenabgleich“ (`StatisticsController`,
    Zeile 110–113).

**Prüfregeln** (`BookingValidator`)

17. `SEA-004` abgeholt, aber nicht bezahlt (Zeile 116); `SEA-007` bezahlt ohne Nachnamen (Zeile 148); `SEA-013`/`SEA-016`
    Bezahldatum ohne Zahlung bzw. Zahlung ohne Bezahldatum (Zeile 64); `SEA-018`/`SEA-019` Datum in der Zukunft bzw.
    Reihenfolge Reservierung ≤ Bezahlung ≤ Abholung (Zeile 68–72); `SEA-020` gezahlter Betrag weicht vom Preis ab,
    nur wenn `paidAmount` gesetzt ist (Zeile 133–140, `SeatIssue` Zeile 58). Die letzte vergebene Nummer ist `SEA-020`.

**Oberfläche**

18. Kartentabelle: Spalten „Preis (€)“, „Bezahlt (€)“ (`getPaidCents`), „Zahlungsstatus“ (Combo mit allen
    `PaymentStatus`), „Bezahlt am“ (`TicketColumn` Zeile 38–43). Bearbeitbar nur im Bearbeitungsmodus
    (`TicketTableController` Zeile 1023–1024); die Zahlungsart läuft über `SaleDates.change` (Zeile 823–824).
19. Dialog „Sitz verkaufen…“ / „Ausgewählte Sitze verkaufen… (n)“ (`SeatSelectionEditor` Zeile 22,
    `SeatDetailPopup`): Zeilen „Zahlung“ (Combo), „Bezahlt am“, „Preis (€)“, „Bezahlt (€)“, bei mehreren Sitzen
    „Gesamt“ (Zeile 121–147). Die Felder gelten über `SeatBulkEdit` für alle gewählten Buchungen (Zeile 55–61);
    „Bezahlt (€)“ ist nur aktiv, wenn bezahlt ist (Zeile 330–357). Ohne Bearbeitungsmodus ist alles gesperrt.
20. Die Buchungstabelle der Event-Verwaltung hat eigene Spalten für Zahlung, gezahlten Betrag und Bezahldatum
    (`EventEditController` Zeile 571–617). `BookingTree` zeigt den Zahlstatus als Text (Zeile 93). Der
    Konfliktdialog zeigt `paymentStatus`, `paidAmount`, `paymentDate` lesbar an (`ConflictList` Zeile 328–333).

**Folgetickets mit Bezug**

21. KARV-145/KARV-160 sehen bisher eine Kasse an der Buchung vor; nach diesem Spec hängt sie an der Zahlung.
22. KARV-140 verschiebt dieselbe Buchung samt allen Feldern (`BookingMove`, `takeSnapshot`, Zeile 259–262); KARV-200 braucht die Zahlung als Ausgleich.
23. Das Spec zu KARV-144 vermerkt für KARV-199/KARV-145, dass das Wiederherstellen Buchungen samt Zahlungen entfernt
    (Abschnitt „Für die Folgetickets vermerkt“).

## Betrachtete Wege

**Wann eine Buchung bezahlt ist** (Maintainer, 02.12.2026)

- *A: bezahlt, sobald es eine Zahlung gibt* (wie heute). Kein neuer Zustand; ein offener Rest zeigt sich nur als
  Warnung.
- *B: bezahlt, wenn die Summe den Preis deckt.* **Gewählt.** Teilweise bezahlt und Erstattung offen sind orange wie
  reserviert; es gibt keine neue Farbe. Die Warnung `SEA-020` bleibt (Maintainer).
- Eine Karte zu 0 € mit Nachnamen gilt ohne Zahlung als bezahlt und zeigt „Freikarte“ (Maintainer).

**Wo die Zahlungen hängen** (Maintainer, 02.12.2026)

- *Am Einkauf* über mehrere Karten: bildet den Vorgang ab, braucht aber eine eigene Einheit unter dem Event, eine
  Verteilung auf die Sitze für Farben und offene Beträge ohnehin, und jede Änderung an einer einzelnen Karte müsste den
  Einkauf nachziehen. Verworfen; als Idee KARV-226.
- *An der Buchung, mit Verteilung beim gemeinsamen Bezahlen.* **Gewählt.**

**Wo das gemeinsame Bezahlen stattfindet** (Maintainer, 02.12.2026)

- *Eigener Dialog „Gemeinsam bezahlen…“* neben dem bestehenden: zwei Wege für dasselbe. Verworfen.
- *Das Feld „Bezahlt“ im bestehenden Dialog wird eine Tabelle.* **Gewählt** (Vorschlag des Maintainers).

**Wie gespeichert wird** (Maintainer, 09.12.2026)

- *A: Liste `payments` an der Buchung, ersetzt die drei Felder, gemeinsamer Umstieg.* **Gewählt.** Ein Modell an
  einer Stelle; Verschieben, Storno und Vorstellungswechsel nehmen die Zahlungen mit. Neu ist das Zusammenführen je
  Zahlung über ihre Kennung.
- *B: Die alten Felder bleiben die erste Zahlung, eine Liste nur für weitere.* Hält v1.1 für Buchungen mit einer
  Zahlung offen, aber nur bis KARV-145 (danach trägt jede Zahlung eine Kasse, und Events mit Kassen sind für v1.1
  gesperrt). Bis dahin zwei Orte für Zahlungen und Sonderfälle in jeder Summe. Verworfen.
- *C: Jede Zahlung eine eigene Einheit unter dem Event.* Kein Zusammenführen von Listen, aber Tausende kleiner
  Dateien im gemeinsamen Ordner, und Buchung und Zahlungen müssten über zwei Arten von Einheiten zusammengehalten
  werden (Storno, Wiederherstellen, Konflikte). Verworfen.

**Wie v1.1 gesperrt wird** (Entscheidung des Autors, zur Prüfung)

- *Nur das Merkmal `payments` am Event-Kopf* wie `cashRegisters` (KARV-144): gemeinsamer Umstieg je Event, ein
  Rechner mit v1.1 rechnet keinen Kassenabgleich mit fehlenden Buchungen. Allein reicht es nicht: Ist der Kopf beim
  Speichern gesperrt oder wartet er, schreibt `HeadRequires` ihn nicht mit, die Buchungen aber doch; und im
  gemeinsamen Ordner kann eine Buchung vor dem Kopf ankommen. In beiden Lücken sähe v1.1 eine bezahlte Buchung als
  offen.
- *Nur `requires` an jeder Buchung mit Liste:* schließt beide Lücken, aber v1.1 sähe die gesperrten Buchungen grau und
  rechnete Kassenabgleich und Statistik ohne sie, also falsch (derselbe Grund wie in KARV-144).
- *Beides, und zwar für alles, was 1.2 schreibt.* **Gewählt** (Entscheidung des Autors, zur Prüfung): Der Kopf
  sperrt das Event als Ganzes; `requires` an der Buchung schützt die einzelne Buchung in den Lücken, bis der Kopf das
  Merkmal trägt. Das Speichern wird nie abgelehnt, nur weil der Kopf gerade nicht geschrieben werden kann (der Verkauf
  an der Kasse geht vor).
  Beides gilt nicht nur für Buchungen mit Zahlungen, sondern für jede Buchung, die 1.2 schreibt, und für jedes Event,
  in dem 1.2 etwas schreibt. Grund (Prüfrunde 7): 1.2 schreibt auch eine Buchung ohne Zahlung ohne
  `"paymentStatus":"NONE"`. v1.1 hält ein fehlendes Feld und `"NONE"` für verschieden, sähe also die Gruppe „Zahlung“
  als geändert und könnte bei einem Konflikt eine eigene Barzahlung hinter „Deren“ in den Vermerk schieben. Kein
  Inhalt, den 1.2 geschrieben hat, darf deshalb von v1.1 zusammengeführt werden.

## Entwurf

### Begriffe

- **Zahlung:** ein Eintrag der Liste `payments` einer Buchung: Kennung, Betrag in Cent (negativ heißt Erstattung),
  Zahlungsart (`CASH`, `CARD` oder `TRANSFER`), Datum.
- **Zahlung ohne Betrag:** gibt es nur aus dem Bestand (umgewandeltes v1.1 ohne `paidAmount`, siehe „Speicherung“).
  Ihr Betrag ist der geltende Preis der Buchung, wie heute bei `paidAmount = null`. Neue Zahlungen haben immer einen
  Betrag.
- **Zahlung über 0 €:** gibt es aus dem Bestand (eine Karte zu 0 €, die in v1.1 auf eine Zahlart gesetzt wurde,
  `paidAmount = 0`). Sie ist erlaubt und zählt wie jede Zahlung. Neu anlegen lässt sie sich nicht (siehe Dialog).
- **Gezahlt:** Summe der Beträge aller Zahlungen der Buchung (0 ohne Zahlung), eine Zahlung ohne Betrag mit dem
  geltenden Preis.
- **Offen:** Preis minus gezahlt (`getEffectivePrice()` minus gezahlt). Positiv: es fehlt etwas; negativ: es ist zu
  erstatten.
- **Freikarte:** reserviert (Nachname), geltender Preis 0, keine Zahlung. Das gilt auch, wenn der Preis 0 aus dem
  Standardpreis der Vorstellung kommt: Vorstellungen und ihr Standardpreis werden festgelegt, bevor verkauft wird,
  und eine Vorstellung mit Standardpreis 0 € hat zunächst nur Freikarten (Maintainer, 09.12.2026). Was mit solchen
  Buchungen geschieht, wenn der Standardpreis später geändert wird, regelt KARV-225.

### Modell

1. Neue Klasse `model/Payment` mit `id` (Text, nicht leer), `amount` (`Integer`, Cent, `null` = Zahlung ohne Betrag), `method` (`PaymentStatus`, nie
   `NONE`), `date` (`LocalDate`, darf `null` sein), dazu `UnknownFields` wie jede Modellklasse (damit KARV-145 die
   Kasse ergänzen kann und spätere Felder erhalten bleiben). `copy()` für eine tiefe Kopie; `equals`/`hashCode` nach
   Wert (für `TicketEdits.Values` und Vergleiche). Keine Oberflächenklassen.
2. `Booking` bekommt `List<Payment> payments` (gespeichert als `payments`, leer = fehlt im JSON). Die drei alten
   Felder werden nicht mehr geschrieben (siehe „Speicherung“).
3. Abgeleitet, nicht gespeichert (`@JsonIgnore`):
   - `getPaidCents()`: gezahlt nach Begriff, ohne Zahlung `0`. **Achtung:** bisher `null` für unbezahlt; alle Aufrufer
     (Ausgangslage 4, 14, 18, 19, 20) sind anzupassen.
   - `getOpenCents()`: Preis minus gezahlt.
   - `isPaid()`: reserviert oder mit Zahlung, und offen = 0; dazu die Freikarte. Genauer: `(!payments.isEmpty() &&
     open == 0) || (isReserved() && getEffectivePrice() == 0 && payments.isEmpty())`. Eine Buchung ohne Nachnamen
     mit Zahlungen, deren Summe den Preis deckt, ist bezahlt (wie heute; `SEA-007` warnt).
   - `isFreeTicket()`: Freikarte nach Begriff.
   - `getPaymentMethods()`: die Zahlungsarten der Zahlungen in der Reihenfolge ihres ersten Auftretens, ohne
     Wiederholung; für die Anzeige („Bar + Karte“).
   - `getLastPaymentDate()`: das späteste Datum der Zahlungen.
   - `getStatus()`: `SOLD`, wenn `isPaid()`; sonst `RESERVED`, wenn reserviert **oder mit mindestens einer Zahlung**;
     sonst `FREE`. Teilweise bezahlt und Erstattung offen sind damit orange, auch ohne Nachnamen. Ohne diese Ergänzung
     gälte eine teilweise bezahlte Buchung ohne Namen als frei, ihre Daten als Reste (`hasLeftovers`), und ein
     Neuverkauf des Sitzes verwürfe die Zahlung (`clearLeftovers`).
   - Diese Ableitungen hängen vom Preis und damit von der Vorstellung als Elternteil ab. Kopien ohne Elternteil
     (`Booking.copy()`, `BookingSync.preview`, die Stände in `EventMerge`) rechnen mit Preis 0; dort dürfen `isPaid()`
     und `getStatus()` nichts entscheiden. Der Umsetzer prüft diese Aufrufer und gibt der Kopie wo nötig die
     Vorstellung oder den Preis mit.
4. `getPaymentStatus()`/`getPaymentStatusProperty()` bleiben nur als Anzeige- und Kompatibilitätsweg, wenn der
   Umsetzer sie braucht: `NONE` ohne Zahlung, die Art der einzigen Art bei einer Zahlungsart. Gespeichert wird nichts
   davon. Ob die Methoden bleiben oder verschwinden, entscheidet der Umsetzer (siehe „Der Umsetzung überlassen“).
5. `hasData()` zählt eine nicht leere Liste als Daten; `copyFrom` kopiert die Liste tief; `clearCustomerData` und
   `clearLeftovers` leeren sie.
6. Änderungen an Zahlungen laufen über eine Stelle im Modell (Erweiterung von `SaleDates` oder eine neue Klasse
   `model/Payments`), nicht über Setter, die Jackson beim Laden ruft:
   - `addPayment(booking, method, amount, date)`: neue Kennung (UUID), Datum Vorgabe heute.
   - `payRest(booking, method, today)`: eine Zahlung über den offenen Rest; nichts, wenn offen ≤ 0.
   - `changeOnlyMethod(booking, method)`: nur bei genau einer Zahlung, ändert ihre Art.
   - `removeAll(booking)`, `remove(booking, id)`, `change(booking, id, …)`.
   - `distribute(bookings, entries, today)`: siehe „Gemeinsam bezahlen“.
   - Das Reservierungsdatum setzt `SaleDates` weiter wie heute. Die Regeln zu `paidAmount` und `paymentDate` in
     `SaleDates` entfallen bis auf eine: Ändert sich der geltende Preis einer Buchung mit einer Zahlung ohne Betrag,
     bekommt diese vorher den bisherigen Preis als Betrag (heute dieselbe Regel für `paidAmount`, Ausgangslage 6).
7. `Presentation.changePrice` bleibt wie heute (KARV-225 ändert es).

### Gemeinsam bezahlen (Verteilung)

Gilt im Dialog bei mehr als einem gewählten Sitz.

1. Die Kasse trägt eine oder mehrere neue Zahlungen ein (Art, Betrag, Datum). Beträge müssen positiv sein; eine
   Erstattung geht nur im Dialog eines einzelnen Sitzes.
2. Beim Anwenden werden die Buchungen mit offenem Rest > 0 sortiert: zuerst die mit Sitz (`seatId` gesetzt) nach
   `Booking.PLACE_ORDER`, bei gleichem Platz nach Kennung; danach die ohne Sitz nach Kennung. (`PLACE_ORDER` allein
   stellte Buchungen ohne Platz nach vorn; die Bestuhlung wird nicht gebraucht.) Die Offen-Beträge werden mit dem
   Preis gerechnet, den der Dialog im selben Schritt setzt.
3. Die Zahlungen werden in der Reihenfolge der Tabelle verteilt: Jede füllt die Reste der Buchungen der Reihe nach;
   reicht sie für eine Buchung nicht, bekommt diese den Teil, und die nächste Zahlung setzt dort fort. Eine Buchung
   kann so mehrere Zahlungen bekommen; jede Teilzahlung ist eine eigene Zahlung mit eigener Kennung und dem Datum der
   eingetragenen Zeile.
4. Ist die Summe der neuen Zahlungen größer als die Summe der offenen Reste, lehnt der Dialog das Anwenden ab
   (Meldung im Dialog: „Es sind nur … offen.“). Ist sie kleiner, bleiben die letzten Buchungen mit offenem Rest.
5. Buchungen mit offen ≤ 0 bekommen nichts.
6. Der Dialog zeigt unter der Tabelle, wie verteilt wird, sobald Beträge eingetragen sind („A-3 Bar 15,00 · … · A-6
   Bar 5,00 + Karte 10,00“), und über der Tabelle „bezahlt … von …“ für die Auswahl.

### Oberfläche

**Dialog „Sitz verkaufen…“ / „Ausgewählte Sitze verkaufen… (n)“** (`SeatDetailPopup`, `SeatBulkEdit`)

- Die Zeilen „Zahlung“, „Bezahlt am“ und „Bezahlt (€)“ entfallen. An ihre Stelle tritt, unter „Preis (€)“ und
  „Gesamt“, ein Block „Zahlungen“: Tabelle mit den Spalten Datum, Art, Betrag (€) und einem Knopf zum Entfernen je
  Zeile; darunter „Zahlung hinzufügen“ und rechts der Stand.
- **Ein Sitz:** Die Tabelle zeigt die Zahlungen der Buchung, alle bearbeitbar. „Zahlung hinzufügen“ legt eine Zeile
  mit Art Bar, heutigem Datum und dem offenen Rest an (bei offen ≤ 0 mit leerem Betrag). Der Stand rechts lautet
  mit den Texten der Spalte „Stand“ („Frei“, „Reserviert“ ohne Zahlung, „Noch X offen“, „X zu erstatten“, „Bezahlt“,
  „Freikarte“) und folgt Preis und Tabelle beim Tippen. Eine Zahlung
  ohne Betrag rechnet dabei schon mit dem bisherigen Preis, sobald der Preis im Dialog geändert wird (dieselbe Regel
  wie beim Anwenden, Modell 6). Dieselbe Regel gilt, wenn „Meinen Wert übernehmen“ die Gruppe „Preis“ setzt; dieser
  Weg läuft nicht über `SaleDates`, sondern über `StoreEventRepository.applyGroup`/`applyFields`, und dort wird die
  Regel angewendet.
- **Mehrere Sitze:** Über der Tabelle „bezahlt X € von Y €“ für die Auswahl (Summe gezahlt und Summe der Preise).
  Anzeige und Vorschlag rechnen wie das Anwenden schon mit einem im Dialog geänderten Preis.
  Die Tabelle beginnt leer und nimmt nur neue Zahlungen auf (siehe „Gemeinsam bezahlen“). „Zahlung hinzufügen“
  schlägt als Betrag die Summe der offenen Reste über 0 der Auswahl vor (zu erstattende Beträge werden nicht
  gegengerechnet), abzüglich der schon eingetragenen neuen Zahlungen
  (bei 0 oder weniger leer). Vorhandene Zahlungen einzelner Sitze ändert man im Dialog des einzelnen Sitzes. Der
  Betrag einer gemeinsamen Zahlung ist nicht an die Grenze eines Kartenpreises (`MAX_PRICE_CENTS`) gebunden; seine
  Obergrenze ist die Summe der offenen Reste. Die Teilbeträge nach der Verteilung liegen ohnehin unter jedem Preis.
- Eine neue Zahlung und eine Zahlung, deren Betrag geändert wird, braucht einen Betrag ungleich 0 (Art und Datum
  einer Zahlung über 0 € aus dem Bestand lassen sich ändern); sonst zeigt die Zeile den Fehler wie andere
  abgelehnte Eingaben (`InputFeedback`), und „Anwenden“ übernimmt nichts. Eine Zahlung über 0 € oder ohne Betrag aus
  dem Bestand bleibt, solange ihr Betrag nicht geändert wird; eine Zahlung ohne Betrag zeigt den geltenden Preis und
  bleibt ohne Betrag, wenn nur Art oder Datum geändert werden.
- Ohne Bearbeitungsmodus ist der Block gesperrt wie heute die übrigen Felder.
- Später (KARV-145) kommt eine Spalte Kasse dazu.

**Spalten der Kartentabelle** (`TicketColumn`, `TicketTableController`) **und der Buchungstabelle der Event-Verwaltung**
(`EventEditController`)

- „Zahlungsstatus“ heißt „Zahlungsart“ und zeigt „Offen“ (keine Zahlung), „Freikarte“, eine Art oder mehrere mit
  „ + “ verbunden. Bearbeiten (Combo mit Offen, Bar, Karte, Überweisung):
  - Offen gewählt: alle Zahlungen entfernen; bei mehr als einer Zahlung vorher Rückfrage („Alle n Zahlungen von …
    entfernen?“).
  - Eine Art gewählt, keine Zahlung: `payRest`. Ist offen 0 (Freikarte, oder freier Sitz zu 0 €), geschieht nichts;
    die Tabelle meldet „Nichts zu bezahlen“.
  - Eine Art gewählt, genau eine Zahlung und offen = 0: deren Art ändern (Fehlgriff korrigieren, so wie heute).
  - Eine Art gewählt, genau eine Zahlung und noch etwas offen: `payRest` mit der gewählten Art; die vorhandene Zahlung
    bleibt unverändert. Die Kasse erfasst so den Rest, ohne die erste Zahlung umzubuchen (Beispiel: Karte 15 €,
    Preis 18 €, „Bar“ gewählt → Karte 15 € und Bar 3 €). Das verfeinert die Entscheidung vom 02.12.2026 („bei genau
    einer Zahlung ändert ein Wechsel deren Art“), die einen voll bezahlten Sitz vor Augen hatte (Entscheidung des
    Autors, zur Prüfung).
  - Genau eine Zahlung und etwas zu erstatten, oder mehr als eine Zahlung: Die Zelle bleibt bearbeitbar, die Auswahl
    bietet aber nur „Offen“ an (alle Zahlungen entfernen, bei mehr als einer mit Rückfrage); Tooltip „Arten in den
    Sitzdetails ändern“.
  - Den Rest mit derselben Art zu erfassen, die die einzige Zahlung schon hat (Karte 15 €, Preis 18 €, wieder
    „Karte“), geht nur im Dialog: Die Auswahl derselben Art löst keine Änderung aus.
- „Bezahlt (€)“ zeigt die Summe (leer ohne Zahlung); bearbeitbar nur bei genau einer Zahlung (ändert deren Betrag).
  Leer oder 0 wird abgelehnt wie im Dialog (`InputFeedback`); ein negativer Betrag ist erlaubt (Erstattung).
- „Bezahlt am“ zeigt das späteste Datum; bearbeitbar nur bei genau einer Zahlung.
- Neue Spalte „Stand“, nur in der Kartentabelle (gruppier- und sortierbar wie die übrigen, KARV-193): „Frei“,
  „Reserviert“ (keine Zahlung), „Noch X offen“ (mindestens eine Zahlung), „X zu erstatten“, „Bezahlt“, „Freikarte“.
  Ob sie standardmäßig sichtbar ist, entscheidet der Umsetzer. Der Stand im Dialog nutzt dieselben Texte.
- Eine Zelle ändert wie heute genau eine Buchung (`TicketTableController.commit`, `EventEditController`); eine
  Bearbeitung mehrerer Zeilen auf einmal gibt es in den Tabellen nicht und kommt nicht dazu. Mehrere Sitze bezahlt
  man über den Dialog „Ausgewählte Sitze verkaufen…“.
- Gruppieren und Sortieren nach „Zahlungsart“ (heute `natural(PaymentStatus.class)`, `TicketColumn` Zeile 42) gehen
  nach dem angezeigten Text.

**Saalansicht:** keine Änderung außer der neuen Bedeutung von `getStatus()`. Die Legende „Reserviert“ steht künftig
auch für teilweise bezahlt und Erstattung offen; ob ihr Text sich ändert, entscheidet die Umsetzung. `BookingTree`
zeigt den Text der Spalte „Stand“, bei Zahlungen mit den Arten dahinter („Bezahlt (Bar + Karte)“, „Reserviert“).

**Konfliktdialog** (`ConflictList`): Zahlungen werden lesbar gezeigt („Bar 15,00 € am 14.12.2026“, ohne Betrag
„Bar, Preis der Buchung, am …“), je Zahlung eine Zeile.

**Weitere Stellen, die die alten Felder lesen:** `TicketEdits.Values` (Zeile 33–39) vergleicht künftig eine tiefe
Kopie der Liste, damit eine reine Zahlungsänderung als „selbst geändert“ gilt; `Booking.dataLabels` (Zeile 376) nennt „Zahlung“, wenn
die Liste nicht leer ist.

### Rechnungen

- `BookingTotals.of`: `paid` zählt Buchungen mit `isPaid()` (neue Definition). `revenueCents` ist die Summe aller
  Zahlungen aller Buchungen, auch teilweise bezahlter (das Geld ist eingenommen).
- `paidCents(bookings, method)`: Summe der Beträge aller Zahlungen dieser Art, unabhängig davon, ob die Buchung
  bezahlt ist; Erstattungen mindern sie. `paidCount(bookings, method)`: Anzahl der **Buchungen** mit mindestens einer
  Zahlung dieser Art, deren Betrag ≥ 0 ist oder die die umgewandelte Zahlung `"v1"` ist (so zählt jede Buchung aus
  v1.1 wie bisher einmal, auch mit einem negativen `paidAmount`). Eine Buchung, die nur eine Erstattung dieser Art
  hat, zählt dort nicht.
- Kassenabgleich (`CashReconciliationView.fxml`, Spalte „Anzahl Karten“), sein Export (CSV „Anzahl“) und das PDF:
  Soll und Anzahl Karten je Zahlungsart wie oben. Die Spalte bleibt „Anzahl Karten“. Eine Karte, die bar und mit
  Karte bezahlt wurde, zählt in beiden Zeilen. Die Zeile „Gesamt“ zählt deshalb nicht die Summe der Zeilen, sondern
  die Buchungen mit mindestens einer gezählten Zahlung, jede einmal; ohne geteilte Zahlungen ist das dieselbe Zahl
  wie heute. Die Patchnotes nennen das unter „Geändert“.
- Hinweis in der Rückfrage zum Storno und zum Löschen des Namens (`CancelAction.paymentHint`, heute über
  `totals.paid()` und `revenueCents()`): Er erscheint, sobald eine der Buchungen mindestens eine Zahlung hat, nennt die
  Zahl der Buchungen mit Zahlungen und die Summe ihrer Zahlungen („Davon 2 mit Zahlungen (zusammen 45,00 €) … – an
  die Rückzahlung denken.“). Eine Freikarte ohne Zahlung löst ihn nicht aus; eine teilweise bezahlte Buchung schon,
  denn der Storno löscht ihre Zahlungen.
- Die übrigen Aufrufer von `BookingTotals.of` (`EventOverviewController`, `SelectionHint`) übernehmen die neue
  Bedeutung ohne eigene Änderung.
- Statistik: verkaufte Sitze = `isPaid()`, Einnahmen = Summe aller Zahlungen. Den Kommentar in `StatisticsController`
  anpassen.

### Folgen für den Bestand

Die neue Bedeutung von „bezahlt“ (Maintainer, 02.12.2026) ändert bei unverändertem Bestand aus v1.1 genau zwei Fälle.
Beide sind gewollt; die Patchnotes nennen sie.

- **Bezahlt, aber der gezahlte Betrag weicht vom Preis ab** (der Preis wurde nach dem Bezahlen geändert; v1.1 hält
  den Betrag fest und warnt mit `SEA-020`): bisher rot, künftig orange mit „Noch X offen“ oder „X zu erstatten“. Er
  zählt nicht mehr zu den bezahlten Sitzen; Soll und Einnahmen bleiben gleich.
- **Reserviert mit Preis 0 € ohne Zahlart:** bisher orange, künftig rot als Freikarte und unter den bezahlten Sitzen.
  Soll, Anzahl je Zahlungsart und Einnahmen bleiben gleich.

Eine Karte zu 0 €, die in v1.1 auf eine Zahlart gesetzt wurde, bleibt rot und behält ihre Zahlung über 0 €, damit die
Anzahl je Zahlungsart im Kassenabgleich gleich bleibt.

Mit der neuen Bedeutung von „bezahlt“ ändern sich für unveränderten Bestand auch die Prüfregeln: `SEA-004` (abgeholt,
nicht bezahlt) erscheint neu bei abgeholten Buchungen des ersten Falls und entfällt bei abgeholten Freikarten des
zweiten; `SEA-013` wird nicht mehr ausgegeben.

Kundenanzeige (`SelectionSummary`) und Auswahlhinweis (`SelectionHint`) zeigen wie heute den Preis der Karten, auch
bei teilweise bezahlten Sitzen; den offenen Rest zeigen Tabelle und Dialog.

### Speicherung

**Format**

```json
"payments": [
  { "id": "3f2c…", "amount": 1500, "method": "CARD", "date": "2026-12-14" },
  { "id": "9a1b…", "amount": 300,  "method": "CASH", "date": "2027-01-09" }
]
```

- `payments` fehlt, wenn die Liste leer ist.
- `paymentStatus`, `paidAmount`, `paymentDate` werden nicht mehr geschrieben. Ihre Namen bleiben vergeben (sie werden
  aus älteren Daten gelesen) und dürfen nicht wiederverwendet werden; `JsonKeysTest` und die Liste in
  `docs/decisions.md` werden angepasst.
- `amount` fehlt bei einer Zahlung ohne Betrag.
- `ContentRules`: Die bisherige Regel bleibt: Ein unbekannter `paymentStatus` sperrt die Einheit, auch wenn daneben
  eine gültige Liste steht (die Prüfung läuft wie heute auf dem rohen Inhalt;
  `FormatSamplesTest.futureSampleKeepsFieldsAndLocksExactly`). Neu dazu: Die Bauform der Liste ist strikt, damit kein Rückfall eine Zahlung still verliert oder falsch
  liest. Gesperrt wird die Buchungs-Einheit (SYS-009), wenn `payments` vorhanden, nicht `null` und kein Array ist;
  ein Eintrag kein Objekt ist; `id` fehlt, kein Text oder leer ist oder in der Liste doppelt vorkommt; `amount`
  vorhanden, nicht `null` und keine ganze Zahl im Bereich von `int` ist; `date` vorhanden, nicht `null` und kein
  Datum im Format `JJJJ-MM-TT` ist; `method` kein Name eines Werts von `PaymentStatus` außer
  `NONE` ist (heute `CASH`, `CARD`, `TRANSFER`; abgeleitet aus `PaymentStatus.values()` wie die bestehende Regel, also
  auch `NONE`, eine Zahl, `null` oder fehlend sperren). `STRICT_FIELDS`, die Javadoc und der Fingerabdruck (`rulesId`, Fassung
  `gate-2`) werden angepasst.
- `FormatGuardTest`: `Payment` kommt zu den gespeicherten Klassen; `PaymentStatus` behält alle vier Werte.

**Lesen des Bestands (v1.1 und älter)**

- Hat eine Buchung keine `payments` (fehlend, `null` oder `[]` gelten gleich) und einen Zahlstatus ungleich `NONE`, wird daraus genau eine Zahlung: Art =
  `paymentStatus`, Betrag = `paidAmount` (fehlt er oder ist er `null`, wie in allen Beispieldaten: eine Zahlung ohne
  Betrag), Datum = `paymentDate`. Ein `payments` mit `null` oder `[]` entfernt die Umwandlung (fehlend). Zahlstatus
  `NONE` oder fehlend: keine Zahlung. **In jedem Fall** entfernt die Umwandlung alle drei alten Schlüssel, auch
  `"paymentStatus":"NONE"`, das v1.1 an jede Buchung mit Daten schreibt. Sie kommen zusätzlich in die Liste der
  verbrannten Namen in `@JsonIgnoreProperties` von `Booking` (wie bei `Seat`, `JsonKeysTest.BURNED`), damit sie nie
  in `UnknownFields` landen (sonst wäre `hasData()` über `unknown.hasValues()` wahr).
- **Die Kennung dieser Zahlung ist fest:** `"v1"`. Zwei Rechner, die dieselbe alte Buchung umwandeln und dann je eine
  Zahlung hinzufügen, haben so dieselbe erste Zahlung; das Zusammenführen verdoppelt sie nicht.
- **Die Umwandlung ist eine reine Umformung des JSON** und braucht weder Modell noch Preis der Vorstellung. Es gibt sie
  genau einmal (in `repository/`, Name der Umsetzung überlassen), und jede Stelle, die den Inhalt einer Buchung liest,
  vergleicht oder zusammenführt, wendet sie vorher an:
  - das Lesen ins Modell (`UnitMapper.readUnit` und jeder andere Weg über `treeToValue`, auch
    `StoreEventRepository.applyFields`/`applyGroup`/`restoreFields` und `readBooking`, das beim „Wiederherstellen“
    im Konfliktdialog eine weichende, möglicherweise alte Version liest). Die Liste der Wege steht in
    `ArchitectureGuardTest.KNOWN`; `rebuild`, `StateRestorer.restore`, `LiveUpdates.rebase` und
    `LiveValidator.issuesBefore` lesen nur eigene Bytes von 1.2, die Umwandlung schadet dort aber nicht;
  - der Vergleich, ob eine Einheit geschrieben werden muss (`UnitMapper.comparable`/`sameAsModel`), und der Vergleich,
    ob eine Einheit lokal geändert ist (`StoreEventRepository.localChanges`). Beide übergehen `requires` an der Buchung,
    wie `docs/decisions.md` es für den Kopf festhält („Comparisons for 'changed locally' ignore `requires` on the
    head“);
  - das Zusammenführen und die Umzugsregeln, siehe „Normalform in den Strategien“;
  - die Ausschnitte gespeicherter Konfliktvermerke (siehe „Zusammenführen“).
- **Normalform in den Strategien:** Für die Konfliktstrategien der Buchungen ist die Umwandlung Teil einer
  Normalform: umwandeln, ein erfülltes `requires` entfernen, innerhalb jeder Zahlung fehlende und `null`-Felder
  gleich darstellen. Sie sortiert die Liste nicht: Die Reihenfolge entsteht durch Anhängen und Zusammenführen (siehe
  dort); zwei Listen mit denselben Zahlungen in anderer Reihenfolge gelten als verschieden, was höchstens eine
  zusätzliche Zusammenführung ohne Konflikt kostet. Die Normalform wird auf **jeden** Buchungsinhalt angewendet, den eine Strategie sieht, und zwar
  einmal beim Eintritt (über den `ConflictInput` der Buchungs-Einheiten): Basis, „Meine“, „Deren“, die Stände der
  Kette (`withBaseFromChain`), der Strecke, der Umzugsspur (`moves`, `trail`) und der Geschwister-Einheiten. Damit
  vergleichen auch `BookingFate.cancelled` (`sameContent`, `sameExceptPlace`), `BookingPolicy.parkedUnchanged`,
  `contentChange`, `transfer` und `PolicyRules.sameContent` gleiche Inhalte als gleich, auch wenn ein Stand von v1.1
  und der andere von 1.2 stammt. `requires` entsteht erst an den Ausgaben (Ergebnis und Zusatz-Änderungen, siehe
  „Sperre für v1.1“).
- Beim Laden wird nichts geschrieben. Eine umgewandelte, sonst unveränderte Buchung ist für den Vergleich gleich ihrem
  gespeicherten Stand und wird nicht geschrieben. Geschrieben wird eine alte Buchung erst, wenn jemand sie ändert; dann
  im neuen Format mit `requires`. Der Event-Kopf bekommt sein Merkmal schon beim ersten Speichervorgang (siehe
  „Sperre für v1.1“).

**Alte Felder neben einer Liste**

- Trägt eine Buchung `payments` und zugleich alte Felder, gilt die Liste, und die Umwandlung verwirft die alten
  Felder. Der Fall entsteht regulär nicht: v1.1 kann eine Buchung mit Liste nicht beschreiben, weil sie `requires`
  trägt (siehe „Sperre“); er bleibt für Daten von Hand. Eine eigene Warnung gibt es dafür nicht.
- Das weicht bewusst von der Regel „das alte Feld gewinnt“ (`docs/decisions.md`, „Forward-compatible data format“)
  ab: Die alten Felder können nur einen Teil der Zahlungen ausdrücken, ein Vorrang verlöre die übrigen. Der neue
  Abschnitt in `docs/decisions.md` nennt die Ausnahme.

**Sperre für v1.1**

- Neues Merkmal `Requires.PAYMENTS = "payments"`, in `Requires.KNOWN`. Es heißt: Dieser Inhalt hat das Zahlungsformat
  von 1.2 (Liste statt `paymentStatus`); auch eine Buchung ohne Zahlung hat es, weil ihr `"paymentStatus":"NONE"`
  fehlt.
- **An der Buchung:** Jede Buchungs-Einheit, die 1.2 schreibt, trägt `requires: ["payments"]`, mit und ohne Liste.
  Ein Rechner mit v1.1 sperrt so jede von 1.2 geschriebene Buchung für sich, auch wenn ihn der Kopf noch nicht
  erreicht hat, und führt keine Kette zusammen, deren Spitze sie ist. Unveränderte Buchungen aus v1.1 werden nicht neu
  geschrieben und bleiben ohne Merkmal. Einzige Ausnahme: `SyncService.resetToLastReadable` schreibt den letzten
  lesbaren Inhalt roh zurück; ist das ein Inhalt im Format von v1.1, bleibt er ohne `requires`. Das ist unschädlich,
  weil der Inhalt dann vollständig im alten Format ist. Das Merkmal steht nicht im Modell (`UnknownFields` verwirft ein erfülltes
  `requires` schon heute); es entsteht an **jeder** Stelle, die einen Buchungsinhalt in den Versionsspeicher schreibt:
  - im Speicherweg (`UnitMapper`), wobei der Vergleich, ob geschrieben werden muss, es auf beiden Seiten gleich
    behandelt;
  - in jeder Auflösung einer Buchungs-Einheit (`BookingPolicy`, `BookingFate`): im Ergebnis, in jeder Zusatz-Änderung
    (`extra`, auch geparkte Buchungen und Zusatz-Einheiten beim Doppelverkauf). Wie `EventHeadPolicy` am Kopf nimmt
    die Strategie ein erfülltes `requires` vorher aus jedem Stand, den sie sieht (Normalform, siehe „Lesen des
    Bestands“), damit es weder als unbekanntes Feld von einer Seite übernommen wird (`FieldMerge.withUnknownFields`)
    noch Vergleiche verfälscht; ein unbekanntes Merkmal bleibt stehen, und die Auflösung wartet wie heute.
    `requires` wird nie per JSON von einer Einheit in eine andere kopiert (`docs/decisions.md`, „Forward-compatible
    data format“).
- **Am Event-Kopf:** Der Kopf bekommt das Merkmal beim ersten Speichervorgang eines Rechners mit 1.2, der für das
  Event etwas schreibt (eine beliebige Einheit des Events, auch nur eine Löschung wie beim Storno), gleich ob das
  Event Zahlungen hat. `HeadRequires.adjust` braucht dafür keine Buchungsinhalte. **Anders als bei `cashRegisters`
  wird der Kopf allein wegen `payments` nicht geschrieben:** Ein Speichern ohne Änderung schreibt weiter nichts
  (`FormatSamplesTest`, `docs/decisions.md`, „Release steps“). Das Merkmal wird **nie entfernt**. Folge: Ein Event,
  in dem ein Rechner mit 1.2 etwas gespeichert hat, ist für v1.1 gesperrt. Das ist der gemeinsame Umstieg, den 1.2
  ohnehin verlangt (wie KARV-144 für Events mit Kassen); die Buchungen selbst werden dabei nicht neu geschrieben.
- Reihenfolge: Trägt der Kopf nach dem Speichervorgang irgendein Merkmal, steht er vor den übrigen Einheiten; ans
  Ende kommt er nur, wenn er ein Merkmal verliert und danach keines trägt (`HeadRequires.ordered`, heute nur für
  `cashRegisters`). Wartet der Kopf oder ist seine Kette nur im Format gesperrt, schreibt `HeadRequires` ihn wie heute
  nicht mit, und die Buchungen werden trotzdem geschrieben. Ist der Inhalt des Kopfs zu neu, scheitert das Speichern
  wie heute ganz (`UnitMapper.requireWritableAncestors`, SYS-009).
- **Verbleibende Lücke:** Bis ein Rechner mit 1.2 das Event wieder speichert, kann eine von 1.2 geschriebene Buchung
  unter einem Kopf ohne Merkmal stehen: nach einem wartenden Kopf, oder wenn eine Auflösung im Versionsspeicher (ohne
  Speicherweg) die erste Buchung des Events im neuen Format erzeugt; ebenso, solange der Kopf auf dem Weg durch den
  gemeinsamen Ordner ist. Ein Rechner mit v1.1 sieht diese Buchungen dann gesperrt (grau, Hinweis
  `LockedBookingsNotice`) und rechnet Kassenabgleich und Statistik ohne sie; als unbezahlt zeigt er sie nicht, und er
  kann sie weder überschreiben noch zusammenführen. Das wird hingenommen: Jeder Speichervorgang eines Rechners mit
  1.2 im Event schließt die Lücke, und im Betrieb speichert jede Kasse laufend.
- Ändert ein Rechner mit v1.1 eine Buchung, die 1.2 gleichzeitig geschrieben hat, führt v1.1 seine verlorene Version
  nicht zusammen (gesperrte Kette). Sie geht nicht verloren: Nach dem Update dieses Rechners führt 1.2 sie wie jede
  eigene verlorene Version zusammen, mit der Normalform.
- Stellen, die heute fest auf `cashRegisters` geschrieben sind und mitgeändert werden:
  - `Requires.with` setzt und entfernt ein Merkmal in einer Menge, statt das Array durch genau einen Eintrag zu
    ersetzen.
  - `HeadRequires.carries`/`with` bekommen das Merkmal als Parameter; die Regeln für `cashRegisters` bleiben
    unverändert. Der Kopf kann beide Merkmale tragen.
  - `EventHeadPolicy.resolve`: Das Ergebnis trägt jedes Merkmal, das eine der beiden Seiten trägt (Vereinigung), nicht
    nur `cashRegisters`.
  - `StoreEventRepository.cashRegistersPending`/`headCarriesRequires` fragen ausdrücklich nach `cashRegisters`; ein
    Kopf, der nur `payments` trägt, lässt keine Kassen als unterwegs gelten.

**Zusammenführen** (`FieldGroups`, `FieldMerge`, `BookingPolicy`, `BookingFate`)

- Die Gruppe `payment` umfasst künftig das Feld `payments`; die alten Felder entfallen aus der Gruppe. Basis, „Meine“
  und „Deren“ werden vorher umgewandelt (siehe „Lesen des Bestands“), auch wenn eine Seite von v1.1 stammt.
- **Die Regel je Zahlung liegt in `FieldMerge` selbst**, nicht nur in `mergeBooking`: `FieldGroups` kennzeichnet
  `payments` als Liste mit Schlüssel `id`, und `FieldMerge.merge` vergleicht eine solche Gruppe je Eintrag. Damit gilt
  sie für jeden Aufrufer, der Buchungen zusammenführt: `BookingPolicy.mergeBooking`, `unchangedTaken` (aus
  `ruleFour`), `carryOnto`, `sameArrival`, `BookingFate` (`carry`, `toCopy`) und `PolicyRules`. Auch
  `FieldMerge.introducedByConflict`/`fieldsOf` kennen die Gruppen `payment:<id>` und vergleichen dort nur diese eine
  Zahlung, auf umgewandelten Ständen.
- Die Regel je Zahlung gilt nur zwischen Ständen mit derselben Buchungskennung. Wechselt die Kennung auf derselben
  Sitz-Einheit (Storno und Neuverkauf, `BookingCancellation` vergibt eine neue Kennung), entscheidet wie heute
  `BookingFate`; Zahlungen verschiedener Buchungen werden nie über die gleiche Kennung `"v1"` gleichgesetzt.
- Vergleich je Zahlung über `id` gegen die Basis:

  | Basis | Meine | Deren | Ergebnis |
  |---|---|---|---|
  | fehlt | neu | fehlt | Meine |
  | fehlt | fehlt | neu | Deren |
  | fehlt | neu | neu, gleich | einmal |
  | fehlt | neu | neu, verschieden | Deren, Konflikt |
  | da | unverändert | unverändert | Basis |
  | da | geändert | unverändert | Meine |
  | da | unverändert | geändert | Deren |
  | da | gleich geändert | gleich geändert | einmal |
  | da | verschieden geändert | verschieden geändert | Deren, Konflikt |
  | da | entfernt | unverändert | entfernt |
  | da | unverändert | entfernt | entfernt |
  | da | entfernt | entfernt | entfernt |
  | da | entfernt | geändert | Deren, Konflikt |
  | da | geändert | entfernt | entfernt, Konflikt |

  „Geändert“ heißt: Der Eintrag ist als JSON-Objekt verschieden, unbekannte Felder eingeschlossen; ein fehlendes Feld
  und `null` gelten innerhalb einer Zahlung als gleich (wie auf oberster Ebene in `FieldMerge`). Bei jedem Konflikt
  gilt im Ergebnis „Deren“, wie es `FieldConflict` heute voraussetzt (Javadoc `FieldMerge.Result`, Anzeige in
  `ConflictList`, `isAdopted`, `introducedByConflict`). Auch eine Zahlung, die „Meine“ geändert und „Deren“ entfernt
  hat, ist also zunächst entfernt; der Vermerk trägt die eigene Fassung, und „Meinen Wert übernehmen“ stellt sie
  wieder her. So geht keine Zahlung verloren, ohne dass der Rechner, der aufgelöst hat, es im Konfliktdialog sieht.
- Reihenfolge des Ergebnisses: die Zahlungen der Basis in ihrer Reihenfolge, dann alle neuen beider Seiten nach Datum
  (ohne Datum zuletzt), bei gleichem Datum nach Kennung. So ergeben beide Rechner dieselbe Liste, gleich von welcher
  Seite sie zusammenführen, und `PolicyRules.equal` erkennt sie als gleich.
- **Konflikte je Zahlung:** Jede strittige Zahlung wird ein eigener `FieldConflict` mit der Gruppe `payment:<id>`.
  Der Ausschnitt hat die Form `{"payments":[<die eine Zahlung>]}`, für „entfernt“ `{"payments":[]}`. Mehrere
  strittige Zahlungen ergeben mehrere Einträge im Vermerk.
- **„Meinen Wert übernehmen“** (`ConflictActions.takeMyValue`, `StoreEventRepository.applyGroup`, `isAdopted`) setzt
  bei einer Gruppe `payment:<id>` nur diese eine Zahlung: ersetzt sie in der Liste, fügt sie am Ende an, wenn sie
  fehlt, oder entfernt sie, wenn der eigene Ausschnitt leer ist. Die übrigen Zahlungen bleiben. „Übernommen“ ist die
  Gruppe, wenn die Zahlung in der Buchung dem eigenen Ausschnitt gleicht. `applyGroup` darf `payment:<id>` nicht als
  Feldnamen behandeln.
- **Alte Vermerke:** Ein gespeicherter Vermerk mit der Gruppe `payment` und Ausschnitten aus `paymentStatus`,
  `paidAmount`, `paymentDate` wird beim Lesen wie eine Buchung umgewandelt und gilt als Vermerk der Gruppe
  `payment:v1`. Die Umwandlung greift an einer Stelle beim Lesen der Vermerke aus `ConflictLedger`, bevor
  `ConflictList` und `ConflictActions` (`fieldOf`, `isAdopted`, `takeMyValue`) sie sehen; sonst passte
  `payment:v1` nicht zum gespeicherten Gruppennamen `payment`. Sie selbst liegt wie die übrige Umwandlung in
  `repository/`; die Stelle in `store/` ruft sie nicht auf, sondern bekommt die Vermerke schon umgewandelt.
- **Koppelregel** (Ausgangslage 10): **entfällt** (Entscheidung des Autors, zur Prüfung). Sie gab es, weil eine
  bezahlte Buchung nach dem Zusammenführen mit einem fremden Preis rot blieb, obwohl der Betrag nicht passte. Mit der
  neuen Bedeutung von „bezahlt“ zeigt das Ergebnis den Unterschied selbst: Der Sitz wird orange, Tabelle und Dialog
  zeigen „Noch X offen“ oder „X zu erstatten“, und `SEA-020` warnt. Nachrechnen ließe sie sich auch nicht mehr, weil
  der Vergleich auf JSON den Standardpreis nicht kennt und eine Zahlung ohne Betrag den Preis meint.
  `BookingPolicy.PAID_STATUSES`, `paidAtOwnPrice`, `amountDiffersFromPrice` und ihre Tests entfallen mit ihr; die
  Javadoc der `BookingPolicy` (Regel 4) und `docs/decisions.md` („payment and price coupled“) werden nachgezogen.
- **Doppelverkauf** desselben Sitzes auf zwei Rechnern (gleiche Buchungskennung): Die Kundendaten sind wie heute
  strittig. Zahlungen mit eigener Kennung bleiben beide ohne eigenen Konflikt erhalten, die Buchung zeigt dann „X zu
  erstatten“; das ist gewollt, keine Zahlung darf verschwinden. Ausnahme: Stammen beide Seiten von v1.1, haben beide
  die Zahlung `"v1"`. Gleiche bleiben einmal, verschiedene ergeben einen Konflikt, und „Deren“ gilt, wie heute.
- Umzüge (KARV-93, KARV-140): Die Zahlungen gehören zum Inhalt der Buchung und ziehen mit. An der Umzugsspur ändert
  sich nichts; die Zusammenführungen der Umzugsregeln (`BookingFate`) nutzen die Regel je Zahlung wie oben.

### Prüfungen

- `SEA-004` (abgeholt, nicht bezahlt): mit dem neuen `isPaid()`.
- `SEA-007` (bezahlt ohne Nachnamen): bei jeder Buchung mit mindestens einer Zahlung und ohne Nachnamen, auch bei
  einer Teilzahlung. Text: „&1 hat Zahlungen, aber keinen Nachnamen.“
- `SEA-013` (Bezahldatum ohne Zahlung): wird nicht mehr ausgegeben, bleibt reserviert.
- `SEA-016` (Zahlung ohne Datum): je Zahlung ohne Datum (kommt aus altem Bestand). Neuer Text: „Bei &1 hat eine
  Zahlung (&2) kein Datum.“ (&2: Art und Betrag).
- `SEA-018` (Datum in der Zukunft): gilt weiter für Reservierungs- und Abholdatum mit dem heutigen Text, dazu je
  Zahlung. Für Zahlungen nennt `&2` die Zahlung: „Zahlung (Art, Betrag) vom TT.MM.JJJJ“; ob dafür der heutige Text
  reicht oder ein eigener Wortlaut nötig ist, entscheidet die Umsetzung.
- `SEA-019` (Reihenfolge): Reservierung ≤ früheste Zahlung; Abholung ≥ früheste Zahlung. Eine Nachzahlung nach der
  Abholung ist erlaubt.
- `SEA-020` (gezahlter Betrag weicht ab): wenn es mindestens eine Zahlung gibt und gezahlt ≠ Preis. Text bleibt.
- Neu `SEA-021` (Warnung, kein Fehler: v1.1 hat `paidAmount` in der Tabelle ohne Grenze angenommen, und ein Fehler
  sperrte nach dem Update das Speichern des ganzen Events): Betrag einer Zahlung außerhalb ±`MAX_PRICE_CENTS` („Bei &1 hat eine Zahlung keinen gültigen
  Betrag (&2).“). Ein Betrag 0 und eine Zahlung ohne Betrag sind kein Fehler (Bestand); der Dialog verhindert, dass neue
  entstehen.
- Confluence „Plausibilitätsprüfungen“ und die Tabelle der Codes in `docs/usage.md` nachziehen.

### Tests

- `PaymentTest`/`BookingTest`: Ableitungen (gezahlt, offen, `isPaid` in allen Fällen der Begriffe, Freikarte,
  Erstattung, ohne Nachnamen), `copyFrom`, `clearCustomerData`, `hasData`.
- Änderungsweg: `payRest`, `changeOnlyMethod`, Entfernen, Verteilung (genau, zu wenig, zu viel, gemischte Reste,
  bezahlte Sitze übersprungen, Ohne Platz am Ende, neuer Preis im selben Schritt).
- Lesen: Bestand mit und ohne `paidAmount`, mit `paidAmount = 0` bei Preis 0, `NONE`, alte Felder neben Liste; feste
  Kennung `"v1"`; Umwandlung ohne Vorstellung (gleiches Ergebnis im Mapper, im Vergleich und im Zusammenführen); keine
  Einheit wird beim Speichern ohne Änderung geschrieben; eine Zahlung ohne Betrag bekommt beim Ändern des Preises den
  bisherigen Preis.
- Zusammenführen: alle Zeilen der Tabelle, dazu zwei Rechner wandeln dieselbe alte Buchung um und zahlen je einmal
  nach (Ergebnis: drei Zahlungen, nicht vier), eine Seite von v1.1 mit alten Feldern, beide Seiten von v1.1,
  Doppelverkauf. Je Zahlung auch über `unchangedTaken`, `carryOnto`, `sameArrival` und `BookingFate` (etwa: Basis
  `[v1]`, Auflösung `[v1,Y]`, „Meine“ `[v1,Y,M]`, „Deren“ `[v1,T]` behält Y). Konfliktvermerk je Zahlung samt
  `introducedByConflict`, „Meinen Wert übernehmen“ lässt die übrigen Zahlungen stehen, alter Vermerk der Gruppe
  `payment`.
- Normalform: Umzugs- und Parkregeln (`BookingFate.cancelled`, `parkedUnchanged`, `contentChange`, `transfer`) mit
  einer Spur oder Kette im v1.1-Format und Seiten mit `requires` entscheiden wie bei gleichen Inhalten.
- Sperre: `requires` an jeder von 1.2 geschriebenen Buchung, mit und ohne Zahlung, im Speicherweg und in jeder
  Auflösung samt Zusatz-Änderungen (auch: eine Seite entfernt alle Zahlungen, die andere fügt eine hinzu; beide Seiten
  von v1.1); eine unveränderte Buchung aus v1.1 wird nicht geschrieben; Kopf bekommt das Merkmal beim ersten
  Speichervorgang, der im Event etwas schreibt (auch ohne Zahlungen, auch nur ein Storno), ohne Buchungen neu zu
  schreiben; ein Speichern ohne Änderung schreibt auch den Kopf nicht; nie entfernt; Reihenfolge mit einem und zwei
  Merkmalen; wartender Kopf (Buchung trotzdem geschrieben, mit `requires`); Kopf mit zu neuem Inhalt (Speichern
  scheitert wie heute); `EventHeadPolicy` mit Vereinigung; `cashRegistersPending` bei einem Kopf nur mit `payments`; ein Rechner
  mit dem Stand 1.1 (Schutztests aus KARV-136/KARV-144) sperrt Event und Buchung.
- `ContentRules`: jeder Fall der strikten Bauform sperrt die Einheit.
- `BookingTotals`, Kassenabgleich-Zahlen, Statistik: geteilte Zahlung, Erstattung, teilweise bezahlt.
- `FormatSamplesTest`: Die Beispieldaten 1.0.1 bis 1.1.2 zeigen dieselben Summen wie vorher und schreiben beim Laden
  nichts. Die beiden Fälle unter „Folgen für den Bestand“ kommen dort nicht vor und werden mit eigenen Daten geprüft.
- `BookingValidator`: geänderte und neue Codes.
- `JsonKeysTest`, `FormatGuardTest` angepasst.

### Dokumentation und Patchnotes

- `docs/decisions.md`: neuer Abschnitt „Payments per booking (KARV-199)“ (Liste, Kennung `"v1"`, Merkmal `payments`,
  Zusammenführen je Zahlung, Bedeutung von bezahlt); Liste der vergebenen Namen. Er nennt die zwei bewussten
  Ausnahmen von „Rules for new fields“: Die Liste gewinnt gegen die alten Felder, und Zahlungsdaten stehen nur noch im
  neuen Feld (gedeckt durch `requires`).
- `ConflictList.GROUP_LABELS`: Bezeichnung für `payment:<id>` („Zahlung“ mit Art, Betrag und Datum).
- `FormatSampleGenerator`: Das Beispiel für 1.2 (`docs/decisions.md`, „Release steps“) enthält Buchungen mit
  geteilter Zahlung, mit Erstattung und mit `requires`.
- `docs/usage.md`: Bezahlen, geteilt zahlen, Erstattung, Farben, Spalten, Codes; dazu die Beschreibung des
  Kassenabgleichs (heute Zeile 228–229, „number of seats (paid / reserved / total)“, schon jetzt falsch) nach der
  Spalte „Anzahl Karten“ und der Zeile „Gesamt“.
- `docs/architecture.md`, `docs/structure.md` (neue Klassen), `docs/testing.md`.
- `patchnotes.md` 1.2.0 Neu (vorläufig): „Eine Buchung kann mehrere Zahlungen haben, etwa bar und mit Karte; im
  Dialog „Sitz verkaufen…“ lassen sie sich einzeln erfassen, für mehrere Sitze auch gemeinsam. Ein Sitz ist erst
  rot, wenn er ganz bezahlt ist.“ Unter „Geändert“ die zwei Fälle aus „Folgen für den Bestand“, die Zählung der
  Spalte „Anzahl Karten“ im Kassenabgleich und dass sich die Zahlungsart nicht mehr für mehrere Sitze auf einmal
  setzen lässt. Unter „Wichtig“ als Tatsache, nicht als Aufforderung: „Ein Event, in dem mit 1.2 gespeichert wurde,
  lässt sich mit 1.1 nicht mehr bearbeiten.“ Das gilt unabhängig vom Hinweis aus KARV-144, der nur Events mit Kassen
  betrifft; steht dort schon ein gemeinsamer Satz, wird er auf beide Fälle erweitert.

### Für die Folgetickets vermerkt

- **KARV-145/KARV-160:** Die Kasse wird ein Feld der Zahlung (`Payment`), nicht der Buchung. Die Beschreibung von
  KARV-160 ist entsprechend anzupassen. Die umgewandelte Zahlung `"v1"` hat keine Kasse und zählt zur Kasse ihrer
  Vorstellung.
- **KARV-149/KARV-173:** Eine Erstattung bei Preisänderung oder Platzwechsel ist eine negative Zahlung an der Buchung;
  eine Erstattung beim Storno ist ein Eintrag am Event, weil die Buchung danach nicht mehr besteht. Beide müssen im
  Kassensturz zusammenpassen.
- **KARV-200:** Nachzahlung oder Erstattung über `addPayment`.
- **KARV-225:** Option „alle übernehmen“ macht bezahlte Buchungen mit abweichendem Preis orange.
- **Wiederherstellen** (Ausgangslage 23): bleibt in diesem Spec unverändert; mit KARV-145 neu entscheiden.

## Der Umsetzung überlassen

- Ob `getPaymentStatus()`/`getPaymentStatusProperty()`/`getPaidAmount()` als abgeleitete Anzeige bleiben oder alle
  Aufrufer umgestellt werden.
- Ob die Änderungswege in `SaleDates` oder einer neuen Klasse liegen.
- Name und Ort der einen JSON-Umwandlung in `repository/`, solange alle unter „Lesen des Bestands“ genannten Stellen
  sie nutzen und Setter beim Laden keine Seiteneffekte bekommen.
- Wie `requires` an der Buchung beim Schreiben entsteht und im Vergleich behandelt wird, solange es an jeder von 1.2
  geschriebenen Buchung steht und eine unveränderte Buchung nicht neu geschrieben wird. Der rohe Vergleich
  (`UnitMapper.sameAsModel`) soll `requires` schon im Inhalt aus dem Modell berücksichtigen, damit eine unveränderte,
  von 1.2 geschriebene Buchung nicht bei jedem Speichern den Rundlauf über `comparable` braucht
  (`saveBookingsImmediately` ist standardmäßig an).
- Gestaltung der Tabelle im Dialog (Breiten, Eingabe von Art und Datum, Tastatur), solange sie dem Entwurf vom
  02.12.2026 entspricht; ob die Zeile zur Verteilung immer oder nur bei mehreren Zahlungen erscheint.
- Ob die Spalte „Stand“ standardmäßig sichtbar ist.
- Wie die bestehenden Tests umgestellt werden, die `setPaymentStatus`, `setPaidAmount` und `setPaymentDate` nutzen
  (168 Aufrufe in 34 Testdateien): über die neuen Änderungswege oder eine Hilfe nur für Tests. Setter, die
  Jackson beim Laden ruft, gibt es dafür nicht.
- Wortlaut der Rückfrage bei „Offen“ und der Meldungen im Dialog.

## Abnahme

1. An einer Buchung lassen sich im Dialog des Sitzes mehrere Zahlungen mit eigener Art, eigenem Betrag und eigenem
   Datum anlegen, ändern und entfernen; eine negative Zahlung ist eine Erstattung.
2. Ein Sitz ist rot genau dann, wenn er mindestens eine Zahlung hat und deren Summe seinem Preis gleicht, oder als
   Freikarte (Nachname, Preis 0, keine Zahlung). Sonst ist er orange, wenn er einen Nachnamen oder eine Zahlung hat,
   und grün, wenn keins von beiden. Tabelle und Dialog zeigen „Noch X offen“, „X zu erstatten“, „Freikarte“.
3. Vier gewählte Sitze zu 15 €, im Dialog Bar 50 € und Karte 10 €: Drei Sitze tragen Bar 15 €, der vierte in
   Platzreihenfolge Bar 5 € und Karte 10 €; alle sind rot. Mit Bar 50 € allein bleibt der vierte orange mit 10 € offen.
   Mehr als offen lässt sich nicht anwenden.
4. In der Tabelle legt die Wahl „Bar“ bei einer unbezahlten Buchung eine Zahlung über den offenen Rest an. Bei genau
   einer Zahlung und nichts offen ändert sie deren Art; bei Karte 15 € und Preis 18 € kommt Bar 3 € dazu, und die
   Kartenzahlung bleibt. Bei mehreren Zahlungen oder etwas zu erstatten bietet die Zelle nur „Offen“ an. „Offen“
   entfernt alle Zahlungen, bei mehreren nach Rückfrage.
5. Kassenabgleich: Eine Buchung zu 18 € mit Karte 15 € und Bar 3 € erhöht das Soll Karte um 15 € und das Soll Bar um
   3 €; eine Erstattung von 3 € bar senkt das Soll Bar um 3 €.
6. Die Beispieldaten 1.0.1 bis 1.1.2 zeigen nach dem Laden in Kassenabgleich, Statistik und Saalplan dieselben Zahlen
   und Farben wie mit v1.1.2, und Laden und anschließendes Speichern ohne Änderung schreiben keine Version. Die zwei
   Fälle unter „Folgen für den Bestand“ verhalten sich wie dort beschrieben; eine Karte zu 0 € mit Zahlart aus v1.1
   bleibt rot, zählt wie bisher und lässt das Event speichern.
7. Zwei Rechner fügen derselben Buchung gleichzeitig je eine Zahlung hinzu: Nach dem Abgleich tragen beide Rechner
   beide Zahlungen, ohne Konflikt. Bei einer alten Buchung mit einer Zahlung entstehen drei Zahlungen, nicht vier.
   Ändern beide dieselbe Zahlung verschieden, nennt der Konfliktdialog diese Zahlung, und „Meinen Wert übernehmen“
   ändert nur sie.
8. Jede Buchung, die 1.2 schreibt, trägt `requires: ["payments"]`, mit und ohne Zahlung, auch wenn sie aus einer
   Auflösung im Versionsspeicher stammt. Nach dem ersten Speichervorgang eines Rechners mit 1.2, der im Event etwas
   schreibt, trägt der Event-Kopf das Merkmal (gegebenenfalls neben `cashRegisters`), ohne dass Buchungen neu
   geschrieben werden; ein Rechner mit 1.1 sperrt Event und Buchungen (SYS-009) und führt keine von 1.2 geschriebene
   Buchung zusammen. Wartet der Kopf dabei, wird die Buchung trotzdem gespeichert und ist für 1.1 gesperrt.
9. Eine Buchungs-Einheit mit unbekannter Zahlungsart oder kaputter Bauform in `payments` wird gesperrt.
10. Alle Tests grün; die Prüfregeln liefern die Codes wie unter „Prüfungen“.

## Prüfvermerk

**Runde 1, 09.12.2026:** 2 kritisch, 6 groß (beide Prüfer zusammen, teils doppelt), 10 klein. Behoben:

- Umwandlung alter Zahlungen ohne `paidAmount` brauchte den Preis der Vorstellung, den Vergleich und Zusammenführen
  nicht kennen: jetzt eine reine JSON-Umformung mit „Zahlung ohne Betrag“, an allen Lese-, Vergleichs- und
  Zusammenführstellen.
- Karten zu 0 € mit Zahlart aus v1.1 ergaben eine Zahlung über 0 € und einen Fehler, der das Speichern sperrt: Betrag
  0 ist im Bestand erlaubt, der neue Fehlercode prüft nur die Grenzen.
- Farbwechsel im Bestand: als gewollte Folgen benannt („Folgen für den Bestand“), Anti-Ziel und Abnahme angepasst.
- „Meinen Wert übernehmen“ ersetzte die ganze Gruppe: Konflikte und Übernehmen jetzt je Zahlung, alte Vermerke
  umgewandelt.
- Lücken der Sperre (gesperrter Kopf, Empfangsreihenfolge): zusätzlich `requires` an jeder Buchung mit Liste.
- Fest auf `cashRegisters` geschriebene Stellen (`Requires.with`, `EventHeadPolicy`, `cashRegistersPending`) genannt.
- Kleine Befunde eingearbeitet: Fallliste des Zusammenführens, Bauform der Liste in `ContentRules`, Vorgabe und
  Anzeige bei mehreren Sitzen, Anzahl ohne Erstattungen, Mehrfachauswahl in der Tabelle, weitere Aufrufer,
  Doppelverkauf, Ausnahme von „das alte Feld gewinnt“, Ableitung des Kopfmerkmals ohne Durchsicht aller Buchungen.

**Runde 2, 09.12.2026 (neues Paar):** 0 kritisch, 4 groß (zu drei Themen, teils doppelt), 9 klein. Behoben:

- `requires` an der Buchung entstand nur im Speicherweg, nicht in Auflösungen des Versionsspeichers, und konnte beim
  Zusammenführen als unbekanntes Feld von einer Seite übernommen werden: jetzt in jeder Auflösung samt
  Zusatz-Änderungen aus der Liste abgeleitet, vorher aus allen Seiten genommen.
- Der Kopf bekam sein Merkmal nur, wenn eine Buchung mit Liste geschrieben wurde: jetzt aus dem Modell bei jedem
  Speichervorgang des Events (ein Event mit Zahlungen); die verbleibende Lücke bis zum nächsten Speichern ist benannt
  und begründet.
- Die Regel je Zahlung galt nur in `mergeBooking`: jetzt in `FieldMerge` selbst, für alle Aufrufer (`unchangedTaken`,
  `carryOnto`, `sameArrival`, `BookingFate`, `PolicyRules`) und für `introducedByConflict`; Bauform des Ausschnitts
  festgelegt.
- Kleine Befunde eingearbeitet: Fall „alte Felder neben Liste“ vereinfacht (die Umwandlung verwirft sie; die Warnung
  entfällt, der Fehlercode für Beträge rückt auf `SEA-021`), Reihenfolge des Kopfs mit zwei Merkmalen, Kopien ohne
  Vorstellung, nachzuziehende Doku zur Koppelregel, Doppelverkauf zweier v1.1-Seiten.

**Runde 3, 09.12.2026 (neues Paar):** 0 kritisch, 3 groß, 10 klein. Nach drei Runden endet die Prüfung; der
Maintainer entscheidet über die großen Befunde (`.github/CONTRIBUTING.md`, „Spec-Prüfung“, Abbruch). Der Autor hat
für alle drei einen Vorschlag eingearbeitet, den kein Prüfer mehr gelesen hat:

1. Der Kopf wäre wie bei `cashRegisters` auch bei einem Speichern ohne Änderung allein wegen des Merkmals geschrieben
   worden (gegen Abnahme 6, `FormatSamplesTest`, „Release steps“). Vorschlag: Für `payments` kommt das Merkmal nur
   dazu, wenn der Vorgang ohnehin eine Einheit des Events schreibt.
2. Die Tabellenzeile „Meine geändert, Deren entfernt → Meine, Konflikt“ widersprach dem Vertrag von `FieldConflict`
   („Deren“ gilt). Vorschlag: auch hier gilt „Deren“ (entfernt), der Vermerk trägt die eigene Fassung, „Meinen Wert
   übernehmen“ stellt sie wieder her.
3. Der Hinweis beim Storno (`CancelAction.paymentHint`) hing an der Zahl bezahlter Buchungen; teilweise bezahlte
   fielen heraus, obwohl der Storno ihre Zahlungen löscht. Vorschlag: Hinweis, sobald eine Buchung eine Zahlung hat.

Kleine Befunde eingearbeitet: fehlend gleich `null` innerhalb einer Zahlung; bisherige Regel für `paymentStatus` in
`ContentRules` bleibt; Preisregel auch in der Vorschau des Dialogs und beim Übernehmen der Gruppe „Preis“;
`SEA-021` nur als Warnung (alte Beträge ohne Grenze); offene Reste über 0 als Vorgabe; `GROUP_LABELS`,
`FormatSampleGenerator`, Ausnahmen in `docs/decisions.md`.

Der Maintainer hat am 09.12.2026 entschieden, die Prüfung über drei Runden hinaus fortzusetzen, bis keine Runde mehr
Kritisches oder Großes findet.

**Runde 4, 09.12.2026 (neues Paar):** 0 kritisch, 2 groß, 10 klein. Die Vorschläge aus Runde 3 hat kein Prüfer
beanstandet. Behoben:

- Die Normalform (Umwandlung, ohne erfülltes `requires`) galt nur für Basis, „Meine“ und „Deren“; Vergleiche mit
  Kette, Strecke, Umzugsspur und Geschwistern hätten gleiche Inhalte als verschieden gesehen: jetzt für jeden Stand,
  den eine Buchungsstrategie sieht.
- Die Tabellenregel „genau eine Zahlung: Art ändern“ hätte bei offenem Rest die erste Zahlung umgebucht (der Fehler,
  den das Spec beheben soll): Art ändern nur, wenn nichts offen ist; sonst kommt eine Zahlung über den Rest dazu, bei
  zu Erstattendem ist die Zelle gesperrt.
- Kleine Befunde eingearbeitet: Texte der Spalte „Stand“ und nur in der Kartentabelle; Betrag in der Tabelle;
  `"v1"` zählt immer in „Anzahl“; `SEA-007` bei jeder Zahlung ohne Namen; `BookingTree` zeigt den Stand; Freikarte
  und Zahlung über 0 € in Tabelle und Dialog; Patchnotes als Tatsache; `date` und Zahlenbereich in `ContentRules`;
  Zeilenangaben der Ausgangslage.

**Runde 5, 09.12.2026 (neues Paar):** 0 kritisch, 2 groß (nur der Gegenprüfer; der Umsetzer fand nichts Großes),
12 klein. Behoben:

- Die Mehrfachauswahl in den Tabellen beschrieb eine Bearbeitung mehrerer Zeilen, die es nicht gibt: gestrichen; eine
  Zelle ändert wie heute eine Buchung.
- Freikarte bei Standardpreis 0 vor dem Festlegen des Preises: Der Maintainer hat am 09.12.2026 entschieden, dass
  Vorstellung und Standardpreis vor dem Verkauf festgelegt werden und ein Standardpreis von 0 € Freikarten bedeutet.
  Die Regel bleibt; Begründung unter „Begriffe“, das spätere Ändern des Standardpreises regelt KARV-225.
- Kleine Befunde eingearbeitet: Texte des Stands im Dialog, Sortierung der Verteilung über `Booking.PLACE_ORDER`,
  Zahlung ohne Betrag bleibt ohne Betrag bei Änderung von Art oder Datum, leere Liste neben alten Feldern,
  `Payment.equals` und tiefe Kopie in `TicketEdits.Values`, Umstellung der Tests der Umsetzung überlassen, Folgen für
  `SEA-004`/`SEA-013`, Randbedingung zum Modell, abgebrochener Satz in den Patchnotes.

**Runde 6, 09.12.2026 (neues Paar):** 0 kritisch, 2 groß (je einer), 9 klein. Behoben:

- Die Spalte „Zahlungsart“ war bei mehreren Zahlungen zugleich gesperrt und sollte „Offen“ mit Rückfrage anbieten:
  jetzt bleibt sie bearbeitbar und bietet dann nur „Offen“ an; Abnahme 4 angeglichen.
- Der Kassenabgleich hat keine Zeile „Anzahl Sitze“, und seine Spalte heißt „Anzahl Karten“: Sie zählt jetzt
  Buchungen mit einer Zahlung der Art, „Gesamt“ jede Buchung einmal; Patchnotes und `docs/usage.md` genannt.
- Kleine Befunde eingearbeitet: Buchungen ohne Sitz am Ende der Verteilung; gleiche Art bei offenem Rest nur im
  Dialog; Storno zählt als schreibender Vorgang; feste Reihenfolge neuer Zahlungen beim Zusammenführen; alte
  Schlüssel immer entfernt und verbrannt; Abnahme 2 genauer; `SEA-004` bei Freikarten; verlorene Versionen von v1.1;
  Kundenanzeige zeigt den Preis.

**Runde 7, 09.12.2026 (neues Paar):** 0 kritisch, 1 groß (Gegenprüfer; der Umsetzer fand nichts Großes), 10 klein.
Behoben:

- v1.1 hält ein fehlendes `paymentStatus` und `"NONE"` für verschieden. Eine von 1.2 geschriebene Buchung ohne
  Zahlung sähe für v1.1 wie eine Änderung der Zahlung aus, und eine Auflösung durch v1.1 konnte eine eigene
  Barzahlung hinter „Deren“ in den Vermerk schieben (Anti-Ziel). Jetzt trägt jede von 1.2 geschriebene Buchung
  `requires`, und der Kopf wird beim ersten schreibenden Speichervorgang mit 1.2 gesperrt, auch ohne Zahlungen.
  Damit führt v1.1 keinen Inhalt von 1.2 mehr zusammen.
- Kleine Befunde eingearbeitet: Zahlungsart für mehrere Sitze auf einmal als Nicht-Ziel und in den Patchnotes;
  Texte für `SEA-016`/`SEA-018`; Art der Kopfsperre in Abnahme 8 und Tests; `paidAmount: null`, `payments: []`;
  `requires` im rohen Vergleich; Zahl der Testdateien (34); Obergrenze einer gemeinsamen Zahlung; Meldung bei
  offen 0; Normalform sortiert nicht; Zahlungen verschiedener Buchungen nie über `"v1"` gleichgesetzt.
- Nicht belegt: ob `BookingFate` jeden Wechsel der Buchungskennung vor `FieldMerge` abfängt; das Spec verlangt es
  jetzt ausdrücklich.

**Runde 8, 09.12.2026 (neues Paar):** 0 kritisch, 0 groß, 10 klein. **Die Prüfung ist damit beendet** (auf Anweisung
des Maintainers über die drei Runden der `CONTRIBUTING.md` hinaus fortgesetzt, bis keine Runde mehr Kritisches oder
Großes ergab). Eingearbeitet: Ziel zur Sperre nachgezogen; unbekannter `paymentStatus` sperrt auch neben einer
Liste; gültige Zahlarten aus `PaymentStatus.values()`; Ort der Umwandlung alter Vermerke; Preisregel bei „Meinen
Wert übernehmen“ in `applyFields`; „Frei“ im Stand des Dialogs; Anzeige bei mehreren Sitzen mit geändertem Preis;
`SEA-018` bleibt für Reservierungs- und Abholdatum; `readBooking` und `localChanges` genannt;
`resetToLastReadable` als Ausnahme der Sperre.

Nicht belegt (über alle Runden): das Verhalten von v1.1.2 zur Laufzeit beim Empfang von Buchungen mit `requires`
und eines Kopfs mit zwei Merkmalen (nur am Code von `release/1.1.0` und den Tags nachvollzogen); ob `BookingFate`
jeden Wechsel der Buchungskennung vor `FieldMerge` abfängt; die Laufzeit des Rundlaufs über `comparable` für
unveränderte Buchungen aus v1.1 bei großen Events; welcher Rechner im gemeinsamen Ordner eine Gabelung auflöst.

Vom Autor entschieden, zur Prüfung durch den Maintainer: Koppelregel entfällt; Sperre über Kopf und Buchung; der Kopf
sperrt jedes Event beim ersten Speichern mit 1.2, das etwas schreibt, und jede von 1.2 geschriebene Buchung trägt
`requires`; die Spalte „Zahlungsart“ ändert bei offenem Rest nicht die Art, sondern ergänzt eine Zahlung; „Anzahl
Karten“ im Kassenabgleich zählt eine geteilt bezahlte Karte in jeder ihrer Zahlungsarten; die Zahlungsart lässt sich
nicht mehr für mehrere Sitze auf einmal setzen.

Nicht belegt: Reihenfolge, in der Nextcloud Dateien ausliefert; Verhalten von v1.1.2 beim Empfang von Buchungen mit
`requires` und eines Kopfs mit zwei Merkmalen (nur am Code überlegt); ob die App `saveEvent` im Betrieb auch ohne
Änderung aufruft.

**Freigabe:** vom Maintainer am 09.12.2026 im Gespräch, samt den oben genannten Entscheidungen des Autors.
