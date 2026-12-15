# Stock Book: vivo performance diagnosis

**Date:** 10 December 2026
**Device tested:** vivo V2507, Android 16, 720 × 1608 display
**App tested:** `com.stockbook.app` 3.1 (version code 4), installed as a debuggable build
**Scope:** On-device interaction, local source review, and current Android performance guidance. The local source has uncommitted work and is newer than the APK on the phone.

## Executive finding

The lag is real and measurable, especially on Home. Three repeat Home scrolls had **7.83–9.66% janky frames**, with 95th-percentile frame times of **32–48 ms**. At the measured 60 Hz refresh rate, a frame has about **16.7 ms** to arrive on time. Settings and Entries had substantially fewer slow frames in the limited samples. Thus the available evidence does not establish an identical, app-wide scrolling fault.

The strongest immediate explanation is a combination of an installed **debuggable build** and expensive Home composition/data work. The source also has synchronous list construction and journal preparation on interaction paths that can make a real, larger shop feel slow. The exact fraction attributable to each cause is **not yet proven**: there is no controlled release-build comparison, large-shop dataset, or Perfetto trace. Temperature, available memory, bitmap upload counters, and the observed GC pause do not support thermal throttling, memory exhaustion, image uploads, or GC as the primary cause in this test.

## 1. Device measurements

Measurements used repeated ADB gestures followed by `dumpsys gfxinfo` frame summaries. The device was in its **60 Hz** mode although it supports 90 Hz. Battery was 100%; temperature was about 30 °C; thermal status was 0; about 1.4 GB of memory was available. The QA business had only one item, so Items and Parties could not be stress-scrolled. No business data was changed.

| Journey | Frames | Janky frames | Jank share | p95 frame | Other observation |
| --- | ---: | ---: | ---: | ---: | --- |
| Home scroll, run 1 | 207 | 20 | 9.66% | 48 ms | p99 77 ms; 19 slow UI-thread frames |
| Home scroll, run 2 | 326 | 27 | 8.28% | 32 ms | p99 53 ms; 26 slow UI-thread frames |
| Home scroll, run 3 | 217 | 17 | 7.83% | 40 ms | 15 slow UI-thread frames |
| Settings scroll | 362 | 7 | 1.93% | 18 ms | p99 20 ms |
| Entries scroll | 159 | 2 | 1.26% | 13 ms | p99 18 ms |
| Repeated Home ↔ Items taps | 368 | 9 | 2.45% | 20 ms | p99 150 ms, suggesting occasional long transitions |

The Home scroll result repeats across three samples; this is the strongest observation. The tap sample combines interactions and is less specific. A Reports-opening sample had 4/54 janky frames and p95 48 ms, but the screen route was uncertain, so it is excluded from the main diagnosis. Earlier Items/Parties attempts yielded zero frames because of navigation coordinates, not because those screens are smooth. `gfxinfo` jank is a diagnostic heuristic; use FrameTimeline/benchmark data for final acceptance. A background young GC took roughly 103 ms in total, but its recorded stop-the-world pauses were around 0.1 ms, so it does not explain the observed long frames by itself.

## 2. Source-level causes and confidence

### Home composition and derived work — plausible contributor; Home jank is confirmed

[`StockTab.kt`](../app/src/main/java/com/stockbook/app/ui/home/StockTab.kt) composes a heterogeneous `LazyColumn` with Today, attention, stock value, trends/chart, activity, and recent entry cards. [`Dashboard.kt`](../app/src/main/java/com/stockbook/app/ui/home/Dashboard.kt) builds summaries from the store's items and entries; [`Trends.kt`](../app/src/main/java/com/stockbook/app/util/Trends.kt) builds several time buckets. Lazy content entering the viewport can trigger composition, layout, drawing, and reads of summaries. The installed APK predates the local caching changes described below, making repeated work after offscreen disposal a credible Home-specific contributor. The phone measurements cannot yet tell whether the missed frames are mainly calculations, Compose layout/draw, or runtime compilation.

The code already memoizes stock, cost, balances, and entry indexes per data revision in [`ShopQueries.kt`](../app/src/main/java/com/stockbook/app/data/ledger/ShopQueries.kt). It would be inaccurate to say every total is recomputed on every frame. The costly moments are first reads after invalidation, new lazy item entry, and state/filter changes. Home's card items do not declare `contentType`; stable keys are used for recent entry rows. Content types and keys are useful targeted improvements, but their absence alone is not a proven cause.

### UI-thread list building — concrete scale risk, untested with real data

