# 0004. Money as whole paise and quantities as fixed-point (Long)

Status: accepted (18 Nov 2026)

## Context
Double sums drift: 10,000 x 0.10 came to 1000.0000000001588, and a balance off by a fraction of a paisa shows as wrong.

## Decision
Money becomes `Paise` (a Long of paise, `data/Paise.kt`) with one rounding rule, half away from zero, the same rule bills always used. Quantities follow as thousandths (T7). Rupees appear only on screen and in CSV, Tally XML and e-invoice JSON. Party and account balances already add up in paise.

## Consequences
Exact sums and identical totals on every phone. Old files store rupees as Double; they are read with the same rounding (`OldFormatsTest` keeps them loading with the same numbers), and the stored format changes with a sync protocol bump so an old phone never reads paise as rupees.
