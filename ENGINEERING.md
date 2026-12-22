# How Stock Book works inside

About 76,000 lines of Kotlin and 29,000 lines of tests. Business rules live in their own module, plain Kotlin with no
Android in it, so they can be tested quickly on a computer.

```mermaid
flowchart TD
    UI["Screens<br/>Jetpack Compose + ViewModels"] -->|"read"| APP
    UI -->|"save / delete → result"| APP
    UI --> RULES["Bill rules<br/>may this bill be saved?"]
    APP["App container<br/>hands out queries, repositories, sync, backups"] --> DB
    DB["Shop data<br/>start-up, journal, sync merge, cached totals"]
    DB --> REPO["Repositories<br/>bills, items, parties, accounts, staff, settings"]
    REPO --> POLICY["Access policy<br/>who may do what"]
    DB --> TOTALS["Ledger totals<br/>stock, balances, points"]
    DB --> STORE["Storage<br/>snapshot + journal, encrypted with a backup password"]
    DB <-->|"changes since last sync"| SYNC["Sync<br/>encrypted, phone to phone, hybrid clock"]
    SYNC <-->|"shop Wi-Fi"| OTHER["Other shop phones"]
    DB --> OUT["Reports, PDF bills,<br/>Tally / e-invoice exports, backups"]
```

## Saving: a snapshot and a journal, not a database

The whole shop must load fast, sync between phones, back up to one file and be readable when something goes wrong.

The data is one snapshot file plus an append-only journal, so a save writes only what changed. If a power cut
leaves the last line half-written, that line is skipped and the rest opens.

**What it gives:** saving a bill writes only that bill's changes to disk, however many bills there are, a backup is the same format, and sync sends
the same records. **What it costs:** no SQL queries, and everything is in memory, so very large shops need more memory
than they would with a database. A test with 144,000 bills in a 384 MB heap keeps that cost in check.

## Sync: two phones and no server

Phones talk directly over the shop's Wi-Fi and are paired once with a code.

- **Fresh keys every time.** Each connection agrees new keys (ECDH) and encrypts everything after that with AES-256-GCM.
- **No replays.** A recorded message can't be sent again or sent back.
- **The code is never sent.** Both sides prove they know it before any shop data moves.
- **Who wins an edit.** A hybrid logical clock orders changes, so a phone with the wrong date can't quietly win.
- **Separate bill numbers.** Each phone numbers its own bills, so two phones can bill offline, inside GST's 16 characters.

## Money: whole paise

Adding 0.10 ten thousand times in floating point gives 1000.0000000001588, and a balance that is off by a fraction of a
paisa shows as wrong. The app works in whole paise, in a 64-bit integer, with one rounding rule. Data
files and exports hold rupees with two decimals, read back with the same rounding.

## Security

- PINs are kept only as salted PBKDF2 hashes. Wrong guesses are slowed, and changing the phone's date doesn't skip the wait.
- Staff roles are checked where data is changed, not only by hiding buttons.
- With a backup password set, the data and every backup are AES-256-GCM encrypted, and a damaged, reordered or
  cut-short backup is refused.
- A staff member's own phone receives only what their role may see, and the owner's phone checks every change it sends.

**Known limits:** without a backup password the data is not encrypted, a 4-digit PIN is a lock rather than
encryption, and a lost phone can't be wiped remotely.

## The assistant

No AI model and no internet. Rules on the phone work out what is being asked, in eight languages and in Hindi typed with
English letters, and then the same code that draws the reports works out the answer. If it isn't sure, it says so and
offers a "Not what I meant" button.

## Decisions, and what they cost

| Decision | Why | The cost |
|---|---|---|
| One state object per screen | Screens are simple to read and test, and role checks live in one place | A large change, made one group of screens at a time |
| Dependencies passed by hand, no Hilt | No generated code, and a test builds exactly what it needs | A little wiring code in one place |
| Quick writes on the main thread, heavy reads in the background | Screens never show half a change, and big reports don't freeze the phone | Heavy screens show a short loading state |

## Speed on a low-cost phone

I measured scrolling on a real phone instead of guessing. An early debug build dropped 8 to 10% of frames
on the home screen. After moving work off the main thread and reusing results, an optimised build dropped about 2%. The
two builds differ, so this isn't a strict before-and-after test.

© 2026 Hamiz Mohammed C. All rights reserved. See [LICENSE](LICENSE).
