# 0003. Constructor injection by hand instead of Hilt

Status: accepted (18 Nov 2026)

## Context
Repositories and screens need their dependencies passed in, so tests can give them a memory store and a fixed role.

## Decision
Dependencies are passed through constructors (`ItemRepository(state, policy, refuse, ...)`). `ShopData` builds them and the `AppContainer` (made once in `StockBookApp`) hands them out. Hilt is only added with the owner's yes.

## Consequences
No annotation processing, no generated code, and a test builds exactly what it needs in one line. The cost is a little wiring code in one place.
