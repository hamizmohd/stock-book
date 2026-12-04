package com.stockbook.app.util

import com.stockbook.app.data.*
import com.stockbook.app.data.ledger.ShopQueries
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.round

/** GST state codes (first two digits of a GSTIN). */
val GST_STATE_CODES = mapOf(
    "Jammu and Kashmir" to "01", "Himachal Pradesh" to "02", "Punjab" to "03", "Chandigarh" to "04",
    "Uttarakhand" to "05",
    "Haryana" to "06", "Delhi" to "07", "Rajasthan" to "08", "Uttar Pradesh" to "09", "Bihar" to "10", "Sikkim" to "11",
    "Arunachal Pradesh" to "12", "Nagaland" to "13", "Manipur" to "14", "Mizoram" to "15", "Tripura" to "16",
    "Meghalaya" to "17",
    "Assam" to "18", "West Bengal" to "19", "Jharkhand" to "20", "Odisha" to "21", "Chhattisgarh" to "22",
    "Madhya Pradesh" to "23",
    "Gujarat" to "24", "Dadra and Nagar Haveli and Daman and Diu" to "26", "Maharashtra" to "27", "Karnataka" to "29",
    "Goa" to "30",
    "Lakshadweep" to "31", "Kerala" to "32", "Tamil Nadu" to "33", "Puducherry" to "34",
    "Andaman and Nicobar Islands" to "35",
    "Telangana" to "36", "Andhra Pradesh" to "37", "Ladakh" to "38",
)

private fun r2(v: Double) = round(v * 100) / 100.0

// ======================= Tally (TallyPrime XML import) =======================

/**
 * Accounting export for TallyPrime: one masters file (ledgers) and one vouchers file.
 * In Tally: Gateway → Import → Masters (first file), then Import → Transactions (second file).
 * Stock is not exported (only money), which is what a CA needs for the books.
 */
object TallyExport {
    data class Line(val ledger: String, val amount: Double) // amount > 0 = Debit, < 0 = Credit
    data class Voucher(
        val type: String,
        val number: String,
        val date: Long,
        val party: String?,
        val narration: String,
        val lines: List<Line>,
    )
    data class Ledger(
        val name: String,
        val parent: String,
        val gstin: String = "",
        val state: String = "",
        val billWise: Boolean = false,
    )

    const val SALES = "Sales"
    const val PURCHASE = "Purchase"
    const val ROUND = "Round Off"

    /** GST the shop owes on reverse-charge purchases (a Duties & Taxes ledger, like the other Output ones). */
    const val RCM_PAYABLE = "Output GST Payable on Reverse Charge"
    const val CASH_SALE = "Cash Sales Customer"

    /**
     * Reverse charge: the input tax is still claimed (taxLines), but the supplier isn't owed it; the shop owes it to
     * the government instead.
     */
    private fun rcmLine(e: Entry): List<Line> =
        if (e.reverseCharge) listOf(Line(RCM_PAYABLE, -(e.tax + e.cess).rupees())) else emptyList()

    private fun accountLedger(shop: ShopQueries, id: String): String =
        shop.account(id)?.let { if (it.type == AccountType.CASH) "Cash" else it.name } ?: "Cash"

    private fun taxLines(e: Entry, input: Boolean, sign: Double): List<Line> {
        val p = if (input) "Input" else "Output"
        val gst = if (e.tax <= Paise.ZERO) {
            emptyList()
        } else if (e.igst) {
            listOf(Line("$p IGST", sign * r2(e.tax.rupees())))
        } else {
            gstHalves(e.tax.rupees()).let { (c, s) -> listOf(Line("$p CGST", sign * c), Line("$p SGST", sign * s)) }
        }
        return gst + if (e.cess > Paise.of(0.004)) listOf(Line("$p Cess", sign * r2(e.cess.rupees()))) else emptyList()
    }

    /** Adds a Round Off line so Debit = Credit after rounding to paise. */
    private fun balanced(lines: List<Line>): List<Line> {
        val l = lines.filter { abs(it.amount) >= 0.005 }.map { it.copy(amount = r2(it.amount)) }
        val diff = r2(l.sumOf { it.amount })
        return if (abs(diff) >= 0.005) l + Line(ROUND, -diff) else l
    }

