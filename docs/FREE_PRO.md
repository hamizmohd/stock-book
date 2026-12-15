# Stock Book Free and Pro

The release copy of Stock Book (branch `release/free-pro`, folder `StockBook-release`). The owner's own copy
(`StockBook-quality`, branch `feat/quality`) stays a full app with no Pro split.

Source: the owner's plan "Stock Book Free vs Pro plan (₹399)", 15 December 2026. This file turns it into code
decisions; where the plan names a file or key that is different in the code, the code's name is used and noted.

## The promise

- Free to use for one shop on one phone. **Pro is ₹399 + GST (₹471 on Google Play), once.** No subscription, no ads,
  no tracking.
- **Never paid:** a shop's own records. Backup, restore, Drive backup, the recycle bin, every export, reading and
  printing every saved bill (also bills made with Pro), PIN lock and fingerprint.
- Pro off never deletes or hides data: what was made with Pro stays readable, printable and exportable; only making
  new Pro things asks for Pro.

## Pro keys and where each one is gated

One `ProFeature` per row of the plan's Pro table. "Route" = the screen does not open without Pro (the upgrade sheet
opens instead). "Write" = the repository refuses the change, so a hidden button can't get round it.

| Key | What | Route / place gated | Write gated | Stays free |
|---|---|---|---|---|
| `SYNC` | Sync shop phones on the Wi-Fi (up to 5) | `sync` | pairing a new phone | phones already paired keep their records |
| `STAFF_PHONES` | Linked staff phones | `staffDevices` | linking a phone | — |
| `STAFF` | Staff and roles | `staff` | adding a staff member | existing staff can still sign in, so a shop is never locked out |
| `PAYROLL` | Attendance, salary, payslips | `attendance`, `staffPay` | marking attendance, paying | old payslips open read-only |
| `BUSINESSES` | Several businesses | adding a business in `businesses` | adding a 2nd business | every business still opens and exports |
| `STORES` | Several stores, transfers | adding a store; `copyItems`; Store Out/In bills | 2nd store, transfer bills | existing stores open |
| `ORDERS` | Sales / purchase orders, delivery challans | those bill types in the new-bill list | saving a new one | old ones open and print |
| `BANKING` | More than 1 bank account, cheques, Cash/Bank Transfer | adding a 2nd bank; the Transfer bill type | 2nd bank account, transfers | 1 cash + 1 bank account |
| `BANK_RECO` | Bank statement matching | `bankReco` | — | — |
| `ACCOUNTING` | Books: ledgers, trial balance, P&L, balance sheet, loans, fixed assets | `accounts`; adding a loan or fixed asset | loans, assets | — |
| `CA_EXPORT` | Tally XML, e-invoice / e-way bill JSON, CMP-08 | `caExport` | — | Excel/CSV and every report's PDF/CSV export |
| `ADV_REPORTS` | `itemwise`, `pnl`, `flow`, `reorder`, `serials`, `expiry`, `groups`, `tdstcs` | `report/{key}` for those keys | — | the other 13 reports (stock, low, daybook, partywise, balances, overdue, expenses, cashbook, profit, GSTR-1, GST purchase, HSN, GSTR-3B) |
| `BATCHES` | Batches and expiry, IMEI / serial numbers | the item's batch and serial switches | turning them on | items that have them keep them |
| `PRODUCTION` | Production (raw materials of an item) | the item's raw-material list and production bills | — | — |
| `PRICE_LISTS` | Price lists, wholesale prices, party groups | `priceLists`; wholesale price and party group fields | — | prices already set keep working on bills |
| `CUSTOM_FIELDS` | Your own fields on items, parties, bills | `customFields` | adding a field | values already typed stay on bills |
| `LABELS` | Barcode label sheets and roll labels | `labels` | — | — |
| `STOCK_COUNT` | Stocktaking | `stockCount` | — | — |
| `REPEAT_BILLS` | Repeat bills | making a bill repeat | new repeats | repeats already set stay listed and can be stopped |
| `LOYALTY` | Loyalty points | the loyalty switch | turning it on | points already earned stay on bills |
| `BILL_DESIGNS` | All 9 bill designs, any colour | the design and colour picker | — | **Classic, Modern, Simple** with the standard colour (the plan says "3 of the 9"; these three were picked) |
| `CATALOGUE` | Catalogue sharing | `CatalogDialog` | — | — |
| `ACTIVITY_LOG` | Activity log | the log tab of `activity` | — | the recycle bin tab |

