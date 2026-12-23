# Architecture

State: release 1.1.0.

## Overview

Kartenverwaltung is a single-process JavaFX desktop application. There is no server and no database: each
workstation keeps a complete local copy of all data as JSON files, and workstations exchange data through a plain
shared folder (local disk, network share or a folder synced by a client such as Nextcloud).

```
┌──────────────────────────────────────────────────────────────────────┐
│ ui (FXML + controllers)                                              │
│  sales · accounting · event · hall · settings · backup · shared      │
│  ChangeTrigger → ChangeTracker   LeaveGuard   EventSaver/HallSaver   │
│  DisplayPreferences (app-wide "Anzeige" menu)                        │
└──────┬────────────────────────────────────────▲──────────────┬───────┘
       │ edits model, saves                     │ foreign      │ update state,
       │                                        │ changes      │ folder offers
┌──────▼────────────────────────┐   ┌───────────┴──────────┐   ┌▼──────────────────┐
│ model  +  validation          │   │ repository           │   │ update (no JavaFX)│
│ Event, Presentation, Booking, │◄──┤ Store*Repository     │   │ UpdateChecker     │
│ Hall, SeatingPlan, Seat, …    │   │ UnitMapper, Baseline │   │ FolderWatch       │
│ UnknownFields, TolerantEnum   │   │ EventMerge, Policies │   │ PatchNotes        │
│ *Validator, Footprint         │   │ ContentRules         │   └────────┬──────────┘
└───────────────────────────────┘   └───────────┬──────────┘            │ SharedFolderAccess
                                                │ units (JSON payload)  │
┌───────────────────────────────────────────────▼───────────────────────▼──┐
│ store  (no scene graph; JavaFX properties only)                          │
│ SyncService ── tick every 2 s on a background thread                     │
│   VersionStore (local <AppData>/data)  ◄─ FullSync / FeedReader ─►       │
│   VersionStore (shared <folder>/data)     Uploader / FeedWriter          │
│   ChainResolver · SharedArbiter/LocalArbiter · ConflictResolver          │
│   ContentGate · UnitIndex · DamageRepair · Reachability                  │
│   FileLayer (NioFileLayer, DurableWrite) — the only disk access          │
└──────────────────────────────────────────────────────────────────────────┘
```

## Components

### `MainApp` – entry point and screen switching

`main()` installs file logging (`AppLogging`, rotating `<AppData>/logs/kartenverwaltung-N.log`) and the
`GlobalErrorHandler` (SYS-001 dialog for any uncaught exception), then launches JavaFX. `start()`:

1. Loads fonts and `SettingsStore` (`settings.json`) and installs the app-wide `DisplayPreferences` from it, so that
   "Anzeige beim Start wiederherstellen" refers to the state at start.
2. Creates the `SyncService` singleton. This takes the instance lock (`instance.lock`) and reads the machine
   identity (`machine.json`); if another instance is running, the app shows an error and stops (SYS-010).
3. Installs the conflict policies (`ConflictPolicies.install`) *before* the store starts, because startup already
   resolves lost changes.
4. Shows a loading view immediately and runs `SharedFolderStart.run` in a background `Task`. It compares the
   `sharedDir` setting with the store's "connected" marker (`connection.json`) and decides whether to start offline,
   continue, or connect to a new folder.
5. Loads halls first, then events (`loadRepositories`): event loading needs the hall lookup to drop bookings that do
   not fit the presentation's seating plan. If a first connection is still running, loading waits for it, so nobody
   works on a half-synced data set.
6. Asks for the operator (`OperatorDialog`), shows load warnings, then the main menu. `onLoaded` decides via
   `PatchNotesOnStart` whether the "Was ist neu" window appears, starts the `UpdateChecker` and the `FolderWatch`.

Screen changes go through `MainApp.show*View()` methods; each view is an FXML file with its controller. Every content
view is wrapped with a footer that shows sync status, open conflicts, locked entries and the update hint.

### `model` – domain objects

Plain mutable Java objects serialized by Jackson:

