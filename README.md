# Stock Book

[![Tests](https://github.com/hamizmohd/stock-book/actions/workflows/tests.yml/badge.svg)](https://github.com/hamizmohd/stock-book/actions/workflows/tests.yml)
![Line coverage 82%](https://img.shields.io/badge/line%20coverage-82%25-brightgreen)
![License: proprietary](https://img.shields.io/badge/license-proprietary-lightgrey)

Offline stock register / inventory app for Android (Kotlin + Jetpack Compose).
All data is stored on the phone in one JSON file; there is no server or login.

<p>
  <img src="publish/store/screenshot_1_stock.png" alt="Stock screen" width="200">
  <img src="publish/store/screenshot_2_bill.png" alt="A bill" width="200">
  <img src="publish/store/screenshot_4_reports.png" alt="Reports screen" width="200">
  <img src="publish/store/screenshot_7_hindi.png" alt="The app in Hindi" width="200">
</p>

The coverage badge is a fixed image (shields.io can't read a private repository): update the number when
`gradlew koverVerifyAll` reports a new figure.

## Open and edit in VS Code

1. Open this folder in VS Code (**File → Open Folder…**).
2. Install the recommended extensions when VS Code asks (Kotlin language support, Gradle).
3. Edit the `.kt` files under `app/src/main/java/com/stockbook/app/`.

## Build

Needs: JDK 21 (the version CI and the release builds use), and the Android SDK (installed with Android Studio).
If the SDK is not at the default place, edit `local.properties`:

```
sdk.dir=C\:/Users/<you>/AppData/Local/Android/Sdk
```

In VS Code: **Terminal → Run Build Task** (Ctrl+Shift+B) builds the debug APK.
Or from a terminal in this folder:

```
gradlew.bat assembleDebug        (Windows)
./gradlew assembleDebug          (macOS / Linux)
```

The APK is created at `app/build/outputs/apk/debug/app-debug.apk`. Copy it to a phone and install it,
or connect a phone with USB debugging on and run the **Install on connected phone** task.

The first build downloads Gradle and libraries, so it needs internet and takes a few minutes.

## How it fits together

```mermaid
flowchart TD
    UI["Screens (ui/)<br/>Jetpack Compose + ViewModels"] -->|"read: ShopQueries"| APP
    UI -->|"save / delete → SaveResult"| APP
    UI --> RULES["BillRules<br/>may this bill be saved?"]
    APP["AppContainer (data/AppContainer.kt)<br/>hands out queries, repositories, sync, backups"] --> DB
    APP --> REPO
    DB["ShopData (data/ShopData.kt)<br/>start-up, journal, sync merge, cached totals"]
    DB --> REPO["Repositories (data/repo/)<br/>bills, items, parties, accounts, staff, settings"]
    REPO --> STATE["ShopState<br/>records in snapshot state"]
    REPO --> POLICY["AccessPolicy<br/>who may do what"]
    DB --> TOTALS["Totals (data/ledger/)<br/>stock, balances, points"]
    DB --> STORE["ShopStorage (data/storage/)<br/>snapshot + journal, encrypted with a backup password"]
    DB <-->|"changes since last sync"| SYNC["Sync (util/Sync.kt)<br/>encrypted, phone to phone, HybridClock"]
    SYNC <-->|"shop Wi-Fi"| OTHER["Other shop phones"]
    DB --> OUT["Reports, PDF bills, Tally / e-invoice exports,<br/>backups (util/)"]
    IN["Bank statements, item CSV"] --> DB
```

- **One source of truth.** Immutable records in observable lists (`ShopState`), so screens redraw when data changes.
  Screens get them from the app container through their ViewModels; saves and deletes go to repositories and return `SaveResult`
  (`Ok` or `Denied(reason)`). The layers, the dependency rule and where new code goes:
  [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md); why: [docs/adr/](docs/adr/).
- **Storage.** A snapshot plus an append-only journal; a save writes only what changed. See
  [docs/DATA_FORMAT.md](docs/DATA_FORMAT.md).
- **Sync.** Phones exchange changes directly over the shop Wi-Fi, encrypted, with a hybrid logical clock deciding
  which edit is newer. See [docs/SYNC.md](docs/SYNC.md).
- **Security.** What is and is not protected: [SECURITY.md](SECURITY.md).

Other documents: [CHANGELOG.md](CHANGELOG.md), [CONTRIBUTING.md](CONTRIBUTING.md), and how Stock Book compares with
other apps plus the features still to build: [docs/COMPETITORS.md](docs/COMPETITORS.md).

Large-shop vivo measurements and remaining performance limits: [docs/ANDROID_PERFORMANCE.md](docs/ANDROID_PERFORMANCE.md).

## Where things are

| File | What it does |
|---|---|
| `app/build.gradle.kts` | App id, version, SDK levels, libraries |
| `app/src/main/AndroidManifest.xml` | Permissions, activities, file sharing |
| `data/Models.kt` | Store, Category, Item, Party, Entry, Settings. `EntryType` holds the rules: which entries add or remove stock and how they change party balance |
| `data/BillRules.kt` | The checks a bill must pass before it is saved (amounts, party, serials, credit limit, batches, stock), separate from the bill screen |
| `data/ShopData.kt` | The shop's data, one per app (the app container owns it): start-up, the journal writer (what changed since the last save), sync merge and backups; tests share one (`testShop`) |
| `data/ShopState.kt`, `data/repo/` | The record lists and settings; repositories that save and delete settings, items, categories, parties, price lists, accounts, staff and bank statement lines |
| `data/rules/AccessPolicy.kt`, `data/ledger/Totals.kt`, `data/sync/HybridClock.kt`, `data/Paise.kt` | Pure Kotlin: role rules, running totals, the sync clock, exact money |
| `data/storage/` | Reading and writing the data files: plain, encrypted (while a backup password is set), or in memory for tests |
| `MainActivity.kt` | Screen routes (navigation) |
| `ui/components/` | Shared widgets by kind: `Theme.kt` (colours, theme), `Bars.kt`, `Cards.kt`, `Fields.kt`, `Dialogs.kt` (dialogs, date picker), `Scanner.kt`, `Rows.kt` |
| `ui/home/` | Bottom tabs, Stock dashboard (with backup reminders), entry type picker, item/entry rows; the Entries tab's Sale · New Entry · Purchase bar |
| `ui/items/` | Items list, add/edit item (photo, units, batches, IMEI, sizes/colours, raw materials) |
| `ui/ItemDetail.kt` | Item page (stock, bills); its serials, variants, production and batches cards are in `ui/items/ItemDetailCards.kt`, and categories and copying items between stores in `ui/items/` |
| `ui/parties/` | Parties list, add/edit party, party page (statement, reminders), one file each |
| `ui/Entries.kt` | Entries list tab |
| `ui/entry/` | Entry editor (sale, purchase, returns, transfer, orders, payments), its totals, party and transport pieces (`BillTotals.kt`) and the full-screen item picker (`ItemPickerDialog.kt`: tick many items, quantity and price for each) |
| `ui/EntryView.kt` | Bill screen: print, PDF, share, convert order → bill |
| `ui/settings/` | Settings tab (with search; its groups of rows in `SettingsSections.kt`), printer, PIN lock, backup/restore and the "keep your shop safe" backup steps (`BackupActions.kt`), help |
| `ui/BusinessSettings.kt` | Business & bill settings (logo, signature, 9 bill designs with any colour, tax summary, MRP column, terms, copies, GST scheme, loyalty) and stores |
| `ui/ReportsUi.kt` | Reports list, one report, and the table that scrolls sideways when wide |
| `util/Pdf.kt` | PDF bill (copies, transport, MRP, tax summary, terms) and PDF writer, the nine designs (`LOOKS`, `BillStyle`), share/open helpers |
| `util/Reports.kt` | All reports, PDF and CSV export |
| `util/Format.kt` | Number, money and date formatting, date ranges |
| `data/Session.kt` | Who is logged in (owner or staff), one per shop (`ShopData.session`); the role rules are `AccessPolicy` in `:core` |
| `data/OwnerConfirm.kt`, `ui/components/OwnerGate.kt` | "Confirm it's you": the owner PIN (or backup password) asked again before sensitive settings, kept for 2 minutes |
| `util/Pins.kt` | Salted PIN hashes and the wait after wrong guesses (on the phone's uptime clock, so changing the date doesn't skip it) |
| `ui/money/` | Cash & Bank screen, Staff & Roles screen, lock screen with staff PINs, fingerprint and "Forgot PIN?" (backup password) |
| `util/Extras.kt` | Low stock notifications, UPI QR code, Excel/CSV item import |
| `util/Photos.kt` | Item photos (saved in app storage, resized) |
| `util/ThermalPrinter.kt` | Bluetooth ESC/POS thermal receipt printing (58 / 80 mm) |
| `util/AutoBackup.kt`, `util/BackupAdvice.kt` | Automatic daily backup to phone + chosen folder, each copy read back to check it; when to remind the owner (no copy off the phone, no backup password, last backup failed) |
| `util/BankImport.kt` | Bank statement column guessing, dates, amounts and auto-matching |
| `util/StatementReader.kt` | Reads statements in any format: CSV/TXT, Excel .xlsx and .xls, web .xls, PDF (incl. password) |
| `util/PdfText.kt` | PDF text extraction (PdfBox for Android) |
| `ui/bank/` | Bank reconciliation screen: import, column check, match, add missing entries |
| `util/Exports.kt` | TallyPrime XML (masters + vouchers), NIC e-invoice JSON (schema 1.1), e-way bill bulk JSON, composition (CMP-08) summary |
| `util/Books.kt`, `ui/Accounts.kt` | Double-entry books: ledgers, trial balance, P&L, balance sheet |
| `util/Labels.kt` | Barcode label sheets (Code 128, A4 3×8) |
| `util/Sync.kt`, `ui/SyncScreen.kt` | Phone-to-phone sync on the shop Wi-Fi (pairing code, encrypted connection, newer edit wins, deletes carry over, clashing bill numbers renumbered). All phones must run the same app version |
| `data/sync/StaffLinkHost.kt`, `StaffLinkServer.kt`, `StaffLinkClient.kt`, `StaffLinkRules.kt` | Linked staff phones (docs/STAFF_PHONES.md): the owner phone's server and the staff phone's client; what each role may send (checked on the owner phone) and see |
| `ui/StaffDevicesScreen.kt`, `StaffJoinScreen.kt` | Owner: Staff & Roles → Staff phones (link, list, remove). Staff phone: Settings → Sync shop phones → Use this as a staff phone; afterwards the normal app for the staff member's role |
| `ui/tools/` | Barcode labels, price lists, activity log & recycle bin screens, one file each |
| `util/Marathi.kt`, `Gujarati.kt`, `Tamil.kt`, `Telugu.kt`, `Kannada.kt`, `Malayalam.kt` | Regional languages; every screen is translated (`LanguageScanTest` fails on leftover English) |
| `publish/store/` | Play Store icon, feature graphic and screenshots (made by `StoreAssetsTest`) |
| `ui/Ca.kt` | "Send to CA" screen: Tally, e-invoice JSON, Excel exports for a period |
| `util/I18n.kt`, `util/Hindi.kt` | Language switch: `t("English text")` returns Hindi from the `HINDI` map when Hindi is chosen |
| `ui/Feedback.kt` | Crash log + "send report" dialog, Send feedback, Rate app |
| `res/xml/backup_rules.xml`, `data_extraction_rules.xml` | What Android's automatic Google backup includes (shop data; item photos are left out to stay under the size limit) |
| `publish/` | Play Store guide, privacy policy, store listing (EN/HI), Data safety answers, shop test plan |
| `demo/stockbook-demo.html` | Browser demo of the app (open it in any browser) |

## Common edits

- **App name:** `app/src/main/res/values/strings.xml`
- **Colours:** `ui/components/Theme.kt` (`Brand`, `InGreen`, `OutRed`)
- **Package / app id:** `namespace` and `applicationId` in `app/build.gradle.kts` (also move the
  source folders to match). Change this before publishing; it can't change afterwards.
- **Units and GST rates offered:** `DEFAULT_UNITS` and `GST_RATES` in `data/Models.kt`
- **Bill layout:** `drawBill()` in `util/Pdf.kt`; the nine designs are the `LOOKS` table and `BillStyle` next to it

## Tests

`gradlew testDebugUnitTest` runs 525 tests in `app/src/test` and `gradlew :core:test` 32 tests of the business rules in
`core/src/test` (plain JUnit, a few seconds); no phone needed:

- `AppLogicTest` – stock, transfers, challans, GST/IGST, party balances, overdue, cash & bank, profit, batches, every report, CSV import, backup, staff permissions, bank matching, Tally XML balances, e-invoice JSON, Hindi coverage
- `StatementFormatsTest`, `BankImportTest`, `PdfReadTest` – statement files in every format (samples in `src/test/resources/statements`)
- `StorageTest` – journal survives restarts and power cuts; a year of a busy shop (36,000 bills) saves a bill in well under 150 ms
- `BigShopTest` – four years of a busy shop (144,000 bills) opened, saved, rewritten, backed up locked, encrypted and restored inside a 384 MB heap (runs on its own: `gradlew testDebugBigShopTests`)
- `BigSyncTest` – the same four years sent to a new phone and a new staff phone, and received as each, over the real encrypted connection, inside a 384 MB heap (same task)
- `SealedSnapshotTest`, `BackupStreamTest`, `NotEnoughMemoryTest` – the data file and backups sealed in pieces and read as streams, damaged or cut-short files refused, older formats still read; running out of memory never counted as damaged data
- `NewFeaturesTest` – round-off, cess, e-way bill, composition, books balance, activity log/recycle bin, price lists, credit limit, loyalty, IMEI, production, reorder, two-phone sync, Marathi/Gujarati
- `NewScreensTest` – accounts, recycle bin restore, labels, price lists, sync, CA, item page, bill editor (IMEI + round-off)
- `UiFlowTest`, `MoreFlowsTest` – the real screens driven with Robolectric (sales, batch sale, challan → bill, every entry type, settings, reports, staff login, bank reconciliation)
- `RandomOpsTest` – property test: 3 × 1,200 random actions (every bill type, edits, deletes, restores, transfers, production, restarts); after each batch stock, party, cash and bank balances must equal a from-scratch recount, every voucher and the trial balance must balance, the balance sheet must tally, and the data on disk must equal memory
- `MonkeyTest`, `MonkeyTest2` – 6 × 500 random taps, odd text and Back presses on the real app; any crash fails with the last 25 actions to reproduce it
- `EdgeInputTest` – odd numbers (NaN, Infinity, 1e400, Indian-script digits), paise rounding, lakh grouping, control characters in Tally XML, CSV formula injection, reversed date ranges, broken backups, deleting things in use
- `PinSecurityTest` – PINs stored only as salted PBKDF2 hashes, old plain PINs converted, guessing slowed down (all 10,000 PINs take over a week), and the wait can't be skipped by changing the clock
- `OwnerConfirmTest`, `OwnerConfirmScreenTest` – sensitive settings ask for the owner PIN again; Forgot PIN with the backup password
- `BackupSafetyTest` – backup reminders, a failed backup shown on Home, each backup read back, a copy on the phone not counted as safe
- `BillLayoutTest` – bill copies, tax summary rows, MRP column, transport details, and every pair of the nine designs differing in at least two ways
- `ItemPickerTest`, `EntryQuickActionsTest` – picking many items with quantities and prices, "Discard selected items?", the Sale · New Entry · Purchase bar
- `PickedLinesTest` – items added from the picker show as one short row; a line still missing a price stays open until Done
- `StaffLinkRulesTest`, `StaffLinkTest` – linked staff phones: what each role may send and see, joining with a one-use invitation that expires, syncing both ways over a real connection, refused changes undone, a new copy after a role change, removal wiping the phone
- `LanguageScanTest`, `LanguageModesTest`, `TranslationsTest` – every screen in all seven regional languages checked for leftover English
- `RulesAndRolesTest` – staff roles enforced where data changes (not only by hidden buttons), every bill rule, and id lookups staying correct and fast with 20,000 bills
- `SyncClockTest` – two phones with wrong clocks: a later edit wins whatever the clocks say, the clock survives a restart, equal stamps resolve the same on both phones, large merges stay quick
- `SyncWireTest` – sync over a real socket: wrong code refused and locked out, right code syncs, zip bomb rejected
- `RegressionTest` – one test per bug fixed in the code review: bank lines of deleted bills, restoring transfers and challan bills, statement amounts, long names on receipts, bills saved during a sync, duplicate bill numbers across phones, storage-full warning and recovery, sync traffic unreadable and tamper-proof on the Wi-Fi
- `*RepositoryTest`, `SyncMergerTest`, `ShopJournalTest`, `ShopQueriesTest`, `TotalsTest` – each data class on its own, without the rest of the app (plain JUnit, a few seconds)
- `ArchitectureTest` – the layering rules: no global `Db` or `Session` object (A8), no screen (`ui/`) or helper (`util/`) calls them and no screen holds `ShopData`; screens don't use the storage classes; only repositories / sync / start-up hold the `ShopState.Writer`
- `StoreAssetsTest` – makes the Play Store screenshots/icon (only with `STORE_ASSETS=1`)

UI conventions: every colour is a named token in `ui/components/Theme.kt`; money on cards uses `AmountText` (shrinks instead of wrapping); counted phrases use `tn()` for correct singular/plural; screens are capped at 720 dp wide on tablets (`ReadableWidth`).

Code style: `gradlew ktlintCheck` (CI runs it; `gradlew ktlintFormat` fixes most problems). Lines are at most 120 characters.
`gradlew detekt` checks complexity and long functions; problems already in the code are listed in
`config/detekt/baseline.xml`, so only new ones fail.

Each test class runs in its own JVM (`forkEvery = 1`) so one heavy UI test can't starve the others of memory.

Known limits of the simulator (not app bugs): PDF *writing* (bills/reports) can't run in Robolectric, so check those on a phone;
and a focused text box inside a pop-up never "settles" under Robolectric (proved with a plain Material dialog and no app code),
so the monkey test doesn't type inside pop-ups.

## Licence

Proprietary, all rights reserved. See [LICENSE](LICENSE). Third-party libraries keep their own licences.
