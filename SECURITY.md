# Security

## Reporting a problem

Please do not open a public issue for a security problem. Use GitHub's "Report a vulnerability"
(Security tab of this repository) so it can be fixed before it is public.

## Threat model

### Linked staff phones

Staff use their own phone (docs/STAFF_PHONES.md). The owner links it under Staff & Roles → Staff phones, after
"Confirm it's you" and only with an owner PIN set; the staff phone scans the QR code under Settings → Sync shop
phones → Use this as a staff phone. This uses its own encrypted protocol on port 47652 (`SB-STAFF-3`), and its
codes can't be used for full shop sync.

- **Invitation:** one staff member, one phone, valid for 5 minutes on the uptime clock, usable once. Joining gives the
  phone its own 30-character device secret over the encrypted connection; the secret is never shown on screen, so
  a photo of the QR code is useless afterwards. Every later connection proves the secret (same handshake as shop
  sync: ECDH, AES-256-GCM, PBKDF2 proofs, 5 wrong codes from one address = 10 minutes' wait).
- **What the phone gets:** only what the staff member's role may see. Never bank lines, the activity log, other
  staff members, PINs, pairing codes, backup keys or linked-phone secrets; no account balances or expenses without
  "see money"; no purchase prices or purchase-bill amounts without "see cost". Only bill and tax settings travel.
- **What the owner phone takes:** every change is checked against the role, whatever the staff phone claims. Bills
  must carry the staff member's id and be a kind their role may make (or edit); items, parties and price lists
  follow "manage items" / "manage parties"; deletes need "delete". Stores, accounts, bank lines, staff and settings
  are never taken from a staff phone. A refused change is undone on the phone.
- **On the staff phone:** the app is always that staff member, never the owner, and opens with their own PIN. It
  makes no backups. Its bills use its own number series.
- **Removing:** the owner removes the phone (or deletes / changes the staff member). The phone can't sync again, and
  the next time it connects it proves it is that phone, is told it was removed, and wipes its copy.

Limits: a staff phone keeps its copy while offline, so a lost staff phone exposes what that role could see until
the owner removes it and it reconnects (a phone that never reconnects keeps its copy). Data on the staff phone is
protected by the phone's own lock and the staff PIN, not encrypted by the app. Never give staff the full shop sync
pairing code: full shop sync is for the owner's own phones and trusts every change.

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
| A backup shared on WhatsApp (or the data file copied off the phone) is used to connect as a linked staff phone and receive the shop | The linked phones' secrets are never written to the data file, a backup, an export or a crash report. They are kept in `stockbook.links`, sealed with the phone's Android Keystore key and left out of Google's backup and phone transfer. A shop restored on another phone keeps its list of staff phones, which are linked again before they can sync |
| Someone on the shop Wi-Fi reads sync traffic | Each connection uses ECDH (P-256) and AES-256-GCM; the pairing code is never sent |
| Someone on the Wi-Fi alters sync traffic | AES-GCM authentication; message number and direction are authenticated, so messages can't be replayed or reflected |
| Guessing the pairing code against the main phone | 1 s delay per wrong code, 10-minute lock-out after 5 from the same Wi-Fi address (other phones keep syncing) |
| Someone on the shop Wi-Fi sends huge messages or many connections to crash the main phone | Before the pairing code is proved only 16 KB messages are read and the handshake must finish in 10 s; at most 2 connections at once |
| Someone on the shop Wi-Fi (a customer on guest Wi-Fi) holds both connection slots by sending a byte every few seconds, so no phone can sync | The whole handshake has one 10-second deadline (the socket is closed when it passes, whatever it is reading), on the shop sync and the staff phone servers alike; the wrong-code memory keeps at most 256 addresses |
| Someone between the two phones catches a proof and guesses the pairing code offline | 10-character code (about 2^50 codes, 10,000 PBKDF2 rounds each, about 10^19 hash computations); phones on the old 6-digit protocol are refused |
| A hostile statement file or sync peer exhausts memory | Size limits on frames and on unpacked data; XML external entities are disabled |
| A backup file shared over WhatsApp or Drive is read by someone else | With a backup password (Settings → Backup password) every backup is AES-256-GCM with a PBKDF2-HMAC-SHA256 key (600,000 rounds, OWASP's guidance; a password set before December 2026 keeps its 100,000 until it is changed), sealed in 1 MB pieces tied to the file and their place; a wrong password, a damaged, reordered or cut-short file is refused |
| Someone copies the data file off the phone (rooted phone, device backup) | While a backup password is set, `stockbook.enc` (sealed in numbered 256 KB pieces with a sealed end marker) and its journal are AES-256-GCM under a random data key; the key is locked by the phone's Android Keystore and by the backup password, so a new phone (Google restore) opens it after the password is typed once |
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
- **Each business on a phone is separate** (its own data, PIN, backup password and backups), but anyone who can
  unlock one business can open the Businesses screen after "Confirm it's you" for that business; each other
  business still asks for its own PIN when opened.
- **Item photos and the photos kept with bills are not in Android's automatic Google backup** (they could push it
  over the size limit and stop the whole backup), and they are not encrypted by the backup password. A Stock Book
  backup file includes them. Bill photos stay on the phone that took them; other phones show a placeholder.
- **Release builds are only signed when the upload key is present** (`keystore.properties`, never in git); without it
  `assembleRelease` makes an unsigned APK instead of failing, so CI can build it.
- **Fingerprints:** Android accepts any fingerprint saved on the phone. Turning on fingerprint unlock says so first,
  and the most sensitive actions (restore or share a backup, link a staff phone, change or remove the App Lock)
  always ask for the owner PIN, never a fingerprint.
- **Staff phones** keep their copy of the shop encrypted (AES-256-GCM, `stockbook.enc`) with a random key locked to
  the phone's Android Keystore only, no backup password needed: the copy can always come again from the owner phone.
  A removed phone that never connects again keeps its encrypted copy, readable only on that phone, with the app.