    fun vouchers(shop: ShopQueries, list: List<Entry>): List<Voucher> = list.sortedBy { it.date }.flatMap { e ->
        val party = shop.party(e.partyId)?.name
        val acc = accountLedger(shop, e.accountId)
        val goods = r2((e.subtotal - e.discount + e.charges).rupees())
        val note = listOf(e.remark, e.category).filter { it.isNotBlank() }.joinToString(" · ")
        val out = mutableListOf<Voucher>()
        when (e.type) {
            EntryType.OLD_RECEIVABLE, EntryType.OLD_PAYABLE -> if (party != null) {
                val sign = e.type.partySign
                out += Voucher(
                    "Opening Bill", e.oldBillRef.ifBlank { e.numberStr }, e.date, party,
                    note,
                    balanced(
                        listOf(
                            Line(party, sign * e.oldDueAmount.rupees()),
                            Line(Books.CAPITAL, -sign * e.oldDueAmount.rupees()),
                        ),
                    ),
                )
            }

            EntryType.SALE -> {
                val dr = party ?: acc
                out +=
                    Voucher(
                        "Sales",
                        e.numberStr,
                        e.date,
                        dr,
                        note,
                        balanced(
                            listOf(Line(dr, e.billTotal.rupees()), Line(SALES, -goods)) + taxLines(e, false, -1.0),
                        ),
                    )
                if (party != null && e.paid > Paise.ZERO) {
                    out += Voucher(
                        "Receipt",
                        e.numberStr + "-R",
                        e.date,
                        party,
                        "Received against ${e.numberStr}",
                        balanced(listOf(Line(acc, e.paid.rupees()), Line(party, (-e.paid).rupees()))),
                    )
                }
            }

            EntryType.PURCHASE -> {
                val cr = party ?: acc
                out +=
                    Voucher(
                        "Purchase",
                        e.numberStr,
                        e.date,
                        cr,
                        note,
                        balanced(
                            listOf(Line(PURCHASE, goods)) + taxLines(e, true, 1.0) + Line(cr, (-e.billTotal).rupees()) +
                                rcmLine(e),
                        ),
                    )
                if (party != null && e.paid > Paise.ZERO) {
                    out += Voucher(
                        "Payment",
                        e.numberStr + "-P",
                        e.date,
                        party,
                        "Paid against ${e.numberStr}",
                        balanced(listOf(Line(party, e.paid.rupees()), Line(acc, (-e.paid).rupees()))),
                    )
                }
            }

            EntryType.SALES_RETURN -> {
                val cr = party ?: acc
                out +=
                    Voucher(
                        "Credit Note",
                        e.numberStr,
                        e.date,
                        cr,
                        note,
                        balanced(
                            listOf(Line(SALES, goods)) + taxLines(e, false, 1.0) + Line(cr, (-e.billTotal).rupees()),
                        ),
                    )
                if (party != null && e.paid > Paise.ZERO) {
                    out += Voucher(
                        "Payment",
                        e.numberStr + "-P",
                        e.date,
                        party,
                        "Refund for ${e.numberStr}",
                        balanced(listOf(Line(party, e.paid.rupees()), Line(acc, (-e.paid).rupees()))),
                    )
                }
            }

            EntryType.PURCHASE_RETURN -> {
                val dr = party ?: acc
                out +=
                    Voucher(
                        "Debit Note",
                        e.numberStr,
                        e.date,
                        dr,
                        note,
                        balanced(
                            listOf(Line(dr, e.billTotal.rupees()), Line(PURCHASE, -goods)) + taxLines(e, true, -1.0),
                        ),
                    )
                if (party != null && e.paid > Paise.ZERO) {
                    out += Voucher(
                        "Receipt",
                        e.numberStr + "-R",
                        e.date,
                        party,
                        "Refund for ${e.numberStr}",
                        balanced(listOf(Line(acc, e.paid.rupees()), Line(party, (-e.paid).rupees()))),
                    )
                }
            }

            EntryType.PAYMENT_IN -> if (party != null) {
                out += Voucher(
                    "Receipt",
                    e.numberStr,
                    e.date,
                    party,
                    note,
                    balanced(listOf(Line(acc, e.paid.rupees()), Line(party, (-e.paid).rupees()))),
                )
            }

            EntryType.PAYMENT_OUT -> if (party != null) {
                out += Voucher(
                    "Payment",
                    e.numberStr,
                    e.date,
                    party,
                    note,
                    balanced(listOf(Line(party, e.paid.rupees()), Line(acc, (-e.paid).rupees()))),
                )
            }

            EntryType.EXPENSE -> out += Voucher(
                "Payment",
                e.numberStr,
                e.date,
                null,
                note,
                balanced(
                    listOf(
                        Line(
                            e.category.ifBlank {
                                "Other Expenses"
                            },
                            e.paid.rupees(),
                        ),
                        Line(acc, (-e.paid).rupees()),
                    ),
                ),
            )

            EntryType.INCOME ->
                out +=
                    Voucher(
                        "Receipt",
                        e.numberStr,
                        e.date,
                        null,
                        note,
                        balanced(
                            listOf(
                                Line(acc, e.paid.rupees()),
                                Line(e.category.ifBlank { "Other Income" }, (-e.paid).rupees()),
                            ),
                        ),
                    )

            EntryType.CONTRA -> out += Voucher(
                "Contra",
                e.numberStr,
                e.date,
                null,
                note,
                balanced(
                    listOf(
                        Line(accountLedger(shop, e.toAccountId ?: CASH_ACCOUNT), e.paid.rupees()),
                        Line(acc, (-e.paid).rupees()),
                    ),
                ),
            )

            // stock-only documents (stock in/out, transfers, orders, quotations, challans) have no accounting effect
            else -> {}
        }
        out
    }