[`ItemsViewModel.kt`](../app/src/main/java/com/stockbook/app/ui/ItemViewModels.kt) filters, sorts, maps, and totals all visible store items when query/filter/sort or underlying data changes. Its `derivedStateOf` avoids some repeated recalculation, but the work still runs on the calling/UI thread. [`PartyViewModels.kt`](../app/src/main/java/com/stockbook/app/ui/PartyViewModels.kt) builds and sorts party rows, totals balances, and rebuilds groups in its `state` getter. [`EntriesViewModel.kt`](../app/src/main/java/com/stockbook/app/ui/EntriesViewModel.kt) filters and sorts entries for search and period changes. With thousands of records, search typing or tab opening can block input and the next frame. The tiny QA business cannot validate the severity.

### Save path — concrete tap-latency risk, unrelated to idle Home scroll

[`ShopData.save()`](../app/src/main/java/com/stockbook/app/data/ShopData.kt) calls [`ShopJournal.save()`](../app/src/main/java/com/stockbook/app/data/storage/ShopJournal.kt) on the caller thread. `ShopJournal.save()` visits every table and record, allocates ID sets, checks reference changes, and JSON-serializes changed records **before** it calls the asynchronous storage append. A larger shop therefore pays an O(total records) preparation cost on each save even if one record changed. This can delay Save, navigation, and tap feedback. It cannot explain a no-write Home scroll in the one-item test business. The background file write is already asynchronous; only the preceding preparation needs profiling and redesign.

### Resume and startup work — plausible isolated hitch

[`AppContainer.kt`](../app/src/main/java/com/stockbook/app/data/AppContainer.kt) checks whether auto-backup is due on resume. [`AutoBackup.kt`](../app/src/main/java/com/stockbook/app/util/AutoBackup.kt) obtains a backup snapshot before launching the IO job; snapshotting copies record lists and metadata. This may produce an occasional resume hitch in a large shop, not continuous scroll lag. `MainActivity.onStop` also calls `finishSaving()` synchronously; check this only if a trace shows transition stalls.

### Runtime and device factors — confirmed conditions, unmeasured contribution

The installed APK is **debuggable**, and the display was running at **60 Hz**. Debug builds are unsuitable for performance conclusions because optimizations and code loading differ from a non-debuggable, R8-optimized build. 60 Hz leaves a 16.7 ms frame interval and can feel less fluid than 90 Hz even with identical app code; switching refresh rate is a diagnostic comparison, not an app fix. Available memory and thermal state do not point to resource pressure in this run.

## 3. Work already done locally

The local working tree now retains Home Today/overdue/expiring summaries and the trends state across offscreen `LazyColumn` disposal in [`StockTab.kt`](../app/src/main/java/com/stockbook/app/ui/home/StockTab.kt), [`Charts.kt`](../app/src/main/java/com/stockbook/app/ui/components/Charts.kt), and [`Dashboard.kt`](../app/src/main/java/com/stockbook/app/ui/home/Dashboard.kt). That change directly targets repeated computation when Home cards leave and re-enter the viewport. It passed `ktlintCheck` and focused Charts/Home unit tests (3 + 7 tests). **It has not been installed or measured on the vivo**, so no speedup is claimed.

The broader local run had **17 tests with 1 failure** in the unfinished backup/restore UI test `aRestoreKeepsTheShopAsItWasAndCanBeUndone`; a picker label disappeared before the test clicked it. This is a release/readiness blocker to investigate separately. The working tree also contains many pre-existing user changes. Do not package a performance comparison from it until the chosen QA build is reproducible and the relevant test failure is understood.

## 4. Modern fix plan, in order

1. **Establish a trustworthy comparison build.** Use a non-debuggable, profileable, R8-minified QA variant signed for local testing, preferably with a separate application ID and disposable data. Resolve the backup UI test failure or isolate it with a documented explanation before treating the build as release-ready. Keep the same display mode, device, data, and gesture script for before/after runs. Android recommends release-like builds for Compose performance evaluation and Macrobenchmark targets.
2. **Benchmark the actual journeys.** Add a Macrobenchmark with `FrameTimingMetric` and UI Automator for Home scroll, Home ↔ Items, Items/Parties/Entries search and filtering, opening a report, and saving a bill. Run on small, medium, and realistically large synthetic shops (for example 10, 1,000, and 10,000+ records), with cold and warm starts where relevant. Repeat each scenario at least five times. Record frame time percentiles/overrun and jank, input-to-visible-response, CPU, and memory. Keep the user's live data out of the benchmark.
3. **Capture one slow frame and one slow tap in Perfetto.** Use Android FrameTimeline plus main-thread and RenderThread slices. Add temporary trace sections around `HomeViewModel.dashboard/today/overdue`, `Trends.days`, Items/Parties/Entries state construction, `ShopJournal.save`, and backup snapshotting. Determine whether each problem is computation, Compose composition/layout, draw, storage preparation, or runtime compilation before changing architecture.
4. **Fix the measured hotspot.** If Home calculations dominate, cache immutable, revision-keyed dashboard summaries and compute expensive aggregates off the main thread. If list building dominates, debounce search, cancel stale work, precompute indexes/normalized search fields, and publish immutable UI state from a background dispatcher. If `ShopJournal.save` dominates, record mutations incrementally and serialize changed records off-main while preserving write order, revision consistency, and crash recovery. If Compose work dominates, add stable keys and meaningful `contentType`, keep expensive state out of lazy item bodies, and reduce unnecessary redraw/layout. Avoid broad rewrites before trace evidence.
5. **Improve first-use and watch production.** Add a Baseline Profile for Home, tab switching, search, and bill save after the journey is stable. Verify install/update performance and watch Android vitals for real-device slow frames and ANRs. A profile reduces interpretation/JIT cost but cannot repair a blocking algorithm.

