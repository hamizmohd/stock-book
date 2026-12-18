# Changelog

All notable changes to Stock Book. Newest first. Versions follow `versionName` in `app/build.gradle.kts`.

## Unreleased

- Ask StockBook answers shop questions and app-help questions locally in eight languages, with editable system
  voice input where available. Help refuses uncertain matches and only offers screens permitted for the current role.
- Every report checks the role when opened, including links from Home, Parties and the assistant.
- Assistant chat keeps pending replies and trims completed history to the latest twenty questions.

## 3.1

### Changed (saved bills never change)
- Renaming an item no longer changes the name on bills already saved, and an item that is on a bill can't be
  deleted (the app says on how many bills it is). Before, deleting an item took its lines off old bills and changed
  their totals. GST checks compare reprints and exports with the original, so a saved bill must stay as it was.

### Changed (attendance & salary, rebuilt)
- The month at a glance (salary still to pay, paid, who has no salary set), the day's attendance with one tap per
  person and "Mark the rest present".
- Each staff member's month: a calendar to mark days, the pay worked out line by line, salary not paid or an advance
  carried into the next month, payments listed, Pay salary / Give advance (its own expense category), the payslip
  shared, and the salary set right there.

### Changed (custom fields, rebuilt)
- A field is text, a number, a date (picked on a calendar), a list of choices (a tap) or yes / no; it can be
  required (the form won't save without it) and printed on bills.
- Settings → Custom fields shows each field as a card (type, required, on bills, how many records have it filled),
  reorders with arrows, and offers ready fields with one tap (Brand, Size, Drug licence no., PO number…).

### Added (dark mode, quality list C17)
- Settings > Appearance: Follow phone (the default), Light or Dark, for this phone. Every screen has a dark look with
  the same 4.5:1 text contrast (AccessibilityTest checks both looks); the Today card and the PIN screen keep their
  deep blue. The phone's status-bar icons follow the look.

### Changed (quality pass, docs/QUALITY.md)
- One colour per kind of entry on every screen (sales and money in green, purchases orange, expenses and returns red);
  sentence case on labels (a test keeps it so); every tab but Home shows its own name in the header.
- Lists say why they are empty and offer the one tap that helps ("No entries in this period" → Show all entries); a
  bill without a party reads "Cash sale" / "Cash purchase", never "-".
- A saved bill: Make a copy, Repeat and Delete in a labelled menu (Delete last, in red); an unpaid bill shows what is
  still due with Receive payment / Pay supplier and Remind on WhatsApp. Deleting a bill offers Undo.
- Messages use the app's own bar at the bottom instead of the phone's pop-up. The item page changes prices with a tap.
- Reports grouped (Sales & profit, Parties, Stock, Money, GST) with their own icons; report tables with visible lines
  and bold subtotals. Settings grouped (Business, Money & staff, Reports & records, Phones, Bills & stock, Security,
  Language & printer). White status-bar icons on the PIN screen; one corner size for every dialog.
- Fixed: the Reorder Suggestions subtitle and several messages were shown in English in the other languages; the
  Items and Parties empty messages, the bank statement import button and the automatic backup list too.
- The empty message of Entries, Items and Parties sits inside the list, so its button can be reached on a small
  screen or with large text; a search with no result offers "Clear search and filter".

### Tests that keep the rules (G1–G4)
- GST rules (GstRulesTest): bill numbers within 16 characters and never repeated in a financial year across the owner
  phone, a full-sync phone and staff phones; a saved bill's tax summary, e-invoice and Tally voucher never change when
  the item, the business settings or the bill design change; CGST + SGST always add up to the tax.
- e-invoice JSON checked against the GST e-invoice schema (EInvoiceSchemaTest; the schema is rewritten from the rules
  NIC publishes, which as published are not valid JSON Schema) for a sale, a credit note, IGST, cess, round-off and
  long names.
- A power cut at every point of a save, plain and encrypted (PowerCutTest), and four phones syncing at random with
  clocks that differ (MultiPhoneSyncTest).

### Fixed (found by those tests)
- e-invoice: CGST and SGST were each half the tax rounded on its own, so a line with an odd paisa lost one; they now
  add up to the line's tax exactly, as on the bill.
- e-invoice: names longer than the portal allows (100 characters, 50 for the seller's place, 300 for an item) are cut,
  a quote mark or backslash in a name (12" pipe) is replaced (the portal refuses them), and a name or place shorter than
  3 letters is listed as a problem instead of being sent.

### Fixed (bill preview, T10)
- Typing in Bill Settings started bill previews that wrote the same file at once, so the preview flashed "Preview not
  available". Previews now render one at a time, each in its own temporary file.

### Security (staff phone data encrypted, T9)
- A linked staff phone kept its copy of the shop as plain text unless someone set a backup password on it. It is now
  always encrypted, with a key locked to the phone (no password needed), from joining or from the first start after
  the update.

### Security (fingerprints, T8)
- Turning on fingerprint unlock now says first that every fingerprint saved on the phone will work as the owner's.
  Restoring or sharing a backup, linking a staff phone and changing the App Lock always ask for the owner PIN, never
  a fingerprint.

### Fixed (which backup folders are off the phone, T7)
- Any folder that wasn't one of three Android ones counted as a copy off the phone, so a phone maker's file manager
  or an SD card app silenced the "no copy off this phone" reminder. Now only places known to be off the phone count
  (Google Drive, OneDrive, Dropbox, a USB device); for any other the backup row says "We can't tell whether this
  folder is off the phone" and the reminder goes on.

### Security (PIN wait after a restart, T6)
- After wrong PINs the wait is timed on the uptime clock, which a restart sets back to 0; once the new uptime passed
  the wait's old start, the wait counted as over. The phone's boot count is now kept with the wait, so after a
  restart it starts again in full; no restart, date change or clock change makes it shorter.

### Security (slow connections, T5)
- The 10-second handshake limit applied to each read, not the handshake: a connection sending one byte every few
  seconds held one of the two connection slots for hours, and two of them stopped every phone syncing. The whole
  handshake now has one deadline (both servers), and the wrong-code memory keeps at most 256 addresses.

### Security (staff phone secrets out of backups, T4)
- The linked staff phones' secrets were in the data file and in every backup: without a backup password, a backup
  shared on WhatsApp was enough to connect as a staff phone. They now live in `stockbook.links`, locked with the
  phone's Android Keystore key and left out of every backup; a shop restored on another phone links its staff phones
  again (the restore message says so). Older data files are rewritten without them on the first start.

### Fixed (old bills kept their HSN codes, T3)
- Bill lines had no HSN code of their own: the bill PDF's tax summary, the e-invoice and the e-way bill looked up the
  item's code today, so changing an item's code or deleting the item changed older bills. Each line now keeps the code
  it was saved with; bills saved before get the item's current code once when the shop opens (the best there is).

### Fixed (power cut while saving, T2)
- A power cut after a new data snapshot was moved in but before the journal was emptied left the old journal, which
  the next start played over the newer snapshot: records went back to older versions and deleted ones came back.
  Every snapshot now has an epoch that the journal names; a left-over journal is set aside (a copy is kept) and the
  owner is told. Plain and encrypted data alike; older files are read as before.

### Fixed (bill numbers within 16 characters, T1)
- A phone paired by full shop sync put 12 characters of its device id in every bill number
  (`GM/25-26/3F2A9C81B0D4/14`, 25 characters), which the e-invoice portal refuses (16 at most). Each phone other than
  the main one now gets a one-character code from the main phone (`GM/25-26A/14`); linked staff phones use the same
  codes (an existing staff phone's longer code, e.g. "RED", is replaced on its next sync). Bills already made keep
  their numbers; the e-invoice and e-way bill exports list any number over 16 characters instead of sending it.
- Bill Settings refuses a sale prefix that would make numbers longer than 16 characters with phone codes (a 5-character
  prefix with yearly numbering); Home says so if an older setting allows it. Sync protocol 5, staff protocol 4:
  update every phone.

### Added (charts, 1 Dec)
- Reports opens with the last 6 months and Home shows the last 7 days as bar charts: sales, profit, money received
  or purchases (staff who may not see costs get no profit chart). Tap a bar to see its figure; a month with a loss
  hangs below the line in red. The profit bars use the Profit & Loss report's own sums, so they always agree.

### Added (labels and price tags, 1 Dec)
- Items → ⋮ → Labels & price tags: choose the paper (A4 sheets of 24, 40 or 65 labels; a 50 × 25 or 38 × 25 mm roll
  for a label printer, one label per page; or A4 shelf price tags, 21 to a page), whether labels show the price,
  the MRP ("MRP ₹40  Our price ₹36") and the shop name, then make a PDF or print on the Bluetooth receipt printer
  (with a real barcode). The paper chosen is remembered. Price tags need no barcode, so items don't get one for them.

### Added (batch scan, 1 Dec)
- Scanning on a bill and in a stock count keeps the camera open: after each barcode it opens again for the next
  one until Back is pressed, showing how many were scanned. Settings → "Ask quantity after each scan" asks how many
  to add after each barcode instead of adding one.

### Added (loans and fixed assets, 1 Dec)
- Cash & Bank → + → Loan taken or Fixed asset. A loan shows what is still to repay, with Loan received and Repay
  (transfers with the bank); an asset shows its value, with Bought / added and Depreciation (an expense that lowers
  its value). Both are on the balance sheet (Loans (Liability), Fixed Assets) and in the Tally export; interest is an
  ordinary expense. They never count as cash: bills can't be paid into them and cash totals and the Cash & Bank
  book leave them out.

### Added (party groups, 1 Dec)
- A party can be put in a group (Retailers, Wholesalers, an area); the form offers the groups already used. The
  Parties tab has a Group filter whose totals follow the group, the group shows on party rows and pages, search
  finds it, and Reports has a new Party Group Report (sales, money received and dues per group).

### Added (several businesses, 1 Dec)
- Settings → Businesses: add another business (a second shop or firm) and switch between them. Each has its own
  items, parties, bills, settings, PIN, backups, photos and sync; one is open at a time, and switching saves the open
  one and starts the app again in the other. The first business stays exactly where its data always was.
- Other businesses' data is in `businesses/<id>/` (included in Google's automatic backup and phone transfer), their
  photos in `business_images/<id>/` and their automatic backups in `backups/<id>/`. Not offered on a staff phone.

### Added (staff attendance and salary, 1 Dec)
- Staff & Roles → Attendance & salary: mark each staff member present, half day, absent or on paid leave for a day;
  see their month (days paid, earned, paid, still due or paid in advance), pay them (an expense "Salary" paid to
  them, from cash or bank; paying for a month already over is dated its last day) and share a payslip PDF.
- A monthly salary is paid for every day except absences (half a day off counts half), so only absences need
  marking; a daily wage is paid for the days marked worked. Set either in Edit Staff.
- Attendance is a new table in the data file (kept, synced between owner phones and backed up like the others);
  staff phones never receive or change it.

### Added (repeat bills, 1 Dec)
- A bill or expense can repeat every week or every month (the Repeat button on the bill): when the app opens, the
  copies due are made, each a new bill dated its day (catching up if the app wasn't opened); monthly bills keep
  their day (the 31st falls on a short month's last day, then back on the 31st). Sales and purchases start
  unpaid, payments and expenses keep their amount. The repeat belongs to the phone where it was set up (so two
  phones never both make a copy); a deleted bill stops repeating.

### Added (photos on bills, 1 Dec)
- Bills and expenses can keep up to 5 photos (the supplier's invoice, a receipt): Camera or Gallery in the bill
  editor, thumbnails on the bill that open full size. They are shrunk and kept with the item photos, so a Stock Book
  backup file has them; another phone shows "On another phone" in their place.

### Added (catalogue, 1 Dec)
- Items → ⋮ → Share catalogue (PDF): your items with their photos and sale prices (MRP when higher), 8 to an A4
  page, to send on WhatsApp or e-mail. Choose a category, whether to show prices, and only items in stock. No
  purchase prices are ever on it.

### Added (GST extras, 1 Dec)
- Parties have a shipping address (if different): printed as "Ship To" on sale-side bills and used as the delivery
  address in the e-Way Bill file.
- Proforma invoices: "+ → Proforma Invoice" makes a quotation titled PROFORMA INVOICE, numbered on its own (PI-1,
  PI-2…), convertible to a sale like a quotation.
- Reverse charge on purchases with GST: the supplier is owed the goods only; the GST shows on the bill, is payable
  by you in the GSTR-3B summary (row 3.1(d), shown only when used) and claimed as input credit; the Tally export
  books it to "Output GST Payable on Reverse Charge".
- TCS / TDS left out: TCS on sale of goods ended in April 2025 and TDS on purchases applies only to buyers with over
  ₹10 crore turnover.

### Fixed
- The e-Invoice file wrote "FreeQty": 0 on every line; it is now written only for lines with free pieces.

### Added (free quantity, 30 Nov)
- Bill lines on bills with a party have a "Free qty" box for scheme pieces ("10 + 1 free"). Free pieces move stock
  (and batches and serial numbers) but carry no amount or GST; average cost spreads a purchase over the free pieces
  too, and profit counts their cost. Bills print "10 PCS + 1 free"; the e-Invoice file has FreeQty and the e-Way
  Bill file the quantity moved.

### Added (custom fields, 30 Nov)
- Settings → Custom fields: up to 5 of your own fields each for items (e.g. brand), parties (e.g. drug licence no.)
  and bills (e.g. PO number). They show in the add / edit forms and on the item, party and bill pages, items and
  parties can be searched by them, and those ticked "On bills" print on PDF bills and thermal receipts. Item fields
  are columns in the stock summary export and are read back by the item import (a column with the field's name);
  the import template includes them. Staff phones get the field names; other full-sync phones keep their own
  settings, as before, so add the same fields there.

### Added (stock count, 30 Nov)
- Items → ⋮ → Stock count: type what is on the shelf or scan each piece (every scan counts one), see what differs
  (filters: not counted, different), then Apply count: one Stock In of what was found over and one Stock Out of
  what was missing, at average cost, both in the activity log. Items not counted are left alone; items with batches
  or serial numbers are adjusted on their own page. A count in progress survives the app being closed in the
  background. Only the owner and admins can apply it.

### Added (faster billing, 30 Nov)
- While adding an item to a bill: the party's last price for it and the item's latest different prices (sale prices
  on sale bills, purchase prices on purchase bills) show as chips under the price; tap one to use it.
- The profit a sale, quotation, order or challan makes shows under the total while it is being made (at average
  purchase cost, as in the profit report), only to those allowed to see purchase prices; it warns when an item has
  no purchase price yet.
- "Make a copy" on a bill opens a new bill (today, next number) with the same party, items, discount, charges and
  note; for payments and expenses also the amount, account and category.
- docs/COMPETITORS.md: StoDo, Khatabook, myBillBook and Vyapar compared with Stock Book, and the features still to
  build, ranked.

### Fixed (big shops: sync and staff phones, 30 Nov)
- Syncing shop phones and linking a staff phone sent the whole shop as one message, built in memory several times
  over on both phones: a busy shop's first sync (or a new staff phone) ran out of memory, or went over the 160 MB
  message limit, after a year or two. Changes now go in pieces of about 1 MB and are merged as they arrive; four
  years of a busy shop go to a new phone or a staff phone inside a 384 MB heap (tested both ways).
- A sync cut short keeps what arrived and the next sync finishes it; a staff phone's copy cut short changes nothing.
- Sync protocol `SB-SYNC-4` and staff phones `SB-STAFF-3`: update Stock Book on all the shop's phones together (an
  older phone is told to update).

### Fixed (big shops, 30 Nov)
- A busy shop (100 bills a day) could run out of the phone's memory after about a year: opening, saving and
  backups each held the whole shop in memory several times over (about 380 MB at one year, over 2 GB at four).
  The data file, backups and restore are now read and written line by line as streams, and repeated text is
  shared while loading: four years (144,000 bills) hold about 155 MB, open in about 4 seconds, and the whole
  cycle (open, save, rewrite, locked backup, encryption, restore) is tested inside a 384 MB heap.
- Running out of memory while opening no longer counts as damaged data (which opened an empty shop and let new
  bills be saved over the data): the files stay untouched and the app says there isn't enough memory, with Try again.
- Setting or removing the backup password (and restoring a backup) no longer freezes the screen while the data
  file is rewritten; it runs in the background and anything saved meanwhile is kept.
- Backups: version-3 lines inside; locked backups sealed in pieces (SBK2). Older backups still restore.

### Added (25 Nov)
- Price lists: an Items tab and a Customers tab. Customers lists every customer with search, a tick for who gets the
  list (moving them from another list), and "Add new customer"; a new list opens on Customers.
- Bills: items added from the item picker show as one short row (qty × price and amount) instead of the full editor;
  the pencil opens it. A line still missing a price, quantity, batch or IMEI stays open until Done.

### Changed (staff phones, 29 Nov)
- Staff use their own phone with the normal app, showing only what their role allows. The owner links the phone
  once with a QR code (Staff & Roles → Staff phones); it stays linked until the owner removes it or deletes the
  staff member, and opens with the staff member's own PIN.
- The staff phone keeps a copy of what its role may see, so it works when the owner phone is away; changes swap
  whenever both are on the shop Wi-Fi (every minute, and within seconds of a new bill).
- The owner phone checks every change against the role and undoes the rest; a role change sends a new copy; a
  removed phone wipes its copy the next time it connects. Replaces the connected staff workspace.

### Added (bills, 25 Nov)
- Nine bill designs (Classic, Modern, Simple, Bold, Elegant, Minimal, Retail, Wholesale, Stripe), each with its own
  table header, lines, title and total style, in any colour: 12 ready colours or your own hex code.
- Tax summary by GST rate under the items (on by default), an MRP column, terms & conditions, and transport
  details (transporter and LR no.) on the bill.
- Original / Duplicate / Triplicate: up to three labelled copies in one PDF.
- Entries tab: Sale and Purchase buttons with a round New Entry button between them.
- Item picker on the bill is full-screen: tick many items, type a quantity (decimals like 0.6 allowed) and price
  for each; Back asks "Discard selected items?" when quantities were typed.

### Added (security and backups, 24–25 Nov)
- "Confirm it's you": the owner PIN (or backup password) is asked again before the owner PIN, staff, backup
  password, sync, restore and other sensitive settings; one confirmation lasts 2 minutes.
- Forgot PIN? on the lock screen: set a new PIN with the backup password.
- The wait after wrong PINs can no longer be skipped by changing the phone's date.
- Home reminds the owner when the shop has no backup off the phone, no backup password, or the last backup
  failed. Every automatic backup is read back to check it; a copy left on the phone itself doesn't count.
- Item photos are left out of Android's Google backup so it stays under the size limit (Stock Book backup files
  still include them).
- Release builds without the upload key are made unsigned instead of failing.

### Changed (languages, 24 Nov)
- Every screen is translated into all seven regional languages; `LanguageScanTest` fails on leftover English.

### Added (Bill Settings, 24 Nov)
- Draw the bill's signature with a finger or stylus: smooth pen-like ink (thinner where the hand moves fast, or
  following a stylus's pressure), thin/medium/bold pen, black or blue ink, Undo and Clear; blank space is trimmed.
  A photo of a signature or stamp still works.
- Bill numbers: sale bills can have the shop's own prefix (GM/1), and every kind of bill can start again each
  financial year (GM/25-26/1 from 1 April). Bills already made keep their numbers; Bill Settings show the next one.
- Bills for a party show the previous balance and the total due after the bill (can be turned off).
- Live preview in Bill Settings: the real bill PDF for a sample sale, redrawn as you type.

### Fixed (24 Nov, from the "road to 10" review)
- Sync: someone on the shop Wi-Fi could make the main phone hold up to 200 MB (400 MB unpacked) before proving the
  pairing code, and crash it. Before the code is proved only 16 KB messages are read and the handshake must finish
  in 10 s; at most 2 phones are served at once. Wrong-code lockouts now count per Wi-Fi address, so one stranger
  can't block sync for the whole shop.
- Saving: writes are forced onto the disk, and a new snapshot replaces the old one with an atomic move. Before, a
  failed rename deleted the old file first, leaving a moment with no data file. The previous snapshot is kept as
  `stockbook.json.bak` and opened (with the journal) if the current one is damaged; the owner is told. One damaged
  record no longer stops the whole shop from opening: it is skipped and a copy kept. Saves still being written
  finish when the app goes to the background.
- Text cut off on small phones with large text: "Save & View Bill", the Items heading on a bill, and Payment In in
  Tamil on the New Entry sheet.
- Crash reports leave out the errors' messages (which could hold an item, a party or an amount); a freeze ("app
  not responding") is now offered as a report too on Android 11 and later. Nothing is sent unless the owner chooses.
- A photo committed by accident is removed.

### Changed (code and tests, 24 Nov)
- Sync is owned by the app container (`SyncService`); the slow parts of a merge run off the main thread.
  `ArchitectureTest` fails when a new global object holds changing state.
- Short calls are kept on one line again (three ktlint wrapping rules turned off); detekt checks complexity and
  long functions in CI, with a baseline of what was already there.
- `TranslationsTest`: every new phrase must be translated into all seven languages (older gaps are listed and can
  only shrink). `TextFitTest`: no text cut off on the main screens in four languages at 360 dp and 130% text.
  `OldFormatsTest` also saves version 3.0's files in today's format and reopens them with the same numbers.

### Changed (settings search, smooth on cheap phones, 23 Nov)
- Settings: a search box at the top shows only the matching rows.
- Home: the period figures are one card (sales, purchase, profit; entries and stock in / out behind "More details")
  instead of six boxes, and recent entries show 5, so more fits on the first screen. An empty item list has an
  "Add your first item" button.
- Reports, PDFs, Excel files, Tally / e-invoice / e-way bill files and backups are made off the main thread, so the
  screen never freezes on a cheap phone with a year of bills: a report shows a spinner the first time and keeps the
  last result on screen while a new period is added up; files show "Making the file…" while they are made.
- Loading, warm-up totals, automatic backups, printing and phone-to-phone sync run in coroutines instead of hand-made
  threads (`ArchitectureTest` keeps it that way). Debug builds log disk and network use on the main thread
  (StrictMode).
- The global `Db` object is gone (A8): the shop's data is a `ShopData` the app container owns, and the tests share
  one (`testShop`). `ArchitectureTest` fails if it comes back or a screen holds it.
- The records, money types, role rules, totals and sync rules are a plain-Kotlin `:core` module (A9) whose tests run
  without Android in seconds (`gradlew :core:test`). Coverage is measured over both modules
  (`gradlew koverVerifyAll`, 83.3% of lines).
- The big screen files are split into smaller pieces (Settings sections, the bill editor's totals and party notes,
  the item page's cards, and one file per screen for parties, categories, copying items, labels, price lists and the
  activity log); nothing on screen changes.
- Who is logged in (`Session`) is no longer a global object either: the shop data owns it and the bill rules are told
  whether the owner is using the app.

### Fixed
- Hindi: the lock screen's "Owner or staff: enter your PIN" showed in English (the Hindi check missed it); it is
  translated now.
- CI: the timing tests (StorageTest) ran at the same time as R8 shrinking the release APK and lint, so a bill save
  took over 150 ms and the run failed. They now always run after those steps, as they were meant to; the limits are
  unchanged.
- Accessibility: money-in green, money-out red and warning amber were too light to read easily (3.4:1, 4.4:1 on grey,
  3.5:1); they are now darker shades that meet WCAG's 4.5:1. The floating "Add Item" / "Add Party" / "New Entry"
  button always has a label for TalkBack. `AccessibilityTest` checks that every button on the five main screens
  has a label (also at 200% font size) and that every text colour meets 4.5:1.
- "Get import template" (Items menu) could close the app if sharing the file failed.
- Sync: a phone whose clock was wrong could overwrite newer edits. Phones now use a hybrid logical clock, so an edit
  made after a sync is always newer than what that sync delivered.
- Sync: two edits with exactly the same stamp now resolve the same way on every phone.
- Sync: a new phone joining a main phone that had no items or bills yet crashed.
- A save refused by the data layer (staff role, last store, missing store) no longer reports "Saved".

### Added
- `docs/ARCHITECTURE.md` (layers, the dependency rule, where new code goes) and six decision records in `docs/adr/`;
  the README diagram shows the new layers.
- `OldFormatsTest` with recorded version-3 files (`fixtures/v3`: data file, journal and backup from a shop full of
  awkward amounts): they must keep loading with the same balances, stock and totals when the storage format changes.
- README: four screenshots from `publish/store/` and test, coverage and licence badges.
- Test coverage with Kover: 82.2% of lines (79.5% of instructions, 59.7% of branches). CI fails if line coverage
  drops below 81% and keeps the HTML report.
- While a backup password is set, the data file and journal on the phone are encrypted too (AES-256-GCM,
  `stockbook.enc`). The data key is locked by the phone's Android Keystore (opens without asking) and by the backup
  password, so after a Google restore or phone transfer the new phone opens the shop once the password is typed.
  Switching on or off writes the new files and reads them back before the old ones are deleted. Without a backup
  password nothing changes.
- Backup password (Settings → Backup password): backup files, automatic and shared, are locked with AES-256-GCM
  and a PBKDF2 key; restoring one asks for the password and says plainly when it is wrong. Older backups without a
  password still restore. The phone keeps only the derived key (in the settings, which travel inside the locked
  backup), never the password.
- Sync pairing codes are 10 characters (no 0/O or 1/I, shown as two groups of five) instead of 6 digits, so a code
  caught between the phones can't be guessed offline. Sync protocol `SB-SYNC-3`: a phone on an older version is told
  to update both phones. A main phone with an old 6-digit code gets a new code when it starts.
- `Paise` (`data/Paise.kt`): money as whole paise with exact sums and the bills' one rounding rule (half away from
  zero). First step of storing all money as paise; the money fields still use Double for now.
- Golden test (`GoldenReportsTest`): a fixed sample shop (2 stores, 40 items, 30 parties, about 600 entries of every
  type, bank lines) writes every report, the books, all balances, stock, loyalty points, Tally XML and e-invoice /
  e-way bill JSON to text and compares it with `golden/shop.txt`, so a refactor that changes any number fails.
  Reports read today's date through `Db.wallClock`, which the test fixes at 31 Mar 2026.
- Sync ignores records stamped more than two days ahead of the phone's clock and shows how many were skipped. A phone
  set months ahead can no longer drag every phone's clock forward, and a stamp near the largest possible value can no
  longer make a record impossible to edit; such stamps already on disk are repaired at start-up.
- Sync screen warns when the two phones' clocks differ by more than a minute.
- Save and delete functions return `SaveResult` (`Ok` or `Denied(reason)`); every refusal is shown on screen.
- PIN hashes use 100,000 PBKDF2 rounds; older hashes are upgraded when the PIN is next typed.
- Release builds are minified and resource-shrunk (about 15 MB to 5 MB), with keep rules in `app/proguard-rules.pro`.
- LICENSE file (proprietary, all rights reserved). CONTRIBUTING.md and the templates say outside contributions are not accepted.

### Changed
- Shorter forms: a new item shows name, category, unit, opening stock and prices; a new party shows type, name,
  phone and opening balance. The rest opens with "More details" (an item or party being edited shows everything).
  Back on a changed item or party form asks "Discard changes?". The bill editor has a scan button: each scan adds the
  item, or one more of it.
- Faster sales: New Entry shows the four everyday types (Sale, Purchase, Payment In, Expense) first; a new bill
  lists its most-used items, one tap adds one (a cash sale is Sale → item → Save); the item list puts the most-used
  first. Back on a started bill asks "Discard changes?". The first tab is called Home and the getting-started list
  shrinks to one line once half done. New phrases are translated into all seven languages (to be reviewed).
- Architecture (A7, group 6 – done): the bill editor reads `EntryEditViewModel` (saving bills and stock transfers,
  matching a bank line, numbering); its line card, item picker and payment chips, the store switcher, the data-unlock
  screen and MainActivity read the app container. No screen, helper or MainActivity calls `Db` or `Session` any more,
  and `ArchitectureTest` now checks all of `ui/` and `util/`. Starting with an empty shop when the locked data's
  password is forgotten moved into the app container.
- Architecture (A7, group 5): Cash & Bank, Staff & roles, the lock screen and the Settings tab with its dialogs
  read their ViewModels. The PIN check moved into `LockViewModel` step for step (owner or staff PIN, slowing down
  guessing, upgrading an old hash); logging in and locking go through the app container.
- Architecture (A7, group 4): the home screen (Stock tab, today's card, attention card, getting started) reads
  `HomeViewModel`; the item page, Categories and Copy Items read their own ViewModels (making an item from raw
  materials goes through EntryRepository). The bill and item rows used on many screens look names up through the app
  container.
- Architecture (A7, group 3): the parties tab, party page and party editor, the items tab and item editor, and bank
  reconciliation read their data from ViewModels, each with plain JUnit tests. The bank cards and the column-mapping
  dialog take values and callbacks instead of calling Db. The add / edit forms keep the typed text on the screen until
  Save; the checks and saving moved to the ViewModels.
- Architecture (A7, group 2): the sync screen, bill settings, stores, barcode labels, price lists, activity log /
  recycle bin and the bill view read their state from ViewModels, each with plain JUnit tests (the sync screen's network
  sits behind `SyncNetwork`, so it is tested without Wi-Fi). Adding, renaming and deleting stores moved into a
  `StoreRepository`. The save-error warning and refusal messages read the app container instead of Db.
- Architecture (A7): the Entries tab reads `EntriesViewModel` (period, type filter, search, sales and purchase totals,
  and the PDF). The period, filter and search now last while the app is open (also across rotation) but start again
  if Android closes the app in the background, where before they were saved across that too.
- Architecture (A7): "Send to CA / Tally" reads `CaViewModel`, which makes the Tally XML, e-invoice and e-way bill
  JSON and the Excel reports; the screen only writes and shares the files. `CaViewModelTest` checks them without a phone.
- Architecture (A7): the report list and each report read their state from `ReportsViewModel` / `ReportViewModel`
  (the period chosen and the report, built again only when the data or the period changes).
- Architecture (A7, first screen): the Accounts screen (trial balance, P&L, balance sheet, ledgers) reads one
  `AccountsUiState` from `AccountsViewModel` and sends events; the reports it exports are built there. The ViewModel
  has plain JUnit tests; `ArchitectureTest` keeps the screen off Db and Session.
- Tests (A8, part): `ArchitectureTest` locks in the layering rules that hold today (util/ and BillRules don't call
  Db; only repositories, sync and start-up hold the ShopState writer; repositories don't call Db or Session).
- Code (A13, part 1): `ui/Common.kt` (743 lines) is split by kind into `ui/components/` (theme and colours, bars,
  cards, fields, dialogs, scanner, rows), and the six biggest screens get a folder each (`ui/entry/`, `ui/home/`,
  `ui/settings/`, `ui/items/`, `ui/bank/`, `ui/money/`) with their cards and dialogs in files of their own. Code moved
  only; nothing on screen changes. Four screen functions are still over 400 lines on their own (bill editor, settings,
  item editor, bank reconciliation); they get split when they move to ViewModels (A7).
- Architecture (A6): the app has an Application class (`StockBookApp`) that builds one `AppContainer` at start-up.
  Loading the data, the first backup and starting sync moved there from MainActivity; the container hands out the
  shop view, repositories, role check, sync and backups for the ViewModels to come.
- Architecture (A11): `ShopState` lists are read-only; only the holder of `ShopState.Writer` (repositories, the
  sync merge, start-up and restore) can change a record. `Db.items` and the other lists are now plain read-only lists.
- Tests (A12): `SyncMergerTest`, `ShopJournalTest` and `ShopQueriesTest` test the merge, the journal writer and the
  cached lookups on their own (plain JUnit, no Db, no Robolectric); 230 tests in all.
- Architecture (A5, rest): the sync merge moved to `SyncMerger`, saving to `ShopJournal`, reading the files to
  `ShopFileReader`, and lookups and cached totals to `ShopQueries`; Db is down from 1,363 to about 740 lines of
  start-up code and delegates. Nothing in `util/` or `BillRules` calls Db any more: reports, PDFs, exports, printing
  and bank import take a `ShopQueries`, writes go through a repository passed in, and sync / backups work through
  `SyncHost` / `BackupHost`. No behaviour change (golden test identical).
- Money (T6, step 6): profit & loss, balance sheet, ledger running balances and the profit report add up in
  whole paise; closing stock and profit (which use average cost) are rounded to the paise once. The golden file
  was re-recorded with the owner's OK: 2 lines lose decimal noise (e.g. net profit 361826.24100930244 is now
  361826.24); nothing else changes.
- Money (T6, step 5b): a bill's discount, charges, payment, round-off and every total worked out from them (subtotal,
  GST, cess, bill total, amount due, party and cash changes) are `Paise`: a bill's arithmetic is now exact whole
  paise. Files and sync keep the same format; every report and export is unchanged (golden test identical).
- Money (T6, step 5a): each bill line's amount, gross, GST and cess are `Paise`; a bill adds its lines in whole paise.
- Money (T6, step 4): bank statement amounts and running balances are `Paise`.
- Money (T6, step 3): party opening balances, credit limits and account opening balances are `Paise`, and the trial
  balance adds each ledger up in whole paise, so books show exact amounts (no 190989.44000000015). Files keep the
  same format. Unit prices stay exact decimals on purpose: a box of 12 at 100 is 8.3333 a piece, and rounding the
  price to paise would change the bill. The golden file was re-recorded with the owner's OK: 29 lines lost only
  floating-point noise; all 47 numbers on them are unchanged to the paisa.
- The sync merge's rules (a newer edit wins, a delete blocks older copies, exact ties settled the same way on every
  phone) are pure functions in `data/sync/MergeRules.kt`, tested on their own (`MergeRulesTest`).
- The shop's lists and settings live in `data/ShopState.kt`; settings are read and changed through
  `data/repo/SettingsRepository.kt` (first repository; `Db.settings` and `Db.updateSettings` delegate to it).
  Saving and deleting items and categories go through `data/repo/ItemRepository.kt`, accounts through
  `AccountRepository`, staff through `StaffRepository`, parties and price lists through `PartyRepository`, bank statement lines through `BankRepository`, the activity log and recycle bin through `AuditRepository`, bills (numbering, saving, transfers, production, deleting)
  through `EntryRepository`, each
  with its own tests.
- Stock, batches, serial numbers, average cost, party and account balances and loyalty points are worked out by
  pure functions in `data/ledger/Totals.kt` (plain lists in, a map out); `Db` only caches the results until the
  data changes. `TotalsTest` checks each one on small hand-made lists.
- Loading and saving go through `data/storage/ShopStorage`: `FileShopStorage` holds the file code (snapshot written
  to a temporary file and swapped in, journal appends, one writer thread, unreadable files kept aside) unchanged,
  and `MemoryShopStorage` keeps a shop in memory for tests. `Db` no longer reads or writes files itself.
- Role rules (who may create, edit, delete, see costs, reports, money, settings) moved from `Session` into the pure
  class `data/rules/AccessPolicy.kt`; `Session` keeps who is logged in and hands out `Session.policy`. A new test
  checks every role against every action.
- The sync clock (stamping, observing other phones' stamps, the two-day limit) moved out of `Db` into
  `data/sync/HybridClock.kt`, with its own tests; tests fake a phone's clock with `HybridClock { ... }`.
- Build: Android Gradle plugin 9.5.1, Gradle 9.9.1, Kotlin 2.4.21, compile and target SDK 37, Compose BOM 2026.09.00,
  current AndroidX libraries, Robolectric 4.18, current GitHub Actions. Android lint reports no issues.
- Code style: ktlint (120-character lines) runs in CI; all code reformatted. Short conditions, assignments and
  if/else values the formatter had split over several lines are back on one line.
- Unit tests run several test classes side by side (number set by CPU cores and memory, `stockbook.testForks`
  overrides it); Gradle build cache and configuration cache are on. On a 7.7 GB PC the suite went from 10.8 to
  about 6.7 minutes. `StorageTest` (its time limits depend on every core being free) runs on its own afterwards
  in `testDebugTimingTests`; its one-bill save is timed as the fastest of three saves after a warm-up save.
- CI also builds the release APK, so a broken R8 keep rule fails CI. CONTRIBUTING.md no longer repeats its notice.
- CI builds with JDK 21, the same version the release builds are made and tested with (it used JDK 17).
- The ktlint setup no longer uses a Gradle feature that Gradle 10 removes.
- `util/Backup.kt` is now `util/AutoBackup.kt` and `util/Printer.kt` is now `util/ThermalPrinter.kt`.
- Sync merges apply changes to a plain copy and update each list once: replacing 30,000 records went from about 4.9 s to well under a second. The large-sync test now checks that merge time grows in proportion to the number of records instead of using a fixed time limit.
- Party and cash/bank balances are added up in whole paise, so thousands of small amounts no longer drift.
- Sync merges find records by position instead of scanning lists (large first syncs are much faster).

## 3.0

Tagged `v3.0` at commit `10b6369`. First version in this repository: stock, GST billing, party ledgers, cash and
bank, double-entry books, reports, bank reconciliation, Tally / e-invoice / e-way bill exports, staff roles, backups,
8 languages. It also included:

- Staff roles enforced in the data layer, not only by hiding buttons.
- Encrypted phone-to-phone sync (ECDH P-256, AES-256-GCM); the pairing code is never sent.
- Bills that got the same number on two phones are renumbered after a sync.
- "Your data is not being saved" warning when storage is full, with recovery once space is freed.
- Bill rules in `data/BillRules.kt`, separate from the bill screen.
- A year of bills (36,000) no longer froze the app on start (about 65 s to about 13 s on a test phone).
- Fixed: a blank white screen after deleting a bill; CGST + SGST not adding up to the tax; rates on bill PDFs shown
  without two decimals.
- GitHub Actions workflow running tests, lint and a debug build.
