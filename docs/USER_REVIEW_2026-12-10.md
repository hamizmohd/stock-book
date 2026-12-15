# User review, 10 December 2026

A fresh QA copy on the vivo, used as a new kirana owner would: setup, ready item list, a supplier and a customer,
a purchase, a cash sale, a credit sale, a payment, a return, an expense, reports, PIN lock, a staff member,
dark mode, Hindi and Google Drive backup. Debug build, so speeds are slower than the release build.

**Status:** 1-7 and 15-22 fixed on 10 December, with four follow-ups found while checking them: PINs that are years
(1950-2039) or keypad lines (2580) are refused; an easy PIN set before is flagged on Home once it is typed; a GST shop
without an address is asked for it on Home; GSTR-3B shows 0 and a note instead of a minus nil-rated figure.
8-12 and 14 fixed on 15 December: the Entries totals are named "Sale bills" and "Purchase bills" (bill totals,
before returns), Cash & Bank asks for the starting amount when an account with none goes below zero, a party added
from a bill starts as a supplier on purchase-side bills and is chosen on the bill, a return says "Refunded now" and
"Not refunded", Reports links to the Balance Sheet and Profit & Loss, and Hindi "Add" reads "जोड़ें". 13 (the
Features switch and the Staff & roles screen share a name in a settings search) is still open.

## Must fix: wrong numbers or weak safety

1. **GSTR-3B counts 0% GST sales as taxable.** `Reports.kt` `gstr3bReport` puts every sale in "3.1 Outward
   supplies"; nil-rated and exempt sales belong in 3.1(c), not 3.1(a). In the test: ₹693.33 shown, ₹133.33 is
   the real 3.1(a) figure. A kirana sells mostly 0% goods (loose grain, dal, flour), so the error is large.
   Nothing in the app handles nil-rated / exempt supplies (GSTR-1 table 8 too).
2. **A paid-later bill says the customer owes more than they do.** S-2 (₹700 credit) after RV-1 (₹1,000):
   "Received ₹0.00 · Balance due ₹0.00 · Previous balance ₹500 · Total due ₹1,200 · Party balance now ₹200".
   Should show the later payment against the bill and not print "Total due ₹1,200".
3. **The app does not lock when you leave it.** `Session.unlocked` is cleared only on a cold start, a business
   switch or the Lock button. Home → back to Stock Book from recent apps opens without the PIN, however long it
   was away. Needs "lock after N minutes away" (default 1–5 min, keep the 2-minute owner-confirm grace).
4. **First bills have no shop address or phone.** Setup asks only name and GSTIN; a tax invoice must show the
   supplier's address. Ask for address and phone in setup (or require them before the first GST bill).
5. **Staff can work out purchase prices.** On a purchase bill seen by a Sales Operator, amounts are hidden but
   "GST 5% ₹100.00" per line still shows (₹100 ÷ 5% ÷ 50 kg = ₹40/kg cost). Hide the line tax too.
6. **Weak secrets accepted.** App PIN 1234 and backup password 123456 saved without a word. Refuse the most
   common PINs (1234, 0000, 1111, 1212, 7777…, years) and passwords.
7. **Safety is off by default and never suggested.** PIN lock and backup password start off; the "Get started"
   checklist has shop details / item / party / first bill, but no "Lock the app" or "Turn on backup".

## Confusing

8. Three "sales" numbers for the same day: Home ₹700.00 (incl. GST, after returns), Entries ₹840.00 (before
   returns), Reports ₹693.33 (before GST). Label them or use one.
9. Cash in hand goes negative on day one (−₹2,000 after the first purchase): setup never asks how much cash is
   in the drawer.
10. "Add New Party" from a purchase defaults to Customer; the new party is not selected on the bill afterwards.
11. Sales return screen says "Paid now" and "Balance due ₹140"; should say refund / reduces dues.
12. Balance Sheet is in Accounts, not in the Reports list, where an owner looks.
13. Settings search "staff" shows two identical "Staff & roles" rows (one is the on/off switch); Staff & roles
    is not in the settings list until switched on.
14. Hindi: the "Add" button reads "जोड़ा" (= added). `Hindi.kt`: `"Add" to "जोड़ा"` should be "जोड़ें".

## Looks

15. Bill PDF prints rates with 4 decimals (43.8095, 45.7143).
16. The "Saved successfully" / "3 items added" bar sits over the top of the screen (covers the shop name and
    GSTIN on the bill).
17. Items list: the sale price is cut off ("Sale …") when the category name is long; price should come first.
18. Setup: the wrong-GSTIN message is plain black text under the field, not the field's red error
    (`SetupScreen.kt` uses `Text`, `Field` has `error =`).
19. Ready list: a search with no match shows an empty screen; say so and offer "Add as a new item".
20. Every new item shows a red "Low stock" before any stock is entered.
21. GSTR-3B on a phone: the SGST and Total columns are cut off with no hint to scroll sideways.
22. "Rate Stock Book" opens a Play Store page that does not exist yet.

## Good

Setup in about two minutes; 242-item ready list with HSN and GST; GST maths exact to the paisa; a 0%-only bill
becomes a Bill of Supply; credit note correct; profit and loss correct line by line; negative-stock warning;
staff roles hold (no purchase prices, no supplier balances, no settings); owner PIN asked again for staff and
backup; lock screen blocks screenshots; staff PIN cannot equal the owner's; dark mode clean; Hindi complete.

## Speed (debug build)

Cold start 1.1 s (2.5 s first ever), PIN unlock about 3 s (release build: about 0.5 s), screens and saves feel
instant. Nothing else felt slow.
