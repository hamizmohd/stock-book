package com.stockbook.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

fun newId(): String = UUID.randomUUID().toString()

enum class PriceKind { SALE, PURCHASE }

/**
 * Every stock / money movement is an Entry of one of these types.
 * stockSign: +1 adds stock, -1 removes stock, 0 no stock effect.
 * partySign: +1 increases what the party owes you, -1 increases what you owe them.
 */
enum class EntryType(
    /** English name; [label] is the name in the app's language. */
    val en: String,
    val prefix: String,
    val stockSign: Int,
    val partySign: Int,
    val priceKind: PriceKind,
    val isPayment: Boolean = false,
    /** Money-only entries (payments, expenses, income, contra) have no item lines. */
    val noItems: Boolean = isPayment,
) {
    SALE("Sale", "S-", -1, 1, PriceKind.SALE),
    PURCHASE("Purchase", "P-", 1, -1, PriceKind.PURCHASE),
    SALES_RETURN("Sales Return", "SR-", 1, -1, PriceKind.SALE),
    PURCHASE_RETURN("Purchase Return", "PR-", -1, 1, PriceKind.PURCHASE),
    STOCK_IN("Stock In", "IN-", 1, 0, PriceKind.PURCHASE),
    STOCK_OUT("Stock Out", "OUT-", -1, 0, PriceKind.PURCHASE),
    TRANSFER_OUT("Store Out", "TO-", -1, 0, PriceKind.PURCHASE),
    TRANSFER_IN("Store In", "TI-", 1, 0, PriceKind.PURCHASE),
    SALES_ORDER("Sales Order", "SO-", 0, 0, PriceKind.SALE),
    PURCHASE_ORDER("Purchase Order", "PO-", 0, 0, PriceKind.PURCHASE),
    QUOTATION("Quotation", "QT-", 0, 0, PriceKind.SALE),

    /** Goods sent before billing: stock goes out now, the bill comes later. */
    DELIVERY_CHALLAN("Delivery Challan", "DC-", -1, 0, PriceKind.SALE),

    /** A challan that has been converted to a sale bill (its stock now counts on the sale). */
    CHALLAN_BILLED("Delivery Challan (Billed)", "DC-", 0, 0, PriceKind.SALE),
    PAYMENT_IN("Payment In", "RV-", 0, 1, PriceKind.SALE, isPayment = true),
    PAYMENT_OUT("Payment Out", "PV-", 0, -1, PriceKind.PURCHASE, isPayment = true),
    EXPENSE("Expense", "EXP-", 0, 0, PriceKind.PURCHASE, noItems = true),
    INCOME("Other Income", "INC-", 0, 0, PriceKind.SALE, noItems = true),
    CONTRA("Cash / Bank Transfer", "CT-", 0, 0, PriceKind.PURCHASE, noItems = true),
    OLD_RECEIVABLE("Old Unpaid Sale", "OBR-", 0, 1, PriceKind.SALE),
    OLD_PAYABLE("Old Unpaid Purchase", "OBP-", 0, -1, PriceKind.PURCHASE),
    ;

    val label: String get() = Messages.current.translate(en)
    val usesParty: Boolean get() = partySign != 0 || isOrder || this == CHALLAN_BILLED
    val tracksPayment: Boolean get() = partySign != 0 && !isPayment

    /** +1 money comes into the selected account, -1 money goes out. CONTRA is handled separately. */
    val cashSign: Int get() = when (this) {
        SALE, PURCHASE_RETURN, PAYMENT_IN, INCOME -> 1
        PURCHASE, SALES_RETURN, PAYMENT_OUT, EXPENSE -> -1
        else -> 0
    }
    val usesCategory: Boolean get() = this == EXPENSE || this == INCOME
    val isTransfer: Boolean get() = this == TRANSFER_IN || this == TRANSFER_OUT
    val isOldDue: Boolean get() = this == OLD_RECEIVABLE || this == OLD_PAYABLE

    /** Documents that can be converted into a sale / purchase bill. */
    val isOrder: Boolean get() = this == SALES_ORDER || this == PURCHASE_ORDER || this == QUOTATION ||
        this == DELIVERY_CHALLAN
}

enum class PartyType(val en: String) {
    CUSTOMER("Customer"),
    SUPPLIER("Supplier"),
    ;

    val label: String get() = Messages.current.translate(en)
}

val PAYMENT_MODES = listOf("Cash", "UPI", "Bank", "Cheque", "Card")
val DEFAULT_UNITS =
    listOf(
        "PCS", "NOS", "BOX", "KG", "GM", "LTR", "ML", "MTR", "FT", "DOZ", "PKT", "BAG", "SET", "PAIR", "ROLL", "BTL",
        "CTN", "TON",
    )

/**
 * The GST rates offered when making an item: GST 2.0 (from 22 September 2025) dropped 12% and 28% and added 40% for
 * aerated drinks, tobacco and luxury goods. 0.25% (rough diamonds) and 3% (gold, silver) stay. An item saved earlier
 * at another rate keeps it; the item form still shows that rate.
 */
val GST_RATES = listOf(0.0, 0.25, 3.0, 5.0, 18.0, 40.0)
val EXPENSE_CATEGORIES = listOf(
    "Rent", "Salary", "Electricity", "Transport", "Loading / Labour", "Telephone & Internet", "Shop Maintenance",
    "Packing Material", "Tea & Food", "Bank Charges", "Petrol", "Repairs", "Advertising", "Other",
)
val INCOME_CATEGORIES = listOf("Commission", "Interest", "Rent Received", "Scrap Sale", "Other")
val INDIAN_STATES = listOf(
    "Andaman and Nicobar Islands", "Andhra Pradesh", "Arunachal Pradesh", "Assam", "Bihar", "Chandigarh",
    "Chhattisgarh",
    "Dadra and Nagar Haveli and Daman and Diu", "Delhi", "Goa", "Gujarat", "Haryana", "Himachal Pradesh",
    "Jammu and Kashmir",
    "Jharkhand", "Karnataka", "Kerala", "Ladakh", "Lakshadweep", "Madhya Pradesh", "Maharashtra", "Manipur",
    "Meghalaya",
    "Mizoram", "Nagaland", "Odisha", "Puducherry", "Punjab", "Rajasthan", "Sikkim", "Tamil Nadu", "Telangana",
    "Tripura",
    "Uttar Pradesh", "Uttarakhand", "West Bengal",
)

const val CASH_ACCOUNT = "cash"
const val BANK_ACCOUNT = "bank"

/**
 * Where money is kept or owed. Cash and bank accounts hold the shop's money (bills are paid into and out of them);
 * a loan is money the shop owes (its balance is below zero while there is something to repay); a fixed asset is
 * something the shop owns and uses (furniture, a fridge, a computer, a vehicle), worth its balance. Loans and fixed
 * assets move only by transfers (taking or repaying a loan, buying an asset) and depreciation (backlog 13).
 */
enum class AccountType(val label: String) {
    CASH("Cash"),
    BANK("Bank"),
    LOAN("Loan"),
    ASSET("Fixed asset"),
    ;

    /** Holds the shop's money: bills, payments and expenses can be paid into and out of it. */
    val isMoney: Boolean get() = this == CASH || this == BANK
}

data class Account(
    val id: String = newId(),
    val name: String = "",
    val type: AccountType = AccountType.BANK,
    val openingBalance: Paise = Paise.ZERO,
    val details: String = "",
    /** Remembered statement column names, as JSON (date, desc, ref, debit, credit, amount, drcr, balance, dateFormat). */
    val stmtMap: String = "",
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("type", type.name)
        .put("openingBalance", openingBalance.rupees()).put("details", details).put("stmtMap", stmtMap)

    companion object {
        fun from(o: JSONObject) = Account(
            o.getString("id"),
            o.optString("name"),
            runCatching { AccountType.valueOf(o.optString("type")) }.getOrDefault(AccountType.BANK),
            Paise.of(o.optDouble("openingBalance", 0.0)),
            o.optString("details"),
            o.optString("stmtMap"),
        )
    }
}

/**
 * One line of an imported bank statement. amount > 0 is money into the account (credit),
 * amount < 0 is money out (debit). Linked to a book entry once reconciled.
 */
