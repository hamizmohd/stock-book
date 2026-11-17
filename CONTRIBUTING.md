# Contributing

Stock Book is proprietary software (see [LICENSE](LICENSE)). **Outside contributions are not accepted:** please don't
open pull requests. Bug reports are welcome as issues. The rest of this page is for the owner and anyone working on
the code with the owner's permission.

Stock Book is proprietary software (see [LICENSE](LICENSE)). **Outside contributions are not accepted:** please don't
open pull requests. Bug reports are welcome as issues. The rest of this page is for the owner and anyone working on
the code with the owner's permission.

## Work rule

- One change per branch and pull request. Keep commits small.
- Run the tests before every merge. All of them pass on `main`, so a failure means the change broke something.

```
gradlew.bat testDebugUnitTest        (Windows)
./gradlew testDebugUnitTest          (macOS / Linux)
```

The full suite takes about 10 minutes (each test class runs in its own JVM). While working, run one class:

```
gradlew.bat testDebugUnitTest --tests "com.stockbook.app.RulesAndRolesTest"
```

## Before opening a pull request

- [ ] Tests pass, and a test covers the change (a bug fix gets a test that failed before the fix).
- [ ] `gradlew.bat lintDebug` reports no issues, and `gradlew.bat ktlintCheck` passes (`gradlew.bat ktlintFormat` fixes most
      style problems; lines must stay within 120 characters).
- [ ] New text shown to the user is wrapped in `t("...")` and has a Hindi entry in `util/Hindi.kt`
      (`AppLogicTest.everyPhraseHasHindi` fails otherwise).
- [ ] Anything that changes stored data keeps old data files and backups loading (see `docs/DATA_FORMAT.md`).
- [ ] `CHANGELOG.md` has a line under "Unreleased".

## Where things are

The README has a file-by-file table. Rules of thumb:

- Data changes go through `data/Db.kt`. Its save and delete functions return `SaveResult`; check it before
  telling the user something was saved.
- Rules that decide whether a bill may be saved live in `data/BillRules.kt`, not in screens.
- Screens should not walk every bill on each redraw. Use the grouped lookups in `Db`
  (`partyEntries`, `itemEntries`, `storeEntries`) and `remember(Db.revision, ...)` for sums.

## How to release

1. Start on `main` with every check passing (`gradlew.bat ktlintCheck testDebugUnitTest lintDebug assembleRelease`).
2. Raise `versionCode` by 1 and set `versionName` in `app/build.gradle.kts` (for example 3.1).
3. In `CHANGELOG.md`, rename "Unreleased" to the new version and start a new empty "Unreleased" section above it.
4. Commit: `Release 3.1`.
5. Tag that commit with the version, prefixed with v: `git tag -a v3.1 -m "Stock Book 3.1"`.
6. Build the file for Play: `gradlew.bat bundleRelease` (needs the upload key, see `publish/PUBLISHING.md`).
7. Push the commit and the tag: `git push origin main` and `git push origin v3.1`.

Each version in `CHANGELOG.md` has a tag (`git tag` lists them). Version 3.0 is tagged at commit `10b6369`.