Names in the plan that differ in code: the free "profit" report is `report/profit` (Item-wise Profit); "P&L" in
`ADV_REPORTS` is `report/pnl`.

## How Pro is known

- `:core` `ProFeature` (one key per row above) and `Pro`: which route, report, new bill type and bill design needs
  which key, and `NEVER_PAID_ROUTES`. Pure Kotlin, unit-tested (`ProFeatureTest`).
- `data/billing/Entitlement`: `isPro: StateFlow<Boolean>`, `buy(activity)`, `refresh()`. `PlayEntitlement` uses the
  Play Billing Library (one-time product `pro_lifetime`); `FakeEntitlement` is used in tests, debug and QA builds, with
  a hidden switch for both states.
- A purchase counts only in state PURCHASED and, once `playLicenceKey` is in `keystore.properties` (Play Console →
  Monetise → Licensing → Base64 licence key), only with Google's signature on it (`PurchaseSignature`). Every purchase
  is acknowledged at once (Google refunds unacknowledged ones after 3 days).
- "Pro: yes" is cached in a small file sealed with the Android Keystore (like `LinkSecrets.kt`), never in shop data,
  backups or phone transfer. Offline, the cache is trusted with no expiry. Only a successful Play answer with no
  purchase, or a refunded one, turns Pro off; a network error never does.
- Phones synced or linked to a Pro shop get Pro features from the main phone; limits 5 synced, 20 staff phones
  (`MAX_DEVICES` in `StaffLinkServer.kt`).

## Where it is in the code

- `MainActivity`: every screen is added with `screen()`, which puts `ProRoute` in front of the Pro ones; reports go
  through `Pro.ofReport`, and a new order, challan, store transfer or cash/bank transfer through `Pro.ofEntryType`
  (saved ones open without Pro). `ProGateTest` fails if a screen is added any other way.
- `ui/components/ProGate.kt`: `rememberProGate().then(feature) { … }` for buttons, the offer dialog, and the screen shown
  in place of a Pro screen (Get Pro, Restore purchase). Bought from there, the action carries on.
- `ui/settings/ProScreen.kt`: Settings → Stock Book Pro. Test copies (debug, QA, speed, `-Pstockbook.proTrial=true`)
  have a switch there to try Pro on and off without paying.
- `ui/BusinessSettings.kt`: without Pro, Classic, Modern and Simple in the standard colour.
- Builds: `R.bool.play_billing` is true only in the real release build. `-Pstockbook.proTrial=true` builds this copy as
  `com.stockbook.app.freepro`, so it can be tried on a phone next to the owner's own app.

## Build order

1. **Batch 1 (no accounts needed):** `ProFeature`, `Entitlement` (Fake + Play), the upgrade sheet and `ProGate`, the
   route gates, Settings → Stock Book Pro (status, Restore purchase, feature list), and tests: every Pro route asks
   for Pro when off; every "never paid" feature works with Pro off.
2. **Batch 2:** the write gates in the repositories, Pro-off edge cases (view-only), the 5-synced-phone limit.
3. **Batch 3, after the owner makes a Firebase project:** sign-in (Google, email), the 7-day trial
   (`TrialState` in `:core`), Settings → Account with "Delete my account", consent text.

## What the owner does (not code)

- Play Console: one-time product `pro_lifetime`, India price ₹471; licence testers; payments profile.
- Later: the Firebase project (guided), the deletion web page, Data Safety and privacy policy updates.
