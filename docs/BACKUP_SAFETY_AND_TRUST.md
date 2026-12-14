# Backup safety, recovery and user trust

Review and device trials: 12 December 2026. Vivo V2507, Android 16. This report separates implemented controls, observed tests and remaining limits. It contains no account credentials, backup passwords or recovery codes.

## What a shop owner needs

The useful promise is specific: **recover the shop as of the last successful backup, on a replacement phone, using the same Google account and the backup password or recovery code**. A switch being on, a file existing, or a reassuring icon does not establish this. Changes made after that backup may be missing. A copy stored only on the lost phone cannot recover it.

The previous Settings list gave several mechanisms equal prominence. Its main trust problem was that a daily phone copy, a chosen cloud provider folder and a directly verified Drive upload looked like interchangeable protection. They are not interchangeable.

| Existing option | User value | Treatment |
| --- | --- | --- |
| Google Drive backup | Automatic copy away from the phone, with photos and a replacement-phone recovery flow | Primary option. Show actual upload time, current progress and errors. No green success before a successful copy. |
| Save a backup file now | Portable full copy with photos; the owner controls its destination | Primary option. Write and read back the file before reporting success. A provider accepting a file does not prove its upload completed. |
| Restore from backup | Recover an exported ZIP or JSON file | Primary option. Preview saved/current record counts, explain replacement and keep an undo copy first. |
| Backup password | Protect confidential exported/cloud copies | Keep visible. Explain whether protection is on. Retain compatibility with older passwords and files. |
| Automatic daily backup | Recover from recent mistakes on the same phone | Keep under More backup options. State that it contains data, excludes photos, and depends on opening the app. |
| Choose backup folder | Additional daily copies in a chosen location | Keep under More backup options. Preserve permission failures and destination errors. Downloads is still on the phone. |
| Restore automatic backup | Daily history and undoing a restore | Keep accessible under More backup options and through Settings search. An error must not disappear behind a collapsed group. |
| Share backup | Convenient transfer of a full copy | Keep under More backup options. Sharing is not proof the recipient retained a copy. Password status remains visible. |
| Android's phone backup | Additional system-managed recovery | Secondary. StockBook cannot confirm its completion. It excludes this app's photos and should not be the only recovery method. |

The updated Settings hierarchy exposes Drive, full-file save, file restore and password first. Remaining tools are grouped without removing them. Search still finds collapsed tools. Failed local copies keep their settings visible. The supported languages include the new status and safety explanations; native-speaker review of the translations remains desirable.

