# Second honest audit, 8 Dec 2026 (P6)

The Road-to-10 PDF's task P6: after P1–P5, audit the app again as strictly as the first audit (`docs/AUDIT.md`,
1 Dec). Done when no misleading or broken finding is left. Checked on the vivo test phone (a separate QA copy of the
app with the demo shop, light and dark look, English and Hindi) and in the code and tests. What could not be checked
by hand is said so at the end.

## Verdict

The features added since the first audit (importing parties, archiving items, prices including GST, counter mode,
better search, fixing units, TDS / TCS, reports for a computer, "How this works" notes) work and their numbers add
up: on the phone, the Accounts Profit & Loss and balance sheet totals matched, and the November and December reports
together matched the Accounts totals.

The audit found **15 problems, all now fixed**. The worst was the one the first audit had left open (#6): a staff
member whose role can't see costs saw purchase amounts (and expenses and payments out) as ₹0, and supplier balances
that looked real but were not. The rest were misleading numbers or words, things that looked broken, and translation
gaps; three of them (#13–15) only showed on the phone, after the tests had passed.

Nothing misleading or broken is left open from either audit. What remains needs people, not code: native speakers
to check the seven languages (P2), and a decision on whole-unit quantities (E2).

## Fixed during this audit

| # | What was wrong | Why it mattered | Now |
|---|---|---|---|
| 1 | A staff role that can't see costs saw purchases, expenses, payments out and cash / bank transfers as ₹0 (a staff phone receives them with their amounts at 0), supplier balances built from those, and "Total to pay" (audit 1 #6, never fixed) | Staff were shown wrong money as if it were right | Those entries say "Amount hidden" on every list; a supplier's balance and "Total to pay" say "Hidden". The entry page shows what it was (items and quantities, or category and account) and says "Amounts on this entry are hidden for your role.", with no balance, nothing "still due" and no pay button worked out from the hidden amounts. The PDF and share buttons are hidden. The owner still sees every amount |
| 2 | Reports → Profit & Loss: "Less: Purchases -5,000" and "NET LOSS -500" (two minus signs); the balance sheet's "Less: Net Loss" also negative | Reads as adding the loss back | "Less:" lines show a positive amount, as in accounts books; the footer says NET LOSS 500 |
| 3 | Accounts → Profit & Loss, Trial Balance and Ledgers were in English in every language (ledger names, voucher kinds, Dr / Cr, loan lines, "As on" + date glued) | Half a screen English in Hindi | Every line and heading translated; dates placed inside the sentence; "Credit (Cr)" no longer shares a word with "sold on credit" |
| 4 | Three questions (import items, delete category, remove bank statement) were built by gluing a name into English; the import button was red | Could not be translated; red said "danger" on a safe action | Whole sentences with the name inside, translated; Import is a normal button |
| 5 | "Less: {0}" was shared between accounts ("deduct") and stock count ("fewer than"); the new Add / Less words differed from each language's own P&L words | Wrong word in one of the two places | Stock count says "Less than in app"; Add / Less match each language's accounts words |
| 6 | Settings search could not find the switches under "Optional tools" (e.g. "Accounts", "Price lists") | The way to turn a hidden tool on could not be found | Search looks inside Optional tools and opens it |
| 7 | Back on the Items, Parties, Entries or Settings tab closed the app; with a search typed, Back also closed it | Felt like a crash | Back clears the search, then goes to Home; only Back on Home leaves |
| 8 | The item page coloured each bill's quantity by bill type (a sale −2 green) while the totals above coloured by direction (audit 1 #9 half done) | Stock going out looked like stock coming in | Every quantity coloured by direction: in green, out red |
| 9 | A party's bill list was indented twice, narrower than the card above it | Looked unfinished | Same width as the card and every other list |
| 10 | Dark look: "What would you like to add?" had a light band over the phone's buttons | Looked broken, covered the last row | The band follows the app's look |
| 11 | Settings search with no match showed an empty page | Looked broken | "No setting matches …" with words to try |
| 12 | Cash & Bank showed a walk-in sale as "Sale / Sale · S-228" | Same word twice, said nothing | "Walk-in sale", as on the Entries list |
| 13 | In Hindi every tab's big title was cut short: "से…", "आइ…", "पार्टि…", "एं…" (found on the phone) | The first word on each screen looked broken | The title takes the bar's width; all four read in full on the phone |
| 14 | Accounts → Profit & Loss in Hindi still said "Less: Rent", "Less: Electricity" (expense and income lines were glued in English; the language scan's sample shop had no expenses). Once the scan's shop had an expense, it found the same category names in English on Cash & Bank, the Cash & Bank report, the bank matching cards (with "(auto)") and the entry page | English in the middle of Hindi screens | Whole phrases ("घटाएं: किराया"); the app's own category names translated everywhere (a shop's own names stay as typed); the scan's shop now has an expense and an income |
| 15 | Report tables cut big amounts: Trial Balance showed "2,43,874…" (found on the phone, English too) | The one figure that matters was unreadable | Wider amount columns on the Trial Balance; in every report table an amount too wide for its column is set smaller instead of cut |

Tests that keep these fixed: `SecondAuditTest` (staff sees amounts hidden and the owner sees them all; no double
minus in P&L; Back on a tab goes Home; settings search finds hidden tools and says when nothing matches), the
language scan (now opens Accounts' Profit & Loss, Trial Balance, Ledgers and a ledger), `TranslationsTest`, and the
recorded P&L report sample (`GoldenReportsTest`).

## The first audit's open findings

| # | Finding (1 Dec) | Now |
|---|---|---|
| 1 | Renaming or deleting an item changed old bills | Fixed (1 Dec); archive added (F7) |
| 2 | No import of parties, balances or bills | Fixed: parties CSV / Excel import (F1), old bills import. Recognising Vyapar / Khatabook exports needs real files (F2) |
| 3 | GSTIN not checked | Fixed: checked offline, state filled from the code |
| 4 | Prices only before GST | Fixed: "Sale price includes GST" (F5) |
| 5 | UPI, card, cheque hidden behind "Bank Account" | Fixed: Cash / UPI / Card / Credit first on sales |
| 6 | Staff phone showed ₹0 for hidden purchase amounts | **Fixed in this audit** (#1 above) |
| 7 | Reminders one at a time, only with a phone number | Fixed: overdue reminder list |
| 8 | Decimal quantities can drift (H1) | Open: needs the owner's decision on storing whole units (E2) |
| 9 | Item page showed stock going out in green | **Fixed in this audit** (#8 above) |
| 10 | Wrong units stuck once an item has bills | Fixed: "Fix units" (F8) |
| 11 | No TCS / TDS | Fixed (F6) |
| 12 | Languages not checked by native speakers | Open: needs native speakers (P2). All new phrases from this audit are provisional too |

## Not checked by hand in this audit

Thermal and label printing (no printer here), sync and linked staff phones between two real phones (one phone; the
hidden-amounts fix is checked by `SecondAuditTest` with a staff role on one phone), backup and restore on the phone,
bank statement import, government portal and Tally uploads, a small 2 GB phone, TalkBack. These are covered by unit
tests and earlier phone tests, but not repeated today.