data class BankLine(
    val id: String = newId(),
    val accountId: String = "",
    val date: Long = 0,
    val desc: String = "",
    val ref: String = "",
    val amount: Paise = Paise.ZERO,
    /** Running balance printed on the statement, if the statement has one. */
    val balance: Paise? = null,
    val entryId: String? = null,
    val ignored: Boolean = false,
    /** Matched automatically (true) or by the user (false). */
    val auto: Boolean = false,
    val importedAt: Long = System.currentTimeMillis(),
) {
    val matched: Boolean get() = entryId != null

    /** Same transaction imported twice (overlapping statements) has the same key. */
    val dupKey: String get() = "$accountId|$date|${"%.2f".format(
        Locale.US,
        amount.rupees(),
    )}|${desc.trim().lowercase()}|${ref.trim()}"

    fun toJson(): JSONObject =
        JSONObject().put("id", id).put("accountId", accountId).put("date", date).put("desc", desc)
            .put("ref", ref).put("amount", amount.rupees()).put("balance", balance?.rupees() ?: JSONObject.NULL).put(
                "entryId",
                entryId ?: "",
            )
            .put("ignored", ignored).put("auto", auto).put("importedAt", importedAt)

    companion object {
        fun from(o: JSONObject) = BankLine(
            o.getString("id"), o.optString("accountId"), o.optLong("date"), o.optString("desc"), o.optString("ref"),
            Paise.of(o.optDouble("amount", 0.0)), if (o.isNull("balance")) null else Paise.of(o.optDouble("balance")),
            o.optString("entryId").ifBlank {
                null
            },
            o.optBoolean("ignored"), o.optBoolean("auto"), o.optLong("importedAt"),
        )
    }
}

/** Roles for staff sharing this phone. OWNER is whoever unlocks with the main PIN. */
enum class Role(val en: String, val enDescription: String) {
    OWNER("Owner", "Full access"),
    ADMIN("Store Admin", "Everything except settings, staff and backup"),
    SALES_PURCHASE(
        "Sales & Purchase Operator",
        "Sales, purchases, returns, payments, items & parties. No reports or delete",
    ),
    SALES("Sales Operator", "Sales, sales returns, quotations and payment in only. No purchase prices"),
    VIEWER("Stock Viewer", "Can only view stock and items"),
    ;

    val label: String get() = Messages.current.translate(en)
    val description: String get() = Messages.current.translate(enDescription)
}

data class Staff(
    val id: String = newId(),
    val name: String = "",
    val pin: String = "",
    val role: Role = Role.SALES,
    /** Salary: a month's pay, or a day's pay when [dailyWage]; 0 = none set. */
    val salary: Double = 0.0,
    val dailyWage: Boolean = false,
    /** The day they joined (yyyyMMdd): no pay is worked out before it. 0 = not known (every month counts). */
    val joinedOn: Int = 0,
    /**
     * The day the owner started keeping this person's pay in the app (yyyyMMdd): set when a salary is first saved.
     * Months before it are not counted as owed, however long ago they joined. 0 = saved before this was kept.
     */
    val payFrom: Int = 0,
    /**
     * What they were paid before the salary last changed, oldest first: each rate up to the end of its month
     * ([PayRate.until]). Earlier months are worked out at what was agreed then, so a raise doesn't make months already
     * paid look short. Empty: [salary] has always applied.
     */
    val earlierPay: List<PayRate> = emptyList(),
) {
    /** The pay agreed for month [yearMonth] (yyyyMM): an earlier rate that covers it, otherwise [salary]. */
    fun payIn(yearMonth: Int): PayRate =
        earlierPay.firstOrNull { yearMonth <= it.until } ?: PayRate(Int.MAX_VALUE, salary, dailyWage)

    /**
     * Uses the app (has a PIN to log in with). A worker added in Attendance & salary has no PIN: they are paid and
     * marked, but never log in, never turn on the app lock and can't be linked to a phone.
     */
    val usesApp: Boolean get() = pin.isNotEmpty()

    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("pin", pin).put("role", role.name)
        .apply {
            if (salary != 0.0) put("salary", salary)
            if (dailyWage) put("dailyWage", true)
            if (joinedOn != 0) put("joinedOn", joinedOn)
            if (payFrom != 0) put("payFrom", payFrom)
            if (earlierPay.isNotEmpty()) put("earlierPay", JSONArray(earlierPay.map { it.toJson() }))
        }

    companion object {
        fun from(o: JSONObject) = Staff(
            o.getString("id"),
            o.optString("name"),
            o.optString("pin"),
            runCatching { Role.valueOf(o.optString("role")) }.getOrDefault(Role.SALES),
            o.optDouble("salary", 0.0),
            o.optBoolean("dailyWage", false),
            o.optInt("joinedOn", 0),
            o.optInt("payFrom", 0),
            o.optJSONArray("earlierPay")?.let { a -> List(a.length()) { PayRate.from(a.getJSONObject(it)) } }
                .orEmpty().sortedBy { it.until },
        )
    }
}

/** A salary that applied up to and including month [until] (yyyyMM), kept when it changed ([Staff.earlierPay]). */
data class PayRate(val until: Int, val salary: Double, val dailyWage: Boolean = false) {
    fun toJson(): JSONObject = JSONObject().put("until", until).put("salary", salary)
        .apply { if (dailyWage) put("dailyWage", true) }

    companion object {
        fun from(o: JSONObject) = PayRate(o.optInt("until"), o.optDouble("salary", 0.0), o.optBoolean("dailyWage"))
    }
}

/** How a staff member was on a day: present, half a day, absent, or on paid leave. */
enum class Presence(val code: String) { PRESENT("P"), HALF("H"), ABSENT("A"), LEAVE("L") }

/**
 * A staff member's attendance on one [day] (yyyyMMdd). One record per person per day ([id]), so marking the day
 * again replaces it, also when two phones mark it.
 */
data class Attendance(val staffId: String, val day: Int, val presence: Presence) {
    val id: String get() = "$staffId-$day"

    fun toJson(): JSONObject =
        JSONObject().put("id", id).put("staffId", staffId).put("day", day).put("p", presence.code)

    companion object {
        fun from(o: JSONObject) = Attendance(
            o.optString("staffId"),
            o.optInt("day"),
            Presence.entries.firstOrNull { it.code == o.optString("p") } ?: Presence.PRESENT,
        )
    }
}

data class Store(val id: String = newId(), val name: String = "", val address: String = "") {
    fun toJson() = JSONObject().put("id", id).put("name", name).put("address", address)

    companion object {
        fun from(o: JSONObject) = Store(o.getString("id"), o.optString("name"), o.optString("address"))
    }
}

data class Category(val id: String = newId(), val name: String = "") {
    fun toJson() = JSONObject().put("id", id).put("name", name)

    companion object {
        fun from(o: JSONObject) = Category(o.getString("id"), o.optString("name"))
    }
}