Android Auto Backup has system conditions and a 25 MB per-app cloud quota; it is not equivalent to StockBook's direct Drive backup. See [Android Auto Backup](https://developer.android.com/identity/data/autobackup). Direct Drive copies use the app's hidden application-data folder and a narrow permission scope, rather than access to arbitrary personal Drive documents. Users can delete that folder, so an old success record is not permanent proof of a copy. See [Drive application data](https://developers.google.com/workspace/drive/api/guides/appdata).

## Safety changes implemented

- **A restore is a transaction.** The current raw records, encryption identity and photos are retained and checksummed before replacement. A durable pending marker lets startup recover an interrupted operation. The marker is removed only after restored files are flushed. A damaged recovery copy is rejected before deleting current files. If recovery cannot finish, the app blocks normal use and gives recovery guidance instead of opening an empty shop or asking for an unrelated password.
- **Restore undo includes photos.** The before-restore copy is a verified full ZIP, rather than a data-only JSON copy. Existing JSON history remains readable.
- **Backups pin the business and key.** Records, settings, destination, photo folder and generation are captured before background work. A late completion cannot update another business or a restored generation. Queued status updates recheck identity on the main thread.
- **Operations coordinate.** Automatic, manual and Drive backup work share a reservation with restore. The UI waits asynchronously. Accepted phone-sync sessions are checked against the active generation before reading or mutating it; stopping a listener alone was insufficient to invalidate already connected clients.
- **Verification reads the complete file.** Typed record parsing, ZIP CRCs, encrypted end markers, safe entry names, duplicate checks and bounded photo/metadata reads reject incomplete or malformed input. New full ZIPs declare photo names, sizes and SHA-256 hashes in a manifest. Missing or changed declared photos fail verification. Older files remain supported with their original checks; absence of a legacy manifest cannot establish that a photo was never omitted.
- **A failed copy does not prune good history.** Daily files are staged, verified and then replaced. Chosen-folder retention is scoped by business filename prefix, so one shop does not prune another shop's copies.
- **Provider state is honest.** A successful file write/read through a cloud document provider is labelled as saved to the provider, with upload unconfirmed. It no longer suppresses the off-phone reminder as if direct Drive verification had occurred.
- **Destructive account actions are explicit.** Turning Drive backup off keeps its copies by default. Deleting the copies requires a separate confirmation explaining that it affects every business in that Google account and cannot be undone.
- **Main-thread work is reduced.** Backup capture omits unused sync metadata. Photo copying, restore preparation and encryption work run away from the UI thread. Thumbnail decoding also moves off the UI thread, with a bounded 8 MiB cache keyed by business path, image version and requested size.

These controls improve failure handling; they do not establish an absolute guarantee against failing storage, lost credentials, remote deletion, account loss or every possible process interruption.

## Physical recovery evidence

The live `com.stockbook.app` package was not cleared or used as a restore target. All destructive trials used the separately installed `com.stockbook.app.qatrial` package and the synthetic `backupqa20261212` business. Test exports were separately named. Opening the real app triggered its existing seven-day daily-backup rotation: the phone now has 6–12 December, with the overlapping six files matching the original PC copies byte-for-byte. All seven original 5–11 December files remain preserved on the PC. No restore was applied to the live shop.

The 11 December safety copy and the live app's 12 December daily copy also have identical business-record JSON bodies: two stores, three items, two parties, eight entries, two accounts, one staff member and 39 audits. Only backup/status metadata is outside that record-body comparison.

1. Saved a full QA ZIP through Settings and Android's file picker. Independent PC checks confirmed ZIP integrity, its photo manifest and the photo hash.
2. Saved an encrypted four-item baseline, then added a fifth synthetic item. The restore preview showed four saved items against five current items, both with six bills.
3. Restored the baseline through the normal UI. Four items remained after a process restart. The restored photo SHA-256 was `35e4aec24f3591983202d3a9660c24d37d62aa9e709625a9975a6bb1839f1c7e`, matching the original fixture.
4. Selected the labelled before-restore copy. Its preview showed five items; restoring it brought both synthetic additions back. The photo hash still matched.
5. Used the user-authorized Google account for the QA business. A new cloud copy completed, and Older copies listed the expected six-bill snapshots.
6. Cleared only the disposable app's local shop/key state, retained its synthetic business namespace to isolate remote writes, and installed the non-debuggable R8 build. The setup screen found its cloud copy. A wrong password was rejected. The correct password restored all five expected items, with six bills in the selected copy. A subsequent stopped-process restart retained the five items. An encrypted full export of that recovered shop was independently decrypted on the PC: its final authentication marker and ZIP checks passed; it contained five items, six entries, two parties, one store and two accounts, and the photo SHA-256 still matched the original fixture.

7. Generated a new recovery code for only the QA business, uploaded its recovery wrapper, cleared the disposable local state again and installed the final optimized QA build. An incorrect code was rejected; the correct code restored the copy without the old local key or password. The generated code was not included in source or this report. This trial exposed a retry-form problem: switching back from a failed attempt reset the entry mode and selected copy. The UI correction retains those choices in the found-copies phase while clearing the entered secret.

The namespace seed is a deliberate test-isolation measure; this is not a claim that an entirely unmodified Play Store installation was tested. The trials establish password and recovery-code recovery without the old local data/key on this Vivo, for this account and these copies. A second physical phone, loss of Google-account access and every OEM's storage provider are separate scenarios. A separately truncated encrypted QA file was also rejected before a restore confirmation; the five-item shop remained intact. The final optimized build also generated a checked QA ZIP and opened Android's share sheet successfully; the sheet was cancelled without sending it. The chosen-folder trial granted only the newly created `StockBook_QA_Backups_20261212` folder and wrote `StockBook_auto_backupqa20261212_2026-12-12.json`; Settings correctly labelled it as on-phone storage.

## Reported lag: what was measured

The debug QA app missed 9 of 193 frame deadlines in a mixed scrolling/tab sample, with p95 34 ms and p99 53 ms. Debug results are useful for finding stalls but unsuitable for claiming release performance.

The existing real installed app is non-debuggable. Three Home scroll samples had 148/145/148 frames and respectively 2/1/2 missed deadlines (1.35%, 0.69%, 1.35%). All three had p95 14 ms and p99 16–17 ms. Opening Items, Parties, Entries and Settings separately still produced short hitches: p99 89/85/48/77 ms in these small samples.

A local Perfetto trace of those real-app transitions contained four main-thread frame slices of 47–67 ms. They spent 41–62 ms running on CPU, with substantial animation and view-recording work. This supports investigating screen rendering and first-use composition; it does not identify one Kotlin method as the complete cause. Thermal status was 0 during the initial check.

The updated optimized QA build, before the asynchronous thumbnail change, had three Home scroll samples at p95 13–14 ms, with 2/4/2 missed deadlines out of 145/169/150 frames. Different shops and gestures prevent treating this as a controlled before/after comparison against the real app. Photo loading on the UI thread was separately established in source and corrected; the matched post-change check follows below.

A subsequent matched test installed the pre-thumbnail-fix and updated optimized QA APKs over the same five-item shop. Each ran three cycles of Items → Parties → Entries → Settings → Home. The first Items sample improved from p95/p99 69/113 ms to 19/77 ms, but total missed deadlines stayed essentially unchanged: 12/574 frames before and 13/619 after, about 2.1% in both samples. Repeated tab transitions still had long-tail frames. Diagnostic full ahead-of-time compilation of only the QA package also left short transition hitches; it is not a shipped fix or proof that a Baseline Profile would solve them. The remaining cost needs UI composition/rendering work, with controlled follow-up measurements. No universal lag-free claim follows from the photo fix.

`gfxinfo` samples and short traces are diagnostics, not a statistical guarantee for every interaction or two years of arbitrary data. First composition, runtime compilation, CPU scheduling and display deadlines can still produce missed frames. Further improvements should be measured on optimized builds; a journey-specific Baseline Profile is a reasonable follow-up, but cannot replace fixing blocking work.

## Review and final checks: 14 December 2026

A second review of this work found and fixed:

- **Recovery in another business:** one that never had a photo had no photo folder to recover into, so an interrupted restore could not be undone and the shop stayed closed. Its staff phone secrets, kept outside its data folder, were also missing from the rollback copy.
- **Restores refused for nothing:** a daily or Drive backup finishing at that moment counted as a change to the shop. A restore now waits its turn before noting the shop's state (`AppContainer.restorePoint`).
- **After a failed restore** the shop is closed before its files change and reopened the normal way, so no screen reads it meanwhile.
- **Leftovers:** temporary files of a backup or restore that Android cut short are deleted at the next start (`BackupLeftovers`).
- **Messages:** a changed shop and a restore that couldn't be finished each say so, in every language. Shared backups have readable names again.
- **Entries:** the list no longer stays on "loading" when a shop passes 10,000 entries while the tab is open.

The complete gate passed on this code: `ktlintCheck`, `detekt`, `koverVerifyAll`, `lintDebug`, `assembleDebug` and `assembleRelease`, with 70 core, 771 app (7 skipped), 4 timing and 2 big-shop tests and no failures.

On the Vivo, the debug QA copy (a second business with encryption on) restored a five-item backup over six items and undid it, with the photo unchanged. An interrupted restore was then simulated by hand: a pending rollback copy, a damaged data file, no photo folder and a leftover folder. Opening the app recovered all six items and the same photo, and removed the leftovers. Sharing a backup was opened and cancelled.

Later that evening the debug QA copy restored its newest Google Drive copy (five items, photo unchanged), and the optimized QA build restored the safety copy made before it (six items) and undid that (five items, the same after a fresh start). No crash.

GitHub's CodeQL check failed on the pushed code with one high finding, `java/zipslip` where `AutoBackup.readZip` writes photos. Names that leave the photo folder were already refused, but in `safePhoto`, where the scanner doesn't look: its rule (`PathSanitizer.qll`) wants the folder and ".." checks around the write itself. They are now there as well, and `BackupStreamTest` refuses nine hostile names. The lower finding, `java/android/insecure-local-authentication`, stays open: the fingerprint opens the app's lock screen but is not tied to an encryption key.

Not tested on 14 December: a phone with full storage.

## Earning preference beyond backup

Shop owners need fast billing, correct stock and balances, useful recovery, understandable errors and dependable support. A backup badge cannot compensate for incorrect business results or a slow checkout. The strongest trust evidence is a recovery the owner can understand and repeat: the account and copy time are visible, exports remain under their control, destructive actions are clear, and problems lead to a specific next step.

Avoid claims such as “never lose data”, “100% secure” or “always zero lag”. Prefer the narrower statement backed by the recovery trial: a checked, password-protected copy can recover the shop as of its recorded backup time. Keep a second portable copy away from the phone, and retain the password or recovery code independently of that phone.