| Class | Content |
|---|---|
| `Event` | name, description, `archived`, list of `Presentation`, list of `CashRegister` (sorted by id) |
| `Presentation` | date, time, `hallId`, `seatingPlanId`, default `price` (cents), bookings; `actualCashAmount` and `cashDifferenceComment` are the *old fields* of the cash register (since 1.2) |
| `CashRegister` | id (tells the kind: presentation id, `_event`, `_<uuid>`), `name` (`null` = default name), `allPresentations`, `presentationIds`, `actualCashAmount` (cents), `cashDifferenceComment` |
| `Booking` | `seatId` plus a snapshot of the seat (row label, table/seat number, category, wheelchair), price override, list of `Payment`, collected flag, reservation/collection dates, customer name, e-mail, comment, `unassigned`; paid, open amount and `SeatStatus` are computed |
| `Payment` | id (`"v1"` for a payment converted from 1.1), method (`PaymentStatus`: `CASH`, `CARD`, `TRANSFER`), amount (cents, negative = refund, `null` only from 1.1), date; immutable (since 1.2) |
| `Hall` | dimensions, `HallObject`s (shapes with text), `SeatingPlan`s |
| `SeatingPlan` | default table/seat sizes (50 × 320 cm, seat 45 cm), `TableRow`s (position, angle, gaps, aisle), `Table`s with text settings, each with `Seat`s |
| `Seat` | number, position, `width` = diameter (`radius()`, fallback 10 cm), category, wheelchair flag |

Money is always `int` cents. Rules that every UI path must apply the same way live in the model as static helpers:

- `BookingSync` reconciles a presentation's bookings with its seating plan. It never drops a booking with data and
  never assigns one seat to two bookings; bookings whose seat disappeared become "unassigned" (*ohne Platz*).
- `SaleDates.change` sets reservation and collection dates when a booking's state changes, and fixes the amount of a
  payment without one when the price changes. The setters stay dumb because Jackson calls them while loading.
