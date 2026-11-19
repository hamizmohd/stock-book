# 0006. Writes on the main thread, heavy reads in the background

Status: accepted (18 Nov 2026)

## Context
Snapshot state is changed safely on the main thread, but reports and exports over a year of bills can freeze a cheap phone.

## Decision
Writes stay on the main thread: they are quick, and the journal is written to disk on a background thread already. Heavy reads (reports, Tally and e-invoice exports, PDFs, statement import, first-time totals) run on a background thread over a copy of the lists and publish their result with a loading flag (A14).

## Consequences
No locking around the data, and screens never see half a change. Heavy screens show a short loading state instead of freezing.
