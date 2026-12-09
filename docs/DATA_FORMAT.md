# Data format

All data is in the app's private files folder. Nothing is stored anywhere else unless the owner makes a backup.

| File | What it is |
|---|---|
| `stockbook.json` | Snapshot: every record as of the last compaction |
| `stockbook.log` | Journal: one line per change since the snapshot |
| `images/<itemId>.jpg` | Item photos; `_logo.jpg` and `_signature.jpg` for bills |
| `last_crash.txt` | The last crash report, offered to the owner on next start |

Loading reads the snapshot, then replays the journal. Saving appends only what changed to the journal, on a
background thread, so a save costs the same with 100 or 100,000 bills. After 4,000 journal lines the snapshot is
rewritten and the journal is emptied. Every write is forced onto the disk (fsync) before the next one: the new
snapshot goes to a `.tmp` file, the old one is moved to `stockbook.json.bak`, and the new one is moved in (atomic
moves). If the power goes off between the two moves, loading opens the `.bak` file with the journal, which still
belongs to it. If the snapshot can't be read, the `.bak` file is opened with the journal and the owner is told
that recent bills may be missing. A damaged record line is skipped (and copied to `stockbook.json.skipped-<time>`)
instead of the whole shop failing to open.

## Businesses

The app's files hold the first business as they always did. Other businesses (Settings → Businesses) are the same
files in `businesses/<id>/`, with photos in `business_images/<id>/` and automatic backups in `backups/<id>/`.
`businesses.json` lists them (`id`, `name` as last seen) and which one is open (`current`); it is saved like the
data file (forced to disk, swapped in whole), the list before it kept as `businesses.json.old`. A business folder
with data that neither names is still listed, without a name until it is opened.

## Tables

`stores`, `categories`, `items`, `parties`, `entries`, `accounts`, `staff`, `bankLines`, `priceLists`, `audits`,
`attendance` (one record per staff member per day, id `<staffId>-<yyyyMMdd>`, `p` = P / H / A / L).
Each record is a JSON object with an `id`. The fields are the `toJson()` / `from()` pairs in `data/Models.kt`;
a missing field takes the default in `from()`, which is how older files keep loading.

Parties may have `shipAddress`; bills may have `proforma: true` (a quotation sent as a proforma invoice, numbered
`PI-`) and `reverseCharge: true` (a purchase whose GST the shop pays; not part of the bill total). Written only when
set.

Bills may have `attachments`: names of photos in the `images` folder (without `.jpg`), kept with the bill (a supplier's
invoice, a receipt). Written only when there are some.

Staff may have `salary` (a month's pay, or a day's with `dailyWage: true`), `joinedOn` (yyyyMMdd: no pay before
it) and `payFrom` (yyyyMMdd: the day a salary was first saved; months before it are never counted as owed); an
expense paid to a staff member has `paidTo` (their id). Written only when set.

A bill line may have `free`: pieces given or got free (a scheme), in the primary unit; they move stock but not money.
Written only when not zero.

A bill line has `hsn`: the item's HSN code when the bill was saved, so reprints and exports never change when the item
does. Lines saved by older versions get it once from the item when the data is opened. Written only when set.

A bill line may have `incl`: its price per primary unit including GST and cess, when it was priced that way (an item
with `priceInclGst: true`, or "Price incl. GST" on the line). `price` is then that price less the taxes, and the line's
taxable value and GST are worked back from quantity × `incl`, so they add up to it to the paisa. Written only when not
zero; a version that doesn't know it reads the line from `price` and may differ from it by a paisa.

An item may have `priceInclGst: true` (its sale and wholesale prices include GST) and `code`: a short code typed at
the counter to find it (unique among active items, upper case). The settings may have `counterMode: true` (this phone
picks items for bills from a grid of tiles). All three are written only when set.

The settings may have `helpSeen`: the keys of the "How this works" notes folded with "Got it" on this phone (for
example `["price-lists", "sync"]`); written only when not empty. A version that doesn't know it shows every note open.

Items, parties and bills may have `fields`: the owner's own fields (Settings → Custom fields), as
`{"<field id>": "value"}`. The field names live in the settings (`customFields`: `id`, `name`, `kind` ITEM / PARTY /
BILL, `onBill`, and when set `type` NUMBER / DATE / CHOICE / YES_NO (missing = text), `options` (the choices) and
`required: true`). Values are text: a date as "05 Dec 2026", yes / no as "Yes" / "No". Both are written only when
there is something in them, so older files stay exactly as they were.

Parties may have `group` (the owner's party group, e.g. "Retailers"). Written only when set.

Accounts have `type` CASH, BANK, LOAN or ASSET. A loan's balance is below zero while money is owed (opening balance
stored negative); a fixed asset's balance is what it is worth. Only cash and bank accounts take bill payments;
loans and assets move by transfers (`CONTRA`) and depreciation (an `EXPENSE` paid from the asset, category
"Depreciation"). An older app reads LOAN and ASSET as a bank account, so phones should be on the same version.