**Proposed acceptance gate:** On the same 60 Hz vivo and benchmark data, aim for under 2–3% slow/janky frames on the primary Home scroll, a non-positive p95 frame overrun, and a clearly visible response to ordinary taps within about 100 ms. These are project targets, **not Android guarantees**. Compare distributions across repeated runs and ensure no regression in save correctness or large-shop memory use.

## 5. What the evidence does and does not establish

- **Established:** Home scroll misses frames repeatedly in the installed app; Settings/Entries are better in limited samples; debug build and 60 Hz conditions are real; several source paths do synchronous work that scales with data size.
- **Likely but unproved:** Re-entering Home cards and/or first-use runtime work explains much of the current Home jank. Main-thread filtering and journal preparation will matter more in a populated shop.
- **Not established:** The single root cause, performance of a production build, performance with the user's full dataset, exact input latency, or the effect of the local patch on-device. There is no evidence to blame thermal throttling, GC, bitmap uploads, or Compose as a framework.

## References

- Android, [Jetpack Compose performance](https://developer.android.com/develop/ui/compose/performance) and [best practices](https://developer.android.com/develop/ui/compose/performance/bestpractices).
- Android, [Lazy lists](https://developer.android.com/develop/ui/compose/lists) (keys and content types).
- Android, [Macrobenchmark overview](https://developer.android.com/topic/performance/benchmarking/macrobenchmark-overview) and [inspect traces](https://developer.android.com/studio/profile/inspect-traces).
- Android, [Slow rendering](https://developer.android.com/topic/performance/issues/render).
- Perfetto, [FrameTimeline](https://perfetto.dev/docs/data-sources/frametimeline).
- Android, [Baseline Profiles codelab](https://developer.android.com/codelabs/android-baseline-profiles-improve).

## Implementation update — 10 December 2026

The source now retains Home summaries and chart state across lazy-item disposal, gives Home cards stable keys and content types, computes chart buckets in one pass, skips average-cost calculation for charts that do not need it, and reuses Items/Parties list UI state until its filters or shop revision change. Bill-number lookup now builds a per-revision series maximum instead of scanning all bills for every call. The separate `benchmark` build type is R8-minified, non-debuggable, profileable, and installs as `com.stockbook.app.perf` so it does not replace the live app.

`ktlintCheck` and 31 focused unit tests passed. An initial phone run of the QA APK, before the last item-state and numbering changes, measured 6/272 (2.21%), 8/277 (2.89%), and 6/281 (2.14%) janky Home-scroll frames. The QA store and build type differ from the installed live app, so these figures are a smoke test, **not a controlled causal comparison**. The save-journal O(total records) preparation path remains an identified scale risk and needs a realistic large-shop trace before a safe persistence redesign.

The final rebuilt QA APK installed successfully over the isolated QA package. Three Home runs measured **6/265 (2.26%), 7/280 (2.50%), and 6/289 (2.08%)** janky frames; warm-run p95 was 14 ms. Three cycles of human-paced main-tab taps measured **9/522 (1.72%)** janky frames, p95 17 ms. Rapid automated tab taps measured 9/126 (7.14%), p95 48 ms, and are not representative of normal pacing. The QA app resumed its disposable Home screen after reinstall, and the installed live app was not replaced. These checks do not cover a large shop, production signing, or a controlled before/after on identical data.

After the phone run, the backup/restore test revealed a same-second filename collision for undo copies. The source now gives each before-restore copy a unique name, and a new test covers two copies made in the same second. The restore UI's storage error classification was moved behind the backup helper to satisfy the repository's architecture rule. The final focused gate passed: **51 app tests across seven classes, all core tests, and `ktlintCheck`**. A full app suite was started against the earlier source, found the architecture import, and was stopped after that source changed; it has **not** been completed against the final tree. The phone's QA APK predates only these backup-source changes, so its performance measurements still cover all performance changes. The installed live app remains untouched.

The dedicated 384 MB heap big-shop gate also passed with **144,000 bills, 2,000 items, and 1,000 parties**. Across two Windows PC runs it reported: open 4.1–5.0 s; save one more bill **0.2–0.3 s including flush**; rewrite the full data file 3.4–4.7 s. Those are end-to-end JVM test timings, not vivo UI-thread timings. The save number makes a real-device trace important before declaring tap latency solved. The custom Gradle timing and big-shop tasks now declare their compilation/resource prerequisites, so the big-shop command completes successfully when run on its own.

## High-volume vivo test — 10 December 2026

A reproducible v3 backup fixture was generated by the big-shop test and restored only into the isolated `com.stockbook.app.perf` QA app on the vivo. It contains **144,000 bills, 2,000 items, and 1,000 parties**; the restore screen confirmed the item and bill counts. The installed live `com.stockbook.app` package and its data were not changed. The fixture is at `app/build/performance-fixture/stockbook_4y.json` (about 150 MB) and was copied to the phone's Downloads folder. Its test business is synthetic.

### Before the latest background-calculation fix

These are `dumpsys gfxinfo` observations on the same non-debuggable, R8-optimized QA variant with the large fixture. Each row is one automated interaction sample, so use them to locate stalls, not as a statistical performance guarantee.

| Interaction | Frames | Janky | Frame percentiles / observation |
| --- | ---: | ---: | --- |
| First Home opening after restore | 27 | 1 | p95 850 ms; p99 **1,900 ms**; one slow UI-thread frame |
| Five Home up/down scrolls after load | 277 | 5 (1.81%) | p50 11 ms; p95 14 ms; p99 19 ms |
| First Items tab (2,000 items) | 47 | 1 (2.13%) | p95 19 ms; p99 113 ms |
| First Parties tab (1,000 parties) | 48 | 2 (4.17%) | p95 36 ms; p99 101 ms |
| First Entries tab, current month empty | 56 | 3 (5.36%) | p95 17 ms; p99 77 ms |
| Tap “Show all entries” | 1 | 1 | 200 ms UI-thread frame |
| Five Entries up/down scrolls after load | 258 | 5 (1.94%) | p50 14 ms; p95 31 ms; p99 34 ms |
| Search all Entries by bill number | 26 | 9 (34.62%) | p95 900 ms; p99 950 ms; six slow UI-thread frames |

The ADB text command intended `144000`, but the UI ended with `44000` while frames stalled; it is unclear how much of that mismatch was input automation timing. The severe search frames are clear. Warm scrolling is much better than opening and filtering the large store. The practical diagnosis is that first Home summary work and Entries filtering/sorting run on the UI thread; the existing memoization helps warm scrolling but does not remove those first-use stalls.

### Fix implemented, pending phone comparison

Home now calculates its summary inside a consistent Compose snapshot on `Dispatchers.Default`, shows a loading indicator while it completes, and reuses a revision/period/day-keyed result when returning from another tab. Entries now copies immutable records on the main thread, filters and sorts large shops on `Dispatchers.Default`, debounces nonempty searches for 180 ms, cancels stale jobs, and publishes only results matching the latest query/filter/revision. The PDF action is disabled while a large query is loading. Small shops retain their direct state path. This is a responsiveness fix: the full 144,000-record search still has an O(records) background cost and may show a loading interval.

`ktlintCheck` and focused Home, Entries, and chart tests pass. A new 10,000-entry unit test passes rapid query replacement and result publication. The optimized QA APK built successfully with R8 and vital lint. **The updated APK has not yet been installed or timed on the vivo:** ADB reported no devices after the build, including after its server restarted. No post-fix frame numbers or guarantee of lag-free two-year data can be claimed until the phone reconnects and the same interactions are repeated. The full app test suite, production signing, sustained session, and real user data have not been validated by this high-volume run.

### Phone retest after reconnection

The updated QA APK installed over `com.stockbook.app.perf`. The synthetic data was intact, but `setupComplete` in the fixture was false, so the app opened onboarding. After resetting the fixture to exactly 2,000 items and 144,000 bills, setup was completed without saving another item. The live app remained untouched. A subsequent cold `am start -W` reported **458 ms activity launch**; that metric does not include the full shop load. The first completed Home run reported p99 **53 ms** across 578 frames, with no repeat of the prior 1,900 ms Home frame in that sample.

| Updated QA interaction | Frames | Janky | Frame percentiles / result |
| --- | ---: | ---: | --- |
| Five Home up/down scrolls | 298 | 5 (1.68%) | p50 11 ms; p95 15 ms; p99 26 ms |
| First Entries tab | 41 | 1 (2.44%) | p95 34 ms; p99 200 ms |
| Show all 144,000 entries | 16 | 2 (12.50%) | p95/p99 109 ms; result showed `S-144000` at top |
| Search all entries for `144000` | 77 | 5 (6.49%) | p95 40 ms; p99 **97 ms**; exact `S-144000` result and ₹420 sales total |
| Five full Entries up/down scrolls | 280 | 2 (0.71%) | p50 12 ms; p95 15 ms; p99 16 ms; no slow UI-thread frame |
| First Items tab | 57 | 2 (3.51%) | p95 26 ms; p99 121 ms; 2,000 items shown |
| First Parties tab | 49 | 2 (4.08%) | p95 36 ms; p99 81 ms; 1,000-party list |
| Return to Home from Parties | 51 | 1 (1.96%) | p95 22 ms; p99 65 ms; cached summary shown |

Entries search improved sharply from p99 about 950 ms and 34.62% janky to p99 97 ms and 6.49% janky in these individual runs. The full Entries scroll had 334 MB PSS and p99 16 ms. **This is strong evidence of improvement in the measured journey, not proof that every interaction is lag-free.** First tab transitions still occasionally reach 81–200 ms. One restore-time session briefly showed 4.95-second histogram buckets while Settings did not respond; a QA process restart resolved that condition, so restore completion and immediate navigation remain a separate unresolved concern.

Opening the newest bill produced p99 **350 ms** on first visit and 150 ms on a warm visit. Opening an item from the bill produced a **550 ms** frame while its 144,000-bill item-history index was first built. Party detail opened at p99 81 ms. Bill and item detail calculations have now been moved into snapshot-backed background work for shops with at least 10,000 entries; focused model tests, compilation and lint pass. A further optimized QA build and same-phone detail retest are pending. The results above describe the earlier updated QA APK, before that detail-screen patch.

### Detail and persistence follow-up

The detail patch was installed on the same QA shop. First bill `S-144000` opening measured p99 **250 ms** (30 frames), while a repeated opening measured p99 **53 ms** (43 frames). First Item 1994 opening from that bill measured p99 **73 ms** (41 frames), down from the prior 550 ms first-item frame. The content was correct: the bill showed ₹420, four items, and its party; the item showed 288 associated entries and its expected stock. These are single interaction samples, so the 250 ms first bill frame remains a visible hitch.

Saving unchanged item prices in QA produced a **500 ms** frame. Saving the existing synthetic bill without changing its fields produced a **1,850 ms** frame. Both are unacceptable for the goal of smooth interaction; the earlier scroll/search fix did not cover writes. The journal was found to scan every unchanged table on every save. It now detects unchanged Compose state lists by their stable immutable backing identity and skips those tables, with a unit test proving that an item edit does not walk the bill table. Bill save now avoids a duplicate full-list search and avoids a linked-challan scan when no link exists. These source changes pass focused journal and entry tests; **phone save results for this latest build are still pending**.

The first 384 MB big-shop gate run after the journal change failed during restore with `OutOfMemoryError`: a forced full snapshot still serialized all 144,000 changed bills into temporary journal operations before discarding them. The full-snapshot path now updates stamps without building those unused JSON strings. The same 384 MB gate then **passed** its two tests, including save, reopen, encryption, full backup verification and restore. Its PC timings were: open 4.6 s; save one bill and flush 0.4 s; rewrite 3.2 s; encrypted reopen 4.1 s; restore 9.1 s; 175 MB in use after restore. These PC timings do not substitute for vivo tap/frame measurements.

The next optimized QA APK was installed and retested. Saving unchanged Item 1996 prices improved from a 500 ms to a **150 ms** worst frame (75 frames, 2 janky). The no-change `S-144000` bill save still produced a **1,450 ms** worst frame (51 frames, 4 janky). A short ART sampling method trace of that exact synthetic save identified the main remaining cause: the bill editor was recomposed while leaving after the data revision changed. On that UI-thread composition, `ShopQueries.stockMap()` consumed about **905 ms inclusive CPU** and `ShopQueries.itemEntries()` about **785 ms inclusive CPU**, reconstructing revision-keyed indexes over the large shop. The journal scan reduction alone could not remove that frame because the work happened in Compose after the save. These are trace sampling estimates, not deterministic timings.

The editor now displays its saving state before constructing its draft and stock map, so the outgoing editor will not re-enter those expensive composables after a successful save. Focused billing tests and lint pass; the final optimized QA build and phone save retest are pending. The diagnostic trace is a synthetic-data artifact at `app/build/performance-fixture/stockbook_perf_save.trace`.

## Final large-shop verification — 11 December 2026

The optimized QA build with the editor saving state was installed on the vivo. An unchanged `S-144000` bill save then measured **53 frames, 2 janky (3.77%), p95 34 ms and p99 250 ms**. The bill still showed Party 1000, four items and ₹420. A follow-up ART method trace found about 196 ms of main-thread CPU within `EntryRepository.save`, including a full scan of the 144,000-element Compose state list. The repository and journal now scan the list's immutable snapshot view, avoiding per-element snapshot bookkeeping. Lint, focused journal/entry tests, and the 384 MB big-shop save/reopen/encryption/restore gate passed after this change. The latter reported 0.3 s for a PC save plus flush and 176 MB in use after restore.

That last source was built as the same non-debuggable, R8-optimized QA variant and installed over only `com.stockbook.app.perf`. The matched unchanged `S-144000` save measured **53 frames, 3 janky (5.66%), p50 14 ms, p95 34 ms, p99 200 ms**. Thus the worst observed save frame fell from 1,450–1,850 ms to 200 ms in these small samples. A QA process restart retained the shop and bill, and the all-Entries screen still showed 144,000 bills, `S-144000` at ₹420 with four items and the expected ₹6,04,80,000 sales total. The `am start -W` cold activity launch was 595 ms, but that figure excludes the remaining shop-loading time.

On the final APK, searching all Entries for `144000` displayed the exact `S-144000` result and ₹420 total: **82 frames, 10 janky (12.20%), p95 32 ms, p99 105 ms**, versus the original 900–950 ms search frames. Five full-list up/down scrolls measured **298 frames, 3 janky (1.01%), p50 13 ms, p95 15 ms, p99 17 ms**, with about **219 MB PSS**. Search and save now respond much better, but occasional 100–200 ms frames remain visible on a 60 Hz device. There is no evidence to promise that every action is perfectly lag-free for every two-year dataset, especially different photos, reports, encryption settings, and a much larger number of distinct items or parties.

The broad standard app unit suite was started as an extra regression check, but made no progress report for several minutes after entering `:app:testDebugUnitTest`, so it was stopped without a pass/fail conclusion. `ktlintCheck`, `:core:test`, the focused app suites, and the separate 384 MB big-shop gate passed. The live `com.stockbook.app` package and its data were never overwritten. The phone retains the isolated synthetic QA shop; the source changes remain uncommitted alongside the user's prior working-tree changes.

## Guarded bill journal update — 11 December 2026

The remaining save path still walked the entire entries table to find journal changes after editing one bill. A guarded path now takes the immutable entries-list backing value immediately before `EntryRepository.save` mutates the list, records the exact saved bill and any delivery challan that becomes billed, and passes those records to `ShopJournal`. The journal uses this hint only when that backing value is identical to the value it last recorded. Otherwise it runs its original full diff, which catches other edits and deletions. Other entry operations, sync merges, backup, and restore keep their existing full-table behavior. This avoids an extra O(144,000) journal walk for a normal bill save without trusting a stale hint.

Focused entry/journal tests and lint pass. New tests verify that a known bill edit appends only that bill, does not read all other bills, and that a stale hint falls back and writes both pending changes. Sync merger, sync property, journal epoch, and backup restore tests pass. The 384 MB large-shop gate passed again with 144,000 bills, 2,000 items, and 1,000 parties: PC open 2.9 s, one bill save and flush 0.2 s, full rewrite 4.1 s, encrypted reopen 4.8 s, restore 9.0 s, 174 MB heap after restore. These are PC timings, not Android frame times. The optimized benchmark APK passed R8 and vital lint and was installed over the separate `com.stockbook.app.perf` package.

On the connected vivo, the QA app still showed all **144,000 entries**, `S-144000` with four items and ₹420, and the expected ₹6,04,80,000 sales total. A matched unchanged save of that bill rendered 54 frames, 3 janky (5.56%), p50 15 ms, p95 29 ms, and **p99 200 ms**. This is essentially unchanged from the preceding 200 ms sample. The journal optimization makes the save algorithm scale better but did **not** visibly remove the last save hitch. A further short method trace produced an empty file twice; the phone subsequently slept and its notification shade/lock screen blocked a repeat and post-restart check. No new root cause can be assigned from those attempts. More invasive indexing changes are deferred until a usable trace or controlled measurement identifies the 200 ms work and their sync/delete/restore invariants are tested. The synthetic QA app was the only installed package changed; the live app remained untouched.

## Repeated vivo retest and release regression — 11 December 2026

With the vivo awake, three repeated unchanged `S-144000` saves on the journal-optimized QA APK measured p99 **65, 150, and 150 ms** (43–45 frames per run, two janky each). An isolated ART method trace of Save showed the main thread spending time in the below-cost warning's average-cost map and `EntryRepository.save`. The warning code now checks whether any sale line changed before requesting the shop-wide average-cost map; an existing below-cost bill stays accepted, while a newly lowered price still warns. Focused warning, entry, and journal tests and lint passed. The next optimized QA APK saved the same bill five times with p99 **200, 150, 150, 150, 150 ms**. Those frames did not demonstrate a gain, despite the trace no longer showing the unnecessary average-cost calculation.

That second trace exposed a separate post-save UI cost: `EntriesViewModel.refreshLarge` copied 144,000 bill references on the main thread before its background filter. `ShopState.entriesSnapshot()` now hands out Compose's immutable backing list in constant time; `ShopQueries` exposes it to the view model. Focused Entries, warning, and journal tests and lint passed. The 384 MB big-shop gate initially failed with `NoSuchFieldError` for Compose's generated `ShopState.Writer.$stable`: its custom Gradle task had skipped rebuilding a stale debug runtime JAR. Both the timing and big-shop tasks now depend on `bundleDebugClassesToRuntimeJar`. The rebuilt big-shop gate then passed save, full rewrite, backup, encryption, reopen, restore, and sync under the 384 MB heap limit (176 MB heap after restore).

The first optimized APK containing the snapshot change **crashed on cold start** in the isolated QA package. R8 had removed `ShopState.Writer` while a generated stability reference remained. A `@Keep` annotation on that internal class retained it in the next R8 mapping. The repaired optimized QA APK built with vital lint, installed over `com.stockbook.app.perf`, and opened the 144,000-bill shop. A second cold start had no crash notice and preserved the expected Home cash total. The live `com.stockbook.app` package was not touched. This release-build failure is why a successful debug test or build alone is not proof an optimized APK works.

### Final repaired QA APK on vivo

All results below are single automated interaction samples unless stated otherwise. Android `gfxinfo` percentiles are frame-duration buckets, so they should not be read as precise tap-to-response times. The synthetic business has 144,000 bills, 2,000 items, and 1,000 parties.

| Interaction | Frames and jank | p99 / verified result |
| --- | --- | --- |
| Five repeated unchanged `S-144000` saves | 45–49 frames each; two janky each | **133, 105, 133, 97, 97 ms**; every save returned the correct four-item ₹420 bill |
| Five all-Entries up/down scroll cycles | 288 frames; 3 janky (1.04%) | **19 ms**; p95 15 ms; one slow UI-thread frame; about 323 MB PSS |
| Search all entries for `144000` | 82 frames; 7 janky (8.54%) | **77 ms**; exact bill and ₹420 sales result |
| First Items tab after restart | 49 frames; 1 janky (2.04%) | **105 ms**; 2,000 items shown |
| First Parties tab | 50 frames; 1 janky (2.00%) | **77 ms**; Party 1000 shown |
| Return to Home | 51 frames; 1 janky (1.96%) | **65 ms** |

After those saves and search, another cold process restart showed no crash notice. Home still showed ₹6,04,80,000 cash; Entries still counted all 144,000 bills, and `S-144000` still had ₹420 with the expected sales total. The earlier APK's matched five-save sequence was 200/150/150/150/150 ms p99, so this final sequence is better in these small samples but is **not** a statistically controlled guarantee. The first Items opening varied: one earlier run hit a 700 ms frame, another cold run hit 150 ms, and the final build's run hit 105 ms. Occasional slow frames remain, including two on every measured save. Production signing, real user data, and long sessions with photos or more distinct products were not exercised by this retest.

### Final source verification

The complete CI-equivalent gate passed on 11 December 2026: `ktlintCheck`, `detekt`, core tests, all app unit tests, dedicated timing tests, the 384 MB big-shop tests, `koverVerifyAll`, `koverHtmlReportAll`, `lintDebug`, `assembleDebug`, and `assembleRelease` (including R8 and vital lint). Results: 70 core tests passed; 746 standard app tests ran with zero failures and seven skips; four timing tests and two big-shop tests passed. The first full run exposed a repeat daily backup failure when an existing same-day file could not be replaced on Windows. The backup writer now replaces the file with an atomic move where supported and a normal replacement move otherwise; a focused same-day repeat-backup regression passed, followed by the full green gate. This source verification does not extend the phone frame measurements or prove every interaction is lag-free.

## First opening and return after days — 11 December 2026

The installed live package was tested on the connected vivo, using its real small shop rather than the earlier synthetic 144,000-bill QA package. A copy of the phone's automatic backup was kept before installing a debug APK over the same package without clearing app data. The phone's backup settings showed automatic backup enabled and no repeating-bill rules. Thus repeating-bill catch-up did not explain this phone's delayed opening. Thermal state was normal. `gfxinfo` attributed the slow frames mainly to UI-thread work; its ordinary GPU frames were short.

An ART startup trace showed `ShopData.apply` taking about 148 ms on the main thread. Within that path, `ShopJournal.markAllWritten` took about 81 ms and `FileShopStorage.journalLineCount` about 74 ms. After moving journal counting into the background file read, a second trace showed `ShopData.apply` at about 87 ms, with about 46 ms spent opening linked-phone secrets. The load path now reads those secrets in the background and applies the loaded shop and warms indexes on a background dispatcher before publishing it to the screens. The PDFBox resource loader is initialized only when a PDF is first read. These changes target startup work regardless of how long the app has been closed.

A separate unlock trace showed the whole PIN screen recomposing while digits were entered, followed by an expensive first Home composition. PIN digit and checking state are now read in the small child composables that display them. In three observed PIN-to-Home runs on a build with this change, p99 was 53, 65, and 53 ms with 2.6–4.4% janky frames, compared with an earlier sample at p99 400 ms and 9/213 janky frames. These are short device samples, not a guarantee. A later cold-opening sample still had 4/50 janky frames and p99 300 ms. Initial Compose layout and runtime startup remain visible sources of occasional hitches.

Returning after more than 20 hours can also trigger the daily backup. Its large-shop snapshot captures immutable record-list backing values cheaply, but still copies the sync stamp maps on the calling thread before background writing. This remains a potential pause on a very large shop. Moving that mutable-map copy to another thread without coordinating writes could corrupt a backup; a safe persistence redesign and a dedicated high-volume return-from-days trace are needed before claiming this path is fully smooth. The changes here preserve backup contents and add a test that a captured snapshot does not change when later records are added.

### Final verification and installed variant

The complete app unit suite passed with **748 tests, zero failures and seven skips** when run alone with one fork (46 minutes). Both backup UI classes that had timed out waiting for Compose idleness under a simultaneous R8/two-fork run passed when rerun alone. The separate gate passed `ktlintCheck`, `detekt`, core tests, coverage verification and report, `lintDebug`, `assembleDebug`, and R8-optimized `assembleRelease` with vital lint. The dedicated timing and 384 MB big-shop gates also passed. Parallel CPU contention explains the earlier test idleness failures more plausibly than a backup assertion, but the tests were not changed to force that conclusion.

The existing live package was a debug-signed app. A locally signed, R8-optimized release APK with the **same test certificate** was installed in place on the vivo; this did not clear data, and all seven original automatic backup files remained. The first optimized launch after installation reached the lock screen in **479 ms**, with a 150 ms p99 frame across only nine rendered frames. Two subsequent stopped-process launches reached it in **368 and 404 ms**, with 150 ms p99 frames. Three corresponding PIN-to-Home transitions had p99 **81, 150 and 105 ms** with 3 janky frames each. The same final source installed as a debug APK showed two repeat cold launches at **1,056 and 817 ms**, cold p99 300 ms, and PIN-to-Home p99 450 ms in both runs. These short samples show why the optimized build matters on this device, but its first frames still miss deadlines. The locally signed release APK is for this existing test installation; it is not a production-signed publishing artifact.

## Lag sweep — 14 and 15 December 2026

Optimized speed copy (`com.stockbook.app.perf`, `:app:assembleBenchmark`) on the vivo (60 Hz). Shops made by the
fixture script: two years (9,500 bills, 1,500 items, 400 parties, three repeating bills six months overdue) and a big
one (60,000 bills, 3,000 items, 1,500 parties). "Before" is the code of 61587b5.

| Situation | Before | After |
| --- | --- | --- |
| Items search, each letter | 1.2–1.75 s freeze | longest frame 150 ms (3,000 items) |
| Bill's item picker search, each letter | 1.8 s freeze | longest frame 73 ms |
| Restore with six months of repeating bills missed | two 1.3 s freezes | longest frame 150 ms |
| Import 1,500 items from CSV | 5 s freeze (293 frames skipped) | longest frame 150 ms, none skipped (file read and rows checked off the main thread; fresh shop) |
| Restore 60,000 bills | not measured | two frames of about 450 ms |
| First opening after install (two-year shop) | 514–530 ms | 437–466 ms with the baseline profile |
| Reports, accounts, attendance, activity log | 36–109 ms longest frame | unchanged (already fine) |

With 60,000 bills, scrolling stays under 1.3% janky frames and searching bills stays under 40 ms per frame. Opening
that shop takes about 3.8 s of reading in the background with a spinner; the remaining long frames then are Android
drawing the spinner while every core is busy reading, not app code (recorded trace).

Causes found and fixed:
- Item search built a regular expression and split every name for every item on each letter (`ItemSearch.Query`).
- Turning encryption on after a restore waited on the main thread for the whole shop to be written.
- Missed repeating bills were saved one at a time, each a full save; now one change (`EntryRepository.addAll`).
- Item import, price list members and barcode labels saved the shop once per row; now one change each.
- Photos (up to a second for a camera picture) and picked files (downloaded from Drive while read) were handled on
  the main thread.
- Lists were sorted again on every tap; the tabs kept no scroll position; Home recomputed its figures on return.

The baseline profile (`app/src/main/baseline-prof.txt`) was recorded on the un-minified capture copy
(`-Pstockbook.profileCapture=true`): fresh setup with every skip, restore from a file, every tab, searches, a bill
with the item picker, reports and tools; then `adb shell cmd package dump-profiles --dump-classes-and-methods
com.stockbook.app.perf` and the two files merged. R8 rewrites it to the shrunk names. Record it again after big
changes to the screens.
