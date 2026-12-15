package com.stockbook.app.data

/**
 * Stock Book Pro, bought once on Google Play (docs/FREE_PRO.md). One key per row of the plan's Pro table, so a gate
 * in the app always names the row it belongs to. [title] and [what] are English; the app shows them translated.
 *
 * A shop's own records are never behind Pro: backups, restore, exports, the recycle bin and reading or printing any
 * saved bill stay free, and turning Pro off only stops making new Pro things.
 */
enum class ProFeature(val title: String, val what: String) {
    SYNC("Sync shop phones", "Up to 5 phones of this shop share bills and stock on the shop's Wi-Fi"),
    STAFF_PHONES("Linked staff phones", "Staff make bills on their own phones, linked to yours"),
    STAFF("Staff & roles", "Each helper gets their own PIN and only the screens you allow"),
    PAYROLL("Attendance & salary", "Mark attendance, pay salary and advances, share payslips"),
    BUSINESSES("Several businesses", "Keep the books of more than one firm in the app"),
    STORES("Several stores", "A shop and a godown, each with its own stock, and moving stock between them"),
    ORDERS("Orders and delivery challans", "Sales and purchase orders, and delivery challans billed later"),
    BANKING("More bank accounts", "Several bank accounts, cheques, and moving money between cash and bank"),
    BANK_RECO("Bank statement matching", "Import your bank statement and tick off entries automatically"),
    ACCOUNTING("Books of accounts", "Ledgers, trial balance, profit and loss, balance sheet, loans and fixed assets"),
    CA_EXPORT("Send to CA / Tally", "Tally XML, e-invoice and e-way bill JSON, and CMP-08 for your CA"),
    ADV_REPORTS("Advanced reports", "Item-wise sales, profit and loss, stock flow, reorder, expiry and more"),
    BATCHES("Batches and serial numbers", "Batch numbers with expiry dates, and IMEI or serial numbers"),
    PRODUCTION("Production", "Make items from raw materials and keep both stocks right"),
    PRICE_LISTS("Price lists", "Special rates for some customers, wholesale prices and party groups"),
    CUSTOM_FIELDS("Custom fields", "Your own fields for items, parties and bills"),
    LABELS("Barcode labels", "Print barcode label sheets and roll labels for your items"),
    STOCK_COUNT("Stock count", "Count the stock on the shelf and fix the differences in one go"),
    REPEAT_BILLS("Repeat bills", "Bills made again by themselves every week or month"),
    LOYALTY("Loyalty points", "Customers earn points on every bill and use them as a discount"),
    BILL_DESIGNS("All bill designs", "All 9 bill designs in any colour"),
    CATALOGUE("Catalogue sharing", "Share your items with photos and prices as a PDF or picture"),
    ACTIVITY_LOG("Activity log", "See who added, changed or deleted each bill, item and party"),
}

/** Which screens, reports, bills and designs ask for Pro. Pure rules: the app adds whether Pro is on. */
object Pro {
    /** The price on Google Play in India, tax included, and the parts of it. Shown as "₹471 once (₹399 + GST)". */
    const val PRICE = "₹471"
    const val PRICE_BEFORE_GST = "₹399"

    /** Phones a Pro shop can sync on its Wi-Fi, and link as staff phones. */
    const val MAX_SYNCED_PHONES = 5
    const val MAX_STAFF_PHONES = 20

    /** The bill designs every shop has; the other six need [ProFeature.BILL_DESIGNS]. */
    val FREE_DESIGNS: Set<String> = setOf("classic", "modern", "simple")

    /** The Pro feature a whole screen belongs to (its route without arguments), or null when it is free. */
    fun ofRoute(route: String): ProFeature? = ROUTES[route.substringBefore('?').substringBefore('/')]

    /** The Pro feature a report needs, or null for the free reports. */
    fun ofReport(key: String): ProFeature? = if (key in ADVANCED_REPORTS) ProFeature.ADV_REPORTS else null

    /** The Pro feature a new bill of [type] needs, or null when every shop can make it. */
    fun ofEntryType(type: EntryType): ProFeature? = when (type) {
        EntryType.SALES_ORDER, EntryType.PURCHASE_ORDER, EntryType.DELIVERY_CHALLAN -> ProFeature.ORDERS
        EntryType.TRANSFER_OUT, EntryType.TRANSFER_IN -> ProFeature.STORES
        EntryType.CONTRA -> ProFeature.BANKING
        else -> null
    }

    /** A bill design that needs Pro ([FREE_DESIGNS] don't). */
    fun designNeedsPro(design: String): Boolean = design.isNotEmpty() && design !in FREE_DESIGNS

    /** The reports in [ProFeature.ADV_REPORTS]; the other reports are free. */
    val ADVANCED_REPORTS: Set<String> =
        setOf("itemwise", "pnl", "flow", "reorder", "serials", "expiry", "groups", "tdstcs")

    /**
     * Screens that open only with Pro. A screen that is partly free (stores, businesses, cash and bank, the activity
     * screen's recycle bin) is not here: its Pro parts ask for Pro where they are.
     */
    private val ROUTES: Map<String, ProFeature> = mapOf(
        "sync" to ProFeature.SYNC,
        "staffDevices" to ProFeature.STAFF_PHONES,
        "staff" to ProFeature.STAFF,
        "attendance" to ProFeature.PAYROLL,
        "staffPay" to ProFeature.PAYROLL,
        "copyItems" to ProFeature.STORES,
        "bankReco" to ProFeature.BANK_RECO,
        "accounts" to ProFeature.ACCOUNTING,
        "caExport" to ProFeature.CA_EXPORT,
        "priceLists" to ProFeature.PRICE_LISTS,
        "customFields" to ProFeature.CUSTOM_FIELDS,
        "labels" to ProFeature.LABELS,
        "stockCount" to ProFeature.STOCK_COUNT,
    )

    /**
     * Screens that must never ask for Pro: the shop's own records and its safety (docs/FREE_PRO.md, "Never paid").
     * A test fails if any of these ever does.
     */
    val NEVER_PAID_ROUTES: Set<String> = setOf(
        "home", "setup", "itemEdit", "itemDetail", "unitFix", "partyEdit", "partyDetail", "entryEdit", "entryView",
        "stores", "categories", "readyItems", "reports", "business", "cashBank", "businesses", "cloudBackup",
        "cloudRestore", "activity", "staffWorkspace",
    )
}
