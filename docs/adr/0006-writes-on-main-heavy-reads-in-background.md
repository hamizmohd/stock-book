# 0006. Writes on the main thread, heavy reads in the background

Status: accepted (18 Nov 2026)

## Context
Snapshot state is changed safely on the main thread, but reports and exports over a year of bills can freeze a cheap phone.

## Decision
Writes stay on the main thread: they are quick, and the journal is written to disk on a background thread already. Heavy reads (reports, Tally and e-invoice exports, PDFs, statement import, first-time totals) run on a background thread over a copy of the lists and publish their result with a loading flag (A14).

## Consequences
No locking around the data, and screens never see half a change. Heavy screens show a short loading state instead of freezing.

## How it is done (A14, 23 Nov 2026)
- `AppContainer.appScope` (main thread, lives as long as the app) starts loading, warm-up totals, automatic backups
  and file making. `AppContainer.worker` (`Dispatchers.Default`) is where heavy reads run.
- Reports: `ReportViewModel` builds the report on the worker in `viewModelScope` and shows a spinner the first time;
  a new period keeps the last report on screen with a thin progress bar until the new one is ready.
- PDFs, Excel files, Tally / e-invoice / e-way bill files and backup zips: `makeInBackground` makes the file on the
  worker and shares or opens it on the main thread; "Making the file…" shows meanwhile.
- Sync: sockets run on `Dispatchers.IO`; data is read and changed with `withContext(Dispatchers.Main)`.
- The cached totals in `ShopQueries` are computed under a lock, because a report off the main thread may ask for the
  same total a screen is asking for.
- Debug builds turn on StrictMode (disk and network on the main thread are logged).
- `ArchitectureTest.noRawThreadsOutsideStorage` keeps hand-made threads out. The two left are in data/storage: the
  journal writer (one thread, so writes stay in order) and the parallel parse when a big file is read.
- Screen tests on a simulated phone (`TestStockBookApp`) run the worker on the main thread so each tap's result is
  there before the next; `ReportViewModelTest` checks the real background path with test dispatchers.
