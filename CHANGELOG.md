# Changelog

All notable changes to Stock Book. Newest first. Versions follow `versionName` in `app/build.gradle.kts`.

## Unreleased

### Fixed
- "Get import template" (Items menu) could close the app if sharing the file failed.
- Sync: a phone whose clock was wrong could overwrite newer edits. Phones now use a hybrid logical clock, so an edit
  made after a sync is always newer than what that sync delivered.
- Sync: two edits with exactly the same stamp now resolve the same way on every phone.
- Sync: a new phone joining a main phone that had no items or bills yet crashed.
- A save refused by the data layer (staff role, last store, missing store) no longer reports "Saved".
- Deleting a bill left a blank white screen.
- CGST + SGST now always add up to the tax on the bill.
- Rates on bill PDFs show two decimals.
- With a year of bills (36,000) the app froze on start; start-up went from about 65 s to about 13 s on a test phone.

### Added
- Sync ignores records stamped more than two days ahead of the phone's clock and shows how many were skipped. A phone
  set months ahead can no longer drag every phone's clock forward, and a stamp near the largest possible value can no
  longer make a record impossible to edit; such stamps already on disk are repaired at start-up.
- Sync screen warns when the two phones' clocks differ by more than a minute.
- Save and delete functions return `SaveResult` (`Ok` or `Denied(reason)`); every refusal is shown on screen.
- Staff roles are enforced in the data layer, not only by hiding buttons.
- Encrypted phone-to-phone sync (ECDH P-256, AES-256-GCM); the pairing code is never sent.
- "Your data is not being saved" warning when storage is full, with recovery once space is freed.
- Bills that got the same number on two phones are renumbered after a sync.
- PIN hashes use 100,000 PBKDF2 rounds; older hashes are upgraded when the PIN is next typed.
- GitHub Actions workflow running tests, lint and a debug build.
- Release builds are minified and resource-shrunk (about 15 MB to 5 MB), with keep rules in `app/proguard-rules.pro`.
- LICENSE file (proprietary, all rights reserved). CONTRIBUTING.md and the templates say outside contributions are not accepted.

### Changed
- Build: Android Gradle plugin 9.5.1, Gradle 9.9.1, Kotlin 2.4.21, compile and target SDK 37, Compose BOM 2026.09.00,
  current AndroidX libraries, Robolectric 4.18, current GitHub Actions. Android lint reports no issues.
- Code style: ktlint (120-character lines) runs in CI; all code reformatted.
- `util/Backup.kt` is now `util/AutoBackup.kt` and `util/Printer.kt` is now `util/ThermalPrinter.kt`.
- Sync merges apply changes to a plain copy and update each list once: replacing 30,000 records went from about 4.9 s to well under a second. The large-sync test now checks that merge time grows in proportion to the number of records instead of using a fixed time limit.
- Party and cash/bank balances are added up in whole paise, so thousands of small amounts no longer drift.
- Sync merges find records by position instead of scanning lists (large first syncs are much faster).
- Bill rules moved out of the bill screen into `data/BillRules.kt`.

## 3.0

First version in this repository: stock, GST billing, party ledgers, cash and bank, double-entry books, reports,
bank reconciliation, Tally / e-invoice / e-way bill exports, staff roles, backups, 8 languages.
