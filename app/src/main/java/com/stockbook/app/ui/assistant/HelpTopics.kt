// Each answer is one phrase, kept whole on one line like the translation tables, so the translation tests find it.
@file:Suppress("ktlint:standard:max-line-length")

package com.stockbook.app.ui.assistant

import com.stockbook.app.Routes
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.util.t

/**
 * "How do I…?" about the app (docs/ASSISTANT.md): what to tap for each help topic, checked against the screens,
 * in the app's language; the screen it opens; and who may open it. Made by make_help.py from the help map; the
 * questions that find each topic are in core `assistant/help_asks.txt`.
 */
internal object HelpTopics {
    fun answer(topic: String): String? = ANSWERS[topic]?.invoke()

    fun route(topic: String): String? = ROUTES[topic]

    /** Whether this role may open [topic]'s screen (the help itself is for everyone). */
    fun mayOpen(topic: String, access: AccessPolicy): Boolean {
        val route = route(topic) ?: return false
        if (route.startsWith("report/")) return access.canOpenReport(route.substringAfter("report/").substringBefore('?'))
        return WHO[topic]?.invoke(access) ?: false
    }

    val ALL: Set<String> get() = ANSWERS.keys

    private val ANSWERS: Map<String, () -> String> = mapOf(
        "make_sale_bill" to {
            t("Tap “Sale” on Home. Tap “Add items” (or scan a barcode), pick the “Payment type” (Cash, UPI, Card or Credit), then tap “Save”. Choose a party only for credit bills; otherwise it is a “Walk-in sale”.")
        },
        "make_purchase" to {
            t("Tap “Purchase” on Home, pick the supplier (or leave it as a “Cash purchase”), tap “Add items” with quantity and “Purchase price”, then tap “Save”. Stock goes up.")
        },
        "sales_return" to {
            t("Open the sale in “Entries”, tap the three-dot menu, then “Return items”. Or tap “More” on Home and choose “Sales Return” under Stock In.")
        },
        "purchase_return" to {
            t("Open the purchase in “Entries”, tap the three-dot menu, then “Return items”. Or tap “More” on Home and choose “Purchase Return” under Stock Out.")
        },
        "receive_payment" to {
            t("Tap “Payment In” on Home, pick the party, enter the amount, then tap “Save”. Or open the unpaid bill and tap “Receive payment” to settle exactly that bill.")
        },
        "pay_supplier" to {
            t("Tap “More” on Home, then “Payment Out” under Orders & Payments. Pick the supplier and amount, then “Save”. From an unpaid purchase bill you can tap “Pay supplier”.")
        },
        "record_expense" to {
            t("Tap “Expense” on Home, enter the amount, choose or type a “Category” and the account, then tap “Save”.")
        },
        "other_income" to {
            t("Tap “More” on Home, then “Other Income” under Money. Enter the amount and category, then “Save”.")
        },
        "add_item" to {
            t("Tap “Add item” on Home (or on the Items tab). Fill “Item name *”, “Primary unit *”, “Purchase price”, “Sale price” and “Opening stock”, then tap “Save” (or “Save & new” to add another).")
        },
        "edit_item" to {
            t("Open the item in the Items tab. Tap the edit pencil for all fields, or tap the prices (“Tap to change prices”) to change “Sale price” and “Purchase price” quickly. Bills already saved keep their old prices.")
        },
        "delete_item" to {
            t("Open the item, tap edit, then “Delete”. An item that is on any bill cannot be deleted (“This item can't be deleted”); it can be archived instead (see “Archived” filter).")
        },
        "opening_stock" to {
            t("When adding the item, fill “Opening stock” with the quantity you have now. To change it later, open the item and edit it, or use “Stock count” from the Items tab menu.")
        },
        "units_secondary" to {
            t("In the item form set “Primary unit *”, then turn on “Add a second unit”, enter the “Secondary unit” and the “Rate” (for example 1 BOX = 12 PCS).")
        },
        "fix_wrong_unit" to {
            t("Open the item edit form and tap “Main unit wrong? Fix units”. This changes how every saved bill of the item reads, so only the owner or Store Admin can do it.")
        },
        "barcode_scan" to {
            t("Tap “Scan” on Home to open the item with that barcode. On a bill, tap “Scan barcode” to add the item. To give an item a barcode, fill “Barcode / item code” or tap “Scan” in the item form.")
        },
        "scan_asks_quantity" to {
            t("Turn “Ask quantity after each scan” on or off in Settings under “Bills & stock”. On: a scan asks how many. Off: each scan adds one.")
        },
        "low_stock_alert" to {
            t("In the item form fill “Low stock alert qty”. Then turn on “Low stock alerts” in Settings under “Bills & stock” to get a phone notification. The Items tab has a “Low stock” filter and Reports has “Low Stock Items”.")
        },
        "reorder_suggestions" to {
            t("Open Reports and tap “Reorder Suggestions”. It lists what to buy now, based on the last 30 days of sales.")
        },
        "stock_adjust" to {
            t("Tap “More” on Home and choose “Stock In” or “Stock Out” to add or remove quantity. For a full recount use “Stock count” from the three-dot menu on the Items tab.")
        },
        "stock_count" to {
            t("On the Items tab tap the three-dot menu, then “Stock count”. Scan or search each item and enter the “Counted” quantity, then tap “Apply count”. Differences are saved as a Stock In and a Stock Out.")
        },
        "batch_expiry" to {
            t("In the item form turn on “Track batch & expiry” and fill the “Opening stock batch” and “Expiry”. On bills you enter the “Batch no. *” and “Expiry” for purchases and choose a batch when selling. Reports has “Expiry Report”.")
        },
        "serial_imei" to {
            t("In the item form turn on “Track serial no. / IMEI”. On each bill enter the serial numbers for every piece. Reports has “Serial No. / IMEI Stock”.")
        },
        "variants_sizes" to {
            t("In the item form use “Sizes / colours (variants)”, type sizes and colours separated by commas, and one item is made for each combination.")
        },
        "add_party" to {
            t("On the Parties tab tap “Add party”. Choose Customer or Supplier, fill “Party name *” and “Mobile number” (or “Add from contacts”), then tap “Save”.")
        },
        "edit_delete_party" to {
            t("Open the party on the Parties tab and tap “Edit”. Change details and tap “Save”, or tap “Delete” to remove the party.")
        },
        "party_balance" to {
            t("On the Parties tab the top shows “Total to receive” and “Total to pay”. Open a party to see its “Balance” and every entry.")
        },
        "opening_balance_old_dues" to {
            t("When adding the party fill “Opening balance” > “Amount” and pick “To receive” or “To pay”. For a single old bill open the party and tap “Add old unpaid bill”.")
        },
        "whatsapp_reminder" to {
            t("Open the party and tap “WhatsApp reminder” (also “Call” or “SMS”). On an unpaid sale bill tap “Remind”. In Reports > “Overdue Bills” tap “Remind overdue parties”.")
        },
        "party_statement" to {
            t("Open the party and tap “Statement PDF” to share it. Reports > “Party-wise Report” and “Party Balances” show all parties.")
        },
        "credit_limit_days" to {
            t("In the party form under more details fill “Credit days (payment due after bill date)” and “Credit limit (0 = no limit)”. A bill over the limit shows “Credit limit crossed”.")
        },
        "import_parties_items" to {
            t("For items: Items tab > three-dot menu > “Get import template”, fill it, then “Import items from Excel (CSV)”. For parties: Parties tab, tap “Import”.")
        },
        "ready_item_list" to {
            t("On the Items tab tap the three-dot menu, then “Add from ready list” and tick the items you sell. It brings common items with unit, HSN code and GST rate.")
        },
        "print_thermal" to {
            t("First set up the printer in Settings > “Thermal printer” (pick the paired Bluetooth printer and “Paper width” 58 mm or 80 mm, then “Test print”). Then open a bill and tap “Print”.")
        },
        "share_bill_pdf" to {
            t("Open the bill in Entries. Tap “PDF” to open the PDF or “Share” to send it by WhatsApp, Gmail or any app.")
        },
        "bill_settings" to {
            t("Open Settings > Bill Settings. You can change your shop details, bill design, numbering and footer. Tap Bill preview to check the design.")
        },
        "bill_design_colour" to {
            t("Open Settings > “Bill Settings” and use “Bill design” and “Bill colour”. “Bill preview” shows how it will look.")
        },
        "shop_details_logo" to {
            t("Open Settings > “Bill Settings”. Fill “Business name”, phone, “Business address”, GSTIN and the “Logo”, then tap “Save”. Add “Signature / stamp” there too.")
        },
        "bill_footer_terms" to {
            t("In Settings > “Bill Settings” fill “Bill footer / terms”, “Terms & conditions (one per line)”, “UPI ID” and “Bank details (name, account no., IFSC)”, then “Save”.")
        },
        "upi_qr_on_bill" to {
            t("Add your “UPI ID” in Settings > “Bill Settings”, then turn on “UPI QR code on bills” in Settings under “Bills & stock”. On an unpaid bill, tap “Show UPI QR”.")
        },
        "gst_setup" to {
            t("Enter your “GSTIN (optional)” and address and “State” in Settings > “Bill Settings”. Give each item a “GST rate” and “HSN code”. Bills then show GST. The shop address is needed on GST bills.")
        },
        "hsn_code" to {
            t("Fill “HSN code” and “GST rate” in the item form. Turn on “Tax summary on bills” in Bill Settings to print HSN-wise totals. Reports has “HSN Summary”.")
        },
        "gst_inclusive_price" to {
            t("In the item form turn “Sale price includes GST” on or off. When off, prices are entered without GST and GST is added on bills.")
        },
        "composition_scheme" to {
            t("In Settings > “Bill Settings” turn on “Composition scheme” and set the “Composition rate %”. Sales then become a Bill of Supply with no GST.")
        },
        "gst_reports" to {
            t("Open Reports and look under GST: “GST Sales Register (GSTR-1)”, “GST Purchase Register”, “HSN Summary” and “GSTR-3B Summary”. Pick the dates, then share as PDF or Excel (CSV).")
        },
        "tds_tcs" to {
            t("Turn on “TDS / TCS on bills” in Settings under “Bills & stock”. Reports then has “TDS / TCS Register”.")
        },
        "discount_on_bill" to {
            t("On a bill, tap an item line then “Discount and more” for “Disc %” and “Free qty”. The bill totals area also has “Discount” and “Extra charges”.")
        },
        "round_off" to {
            t("Turn on “Round off bill totals” in Settings > “Bill Settings”. The grand total goes to the nearest rupee and shows as “Round Off”.")
        },
        "old_balance_on_bill" to {
            t("Turn on “Show old balance on bills” in Settings > “Bill Settings”. Bills for a party then show what they owed before and the total due after.")
        },
        "edit_bill" to {
            t("Open the bill from the Entries tab and tap the “Edit” pencil at the top, change it, then tap “Save”. Sales and Purchase Operators can edit only bills they made themselves; a Stock Viewer cannot edit.")
        },
        "delete_bill" to {
            t("Open the bill, tap the three-dot menu, then “Delete”. Right after deleting, tap “Undo”. Later, Settings > “Activity log & recycle bin” restores deleted bills.")
        },
        "copy_repeat_bill" to {
            t("Open the bill, tap the three-dot menu, then “Make a copy” for a new bill like it, or “Repeat every week or month” to have it made automatically when the app opens. Repeated sales and purchases start unpaid.")
        },
        "hold_bill" to {
            t("While making a new bill with items, tap “Hold”. It waits in the Entries tab under “Bills on hold” and you can open it again.")
        },
        "quotation_order_challan" to {
            t("Tap “More” on Home and pick “Quotation”, “Proforma Invoice”, “Sales Order”, “Purchase Order” or “Delivery Challan” under Orders & Payments. Later open it and tap “Convert to sale” (or “Convert to purchase”).")
        },
        "find_old_bills" to {
            t("Open the Entries tab and search with “Search no., party, item”. Use “Filter” to show only Sale bills or Purchase bills or a period.")
        },
        "invoice_numbering" to {
            t("In Settings > “Bill Settings” under “Bill numbers”, set “Sale bill prefix (optional)” and optionally “Start again every financial year”. It shows “Next sale bill”. Bills already made keep their numbers.")
        },
        "day_book" to {
            t("Tap the blue “Sales today” card (it says “Day book”) on Home, or open Reports > “Day Book / All Entries”.")
        },
        "sales_reports" to {
            t("Open Settings > “Reports” and pick “Item-wise Sales & Purchase” or “Day Book / All Entries”, then choose the dates. Home shows “Total sales” and “Sales today”.")
        },
        "profit_report" to {
            t("Open Reports and tap “Profit & Loss” for net profit, or “Item-wise Profit” for each item.")
        },
        "stock_value_report" to {
            t("Open Reports > “Stock Summary” for remaining stock and value of every item. On the Items tab the three-dot menu has “Stock Summary PDF”.")
        },
        "how_to_share_report" to {
            t("Open any report in Reports, choose dates, then tap “Share PDF” or “Share Excel (CSV)”.")
        },
        "overdue_expense_cash_reports" to {
            t("Reports has “Overdue Bills” (unpaid sale bills past due date), “Expense Report” and “Cash & Bank Book”. Pick one and the dates.")
        },
        "cash_in_hand" to {
            t("Home shows “Money in”, “Money out” and “Cash in hand” in the blue card. Settings > “Cash & Bank” shows every account.")
        },
        "bank_accounts" to {
            t("Open Settings > “Cash & Bank” and tap “Add account”. Use “Set starting amount” for the balance you began with. To move money, tap “More” on Home and pick “Cash / Bank Transfer”.")
        },
        "bank_statement_match" to {
            t("Open Settings > “Cash & Bank”, open the bank account and tap “Match with bank statement”. Import your PDF, Excel or CSV statement to tick off entries.")
        },
        "backup_overview" to {
            t("Your data is on this phone, so keep a checked copy elsewhere. Use “Google Drive backup”, “Automatic daily backup”, or “Save a backup file now” in Settings under “Data backup”.")
        },
        "google_drive_backup" to {
            t("Open Settings > “Google Drive backup”. Tap “Turn on”, sign in, and first set a backup password. Tap “Back up now” to upload; older copies are under “Older copies”.")
        },
        "auto_backup_folder" to {
            t("In Settings > “Data backup” > “More backup options”, turn on “Automatic daily backup” (once a day when you open the app, shop data only). Tap “Choose backup folder” (e.g. Download/StockBook) so it also saves there.")
        },
        "backup_file_share" to {
            t("Settings > “Save a backup file now” makes a full backup with photos. “Share backup” (under “More backup options”) sends it to WhatsApp, Gmail or Drive.")
        },
        "backup_password" to {
            t("Settings > “Backup password” locks new backups; they restore only with it. For Drive copies, “Recovery code” in “Google Drive backup” opens them if the password is forgotten.")
        },
        "restore_new_phone" to {
            t("On the new phone's setup screen tap “Get my shop back from Google Drive”, sign in with the old phone's Google account, pick the copy and tap “Get my shop back” (the “Backup password” or “Recovery code” may be needed).")
        },
        "restore_from_file" to {
            t("Settings > “Restore from backup” takes a .zip or .json from Drive, Downloads or WhatsApp. “Restore automatic backup” brings back one of the last 7 daily backups on this phone.")
        },
        "app_lock_pin" to {
            t("Open Settings > “App lock (PIN)”, type a “New PIN”, “Confirm PIN” and tap “Save PIN”. The same dialog has “Remove lock”. “Lock app now” asks for the PIN again.")
        },
        "forgot_pin" to {
            t("On the lock screen tap “Forgot PIN?”, type your “Backup password”, then “Next” and set a “New PIN”.")
        },
        "fingerprint_unlock" to {
            t("After setting a PIN, turn on “Unlock with fingerprint” in Settings (shown only if the phone has fingerprint). The owner can then unlock with fingerprint instead of PIN.")
        },
        "staff_roles" to {
            t("Set your own owner PIN first. Then open Settings > “Staff & roles”, tap “Add staff”, fill “Staff name *”, a “4-digit PIN *” and the “Role” (Store Admin, Sales & Purchase Operator, Sales Operator or Stock Viewer), then “Save”.")
        },
        "staff_phone_link" to {
            t("Owner: Settings > “Staff & roles” > “Staff phones”, pick the staff member, confirm and show the QR (valid 5 minutes). On the staff phone (fresh install): Settings > “Sync shop phones” > “Use this as a staff phone” and scan. Both phones need the same Wi-Fi.")
        },
        "remove_staff_phone" to {
            t("In Staff & roles > “Staff phones” tap “Remove” on the phone under “Linked phones”. The shop's data is wiped from it the next time it connects.")
        },
        "staff_attendance_salary" to {
            t("Open Settings > “Attendance & salary” to mark attendance, pay salary and advances. Staff phones never see this; it stays on the owner phone.")
        },
        "sync_two_phones" to {
            t("Open Settings > “Sync shop phones” to use Stock Book on 2 or more phones on the same Wi-Fi. It is not a cloud, so phones must be on the same Wi-Fi.")
        },
        "change_language" to {
            t("Open Settings > “Language” (under Language & printer) and pick English, Hindi, Marathi, Gujarati, Tamil, Telugu, Kannada or Malayalam. Bills and PDFs stay in English.")
        },
        "dark_mode" to {
            t("Open Settings > “Appearance” and choose “Follow phone”, “Light” or “Dark”. It applies to this phone only.")
        },
        "currency" to { t("Open Settings > “Currency” and pick one.") },
        "multiple_stores" to {
            t("Open Settings > “Manage stores / godowns” and “Add new store”. To move stock use “More” on Home > “Transfer to store” (shown only with more than one store). “Copy items from another store” is in the Items tab menu.")
        },
        "multiple_businesses" to {
            t("Open Settings > “Businesses” to add or open another business on this phone. It is not available on a staff phone.")
        },
        "catalogue_share" to {
            t("On the Items tab tap the three-dot menu, then “Share catalogue (PDF)”. For shelf stickers use “Labels & price tags” in the same menu.")
        },
        "price_lists" to {
            t("Turn on “Price lists” under Optional tools if Simple mode is on, then Settings > “Price lists”. Set “Wholesale price” on items and mark the party “Wholesale party” to use it on that party's bills.")
        },
        "simple_mode" to {
            t("Settings > Features > “Simple mode” shows everyday tools first. Under “Optional tools” switch on extras like “Orders and quotes”, “Accounts”, “Staff & roles” or “Price lists”.")
        },
        "accounts_books" to {
            t("Open Settings > “Accounts” for ledgers, trial balance and balance sheet (switch it on under Optional tools if Simple mode is on). Loans and fixed assets are in “Cash & Bank”.")
        },
        "day_end_summary" to {
            t("Open Settings > “Day-end summary on WhatsApp”, enter the number and closing time. It sends today's sales summary.")
        },
        "offline_use" to {
            t("Yes. Your data is on this phone and billing works without internet. Internet is only needed for Google Drive backup, and the same Wi-Fi for phone sync.")
        },
        "data_safety" to {
            t("Your shop data is stored on this phone. Set “App lock (PIN)” and a “Backup password”, and keep a verified backup off the phone with “Google Drive backup”.")
        },
        "get_support" to {
            t("Open Settings > “Send a problem report” to report a problem or ask for a feature on WhatsApp or email.")
        },
        "demo_shop" to {
            t("On the setup screen “Try a demo shop” opens made-up data to explore. Tap “Start my own shop” to delete the demo data and begin empty.")
        },
        "getting_started_setup" to {
            t("The “Set up your shop” screen has 4 steps: add items (ready list, CSV or by hand), business name and address, GSTIN. You can “Skip setup” and change these later in Bill Settings.")
        },
    )