    /** The Tally group of the bank, loan or fixed asset account called [name]; null if no such account. */
    private fun accountGroup(shop: ShopQueries, name: String): String? =
        when (shop.accounts.firstOrNull { it.type != AccountType.CASH && it.name == name }?.type) {
            AccountType.BANK -> "Bank Accounts"
            AccountType.LOAN -> Books.LOANS
            AccountType.ASSET -> Books.FIXED_ASSETS
            else -> null
        }

    fun ledgers(shop: ShopQueries, vs: List<Voucher>): List<Ledger> {
        val names = vs.flatMap { v -> v.lines.map { it.ledger } }.toSortedSet()
        val expenseCats = shop.entries.filter {
            it.type == EntryType.EXPENSE
        }.map { it.category.ifBlank { "Other Expenses" } }.toSet()
        val incomeCats = shop.entries.filter {
            it.type == EntryType.INCOME
        }.map { it.category.ifBlank { "Other Income" } }.toSet()
        return names.filter { it != "Cash" }.map { n ->
            val party = shop.parties.firstOrNull { it.name == n }
            val accountGroup = accountGroup(shop, n)
            when {
                party != null -> Ledger(
                    n,
                    if (party.type == PartyType.SUPPLIER) "Sundry Creditors" else "Sundry Debtors",
                    party.gstin,
                    party.state,
                    billWise = true,
                )

                accountGroup != null -> Ledger(n, accountGroup)

                n == SALES -> Ledger(n, "Sales Accounts")

                n == PURCHASE -> Ledger(n, "Purchase Accounts")

                n.startsWith("Output ") || n.startsWith("Input ") -> Ledger(n, "Duties & Taxes")

                n == ROUND -> Ledger(n, "Indirect Expenses")

                n in incomeCats -> Ledger(n, "Indirect Incomes")

                n in expenseCats -> Ledger(n, "Indirect Expenses")

                else -> Ledger(n, "Sundry Debtors")
            }
        }
    }

    /** XML-escapes text and drops characters XML 1.0 forbids (control codes pasted from chats), which Tally would reject. */
    private fun x(s: String) = s.filter {
        it == '\t' || it == '\n' || it == '\r' ||
            (it >= ' ' && it != '\uFFFE' && it != '\uFFFF')
    }
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")
    private val day = SimpleDateFormat("yyyyMMdd", Locale.US)
    private fun amt(v: Double) = String.format(Locale.US, "%.2f", v)

