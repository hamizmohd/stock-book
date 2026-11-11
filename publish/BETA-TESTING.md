# Shop test plan (5–10 shops, 2 weeks)

Goal: find bugs and confusing screens before the public launch, and meet Google's closed-test rule (12+ testers for 14 days).

## Who to pick
- 2 grocery / kirana shops (many small sales, cash + UPI)
- 1–2 wholesalers / distributors (credit customers, GST invoices, Tally-using CA)
- 1 medical store (batch & expiry)
- 1 hardware / electrical shop (units like BOX/PCS, many items)
- 1 shop with 2+ staff (staff PINs)
- At least 2 owners who prefer Hindi
Plus friends/family to reach 12 testers (they just install and open it a few times).

## Setup (day 0, 30 minutes per shop)
1. Add the tester's Gmail to the Play Console closed test list, send them the opt-in link (or share the APK directly for early tests).
2. Install, set language, business name, state, GSTIN, UPI ID (Settings → Bill Settings).
3. Turn on phone backup (Settings → Google → Backup) and set an owner PIN.
4. Import their items from Excel (Items → ⋮ → Import) or add their top 20 items.
5. Show them: Stock Out → Sale, Payment In, Expense, Reports. Leave this checklist with them.

## What each shop should try (tick when done)
- [ ] 10+ sales, at least one with a party and part payment
- [ ] Purchase from a supplier, purchase return or sales return
- [ ] Share a PDF bill on WhatsApp; scan the UPI QR with a UPI app (do not pay, just check the amount)
- [ ] Print on their Bluetooth printer (if they have one)
- [ ] Scan a barcode to find an item and to add it to a bill
- [ ] Add an item photo with the camera
- [ ] Payment In / Payment Out, WhatsApp reminder to a party
- [ ] Expense (rent, tea…), cash to bank transfer
- [ ] Import last month's bank statement (PDF/Excel) and match it
- [ ] Batch & expiry item (medical store)
- [ ] Staff PIN with Sales Operator role (shop with staff)
- [ ] Switch language to Hindi and back
- [ ] Send Tally / Excel files to their CA; ask the CA if they imported correctly
- [ ] Back up to Google Drive, then restore on a second phone (owner's or yours)
- [ ] Use for 2 weeks instead of their current register / app

## Questions to ask at the end (5 minutes, call or visit)
1. What did you use most? What did you never use?
2. Where did you get stuck or confused? (show me)
3. Anything wrong in totals, stock, GST or balances?
4. Is anything slow? (opening the app, saving a bill, reports)
5. What is missing that your old app / register had?
6. Would you keep using it? Would you pay for it? How much?
7. Hindi users: any word that sounds wrong or unnatural?

## How problems reach you
- **Settings → Send feedback** (WhatsApp/email with phone model and app version).
- **Crash reports:** if the app closes unexpectedly, next time it opens it offers "Send report".
- Keep a simple sheet: shop · date · problem · screenshot · fixed in version.

## Done when
- 14 days complete with 12+ testers opted in
- No open crash or wrong-total bugs
- At least 3 shops say they would keep using it
