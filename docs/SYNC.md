# Sync protocol

Phones in one shop sync directly over the shop Wi-Fi. One phone is the main phone and listens on TCP port 47651;
the others connect to it with its address and a 10-character pairing code
(letters and digits, no 0/O or 1/I, shown as two groups of five). There is no server and no internet use.

Code: `util/Sync.kt` (connection, encryption) and `changesSince` / `applyChanges` in `data/sync/SyncMerger.kt` (merge; `ShopData` hosts it).

## Connection

All numbers are big-endian. `P` is the pairing code.

| Step | Direction | Frame | Content |
|---|---|---|---|
| 1 | phone → main | plain | `{"magic":"SB-SYNC-3","pub":<client public key>}` |
| 2 | main → phone | plain | `{"pub":<server public key>}` or `{"error":...}` when locked out |
| 3 | phone → main | sealed | `{"proof":<client proof>}` |
| 4 | main → phone | sealed | `{"ok":true,"proof":<server proof>}` or `{"error":"wrong code"}` |
| 5 | phone → main | sealed | `{"since":<n>,"changes":{...},"wall":<phone clock>}` |
| 6 | main → phone | sealed | `{"ok":true,"changes":{...},"wall":<main clock>}` |

- **Plain frame:** 4-byte length (1..8192), then UTF-8 JSON. Only the two hello messages are plain.
- **Keys:** each side makes a fresh P-256 key pair per connection. With `S` = the ECDH shared secret and
  `T` = client public key bytes followed by server public key bytes:
  - client→server key = HMAC-SHA256(S, "SB-SYNC-2 client" ‖ T)
  - server→client key = HMAC-SHA256(S, "SB-SYNC-2 server" ‖ T)
  - auth key = HMAC-SHA256(S, "SB-SYNC-2 auth" ‖ T)
- **Sealed frame:** 4-byte length, 12-byte random nonce, then AES-256-GCM of the gzip-compressed JSON. The
  additional authenticated data is one direction byte (1 = from the phone, 2 = from the main phone) and the 4-byte
  message number in that direction, so a message cannot be replayed or sent back.
- **Proof of the pairing code:** HMAC-SHA256(auth key, role ‖ PBKDF2-HMAC-SHA256(P, salt, 10,000 rounds)), where
  role is "client" or "server" and salt is the first 16 bytes of SHA-256(T). The code itself is never sent, and no
  shop data is sent before both proofs have been checked.
- **Limits:** until the other phone has proved the pairing code, a sealed frame is at most 16 KB (64 KB unpacked)
  and the handshake must finish within 10 s; after that a frame is at most 48 MB (160 MB unpacked) with 60 s per
  read. The main phone serves at most 2 phones at once and closes extra connections straight away.
- **Wrong codes:** the main phone waits 1 s before answering a wrong code and, after 5 in a row from one Wi-Fi
  address, refuses that address for 10 minutes. Other phones keep syncing.
- **Main thread:** reading the other phone's records and writing ours as JSON run on the network thread
  (`SyncService`, made by the app container); the main thread only decides which edit wins and swaps the lists.

## Changes

```
{"now":<sender's clock>,
 "puts":[{"t":"entries","at":<editedAt>,"v":{...record...}}, ...],
 "dels":[{"t":"entries","id":"<id>","at":<editedAt>}, ...]}
```

Each phone sends what changed on it since the last sync (`since` is the other phone's `now` from the previous
round). A phone with nothing entered yet takes the main phone's data as it is on its first sync.

## Merge rules

For each record the edit with the larger `at` wins.

- **Which edit wins** is decided by the pure functions in `data/sync/MergeRules.kt`.
- **Hybrid logical clock** (`data/sync/HybridClock.kt`). A phone's clock is `max(its own time, the largest stamp it has ever seen) + 1`, and it
  carries on from the newest stamp on disk after a restart. So an edit made after a sync is always newer than
  everything that sync delivered, even if that phone's own time is wrong.
- **Stamps too far ahead.** A stamp more than two days ahead of the receiving phone's clock is not believed:
  that record or delete is skipped, counted, and the count is shown on the sync screen. Such stamps already on disk
  (accepted by older versions) are brought back to the current time when the app starts.
- **Same stamp.** A delete beats an edit. Between two edits, the copy whose JSON text sorts higher wins. Every
  phone applies the same rule, so they end up with the same data.
- **Deletes** travel as tombstones and beat older edits.
- **Bill numbers.** If two phones used the same bill number before syncing, the bill made first keeps it and the
  later one takes the next free number; the renumbered bill then syncs as a normal edit.
- **Bank lines** whose bill was deleted on another phone go back to "to check".

## Known limits

- Edits to the same record on two phones between syncs are settled by each phone's clock, so a phone that is
  minutes off can win with the older edit. Both phones measure the clock difference at every sync (`wall`) and
  the sync screen warns above one minute.
- Settings (business name, PIN, staff sessions) are not synced; staff and all business records are.
- Both phones must run a version that speaks `SB-SYNC-3`. A main phone that gets another `SB-SYNC-` version replies
  `{"error": "... Update Stock Book on both phones."}`; a phone that gets no answer shows the same message. The key
  labels above still say `SB-SYNC-2`: the key derivation did not change in version 3, only the code length.

## Linked staff phones

Staff members' own phones use a separate protocol, `SB-STAFF-2` on port 47652 (`data/sync/StaffLink.kt`), with the
same handshake and encryption as above but a per-phone device secret instead of the pairing code, and the same change
sets passed through the owner phone's role checks (`StaffLinkRules`). See `docs/STAFF_PHONES.md`.
