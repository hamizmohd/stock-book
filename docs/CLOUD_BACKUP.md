# Google Drive backup and new-phone restore (design 8 Dec 2026, built 9 Dec 2026)

## The promise

An owner who loses, breaks or changes a phone installs Stock Book, taps **"Get my shop back from Google Drive"**,
signs in with the same Google account, types the backup password (or the recovery code), and gets the shop back —
items, parties, bills, settings and item photos — as of the last backup, normally a few hours old. Other businesses
are added on the new phone and each gets its own copy back (see "Restoring on a new phone"). No Stock Book server:
the files live in the owner's own Google Drive, in the app's hidden folder, encrypted on the phone before upload.

Not promised: two phones used at the same time staying in step over the internet (Wi-Fi sync and staff phones do that
on one Wi-Fi; syncing through Drive is a possible later step). A restore is a copy of the shop at one moment.

## What existed before this build, and why it was not enough

| Way | What it does | Gap |
|---|---|---|
| Daily backup on the phone | `AutoBackup.runIfDue`, last 7 kept, when the app opens | Lost with the phone |
| Daily copy to a chosen folder (SAF; Drive works) | Optional; data only (`.json`) | No photos; most owners never choose a folder; a new phone must find the file by hand |
| "Back up to Google Drive now" | Full `.zip` with photos, saved where the owner picks | By hand: forgotten |
| Android's own Google backup (`data_extraction_rules.xml`) | Copies the data file when the phone's backup is on | Off on many phones, can't be checked, 25 MB limit, no photos, restores only during install. The Settings row says it copies photos: **it does not** |
| Setup on a new phone | Four steps for a new shop, or the demo | No "I already have a shop": restore is hidden in Settings |

## Design

### Storage: Drive's app data folder

- Scope `https://www.googleapis.com/auth/drive.appdata` only: the app sees nothing else in Drive, and nothing else
  sees its files (Google lists the scope as non-sensitive: no paid security review). Files count against the
  owner's Drive space (15 GB free).
- Sign-in is Google's account chooser and consent (`Identity.getAuthorizationClient`, `play-services-auth`). The
  chosen account's address is read from Drive (`about.get`) and kept, so background backups ask for that account.
- Drive is called over HTTPS with `HttpURLConnection` (no Google API client library): list, resumable upload, download,
  delete, about. `DriveStore` behind a `CloudStore` interface; tests use a fake store and a local HTTP server that
  answers like Drive.

### Files (one flat space, names start `sb1.`)

