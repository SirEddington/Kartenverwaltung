# Usage guide

State: release 1.1.0. The application is in German; button and menu names below are quoted as they appear on screen.

## Starting

1. Start *Kartenverwaltung – Eltviller Carneval Verein*. A loading view ("Bestand wird geladen …") appears while
   the data and, if configured, the shared folder are read.
2. **"Wer verkauft?"** – choose or type the operator name. It is mandatory and is stored in every saved version
   (visible in restore points and conflicts). "Beenden" or closing the dialog quits the app.
3. The main menu offers **Abrechnung**, **Kartenverkauf**, **Verwaltung** and **Einstellungen**.

If the application is already open on this computer, a second start shows an error and stops (SYS-010).

## Typical setup order

```
Verwaltung → Hallen-Verwaltung → hall + seating plan
Verwaltung → Event-Verwaltung  → event + presentations (hall, seating plan, price)
Kartenverkauf                  → sell
Abrechnung                     → reconcile cash, statistics, export
```

## Halls and seating plans (*Verwaltung → Hallen-Verwaltung*)

1. **"+ Neue Halle"**, then edit the hall details: name, description, hall width and height in cm.
2. **Hall objects** ("+ Hallenobjekt hinzufügen"): stage, bar, doors etc. as rectangle or other shapes with position,
   size, color and an optional text (size, alignment, rotation; "Text automatisch").
3. **Seating plans** ("+ Bestuhlung hinzufügen"): a hall can have several, e.g. a theater and a gala layout.
   - **"+ Reihe"** adds a table row with a letter, start point, angle, table rotation, table gap and an optional
     aisle after *n* tables.
   - **"Reihe füllen…"** creates the tables of a row with a given number of seats per table, table width and
     height and seat diameter (default 50 × 320 cm, seat 45 cm). The sizes become the seating plan's defaults for
     tables and seats added later one by one.
   - Seats are circles and have only a diameter. They are spread in equal sections along the table, so the spacing
     stays the same where two tables meet; a seat's center lies its radius + 5 cm beside the table edge.
   - With one or more rows selected, the row panel also sets **table width, table height and seat diameter** and the
     **table labels** for all tables of these rows ("verschieden" marks differing values).
   - Table labels work like hall object texts ("Text automatisch", size, alignment, rotation). The rotation counts
     from the table axis, and the label never stands upside down.
   - Tables and seats can be added, deleted, positioned manually ("Position zurücksetzen" returns to the automatic
     layout), and marked with a category or as wheelchair place.
   - Tables stay in the order they were created; a table number is only a label, so changing it (even to a
     duplicate, which blocks saving) never moves the table. **"Nummern neu vergeben"** renumbers tables by their place.
4. **"Speichern"** (or the save shortcut). Validation errors appear in the footer and block saving.
   Overlaps and parts outside the hall appear as warnings and do not block saving:

   | Code | Warning |
   |---|---|
   | `HLL-003` | Two hall objects partly overlap |
   | `HOB-005` | A hall object reaches beyond the edge of the hall |
   | `TBL-007` | A table (plate or seats) reaches beyond the edge of the hall |
   | `SPL-004` | Two tables overlap (plates or seats) |
   | `SPL-005` | A table partly overlaps a hall object |

   Up to 1 cm counts as touching, and something lying fully inside another object (a lectern on the stage) does not
   count. Intended overlaps (e.g. a door on the wall) are harmless, and warnings right after adding a row or object are
   expected until it is moved into place.

Changing or deleting a seating plan that presentations use never deletes a booking with data: bookings whose seat
disappeared are kept as **"Ohne Platz"** (unassigned).

## Events and presentations (*Verwaltung → Event-Verwaltung*)

1. **"+ Neues Event"** or **"+ Als Vorlage verwenden"** (copy of an existing event).
2. **"+ Vorstellung hinzufügen"** for each show: name, date, time, description, hall, seating plan and
   **"Standardpreis (€)"**.
3. Switching the seating plan of a presentation with bookings opens a dialog that shows which bookings will lose
   their seat.
4. **"Archiviert"** removes an event from the sales selection; accounting shows it only with "Archivierte
   einschließen".
