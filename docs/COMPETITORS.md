# Competitor apps

Other stock and billing apps, checked one by one from their APK (permissions, built-in help, changelog, on-screen
text, libraries; not installed on our phones). Each section says what the app is and where it is better or worse
than Stock Book. Their good ideas go into the **backlog** below; we build them our own way (never their code, text
or designs). Goal: Stock Book is the best app of its kind for Indian shops.

Apps checked: StoDo Simple, Khatabook, myBillBook, Vyapar (30 Nov 2026).

## Backlog

Ranked by value for an Indian shop, then by how many apps have it. Status: To do / Building / Done.

| # | Feature | Why it matters | Seen in | Status |
|---|---|---|---|---|
| 1 | Faster billing: the party's last price and the last sale prices while adding an item, profit shown while billing, make a copy of a bill | Saves time and mistakes on every bill | Vyapar, StoDo | Done (30 Nov) |
| 2 | Stock-taking: count the shelf (by scanning or typing), see the differences, then set stock to the count in one step | Monthly or yearly stock checks; today only Stock In/Out adjustments | StoDo, Vyapar, BillBook | Done (30 Nov) |
| 3 | Custom fields for items, parties and bills (size, colour, brand, drug licence no., PO no.), shown on bills, in search and in Excel | Garments, pharmacy, hardware need more than name and unit | StoDo, BillBook, Vyapar | Done (30 Nov) |
| 4 | Free quantity on bill lines (scheme items: stock goes out, no charge) | Common with distributors' schemes | Vyapar | Done (30 Nov) |
| 5 | GST extras: party shipping address, proforma invoice, reverse charge on purchases, TCS / TDS | Complete GST bills for bigger traders | Vyapar, BillBook | Done (1 Dec) except TCS / TDS (TCS on goods ended Apr 2025; TDS only above ₹10 crore turnover) |
| 6 | Staff attendance and salary: mark present / absent / half day, advances, monthly salary with a payslip, paid as an expense | Every shop with staff does this on paper | Khatabook, BillBook | Done (1 Dec) |
| 7 | Repeat bills automatically (weekly / monthly), e.g. rent, AMC, regular customers | Saves typing the same bill | BillBook | Done (1 Dec) |
| 8 | Several businesses in one app, each with its own data, switched from the top | Owners with two shops or firms | Khatabook, BillBook, Vyapar | Done (1 Dec) |
| 9 | Share a catalogue (items with photos and prices) as a PDF or image on WhatsApp | Sell to regular customers without a website | Khatabook, BillBook, Vyapar | Done (1 Dec) |
| 10 | Attach photos or files to bills and expenses (supplier invoice, receipt) | Proof for the accountant | StoDo, Khatabook | Done (1 Dec): photos |
| 11 | More label kinds: roll labels for label printers, other sticker sheets, price tags, shop name and MRP options, printing on the Bluetooth printer (A4 barcode sheets exist) | Shops use different sticker paper | StoDo, BillBook, Vyapar | Done (1 Dec) |
| 12 | Party groups (e.g. retailers, wholesalers, area) with group-wise reports | Follow-up and pricing by group | Vyapar | Done (1 Dec) |
| 13 | Loans and fixed assets accounts in Cash & Bank | Complete balance sheet | Vyapar | Done (1 Dec) |
| 14 | Charts in reports and on the home screen (sales, profit, collections by month) | Quick picture of the business | StoDo, Vyapar | Done (1 Dec) |
| 15 | Batch scan (keep scanning; each scan adds 1 or asks the quantity) | Fast receiving with a scanner | StoDo | Done (1 Dec) |

**Not copied on purpose:** loans and credit-score offers, uploading contacts or SMS to servers, phone-number / OTP
accounts, subscriptions and paywalls, ads and tracking SDKs. Needs the internet (maybe later, optional): GSTIN
look-up that fills in party details, reading a supplier's bill from a photo (OCR), online payment links.

## Stock Book already has (often missing elsewhere)

GST bills (HSN, tax summary, composition, cess, e-Way Bill and e-Invoice files, GSTR / Tally export for the CA),
UPI QR on bills, loyalty points, quotations, sales and purchase orders, delivery challans, returns, transfers
between stores, batches and expiry, IMEI / serials, bill of materials (production), cash and bank accounts with
cheques and bank statement matching, barcode labels (A4 sheets), due dates, credit limits, overdue lists, WhatsApp payment reminders, party
statements, price lists per customer, wholesale prices, Bluetooth thermal printing, bill themes and signature, staff
with own PIN and role, staff on their own phones, several phones syncing over the shop Wi-Fi, encrypted data and
backups, 8 languages (English and 7 Indian), works fully offline with no account and sends nothing anywhere.

