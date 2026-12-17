# ECC whole-app review, 17 Dec 2026

The ECC reviewers read the whole app, one area at a time. This was read-only: nothing was changed while they worked. They found 34 confirmed problems. Anything already listed in `docs/AUDIT.md` or `docs/USER_REVIEW_2026-12-10.md` is left out.

**Plan (the owner's choice):** once UI batch 2 is pushed, fix these in groups of 5, worst first. Each group gets one full check, a test on a QA phone and the owner's go-ahead to push. Tick each item ☑ as it is fixed and give the commit.

**Batch 2's files** (`ui/entry/EntryEditScreen.kt`, `ui/entry/ItemPickerDialog.kt`, `ui/ReportsUi.kt`) were reviewed on 17 Dec after batch 2. What batch 2 itself brought in was fixed before it was pushed (commit 8aba853); what was there before is listed under "Found in the batch 2 review" below.

File paths are under `app/src/main/java/com/stockbook/app/`. Line numbers are as of commit 5b87522.

## Most serious, fix first

- ☑ **1. Bills can go missing after a badly timed power cut (saving data).**
  - About every 4,000 saved changes, and after a restore, the whole data file is rewritten. If the phone dies during that rewrite, the next start leaves an old change log in place. Bills saved after that go into the old log, and the restart after that sets them aside.
  - Where: `data/ShopData.kt:455-460` never clears a stale log (`staleJournal > 0`). `data/storage/ShopFileReader.kt:298-321`.
  - Fix: when `staleJournal > 0`, call `journal.compactNext()` and `save()` in `apply`.
  - Fixed (group 1): any left-over journal from an older snapshot, even one holding only its first line, now makes the shop be written again in full at once (`ShopData.writeAgainInFull`). Tests: `JournalEpochTest`.
- ☑ **2. A staff member's fingerprint can take over the owner's PIN (security).**
  - Fingerprint unlock opens the app as the owner for any fingerprint on the phone. Setting a backup password only asks for a fingerprint. "Forgot PIN?" accepts that password.
  - Where: `ui/money/LockScreen.kt:111-114` and `ui/settings/SettingsTab.kt:93` (`gate.then`).
  - Fix: use `gate.thenWithPin` for setting, changing or removing the backup password.
  - Fixed (group 1): setting, changing or removing the backup password takes the owner PIN in Settings, on the Home reminder and in Google Drive backup's "Turn on" (which asked for nothing before). Test: `FingerprintWarningTest`.
- ☑ **3. Daily backups without a password are readable by other apps and from a PC (security).**
  - Where: `util/AutoBackup.kt:77` (`getExternalFilesDir`) and `:314`.
  - Fix: keep the phone's own copies in private storage (`filesDir`), and move the existing ones.
  - Fixed (group 1): daily backups are kept in `filesDir/backups`; an older version's are moved there once at start (copied, synced and size-checked before the old one is deleted). Test: `BackupRestoreSafetyTest`.
- ☑ **4. A salary raise makes past months look unpaid (staff pay).**
  - Where: `data/Payroll.kt:55-56` and `:142-160`. The salary dialog in `StaffPayScreen.kt:530` doesn't reset `payFrom`.
  - Fix: keep a salary history (or, as a quick fix, set `payFrom` to this month when the salary changes).
  - Fixed (group 1): staff keep their earlier pay rates (`Staff.earlierPay`); a new salary counts from the month it is saved, and each month is worked out, shown and printed at its own rate. Tests: `PayrollTest`.
- ☑ **5. Two identical bank lines on the same day become one (bank matching).**
  - Where: `data/repo/BankRepository.kt:22-23`.
  - Fix: compare only against lines imported earlier, or number repeats within the file.
  - Fixed (group 1): a line is skipped only while the shop already holds as many like it as the statement has so far. Test: `BankRepositoryTest`.
- ☑ **6. A full return gives back more than was paid when the bill had a discount (billing).**
  - Where: `ui/entry/BillForm.kt:169`. A return always starts with no discount.
  - Fix: carry over the bill's discount, in proportion for a partial return.
  - Fixed (group 2): `Returns.discountShare` gives the return the bill's discount (points' worth included) in
    proportion to what its lines came to on the bill, GST included. On a new return it follows the lines kept, until
    a discount is typed. Tests in `ReturnsAndUpiTest`.