    private fun envelope(report: String, body: String) =
        "<ENVELOPE>\n<HEADER><TALLYREQUEST>Import Data</TALLYREQUEST></HEADER>\n<BODY><IMPORTDATA>\n" +
            "<REQUESTDESC><REPORTNAME>$report</REPORTNAME></REQUESTDESC>\n<REQUESTDATA>\n$body</REQUESTDATA>\n</IMPORTDATA></BODY>\n</ENVELOPE>\n"

    fun mastersXml(ledgers: List<Ledger>): String = envelope(
        "All Masters",
        ledgers.joinToString("") { l ->
            "<TALLYMESSAGE xmlns:UDF=\"TallyUDF\"><LEDGER NAME=\"${x(l.name)}\" ACTION=\"Create\">" +
                "<NAME.LIST><NAME>${x(l.name)}</NAME></NAME.LIST><PARENT>${x(l.parent)}</PARENT>" +
                (if (l.billWise) "<ISBILLWISEON>Yes</ISBILLWISEON>" else "") +
                (
                    if (l.gstin.isNotBlank()) {
                        "<PARTYGSTIN>${x(l.gstin)}</PARTYGSTIN><GSTREGISTRATIONTYPE>Regular</GSTREGISTRATIONTYPE>"
                    } else {
                        ""
                    }
                    ) +
                (if (l.state.isNotBlank()) "<LEDSTATENAME>${x(l.state)}</LEDSTATENAME>" else "") +
                "</LEDGER></TALLYMESSAGE>\n"
        },
    )

    fun vouchersXml(vs: List<Voucher>): String = envelope(
        "Vouchers",
        vs.joinToString("") { v ->
            val lines = v.lines.joinToString("") { l ->
                "<ALLLEDGERENTRIES.LIST><LEDGERNAME>${x(l.ledger)}</LEDGERNAME>" +
                    "<ISDEEMEDPOSITIVE>${if (l.amount > 0) "Yes" else "No"}</ISDEEMEDPOSITIVE><AMOUNT>${amt(
                        -l.amount,
                    )}</AMOUNT></ALLLEDGERENTRIES.LIST>"
            }
            "<TALLYMESSAGE xmlns:UDF=\"TallyUDF\"><VOUCHER VCHTYPE=\"${x(v.type)}\" ACTION=\"Create\">" +
                "<DATE>${day.format(
                    Date(v.date),
                )}</DATE><VOUCHERTYPENAME>${x(v.type)}</VOUCHERTYPENAME><VOUCHERNUMBER>${x(v.number)}</VOUCHERNUMBER>" +
                (v.party?.let { "<PARTYLEDGERNAME>${x(it)}</PARTYLEDGERNAME>" } ?: "") +
                "<NARRATION>${x(
                    v.narration,
                )}</NARRATION><PERSISTEDVIEW>Accounting Voucher View</PERSISTEDVIEW>$lines</VOUCHER></TALLYMESSAGE>\n"
        },
    )
}

// ======================= e-Invoice (NIC IRP schema 1.1, bulk JSON) =======================

/**
 * Builds e-invoice JSON for B2B sales (parties with GSTIN) in the NIC format used by the
 * e-invoice portal's bulk upload / offline tool and by GST software providers.
 * Getting the IRN and signed QR directly from the app needs a GSP / IRP API account.
 */
object EInvoice {
    private val UQC = mapOf(
        "PCS" to "PCS", "NOS" to "NOS", "BOX" to "BOX", "KG" to "KGS", "GM" to "GMS", "LTR" to "LTR", "ML" to "MLT",
        "MTR" to "MTR",
        "FT" to "OTH", "DOZ" to "DOZ", "PKT" to "PAC", "BAG" to "BAG", "SET" to "SET", "PAIR" to "PRS", "ROLL" to "ROL",
        "BTL" to "BTL",
        "CTN" to "CTN", "TON" to "TON", "STRIP" to "OTH",
    )
    private val dmy = SimpleDateFormat("dd/MM/yyyy", Locale.US)

    fun uqc(unit: String): String = UQC[unit.uppercase()] ?: "OTH"

    fun stateCode(state: String, gstin: String = ""): String =
        gstin.take(2).takeIf { it.length == 2 && it.all(Char::isDigit) }
            ?: GST_STATE_CODES.entries.firstOrNull { it.key.equals(state, true) }?.value
            ?: ""