data class Item(
    val id: String = newId(),
    val storeId: String = "",
    val name: String = "",
    val categoryId: String? = null,
    val unit: String = "PCS",
    val secUnit: String = "",
    /** 1 [unit] = [conversion] [secUnit]; 0 when no secondary unit. */
    val conversion: Double = 0.0,
    val purchasePrice: Double = 0.0,
    val salePrice: Double = 0.0,
    val mrp: Double = 0.0,
    val gst: Double = 0.0,
    val hsn: String = "",
    val barcode: String = "",
    val openingStock: Double = 0.0,
    val lowStock: Double = 0.0,
    val location: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    /** Rate for wholesale parties; 0 = use sale price. */
    val wholesalePrice: Double = 0.0,
    /** Track stock batch-wise with expiry dates (medicines, food, cosmetics). */
    val trackBatch: Boolean = false,
    val openingBatch: String = "",
    val openingExpiry: Long = 0,
    /** GST compensation cess in percent (tobacco, aerated drinks, cars…). */
    val cess: Double = 0.0,
    /** Track each piece by serial number / IMEI (mobiles, electronics). */
    val trackSerial: Boolean = false,
    /** Variants: items with the same group are sizes/colours of one product. */
    val variantGroup: String = "",
    val size: String = "",
    val color: String = "",
    /** Bill of materials: raw materials used to make 1 unit of this item. */
    val bom: List<BomLine> = emptyList(),
    /** The owner's own fields ([CustomField] id -> value), e.g. brand or material. */
    val fields: Map<String, String> = emptyMap(),
    /** Hidden from new bills and the active item list, but retained for saved bills and reports. */
    val archived: Boolean = false,
    /**
     * F5: the sale and wholesale prices include GST (MRP-style), as retail shops think of them. Sale bills take them
     * as typed and work the taxable value back ([EntryLine.incl]); the purchase price is always before tax.
     */
    val priceInclGst: Boolean = false,
    /** B3: a short code the counter types to find the item at once (e.g. "R1"); blank = none. */
    val code: String = "",
) {
    val hasSecUnit: Boolean get() = secUnit.isNotBlank() && conversion > 0

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("storeId", storeId).put("name", name).put("categoryId", categoryId ?: "")
        .put("unit", unit).put("secUnit", secUnit).put("conversion", conversion).put("wholesalePrice", wholesalePrice)
        .put("trackBatch", trackBatch).put("openingBatch", openingBatch).put("openingExpiry", openingExpiry)
        .put("purchasePrice", purchasePrice).put("salePrice", salePrice).put("mrp", mrp).put("gst", gst)
        .put("hsn", hsn).put("barcode", barcode).put("openingStock", openingStock).put("lowStock", lowStock)
        .put("location", location).put("createdAt", createdAt)
        .put("archived", archived)
        .apply {
            if (priceInclGst) put("priceInclGst", true)
            if (code.isNotBlank()) put("code", code)
        }
        .put(
            "cess",
            cess,
        ).put("trackSerial", trackSerial).put("variantGroup", variantGroup).put("size", size).put("color", color)
        .put("bom", JSONArray().apply { bom.forEach { put(JSONObject().put("itemId", it.itemId).put("qty", it.qty)) } })
        .apply { putFields(this, fields) }

    companion object {
        fun from(o: JSONObject) = Item(
            id = o.getString("id"),
            storeId = o.optString("storeId"),
            name = o.optString("name"),
            categoryId = o.optString("categoryId").ifBlank { null },
            unit = o.optString("unit", "PCS"),
            secUnit = o.optString("secUnit"),
            conversion = o.optDouble("conversion", 0.0),
            purchasePrice = o.optDouble("purchasePrice", 0.0),
            salePrice = o.optDouble("salePrice", 0.0),
            mrp = o.optDouble("mrp", 0.0),
            gst = o.optDouble("gst", 0.0),
            hsn = o.optString("hsn"),
            barcode = o.optString("barcode"),
            openingStock = o.optDouble("openingStock", 0.0),
            lowStock = o.optDouble("lowStock", 0.0),
            location = o.optString("location"),
            createdAt = o.optLong("createdAt", System.currentTimeMillis()),
            wholesalePrice = o.optDouble("wholesalePrice", 0.0),
            trackBatch = o.optBoolean("trackBatch", false),
            openingBatch = o.optString("openingBatch"),
            openingExpiry = o.optLong("openingExpiry", 0),
            cess = o.optDouble("cess", 0.0),
            trackSerial = o.optBoolean("trackSerial", false),
            variantGroup = o.optString("variantGroup"),
            size = o.optString("size"),
            color = o.optString("color"),
            bom =
            o.optJSONArray("bom")?.let { a ->
                (0 until a.length()).map {
                    a.getJSONObject(it).let { b ->
                        BomLine(b.getString("itemId"), b.optDouble("qty", 0.0))
                    }
                }
            } ?: emptyList(),
            fields = fieldsFrom(o),
            archived = o.optBoolean("archived", false),
            priceInclGst = o.optBoolean("priceInclGst", false),
            code = o.optString("code"),
        )
    }
}

data class Party(
    val id: String = newId(),
    val name: String = "",
    val phone: String = "",
    val type: PartyType = PartyType.CUSTOMER,
    val address: String = "",
    val gstin: String = "",
    /** Positive = they owe you (to receive), negative = you owe them (to pay). */
    val openingBalance: Paise = Paise.ZERO,
    val createdAt: Long = System.currentTimeMillis(),
    val state: String = "",
    val pan: String = "",
    val city: String = "",
    val pincode: String = "",
    /** Payment terms: bill is due this many days after the bill date (0 = immediately). */
    val creditDays: Int = 0,
    /** Use item wholesale prices on this party's bills. */
    val wholesale: Boolean = false,
    /** Maximum amount this customer may owe (0 = no limit). */
    val creditLimit: Paise = Paise.ZERO,
    /** Special price list for this party (null = normal prices). */
    val priceListId: String? = null,
    /** The owner's own fields ([CustomField] id -> value), e.g. drug licence no. */
    val fields: Map<String, String> = emptyMap(),
    /** Where goods go when not to [address] ("Ship to" on bills and the e-way bill); blank = the billing address. */
    val shipAddress: String = "",
    /** The owner's group for this party (e.g. "Retailers", "North area"); blank = no group. */
    val group: String = "",
    /** When a payment reminder was last opened in WhatsApp; it does not prove the message was sent. */
    val lastReminderOpenedAt: Long = 0,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("creditLimit", creditLimit.rupees()).put("priceListId", priceListId ?: "")
        .put("id", id).put("name", name).put("phone", phone).put("type", type.name)
        .put(
            "address",
            address,
        ).put("gstin", gstin).put("openingBalance", openingBalance.rupees()).put("createdAt", createdAt)
        .put("state", state).put(
            "pan",
            pan,
        ).put("city", city).put("pincode", pincode).put("creditDays", creditDays).put("wholesale", wholesale)
        .apply {
            putFields(this, fields)
            if (shipAddress.isNotEmpty()) put("shipAddress", shipAddress)
            if (group.isNotEmpty()) put("group", group)
            if (lastReminderOpenedAt > 0) put("lastReminderOpenedAt", lastReminderOpenedAt)
        }

    companion object {
        fun from(o: JSONObject) = Party(
            id = o.getString("id"),
            name = o.optString("name"),
            phone = o.optString("phone"),
            type = runCatching { PartyType.valueOf(o.optString("type")) }.getOrDefault(PartyType.CUSTOMER),
            address = o.optString("address"),
            gstin = o.optString("gstin"),
            openingBalance = Paise.of(o.optDouble("openingBalance", 0.0)),
            createdAt = o.optLong("createdAt", System.currentTimeMillis()),
            state = o.optString("state"),
            pan = o.optString("pan"),
            city = o.optString("city"),
            pincode = o.optString("pincode"),
            creditDays = o.optInt("creditDays", 0),
            wholesale = o.optBoolean("wholesale", false),
            creditLimit = Paise.of(o.optDouble("creditLimit", 0.0)),
            priceListId = o.optString("priceListId").ifBlank { null },
            fields = fieldsFrom(o),
            shipAddress = o.optString("shipAddress"),
            group = o.optString("group").trim(),
            lastReminderOpenedAt = o.optLong("lastReminderOpenedAt", 0),
        )
    }
}

data class EntryLine(
    val itemId: String,
    val name: String,
    /** Always stored in the item's primary unit. */
    val qty: Double,
    /** Price per primary unit, before tax. */
    val price: Double,
    val gst: Double,
    val unit: String,
    /** Line discount in percent, applied before tax. */
    val discPct: Double = 0.0,
    val batch: String = "",
    /** Batch expiry date (0 = none). */
    val expiry: Long = 0,
    /** Cess in percent of the taxable value. */
    val cess: Double = 0.0,
    /** Serial numbers / IMEIs of the pieces, comma separated. */
    val serials: String = "",
    /** Pieces given (or got) free with this line, e.g. a scheme's "10 + 1": they move stock but cost nothing. */
    val free: Double = 0.0,
    /**
     * The item's HSN code when the bill was saved (T3): a saved bill never changes, so reprints and exports use this,
     * not the item's code today. Blank on lines saved before (filled once from the item when the data is opened).
     */
    val hsn: String = "",
    /**
     * F5: the price per primary unit including GST and cess, when the line was priced that way (MRP-style); 0 when
     * it was priced before tax. [price] is then this price less the taxes, for everything that reads a rate before
     * tax, and the line's amounts are worked back from what the customer pays, so they add up to it to the paisa.
     */
    val incl: Double = 0.0,
) {
    /** What moves in or out of stock: the billed quantity and the free pieces. */
    val moved: Double get() = qty + free

    // A line never changes after it is made. Its taxable value is worked out once: the bill's totals add it up, and
    // lists, reports and the dashboard read those totals for every bill on every redraw (recalculating each time made
    // a year of bills freeze the phone). The other amounts are a multiplication and a rounding each, worked out when
    // read, so a line holds 112 bytes instead of 136: a four-year shop holds half a million lines, twice over while a
    // backup is restored (BigShopTest). Amounts are whole paise (Paise.of: the bills' one rounding rule); the price
    // is a rate and keeps its decimals.
    val gross: Paise get() = Paise.of(qty * price)

    /**
     * What the customer pays for a line priced including GST ([incl]), after its discount: quantity × that price,
     * rounded once. Null for a line priced before tax.
     */
    private fun inclTotal(): Paise? =
        if (incl > 0 && gst + cess > 0) Paise.of(qty * incl * (1 - discPct / 100.0)) else null

    /** Taxable value after line discount (for a line priced including GST: worked back from what is paid). */
    val amount: Paise = inclTotal()?.let { Paise.of(it.rupees() * 100.0 / (100.0 + gst + cess)) }
        ?: Paise.of(qty * price * (1 - discPct / 100.0))

    val cessAmt: Paise get() = Paise.of(amount.rupees() * cess / 100.0)

    /**
     * GST on this line (cess is separate: [cessAmt]). Priced including GST, it is what is left of the price after the
     * taxable value and cess, so the three add up exactly; it may then differ from taxable × rate by a paisa, as on
     * any MRP bill.
     */
    val tax: Paise get() = inclTotal()?.let { it - amount - cessAmt } ?: Paise.of(amount.rupees() * gst / 100.0)
    val serialList: List<String> get() = serials.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }

    fun toJson(): JSONObject = JSONObject().put("itemId", itemId).put("name", name).put("qty", qty)
        .put(
            "price",
            price,
        ).put("gst", gst).put("unit", unit).put("discPct", discPct).put("batch", batch).put("expiry", expiry)
        .apply {
            if (cess != 0.0) put("cess", cess)
            if (serials.isNotEmpty()) put("serials", serials)
            if (free != 0.0) put("free", free)
            if (hsn.isNotEmpty()) put("hsn", hsn)
            if (incl != 0.0) put("incl", incl)
        }

    companion object {
        fun from(o: JSONObject) = EntryLine(
            o.getString("itemId"), o.optString("name"), o.optDouble("qty", 0.0),
            o.optDouble("price", 0.0),
            o.optDouble("gst", 0.0),
            o.optString("unit"), o.optDouble("discPct", 0.0), o.optString("batch"), o.optLong("expiry", 0),
            o.optDouble("cess", 0.0), o.optString("serials"), o.optDouble("free", 0.0), o.optString("hsn"),
            o.optDouble("incl", 0.0),
        )
    }
}