    private val ROUTES: Map<String, String> = mapOf(
        "make_sale_bill" to Routes.entryEdit(type = "SALE"),
        "make_purchase" to Routes.entryEdit(type = "PURCHASE"),
        "sales_return" to Routes.entryEdit(type = "SALES_RETURN"),
        "purchase_return" to Routes.entryEdit(type = "PURCHASE_RETURN"),
        "receive_payment" to Routes.entryEdit(type = "PAYMENT_IN"),
        "pay_supplier" to Routes.entryEdit(type = "PAYMENT_OUT"),
        "record_expense" to Routes.entryEdit(type = "EXPENSE"),
        "other_income" to Routes.entryEdit(type = "INCOME"),
        "add_item" to Routes.itemEdit(),
        "opening_stock" to Routes.itemEdit(),
        "units_secondary" to Routes.itemEdit(),
        "barcode_scan" to Routes.itemEdit(),
        "low_stock_alert" to Routes.report("low"),
        "reorder_suggestions" to Routes.report("reorder"),
        "stock_adjust" to Routes.entryEdit(type = "STOCK_IN"),
        "stock_count" to Routes.STOCK_COUNT,
        "batch_expiry" to Routes.report("expiry"),
        "serial_imei" to Routes.report("serials"),
        "variants_sizes" to Routes.itemEdit(),
        "add_party" to Routes.partyEdit(),
        "opening_balance_old_dues" to Routes.partyEdit(),
        "whatsapp_reminder" to Routes.report("overdue"),
        "party_statement" to Routes.report("partywise"),
        "credit_limit_days" to Routes.partyEdit(),
        "ready_item_list" to Routes.READY_ITEMS,
        "bill_settings" to Routes.BUSINESS,
        "bill_design_colour" to Routes.BUSINESS,
        "shop_details_logo" to Routes.BUSINESS,
        "bill_footer_terms" to Routes.BUSINESS,
        "upi_qr_on_bill" to Routes.BUSINESS,
        "gst_setup" to Routes.BUSINESS,
        "hsn_code" to Routes.report("hsn"),
        "gst_inclusive_price" to Routes.itemEdit(),
        "composition_scheme" to Routes.BUSINESS,
        "gst_reports" to Routes.report("gstr1"),
        "tds_tcs" to Routes.report("tdstcs"),
        "discount_on_bill" to Routes.entryEdit(type = "SALE"),
        "round_off" to Routes.BUSINESS,
        "old_balance_on_bill" to Routes.BUSINESS,
        "delete_bill" to Routes.ACTIVITY,
        "hold_bill" to Routes.entryEdit(type = "SALE"),
        "quotation_order_challan" to Routes.entryEdit(type = "QUOTATION"),
        "invoice_numbering" to Routes.BUSINESS,
        "day_book" to Routes.report("daybook"),
        "sales_reports" to Routes.report("itemwise"),
        "profit_report" to Routes.report("pnl"),
        "stock_value_report" to Routes.report("stock"),
        "how_to_share_report" to Routes.REPORTS,
        "overdue_expense_cash_reports" to Routes.report("overdue"),
        "cash_in_hand" to Routes.CASH_BANK,
        "bank_accounts" to Routes.CASH_BANK,
        "bank_statement_match" to Routes.CASH_BANK,
        "backup_overview" to Routes.CLOUD_BACKUP,
        "google_drive_backup" to Routes.CLOUD_BACKUP,
        "auto_backup_folder" to Routes.CLOUD_BACKUP,
        "backup_file_share" to Routes.CLOUD_BACKUP,
        "backup_password" to Routes.CLOUD_BACKUP,
        // This assistant is in an existing shop: restore through the reviewed backup settings, not setup's shortcut.
        "restore_new_phone" to Routes.CLOUD_BACKUP,
        "restore_from_file" to Routes.CLOUD_BACKUP,
        "staff_roles" to Routes.STAFF,
        "staff_phone_link" to Routes.STAFF,
        "remove_staff_phone" to Routes.STAFF,
        "staff_attendance_salary" to Routes.ATTENDANCE,
        "sync_two_phones" to Routes.SYNC,
        "multiple_stores" to Routes.STORES,
        "multiple_businesses" to Routes.BUSINESSES,
        "catalogue_share" to Routes.LABELS,
        "price_lists" to Routes.PRICE_LISTS,
        "accounts_books" to Routes.ACCOUNTS,
        "data_safety" to Routes.CLOUD_BACKUP,
    )