| File | Content | appProperties (readable by Google) |
|---|---|---|
| `sb1.<biz>.snap.<yyyyMMdd-HHmmss>.sbk` | A `.zip` with `stockbook.json` (the shop's lines, as in a full backup) and `cloud.json` (business name, app version, bills, photo list `file → hash`), locked with the backup password's key (SBK2) | `kind=snap`, `biz`, `key` (key id), `at`, `bills` |
| `sb1.<biz>.photo.<key>.<hash>.sbk` | One item photo, locked the same way | `kind=photo`, `biz`, `key` |
| `sb1.<biz>.recovery.sbk` | The backup key locked with the recovery code | `kind=recovery`, `biz` |

`<biz>` is the business id (`main`, or the id in `Businesses`), `<key>` the first 8 hex digits of SHA-256 of the
backup key, `<hash>` SHA-256 of the photo file. Nothing readable names the shop or its customers.

### Backing up (`CloudBackup.run`)

1. Skip if: not turned on, a staff phone, the demo shop, no backup password, or nothing changed since the last good
   cloud copy (the data's revision and the photo list are compared).
2. Write the snapshot to a temporary file (streamed, locked), then **open it like a restore would** (`verify`): only a
   copy that can be restored is sent.
3. Upload each photo not yet in Drive under the current key (by hash; found by listing once per run). Unchanged
   photos are never sent again.
4. Upload the snapshot with a resumable upload (8 MB pieces; an interrupted upload continues). Drive's MD5 of the file
   must equal the MD5 of the bytes sent, or the copy doesn't count.
5. Only then: "Last safe copy" is now (`markSafe`), and old copies are pruned (below).

If the copy in Drive was checked less than a day ago and nothing changed, nothing is sent; after a day the app lists
Drive once to make sure the last copy is still there (an owner may have emptied the app's data in Drive), and makes a
new one if not.

Errors are saved with a kind (`CloudState.problem`, text in `CloudText.problemText`). Ones the owner must fix show on
Home's "Needs attention" at once: **sign in again** (account removed or access withdrawn), **Drive is full**, **set a
backup password**. Ones that pass by themselves (no internet, Google busy, a copy that failed its check, a phone-side
write error) are retried by WorkManager and only show after 3 days without a copy: "No Google Drive copy since …".
Drive calls retry with growing pauses on 429/5xx and dropped connections; a 401 renews the token once; an upload
interrupted mid-way resumes from what Drive has.

### When it runs

- After sign-in: at once (with progress: "Sending photos: 34 of 120", "Sending the shop: 2.1 of 6.4 MB").
- In the background (`CloudWorker`, WorkManager, needs internet, not on low battery): a periodic check every 6 hours
  (`cloud-backup`), and one 30 minutes after the app leaves the screen (`cloud-backup-after-close`, replaced each
  time, so it runs after the last use). So a shop that worked today has a copy today even if the app isn't opened
  again. The worker waits for the shop to load and does nothing if nothing changed.
- "Back up now" in Settings → Google Drive backup.
- The open business is backed up; another business is backed up when it is the open one. One run at a time
  (`CloudService` holds a lock).

### Keeping older copies

Kept per business: the 3 newest, the newest of each of the last 7 days, of the last 4 weeks and of the last 12
months. Others are deleted after a good upload. A photo is deleted when no kept copy can need it: not in the shop now
and missing from it for more than 400 days (recorded on the phone; a new phone starts counting again, so it errs on
keeping).

### Password, recovery code

- Drive backup needs a backup password (the existing one: it also encrypts the data on the phone). Without one, the
  turn-on steps ask for it first.
- On turning on, the app makes a **recovery code** (20 letters and digits in 4 groups, no look-alike characters) and
  shows it once: write it down or share it to yourself. The backup key is stored in Drive locked with the code, so a
  forgotten password doesn't lose the shop. A new code can be made any time (the old one stops working).
- Changing the password: the next copy is made under the new key at once, photos are sent again once under the new key,
  the recovery file is re-locked. Older copies still need the old password (the copies list says so).

### Restoring on a new phone

Setup's first step has a card: **"Already use Stock Book?"** with **"Get my shop back from Google Drive"** and
**"From a backup file"** (a `.zip`/`.json`, as in Settings).

1. Choose the Google account (`CLOUD_RESTORE` screen).
2. The app lists what it finds: each business's newest copy with its date and number of bills (from appProperties),
   the main shop first. Nothing found: say so, name the account, offer another account or a new shop.
3. Pick one, type the backup password (or "Forgot the password? Use the recovery code").
4. Download, open and check every record, fetch the photos (a missing photo is counted and reported, never blocks the
   restore), replace the shop. Progress shown; on any failure nothing changes.
5. The phone's data encryption follows the restored backup password, setup is marked done, and Drive backup is on for
   this phone with the same account. If the recovery code was used, this phone keeps it so new copies stay openable
   with it.
6. Other businesses: the done screen says how many more are in Drive and how to get them: add a business in Settings
   → Businesses, open it, then Google Drive backup → Older copies.

Settings → Google Drive backup → **Older copies** lists the kept copies of every business (the open one first) and
restores one into the open business after a confirm that names its date; the shop as it is now is saved on the phone
first. A copy made under the current password opens without typing it.

### Settings

Data backup section, top row **Google Drive backup** ("Off", "On · last safe copy …", or the problem):
- Off: "Keep a copy in your Google Drive, ready for a new phone…" → Turn on (backup password if none → account →
  recovery code → first copy).
- On: account, last copy, Back up now, Older copies, Recovery code (make a new one), Turn off (asks: keep the copies in
  Drive, or delete them). A sign-in problem shows "Sign in again".

The old "Back up to Google Drive now" row is now "Save a backup file now" (a `.zip` saved anywhere). Android's own
backup has an honest row at the end of the section: it copies the data (not the photos) if it is on in the phone's
settings, and can't be checked from the app. Home's "Keep your shop safe" offers Google Drive backup first.

Staff phones and the demo shop never back up to Drive (`CloudRunner.backsUp`). Setup (account, recovery key wrapped by
the phone's Keystore key) lives in `filesDir/cloud`, which Android's backup rules leave out.

## Owner's one-time Google setup

1. console.cloud.google.com → new project "Stock Book".
2. APIs & Services → enable **Google Drive API**.
3. OAuth consent screen: External; app name, support email, logo; scope `drive.appdata`; while testing, add the test
   Google accounts as test users. Before release: publish and pass brand verification.
4. Credentials → OAuth client ID → **Android**, one per package and signing key: `com.stockbook.app` with the debug
   key (this PC), the upload key and Play's app signing key; `com.stockbook.app.qatrial` with the debug key.

No client id goes in the app: Google matches the package name and signing key.

## Status (9 Dec 2026)

Built, in `data/cloud/` (`DriveStore`, `CloudBackup`, `CloudState`, `CloudSetup`, `CloudRunner`, `GoogleTokens`,
`CloudService` + `CloudWorker`) and `ui/settings/Cloud*` (Settings screen, new-phone restore, texts), translated into
all seven languages. Tests: `DriveStoreTest` (local HTTP server answering like Drive: resumable upload, 401 renewal,
retries, dropped connections), `CloudBackupTest` (fake Drive: copies, photos, recovery, pruning, restore),
`CloudRunnerTest`, `CloudTextTest`, `CloudScreenTest` (Robolectric).

Left: the owner's Google setup (above), then a phone test with a real account on the QA copy (turn on, back up,
remove the app, restore, recovery code, turn off and delete), the full check, and a push.

## Validation update (12 December 2026)

The owner completed Google Cloud publication. The connected Vivo successfully backed up the isolated QA business to
the owner-authorized account. After clearing only that app's local data/key state, the non-debuggable R8 QA app found
the copy, rejected a wrong password and recovered the shop with the correct password. Its five items and six entries
survived another stopped-process restart. An independent full-export check confirmed the recovered photo's SHA-256
matched the original. The synthetic business namespace was retained during the fresh-data trial to isolate cloud writes.

Settings now distinguishes an uploaded/checked copy from merely enabling backup or saving through a provider. Less
common tools are grouped under More backup options but remain searchable. Restore uses durable raw-file/photo rollback
and generation checks, and deleting all businesses' cloud copies requires a separate explicit confirmation. The owner
can still turn backup off while retaining copies. Details and remaining test boundaries are in
[Backup safety and user trust](BACKUP_SAFETY_AND_TRUST.md). The QA result does not certify an untested Play signing
certificate or a second physical device. A separate fresh-data recovery-code trial also passed on the Vivo: an incorrect
code was rejected and the generated QA code recovered the uploaded copy without the old local key or password.
