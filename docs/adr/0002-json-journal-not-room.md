# 0002. A JSON snapshot and journal instead of Room

Status: accepted (18 Nov 2026)

## Context
The whole shop must load fast, sync between phones, back up to one file and be readable when something goes wrong.

## Decision
The data is one snapshot file (`stockbook.json`, one record per line) plus an append-only journal (`stockbook.log`). A save appends only the records that changed; every few thousand changes the snapshot is rewritten. A torn last line from a power cut is skipped. See `docs/DATA_FORMAT.md`.

## Consequences
Saving a bill costs the same with 100 or 100,000 bills, a backup is the same JSON, and sync sends the same records. There are no SQL queries: everything is in memory, so very large shops need more memory than with Room.
