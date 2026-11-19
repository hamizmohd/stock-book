# 0001. Compose snapshot state instead of Flow

Status: accepted (18 Nov 2026)

## Context
Screens need to redraw when records change, on cheap phones, with a year of data in memory.

## Decision
Records live in `mutableStateListOf` lists and `mutableStateOf` settings (`ShopState`). Compose redraws whatever read a list when it changes; totals are cached per data revision (`Memo` in `Db`).

## Consequences
No Flow or StateFlow plumbing, no collectors to forget, and screens read plain lists. In return, writes must happen on the main thread (see 0006), and code outside Compose reads a snapshot of the lists, not a stream.