Settings may have `scanAskQty: true` (scanning on a bill asks the quantity), `labelLayout` (the label paper last
used) and `theme` (`"light"` or `"dark"`; missing = follow the phone's dark theme). A phone paired by full shop sync has `phoneCode` (its one-character code in bill numbers); the main phone
has `syncPhones` (`{"<device id>": "<code>"}`), see docs/SYNC.md. Written only when set.

Money is stored as decimal rupees (for example `1051.0`). Quantities are in the item's primary unit.

## Snapshot (version 3)

Line 1 is a header:

```
{"version":3,"epoch":"<16 hex>","settings":{...},"_tombs":{"entries/<id>":[editedAt,changedAt], ...}}
```

Every other line is one record, tab-separated:

```
<table> TAB <editedAt> TAB <changedAt> TAB <record json>
```

- `editedAt`: when the record was last edited, on the clock of the phone that edited it (0 = never stamped).
- `changedAt`: when it last changed on this phone (used to work out what to send in a sync).
- `_tombs`: records that were deleted, with the same two stamps, so a delete also reaches other phones.

One record per line lets start-up parse on every CPU core. The snapshot is read and written line by line, never as
one string: loading parses batches of 4,000 lines and shares repeated text (item ids, names, units, stores, parties)
between records, so four years of a busy shop (144,000 bills) holds about 160 MB and opens in a few seconds
(`BigShopTest` checks it inside a 384 MB heap). Restoring a backup holds the shop on the phone and the checked backup
at once (nothing changes until all of it is read), so a backup is read without the records' sync stamps, which a
restore doesn't use, and a bill line keeps only its taxable value worked out (its other amounts are worked out when
read).

### Encrypted snapshot (`stockbook.enc`, while a backup password is set)

```
SBENC2 <random id>
<sealed piece 0>
<sealed piece 1>
...
<sealed end marker: the number of pieces>
```

Each piece is about 256 KB of the snapshot's lines, sealed with AES-256-GCM under the data key; piece `n` is
labelled `snapshot:<id>:n` and the end marker `snapshot:<id>:end`, so pieces can't be reordered, dropped or mixed
with another snapshot's, and a file without its end marker is refused (the previous snapshot opens instead).
Snapshots sealed as one piece by older versions still open.

Versions 1 and 2 were a single JSON object (`{"version":2,"settings":{...},"items":[...],...}`) and are still read.

## Journal

One JSON object per line:

```
{"op":"put","t":"entries","at":<editedAt>,"seq":<changedAt>,"v":{...record...}}
{"op":"del","t":"entries","id":"<id>","at":<editedAt>,"seq":<changedAt>}
{"op":"settings","v":{...}}
```

`seq` is left out when it equals `at` (a local edit). A last line cut short by a power cut is skipped.

**Epoch.** Every snapshot has a random `epoch` in its header. Writing a snapshot replaces the journal with one line
`{"op":"epoch","id":"<epoch>"}` (forced to disk, sealed like any line in the encrypted journal) instead of leaving it
empty. On opening, a journal whose first line names another epoch is left over from before the last snapshot (the
power went off after the new snapshot was moved in, before the journal was replaced): it is not played over the
newer snapshot, a copy is kept (`stockbook.json.skipped-<time>`) and the owner is told. When the snapshot is
missing and the `.bak` one opens (a cut between the two moves), the journal still names the `.bak` snapshot's epoch
and is played. When the current snapshot is damaged and the `.bak` one opens, the journal is played and the owner
told, as before. Files without epochs (older versions) are read as before; older versions ignore the epoch line.

## Failures

- If the files cannot be read at start, they are copied aside as `*.unreadable-<time>` and never overwritten;
  the app starts empty.
- If the phone runs out of memory while opening, the files are left exactly as they are (not counted as damaged,
  no older copy opened) and the app shows "Not enough memory to open your shop" with Try again.
- If a write fails (storage full), the app shows "Your data is not being saved" and the next save rewrites the
  whole snapshot, so nothing made in between is lost once space is free.

## Backups

- A daily automatic backup (`.json`) holds the snapshot's lines (version 3, as above); a full backup ("Back up now",
  "Share backup") is a `.zip` holding the same lines as `stockbook.json` plus `images/*.jpg`.
- Backups are written straight into the file and read back as streams, never all in memory at once.
- Each backup is read back after it is written (every record checked); a failure is shown on Home.
- Restore reads and checks the whole backup in the background first, then replaces everything on the phone; a
  backup with a damaged record is refused as a whole. Older backups (a single JSON object, version 1–2) still restore.

With a backup password set, backups are locked (see `SECURITY.md`): `SBK2`, the 16-byte salt, the PBKDF2 round count
(4 bytes), a random 16-byte file id, then pieces of up to 1 MB, each a 4-byte length plus the 12-byte nonce and
AES-256-GCM of the piece. Each piece's additional data is the file id, its number and whether it is the last, so
pieces can't be moved, dropped or mixed in, and a file cut short is refused. Backups locked as one block by older
versions (`SBK1`) still restore. Without a password, backups are plain text.

The round count is the one the password's stored key was made with (settings `backupKey`, `salt:key:rounds`): 600,000
for a password set from December 2026, 100,000 for one set before (its key has no rounds part, `salt:key`). Because
each file carries its count, every backup opens whatever count it was made with. `stockbook.key` records the same
count in its `rounds` field.