    private val WHO: Map<String, (AccessPolicy) -> Boolean> = mapOf(
        "make_sale_bill" to { it.canCreate(EntryType.SALE) },
        "make_purchase" to { it.canCreate(EntryType.PURCHASE) },
        "sales_return" to { it.canCreate(EntryType.SALES_RETURN) },
        "purchase_return" to { it.canCreate(EntryType.PURCHASE_RETURN) },
        "receive_payment" to { it.canCreate(EntryType.PAYMENT_IN) },
        "pay_supplier" to { it.canCreate(EntryType.PAYMENT_OUT) },
        "record_expense" to { it.canCreate(EntryType.EXPENSE) },
        "other_income" to { it.canCreate(EntryType.INCOME) },
        "add_item" to { it.canManageItems },
        "opening_stock" to { it.canManageItems },
        "units_secondary" to { it.canManageItems },
        "barcode_scan" to { it.canManageItems },
        "low_stock_alert" to { it.canSeeReports },
        "reorder_suggestions" to { it.canSeeReports },
        "stock_adjust" to { it.canCreate(EntryType.STOCK_IN) },
        "stock_count" to { it.canManageItems },
        "batch_expiry" to { it.canSeeReports },
        "serial_imei" to { it.canSeeReports },
        "variants_sizes" to { it.canManageItems },
        "add_party" to { it.canManageParties },
        "opening_balance_old_dues" to { it.canManageParties },
        "whatsapp_reminder" to { it.canSeeReports },
        "party_statement" to { it.canSeeReports },
        "credit_limit_days" to { it.canManageParties },
        "ready_item_list" to { it.canManageItems },
        "bill_settings" to { it.canSettings },
        "bill_design_colour" to { it.canSettings },
        "shop_details_logo" to { it.canSettings },
        "bill_footer_terms" to { it.canSettings },
        "upi_qr_on_bill" to { it.canSettings },
        "gst_setup" to { it.canSettings },
        "hsn_code" to { it.canSeeReports },
        "gst_inclusive_price" to { it.canManageItems },
        "composition_scheme" to { it.canSettings },
        "gst_reports" to { it.canSeeReports },
        "tds_tcs" to { it.canSeeReports },
        "discount_on_bill" to { it.canCreate(EntryType.SALE) },
        "round_off" to { it.canSettings },
        "old_balance_on_bill" to { it.canSettings },
        "delete_bill" to { it.canSeeReports },
        "hold_bill" to { it.canCreate(EntryType.SALE) },
        "quotation_order_challan" to { it.canCreate(EntryType.QUOTATION) },
        "invoice_numbering" to { it.canSettings },
        "day_book" to { it.canSeeReports },
        "sales_reports" to { it.canSeeReports },
        "profit_report" to { it.canSeeReports },
        "stock_value_report" to { it.canSeeReports },
        "how_to_share_report" to { it.canSeeReports },
        "overdue_expense_cash_reports" to { it.canSeeReports },
        "cash_in_hand" to { it.canSeeMoney },
        "bank_accounts" to { it.canSeeMoney },
        "bank_statement_match" to { it.canSeeMoney },
        "backup_overview" to { it.canSettings },
        "google_drive_backup" to { it.canSettings },
        "auto_backup_folder" to { it.canSettings },
        "backup_file_share" to { it.canSettings },
        "backup_password" to { it.canSettings },
        "restore_new_phone" to { it.canSettings },
        "restore_from_file" to { it.canSettings },
        "staff_roles" to { it.canSettings },
        "staff_phone_link" to { it.canSettings },
        "remove_staff_phone" to { it.canSettings },
        "staff_attendance_salary" to { it.canSettings },
        "sync_two_phones" to { it.canSettings },
        "multiple_stores" to { it.canSettings },
        "multiple_businesses" to { it.canSettings },
        "price_lists" to { it.canSettings },
        "catalogue_share" to { it.canManageItems },
        "accounts_books" to { it.canSeeReports },
        "data_safety" to { it.canSettings },
    )
}
