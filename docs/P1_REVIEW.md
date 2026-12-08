# P1 feature-by-feature review

Source: task P1 of `Stock-Book-Road-to-10.pdf`. Every feature on the PDF's list gets the nine-question checklist; what
the review finds is fixed. This file records the first pass (8 December 2026). A question is only ticked when a test
or a check on the phone proves it; "needs a person" marks questions code cannot answer.

## How each question is checked

| Question | How it is checked now |
|---|---|
| Useful | Owner decision. Every listed feature can already be hidden in Settings → Optional tools (S3). Needs the owner and the beta shops (U2). |
| Clear | First screen says what it is for: the "How this works" notes (P5) on the 13 advanced screens; the rest by reading the screen. |
| Empty and error states | `QualityTest` (empty lists say why and what to do) and the per-feature tests listed below. |
| Safe | Deleting or changing money asks first or can be undone (`ConfirmDialog`, recycle bin, Undo messages); saved bills never change (`EntryRepositoryTest`, `AuditRepositoryTest`). |
| Translated | `LanguageScanTest` in all 7 languages. **This pass** widened it to every report, the CA export screen, custom fields, businesses, attendance and salary, optional tools, labels, stock count and copying items, and made it fail when it cannot open a screen (before, a screen it could not find was skipped without a word). |
| Both looks | Colours only come from the theme (`DesignRulesTest`, P4), so the dark look applies everywhere; contrast of every text colour on its background is tested at 4.5 : 1 in both looks (`AccessibilityTest`). A visual check of each screen in dark needs the phone. |
| Small phone, large text | **New in this pass:** `AccessibilityTest.everyFeatureScreenWorksOnASmallPhoneAtDoubleText` opens every feature screen and report at 320 dp wide and 200% text. |
| TalkBack | The same test fails on any button without a spoken label, on every feature screen. |
| Tested | Table below: the UI test of the main flow and the unit test of the rules. |

## Features

UI = a UI test that runs the feature's main flow; Rules = unit tests of its logic. Scan = covered by the language scan
and the small-phone / TalkBack sweep.