data class Entry(
    val id: String = newId(),
    val type: EntryType = EntryType.SALE,
    val number: Int = 0,
    val storeId: String = "",
    val partyId: String? = null,
    val date: Long = System.currentTimeMillis(),
    val lines: List<EntryLine> = emptyList(),
    val discount: Paise = Paise.ZERO,
    val charges: Paise = Paise.ZERO,
    /** Amount paid/received now. For payment entries this is the payment amount. */
    val paid: Paise = Paise.ZERO,
    val mode: String = "Cash",
    val remark: String = "",
    /** For transfers: the twin entry in the other store. For converted orders: the source order. */
    val linkId: String? = null,
    /** For transfers: the other store. */
    val otherStoreId: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    /** Cash/bank account the paid amount went into or out of. For CONTRA: the "from" account. */
    val accountId: String = CASH_ACCOUNT,
    /** CONTRA only: the account the money moved to. */
    val toAccountId: String? = null,
    /** Expense / income category. */
    val category: String = "",
    /** Inter-state supply: tax shown as IGST instead of CGST + SGST. */
    val igst: Boolean = false,
    /** Payment due date for credit bills (0 = not set). */
    val dueDate: Long = 0,
    /** Name of the staff member who added it (blank = owner). */
    val createdBy: String = "",
    /** Stable staff identity; older entries have no ID and remain owner-editable. */
    val createdById: String = "",
    /** Added to make the total a whole rupee (between -0.50 and +0.50). */
    val roundOff: Paise = Paise.ZERO,
    /** Loyalty points redeemed on this bill (their value is part of [discount]). */
    val pointsUsed: Double = 0.0,
    /** E-way bill: vehicle number and distance in km. */
    val vehicleNo: String = "",
    val distanceKm: Int = 0,

    /** Transport details printed on the bill: the transporter's name and the lorry receipt (LR / GR) number. */
    val transporter: String = "",
    val lrNo: String = "",
    /** The text in front of the number when the bill was made in the owner's own series ([BillNumbers]); "" = S-, P-… */
    val series: String = "",
    /** The owner's own fields ([CustomField] id -> value), e.g. PO number. */
    val fields: Map<String, String> = emptyMap(),
    /** A quotation sent as a proforma invoice (numbered PI-, titled "Proforma Invoice"). */
    val proforma: Boolean = false,
    /**
     * A purchase under reverse charge: the supplier doesn't charge GST, the shop pays it to the government (and
     * claims it back as input credit). The tax is shown and reported, but not part of what the supplier is owed.
     */
    val reverseCharge: Boolean = false,
    /** Photos kept with the bill (a supplier's invoice, a receipt): names in the photos folder, without ".jpg". */
    val attachments: List<String> = emptyList(),
    /** An expense paid to a staff member (salary, advance): their staff id. */
    val paidTo: String? = null,
    /** Outstanding amount of a pre-app bill; this is not new sales, tax, stock, or cash. */
    val oldDueAmount: Paise = Paise.ZERO,
    /** Its original invoice number, kept separate from StockBook's unique series number. */
    val oldBillRef: String = "",
    /** Portion already counted in this party's opening balance, to avoid counting the debt twice. */
    val openingApplied: Paise = Paise.ZERO,
    /**
     * F6, sales and purchases only: income tax deducted at source on this bill. On a purchase the shop keeps it back
     * from the supplier and pays it to the government; on a sale the customer kept it back. Either way the party
     * owes that much less, and the bill total stays the same. See [TaxAtSource].
     */
    val tds: Paise = Paise.ZERO,
    /**
     * F6, sales and purchases only: income tax collected at source, added to the bill. On a sale the shop collects
     * it for the government (scrap, liquor...); on a purchase the supplier collected it from the shop.
     */
    val tcs: Paise = Paise.ZERO,
) {
    /** What kind of bill this is, as shown: a proforma invoice is a quotation of its own name. */
    val kindLabel: String get() = if (proforma) Messages.current.translate("Proforma Invoice") else type.label

    /** Bills sharing this count together: the series, or the kind of bill's own prefix. */
    val seriesKey: String get() = series.ifEmpty { type.prefix }

    val numberStr: String get() = if (type.isOldDue && oldBillRef.isNotBlank()) oldBillRef else seriesKey + number

    // Worked out once per bill (a bill is never changed in place; an edit makes a new one).
    val subtotal: Paise = lines.sumOfPaise { it.amount }

    /** GST only. */
    val tax: Paise = lines.sumOfPaise { it.tax }
    val cess: Paise = lines.sumOfPaise { it.cessAmt }

    /** TDS and TCS count only on sales and purchases. */
    private val atSource: Boolean get() = type == EntryType.SALE || type == EntryType.PURCHASE

    /** The [tds] that counts on this bill. */
    val tdsAmount: Paise get() = if (atSource) tds else Paise.ZERO

    /** The [tcs] that counts on this bill. */
    val tcsAmount: Paise get() = if (atSource) tcs else Paise.ZERO

    /** Total before round-off. Everything here is whole paise, so the sums are exact. */
    val rawTotal: Paise get() = when {
        type.isOldDue -> oldDueAmount

        type.noItems -> Paise.ZERO

        // Reverse charge: the GST is the shop's to pay to the government, not part of the supplier's bill.
        reverseCharge -> subtotal - discount + charges + tcsAmount

        else -> subtotal + tax + cess - discount + charges + tcsAmount
    }
    val billTotal: Paise get() = if (type.noItems) Paise.ZERO else rawTotal + roundOff

    /** Amount shown in lists. */
    val amount: Paise get() = if (type.noItems) paid else billTotal

    /** Change to the balance of [accountId] (CONTRA is handled by the account itself). */
    val cashDelta: Paise get() = paid * type.cashSign
    val due: Paise get() = if (type.tracksPayment) billTotal - paid - tdsAmount else Paise.ZERO

    /** Change in "party owes you" caused by this entry: the TDS kept back is settled, not owed. */
    val partyDelta: Paise get() = (billTotal - paid - tdsAmount) * type.partySign
    val totalQty: Double = lines.sumOf { it.qty }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("type", type.name).put("number", number).put("storeId", storeId)
        .put("partyId", partyId ?: "").put("date", date)
        .put("lines", JSONArray().apply { lines.forEach { put(it.toJson()) } })
        .put(
            "discount",
            discount.rupees(),
        ).put("charges", charges.rupees()).put("paid", paid.rupees()).put("mode", mode)
        .put("remark", remark).put("linkId", linkId ?: "").put("otherStoreId", otherStoreId ?: "")
        .put("createdAt", createdAt).put("accountId", accountId).put("toAccountId", toAccountId ?: "")
        .put("category", category).put("igst", igst).put("dueDate", dueDate).put("createdBy", createdBy)
        .apply { putOptional(this) }

    /** Fields added later, written only when set, so older files and backups stay exactly as they were. */
    private fun putOptional(o: JSONObject) {
        if (!roundOff.isZero) o.put("roundOff", roundOff.rupees())
        if (pointsUsed != 0.0) o.put("pointsUsed", pointsUsed)
        listOf("vehicleNo" to vehicleNo, "transporter" to transporter, "lrNo" to lrNo, "series" to series)
            .filter { it.second.isNotEmpty() }.forEach { (k, v) -> o.put(k, v) }
        if (distanceKm != 0) o.put("distanceKm", distanceKm)
        if (createdById.isNotEmpty()) o.put("createdById", createdById)
        putFields(o, fields)
        if (proforma) o.put("proforma", true)
        if (reverseCharge) o.put("reverseCharge", true)
        if (attachments.isNotEmpty()) o.put("attachments", JSONArray(attachments))
        paidTo?.let { o.put("paidTo", it) }
        if (!oldDueAmount.isZero) o.put("oldDueAmount", oldDueAmount.rupees())
        if (oldBillRef.isNotBlank()) o.put("oldBillRef", oldBillRef)
        listOf("openingApplied" to openingApplied, "tds" to tds, "tcs" to tcs)
            .filter { !it.second.isZero }.forEach { (k, v) -> o.put(k, v.rupees()) }
    }

    companion object {
        fun from(o: JSONObject): Entry {
            val arr = o.optJSONArray("lines") ?: JSONArray()
            return Entry(
                id = o.getString("id"),
                type = runCatching { EntryType.valueOf(o.optString("type")) }.getOrDefault(EntryType.SALE),
                number = o.optInt("number"),
                storeId = o.optString("storeId"),
                partyId = o.optString("partyId").ifBlank { null },
                date = o.optLong("date"),
                lines = (0 until arr.length()).map { EntryLine.from(arr.getJSONObject(it)) },
                discount = Paise.of(o.optDouble("discount", 0.0)),
                charges = Paise.of(o.optDouble("charges", 0.0)),
                paid = Paise.of(o.optDouble("paid", 0.0)),
                mode = o.optString("mode", "Cash"),
                remark = o.optString("remark"),
                linkId = o.optString("linkId").ifBlank { null },
                otherStoreId = o.optString("otherStoreId").ifBlank { null },
                createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                accountId = o.optString("accountId").ifBlank {
                    if (o.optString("mode", "Cash") ==
                        "Cash"
                    ) {
                        CASH_ACCOUNT
                    } else {
                        BANK_ACCOUNT
                    }
                },
                toAccountId = o.optString("toAccountId").ifBlank { null },
                category = o.optString("category"),
                igst = o.optBoolean("igst", false),
                dueDate = o.optLong("dueDate", 0),
                createdBy = o.optString("createdBy"),
                createdById = o.optString("createdById"),
                roundOff = Paise.of(o.optDouble("roundOff", 0.0)),
                pointsUsed = o.optDouble("pointsUsed", 0.0),
                vehicleNo = o.optString("vehicleNo"),
                distanceKm = o.optInt("distanceKm", 0),
                transporter = o.optString("transporter"),
                lrNo = o.optString("lrNo"),
                series = o.optString("series"),
                fields = fieldsFrom(o),
                proforma = o.optBoolean("proforma", false),
                reverseCharge = o.optBoolean("reverseCharge", false),
                attachments = o.optJSONArray("attachments")?.let { a ->
                    (0 until a.length()).mapNotNull { a.optString(it).ifBlank { null } }
                } ?: emptyList(),
                paidTo = o.optString("paidTo").ifBlank { null },
                oldDueAmount = Paise.of(o.optDouble("oldDueAmount", 0.0)),
                oldBillRef = o.optString("oldBillRef"),
                openingApplied = Paise.of(o.optDouble("openingApplied", 0.0)),
                tds = Paise.of(o.optDouble("tds", 0.0)).takeIf { it > Paise.ZERO } ?: Paise.ZERO,
                tcs = Paise.of(o.optDouble("tcs", 0.0)).takeIf { it > Paise.ZERO } ?: Paise.ZERO,
            )
        }
    }
}