5. **"Wiederherstellen"** in the overview opens the restore dialog (see below).
6. **Cash registers** (section **"Kassen"** below the event and presentation tables, for the selected event). By
   default every presentation has its own cash register, named "Kasse <presentation>"; nothing has to be set up. Options:
   - **"eine gemeinsame Kasse"** creates one register for all presentations. Switching back to "je Vorstellung eine
     Kasse" removes it; with a counted amount or a comment it stays ("Die gemeinsame Kasse hat einen Ist-Betrag oder
     Kommentar und bleibt bestehen.").
   - **"+ Kasse hinzufügen"** adds a free register ("Neue Kasse") for all presentations or a selection of them.
   - In edit mode the **name** can be changed (an empty name restores the default) and, for free registers, **"gilt
     für"**. A free register is deleted from the context menu of its row, after a confirmation; one with a counted
     amount or a comment cannot be deleted.
   - A register whose presentation was deleted stays in the list as "– (Vorstellung gelöscht)" as long as it holds an
     amount or a comment; "– (Vorstellung nicht verfügbar)" means the presentation is only missing because it is locked
     or unreadable.
   - A register that is locked (SYS-008, SYS-009) is marked "(gesperrt)"; its name cannot be changed. While a shared
     folder is still delivering the registers of an event after an update ("Die Kassen dieses Events werden noch
     abgeglichen."), the section cannot be edited.
   - "Als Vorlage verwenden" copies no registers.

   Background: [decisions.md](decisions.md#cash-registers-as-units-karv-144).

**Version 1.1 at the same shared folder:** once version 1.2 has saved something in an event (a sale, a cancellation, a
register), that event no longer opens on computers running 1.1. Background:
[decisions.md](decisions.md#payments-per-booking-karv-199).

The bookings of the presentation can also be edited in a table here; **"Zahlungsart"**, **"Bezahlt (€)"** and
**"Bezahlt am"** follow the same rules as in the sales table, see [Paying](#paying).

## Selling tickets (*Kartenverkauf*)

Select **Event** and **Vorstellung** in the header. Two views:

- **"Tabelle"** – one row per booking (or all presentations of the event). Bookings without a seat are grouped as
  "Ohne Platz" at the top; **"Platz zuweisen…"** assigns one to a free seat.
- **"Saalansicht"** – the seating plan; the color tells what is left to do at a seat:
  - **green:** free;
  - **yellow** ("Reserviert"): something is still to be done – reserved and not paid, partly paid, or a refund is due;
  - **red** ("Verkauft"): settled – paid in full, or a free ticket (a name, price 0 €, no payment);
  - **gray:** blocked.

  With **"Barrierefreie Sitzdarstellung"** (menu "Anzeige", on by default) the status does not depend on color alone:
  a free seat is white with a green ring, a reserved one yellow with dark stripes, a sold one solid red and a blocked
  one gray with a cross; a legend below the plan explains them. Turned off, the seats are plain green, yellow, red
  and gray as before 1.1.0, without legend.

Selling:

1. Switch to **"Bearbeiten"** (the button toggles back to "Anzeigen"). Without edit mode everything is read-only.
2. Click a seat to open the booking popup. In edit mode, **Ctrl+click** or dragging a rectangle selects
   several seats for a bulk sale; fields show "verschieden" where the selected bookings differ, and only changed
   fields are applied to all.
   While seats (or table rows) are selected, a small note next to the mouse pointer shows how many and their total,
   e.g. "5 Karten gewählt · 60,00 €". It counts like the context menu and hides while a popup, menu or dialog is
   open. The submenu **"Auswahl am Mauszeiger"** in the "Anzeige" menu puts it **above** or **below** the pointer
   ("Über dem Zeiger", the default, or "Unter dem Zeiger") or turns it off ("Aus"). With the tick **"Am Rand
   ausweichen"** (on by default) it moves to the other side of the pointer near an edge; with it off it keeps its side
   and is only pushed back to the edge, even over the pointer. In display mode the hall view has no selection.
3. Enter last/first name, e-mail, comment and, if needed, an individual price; enter the payment (see
   [Paying](#paying)); tick **"Abgeholt"** when the ticket is handed out. Reservation and collection dates are filled in
   automatically.
4. **"Stornieren"** cancels the selected bookings after a confirmation. If a booking has payments, even partial ones, the
   confirmation names the amount and reminds you of the refund: "Die Buchung hat Zahlungen (15,00 €) und ist abgeholt –
   an die Rückzahlung denken."

### Paying

A booking can have several payments, for example part in cash and part by card, or a deposit now and the rest later. It
is paid when the payments add up to the price.

**In the booking popup**, the block **"Zahlungen:"** lists them with "Datum", "Art" (Bar, Karte, Überweisung) and
"Betrag (€)". Below the lines, to the right of the button "Zahlung hinzufügen", stands the state of the seat: "Frei",
"Reserviert", "Noch 10,00 € offen", "5,00 € zu erstatten", "Bezahlt" or "Freikarte". It follows while you type.

- **Pay:** **"Zahlung hinzufügen"** adds a line with Bar, today and the open amount. Change method, amount or date if
  needed.
- **Split payment:** reduce the amount of the first line (15,00 Bar) and click "Zahlung hinzufügen" again; the new line
  suggests the rest (10,00).
- **Refund:** add a payment with a negative amount, e.g. -5,00 Bar. The original payment stays.
- **Remove a payment entered by mistake:** the cross at the end of its line.
- An amount that is empty, 0 or no number is marked, and "Anwenden" or "Speichern" takes over nothing until it is
  corrected (`INP-001`, `INP-005`).

**Several seats together:** with several seats selected, the block shows "bezahlt X von Y" for all of them and takes
only new payments; existing ones are changed at the single seat. Enter what the customer pays in total; the suggestion
is everything still open. The app fills seat after seat in the order row, table, seat (bookings without a seat last)
and shows the result below the lines, e.g. "A1-3 Bar 15,00 · A1-4 Bar 5,00 + Karte 10,00". If the selection covers
several presentations, the name of the presentation stands in front of the seat; the tooltip shows a long text in full.
More than is open is rejected ("Es sind nur 25,00 € offen."), with less the last seats keep a rest. Refunds are only
possible at a single seat (`INP-006`).

**In the table:** the column **"Zahlungsart"** shows "Offen", "Freikarte" or the methods ("Bar + Karte"), the column
**"Stand"** what is left to do. In edit mode, a method chosen in "Zahlungsart"

- pays the open amount if something is open; an existing payment stays, and the rest is added with the chosen method (to
  pay the rest with the *same* method, use the popup);
- changes the method if the booking has exactly one payment and nothing is open;
- does nothing if there is nothing to pay ("Nichts zu bezahlen").

**"Offen"** removes the payment. With several payments or a refund due, "Offen" is the only choice (the tooltip says
"Arten in den Sitzdetails ändern"); with several payments the app asks before removing them all ("Alle 2 Zahlungen von
… entfernen?"). **"Bezahlt (€)"** (the sum) and **"Bezahlt am"** (the latest date) can be edited only if the booking
has exactly one payment.

If the price of a booking changes after it was paid, its payments stay as they are, and the seat turns yellow with the
difference.

**Moving and swapping (edit mode):** bookings can be moved to other seats of the same presentation, from both views.
In the hall view, right-click the seat and choose **"Buchung verschieben…"** (with several seats selected
**"Ausgewählte Buchungen verschieben… (n)"**; free seats in the selection are skipped), then click the target seats
in the plan; with the last target the confirmation opens by itself. A bar above the plan says for whom to choose
and, with several bookings, how many seats are chosen; **"Verschieben…"** (active once as many targets as bookings
are chosen; it reopens the confirmation after cancelling it) and **"Abbrechen"** are on its right, and **Esc**
cancels as well.
Clicking a chosen target again removes it. In the table, the context menu has the same entry; it opens a list of the
seats with a tick for each target and **"Weiter"**. A target that is taken makes it a swap: that booking moves to the
place that becomes free. To swap two bookings, select only one of them and choose the other's seat as target; with
both selected and each other's seats as targets nothing moves. Several bookings move in one go, paired with the
targets in seat order (row, table, seat).
A dialog lists every move (e.g. "Anna Müller: Tisch A3, Sitz 2 → Tisch B1, Sitz 4") before anything changes; if a
moved booking is collected, the tick **"Markierung „Abgeholt“ behalten"** decides whether it stays collected.
Blocked seats ("Gesperrte Einträge") can be neither moved nor chosen as target, and a move across several
presentations is not possible. The booking keeps its data and price; only the seat changes.

**Grouping the table (*Gruppieren*):** the button **"Gruppieren"** above the table lists every column with a tick.
Ticking a column groups the bookings by it, as the next level below the columns ticked before; unticking takes it
out again. The menu stays open after a click. Below the ticks, **"Gruppen nach Wert ordnen"** (the default) sorts
the groups of each level by the order of their column, **"Gruppen nach Größe ordnen"** puts the largest group first,
and **"Gruppierung aufheben"** removes the grouping. Next to the button, "Gruppiert nach:" is followed by one chip per
grouped column, in the order of the levels and separated by "›" (e.g. "Nachname › Vorname"). Grouping also works in
display mode, it changes no data.

- **Chips:** drag a chip with the left mouse button to another place in the bar to change the order of the levels; a
  marker shows where it lands (before the chip under the pointer when the pointer is in its left half, otherwise
  after it). Releasing outside the chips or pressing **Esc** leaves the order as it was. The "×" on a chip takes the
  column out of the grouping. With the keyboard, **Tab** focuses the chips, **Ctrl+Left** / **Ctrl+Right** move the
  focused chip by one place and **Delete** takes it out. A new order is a different grouping, so the groups you
  closed are forgotten.
- **Open or close all groups:** the buttons **"Alle aufklappen"** and **"Alle zuklappen"** on the right of the bar are
  shown only while the table is grouped. The context menu of a group header has the same two entries (not on a
  booking), and **Ctrl+Plus** / **Ctrl+Minus** (main keyboard or number pad) do the same while the table has the
  keyboard focus and no cell is being edited. They work in display mode too and do nothing while the sales dialog is
  open. Closing all groups also closes the inner ones; of the selection only the bookings of top-level groups that were
  selected as a whole remain.
- Each group has a header with three parts on one line: the column in grey, the value in bold and the number as
  "n Karten" (or "1 Karte") in grey, e.g. "Nachname   **Müller**   4 Karten", indented by level. The whole group row
  has its own background and no column lines. A booking without a value in the column falls into the group "(leer)",
  which always comes last. If the row is too narrow, the grey column name is shortened first (and dropped), then the
  value; the number always stays.
- **"Gruppen verschachteln"** in the *Anzeige* menu of the sales view (ticked by default): unticked, several grouped
  columns do not form levels but one level with one group per combination of values that occurs, e.g. "Nachname,
  Vorname   **Müller, Anna**   2 Karten". The order of the chips is the order of the parts in the header and of the
  groups. With only one grouped column the option has no effect. Switching it with two or more grouped columns is a
  different grouping, so the closed groups are forgotten.
- The arrow at the left (or **Left** / **Right** on a group header, **+** / **-** / **\*** on the number pad) opens and
  closes a group; double-clicking the header does the same. Groups are open by default; which ones you closed is
  remembered until you leave the table, not beyond that. Groups that appear later (after a filter or a change at
  another workstation) are open.
- **Clicking a group header selects the whole group**, also a closed one, and a selected group counts as all its
  bookings for "n Karten verkaufen", "Stornieren", the customer display, the hall view and the note at the pointer.
  Because a closed group hides what it contains, check the number in the context menu before you sell or cancel.
  Closing a group keeps its selection if all of its bookings were selected and drops the selected ones otherwise.
- Clicking a column heading sorts the bookings within the lowest group as before (several columns with Shift); the
  groups themselves follow only "Gruppen nach Wert/Größe ordnen". **Tab** skips group headers and closed groups.
- Without grouping the table looks and works as before. A booking you changed moves to its new place (group and
  sort position) once the editing has ended, and stays visible after that even if it no longer matches the search or
  a column filter, until you change the search text or the filter or show another presentation.
- While you hold the mouse button in the table, and for half a second after you let go, the table does not rebuild
  itself (after a change, search, filter or sort). So the second click of a double-click lands on the same row as the
  first one and edits that booking. If the system double-click time is set longer and the table changes in between,
  the second click on another row is ignored.
- With *Einstellungen → Anzeige → "Anzeige beim Start wiederherstellen"* the grouping, the group order and "Gruppen
  verschachteln" are kept for the next start of this workstation; the choice of closed groups and the column filters
  are not.

**Column filter:** a right-click on a column heading opens the filter of that column: a search field ("Suchen…"), the
values with a tick, their text and their number, and the buttons **"Anwenden"**, **"Keine"**, **"Alle"** and **"Alle
Filter zurücksetzen"**. "Keine" and "Alle" tick or untick the values currently listed; the table only changes with
"Anwenden", closing the filter any other way discards the ticks. "Alle Filter zurücksetzen" clears the filters of all
columns at once. A column with an active filter shows a filter symbol in its heading. Group counts, selection and the
"n Treffer" figure follow the filtered table. The values are merged by the same rule as the groups (upper and lower
case and surrounding blanks do not matter). The filters apply as long as the table is open and start empty after
switching to the hall view and back.

**Search** ("Suche") matches every word against first name, last name and comment together, case-insensitive and in
any order (e.g. `ns wurs` finds "Hans Wurst"). Above the field, **"n Treffer"** counts what the view currently shows
as a hit — the table rows (after search and column filters) or the seats in the hall view that are not dimmed — also
with an empty search, where it includes free seats. Its tooltip breaks the hits down by name (at most 15 names) and,
with "Alle Vorstellungen", by presentation.

**Free tickets:** above the "Vorstellung" box, **"frei: n von m"** shows how many seats of the selected presentation
can still be sold (n) out of the free and taken seats (m); with "Alle Vorstellungen" both are sums. Locked seats and
bookings without a place are not counted, and the search does not change the number. The tooltip lists every counted
presentation and, if there are any, the number of locked seats.

**"Buchungen sofort speichern"** (setting, on by default): every booking change is saved immediately; the popup's
button is then called "Speichern" instead of "Anwenden". With the setting off, use "Speichern"; leaving the screen
with unsaved changes asks *Speichern / Nicht speichern / Abbrechen*.

**Customer display ("Verkaufsmodus"):** opens a second window, e.g. on a monitor facing the buyer, that shows the
same seating plan without controls. Seats are only free (green; with "Barrierefreie Sitzdarstellung" white with a
green ring) or taken (red); zoom, panning, the current selection and the choices in the **"Anzeige"** menu follow
the main window.

**"Anzeige" menu** (footer, left): ticks for **Reihen**, **Tische**, **Sitznummern** and **Hallenobjekte**, and in
the sales view the tick **"Barrierefreie Sitzdarstellung"** and the submenus **"Auswahl am Mauszeiger"** (see above)
and **"Kaufzusammenfassung"** (where the customer display shows the purchase summary). The
choice is the same in the sales view, the customer display and the hall editor: hiding rows in the editor hides them
in the sales view too. With *Einstellungen → Anzeige → "Anzeige beim Start wiederherstellen"* (on by default) the
choice is kept for the next start of this workstation; with it off, every start shows everything.

## Accounting (*Abrechnung*)

- **"Kassenabgleich"** per event/presentation: a table with one row per payment method (Bar, Karte, Überweisung) and
  the row **"Gesamt"**, below it **"Tatsächlicher Kasseninhalt"** (counted cash), the difference to the expected cash
  amount ("Differenz zum Bar-Soll") and a comment for deviations.
  - **"Soll"** is the sum of the payments of that method, also those of partly paid bookings; a refund reduces it.
  - **"Anzahl Karten"** counts the tickets with a payment of that method. A ticket paid partly in cash and partly by
    card counts in both rows but only once in "Gesamt", so the rows can add up to more than "Gesamt". A refund does not
    count as a ticket, and neither does a free ticket.
  - For a selected presentation the count belongs to its cash register. Entries are saved with the event like before.
  - If the event has a shared register, the count is locked ("Für dieses Event gilt eine gemeinsame Kasse. Der
    Kassensturz je Kasse folgt."), and amount and difference of the presentation show "–". A register counted before
    the switch stays in the figures.
  - A register that is locked or not yet reconciled cannot be counted; the note under the field says why.
  - An older program version (1.1) may still have written a second amount into the old fields after the register was
    first saved. The note "Zweiter Ist-Betrag aus einer älteren Programmversion: …" shows it, the register counts;
    **"Verwerfen"** (edit mode) removes the second amount (check `KAS-005`).
  - **"Gesamtbilanz"** (no presentation selected): the amount is the sum over all visible registers of the event and
    cannot be edited there. CSV and PDF take amount and comment from the register.
- **"Statistik"** aggregated per event over all events, independent of the header selection. Sold tickets are the paid
  ones including free tickets; the revenue is the sum of all payments.
- **"Exportieren"** writes the active view as **CSV** or **PDF**; the last used format is remembered.

## Settings (*Einstellungen*)

The settings screen has a search field ("Keine Treffer" when nothing matches) and three sections; changed options take
effect with "Speichern".

| Section | Settings |
|---|---|
| **Gemeinsamer Ordner** | folder ("Durchsuchen …", "Verbinden"/"Trennen"), computer name ("Ändern"), operator ("Bediener wechseln"), "Buchungen sofort speichern" (on), "Verbindung zum Cloud-Server prüfen" (on) |
| **Anzeige** | "Anzeige beim Start wiederherstellen" (on): keep the choices of the "Anzeige" menu for the next start |
| **Info und Updates** | installed version, state of the update check, "Jetzt prüfen", "Jetzt aktualisieren", "Update im Browser laden", "Patchnotes anzeigen", "Vorschlag oder Fehler melden…" (only when the package has a feedback form, see below), workstations at the shared folder |

**Reporting a suggestion or an error.** "Vorschlag oder Fehler melden…" opens a small window: "Vorschlag melden…"
and "Fehler melden…" open the form in the browser, prefilled with version, system and computer name where the portal
allows it. The form asks for an e-mail address; no customer data belongs in it. "Kopieren" puts the same facts into
the clipboard, in case the prefilling got lost. "Log-Ordner öffnen" opens the folder with the log files, to attach one
by hand. The app sends nothing itself. The SYS-001 dialog offers "Fehler melden…" too.

## Restore points

Every save is kept. In the event or hall overview, **"Wiederherstellen"** lists all events (or halls), including
deleted ones; on the right are their save points grouped by day, with time, workstation, operator and number of
changes. Restoring writes the selected state as a new save, so the restore itself can be undone the same way.

**Cash registers stay as they are** (KARV-144): a restore resets presentations and bookings, not the counted amounts.
The confirmation says so and lists the registers whose amount was counted since the chosen state ("Seit diesem Stand
gezählt: …"); if the cash reconciliation then shows a difference, sales have to be entered again. The same list stands
among the notes after the restore ("Kassen wurden nicht zurückgesetzt."). A presentation that the restore removes
leaves its register behind, with its default name, if it holds an amount or a comment. A save that changed only cash
registers does not appear as a save point. A restore is also rejected while the registers of the event are not yet
reconciled.

## Working with several workstations

### Connecting

1. *Einstellungen → Gemeinsamer Ordner*: choose the folder with **"Durchsuchen …"** and click **"Verbinden"**. The
   same folder must be selected on every workstation.
2. If both this computer and the folder already contain data, the app asks:
   - **"Mitnehmen"** – merge local data into the shared folder. Where both sides changed the same entry, the
     version that reached the folder first wins and the other becomes a conflict.
   - **"Beiseitelegen"** – move the local data to `data-beiseite-<timestamp>` (never deleted) and start from the
     shared data. Not offered if you already saved something since this program start.
   - **"Abbrechen"**.
3. The first full sync runs with a progress view; only afterwards does the data load.

The same section shows the computer name and operator, and **"Trennen"** disconnects. The folder path cannot be
edited while connected: disconnect first, then connect to the new folder.

### Day-to-day

The footer shows one sync hint with the most important state: up to date, changes waiting for upload, folder
unreachable, sync error, or a pending decision. Clicking it opens the info window with the last sync time, skipped
entries and **"Jetzt abgleichen"**. Changes from other workstations appear automatically, also in open screens; an
entry you are editing at that moment is updated only after you save or discard ("Nicht speichern" keeps the other
workstation's change).

**Offline:** when the folder is not reachable (SYS-005) you can keep selling. New sales are provisional and are
uploaded when the folder is back. A Nextcloud or OneDrive folder is always present on disk, so for these the app also
checks that the cloud server answers (every sync tick, i.e. every 2 s); without internet the workstation is
offline. If a firewall blocks this check although the internet works, switch off **"Verbindung zum
Cloud-Server prüfen"** in the same settings section; then only the folder itself counts, as before.

### Conflicts

If two workstations change the same entry, the change uploaded first wins; the other is merged automatically:

| Kind | Meaning | Result |
|---|---|---|
| Double sale | The same seat was sold twice | The losing booking is kept as "Ohne Platz" and must be given a seat |
| Fields | The same fields were changed differently | Per field group, the version uploaded first wins; groups changed on one side only are merged |
| Delete wins | One side deleted, the other changed | The deletion stands |
| Unmerged | No automatic merge possible | The other workstation's state stays |

The footer shows the number of open conflicts; the conflict dialog lists them with kind, entry, other workstation,
time, values and a suggested action. Mark each one **"Erledigt"** when handled. Actions are disabled while the
affected event or hall has unsaved changes.

**Payments** are merged one by one: if two workstations each add a payment to the same booking, both stay. If that is
more than the price, the booking shows "X zu erstatten"; check which payment was really taken. Only a payment that
both sides changed differently is a conflict. The dialog lists each such payment on its own (e.g. "Bar 15,00 € am
14.12.2026", "(entfernt)" if one side removed it), and **"Meinen Wert übernehmen"** changes only this one. If two
different bookings met on one seat, the payments stay with their booking, and the entry "Zahlungen" stands for the
whole list.

### Locked entries

An entry that is damaged without an intact copy (SYS-008) or was saved by a newer program version (SYS-009) is
locked: it cannot be changed, and its seats appear blocked in the sales views. Use the "gesperrte Einträge" link in
the footer to reset a damaged entry to its last readable state; for SYS-009 update the application on this
computer (*Einstellungen → Info und Updates*, see [Updates](#updates)). Content that this version cannot process
safely (for example a payment method it does not know) is locked the same way (SYS-009), although the file itself
is intact.

- **Deleting or switching** a presentation or event that has locked entries below it is rejected: SYS-009 for
  entries of a newer version, SYS-008 for damaged ones. The same goes for switching its hall or seating plan.
  Reset damaged entries first; newer ones unlock when a newer version has written a readable state.
- **Accounting** shows a note in the footer: "N gesperrte Buchungen sind nicht berücksichtigt" for bookings that are
  missing from the figures, and "N Buchungen sind mit einem älteren Stand gezählt" for bookings counted with an
  older state. A click opens "Gesperrte Einträge".
- **Waiting changes.** The conflict indicator appends "· N Änderungen warten" for own changes that wait for a lock.
  A click opens the conflict dialog, which lists each waiting change with the locked entry it waits for. They are not
  visible until the lock is gone, so do not enter the customer again.
- **Copies** of an event leave out locked presentations that are not shown ("Gesperrte Einträge werden nicht mitkopiert
  (n)."). A locked presentation shown with an older state is copied with that state; bookings are never copied.
- A booking without a seat does not find its seat by itself after the unlock; assign it with "Platz zuweisen…".
- Resetting a damaged entry whose last readable state came from a newer version leads from SYS-008 to SYS-009: it
  stays locked until the application is updated.
- Without a newer workstation (single use, or after a downgrade) locked entries stay locked until a newer version
  is installed. Background: [decisions.md](decisions.md#forward-compatible-data-format).

## Updates

Windows does not install updates in the background. The app checks the latest GitHub release itself: 10 s after
start, then every 4 hours, and on **"Jetzt prüfen"**. The check never opens a window on its own.

- **"Was ist neu" (patch notes):** after an update, the first start shows a window with what changed in every version
  since the one last shown (not after a fresh installation). It does not block work; close it with "Schließen" or
  Esc. *Einstellungen → Info und Updates → "Patchnotes anzeigen"* shows it again at any time.
- **Before updating:** when a newer version is known, *Info und Updates* and the update confirmation show the link
  **"Was ist neu in Version X?"**. It opens the release page on GitHub in the browser; the app itself never loads
  anything from the internet for it. If the browser does not open, the address is shown to copy.

- **Footer hint:** "Update 1.1.0 verfügbar" appears when a newer version exists. It stays while a check runs or fails.
- **Updating (Windows):** click the hint (or *Einstellungen → Info und Updates → "Jetzt aktualisieren"*). After the
  confirmation, the app saves or asks about unsaved changes like when closing the window, shows "Update wird
  vorbereitet …", loads the update file and closes. The Windows App Installer opens (if not, look in the taskbar);
  click **"Aktualisieren"**. With "Starten, wenn bereit" ticked, the app restarts by itself. To cancel, close the
  App Installer window and start the app again.
- **"Update im Browser laden":** the fallback in the settings when the app cannot reach the update source itself (for
  example antivirus or proxy). The app closes and the browser downloads the update file; the browser may open in its
  own window without your usual settings, and may ask whether to keep the file ("Behalten"). Open the file and click
  "Aktualisieren", then delete the file. Do not open an old update file while the app is running: the App Installer
  closes it without asking. The settings also show the address of the update file to copy.
- **"Update-Prüfung nicht möglich"** in the footer (Windows): the check keeps failing for a systematic reason
  (certificate, proxy, server). Use "Update im Browser laden". Without internet the app stays silent.
- **Several workstations:** update every workstation that uses the same shared folder at the same time; on a
  workstation without the hint yet, use **"Jetzt prüfen"**. The shared folder helps (see below).
- **"„Kasse 2“ nutzt 1.1.1 – bitte aktualisieren"** in the footer: another workstation at the same shared folder runs
  a newer version. An older version may undo data of the newer one when it saves, so update this workstation.
  *Einstellungen → Info und Updates* lists all workstations at the shared folder with version, last start and machine
  id, and says what to do next.
- **Update from the shared folder (Windows):** a Windows workstation with internet places the installer of the current
  version in `<shared folder>/updates/` in the background (only one workstation downloads; the others wait for it).
  Every Windows workstation at the folder then shows **"Update 1.1.1 im gemeinsamen Ordner"**, also without internet of
  its own. Within two minutes after start, the app asks once: "Version … liegt im gemeinsamen Ordner. Jetzt
  aktualisieren?" (**"Später"** leaves only the footer hint). Updating works like above: the App Installer opens
  directly with the file from the folder. If the installation is cancelled or rejected, **start the app again by
  hand**. If the file in the folder is incomplete or has changed, the app says so and stays open.
- **Placing an installer by hand:** copy the `.msix` of the current GitHub release (e.g. `ecv-karten-1.1.1.x64.msix`)
  into `<shared folder>/updates/`. The app reads the version from the file and checks it completely. Only place the
  current GitHub version: a newer one is shown as "neuer als die Update-Quelle (zurückgezogen?)" on workstations with
  internet and not offered there.
- **Wrong warning / withdrawing a version:** if a version was withdrawn (pre-release) or a test build was connected to
  the real folder by mistake, delete by hand: `updates/<name>.msix` and `updates/<name>.msix.json` of that version,
  and `updates/kassen/<machine id>.json` of the workstation that shows the wrong version (the machine id is in
  *Info und Updates*). Workstations write their entry again at their next start.
- **"Für diese Version ist eine Neuinstallation nötig."** The new version comes with a different package identity
  (e.g. a new signing certificate); updating in place is not possible.
- **Linux and the Windows ZIP:** the hint appears, but updating works the way the app was installed (e.g. apt) or by
  downloading the new version. They write their version entry and show the warning about newer workstations, but do
  not download into or update from the shared folder.

## Messages

| Code | Meaning | What to do |
|---|---|---|
| SYS-001 | Unexpected technical error (dialog) | Report it with "Fehler melden…" in the dialog if offered, or with the log file from `<AppData>/logs` |
| SYS-005 | Shared folder not reachable | Keep working; check network / sync client |
| SYS-006 | Sync failed for another reason (e.g. no write permission) | Check folder permissions; the app keeps retrying |
| SYS-007 | A damaged file was replaced by a verified copy | Nothing; the damaged file stays as `.corrupt-…` |
| SYS-008 | Entry damaged, no intact copy | Reset via "gesperrte Einträge" |
| SYS-009 | Entry saved by a newer version | Update the application (*Einstellungen → Info und Updates*) |
| SYS-010 | Application already running on this computer | Switch to the open window |
| SYS-011 | Another computer uses the same machine id | Nothing; a new id was assigned |
| SYS-012 | Shared folder has a file with different content | Nothing was overwritten; report it |
| SYS-013 | An entry could not be synced and was skipped | Retried in the next full sync |

Input and validation messages appear in the footer of the current screen. Errors block saving, warnings are shown
after saving. The prefix names the entity:

| Prefix | Entity | Examples |
|---|---|---|
| `EVT-` | Event | `EVT-002` name empty (error), `EVT-001` duplicate presentation name |
| `PRS-` | Presentation | `PRS-001` duplicate table number, `PRS-003` no hall, `PRS-006` no seating plan, `PRS-007` seating plan gone (`PRS-005` is no longer issued) |
| `KAS-` | Cash register | `KAS-001` name empty (error), `KAS-002` name used twice, `KAS-003` applies to no presentation, `KAS-004` counted amount out of range (error), `KAS-005` second amount from an older version |
| `HLL-` | Hall | `HLL-001` name empty, `HLL-002` size out of range, `HLL-003` objects overlap |
| `HOB-` | Hall object | `HOB-001` name empty, `HOB-003` text size, `HOB-005` outside the hall |
| `SPL-` | Seating plan | `SPL-001` name empty, `SPL-002` duplicate table, `SPL-004`/`SPL-005` overlaps |
| `ROW-` | Table row | `ROW-001` letter used twice, `ROW-002` value out of range |
| `TBL-` | Table | `TBL-001` duplicate seat number, `TBL-005` no row, `TBL-006` text size, `TBL-007` outside the hall |
| `SEA-` | Seat / booking | `SEA-004` collected but not paid, `SEA-009` seat diameter, `SEA-010` no place; payments, all warnings: `SEA-007` payments but no last name, `SEA-016` payment without a date, `SEA-018` date in the future (reservation, collection or a payment), `SEA-019` dates in the wrong order (the earliest payment counts; paying a rest after collection is fine), `SEA-020` the payments do not add up to the price, `SEA-021` amount of a payment beyond ±1.000 € (`SEA-013` is no longer issued) |
| `INP-` | Input field | `INP-001` not a number, `INP-002` not a date, `INP-003` not a time, `INP-005` amount of a payment is 0 or empty, `INP-006` negative amount with several seats selected (`INP-004` is reserved) |