- ☑ **7. Staff who must not see purchase prices still receive supplier dues on their phone (staff phones).**
  - Where: `data/sync/StaffLinkRules.kt:168-181` (`oldDueAmount`, `openingApplied`, `tds`, `tcs`) and `:165`.
  - Fix: blank those for roles that can't see cost, and keep the owner's figure when they sync back.
  - Fixed (group 2): those four are blanked on purchase-side bills, and a supplier's opening balance is blanked
    too, for roles that can't see cost. A supplier changed on such a phone keeps the owner phone's opening balance
    rather than the blank. Tests in `StaffLinkRulesTest`.
- ☑ **8. The Accounts screen freezes on a big shop (speed).**
  - Where: `ui/AccountsViewModel.kt:46-48` and `util/Books.kt:52-60`. The books are rebuilt on the main thread on every change.
  - Fix: work them out once in the background, like `ReportViewModel` does.
  - Fixed (group 2): `AccountsViewModel` adds the books up on a background worker whenever the data changes,
    shows grey rows the first time and keeps the last figures meanwhile; a ledger's rows likewise. `Books.postings`
    adds up old unpaid bills once for all parties instead of going through every bill for each party. Test:
    `theBooksAreAddedUpAwayFromTheMainThread`.

## Billing

- ☑ "Full" ignores TDS: `ui/entry/BillTotals.kt:139-141`. Pass `billTotal - tdsAmount`. Fixed (group 3): the payment fields get the bill less the TDS. Test `fullIsTheBillLessTheTdsKeptBack`.
- ☑ Repeat bills: points are not used up, round-off and TCS are dropped, and IMEI numbers are copied. `data/RepeatBills.kt:82-88`. Fixed (group 3): points' worth comes off the copy's discount, TDS/TCS kept, rounded as the shop rounds, serials not copied. Test `aRepeatedSaleSpendsNoPointsAndKeepsItsTaxAndRounding`.
- ☑ Round-off at 50 paise rounds half to even: `BillForm.kt:259`. Use `floor(x + 0.5)`. Fixed (group 3): `roundedToRupee` in `data/BillRules.kt`, shared by bills and repeat bills. Test `halfARupeeRoundsUp`.
- ☑ A stock count can make two bills with the same number across two stores: `data/repo/EntryRepository.kt:479-493`. Fixed (group 3): each bill is numbered as it is added. Test `countsInTwoStoresGetTheirOwnNumbers`.
- ☑ Thermal receipt line amounts leave out cess: `util/ThermalPrinter.kt:100`. Fixed (group 3): the line amount includes cess (shown on its own line below). Test `aReceiptLineCountsItsCess`.
- ☑ Long terms, remarks, addresses and footers run off the PDF bill: `util/PdfWriter.kt:192` doesn't wrap.  Fixed (group 4): `text()` wraps at spaces (`wrapText()`), keeping typed lines.

## Stock, items and reports

- ☑ Stock count reads "1,200" as 1.2 and accepts negative counts: `ui/ToolsViewModels.kt:261, 347, 355`. Use `num()`. Fixed (group 4): `countTyped()` reads counts with `num()` and refuses below zero or not-a-number.
- ☑ Deleting a raw material breaks recipes: `data/repo/ItemRepository.kt:57-73` and `EntryRepository.kt:423-428`. Fixed (group 4): delete is refused while an item is made from it; production refuses a missing raw material.
- ☑ HSN codes lose their first zero in the accountant's CSV: `util/Reports.kt:796-804`. Fixed (group 4): a code with a first zero is written as ="0402" so Excel keeps it text.
- ☑ HSN Summary adds KG and PCS together: `util/Reports.kt:632`. Add the unit to the group key. Fixed (group 4): the unit is part of the group key.
- ☑ The customer catalogue PDF includes archived items: `util/Catalog.kt:33`. Fixed (group 4): archived items are left out.

