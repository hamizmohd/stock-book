# 0005. One UiState per screen

Status: accepted (18 Nov 2026)

## Context
Screens call `Db` and `Session` in many places, which makes them hard to test and easy to get wrong (a button shown that the role may not use).

## Decision
Each screen gets a ViewModel that exposes one immutable `XxxUiState` (everything the screen shows, already worked out, including which buttons are allowed) and one `onEvent` function (A7).

## Consequences
Screens become simple to read and screenshot-test, role checks live in one place, and each ViewModel gets plain unit tests. It is a large, step-by-step change, one group of screens at a time.