- `Payments` (KARV-199) adds, changes and removes payments, pays the open rest and spreads payments over several
  bookings (`plan`, `apply`) ([decisions.md](decisions.md#payments-per-booking-karv-199)).
- `BookingCancellation` turns a seat booking into an empty placeholder with a new id.
- `BookingMove` (KARV-140) plans and runs the move of bookings to other seats of a presentation. A booking keeps its id,
  chains of moves and swaps are resolved by a fixed rule, and a plan that no longer matches is not run
  ([decisions.md](decisions.md#moving-bookings-keeps-the-booking-id-karv-140)).
- `CashRegisters` (KARV-144) holds every rule for cash registers: the effective state of a presentation's register
  (the register object, else the old fields of the presentation), fetching a register for editing, the visible
  registers and their default names, the shared register, free registers, the second amount, and what happens to a
  register when its presentation goes away
  ([decisions.md](decisions.md#cash-registers-as-units-karv-144)). A presentation's register exists as an object only
  once it has data of its own.

**Labels.** `HallObject` and `Table` implement `Labeled`: five text fields (auto, size, horizontal/vertical alignment,
rotation) stored individually, bundled as the value type `TextSettings` for drawing and editing (never stored).

**Forward compatibility (1.1).** Every stored class keeps fields it does not know in `UnknownFields`
(`@JsonAnySetter`/`@JsonAnyGetter`, original JSON nodes in reading order), so they survive load, edit, save and copy.
`TolerantEnum` reads an unknown `Shape`/`TextAlignH`/`TextAlignV` as a fallback (`RECTANGLE`, `CENTER`) and writes the
original text back until someone changes the value. `Requires` evaluates the reserved top-level `requires` field of a
unit. Removed field names are listed per class in `@JsonIgnoreProperties`. Rules: [decisions.md](decisions.md#forward-compatible-data-format).

### `validation` – plausibility and layout checks

One validator per entity (`EventValidator`, `PresentationValidator`, `CashRegisterValidator`, `HallValidator`, `HallObjectValidator`,
`SeatingPlanValidator`, `TableRowValidator`, `TableValidator`, `SeatValidator`, `BookingValidator`). Validators never
throw; they return a `ValidationResult` of `ValidationIssue`s. Each issue comes from an enum implementing `Issue`: a
stable code (`EVT-`, `PRS-`, `KAS-`, `HLL-`, `HOB-`, `SPL-`, `ROW-`, `TBL-`, `SEA-`), a `Severity`, and a message template with
SAP-style placeholders `&1`–`&9` (`MessageTemplate`). Errors block saving; warnings are shown after saving.

**Layout checks (KARV-60).** `Footprint` turns a table (plate plus seat circles) or a hall object into rotated
rectangles and circles without JavaFX, with the same rotation formula as the seat layout. The validators report as
warnings: hall objects partly overlapping (`HLL-003`), objects or tables beyond the hall edge (`HOB-005`, `TBL-007`),
tables overlapping each other (`SPL-004`) or partly overlapping a hall object (`SPL-005`). Tolerance is 1 cm; a part
lying fully inside another does not count, and tables without a valid row take no part (`TBL-005` reports them).

### `repository` – from model to units

`StoreEventRepository` and `StoreHallRepository` hold the in-memory cache of all events and halls and are the only
bridge between model and store.

- **Unit mapping** (`UnitMapper`): an event is split into an *event head* (without presentations and cash registers),
  one *presentation* unit each (without bookings), one *cash register* unit each and one *booking* unit per seat (or
  `_<bookingId>` for unassigned bookings). A hall is a single unit. Empty bookings are never written; `BookingSync`
  recreates them on load. No unit is created for a presentation's cash register without data of its own.
  `UnitMapper.readUnit` is the only way a payload enters the model; it leaves out locked content
  (`ArchitectureGuardTest`).
- **Delta writes** (`UnitBaseline`): on save only the units that differ from the loaded state are appended. "Locally
  changed" compares with the round trip of the baseline, so fields of other program versions never count as a change.
- **Foreign changes** (`EventMerge`, `ForeignBacklog`, `ForeignBatch`, `ForeignDecision`): versions written by other
  workstations are merged into the existing model objects so that open screens keep their object identity. Units the
  user is editing are *deferred* (shown in the footer); bookings whose seat is not in the model yet are *held*.
- **Conflict policies** (`EventHeadPolicy`, `PresentationPolicy`, `CashRegisterPolicy`, `BookingPolicy`,
  `HallPolicy`): per unit type, a
  three-way merge (`FieldMerge`, per `FieldGroups`, the payments of a booking per payment id) of *base*, *mine* and
  *theirs*. `BookingPolicy` additionally
  tracks booking moves and cancellations (`BookingTrail`, `BookingFate`) and turns a double sale into "mine moves to
  *unassigned*" instead of losing a sale.
- **Payments of 1.1** (`BookingPayments`, KARV-199): converts the old payment fields of a booking to the list, on JSON
  level, for every way a booking is read, compared or merged; also brings the versions a policy sees into one form,
  puts `requires: ["payments"]` on every booking a save or a conflict resolution writes, and converts old conflict notes.
- **Content rules** (`ContentRules`): what the store's `ContentGate` treats as too new in content (`requires`, an
  unknown payment method, a malformed payment list).
- **Lock for 1.1** (`HeadRequires`, KARV-144, KARV-199): the save derives `requires` on the event head: `cashRegisters`
  from the cash register units in the version store, `payments` as soon as it writes anything in the event. It writes
  the head along when a feature changes and orders the changes of a save so that a break-off never leaves 1.1 an event
  with emptied old fields.
- **Restore** (`RestorePlanner`, `CashRestore`): computes save points from the valid chains of an event's or hall's
  units; the restore itself is a normal save of the target state. Cash registers stay as they are: the target state
  takes their current state, and only presentations and bookings go back (`CashRestore`). Chains of cash register units
  do not count for the save points.

### `store` – the version store and sync

The store knows nothing about events or halls; it versions opaque JSON payloads per `UnitKey`
(`EVENT`, `PRESENTATION`, `BOOKING`, `HALL`, `CASH_REGISTER`).

**On-disk model** (identical locally under `<AppData>/data` and in `<shared folder>/data`):

```
data/
├── events/<eventId>/
│   ├── <VersionId>.json                     event head versions
│   ├── claims/root.json, claims/<VersionId>.json
│   ├── cashRegisters/<id>/                  <presentationId> | _event | _<uuid>, with <VersionId>.json, claims/…
│   └── presentations/<presentationId>/
│       ├── <VersionId>.json, claims/…
│       └── bookings/<seatId>/ | bookings/_<bookingId>/
├── halls/<hallId>/<VersionId>.json, claims/…
└── feeds/<machineId>/<n>.json               (shared folder) change lists per workstation
```

- A **version** (`Version`) holds `id`, `parents`, machine id/name, operator, timestamp, `saveId`, `deleted`,
  `payload`, optional conflict note and `seen` (last feed number read per machine). Version ids (`VersionId`) are
  `<millis base36>-<machine prefix>-<counter>`, fixed width, so string order is time order. The envelope format
  (`StoreCodec.FORMAT`) is `1`.
- A **claim** (`Claim`) records which version took the slot after a predecessor, including the SHA‑256 of the version
  file. `claims/root.json` names the first version. Following claims from the root yields the **valid chain**
  (`ChainResolver`). Own versions outside the chain are either *pending* (built on the chain's end) or *lost* (built
  on an older state).
- Files are only ever **created** (`FileLayer.createNew`, "only if absent"); data files are never overwritten or
  deleted. Temporary files are named `~karv-….tmp` and are invisible to listings. Since 1.1 every temporary file is
  forced to disk before it is renamed or linked into place (`DurableWrite`, KARV-90).

**Single mode vs. shared mode.** Without a shared folder, `LocalArbiter` claims every version immediately. With a
shared folder, a version is provisional until uploaded: per save, `Uploader` writes *version files → feed entry →
claim files*, in that order, and `SharedArbiter` creates the claim in the shared folder ("first to upload wins").

**The tick** (`SyncService.tick`, every 2 s on a background thread):

1. Check reachability (`Reachability`, with timeout, because a hanging network drive blocks for ~30 s). A folder of a
   cloud client (`CloudFolders`: Nextcloud from `nextcloud.cfg` on Windows and Linux, OneDrive from the `OneDrive*`
   environment variables) also needs its server to answer a TCP connect (`ServerProbe`), unless "Verbindung zum
   Cloud-Server prüfen" is off.
2. Run a slice of the full sync (`FullSync`/`FullSyncRun`, budget 2 s per tick; a full run starts every 10 min, at
   startup, after coming back online and on request).
3. Continue upload jobs.
4. Discover new workstations and read their feeds (`FeedReader`).
5. Re-check own claims of the last 15 minutes in the shared folder (a sync client may report a defeat late).
6. Heal damaged files from verified copies (`DamageRepair`); the damaged file stays as `<name>.corrupt-<time>`.
7. Resolve lost versions (`ConflictResolver`) with the installed `ConflictPolicy`: a merge version with parents
   `[theirs, mine]` is written; the result is tracked in `ConflictLedger` for the conflict dialog.

`SyncState` reports `AUS` (single mode), `AKTUELL`, `AUSSTEHEND`, `OFFLINE`, `FEHLER` or `ENTSCHEIDUNG` (waiting for
the user to choose how to connect). `SyncListener` callbacks are delivered on the JavaFX thread.

**Connecting** (`SyncService.connect`, UI in `ui.shared.ConnectFlow`) supports three `ConnectMode`s: `MERGE` (take
local data along), `SET_ASIDE` (rename local `data` to `data-beiseite-<timestamp>` and start from the shared data)
and `ASK` (decide on first run; pause if both sides have data).

**Startup index** (`UnitIndex`, `<AppData>/index/`, `INDEX_FORMAT` 5): per unit the last resolved state and a
fingerprint over file names, sizes and modification times. Only units whose fingerprint changed are re-resolved. The
index is a cache, never an arbiter: losing it costs time, not correctness.

**Locked units.** A unit whose only version is unreadable (SYS-008) or was written by a newer program version
(SYS-009) is locked. SYS-009 also covers content this version cannot process safely: a `requires` entry, an unknown
payment method or a malformed payment list (`ContentGate`, rules in `repository.ContentRules`); the version is read
but marked as too new in content, and `ChainResolver` steps over it. The UI lists locked units under "gesperrte
Einträge", shows affected seats as blocked (`ui.sales.LockedSeats`), and offers a reset to the last readable state for
damaged ones. A newer workstation that writes a readable state unlocks the unit.

### `tracking` – unsaved changes

`ChangeTracker` (one each for events, halls and settings) detects unsaved changes by **comparing JSON snapshots**
(same mapper as the repositories, `JsonMapperFactory`) with the last loaded/saved state, instead of instrumenting
setters. `ui.ChangeTrigger` runs the comparison after a short debounce on any mouse/key/action event in any window.
`StateRestorer` replaces an entity in the cache from a snapshot ("Nicht speichern"); `LeaveGuard` asks save / don't
save / cancel when leaving a screen.

### `settings` – `settings.json`

`AppSettings` holds `sharedDir`, `saveBookingsImmediately`, `checkCloudServer`, `recentOperators`, `display`
(`DisplaySettings`: rows, tables, seat numbers, hall objects, `seatPatterns`, `selectionHint`,
`selectionHintPlacement`, `selectionHintAvoidEdges`, `summaryPlacement`, `restoreAtStart`)
and `patchNotesSeen`. `SettingsStore` reads and writes `<AppData>/settings.json`; `existedAtLoad()` tells a fresh
installation from an update. `DisplaySettings` stores the summary placement as text and ignores unknown fields, so a
value from a newer version never makes the file unreadable.

### `feedback` – reporting suggestions and errors (KARV-139)

The package uses neither JavaFX nor `ui` nor `store`. The addresses of two forms in a Jira Service Management portal
come as templates in the system properties `karten.meldung.vorschlag` and `karten.meldung.fehler`; `FeedbackLinks`
checks them once per run and fills in the encoded facts of `MachineFacts`. `ui.shared.FeedbackDialog` opens a form
with `DesktopOps.browse`, copies the facts and opens the log folder (`LogFolder`). Entry points are
*Einstellungen → Info und Updates* and the SYS-001 dialog (`GlobalErrorHandler`). The app sends nothing itself.

### `update` – version, updates and patch notes

The package uses neither JavaFX nor `ui` nor `store`.

- **Update check (KARV-131).** `UpdateChecker` reads `metadata.properties` of the update source (`app.repositoryUrl`)
  over HTTPS with Java's default trust store, 10 s after start and then every 4 hours, and publishes an
  `UpdateState`. The footer hint (`ui.shared.UpdateIndicator`) and *Einstellungen → Info und Updates*
  (`ui.settings.InfoSection`) follow it. `ui.shared.UpdateFlow` runs the update: confirmation, `confirmClose` like
  closing the window, a fresh check, download of the `.appinstaller` file and `Desktop.open`; then the app exits and
  the Windows App Installer takes over.
- **Shared folder (KARV-132).** `FolderWatch` ticks 30 s after start, after connecting and every 10 minutes:
  `StationRegistry` writes the own entry and reads the others (warning about a newer workstation); on the Windows
  package `FolderUpdates` finds and checks installers (`MsixManifest`, description with SHA-256) and cleans up,
  `FolderDecision` weighs the candidate against `UpdateChecker.lastSuccess()`, and `FolderDownloader` loads the
  current version in the background (claim files `LoadClaims`, `HttpGet`, `AppInstallerFile`). `FolderState` feeds the
  footer (`ui.shared.UpdateHint`), *Info und Updates* and the prompt at start (`ui.shared.StartPrompt`). The package
  sees the shared folder only through `SharedFolderAccess`, which `MainApp` connects to `SyncService`.
- **Patch notes (KARV-125).** One source, `src/main/resources/.../patchnotes.md`. `PatchNotes` reads and checks it
  (fixed sections, plain text, no placeholders); `PatchNotesOnStart` decides whether `ui.shared.PatchNotesWindow`
  appears and remembers the version in `settings.json`. The release workflow prints the section of the new version
  with `PatchNotesExport` and sets it as the GitHub release text; the app links to that page
  (`Installation.releasePage`) but never downloads it.

```
<shared folder>/
├── data/                                    version store (above)
└── updates/
    ├── kassen/<machineId>.json              version entry per workstation
    ├── <name>.msix, <name>.msix.json        installer and its description (only the newest stays)
    ├── laden-<a.b.c.d>-<machineId>.json     claim while a workstation downloads
    └── ~karv-<machineId>-<UUID>.tmp         download in progress
```

### `ui` – screens

Grouped by area: `menu` (main and management menu), `sales` (ticket table, hall overview, customer display),
`accounting` (cash reconciliation, statistics, CSV/PDF export), `event`, `hall` (hall plan and seating plan editor),
`settings`, `backup` (restore dialog), `shared` (shared-folder connection, sync indicator and info window, operator
dialog, locked units, update flow, patch notes, the dialog for reporting suggestions and errors), `input` (parsing text fields and converters with inline error
feedback). Cross-cutting helpers sit directly in `ui`: `EventSaver`/`HallSaver`/`SettingsSaver`, `LiveUpdates` (routes
foreign changes to the repositories and keeps the change tracker consistent), `BookingAutoSave` (immediate booking
saves), `LiveValidator`, `DisplayPreferences`.

Notable 1.1 pieces:

- **Seat layout** (`ui.hall.SeatingPlanLayout`): the table length is divided into equal sections per seat pair, so the
  spacing stays the same where two tables meet; a seat's center lies its radius + 5 cm beside the table edge.
  Automatically placed seats are recomputed from the table; manually placed ones keep their position.
- **Labels** (`ui.hall.PlanText`): one computation for hall objects and tables. A table label is computed in the
  unrotated table (rotation from the table axis), turns with the table and never stands upside down.
- **Seat look** (`ui.sales.SeatLook`): fill per `SeatStatus`. With the accessible display (KARV-26) free is a white
  seat with a green ring, reserved yellow with dark stripes, sold solid red, blocked gray with a white cross; rings and
  stripes are gradients with hard stops, only the cross is a separate node that lets clicks through.
- **Display preferences** (`ui.DisplayPreferences`, KARV-76): one app-wide instance of the "Anzeige" choices
  (`PlanLabelOptions`, seat patterns, selection hint with its placement and edge avoidance, summary placement), shared by sales view, customer display and
  hall editor. Views follow it through weak listeners (`PlanLabelOptions.follow`, `LiveViews.follow`), and every
  change is written to `settings.json` as a partial save.
- **Selection hint** (`ui.sales.SelectionHint`, KARV-194): a mouse-transparent, unmanaged label that the sales shell
  lays over its content area (table or hall view). It reads the shared selection (`SalesViewState`) and shows count
  and total ("5 Karten gewählt · 60,00 €") right of the pointer, above or below it as chosen in the "Anzeige" menu
  (`SelectionHintPlacement`, KARV-197). With "Am Rand ausweichen" (default) it moves left of the pointer near the
  right edge and to the other side near the top or bottom edge; without, it keeps its side and is only clamped to the
  content area. The hall view's seats have no tooltip, so nothing covers it. It hides when the pointer leaves the content area,
  when the main window loses focus (modal dialogs) and while a non-tooltip popup of the window is open (seat popup,
  context menu, drop-downs). Window listeners are attached only while the shell is shown.

Notable 1.2 pieces:

- **Ticket table as tree table** (`ui.sales.TicketTreeTable`, KARV-193): the ticket table is a
  `TreeTableView<TicketRow>`, so that bookings can be grouped by columns (`TicketRow` is a `BookingRow` or a
  `GroupRow`). Everything that decides is free of JavaFX and tested directly: `TicketColumn` (a column as a value:
  group key, text and order of its keys), `TicketFilter` (column filters), `TicketGrouping` (levels, counts, group
  order `GroupOrder.VALUE` or `SIZE`) and `TicketSelection` (selection rules). Data flow: bookings of the shown
  presentations, then search (`BookingSearch`), then column filter, then `TicketGrouping`, then
  `TicketTreeBuilder` builds the `TreeItem`s. The tree is rebuilt only when its structure (paths, bookings per
  group, order, header texts) differs, otherwise the table is only redrawn; the root is set once, because a new root
  clears the sort order. Every rebuild waits until no cell is being edited and no mouse operation is running
  (`TicketEdits`), and a booking the operator changed stays visible despite search and filter until those change. A
  mouse operation (`MouseGesture`, free of JavaFX, with an injectable clock) starts with a press in a row and ends
  500 ms after the release (the usual Windows double-click time); a release anywhere in the scene, a lost release
  (first mouse event without a pressed button), focus loss of the window or hiding the table ends it. The controller
  feeds it through scene filters registered with `LiveViews.whileShown`. Thus the second click of a double click
  finds the row of the first click (the first press commits the edit and wants a rebuild). For longer system
  double-click times a guard remains: a press or release with click count 2 or more on another row (booking or group
  path) than the first click is consumed (`TicketTreeTable.installMultiClickGuard`, on the parent node of the table; a release after a drag is
  let through).
  With the option "Gruppen verschachteln" off, `TicketGrouping` builds one level whose groups are the combinations
  of keys (path of length 1, `GroupRow` carries the list of columns); with a single grouped column the option has no
  effect. A group row draws its header (column grey, value bold, "n Karten" grey) as one node in `TicketTreeRow`, and
  "expand all" / "collapse all" (bar buttons, context menu of a group header, Ctrl+Plus / Ctrl+Minus) act on the
  tree and the set of closed paths in `TicketTreeTable`.
- **Selection as a set of bookings** (`TicketSelection`): the selection lives in the controller as a set of bookings
  by identity. The selection model of the `TreeTableView` only displays it and contains booking rows only; a group
  row is shown as selected (pseudo-class `group-selected`) when all its bookings are selected. Clicks and keys are
  translated by the row they mean, then the display is adjusted. This is why `SalesViewState`, the customer display
  and the context menu see a selected closed group as all its bookings. The sort policy of the table is its own: it
  orders only the bookings within the lowest group and starts the rebuild.
- **Own column filter** (`ColumnFilterMenu`): ControlsFX has no filter for `TreeTableView`, so the right-click menu on
  the heading is rebuilt with the same operation (search field, values with count, "Anwenden", "Keine", "Alle",
  "Alle Filter zurücksetzen"). ControlsFX `TableFilter` remains only in the event editor (`ui.event`).
- **Input helpers for both table kinds** (`ui.input`): `TableInput` (click, type, Enter, Tab, drag) works against
  `TableAccess` with the implementations `TableViewAccess` and `TreeTableViewAccess`; `install(TableView)` and
  `install(TreeTableView, rowEditable)` exist. The logic of the parsing text cells is in `ParsingEditing`, used by
  `ParsingTextFieldTableCell` and `ParsingTextFieldTreeTableCell`; rows can be excluded by a condition (group rows
  are never editable). `TableGestures` holds the mouse and scroll helpers that `TableInput` and `TicketTreeTable`
  share (row, cell and control under the pointer, drag threshold, scrolling only as far as needed, suspending edits
  for one event). `EditingUnits.watch` and `ColumnMinWidths.install` have variants for `TreeTableView`.
- **Grouping is a display choice**: `ticketGrouping`, `ticketGroupOrder` and `ticketGroupingNested` belong to
  `DisplayPreferences` and `settings.json` (see the KARV-76 decision). The menu and the chips of the bar
  (`GroupingMenu`, `GroupingBar`) follow them with weak listeners; the ticket table listens only while it is shown
  (`LiveViews.whileShown`), so a controller left behind after a switch to the hall view no longer rebuilds, and its
  selection is reported to `SalesViewState` only while the table is shown.
- **Cash registers in the UI** (KARV-144): the section "Kassen" of the event editor is `ui.event.CashRegisterSection`
  (rows, texts, what is editable, changes to name and "gilt für"; no JavaFX) with `CashRegisterTable` as its thin
  JavaFX part. The cash reconciliation takes amount, comment, hint and second amount from `ui.accounting.CashFigures`
  (no JavaFX); `CashReconciliationController` only shows them. Locked register units come from
  `StoreEventRepository.lockedCashRegisters` (record `LockedCashRegister`) and are checked before a change enters the
  model, like `LockedEntryGuard` does for presentations. The state "registers not yet reconciled" comes from the
  repository per event. The restore dialog reads the registers first and lists the amounts counted since the chosen
  state (`StoreEventRepository.countedSince`, `CountedCash`, text in `EventBackupCatalog`).
- **Payments in the UI** (KARV-199): everything that decides is free of JavaFX. `ui.sales.PaymentEdit` holds the
  payments while the seat dialog is open (lines, suggestion, state, distribution over several seats with its preview,
  rejected amounts); `SeatDetailPopup` only shows it. `ui.sales.PaymentCell` decides what the cells "Zahlungsart",
  "Bezahlt (€)" and "Bezahlt am" offer and do, for the ticket table and the event editor (its cell is
  `ui.event.PaymentMethodCell`). The texts come from `util.PaymentState` ("Noch 10,00 € offen", "Bar + Karte") and
  `util.PaymentTexts` (one payment, for messages and the conflict dialog). `BookingTotals` and
  `ui.accounting.CashFigures` add up the figures.

## Data flow

**Saving a sale (shared mode):**

1. A controller changes a `Booking` through `SaleDates.change`, its payments through `Payments`.
2. `ChangeTrigger` → `ChangeTracker` marks the event dirty; with "Buchungen sofort speichern" on, `BookingAutoSave`
   schedules `EventSaver.save`.
3. `EventSaver` validates the event, then `StoreEventRepository.save` diffs against `UnitBaseline` and calls
   `SyncService.append` for each changed unit (one `saveId` per save).
4. The version file is written locally (forced to disk); the state becomes `AUSSTEHEND`.
5. The next tick uploads it (version → feed → claim). If another workstation claimed the slot first, the version is
   lost, `ConflictResolver` writes a merge, and `ConflictLedger` reports e.g. `DOUBLE_SALE`.

**Receiving a foreign change:**

1. `FeedReader` reads another workstation's feed and copies new versions into the local store.
2. `SyncListener` reports changed units on the FX thread; `LiveUpdates` passes them to the hall repository first (and
   re-syncs affected bookings with the new seating plan via `BookingSyncService`), then to the event repository.
3. `EventMerge` updates the cached objects in place; the change tracker is rebased so the foreign change never counts
   as the user's own unsaved change.

**Updating from the shared folder (Windows):**

1. A workstation with internet sees a newer release (`UpdateChecker`), claims the download (`laden-…json`) and writes
   the `.msix` plus its description into `updates/`.
2. The sync client distributes the files; `FolderWatch` on the other workstations checks the installer completely
   (`FolderUpdates`) and offers it in the footer and once at start.
3. `UpdateFlow.updateFromFolder` saves like closing the window, opens the file with the App Installer and exits.

## Patterns

- **Layered architecture** with a strict direction: `ui` → `repository`/`validation`/`model` → `store`, and `ui` →
  `update`. The store uses JavaFX only for observable properties and takes its UI executor and background thread as
  constructor arguments; UI logic classes such as `ConnectFlow`, `LockedSeats` and `SyncStatus` need no scene graph.
  Both run in plain unit tests on the caller's thread (`TestSyncServices`).
- **Repository** pattern with an in-memory cache (singletons via `getInstance()`).
- **Event sourcing–like append-only store**: immutable versions with parents form a DAG per unit; claims select the
  valid chain.
- **Strategy**: `ConflictPolicy` per unit type, injected into the store from the repository layer.
- **Ports for I/O**: `FileLayer` is an interface so tests can inject faults (`FaultyFileLayer`) and simulate a sync
  client (`SimulatedCloud`); `update` has its own ports (`UpdateSource`, `DesktopOps`, `Scheduler`,
  `SharedFolderAccess`).
- **Snapshot-based dirty tracking** instead of observable model properties.
- **Tolerant reader** for the data format: unknown fields and enum values are kept, not rejected.

For the reasoning behind these choices see [decisions.md](decisions.md).