    /**
     * Text as the portal takes it (G2): no double quote or backslash (a quote mark becomes ″, as in 12″) and at most
     * [max] characters.
     */
    private fun text(s: String, max: Int): String = s.replace('"', '″').replace('\\', '/').trim().take(max)

    /** Problems that would stop the portal accepting the invoice (empty = ready). */
    fun problems(shop: ShopQueries, e: Entry): List<String> {
        val s = shop.settings
        val p = shop.party(e.partyId)
        val out = mutableListOf<String>()
        if (s.gstin.length != 15) out += "Your GSTIN (Bill Settings)"
        if (s.pincode.length != 6) out += "Your pincode (Bill Settings)"
        if (p == null || p.gstin.length != 15) out += "Party GSTIN"
        if (p != null && p.pincode.length != 6) out += "Party pincode (${p.name})"
        // The portal needs at least 3 letters in names and places.
        if (s.businessName.trim().length < 3) out += "Your business name (at least 3 letters)"
        if (s.city.ifBlank { s.state }.trim().length < 3) out += "Your city (Bill Settings)"
        if (p != null && p.name.trim().length < 3) out += "Party name (at least 3 letters)"
        e.lines.filter { it.name.trim().length < 3 }.forEach { out += "Item name ${it.name} (at least 3 letters)" }
        e.lines.filter { shop.lineHsn(it).length < 4 }.forEach { out += "HSN code for ${it.name}" }
        if (e.numberStr.length > BillNumbers.MAX_LENGTH) out += "Bill number ${e.numberStr} (over 16 characters)"
        return out
    }

    fun invoice(shop: ShopQueries, e: Entry): JSONObject {
        val s = shop.settings
        val p = requireNotNull(shop.party(e.partyId)) { "An e-invoice needs a party (${e.numberStr})" }
        val sellerSt = stateCode(s.state, s.gstin)
        val buyerSt = stateCode(p.state, p.gstin)
        val items = JSONArray()
        var cg = 0.0
        var sg = 0.0
        var ig = 0.0
        e.lines.forEachIndexed { i, l ->
            val tot = r2(l.gross.rupees())
            val disc = r2(l.gross.rupees() - l.amount.rupees())
            val ass = r2(l.amount.rupees())
            val igst = if (e.igst) r2(l.tax.rupees()) else 0.0
            // CGST and SGST add up to the line's tax exactly (an odd paisa goes to SGST), as on the bill (G1).
            val (cgst, sgst) = if (e.igst) 0.0 to 0.0 else gstHalves(l.tax.rupees())
            ig += igst
            cg += cgst
            sg += sgst
            items.put(
                JSONObject()
                    .put("SlNo", "${i + 1}").put("PrdDesc", text(l.name, 300)).put("IsServc", "N")
                    .put("HsnCd", shop.lineHsn(l))
                    .put("Qty", r2(l.qty))
                    // Free scheme pieces: only when there are some (the field is optional).
                    .apply { if (l.free > 0) put("FreeQty", r2(l.free)) }
                    .put("Unit", UQC[l.unit.uppercase()] ?: "OTH").put("UnitPrice", r2(l.price))
                    .put("TotAmt", tot).put("Discount", disc).put("AssAmt", ass).put("GstRt", l.gst)
                    .put("IgstAmt", igst).put("CgstAmt", cgst).put("SgstAmt", sgst)
                    .put("CesRt", l.cess).put("CesAmt", r2(l.cessAmt.rupees()))
                    .put("TotItemVal", r2(ass + igst + cgst + sgst + r2(l.cessAmt.rupees()))),
            )
        }
        return JSONObject()
            .put("Version", "1.1")
            .put("TranDtls", JSONObject().put("TaxSch", "GST").put("SupTyp", "B2B"))
            .put(
                "DocDtls",
                JSONObject().put(
                    "Typ",
                    if (e.type == EntryType.SALES_RETURN) "CRN" else "INV",
                ).put("No", e.numberStr).put("Dt", dmy.format(Date(e.date))),
            )
            .put(
                "SellerDtls",
                JSONObject().put("Gstin", s.gstin).put("LglNm", text(s.businessName, 100))
                    .put("Addr1", text(s.address.ifBlank { s.city }, 100))
                    .put("Loc", text(s.city.ifBlank { s.state }, 50))
                    .put("Pin", s.pincode.toIntOrNull() ?: 0).put("Stcd", sellerSt),
            )
            .put(
                "BuyerDtls",
                JSONObject().put("Gstin", p.gstin).put("LglNm", text(p.name, 100)).put("Pos", buyerSt)
                    .put("Addr1", text(p.address.ifBlank { p.city }, 100))
                    .put("Loc", text(p.city.ifBlank { p.state }, 100))
                    .put("Pin", p.pincode.toIntOrNull() ?: 0).put("Stcd", buyerSt),
            )
            .put("ItemList", items)
            .put(
                "ValDtls",
                JSONObject().put(
                    "AssVal",
                    r2(e.subtotal.rupees()),
                ).put("CgstVal", r2(cg)).put("SgstVal", r2(sg)).put("IgstVal", r2(ig))
                    .put("CesVal", r2(e.cess.rupees())).put(
                        "Discount",
                        r2(e.discount.rupees()),
                    ).put("OthChrg", r2(e.charges.rupees())).put("RndOffAmt", r2(e.roundOff.rupees()))
                    .put("TotInvVal", r2(e.billTotal.rupees())),
            )
    }