## StoDo Simple 2.1.54 (`com.stockmanagment.next.app`)

A simple worldwide stock app (about 40 languages), free with limits and a Premium subscription (7-day trial,
monthly or one-time lifetime). Free: 2 stores, 10 customers and 10 suppliers, no prices. Premium: prices, payments
and debts, detailed reports, unlimited stores and parties, custom item fields, automatic Google cloud backup.

- **Has:** incoming / outgoing / stock-taking / transfer documents, returns, orders, barcode scanning with batch
  mode, Excel / CSV import and export, PDF print templates (invoices, catalogues, labels, price tags, QR codes),
  Wi-Fi printing, custom fields, expiry alerts, reorder report, expenses with attachments, price lists, partial
  payments, reports with charts, PIN and fingerprint lock.
- **Lacks:** GST, UPI, staff, multi-phone sync, cash and bank, Indian languages, free prices and balances.
- **Privacy:** Firebase analytics and crash reports, advertising ID, Google account for cloud backup, reads contacts.

## Khatabook 9.7.4 (`com.vaibhavkalpe.android.khatabook`)

India's best-known credit ledger ("udhaar khata"), grown into billing and inventory; earns from loans, payment
collection and paid plans.

- **Has:** customer / supplier ledgers with due dates and collection dates, SMS and WhatsApp reminders (also sent
  automatically from the SIM), UPI collection QR and payment links (money through their gateway), collection
  targets, cashbook, GST and non-GST bills, inventory with stock in / out, staff attendance and salary ("Pagarkhata"),
  members (staff, family, partners) with permissions, several business "books", PDF bills attached to entries,
  free business card, app lock with PIN or fingerprint, backup to a file.
- **Lacks:** full GST compliance (e-Way Bill, GSTR depth), batches / IMEI, delivery challans, bill of materials,
  multi-store stock, bank matching, works offline only partly (account and phone number required).
- **Privacy:** reads phone state, SMS (read, receive and send), contacts (uploaded to their servers), location,
  microphone; Firebase, CleverTap, Segment, Facebook, Truecaller, ad services; loans and credit-score offers.

## myBillBook 8.18.2 (`com.valorem.flobooks`)

GST billing and inventory with a desktop / web app, paid plans.

- **Has:** GST invoices, e-Invoice and e-Way Bill generated directly (with GSP login), GSTIN look-up that fills party
  and business details, automated (repeating) invoices, godowns with transfers, batches with expiry, serial numbers,
  party-wise prices, wholesale prices, loyalty points, custom fields on items, parties and invoices, invoice themes,
  Bluetooth thermal printing, scanning a supplier's bill or an e-Invoice into a purchase, online store, catalogue,
  item database of 1 lakh+ items, users with roles and staff-wise day book, staff attendance and payroll with
  payslips, several businesses, monthly reports sent to the CA, desktop app.
- **Lacks:** works offline only partly (account required), bank statement matching, multi-phone Wi-Fi sync without
  internet.
- **Privacy:** contacts (read and write), location, microphone; Firebase, Firestore, CleverTap, Mixpanel, Amplitude,
  Segment, Facebook, Truecaller, ad services.

## Vyapar 32.2.0 (`in.android.vyapar`)

The most complete Indian GST billing and accounting app (Flutter), paid plans, desktop app with sync.

- **Has:** everything in GST billing (item-wise or bill-wise tax and discount, inclusive / exclusive tax, cess, MRP-
  based tax, reverse charge, TCS / TDS, place of supply, e-Way Bill no., e-Invoice, GSTR reports), estimates,
  proforma invoices, sale / purchase orders, delivery challans with goods return, free quantity, wholesale and
  party-wise prices, last 5 sale prices while billing, profit shown while billing, item units with conversion,
  batches, expiry and mfg. dates, serial numbers, manufacturing (bill of materials), stock transfer between godowns,
  party groups, shipping addresses, additional charges, extra fields on bills and parties, due dates and payment
  terms with ageing, payment links to invoices, cheques, loans, fixed assets, other income, several firms, user
  roles with sync, invoice themes and print settings (copies, amount in words, repeat header, paper size), thermal
  printing in local languages, signature, passcode for deleting bills, automatic Google Drive backups, online store,
  loyalty points.
- **Lacks:** sync between devices and user roles go through their servers and need an account; bank statement
  matching.
- **Privacy:** contacts (read and write), accounts, location, phone state, microphone, draw over other apps;
  Firebase, Firestore, CleverTap, Mixpanel, Amplitude, Segment, Facebook, Truecaller, ad services.