/** [Settings.easyPins]: the owner's PIN (staff are named by their id). */
const val OWNER_PIN = "owner"

/** [Settings.theme]: always the light look. */
const val THEME_LIGHT = "light"

/** [Settings.theme]: always the dark look. */
const val THEME_DARK = "dark"

data class Settings(
    val businessName: String = "",
    val ownerName: String = "",
    val phone: String = "",
    val email: String = "",
    val address: String = "",
    val gstin: String = "",
    val upi: String = "",
    val bankDetails: String = "",
    val currency: String = "₹",
    val allowBackDate: Boolean = true,
    val showRemark: Boolean = true,
    val blockNegativeStock: Boolean = false,
    val pin: String = "",
    val currentStoreId: String = "",
    val billFooter: String = "Thank you for your business!",
    /** Business state, used to decide IGST vs CGST + SGST. */
    val state: String = "",
    val city: String = "",
    val pincode: String = "",
    /** "en" or "hi". */
    val language: String = "en",
    val bioUnlock: Boolean = false,
    val lowStockAlert: Boolean = true,
    val showQrOnBill: Boolean = true,
    /** Paired Bluetooth thermal printer (MAC address) and paper width in characters (32 = 58 mm, 48 = 80 mm). */
    val printerAddress: String = "",
    val printerName: String = "",
    val printerChars: Int = 32,
    val autoBackup: Boolean = true,
    /** Folder picked by the user (content:// tree) for daily backups; survives uninstall. */
    val backupFolder: String = "",
    /** Key for password-protected backups, as "salt:key" (BackupCrypto); empty: backups are not protected. */
    val backupKey: String = "",
    val lastAutoBackup: Long = 0,
    /** Bill design: "classic", "modern" or "simple". */
    val billTheme: String = "classic",
    /** Round bill totals to the nearest rupee. */
    val roundOff: Boolean = true,
    /** Composition scheme: no GST is charged on sales; pays a flat rate on turnover. */
    val composition: Boolean = false,
    val compositionRate: Double = 1.0,
    /** Loyalty: points earned per ₹100 of sales, and the rupee value of one point. */
    val loyalty: Boolean = false,
    val pointsPer100: Double = 1.0,
    val pointValue: Double = 1.0,
    /** Same-Wi-Fi sync between shop phones. */
    val deviceId: String = "",
    val syncPeer: String = "",
    val syncCode: String = "",
    val lastSync: Long = 0,
    /** The other phone's clock at the last sync (what we already have from it). */
    val peerClock: Long = 0,
    /** Wrong PINs in a row, and the time until which the lock screen makes you wait. */
    val pinFails: Int = 0,
    val pinLockUntil: Long = 0,
    /**
     * The current wait's length and when it started on the phone's uptime clock (which the user can't set), so moving
     * the phone's date forward doesn't end the wait. See Pins.waitMs.
     */
    val pinLockMs: Long = 0,
    val pinLockStart: Long = 0,
    /**
     * The phone's boot count when the wait after wrong PINs started (T6): a restart sets the uptime clock back to 0,
     * so a different count means the wait starts again in full. -1 = not known.
     */
    val pinLockBoot: Int = -1,
    /**
     * When a copy of the shop last left this phone: a full backup saved where the owner chose (e.g. Google Drive), or
     * the daily backup written to the chosen backup folder. 0 = never. Daily backups on the phone itself don't count:
     * they are lost with the phone.
     */
    val lastSafeBackup: Long = 0,
    /** When the daily backup to the chosen folder last failed, or its check found it unreadable. 0 = fine. */
    val backupProblemAt: Long = 0,
    /**
     * When the daily backup on the phone itself last failed (the phone's storage full, say). 0 = fine. Home says so
     * and the app tries again every hour until one works.
     */
    val phoneBackupFailedAt: Long = 0,
    /** Terms & conditions printed in their own section on sale bills (one per line). */
    val billTerms: String = "",
    /** A tax summary (by HSN and GST rate) under the items on bills with GST. */
    val showTaxSummary: Boolean = true,
    /** An MRP column on bills (for items that have an MRP). */
    val showMrpOnBill: Boolean = false,
    /** Copies of each sale bill: 1, or 2-3 marked Original / Duplicate / Triplicate. */
    val billCopies: Int = 1,
    /** The bill's brand colour as 0xRRGGBB (header, table headers, total); 0 = the design's own blue. */
    val billColor: Int = 0,
    /** The owner closed the "Get started" checklist. */
    val hideGettingStarted: Boolean = false,
    /** First-run setup is opt-in for existing shop files and required for a new shop. */
    val setupComplete: Boolean = false,
    /** Stable identifier for the shop's primary trade, used for setup suggestions. */
    val shopKind: String = "",
    /** A simpler entry menu for new grocery shops; existing shops keep their current layout. */
    val simpleMode: Boolean = false,
    /** Optional tools explicitly shown while simple mode is on. Only affects navigation, never saved records. */
    val enabledFeatures: Set<String> = emptySet(),
    /** The four hints for a new grocery owner's first sale have been dismissed or the first sale was saved. */
    val firstSaleGuideDone: Boolean = false,
    /** B3: this counter picks items for a bill from a grid of tiles (counter mode) instead of the list. */
    val counterMode: Boolean = false,
    /** P5: the advanced screens whose "How this works" note was folded away on this phone. */
    val helpSeen: Set<String> = emptySet(),
    /**
     * Whose PIN is too easy to guess (EasyGuess): [OWNER_PIN] or a staff member's id. PINs are kept only as hashes, so
     * this is learnt when one is typed to open the app (PINs set before easy ones were refused), and Home asks the owner
     * to change them. Changing a PIN takes it off.
     */
    val easyPins: Set<String> = emptySet(),
    /** F10: the owner's WhatsApp number for the day-end summary; blank = no summary. */
    val summaryPhone: String = "",
    /** F10: the hour (0-23) the shop closes, from when Home offers to send the day-end summary. */
    val closingHour: Int = 20,
    /** F6: sale and purchase bills offer TDS and TCS (bigger traders); off for most shops. */
    val taxAtSource: Boolean = false,
    /** Sale bills' own prefix (e.g. "GM/"); blank = S-. See [BillNumbers]. */
    val salePrefix: String = "",
    /** Every kind of bill starts again at 1 each financial year (1 April), with the year in the number. */
    val yearlyNumbers: Boolean = false,
    /** Bills for a party show what they owed before the bill and in total after it. */
    val showBalanceOnBill: Boolean = true,
    /** Owner phone: the staff phones linked to this shop ([LinkedDevice], docs/STAFF_PHONES.md). */
    val linkedDevices: List<LinkedDevice> = emptyList(),
    /** Staff phone: the owner phone this phone is linked to ([StaffLink]); null on an owner phone. */
    val staffLink: StaffLink? = null,
    /** The owner's own fields for items, parties and bills ([CustomField]). */
    val customFields: List<CustomField> = emptyList(),
    /** Bills this phone repeats ([RepeatBill]); kept per phone so two phones never both make the copy. */
    val repeats: List<RepeatBill> = emptyList(),
    /** Unsaved bills put on hold at this phone's counter (B4): no number, no stock or money moved, not synced. */
    val held: List<Entry> = emptyList(),
    /** Scanning on a bill asks how many of the item to add (backlog 15); off = each scan adds one. */
    val scanAskQty: Boolean = false,
    /** The label paper last used (the name of a label layout, e.g. "ROLL_50X25"); blank = A4, 24 labels. */
    val labelLayout: String = "",
    /** The app's look on this phone: [THEME_LIGHT], [THEME_DARK] or blank to follow the phone's own dark theme. */
    val theme: String = "",
    /** A phone paired by full shop sync: the code the main phone gave it for its bill numbers ("A"). */
    val phoneCode: String = "",
    /** The main phone: the code it gave each paired phone (device id -> code), so each keeps its own. */
    val syncPhones: Map<String, String> = emptyMap(),
    /** The bank account that receives UPI sales; the built-in bank account is the default. */
    val upiAccountId: String = BANK_ACCOUNT,
) {
    /** The owner's own fields of one [kind], in the order they were added. */
    fun fieldsOf(kind: FieldKind): List<CustomField> = customFields.filter { it.kind == kind }

    /** Only a brand-new grocery sale gets the guided hints. */
    fun showsFirstSaleGuide(type: EntryType, editing: Boolean, hasSale: Boolean): Boolean =
        type == EntryType.SALE && !editing && !hasSale && shopKind == "grocery" && simpleMode && !firstSaleGuideDone

    fun toJson(): JSONObject = JSONObject()
        .put("state", state).put("city", city).put("pincode", pincode).put("language", language).put(
            "bioUnlock",
            bioUnlock,
        ).put("lowStockAlert", lowStockAlert).put("showQrOnBill", showQrOnBill)
        .put("printerAddress", printerAddress).put("printerName", printerName).put("printerChars", printerChars)
        .put("backupKey", backupKey)
        .put("autoBackup", autoBackup).put("backupFolder", backupFolder).put("lastAutoBackup", lastAutoBackup)
        .put("businessName", businessName).put("ownerName", ownerName).put("phone", phone).put("email", email)
        .put("address", address).put("gstin", gstin).put("upi", upi).put("bankDetails", bankDetails)
        .put("upiAccountId", upiAccountId)
        .put("currency", currency).put("allowBackDate", allowBackDate).put("showRemark", showRemark)
        .put("blockNegativeStock", blockNegativeStock).put("pin", pin).put("currentStoreId", currentStoreId)
        .put("billFooter", billFooter)
        .put(
            "billTheme",
            billTheme,
        ).put("roundOff", roundOff).put("composition", composition).put("compositionRate", compositionRate)
        .put("loyalty", loyalty).put("pointsPer100", pointsPer100).put("pointValue", pointValue)
        .put(
            "deviceId",
            deviceId,
        ).put("syncPeer", syncPeer).put("syncCode", syncCode).put("lastSync", lastSync).put("peerClock", peerClock)
        .put("pinFails", pinFails).put("pinLockUntil", pinLockUntil).put("hideGettingStarted", hideGettingStarted)
        .put("setupComplete", setupComplete).put("shopKind", shopKind)
        .apply {
            // Written only when changed, so files from before these settings stay exactly as they were.
            if (salePrefix.isNotEmpty()) put("salePrefix", salePrefix)
            if (yearlyNumbers) put("yearlyNumbers", true)
            if (!showBalanceOnBill) put("showBalanceOnBill", false)
            putLockState(this)
            if (lastSafeBackup != 0L) put("lastSafeBackup", lastSafeBackup)
            if (backupProblemAt != 0L) put("backupProblemAt", backupProblemAt)
            if (phoneBackupFailedAt != 0L) put("phoneBackupFailedAt", phoneBackupFailedAt)
            if (billTerms.isNotEmpty()) put("billTerms", billTerms)
            if (!showTaxSummary) put("showTaxSummary", false)
            if (showMrpOnBill) put("showMrpOnBill", true)
            if (billCopies != 1) put("billCopies", billCopies)
            if (billColor != 0) put("billColor", billColor)
            putLists(this)
            putStaffPhones(this)
            putDaySummary(this)
            putTaxAtSource(this)
        }

    /** The owner's own fields, this phone's repeating bills and scan / label choices; written only when set. */
    private fun putLists(o: JSONObject) {
        if (simpleMode) o.put("simpleMode", true)
        if (enabledFeatures.isNotEmpty()) o.put("enabledFeatures", JSONArray(enabledFeatures.sorted()))
        if (firstSaleGuideDone) o.put("firstSaleGuideDone", true)
        if (counterMode) o.put("counterMode", true)
        if (helpSeen.isNotEmpty()) o.put("helpSeen", JSONArray(helpSeen.sorted()))
        if (scanAskQty) o.put("scanAskQty", true)
        if (labelLayout.isNotEmpty()) o.put("labelLayout", labelLayout)
        if (theme.isNotEmpty()) o.put("theme", theme)
        if (phoneCode.isNotEmpty()) o.put("phoneCode", phoneCode)
        if (syncPhones.isNotEmpty()) o.put("syncPhones", JSONObject(syncPhones as Map<*, *>))
        if (customFields.isNotEmpty()) o.put("customFields", JSONArray(customFields.map { it.toJson() }))
        if (repeats.isNotEmpty()) o.put("repeats", JSONArray(repeats.map { it.toJson() }))
        if (held.isNotEmpty()) o.put("held", JSONArray(held.map { it.toJson() }))
    }

    /** The lock screen's wait after wrong PINs, and whose PIN is easy to guess; written only when set. */
    private fun putLockState(o: JSONObject) {
        if (pinLockMs != 0L) {
            o.put("pinLockMs", pinLockMs).put("pinLockStart", pinLockStart).put("pinLockBoot", pinLockBoot)
        }
        if (easyPins.isNotEmpty()) o.put("easyPins", JSONArray(easyPins.sorted()))
    }

    /** Reads back what [putLockState] wrote. */
    private fun withLockState(o: JSONObject) = copy(
        pinLockMs = o.optLong("pinLockMs", 0),
        pinLockBoot = o.optInt("pinLockBoot", -1),
        pinLockStart = o.optLong("pinLockStart", 0),
        easyPins = readStrings(o, "easyPins"),
    )

    /** F10's day-end summary: the owner's number and the closing hour, written only when set. */
    private fun putDaySummary(o: JSONObject) {
        if (summaryPhone.isNotEmpty()) o.put("summaryPhone", summaryPhone)
        if (closingHour != 20) o.put("closingHour", closingHour)
    }

    /** F6's switch, written only when on. */
    private fun putTaxAtSource(o: JSONObject) {
        if (taxAtSource) o.put("taxAtSource", true)
    }

    /** Linked staff phones (owner phone) or the link to the owner (staff phone); written only when set. */
    private fun putStaffPhones(o: JSONObject) {
        if (linkedDevices.isNotEmpty()) o.put("linkedDevices", JSONArray(linkedDevices.map { it.toJson() }))
        staffLink?.let { o.put("staffLink", it.toJson()) }
    }

    companion object {
        fun from(o: JSONObject) = Settings(
            businessName = o.optString("businessName"),
            ownerName = o.optString("ownerName"),
            phone = o.optString("phone"),
            email = o.optString("email"),
            address = o.optString("address"),
            gstin = o.optString("gstin"),
            upi = o.optString("upi"),
            upiAccountId = o.optString("upiAccountId", BANK_ACCOUNT),
            bankDetails = o.optString("bankDetails"),
            currency = o.optString("currency", "₹"),
            allowBackDate = o.optBoolean("allowBackDate", true),
            showRemark = o.optBoolean("showRemark", true),
            blockNegativeStock = o.optBoolean("blockNegativeStock", false),
            pin = o.optString("pin"),
            currentStoreId = o.optString("currentStoreId"),
            billFooter = o.optString("billFooter", "Thank you for your business!"),
            state = o.optString("state"),
            city = o.optString("city"),
            pincode = o.optString("pincode"),
            language = o.optString("language", "en"),
            bioUnlock = o.optBoolean("bioUnlock", false),
            lowStockAlert = o.optBoolean("lowStockAlert", true),
            showQrOnBill = o.optBoolean("showQrOnBill", true),
            printerAddress = o.optString("printerAddress"), printerName = o.optString("printerName"),
            printerChars = o.optInt("printerChars", 32),
            autoBackup = o.optBoolean("autoBackup", true),
            backupFolder = o.optString("backupFolder"),
            backupKey = o.optString("backupKey"),
            lastAutoBackup = o.optLong("lastAutoBackup", 0),
            billTheme = o.optString("billTheme", "classic"),
            roundOff = o.optBoolean("roundOff", true),
            composition = o.optBoolean("composition", false),
            compositionRate = o.optDouble("compositionRate", 1.0),
            loyalty = o.optBoolean("loyalty", false),
            pointsPer100 = o.optDouble("pointsPer100", 1.0),
            pointValue = o.optDouble("pointValue", 1.0),
            deviceId = o.optString("deviceId"),
            syncPeer = o.optString("syncPeer"),
            syncCode = o.optString("syncCode"),
            lastSync = o.optLong("lastSync", 0),
            peerClock = o.optLong("peerClock", 0),
            pinFails = o.optInt("pinFails", 0),
            pinLockUntil = o.optLong("pinLockUntil", 0),
            hideGettingStarted = o.optBoolean("hideGettingStarted", false),
            // A missing flag means this shop predates the wizard: never interrupt an existing owner's work.
            setupComplete = o.optBoolean("setupComplete", true),
            shopKind = o.optString("shopKind"),
            simpleMode = o.optBoolean("simpleMode", false),
            enabledFeatures = readStrings(o, "enabledFeatures"),
            firstSaleGuideDone = o.optBoolean("firstSaleGuideDone", false),
            counterMode = o.optBoolean("counterMode", false),
            helpSeen = readStrings(o, "helpSeen"),
            summaryPhone = o.optString("summaryPhone"),
            closingHour = o.optInt("closingHour", 20).coerceIn(0, 23),
            taxAtSource = o.optBoolean("taxAtSource", false),
            salePrefix = o.optString("salePrefix"),
            yearlyNumbers = o.optBoolean("yearlyNumbers", false),
            showBalanceOnBill = o.optBoolean("showBalanceOnBill", true),
            lastSafeBackup = o.optLong("lastSafeBackup", 0),
            backupProblemAt = o.optLong("backupProblemAt", 0),
            phoneBackupFailedAt = o.optLong("phoneBackupFailedAt", 0),
            billTerms = o.optString("billTerms"),
            showTaxSummary = o.optBoolean("showTaxSummary", true),
            showMrpOnBill = o.optBoolean("showMrpOnBill", false),
            scanAskQty = o.optBoolean("scanAskQty", false),
            labelLayout = o.optString("labelLayout"),
            theme = o.optString("theme"),
            phoneCode = o.optString("phoneCode"),
            syncPhones = readSyncPhones(o),
            billCopies = o.optInt("billCopies", 1).coerceIn(1, 3),
            billColor = o.optInt("billColor", 0) and 0xFFFFFF,
            linkedDevices = readLinkedDevices(o),
            staffLink = o.optJSONObject("staffLink")?.let(StaffLink::from),
            customFields = readList(o, "customFields", CustomField::from),
            repeats = readList(o, "repeats", RepeatBill::from),
            held = readHeld(o),
        ).withLockState(o)
    }
}

