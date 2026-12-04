package com.stockbook.app.data

/** Simple mode changes which tools are offered, never what is stored or permitted. */
object ShopFeature {
    const val ORDERS = "orders"
    const val TRANSFERS = "transfers"
    const val BANK_TRANSFERS = "bank_transfers"
    const val ACCOUNTING = "accounting"
    const val PRICE_LISTS = "price_lists"
    const val STAFF = "staff"
    const val CUSTOM_FIELDS = "custom_fields"
    const val STORES = "stores"
}

fun Settings.showsFeature(feature: String): Boolean = !simpleMode || feature in enabledFeatures

fun Settings.showsEntryType(type: EntryType): Boolean = when (type) {
    EntryType.SALES_ORDER, EntryType.PURCHASE_ORDER, EntryType.QUOTATION, EntryType.DELIVERY_CHALLAN ->
        showsFeature(ShopFeature.ORDERS)

    EntryType.TRANSFER_OUT -> showsFeature(ShopFeature.TRANSFERS)

    EntryType.CONTRA -> showsFeature(ShopFeature.BANK_TRANSFERS)

    else -> true
}
