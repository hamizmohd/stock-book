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

## Tables

`stores`, `categories`, `items`, `parties`, `entries`, `accounts`, `staff`, `bankLines`, `priceLists`, `audits`.
Each record is a JSON object with an `id`. The fields are the `toJson()` / `from()` pairs in `data/Models.kt`;
a missing field takes the default in `from()`, which is how older files keep loading.

Money is stored as decimal rupees (for example `1051.0`). Quantities are in the item's primary unit.

## Snapshot (version 3)

Line 1 is a header:

```
{"version":3,"settings":{...},"_tombs":{"entries/<id>":[editedAt,changedAt], ...}}
```

Every other line is one record, tab-separated:

```
<table> TAB <editedAt> TAB <changedAt> TAB <record json>
```

- `editedAt`: when the record was last edited, on the clock of the phone that edited it (0 = never stamped).
- `changedAt`: when it last changed on this phone (used to work out what to send in a sync).
- `_tombs`: records that were deleted, with the same two stamps, so a delete also reaches other phones.

One record per line lets start-up parse on every CPU core.

Versions 1 and 2 were a single JSON object (`{"version":2,"settings":{...},"items":[...],...}`) and are still read.

## Journal

One JSON object per line:

```
{"op":"put","t":"entries","at":<editedAt>,"seq":<changedAt>,"v":{...record...}}
{"op":"del","t":"entries","id":"<id>","at":<editedAt>,"seq":<changedAt>}
{"op":"settings","v":{...}}
```

`seq` is left out when it equals `at` (a local edit). A last line cut short by a power cut is skipped.

## Failures

- If the files cannot be read at start, they are copied aside as `*.unreadable-<time>` and never overwritten;
  the app starts empty.
- If a write fails (storage full), the app shows "Your data is not being saved" and the next save rewrites the
  whole snapshot, so nothing made in between is lost once space is free.

## Backups

- Daily automatic backup and "Share backup" write a single JSON object in the version-2 layout above.
- A full backup is a `.zip` holding `stockbook.json` (same layout) and `images/*.jpg`.
- Restore accepts either. It replaces everything on the phone.

- Each automatic backup is read back after it is written; a failure is shown on Home.

With a backup password set, backups are locked with AES-256-GCM; without one they are plain JSON (see `SECURITY.md`).
