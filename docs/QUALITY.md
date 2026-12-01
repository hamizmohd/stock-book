# Quality pass

Goal: every screen and option is finished, consistent and at least as good as Khatabook, myBillBook and Vyapar —
nothing that looks basic, average or thrown together. Found by walking the app on the Vivo (1 Dec 2026) and scanning
the code. Fixed in small batches, each with the full check and a phone test, like the feature batches.

Status: To do / Doing / Done.

## A. Looks broken or unfinished (quick fixes, do first)

| # | Problem | Fix | Status |
|---|---|---|---|
| 1 | Lock screen: the phone's clock and icons are dark on the dark blue background, hard to read | Light status-bar icons on dark screens | Done |
| 2 | Sale, Purchase and Payment In change colour from screen to screen (Sale is red in the add sheet and on the party page, green on Entries; Purchase is green in one place, orange in another) | One colour per kind of entry, used everywhere (sales and money in green, purchases orange, expenses and returns red) | Done |
| 3 | Capital letters are mixed: "Total To Receive", "Add Item", "Low Stock Items" next to "Needs attention", "Custom fields" (about 50 labels in Title Case, 170 in sentence case) | Sentence case everywhere (names of kinds of bills and printed headings stay as they are); a test keeps it so | Done |
| 4 | Entries says "No transaction added" when there are bills, just not this month | Says why it is empty (nothing matches / nothing in this period / nothing yet) with the one button that helps | Done |
| 5 | A cash sale shows "-" as the party in the item's history | Shows "Cash sale" / "Cash purchase"; one rule for every list | Done |
| 6 | Items and parties show a bare letter; Settings shows the letter in a filled circle | One avatar style: the letter in a light circle of the party's colour (photo when there is one) | Done |
| 7 | Every tab shows the business name in large letters, never the tab's name; Settings then shows the name a second time | Tab title in the header, business name small | Done |
| 8 | Report tables: amounts without ₹, "GROSS PROFIT" in capitals and not bold, the date range cut off | Visible row lines, bold subtotal rows, larger numbers, subtitle on two lines | Done |
| 9 | Saved bill: four icons with no labels at the top, Delete right next to Repeat; an unpaid bill has no "Receive payment" or "Remind" button | Labelled menu, Delete last and red, "₹X still due" with Receive payment / Pay supplier and Remind on WhatsApp | Done |

## B. Works, but looks average next to the competitors

| # | Screen | What is missing | Status |
|---|---|---|---|
| 10 | Reports list | Grouped (Sales & profit, Parties, Stock, Money, GST), own icon per report, the 6-month chart on top | Done |
| 11 | Report screens | Charts on Reports and Home (batch 3); clearer tables | Done |
| 12 | Settings | Grouped: Business, Money & staff, Reports & records, Phones, Bills & stock, Security, Language & printer, Data backup, Help | Done |
| 13 | Party page | (Call, WhatsApp and SMS were already there when the party has a phone.) Rows now lead with the bill, not the party's own name | Done |
| 14 | Item page | (The photo was already there.) Tap the price card to change prices | Done |
| 15 | Messages | All messages use the app's own bar; deleting a bill offers Undo | Done |
| 16 | Dialogs | One corner size and colour for every dialog (set in the theme) | Done |

## C. Expected by users today

| # | What | Status |
|---|---|---|
| 17 | Dark mode: Settings > Appearance (Follow phone, Light, Dark); every colour has a dark value with the same contrast | Done |

## D. Builder's view (from the polish list)

Split the biggest files (bill form 889 lines, ShopData 918, Pdf 982), pay down the detekt baseline, README with real
screenshots, translations checked by native speakers. These come last, as agreed earlier.

## Not yet checked

Bill PDF and thermal print look, Cash & Bank, staff and sync screens, Hindi and other languages on screen, a small
phone and large font sizes. These are checked in the batch that touches them.