| Feature | UI test (main flow) | Rules | Scan | Found and fixed in this pass | Still open |
|---|---|---|---|---|---|
| Labels and price tags | `NewScreensTest` (opens) | `LabelKindsTest`, `BillLayoutTest` | Yes (new) | | Printing a sheet on paper needs the phone |
| Stock count | `StockCountTest` | `StockCountTest` | Yes (new) | | |
| Price lists and wholesale prices | `NewScreensTest` | `PartyRepositoryTest`, `NewFeaturesTest` | Yes | List rows now match Items and Parties (P4) | |
| Bank statement matching | `UiFlowTest` | `BankRecoViewModelTest`, `BankImportTest` | Cash & Bank only | Import button, buttons and dialogs use the shared styles (P4) | Scan of the matching screen itself needs a bank file in the test |
| Cheques | none | `BankImportTest` | Via Cash & Bank | | UI test of the cheque flow |
| Loans and fixed assets | `LoansAndAssetsTest` | `LoansAndAssetsTest` | Via Cash & Bank | | |
| Repeat bills | `RepeatBillsTest` | `RepeatBillsTest` | Via bill editors | | |
| Catalogue | `CatalogTest` | `CatalogTest` | PDF only | | |
| Production (bill of materials) | `NewScreensTest` (item page) | `ProductionAndOutstandingTest` | Item page | | |
| Transfers between stores | editor in `LanguageScanTest` | `EntryRepositoryTest`, `AppLogicTest` | Yes | | UI test of a full transfer |
| Batches and expiry | `BatchScanTest` | `AppLogicTest`, `FreeQuantityTest` | Item form, expiry report | | |
| Serial numbers / IMEI | `NewScreensTest` | `ItemViewModelsTest` | Item form, report | | |
| Loyalty points | `NewScreensTest` | `NewFeaturesTest` | Bill Settings | | |
| Quotations, orders, challans → bills | `EntryQuickActionsTest`, `UiFlowTest` | `EntryRepositoryTest` | Every editor | Convert buttons use the shared coloured button (P4) | |
| Staff and roles | `UiFlowTest` | `AccountStaffRepositoryTest` | Yes | | |
| Staff phones | `OwnerConfirmScreenTest` | `StaffLinkRulesTest`, `MultiPhoneSyncTest` | Staff screen | | Two-phone trial (known, see STAFF_PHONES.md) |
| Shop sync | `NewScreensTest` | `BigSyncTest`, `HandshakeDeadlineTest` | Yes | | |
| Backups and restore | `BackupSafetyTest` | `BackupPasswordTest`, `OldFormatsTest` (E3) | Settings | | |
| Several businesses | `BusinessesTest` | `BusinessesTest` | Yes (new) | Store rows keep the spoken "Current" label after the row change | |
| Each of the reports | `GoldenReportsTest` (numbers) | `GoldenReportsTest`, `TaxAtSourceTest` | Yes, all (new) | **About 20 report lines stayed English in every language** (P&L "Add:"/"Less:" lines, "Total (after ... discount)", headings with a number in them); now translated in all 7 | |
| CA and Tally export | `NewScreensTest` (opens) | `GstExtrasTest`, `TaxAtSourceTest` | Yes (new) | **Card titles, descriptions, button labels, share titles and the "needs details" list were English in every language**; now translated in all 7. New "Reports for a computer" file (F13). | Tally import checked by a CA |
| e-Way Bill and e-Invoice files | via CA screen | `GstExtrasTest`, `NewFeaturesTest` | Yes (new) | Missing-details messages translated | Upload to the portals needs a GSTIN holder |
| Bill designs and signature | `SignatureTest` | `BillLayoutTest` | Bill Settings | | |
| Custom fields | `CustomFieldsTest` | `CustomFieldsTest` | Yes (new) | | |
| Attendance and salary | `PayrollTest` | `PayrollTest` | Yes (new) | Add-worker button matches every other list (P4) | |
| Activity log and recycle bin | `NewScreensTest` | `AuditRepositoryTest` | Yes | Rows match the other lists; a row whose bill is gone is no longer tappable-looking | |
| Low-stock alerts | none | `HomeViewModelTest`, `ItemViewModelsTest` | Settings row | | UI test of the alert (needs notification permission in the test) |
| Expense categories | editor in `LanguageScanTest` | `AppLogicTest` | Expense editor | | |
| PIN lock and fingerprint | `FingerprintWarningTest` | `BackupSafetyTest` (lock) | Settings rows | | Lock screen in the language scan |

## Found across features (all fixed)

- **Delete store**: the red Delete button looked ready while it was locked until the box was ticked. It now fades
  until then.
- **Five list screens** (ledgers, price lists, categories, activity, recycle bin, stores) used a flat Material row
  while Items, Parties and Entries use the white tile: now one `ListRow` for all.
- **Text boxes** on PIN, password, setup and picker screens had Material's default look instead of the app's: now
  every text box uses the same colours (`DesignRulesTest` checks).
- **Tick boxes** (10 of them: bill options, delete store, categories, copy items, ready list, second unit, old bill, wholesale party, price-list customers): the row and the little box were two separate tap targets, so TalkBack read a bare "checkbox" with no name. Each row is now one named tick box (`Modifier.checkRow`; `DesignRulesTest` keeps it that way).
- **"Add ..." buttons** on list screens had no name for TalkBack while growing in; the empty signature box had none at all. Both now read their words.
- **Copy items** said "Into <store>" in English in every language: now translated.
- **Dialogs**: one import dialog used a filled button where every other dialog uses text buttons; the delete dialog's
  Cancel was a different colour from every other Cancel.

## Still needs a person

Useful (owner and beta shops), a look at every screen in the dark look on the phone, native-speaker review of the
new phrases (P2), and the CA opening the reports file on a laptop (F13 acceptance).