    /** B2B sales and sales returns in the range: those ready to file, and the ones missing details. */
    fun build(shop: ShopQueries, range: LongRange): Pair<JSONArray, List<Pair<Entry, List<String>>>> {
        val list = shop.entries.filter {
            (it.type == EntryType.SALE || it.type == EntryType.SALES_RETURN) &&
                it.date in range &&
                shop.party(it.partyId)?.gstin?.isNotBlank() == true
        }
            .sortedBy { it.date }
        val arr = JSONArray()
        val bad = mutableListOf<Pair<Entry, List<String>>>()
        list.forEach { e ->
            val pr = problems(shop, e)
            if (pr.isEmpty()) arr.put(invoice(shop, e)) else bad += e to pr
        }
        return arr to bad
    }
}

// ======================= e-Way Bill (NIC bulk upload JSON) =======================

/**
 * E-way bills for sales of goods worth more than ₹50,000, in the JSON format of the e-way bill portal's
 * bulk generation tool (ewaybillgst.gov.in → e-Way Bill → Generate Bulk). Upload it there to get the EWB numbers.
 */
object EWayBill {
    private val dmy = SimpleDateFormat("dd/MM/yyyy", Locale.US)
    const val LIMIT = 50_000.0

    fun problems(shop: ShopQueries, e: Entry): List<String> {
        val s = shop.settings
        val p = shop.party(e.partyId)
        val out = mutableListOf<String>()
        if (s.gstin.length != 15) out += "Your GSTIN (Bill Settings)"
        if (s.pincode.length != 6) out += "Your pincode (Bill Settings)"
        if (p == null) {
            out += "Party"
        } else {
            if (p.pincode.length != 6) out += "Party pincode (${p.name})"
            if (p.state.isBlank() && p.gstin.length != 15) out += "Party state (${p.name})"
        }
        if (e.distanceKm <= 0) out += "Distance in km"
        if (e.vehicleNo.isBlank()) out += "Vehicle no."
        e.lines.filter { shop.lineHsn(it).length < 4 }.forEach { out += "HSN code for ${it.name}" }
        if (e.numberStr.length > BillNumbers.MAX_LENGTH) out += "Bill number ${e.numberStr} (over 16 characters)"
        return out
    }

