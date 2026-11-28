# Security

## Reporting a problem

Please do not open a public issue for a security problem. Use GitHub's "Report a vulnerability"
(Security tab of this repository) so it can be fixed before it is public.

## Threat model

### Connected staff workspace

Staff phones use Settings → Sync shop phones → Use this as a staff phone. The owner creates an invitation under
Staff & Roles → Approve staff phones, after owner confirmation. This uses a separate encrypted protocol on port
47652; its credentials cannot authenticate to full shop sync.

Each invitation is assigned to one staff record and store, expires unused after five minutes, and binds to the
first authenticated device public key. A bound session lasts at most eight hours. Grants and client keys live only
in memory: restarting either app requires a new invitation. Changing/removing staff or revoking a grant denies
subsequent requests. Approved information can still be photographed or copied; revocation cannot retract it.

The current workspace supports stock viewing and cash sales of ordinary items. Roles without sale permission
cannot create sales. Costs, bank records, customer history, staff PINs and settings are never serialized to the
client. Batch/serial/production items and other workflows must be handled on the owner phone. Sale prices, tax,
rounding, stock checks, identity and bill numbers are determined on the owner phone. Requests carry a retry ID
to prevent duplicate bills after a lost response. Successful responses wait for the storage writer.

Keep both apps open on the same Wi-Fi. No offline billing or background availability is promised. Staff displays
refresh every five seconds and clear after a failed refresh; a request always checks authorization at the owner.
Use a fresh installation for staff phones: this mode does not erase data previously copied by full shop sync.
Never give staff the full shop sync pairing code. Full shop sync remains a trusted owner-device feature.

Stock Book keeps a shop's books on the owner's phone. There is no server and no account.

### What is protected

| Threat | Protection |
|---|---|
| Staff using the shared phone do more than their role allows | Roles are checked where data is changed (the repositories in `data/repo/`), not only by hiding buttons |
| Someone picks up the phone and opens the app | PIN lock; wrong guesses are slowed (30 s after 5, doubling, up to 15 min) and the count survives a restart |
| Someone who learns a staff PIN, or finds the phone unlocked, changes the owner PIN, staff, backup password, sync or restores a backup | "Confirm it's you": the owner PIN (or the backup password) is asked again before these settings; one confirmation lasts 2 minutes |
| Changing the phone's date or time to skip the wait after wrong PINs | The wait runs on the phone's uptime clock, which the date setting doesn't move; a restart restarts the full wait |
| The owner forgets the PIN and is locked out of the books | "Forgot PIN?" on the lock screen: the backup password (checked against the stored key) lets the owner set a new PIN |
| A backup silently fails or is unreadable when it is needed | Each automatic backup is read back after writing; a failure is shown on Home until a good backup is made. Home also reminds the owner when no copy is off the phone or no backup password is set |
| A backup or the data file reveals PINs at a glance | PINs are stored only as salted PBKDF2-HMAC-SHA256 hashes (100,000 rounds) |
| Someone on the shop Wi-Fi reads sync traffic | Each connection uses ECDH (P-256) and AES-256-GCM; the pairing code is never sent |
| Someone on the Wi-Fi alters sync traffic | AES-GCM authentication; message number and direction are authenticated, so messages can't be replayed or reflected |
| Guessing the pairing code against the main phone | 1 s delay per wrong code, 10-minute lock-out after 5 from the same Wi-Fi address (other phones keep syncing) |
| Someone on the shop Wi-Fi sends huge messages or many connections to crash the main phone | Before the pairing code is proved only 16 KB messages are read and the handshake must finish in 10 s; at most 2 connections at once |
| Someone between the two phones catches a proof and guesses the pairing code offline | 10-character code (about 2^50 codes, 10,000 PBKDF2 rounds each, about 10^19 hash computations); phones on the old 6-digit protocol are refused |
| A hostile statement file or sync peer exhausts memory | Size limits on frames and on unpacked data; XML external entities are disabled |
| A backup file shared over WhatsApp or Drive is read by someone else | With a backup password (Settings → Backup password) every backup is AES-256-GCM with a PBKDF2 key (100,000 rounds); a wrong password or a damaged file is refused |
| Someone copies the data file off the phone (rooted phone, device backup) | While a backup password is set, `stockbook.enc` and its journal are AES-256-GCM under a random data key; the key is locked by the phone's Android Keystore and by the backup password, so a new phone (Google restore) opens it after the password is typed once |
| A crafted CSV export runs formulas in Excel | Cells starting with `= + - @` are neutralised |

### What is not protected (known limits)

- **Without a backup password nothing is encrypted.** `stockbook.json`, `stockbook.log` and backups are then plain
  text in app-private storage, which other apps cannot read on a normal phone. Backups made before a password was
  set stay readable. Encryption is tied to the backup password so that a shop moved to a new phone (Google restore,
  phone transfer) can always be opened: a key locked only to the old phone would lose the data.
- **A forgotten backup password** can't be recovered. The new-phone screen keeps the locked files and can start
  empty, so the owner can restore a Stock Book backup file instead.
- **A 4-digit PIN is a lock, not encryption.** With a copy of the data, all 10,000 PINs can be tried on a computer.
- **Phones trust each other after pairing.** A paired phone can send any change, including deletes.
- **Clocks.** Edits made on two phones between syncs are settled by each phone's clock. The sync screen warns when
  the clocks differ by more than a minute.
- **No remote wipe or remote lock.**
- **Item photos are not in Android's automatic Google backup** (they could push it over the size limit and stop the
  whole backup). A Stock Book backup file includes them.
- **Release builds are only signed when the upload key is present** (`keystore.properties`, never in git); without it
  `assembleRelease` makes an unsigned APK instead of failing, so CI can build it.