/** The objects in array [key] of [o] that [read] makes; none when it is missing. */
private fun <T> readList(o: JSONObject, key: String, read: (JSONObject) -> T): List<T> =
    o.optJSONArray(key)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(read) } } ?: emptyList()

/** Bills on hold ([Settings.held]); one that can't be read is left out rather than losing the rest. */
private fun readHeld(o: JSONObject): List<Entry> = o.optJSONArray("held")?.let { a ->
    (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { runCatching { Entry.from(it) }.getOrNull() } }
} ?: emptyList()

private fun readStrings(o: JSONObject, key: String): Set<String> = o.optJSONArray(key)?.let { a ->
    (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) }.toSet()
} ?: emptySet()

private fun readSyncPhones(o: JSONObject): Map<String, String> = o.optJSONObject("syncPhones")
    ?.let { m -> m.keys().asSequence().associateWith { m.optString(it) } } ?: emptyMap()

private fun readLinkedDevices(o: JSONObject): List<LinkedDevice> = o.optJSONArray("linkedDevices")?.let { a ->
    (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(LinkedDevice::from) }
} ?: emptyList()

/**
 * What a save or delete did. Nothing is changed when it is [Denied]; [Denied.reason] says why, in the app's language,
 * and is what the user is shown.
 */
sealed class SaveResult {
    object Ok : SaveResult()
    data class Denied(val reason: String) : SaveResult()
    val ok: Boolean get() = this is Ok
}

