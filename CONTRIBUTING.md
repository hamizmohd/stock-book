# Contributing

Stock Book is proprietary software (see [LICENSE](LICENSE)). **Outside contributions are not accepted:** please don't
open pull requests. Bug reports are welcome as issues. The rest of this page is for the owner and anyone working on
the code with the owner's permission.

## Work rule

- One change per branch and pull request. Keep commits small.
- Run the tests before every merge. All of them pass on `main`, so a failure means the change broke something.

```
gradlew.bat :core:test testDebugUnitTest        (Windows)
./gradlew :core:test testDebugUnitTest          (macOS / Linux)
```

`:core:test` runs the business rules' plain JUnit tests (records, money, roles, totals, sync rules) in seconds.

The full suite takes about 10 minutes (each test class runs in its own JVM). While working, run one class:

```
gradlew.bat testDebugUnitTest --tests "com.stockbook.app.RulesAndRolesTest"
```

## Test speed

Each test class runs in its own JVM (`forkEvery = 1`, 2 GB heap), and several run side by side: half the CPU cores,
at most 4, and no more than memory allows (2 GB per test JVM, about 3 GB kept for Gradle and the system). Override
it with `-Pstockbook.testForks=N`; CI uses 2. In PowerShell quote it: `"-Pstockbook.testForks=1"`.
`gradle.properties` also turns on parallel builds, the build cache and the configuration cache.

Measured on the owner's PC (12 cores, 7.7 GB of memory, so 2 test JVMs), `gradlew testDebugUnitTest --rerun-tasks`:

| Setting | Time |
|---|---|
| Before (one test class at a time) | 10.8 min |
| 2 test JVMs side by side (three runs) | 6.9, 6.7, 6.6 min |
| 3 test JVMs (tried, not faster: memory is the limit) | 6.9 min |

On a machine with 16 GB or more, 4 test JVMs run side by side.

`StorageTest` times opening a year of data, which uses every CPU core, so next to other test JVMs it took twice as
long and failed its limit. `testDebugUnitTest` leaves it out and then starts `testDebugTimingTests`, which runs it on
its own. Add any new test with a time limit on multi-threaded work to `timingTestClasses` in `app/build.gradle.kts`.
If it still fails on time, check free memory: an old Gradle daemon can hold gigabytes for hours. `gradlew --stop`
freed enough on the owner's PC to take "opening a year of data" from 5.3 s to 0.9 s.

## Test coverage

Kover measures which lines the unit tests run. `gradlew koverHtmlReportAll` (app and :core together) writes the report to
`app/build/reports/kover/htmlAll/index.html`; `gradlew koverVerifyAll` fails if line coverage drops below 81%
(it was 82.2% when the gate was set). CI runs the gate and keeps the report. Raise the gate when coverage goes up.

## Before opening a pull request

Run the check from the `StockBook` folder and make sure it really ran: the output must show
`Task :app:testDebugUnitTest` and the test count in `app/build/test-results/` must match the README. A command
started in the wrong folder fails quietly and can look like a pass.

- [ ] Tests pass, and a test covers the change (a bug fix gets a test that failed before the fix).
- [ ] `gradlew.bat lintDebug` reports no issues, and `gradlew.bat ktlintCheck` passes (`gradlew.bat ktlintFormat` fixes most
      style problems; lines must stay within 120 characters).
- [ ] New text shown to the user is wrapped in `t("...")` and has a Hindi entry in `util/Hindi.kt`
      (`AppLogicTest.everyPhraseHasHindi` fails otherwise).
- [ ] Anything that changes stored data keeps old data files and backups loading (see `docs/DATA_FORMAT.md`).
- [ ] `CHANGELOG.md` has a line under "Unreleased".

## Where things are

The README has a file-by-file table. Rules of thumb:

- Data changes go through a repository (`data/repo/`, from `context.container`). Saves and deletes return `SaveResult`; check it before
  telling the user something was saved.
- Rules that decide whether a bill may be saved live in `data/BillRules.kt`, not in screens.
- Screens should not walk every bill on each redraw. Use the grouped lookups in `ShopQueries`
  (`partyEntries`, `itemEntries`, `storeEntries`) and `remember(shop.dataRevision, ...)` for sums.

## How to release

1. Start on `main` with every check passing (`gradlew.bat ktlintCheck detekt :core:test testDebugUnitTest lintDebug assembleRelease`).
2. Raise `versionCode` by 1 and set `versionName` in `app/build.gradle.kts` (for example 3.1).
3. In `CHANGELOG.md`, rename "Unreleased" to the new version and start a new empty "Unreleased" section above it.
4. Commit: `Release 3.1`.
5. Tag that commit with the version, prefixed with v: `git tag -a v3.1 -m "Stock Book 3.1"`.
6. Build the file for Play: `gradlew.bat bundleRelease` (needs the upload key, see `publish/PUBLISHING.md`).
7. Push the commit and the tag: `git push origin main` and `git push origin v3.1`.

Each version in `CHANGELOG.md` has a tag (`git tag` lists them). Version 3.0 is tagged at commit `10b6369`.
