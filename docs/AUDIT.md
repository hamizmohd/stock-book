# Honest audit, 1 Dec 2026 (version 3.1)

Written as a competitor would review Stock Book: is each feature useful, does it work, and is anything weak, unfinished
or misleading. Checked on the Vivo test phone (light and dark look) and in the code and tests. What could not be
checked by hand is said so, in "Not checked by hand".

## Verdict

Stock Book is a **serious app with real strengths no competitor has**: it works fully offline with no account,
sends nothing anywhere, keeps data encrypted, syncs several phones and staff phones over the shop's Wi-Fi without a
server, matches bank statements, and covers GST deeply (e-Invoice and e-Way Bill files, GSTR-1 / 3B, HSN, Tally),
in 8 languages, free. Billing is fast and the bills look professional.

It is **not yet ahead overall**. Three things would stop a Vyapar or myBillBook user from switching today:

1. **No way to bring their data in**: only items import from CSV. Parties, opening balances and old bills from
   Vyapar, Khatabook or Excel can't be imported, so switching means typing everything again.
2. **e-Invoice and e-Way Bill are files to upload, not generated in the app**. Competitors generate the IRN and
   e-Way Bill number directly through a GST Suvidha Provider (GSP). That needs the internet and a GSP account, which
   goes against "works offline, sends nothing", so it is a choice for the owner.
3. **Not proven with real shops yet**: there's no Play Store listing and no beta (R2 in docs/RELEASE_3_1.md).

## Fixed during this audit

| What was wrong | Why it mattered | Now |
|---|---|---|
| Second unit: the example said "1 BOX = 12 PCS" but the form reads "1 [main unit] = rate [second unit]", so shops typed "1 PCS = 12 BOX" | Every stock figure in boxes was wrong | The example names the main unit; "1 PCS = 0.08 BOX" is flagged and a new item swaps the units in one tap |
| Attendance & salary owed a full salary for months before the person joined | A new staff member looked owed months of pay | Joining date: no pay before it, the joining month from that day |
| Attendance & salary covered only staff who log in | Helpers, loaders and delivery boys don't use the app | Add worker: name and pay only, no PIN, never a way into the app |
| Attendance & salary was weak: one card per person, no month view, nothing carried | Not usable for a real payroll | Rebuilt: month overview, calendar per person, pay worked out line by line, advances, carry-over, payslip |
| Custom fields were a name and a tick | Not useful beyond a note | Rebuilt: text, number, date, list of choices, yes / no, required fields, ready fields in one tap |
| Attendance & salary couldn't be found from Settings search | Hidden two screens deep | Its own row in Settings |
| A sale's photo box said "supplier's bill" | Wrong words on a sale | "Bill, receipt, delivery note" |
| The "Saved" message covered Receive payment on the bill page | Looked broken | Messages show at the top |
| PIN screen clock dark on blue; white bar under the dark look | Looked unfinished | Fixed |

## Open findings (most important first)

| # | Finding | Kind | Suggestion |
|---|---|---|---|
| 1 | Renaming an item changed its name on bills already saved; deleting an item removed it from old bills (totals changed). | Misleading for tax records | **Done (owner's decision, 1 Dec)**: saved bills stay exactly as they were; an item on a bill can't be deleted and the app says why. An "archive" to hide such items is a possible next step. |
| 2 | No import of parties, opening balances or bills (CSV / Excel, or Vyapar / Khatabook exports) | Missing, blocks switching | Party CSV import first (name, phone, GSTIN, balance), then items with stock |
| 3 | A party's GSTIN is not checked (any text is accepted) and its state is not filled in from the first two digits | Error-prone | Offline check of the 15 characters and check digit; fill the state from the code |
| 4 | Item prices can only be entered before GST; retail shops think in prices with GST (MRP) | Behind Vyapar | "Sale price includes GST" on the item |
| 5 | UPI, card and cheque show only after choosing "Bank Account" | Hard to find | Show Cash / UPI / Card / Cheque as the first choice, and put each in the right account |
| 6 | A linked staff phone whose role can't see cost shows ₹0 on the purchases its staff member made | Confusing for staff | Keep the amounts on the phone that made the bill, or say "amount hidden" instead of ₹0 |
| 7 | Payment reminders are by hand (WhatsApp, one at a time) and only when the party has a phone number | Behind Khatabook | A "Remind all overdue" list; ask for a phone number when there is none |
| 8 | Quantities are decimal numbers: one piece sold from a box of 12 is 0.0833 box (H1) | Can drift over many bills | Store the smallest unit (a data change, needs a decision) |
| 9 | The item page shows stock going out in green (the sale colour) | Small but confusing | Colour stock movement by direction on the item page |
| 10 | An item set up with units the wrong way round can't be fixed once it has bills | Stuck with a mistake | A guided "change units" that converts its quantities |
| 11 | TCS / TDS not supported | Missing for bigger traders | Add when a beta shop needs it |
| 12 | The 7 Indian languages were written by the developer, not checked by native speakers | Risk of odd wording | Native speakers check before the beta |

## Feature by feature

**Strong** (as good as or better than the competitors): billing (last prices, profit while billing, free quantity,
copy, repeat bills, signature, themes, UPI QR), the bill PDF, GST reports and files for the CA, Tally export,
batches / expiry / IMEI, stores and transfers, bill of materials, bank statement matching, cash and bank accounts
with loans and assets, staff roles with own PIN, staff phones and Wi-Fi sync, encrypted data and backups, several
businesses, dark mode, languages, offline and privacy.

**Good** (works, a step behind the best): reports (complete and correct, the charts are simple), price lists and
wholesale prices, loyalty points, labels, catalogue, stock count, attendance & salary (rebuilt today), custom fields
(rebuilt today).

**Needs work**: importing data (items only), payment reminders (by hand), payment modes (hidden), GSTIN entry (no
check), units (easy to set up wrongly; the warning helps for new items only).

**Missing compared with competitors** (some on purpose): direct e-Invoice / e-Way Bill generation, GSTIN look-up,
online payment links, an online store, a desktop or web app, reading a supplier's bill from a photo, automatic
cloud backup with restore on a new phone without picking a folder. Most of these need the internet and a server;
Stock Book is built without them. That is a strength for privacy and a weakness for convenience: the owner should
decide which, if any, become optional.

## Not checked by hand in this audit

Thermal printing (no printer here), sync between phones and staff phones (needs a second phone), backup and restore
on the phone, bank statement import, label printing, e-Invoice / e-Way Bill upload to the government portals and
Tally import (no portal or Tally access), a small 2 GB phone, TalkBack. These are covered by the unit tests
(525 in the app, 32 in the core), and earlier phone tests, but not repeated today.
