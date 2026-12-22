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

The data is one snapshot file plus an append-only journal. A save appends only the records that changed; every few
thousand changes the snapshot is rewritten. A last line torn by a power cut is skipped on opening.

**What it gives:** saving a bill costs the same with 100 or 100,000 bills, a backup is the same format, and sync sends
the same records. **What it costs:** no SQL queries, and everything is in memory, so very large shops need more memory
than they would with a database. A test with 144,000 bills in a 384 MB heap keeps that cost in check.

## Sync: two phones and no server

One phone listens on the shop's Wi-Fi and the others connect with a 10-character pairing code.

- **Fresh keys every time.** Each connection makes a new P-256 key pair on both sides; everything after the first two
  messages is AES-256-GCM.
- **No replays.** The direction and message number are authenticated with every message, so one can't be sent again or
  sent back.
- **The code is never sent.** Each side proves it knows the pairing code, and no shop data moves until both proofs pass.
- **Who wins an edit.** A hybrid logical clock orders changes, so a phone with the wrong date can't quietly win.
- **Bill numbers can't clash.** Each phone puts its own one-character code in its numbers, inside the 16 characters GST allows.

## Money: whole paise

Adding 0.10 ten thousand times in floating point gives 1000.0000000001588, and a balance that is off by a fraction of a
paisa shows as wrong. Money is stored as whole paise in a 64-bit integer, with one rounding rule. Rupees
appear only on screen and in exports.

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