## Backups and Google Drive

- ☐ An unchanged shop is uploaded in full every day: `data/cloud/CloudBackup.kt:94` against `:170` and `:108`.
- ☐ A new-phone restore can put another business's copy into the main shop: `ui/settings/CloudRestoreScreen.kt:121-129`.
- ☐ "Back up now" can crash when Wi-Fi returns a login page: `data/cloud/CloudRunner.kt:58-65`. Catch `JSONException`.
- ☐ A failed folder backup leaves a broken file: `util/BackupFolder.kt:36-45`. Delete it when the write fails.

## Staff phones and sync

- ☐ Bills made on a staff phone while its role changes can be wiped: `data/sync/StaffLinkClient.kt:103-110`.
- ☐ A staff phone with its date more than 2 days ahead loses its bills without a message: `data/sync/SyncMerger.kt:252` and `StaffLinkServer.kt:299`.
- ☐ A staff phone restored onto another phone is accepted with an empty code: `StaffLinkServer.kt:166`.

## Cash, bank and home screens

- ☐ "Balance in bank" can show the wrong closing figure: `ui/BankRecoViewModel.kt:71`.
- ☐ Business & bill settings: Back throws away about 30 changes without asking. `ui/BusinessSettings.kt:64`.
- ☐ Party form: after the phone turns, Back loses a half-typed party. `ui/parties/PartyEditScreen.kt:58` (use `rememberSaveable`).
- ☐ WhatsApp reminders fail for numbers written as 09876…: `util/Format.kt:180`.

## Smaller points

- ☐ Speed on big shops: statement import and auto-matching run on the main thread (`util/BankImport.kt:256-309`).
- ☐ Speed: staff pay is worked out again on every tap (`ui/money/AttendanceScreen.kt:104`).
- ☐ Speed: Unit Fix recomputes on every keystroke (`ui/items/UnitFixScreen.kt:46`).
- ☐ TalkBack: the account edit pencil can't be reached and is 18 dp (`ui/money/CashBankScreen.kt:224`).
- ☐ TalkBack: every price-list field is read as just "Price" (`ui/tools/PriceListsScreen.kt:146`).

## Left out

- Sales staff can change a customer's opening balance. This is an owner's choice, not a bug (the owner's phone allows it too).

## Found in the batch 2 review (there before batch 2)

- ☑ **Turning the phone loses a half-made bill (most serious of these).** `ui/entry/EntryEditScreen.kt:159-186`: `BillStart`, `BillForm` and the open dialogs are kept with plain `remember`, and the app turns with the phone, so the screen is made again from nothing. The item picker's typed quantities too (`ItemPickerDialog.kt:62-64`). Fix: keep the bill being made across the screen being made again (a saver, or the ViewModel).
  - Fixed: the bill (and the "changed?" snapshot for Back) is kept in the screen's ViewModel, so it lives through the
    phone turning and through a visit to another screen; the open sheet or picker and the picker's typed quantities
    use `rememberSaveable`. Tests: `theBillIsKeptWhenThePhoneTurns`, `theBillIsKeptThroughAVisitToAnotherScreen`.
- ☐ Speed: the first picker opened after a bill is saved counts the last 30 days of bills on the main thread (`ItemPickerDialog.kt` `PickerList`, and `EntryEditViewModel.quickItems`). Work it out in the background, once for both.
- ☐ Speed: report number cells each fit their text size (`ReportsUi.kt:350`, `NUMBER_FIT` is a getter). Measured on the vivo it is smooth (report scroll 1.4% slow frames); check again on a slower phone.

## Found later (the assistant session's ECC security review)

- ☑ Any link to `report/<key>` opened the report for any role (`MainActivity.kt:261`, `ui/ReportsUi.kt:270`); only the
  entry points were hidden. Fixed (group 5): `AccessPolicy.canOpenReport()` decides per report (owner and admin all;
  staff only low stock and overdue, and stock value, expiring batches and party-wise if they see cost); `ReportScreen`
  works nothing out for a role that may not, and the Home and Parties links follow the same rule.

