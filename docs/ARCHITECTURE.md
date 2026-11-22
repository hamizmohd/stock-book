# Architecture

Stock Book is one Android app module (`:app`). Everything runs on the phone; there is no server.

This page describes the layers, the rule about which layer may call which, and where new code goes. The app is
part-way through a move from one big `Db` object to separate layers (work brief 2, tasks A1 to A14); the
"today" column says what is already done. Why things are built this way: [docs/adr/](adr/).

## Layers

```mermaid
flowchart TD
    UI["Screens (ui/)"] --> DB["Db facade (data/Db.kt)"]
    UI --> RULES["BillRules (data/BillRules.kt)"]
    DB --> REPO["Repositories (data/repo/)"]
    REPO --> STATE["ShopState (data/ShopState.kt)<br/>lists + settings in snapshot state"]
    REPO --> POLICY["AccessPolicy (data/rules/)"]
    DB --> TOTALS["Totals (data/ledger/)<br/>pure calculations"]
    DB --> CLOCK["HybridClock (data/sync/)"]
    DB --> STORE["ShopStorage (data/storage/)<br/>file, encrypted, memory"]
    UTIL["Reports, PDFs, exports, sync, backups (util/)"] --> DB
```

| Layer | Package | Today |
|---|---|---|
| Screens | `ui/` | Call `Db` and `Session` directly (moving to one ViewModel per screen in A7) |
| Db facade | `data/Db.kt` | Still holds the sync merge, the journal writer and cached totals; bills, the activity log, items, categories, parties, price lists, accounts, staff, bank lines and settings already go through repositories |
| Repositories | `data/repo/` | Settings, Item, Account, Staff, Party, Bank, Audit, Entry. The sync merge (SyncMerger) is next |
| State | `data/ShopState.kt` | The ten record lists and the settings |
| Rules | `data/rules/AccessPolicy.kt`, `data/BillRules.kt` | Pure: what a role may do; whether a bill may be saved |
| Calculations | `data/ledger/Totals.kt` | Pure: stock, batches, serials, average cost, balances, points, outstanding bills |
| Sync rules | `data/sync/HybridClock.kt`, `data/sync/MergeRules.kt` | Pure: stamps for sync, and which edit wins a merge (the merge itself still runs in Db) |
| Storage | `data/storage/` | `FileShopStorage`, `EncryptedShopStorage` (while a backup password is set), `MemoryShopStorage` (tests) |
| Money | `data/Paise.kt` | Exact money type; the money fields still use Double (rest of T6) |
| Helpers | `util/` | Reports, PDFs, exports, sync, backups, printing. Still call `Db` (to take repositories or plain data in A5) |

## The dependency rule

Calls go down the diagram, never up:

- `ui/` may use `data/` and `util/`. Nothing in `data/` or `util/` may use `ui/`.
- Repositories use `ShopState`, `AccessPolicy` and functions handed to them; they never call `Db` or `Session`.
- `data/rules/`, `data/ledger/`, `data/sync/HybridClock.kt` and `data/Paise.kt` are pure Kotlin: no Android, no
  Compose, no `Db`. They are what moves to a `:core` module later (A9).
- Only `data/storage/` reads or writes the data files.

The repositories and pure classes have tests that run without `Db` (`*RepositoryTest`, `TotalsTest`,
`AccessPolicyTest`, `HybridClockTest`, `PaiseTest`). `GoldenReportsTest` checks that a refactor changes no number.

## Where new code goes

| Adding | Put it in | Also |
|---|---|---|
| A new screen | `ui/`, route in `MainActivity.kt` | Strings through `t()` with a Hindi line in `util/Hindi.kt`; buttons need a label (`AccessibilityTest`) |
| A new report | A key in `REPORT_KINDS` and a branch in `buildReport` (`util/Reports.kt`) | Re-record the golden file only if the report is new: `GOLDEN_RECORD=1` |
| A new record type | Data class in `data/Models.kt` with `toJson`/`from`, a list in `ShopState`, a table in `Db.tableDefs`, a repository in `data/repo/` | Old data files must still load (`OldFormatsTest`); describe it in `docs/DATA_FORMAT.md` |
| A new rule about who may do what | `data/rules/AccessPolicy.kt` | A row in `AccessPolicyTest` |
| A new total or balance | A pure function in `data/ledger/Totals.kt`, cached in `Db` with `Memo` | A case in `TotalsTest` |