    fun bill(shop: ShopQueries, e: Entry): JSONObject {
        val s = shop.settings
        val p = requireNotNull(shop.party(e.partyId)) { "An e-way bill needs a party (${e.numberStr})" }
        val from = EInvoice.stateCode(s.state, s.gstin).toIntOrNull() ?: 0
        val to = EInvoice.stateCode(p.state, p.gstin).toIntOrNull() ?: 0
        val (cgst, sgst) = if (e.igst) 0.0 to 0.0 else gstHalves(e.tax.rupees())
        val items = JSONArray()
        e.lines.forEachIndexed { i, l ->
            items.put(
                JSONObject().put("itemNo", i + 1).put("productName", l.name).put("productDesc", l.name)
                    .put(
                        "hsnCode",
                        shop.lineHsn(l).toLongOrNull() ?: 0,
                    ).put("quantity", r2(l.moved)).put("qtyUnit", EInvoice.uqc(l.unit))
                    .put("taxableAmount", r2(l.amount.rupees()))
                    .put("sgstRate", if (e.igst) 0.0 else l.gst / 2).put("cgstRate", if (e.igst) 0.0 else l.gst / 2)
                    .put("igstRate", if (e.igst) l.gst else 0.0).put("cessRate", l.cess).put("cessNonAdvol", 0),
            )
        }
        return JSONObject()
            .put("userGstin", s.gstin).put("supplyType", "O").put("subSupplyType", 1).put("subSupplyDesc", "")
            .put(
                "docType",
                if (e.tax > Paise.ZERO && !s.composition) "INV" else "BIL",
            ).put("docNo", e.numberStr).put("docDate", dmy.format(Date(e.date)))
            .put("transType", 1)
            .put(
                "fromGstin",
                s.gstin,
            ).put("fromTrdName", s.businessName).put("fromAddr1", s.address.take(120)).put("fromAddr2", "")
            .put("fromPlace", s.city.ifBlank { s.state }).put("fromPincode", s.pincode.toIntOrNull() ?: 0)
            .put("fromStateCode", from).put("actFromStateCode", from)
            .put(
                "toGstin",
                p.gstin.ifBlank {
                    "URP"
                },
            ).put("toTrdName", p.name).put("toAddr1", p.shipAddress.ifBlank { p.address }.take(120)).put("toAddr2", "")
            .put("toPlace", p.city.ifBlank { p.state }).put("toPincode", p.pincode.toIntOrNull() ?: 0)
            .put("toStateCode", to).put("actToStateCode", to)
            .put("totalValue", r2(e.subtotal.rupees())).put("cgstValue", cgst).put("sgstValue", sgst)
            .put(
                "igstValue",
                if (e.igst) r2(e.tax.rupees()) else 0.0,
            ).put("cessValue", r2(e.cess.rupees())).put("cessNonAdvolValue", 0)
            .put(
                "otherValue",
                r2((e.charges - e.discount + e.roundOff).rupees()),
            ).put("totInvValue", r2(e.billTotal.rupees()))
            .put("transMode", 1).put("transDistance", e.distanceKm).put("transporterName", "").put("transporterId", "")
            .put(
                "transDocNo",
                "",
            ).put("transDocDate", "").put("vehicleNo", e.vehicleNo.replace(" ", "").uppercase()).put("vehicleType", "R")
            .put("itemList", items)
    }

    /** Sales over ₹50,000 in the range: the portal file, and bills missing details. */
    fun build(shop: ShopQueries, range: LongRange): Pair<JSONObject, List<Pair<Entry, List<String>>>> {
        val list = shop.entries.filter {
            it.type == EntryType.SALE && it.date in range && it.billTotal >= Paise.of(LIMIT)
        }.sortedBy { it.date }
        val arr = JSONArray()
        val bad = mutableListOf<Pair<Entry, List<String>>>()
        list.forEach { e ->
            val pr = problems(shop, e)
            if (pr.isEmpty()) arr.put(bill(shop, e)) else bad += e to pr
        }
        return JSONObject().put("version", "1.0.0621").put("billLists", arr) to bad
    }
}

// ======================= Composition scheme (CMP-08) =======================

object Composition {
    data class Summary(val turnover: Double, val rate: Double, val tax: Double)

    /** Quarterly CMP-08 figures: outward turnover (sales minus returns) × composition rate, half CGST and half SGST. */
    fun summary(shop: ShopQueries, range: LongRange): Summary {
        val list = shop.entries.filter { it.date in range }
        val turnover =
            list.filter { it.type == EntryType.SALE }.sumOf { (it.subtotal - it.discount + it.charges).rupees() } -
                list.filter {
                    it.type == EntryType.SALES_RETURN
                }.sumOf { (it.subtotal - it.discount + it.charges).rupees() }
        val rate = shop.settings.compositionRate
        return Summary(turnover, rate, turnover * rate / 100.0)
    }
}
