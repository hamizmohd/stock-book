# Architecture

Stock Book has two modules: `:app` (the Android app) and `:core` (plain Kotlin, no Android: the records, `Paise` and
`Qty`, `AccessPolicy`, `Totals`, `HybridClock` and the sync merge rules; A9). Everything runs on the phone; there is
no server.

This page describes the layers, the rule about which layer may call which, and where new code goes. The app is
moved from one big global `Db` object to separate layers (work brief 2, tasks A1 to A14; `Db` was removed in A8);
the "today" column says how it stands. Why things are built this way: [docs/adr/](adr/).

## Layers

```mermaid
flowchart TD
    UI["Screens (ui/) and their ViewModels"] --> APP["AppContainer (data/AppContainer.kt)"]
    UI --> RULES["BillRules (data/BillRules.kt)"]
    APP --> DB["ShopData (data/ShopData.kt)<br/>start-up, journal, sync and backup host"]
    APP --> REPO
    DB --> REPO["Repositories (data/repo/)"]
    REPO --> STATE["ShopState (data/ShopState.kt)<br/>lists + settings in snapshot state"]
    REPO --> POLICY["AccessPolicy (data/rules/)"]
    DB --> TOTALS["Totals (data/ledger/)<br/>pure calculations"]
    DB --> CLOCK["HybridClock (data/sync/)"]
    DB --> STORE["ShopStorage (data/storage/)<br/>file, encrypted, memory"]
    UTIL["Reports, PDFs, exports, sync, backups (util/)"] --> QUERIES["ShopQueries (data/ledger/)<br/>read-only view + cached totals"]
    UTIL --> REPO
    DB --> QUERIES
    DB --> MERGE["SyncMerger, ShopJournal"]
```

| Layer | Package | Today |
|---|---|---|
| Screens | `ui/` | Every screen reads its data from a ViewModel (`ui/*ViewModel*.kt`) that takes `ShopQueries`, repositories and the role check from the app container; small shared pieces (bill and item rows, line card, store switcher) look things up through the container. Nothing in `ui/` calls `Db` or `Session` (`ArchitectureTest`) |
| App container | `StockBookApp.kt`, `data/AppContainer.kt` | Built once at start-up; hands out `ShopQueries`, the repositories, the role check, sync and backups, and loads the data. Its `appScope` and `worker` run loading, reports and file making off the main thread (A14, ADR 0006). It also makes the one `SyncService` (the main phone's server, auto-sync, lockouts); `util/Sync.kt` keeps only fixed values, pairing codes and the encryption. New screens and ViewModels (A7) take what they need from `context.container` instead of `Db` |
| Shop data | `data/ShopData.kt` | One per app, owned by the app container (it was the global `Db` object until A8). Start-up, opening/locking the data, the journal, and one-line delegates to the pieces below; implements `SyncHost` and `BackupHost` for sync and backups. Tests share one (`testShop`). Still turns failed role checks into the on-screen refusal |
| Repositories | `data/repo/` | Settings, Item, Account, Staff, Party, Bank, Audit, Entry (also renumbers bills that clash after a sync) |
| State | `data/ShopState.kt` | The ten record lists and the settings, read-only for everyone. Changes go through `ShopState.Writer`, which ShopData asks for once and hands to the repositories, the sync merge (`shopTables`) and restore |
| Rules | `data/rules/AccessPolicy.kt`, `data/BillRules.kt` | Pure: what a role may do; whether a bill may be saved |
| Calculations | `data/ledger/Totals.kt`, `data/ledger/ShopQueries.kt` | `Totals` is pure: stock, batches, serials, average cost, balances, points, outstanding bills. `ShopQueries` is the read-only view of the shop (records, settings, lookups by id, totals cached per change) that reports and exports take |
| Sync | `data/sync/` | `HybridClock` and `MergeRules` are pure (stamps; which edit wins); `SyncMerger` runs the merge; `SyncTable` lists the ten tables; `SyncHost` is what `util/Sync.kt` needs |
| Storage | `data/storage/` | `FileShopStorage`, `EncryptedShopStorage` (while a backup password is set), `MemoryShopStorage` (tests); `ShopJournal` decides what to append and when to rewrite the snapshot; `ShopFileReader` reads the files; `BackupHost` is what backups need |
| Money | `data/Paise.kt` | Exact money type; bill amounts, balances and report totals are in paise. Files still store rupees with 2 decimals (file format v4 is the owner's call) |
| Helpers | `util/` | Reports, PDFs, exports, printing and bank import take a `ShopQueries`; writes go through a repository passed in. Formatting, translations and photos follow the shop through `Display.settings` and `Photos.folder`, which ShopData sets when it is made. Nothing in `util/` calls `Db` |

## The dependency rule

Calls go down the diagram, never up:

- `ui/` may use `data/` and `util/`. Nothing in `data/` or `util/` may use `ui/`.
- Repositories use `ShopState`, `AccessPolicy` and functions handed to them; they never call `Db` or `Session`.
- Only code given the `ShopState.Writer` (repositories, `data/sync/`, ShopData's start-up and restore) can add, replace or
  remove a record; everyone else sees read-only lists.
- `data/rules/`, `data/ledger/`, `data/sync/HybridClock.kt` and `data/Paise.kt` are pure Kotlin: no Android, no
  Compose, no `Db`. They live in the `:core` module (A9), which `ArchitectureTest` keeps free of Android, Compose and app imports; `BillRules` stays in `:app` because it reads `ShopQueries`.
- Only `data/storage/` reads or writes the data files.

`ArchitectureTest` fails the build if a global `Db` or `Session` object comes back (the app container owns the shop's
data and who is logged in; `BillRules` is told whether the owner is using the app), if anything in `ui/` or `util/` calls them, if a screen imports the storage classes, if anything outside the repositories,
`data/sync/` and the start-up code takes the `ShopState.Writer`, or if a repository calls `Db` or `Session`.

The repositories and pure classes have tests that run without `Db` (`*RepositoryTest`, `TotalsTest`,
`AccessPolicyTest`, `HybridClockTest`, `PaiseTest`). `GoldenReportsTest` checks that a refactor changes no number.

## Where new code goes

| Adding | Put it in | Also |
|---|---|---|
| A new screen | `ui/`, route in `MainActivity.kt` | Strings through `t()` with a Hindi line in `util/Hindi.kt`; buttons need a label (`AccessibilityTest`) |
| A new report | A key in `REPORT_KINDS` and a branch in `buildReport` (`util/Reports.kt`) | Re-record the golden file only if the report is new: `GOLDEN_RECORD=1` |
| A new record type | Data class in `data/Models.kt` with `toJson`/`from`, a list in `ShopState`, a table in `shopTables` (`data/sync/SyncTable.kt`), a repository in `data/repo/` | Old data files must still load (`OldFormatsTest`); describe it in `docs/DATA_FORMAT.md` |
| A new rule about who may do what | `data/rules/AccessPolicy.kt` | A row in `AccessPolicyTest` |
| A new total or balance | A pure function in `data/ledger/Totals.kt`, cached in `ShopQueries` with `Memo` | A case in `TotalsTest` |