/** One raw material in an item's bill of materials. */
data class BomLine(val itemId: String, val qty: Double)

/** Named special prices for some parties (e.g. "Retailers", "Hotel rates"). Items not listed use the normal price. */
data class PriceList(val id: String = newId(), val name: String = "", val prices: Map<String, Double> = emptyMap()) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name)
        .put("prices", JSONObject().apply { prices.forEach { (k, v) -> put(k, v) } })

    companion object {
        fun from(o: JSONObject) = PriceList(
            o.getString("id"),
            o.optString("name"),
            o.optJSONObject("prices")?.let { j -> j.keys().asSequence().associateWith { j.optDouble(it, 0.0) } }
                ?: emptyMap(),
        )
    }
}

/**
 * Activity log: who added, changed or deleted which bill and when. A deleted or changed bill keeps its old copy
 * in [before], so it can be seen and restored (recycle bin).
 */
data class Audit(
    val id: String = newId(),
    val at: Long = System.currentTimeMillis(),
    val by: String = "",
    /** "add", "edit", "delete" or "restore". */
    val action: String = "",
    val entryId: String = "",
    val summary: String = "",
    val before: String = "",
    /** Set when a deleted bill has been restored. */
    val restored: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("at", at).put("by", by).put("action", action)
        .put("entryId", entryId).put("summary", summary).put("before", before).put("restored", restored)

    companion object {
        fun from(o: JSONObject) = Audit(
            o.getString("id"),
            o.optLong("at"),
            o.optString("by"),
            o.optString("action"),
            o.optString("entryId"),
            o.optString("summary"),
            o.optString("before"),
            o.optBoolean("restored", false),
        )
    }
}

