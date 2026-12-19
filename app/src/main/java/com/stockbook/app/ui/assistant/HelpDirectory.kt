package com.stockbook.app.ui.assistant

import com.stockbook.app.data.assistant.AssistantIntent
import com.stockbook.app.data.assistant.Understood
import com.stockbook.app.util.t

enum class HelpSection {
    INDEX,
    BILLS,
    BILL_SETTINGS,
    ITEMS,
    STOCK,
    PARTIES,
    CASH_BANK,
    GST_DETAILS,
    REPORTS,
    DATA_BACKUP,
    STAFF_ROLES,
    SETTINGS,
}

/** Keep only the section id in history. Render labels in the current app language. */
internal object HelpDirectory {
    private val unknown = Understood(AssistantIntent.UNKNOWN)

    fun link(label: String, section: HelpSection = HelpSection.INDEX) = Choice(label, unknown, section = section)

    private fun article(label: String, topic: String) = Choice(label, unknown, topic)

    fun reply(section: HelpSection): Reply {
        val back = if (section == HelpSection.INDEX) emptyList() else listOf(link(t("Back")))
        return Reply(
            t("Choose a feature to see how it works. You can also type its name."),
            choices = choices(section) + back,
            canRetry = false,
        )
    }

    fun choices(section: HelpSection): List<Choice> = when (section) {
        HelpSection.INDEX -> index()
        HelpSection.BILLS -> bills()
        HelpSection.BILL_SETTINGS -> billSettings()
        HelpSection.ITEMS -> items()
        HelpSection.STOCK -> stock()
        HelpSection.PARTIES -> parties()
        HelpSection.CASH_BANK -> cashBank()
        HelpSection.GST_DETAILS -> gstDetails()
        HelpSection.REPORTS -> reports()
        HelpSection.DATA_BACKUP -> dataBackup()
        HelpSection.STAFF_ROLES -> staffRoles()
        HelpSection.SETTINGS -> settings()
    }

    private fun index() = listOf(
        link(t("Bills"), HelpSection.BILLS),
        link(t("Bill Settings"), HelpSection.BILL_SETTINGS),
        link(t("Items"), HelpSection.ITEMS),
        link(t("Stock"), HelpSection.STOCK),
        link(t("Parties"), HelpSection.PARTIES),
        link(t("Cash & Bank"), HelpSection.CASH_BANK),
        link(t("GST details"), HelpSection.GST_DETAILS),
        link(t("Reports"), HelpSection.REPORTS),
        link(t("Data backup"), HelpSection.DATA_BACKUP),
        link(t("Staff & roles"), HelpSection.STAFF_ROLES),
        link(t("Settings"), HelpSection.SETTINGS),
    )

    private fun bills() = listOf(
        article(t("Sale"), "make_sale_bill"),
        article(t("Purchase"), "make_purchase"),
        article(t("Sales Return"), "sales_return"),
        article(t("Purchase Return"), "purchase_return"),
        article(t("Edit"), "edit_bill"),
        article(t("Delete"), "delete_bill"),
        article(t("Repeat"), "copy_repeat_bill"),
        article(t("Hold"), "hold_bill"),
        article(t("Quotation"), "quotation_order_challan"),
        article(t("Day book / all entries"), "find_old_bills"),
    )

    private fun billSettings() = listOf(
        article(t("Bill Settings"), "bill_settings"),
        article(t("Bill numbers"), "invoice_numbering"),
        article(t("Bill colour"), "bill_design_colour"),
        article(t("Business information"), "shop_details_logo"),
        article(t("Bill footer / terms"), "bill_footer_terms"),
        article(t("UPI QR code"), "upi_qr_on_bill"),
        article(t("Show old balance on bills"), "old_balance_on_bill"),
        article(t("Discount"), "discount_on_bill"),
        article(t("Round Off"), "round_off"),
        article(t("Print"), "print_thermal"),
        article(t("Share PDF"), "share_bill_pdf"),
    )

