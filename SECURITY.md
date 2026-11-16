# Security

## Reporting a problem

Please do not open a public issue for a security problem. Use GitHub's "Report a vulnerability"
(Security tab of this repository) so it can be fixed before it is public.

## Threat model

Stock Book keeps a shop's books on the owner's phone. There is no server and no account.

### What is protected

| Threat | Protection |
|---|---|
| Staff using the shared phone do more than their role allows | Roles are checked where data is changed (`Db`), not only by hiding buttons |
| Someone picks up the phone and opens the app | PIN lock; wrong guesses are slowed (30 s after 5, doubling, up to 15 min) and the count survives a restart |
| A backup or the data file reveals PINs at a glance | PINs are stored only as salted PBKDF2-HMAC-SHA256 hashes (100,000 rounds) |
| Someone on the shop Wi-Fi reads sync traffic | Each connection uses ECDH (P-256) and AES-256-GCM; the pairing code is never sent |
| Someone on the Wi-Fi alters sync traffic | AES-GCM authentication; message number and direction are authenticated, so messages can't be replayed or reflected |
| Guessing the pairing code against the main phone | 1 s delay per wrong code, 10-minute lock-out after 5 |
| A hostile statement file or sync peer exhausts memory | Size limits on frames and on unpacked data; XML external entities are disabled |
| A crafted CSV export runs formulas in Excel | Cells starting with `= + - @` are neutralised |

### What is not protected (known limits)

- **The data file and backups are not encrypted.** `stockbook.json`, `stockbook.log` and backup files are plain
  text. They sit in app-private storage, which other apps cannot read on a normal phone, but anyone with a rooted
  phone, a device backup, or a backup file shared over WhatsApp or Drive can read the books.
- **A 4-digit PIN is a lock, not encryption.** With a copy of the data, all 10,000 PINs can be tried on a computer.
- **Sync pairing uses a 6-digit code.** It stops anyone who only listens. An attacker who actively sits between the
  two phones and tries every code can still get in; the lock-out does not apply to such an attacker.
- **Phones trust each other after pairing.** A paired phone can send any change, including deletes.
- **Clocks.** Edits made on two phones between syncs are settled by each phone's clock. The sync screen warns when
  the clocks differ by more than a minute.
- **No remote wipe or remote lock.**

### Planned

- Encrypt the data file and journal with a key held in Android Keystore.
- Password-protected backups.
- A longer pairing code or a password-authenticated key exchange for sync.