/**
 * GST on a bill split into CGST and SGST so that the two always add up to the tax on the bill. Half of an odd
 * number of paise (10.71) can't be two equal amounts; rounding both halves up printed 5.36 + 5.36 = 10.72 under a
 * tax of 10.71. CGST takes the extra paisa.
 */
fun gstHalves(tax: Double): Pair<Double, Double> {
    val c = paise(tax / 2)
    return c to paise(tax - c)
}

/** An amount in whole paise, rounded the same way as [paise]; for adding up many amounts exactly. */
fun toPaise(v: Double): Long = Math.round(paise(v) * 100.0)

/** Rounds money to whole paise, half away from zero (tiny nudge so 2.675 becomes 2.68, not 2.67). */
fun paise(v: Double): Double = if (!v.isFinite()) 0.0 else Math.round(v * 100.0 + (if (v >= 0) 1e-6 else -1e-6)) / 100.0

/**
 * Owner phone: one staff phone linked to this shop (docs/STAFF_PHONES.md). It stays linked until the owner removes it
 * or the staff member is deleted. [secret] is what the phone proves on every connection (never shown on screen);
 * [role] is the staff member's role when the phone last received a full copy, so a role change sends a new copy.
 */
data class LinkedDevice(
    val id: String = newId(),
    val staffId: String = "",
    val name: String = "",
    val secret: String = "",
    val role: Role = Role.SALES,
    val linkedAt: Long = 0,
    /** When the phone last synced, on the owner phone's clock (0 = not since linking). */
    val lastSeen: Long = 0,
    /**
     * When the owner removed the phone (0 = still linked). A removed phone is kept with its secret so that, when it
     * connects again, the owner phone can prove who it is and tell it to wipe its copy of the shop.
     */
    val removedAt: Long = 0,
    /**
     * The short code in this phone's bill numbers ("S-A/1", [BillNumbers.PHONE_CODES]); unique among every phone ever
     * linked. Phones linked before codes had one character have a longer one ("RED") until their next sync.
     */
    val series: String = "",
) {
    val linked: Boolean get() = removedAt == 0L

    /** Never with the [secret] (T4): it is kept apart from the data file and its backups (LinkSecrets). */
    fun toJson(): JSONObject = JSONObject().put("id", id).put("staffId", staffId).put("name", name)
        .put("role", role.name).put("linkedAt", linkedAt).put("lastSeen", lastSeen)
        .put("removedAt", removedAt).put("series", series)

    companion object {
        fun from(o: JSONObject) = LinkedDevice(
            id = o.optString("id"),
            staffId = o.optString("staffId"),
            name = o.optString("name"),
            secret = o.optString("secret"),
            role = runCatching { Role.valueOf(o.optString("role")) }.getOrDefault(Role.SALES),
            linkedAt = o.optLong("linkedAt"),
            lastSeen = o.optLong("lastSeen"),
            removedAt = o.optLong("removedAt"),
            series = o.optString("series"),
        )
    }
}

/**
 * Staff phone: the owner phone this phone is linked to. [deviceId] and [secret] identify this phone to the owner;
 * [since] is the owner's clock at the last sync (what to ask for next time).
 */
data class StaffLink(
    val deviceId: String = "",
    val secret: String = "",
    val staffId: String = "",
    val ownerAddress: String = "",
    val shopName: String = "",
    val linkedAt: Long = 0,
    val since: Long = 0,
    /** When the last sync worked, on this phone's clock (0 = never). */
    val lastOkAt: Long = 0,
    /** This phone's clock when it last sent its changes (what to send next time). */
    val sent: Long = 0,
    /** The short code the owner phone gave this phone for its bill numbers ("S-A/1"). */
    val series: String = "",
) {
    /** Never with the [secret] (T4): it is kept apart from the data file and its backups (LinkSecrets). */
    fun toJson(): JSONObject = JSONObject().put("deviceId", deviceId).put("staffId", staffId)
        .put("ownerAddress", ownerAddress).put("shopName", shopName).put("linkedAt", linkedAt).put("since", since)
        .put("lastOkAt", lastOkAt).put("sent", sent).put("series", series)

    companion object {
        fun from(o: JSONObject) = StaffLink(
            deviceId = o.optString("deviceId"),
            secret = o.optString("secret"),
            staffId = o.optString("staffId"),
            ownerAddress = o.optString("ownerAddress"),
            shopName = o.optString("shopName"),
            linkedAt = o.optLong("linkedAt"),
            since = o.optLong("since"),
            lastOkAt = o.optLong("lastOkAt"),
            sent = o.optLong("sent"),
            series = o.optString("series"),
        )
    }
}

/** What an owner's own field belongs to. */
enum class FieldKind { ITEM, PARTY, BILL }

/** What a custom field holds, and so how it is typed in: words, a number, a date, one of a list, or yes / no. */
enum class FieldType { TEXT, NUMBER, DATE, CHOICE, YES_NO }

/**
 * A field the owner added (Settings → Custom fields), e.g. brand on items, drug licence no. on parties or PO number on
 * bills. Values are kept on each record by [id] (so renaming keeps them) as text: a date as shown ("05 Dec 2026"), yes /
 * no as "Yes" or "No". [onBill] prints it on bills; [required] fields must be filled before the record is saved.
 */
data class CustomField(
    val id: String = newId(),
    val name: String = "",
    val kind: FieldKind = FieldKind.ITEM,
    val onBill: Boolean = false,
    val type: FieldType = FieldType.TEXT,
    /** The choices of a [FieldType.CHOICE] field, in order. */
    val options: List<String> = emptyList(),
    val required: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("kind", kind.name).put("onBill", onBill)
        .apply {
            if (type != FieldType.TEXT) put("type", type.name)
            if (options.isNotEmpty()) put("options", JSONArray(options))
            if (required) put("required", true)
        }

    companion object {
        /** Fields of one kind at most: a short form, and room on the bill. */
        const val MAX_PER_KIND = 5

        fun from(o: JSONObject) = CustomField(
            id = o.optString("id").ifBlank { newId() },
            name = o.optString("name"),
            kind = runCatching { FieldKind.valueOf(o.optString("kind")) }.getOrDefault(FieldKind.ITEM),
            onBill = o.optBoolean("onBill", false),
            type = runCatching { FieldType.valueOf(o.optString("type")) }.getOrDefault(FieldType.TEXT),
            options = o.optJSONArray("options")?.let { a ->
                (0 until a.length()).map { a.optString(it).trim() }.filter { it.isNotEmpty() }
            }.orEmpty(),
            required = o.optBoolean("required", false),
        )
    }
}

/** The names of [defs] marked required that have nothing in [values] (so the record can't be saved yet). */
fun missingRequired(defs: List<CustomField>, values: Map<String, String>): List<String> =
    defs.filter { it.required && values[it.id].isNullOrBlank() }.map { it.name }

/** Field values with something in them, written only when there is one (older files stay exactly as they were). */
internal fun putFields(o: JSONObject, fields: Map<String, String>) {
    val filled = fields.filterValues { it.isNotBlank() }
    if (filled.isNotEmpty()) o.put("fields", JSONObject(filled))
}

/** The field values saved on a record ([putFields]). */
internal fun fieldsFrom(o: JSONObject): Map<String, String> {
    val f = o.optJSONObject("fields") ?: return emptyMap()
    return f.keys().asSequence().associateWith { f.optString(it) }.filterValues { it.isNotBlank() }
}

/** "Name: value" for each of [defs] that has a value in [values] (and only those printed on bills when [onBill]). */
fun fieldLines(defs: List<CustomField>, values: Map<String, String>, onBill: Boolean = false): List<String> =
    defs.filter {
        !onBill || it.onBill
    }.mapNotNull { d -> values[d.id]?.takeIf { it.isNotBlank() }?.let { "${d.name}: $it" } }

/** A bill made again every week or month, as a new bill dated [next] (then the one after), from bill [entryId]. */
data class RepeatBill(val entryId: String, val monthly: Boolean, val next: Long) {
    fun toJson(): JSONObject = JSONObject().put("entryId", entryId).put("monthly", monthly).put("next", next)

    companion object {
        fun from(o: JSONObject) = RepeatBill(o.optString("entryId"), o.optBoolean("monthly", true), o.optLong("next"))
    }
}