    private fun items() = listOf(
        article(t("Add item"), "add_item"),
        article(t("Edit item"), "edit_item"),
        article(t("Archive item"), "delete_item"),
        article(t("Secondary unit"), "units_secondary"),
        article(t("Main unit"), "fix_wrong_unit"),
        article(t("Scan barcode"), "barcode_scan"),
        article(t("Quantity"), "scan_asks_quantity"),
        article(t("Sizes / colours (variants)"), "variants_sizes"),
        article(t("Ready item list"), "ready_item_list"),
        article(t("Price lists"), "price_lists"),
        article(t("Share catalogue"), "catalogue_share"),
    )

    private fun stock() = listOf(
        article(t("Opening stock"), "opening_stock"),
        article(t("Low stock alerts"), "low_stock_alert"),
        article(t("What should I reorder?"), "reorder_suggestions"),
        article(t("Stock adjustment"), "stock_adjust"),
        article(t("Stock count"), "stock_count"),
        article(t("Batches"), "batch_expiry"),
        article(t("Serial No. / IMEI"), "serial_imei"),
        article(t("Stock value"), "stock_value_report"),
    )

    private fun parties() = listOf(
        article(t("Add party"), "add_party"),
        article(t("Edit party"), "edit_delete_party"),
        article(t("Party balances"), "party_balance"),
        article(t("Opening balance"), "opening_balance_old_dues"),
        article(t("WhatsApp reminder"), "whatsapp_reminder"),
        article(t("Statement PDF"), "party_statement"),
        article(t("Credit limit (0 = no limit)"), "credit_limit_days"),
        article(t("Import"), "import_parties_items"),
    )

    private fun cashBank() = listOf(
        article(t("Payment In"), "receive_payment"),
        article(t("Payment Out"), "pay_supplier"),
        article(t("Expense"), "record_expense"),
        article(t("Other income"), "other_income"),
        article(t("Cash in Hand"), "cash_in_hand"),
        article(t("Bank account"), "bank_accounts"),
        article(t("Bank reconciliation"), "bank_statement_match"),
        article(t("Cash & bank book"), "accounts_books"),
    )

    private fun gstDetails() = listOf(
        article(t("GSTIN"), "gst_setup"),
        article(t("HSN code"), "hsn_code"),
        article(t("Price incl. GST"), "gst_inclusive_price"),
        article(t("Composition scheme"), "composition_scheme"),
        article(t("GSTR-3B Summary"), "gst_reports"),
        article(t("TDS / TCS on bills"), "tds_tcs"),
    )

    private fun reports() = listOf(
        article(t("Day book"), "day_book"),
        article(t("Sales"), "sales_reports"),
        article(t("Profit & loss"), "profit_report"),
        article(t("Share"), "how_to_share_report"),
        article(t("Overdue bills"), "overdue_expense_cash_reports"),
        article(t("Day-end summary on WhatsApp"), "day_end_summary"),
    )

    private fun dataBackup() = listOf(
        article(t("Data backup"), "backup_overview"),
        article(t("Google Drive backup"), "google_drive_backup"),
        article(t("Automatic daily backup"), "auto_backup_folder"),
        article(t("Share backup"), "backup_file_share"),
        article(t("Backup password"), "backup_password"),
        article(t("On another phone"), "restore_new_phone"),
        article(t("Restore from backup"), "restore_from_file"),
        article(t("Keep your shop safe"), "data_safety"),
    )

    private fun staffRoles() = listOf(
        article(t("App lock (PIN)"), "app_lock_pin"),
        article(t("Forgot PIN?"), "forgot_pin"),
        article(t("Fingerprint"), "fingerprint_unlock"),
        article(t("Staff & roles"), "staff_roles"),
        article(t("Link this phone"), "staff_phone_link"),
        article(t("Remove this phone?"), "remove_staff_phone"),
        article(t("Salary"), "staff_attendance_salary"),
        article(t("Linked phones"), "sync_two_phones"),
    )

    private fun settings() = listOf(
        article(t("Language"), "change_language"),
        article(t("Dark"), "dark_mode"),
        article(t("Currency"), "currency"),
        article(t("Manage stores"), "multiple_stores"),
        article(t("Businesses"), "multiple_businesses"),
        article(t("Simple mode"), "simple_mode"),
        article(t("Offline"), "offline_use"),
        article(t("Send a problem report"), "get_support"),
        article(t("Demo shop"), "demo_shop"),
        article(t("Get started"), "getting_started_setup"),
    )
}
