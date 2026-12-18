package com.stockbook.app.util

import android.content.Context
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Paise
import com.stockbook.app.data.PartyType
import com.stockbook.app.data.TaxAtSource
import com.stockbook.app.data.ledger.ShopQueries
import java.io.File
import kotlin.math.abs

data class Report(
    val title: String,
    val subtitle: String,
    val headers: List<String>,
    val weights: List<Float>,
    /** Columns at index >= rightFrom are right-aligned (numbers). */
    val rightFrom: Int,
    val rows: List<List<String>>,
    val footer: List<String>? = null,
    /** Rows that are subtotals (e.g. gross profit), shown in bold. */
    val strong: Set<Int> = emptySet(),
)

/** A report: its [key], title and one-line description, whether it uses a period, and its [group] on the list. */
data class ReportKind(
    val key: String,
    val title: String,
    val description: String,
    val usesPeriod: Boolean,
    val group: String = "",
) {
    /** On the Reports list for this shop: the TDS / TCS register only where TDS or TCS is in use (F6). */
    fun shownFor(shop: ShopQueries): Boolean = key != "tdstcs" || shop.settings.taxAtSource ||
        shop.entries.any { it.tdsAmount.isPositive || it.tcsAmount.isPositive }
}

/** The groups of the Reports list, in the order shown. */
val REPORT_GROUPS = listOf("Sales & profit", "Parties", "Stock", "Money", "GST")

val REPORT_KINDS = listOf(
    ReportKind("stock", "Stock Summary", "Remaining stock & stock value of every item", false, "Stock"),
    ReportKind("low", "Low Stock Items", "Items at or below their low-stock level", false, "Stock"),
    ReportKind("reorder", "Reorder Suggestions", "What to buy now, from the last 30 days of sales", false, "Stock"),
    ReportKind("serials", "Serial No. / IMEI Stock", "Pieces in stock by serial number", false, "Stock"),
    ReportKind("flow", "Stock In / Out Report", "Opening, in, out and closing stock per item", true, "Stock"),
    ReportKind(
        "itemwise",
        "Item-wise Sales & Purchase",
        "Quantity and amount bought and sold per item",
        true,
        "Sales & profit",
    ),
    ReportKind("profit", "Item-wise Profit", "Sales vs average purchase cost per item", true, "Sales & profit"),
    ReportKind("daybook", "Day Book / All Entries", "Every entry in the selected period", true, "Sales & profit"),
    ReportKind("partywise", "Party-wise Report", "Sales, purchases and payments per party", true, "Parties"),
    ReportKind("balances", "Party Balances", "Total to receive and to pay", false, "Parties"),
    ReportKind("groups", "Party Group Report", "Sales, money received and dues per party group", true, "Parties"),
    ReportKind("overdue", "Overdue Bills", "Unpaid sale bills past their due date", false, "Parties"),
    ReportKind("expiry", "Expiry Report", "Batches expired or expiring in the next 90 days", false, "Stock"),
    ReportKind("pnl", "Profit & Loss", "Sales, cost of goods, expenses and net profit", true, "Sales & profit"),
    ReportKind("expenses", "Expense Report", "Expenses by category", true, "Money"),
    ReportKind("cashbook", "Cash & Bank Book", "Every money in / out with running balance", true, "Money"),
    ReportKind("tdstcs", "TDS / TCS Register", "Tax kept back or collected at source, bill by bill", true, "Money"),
    ReportKind("gstr1", "GST Sales Register (GSTR-1)", "Invoice-wise taxable value and GST on sales", true, "GST"),
    ReportKind("gstpurchase", "GST Purchase Register", "Bill-wise GST on purchases (input tax credit)", true, "GST"),
    ReportKind("hsn", "HSN Summary", "HSN-wise quantity, taxable value and tax on sales", true, "GST"),
    ReportKind("gstr3b", "GSTR-3B Summary", "Output tax, input tax credit and net GST payable", true, "GST"),
)

fun f2(v: Double) = inr(v)

/** What every report is made from: the current store's items and bills, and the period asked for. */
private class ReportScope(val shop: ShopQueries, val range: LongRange, val rangeLabel: String) {
    val store = shop.currentStore
    val items = shop.storeItems().sortedBy { it.name.lowercase() }
    val all = shop.storeEntries()
    val inRange = all.filter { it.date in range }
    val stock by lazy { shop.stockMap() }
    val avg by lazy { shop.avgCostMap() }
    val sub = "${store.name}  •  $rangeLabel"
}

private fun HashMap<String, Double>.add(id: String, qty: Double) {
    this[id] = (this[id] ?: 0.0) + qty
}

/** How each report in [REPORT_KINDS] is made, by its key. */
private val BUILDERS: Map<String, ReportScope.() -> Report> = mapOf(
    "stock" to ReportScope::stockReport,
    "reorder" to ReportScope::reorderReport,
    "serials" to ReportScope::serialsReport,
    "low" to ReportScope::lowReport,
    "flow" to ReportScope::flowReport,
    "itemwise" to ReportScope::itemwiseReport,
    "profit" to ReportScope::profitReport,
    "daybook" to ReportScope::daybookReport,
    "partywise" to ReportScope::partywiseReport,
    "groups" to { groupReport(shop, inRange, sub) },
    "balances" to ReportScope::balancesReport,
    "expiry" to ReportScope::expiryReport,
    "overdue" to ReportScope::overdueReport,
    "pnl" to ReportScope::pnlReport,
    "expenses" to ReportScope::expensesReport,
    "cashbook" to ReportScope::cashbookReport,
    "tdstcs" to ReportScope::atSourceReport,
    "gstr1" to { gstRegister(sale = true) },
    "gstpurchase" to { gstRegister(sale = false) },
    "hsn" to ReportScope::hsnReport,
    "gstr3b" to ReportScope::gstr3bReport,
)

fun buildReport(shop: ShopQueries, key: String, range: LongRange, rangeLabel: String): Report =
    BUILDERS[key]?.invoke(ReportScope(shop, range, rangeLabel))
        ?: Report("Unknown", "", listOf(""), listOf(1f), 1, emptyList())

private fun ReportScope.stockReport(): Report {
    // Stock in different units can't be added up (12 KG + 30 PCS is not 42): the total is per unit.
    val byUnit = linkedMapOf<String, Double>()
    var tv = 0.0
    var ts = 0.0
    // The owner's own item fields (Settings → Custom fields) as columns after the category.
    val defs = shop.settings.fieldsOf(com.stockbook.app.data.FieldKind.ITEM)
    val rows = items.map { i ->
        val s = stock[i.id] ?: 0.0
        val v = stockInHand(s) * (avg[i.id] ?: 0.0)
        val sv = stockInHand(s) * i.salePrice
        byUnit[i.unit] = (byUnit[i.unit] ?: 0.0) + s
        tv += v
        ts += sv
        listOf(
            i.name,
            shop.category(i.categoryId)?.name ?: "-",
        ) + defs.map { i.fields[it.id] ?: "" } + listOf(
            "${s.q()} ${i.unit}",
            f2(avg[i.id] ?: 0.0),
            f2(v),
            f2(sv),
        )
    }
    return Report(
        "Stock Summary",
        "${store.name}  •  As of ${shop.now().dateStr()}",
        listOf("Item", "Category") + defs.map {
            it.name
        } + listOf("Stock", "Avg Cost", "Stock Value", "Sale Value"),
        listOf(3f, 1.6f) + defs.map { 1.4f } + listOf(1.4f, 1.2f, 1.5f, 1.5f),
        2 + defs.size,
        rows,
        listOf(tn(items.size, "Total ({0} item)", "Total ({0} items)"), "") + defs.map { "" } +
            listOf(unitTotal(byUnit), "", f2(tv), f2(ts)),
    )
}

/**
 * A quantity total that means something: "1,388 PCS" when every item counts in the same unit, "112 KG + 1,276 PCS"
 * for two units, and "-" for more (the value columns carry the total then).
 */
internal fun unitTotal(byUnit: Map<String, Double>): String = when {
    byUnit.isEmpty() -> ""
    byUnit.size <= 2 -> byUnit.entries.joinToString(" + ") { (unit, q) -> "${q.q()} $unit" }
    else -> "-"
}

private fun ReportScope.reorderReport(): Report {
    val rows = shop.reorderList().map { r ->
        listOf(
            r.item.name,
            "${r.stock.q()} ${r.item.unit}",
            r.soldPerDay.let {
                if (it > 0) {
                    "%.1f".format(it)
                } else {
                    "-"
                }
            },
            if (r.daysLeft == Double.MAX_VALUE) "-" else "%.0f".format(r.daysLeft),
            "${r.suggest.q()} ${r.item.unit}",
        )
    }
    return Report(
        "Reorder Suggestions",
        store.name + "  •  enough for 30 days",
        listOf("Item", "Stock", "Sold / day", "Days left", "Buy"),
        listOf(3f, 1.4f, 1.1f, 1.1f, 1.4f),
        1,
        rows,
        listOf(tn(rows.size, "{0} item", "{0} items"), "", "", "", ""),
    )
}

private fun ReportScope.serialsReport(): Report {
    val rows = items.filter {
        it.trackSerial
    }.flatMap { i -> shop.serialsInStock(i.id).map { listOf(i.name, it) } }
    return Report(
        "Serial No. / IMEI Stock",
        store.name,
        listOf("Item", "Serial No. / IMEI"),
        listOf(2.5f, 2.5f),
        2,
        rows,
        listOf(tn(rows.size, "{0} piece", "{0} pieces"), ""),
    )
}

private fun ReportScope.lowReport(): Report {
    val rows = items.filter { (stock[it.id] ?: 0.0) <= it.lowStock }
        .map {
            listOf(
                it.name,
                shop.category(it.categoryId)?.name ?: "-",
                "${(stock[it.id] ?: 0.0).q()} ${it.unit}",
                "${it.lowStock.q()} ${it.unit}",
            )
        }
    return Report(
        "Low Stock Items",
        store.name,
        listOf("Item", "Category", "Stock", "Low Stock Level"),
        listOf(3f, 2f, 1.5f, 1.5f),
        2,
        rows,
        listOf(tn(rows.size, "{0} item", "{0} items"), "", "", ""),
    )
}

private fun ReportScope.flowReport(): Report {
    // One walk over the bills, adding up per item (not one walk per item).
    val openBy = HashMap<String, Double>()
    val inBy = HashMap<String, Double>()
    val outBy = HashMap<String, Double>()
    all.filter { it.type.stockSign != 0 && it.date <= range.last }.forEach { e ->
        val sign = e.type.stockSign
        e.lines.forEach { l ->
            when {
                e.date < range.first -> openBy.add(l.itemId, sign * l.moved)
                sign > 0 -> inBy.add(l.itemId, l.moved)
                else -> outBy.add(l.itemId, l.moved)
            }
        }
    }
    val rows = items.map { i ->
        val open = i.openingStock + (openBy[i.id] ?: 0.0)
        val inQ = inBy[i.id] ?: 0.0
        val outQ = outBy[i.id] ?: 0.0
        listOf(i.name, i.unit, open.q(), inQ.q(), outQ.q(), (open + inQ - outQ).q())
    }
    return Report(
        "Stock In / Out Report",
        sub,
        listOf("Item", "Unit", "Opening", "In", "Out", "Closing"),
        listOf(3f, 1f, 1.3f, 1.2f, 1.2f, 1.3f),
        2,
        rows,
    )
}

private fun ReportScope.itemwiseReport(): Report {
    var tp = 0.0
    var ts = 0.0
    class Sums {
        var pq = 0.0
        var pa = 0.0
        var sq = 0.0
        var sa = 0.0
    }
    val by = HashMap<String, Sums>()
    inRange.forEach { e ->
        val (bought, sign) = when (e.type) {
            EntryType.PURCHASE -> true to 1.0
            EntryType.PURCHASE_RETURN -> true to -1.0
            EntryType.SALE -> false to 1.0
            EntryType.SALES_RETURN -> false to -1.0
            else -> return@forEach
        }
        e.lines.forEach { l ->
            val sums = by.getOrPut(l.itemId) { Sums() }
            val amount = sign * (l.amount.rupees() + l.tax.rupees())
            if (bought) {
                sums.pq += sign * l.moved
                sums.pa += amount
            } else {
                sums.sq += sign * l.moved
                sums.sa += amount
            }
        }
    }
    val rows = items.mapNotNull { i ->
        val t = by[i.id] ?: Sums()
        if (t.pq == 0.0 && t.sq == 0.0) {
            null
        } else {
            tp += t.pa
            ts += t.sa
            listOf(i.name, "${t.pq.q()} ${i.unit}", f2(t.pa), "${t.sq.q()} ${i.unit}", f2(t.sa))
        }
    }
    return Report(
        "Item-wise Sales & Purchase",
        sub,
        listOf("Item", "Purchase Qty", "Purchase Amt", "Sales Qty", "Sales Amt"),
        listOf(3f, 1.4f, 1.5f, 1.4f, 1.5f),
        1,
        rows,
        listOf("Total", "", f2(tp), "", f2(ts)),
    )
}

private fun ReportScope.profitReport(): Report {
    var tSales = 0.0
    var tCost = 0.0
    val qtyBy = HashMap<String, Double>()
    val amtBy = HashMap<String, Double>()
    inRange.forEach { e ->
        val sign = when (e.type) {
            EntryType.SALE -> 1.0
            EntryType.SALES_RETURN -> -1.0
            else -> return@forEach
        }
        e.lines.forEach { l ->
            qtyBy[l.itemId] = (qtyBy[l.itemId] ?: 0.0) + sign * l.moved
            amtBy[l.itemId] = (amtBy[l.itemId] ?: 0.0) + sign * l.amount.rupees()
        }
    }
    val rows = items.mapNotNull { i ->
        val q = qtyBy[i.id] ?: 0.0
        val amt = amtBy[i.id] ?: 0.0
        if (q == 0.0) {
            null
        } else {
            val cost = q * (avg[i.id] ?: 0.0)
            tSales += amt
            tCost += cost
            listOf(i.name, "${q.q()} ${i.unit}", f2(amt), f2(cost), f2(amt - cost))
        }
    }
    // Net of returns, the same way shop.profit() and the dashboard count it.
    val discounts = inRange.filter { it.type == EntryType.SALE }.sumOf { it.discount.rupees() } -
        inRange.filter { it.type == EntryType.SALES_RETURN }.sumOf { it.discount.rupees() }
    return Report(
        "Item-wise Profit",
        "$sub  •  Cost = average purchase price",
        listOf("Item", "Sold Qty", "Sales (excl. tax)", "Cost", "Profit"),
        listOf(3f, 1.3f, 1.6f, 1.5f, 1.5f),
        1,
        rows,
        listOf(
            t("Total (after {0} discount)", f2(discounts)),
            "",
            f2(tSales),
            f2(tCost),
            f2(tSales - tCost - discounts),
        ),
    )
}

private fun ReportScope.daybookReport(): Report {
    val list = inRange.sortedByDescending { it.date }
    val rows = list.map { e ->
        listOf(
            e.date.dateStr(),
            e.numberStr,
            e.type.label,
            shop.party(e.partyId)?.name ?: e.otherStoreId?.let { shop.store(it)?.name } ?: "-",
            if (e.type.noItems) "-" else e.totalQty.q(),
            f2(e.amount.rupees()),
        )
    }
    val sales = list.filter { it.type == EntryType.SALE }.sumOf { it.billTotal.rupees() }
    val purch = list.filter { it.type == EntryType.PURCHASE }.sumOf { it.billTotal.rupees() }
    return Report(
        "Day Book",
        sub,
        listOf("Date", "No.", "Type", "Party / Store", "Qty", "Amount"),
        listOf(1.5f, 1.1f, 1.5f, 2.6f, 0.9f, 1.4f),
        4,
        rows,
        listOf(
            tn(list.size, "{0} entry", "{0} entries"),
            "",
            "",
            t("Sales {0} | Purchase {1}", f2(sales), f2(purch)),
            "",
            "",
        ),
    )
}

private fun ReportScope.partywiseReport(): Report {
    val byParty = inRange.groupBy { it.partyId }
    val rows = shop.parties.sortedBy { it.name.lowercase() }.mapNotNull { p ->
        val pe = byParty[p.id] ?: emptyList()
        if (pe.isEmpty()) {
            null
        } else {
            val s =
                pe.filter { it.type == EntryType.SALE }.sumOf { it.billTotal.rupees() } -
                    pe.filter { it.type == EntryType.SALES_RETURN }.sumOf { it.billTotal.rupees() }
            val pu =
                pe.filter { it.type == EntryType.PURCHASE }.sumOf { it.billTotal.rupees() } -
                    pe.filter { it.type == EntryType.PURCHASE_RETURN }.sumOf { it.billTotal.rupees() }
            val rec = pe.filter { it.type.partySign > 0 }.sumOf { it.paid.rupees() }
            val paid = pe.filter { it.type.partySign < 0 }.sumOf { it.paid.rupees() }
            listOf(p.name, f2(s), f2(pu), f2(rec), f2(paid), balanceLabel(shop.partyBalance(p)))
        }
    }
    return Report(
        "Party-wise Report",
        sub,
        listOf("Party", "Sales", "Purchase", "Received", "Paid", "Balance Now"),
        listOf(2.4f, 1.3f, 1.3f, 1.3f, 1.3f, 2f),
        1,
        rows,
    )
}

private fun ReportScope.balancesReport(): Report {
    val bal = shop.partyBalances()
    val list = shop.parties.sortedBy { it.name.lowercase() }
    val rec = bal.values.filter { it > 0 }.sum()
    val pay = -bal.values.filter { it < 0 }.sum()
    val rows = list.map { p ->
        val b = bal[p.id] ?: 0.0
        listOf(p.name, p.type.label, p.phone, if (b > 0) f2(b) else "", if (b < 0) f2(-b) else "")
    }
    return Report(
        "Party Balances",
        "As of ${shop.now().dateStr()}",
        listOf("Party", "Type", "Phone", "To Receive", "To Pay"),
        listOf(2.8f, 1.2f, 1.6f, 1.5f, 1.5f),
        3,
        rows,
        listOf("Total", "", "", f2(rec), f2(pay)),
    )
}

private fun ReportScope.expiryReport(): Report {
    val now = shop.now()
    val rows = shop.expiringBatches(90).map { (i, b) ->
        val days = Math.floorDiv(b.expiry - startOfDay(now), 86_400_000L)
        listOf(
            i.name,
            b.name.ifBlank { "-" },
            b.expiry.dateStr(),
            if (days < 0) "Expired" else "$days days",
            "${b.qty.q()} ${i.unit}",
            f2(b.qty * (avg[i.id] ?: 0.0)),
        )
    }
    return Report(
        "Expiry Report",
        "${store.name}  •  Expired and expiring within 90 days",
        listOf("Item", "Batch", "Expiry", "Left", "Qty", "Value"),
        listOf(2.8f, 1.2f, 1.4f, 1.1f, 1.2f, 1.3f),
        4,
        rows,
        listOf(
            tn(rows.size, "{0} batch", "{0} batches"),
            "",
            "",
            "",
            "",
            f2(
                shop.expiringBatches(90).sumOf { (i, b) ->
                    b.qty *
                        (avg[i.id] ?: 0.0)
                },
            ),
        ),
    )
}

private fun ReportScope.overdueReport(): Report {
    val now = shop.now()
    var total = 0.0
    val rows = shop.parties.filter { it.type == PartyType.CUSTOMER }
        .sortedBy { it.name.lowercase() }.flatMap { p ->
            shop.outstandingBills(p).filter { (b, _) -> b.dueDate in 1 until startOfDay(now) }.map { (b, o) ->
                total += o
                val days = ((now - b.dueDate) / 86_400_000L)
                listOf(p.name, b.numberStr, b.date.dateStr(), b.dueDate.dateStr(), "$days", f2(o))
            }
        }
    return Report(
        "Overdue Bills",
        "As of ${now.dateStr()}  •  Set credit days on a party to get due dates",
        listOf("Party", "Bill", "Bill Date", "Due Date", "Days Late", "Outstanding"),
        listOf(2.4f, 1f, 1.4f, 1.4f, 0.9f, 1.4f),
        4,
        rows,
        listOf(tn(rows.size, "{0} bill", "{0} bills"), "", "", "", "", f2(total)),
    )
}

private fun ReportScope.pnlReport(): Report {
    val f = PnlFigures.of(inRange, avg)
    val rows = mutableListOf<List<String>>()
    rows += listOf("Sales (excl. GST)", f2(f.sales))
    // "Less:" already says the amount is taken away, so it is shown without a minus as well (as on Accounts).
    rows += listOf("Less: Sales Returns", f2(f.salesReturns))
    rows += listOf("Less: Cost of Goods Sold (avg. cost)", f2(f.costOfGoods))
    rows += listOf("GROSS PROFIT", f2(f.gross))
    f.income.forEach { (c, v) -> rows += listOf(t("Add: {0}", t(c)), f2(v)) }
    f.expenses.forEach { (c, v) -> rows += listOf(t("Less: {0}", t(c)), f2(v)) }
    return Report(
        "Profit & Loss",
        sub,
        listOf("Particulars", "Amount"),
        listOf(4f, 1.6f),
        1,
        rows,
        listOf(if (f.net >= 0) "NET PROFIT" else "NET LOSS", f2(abs(f.net))),
        strong = setOf(3),
    )
}

private fun ReportScope.expensesReport(): Report {
    val exp = inRange.filter { it.type == EntryType.EXPENSE }
    val total = exp.sumOf { it.paid.rupees() }
    val rows = exp.groupBy { it.category.ifBlank { "Other" } }.map { (c, l) ->
        val s = l.sumOf { it.paid.rupees() }
        listOf(c, "${l.size}", if (total > 0) "%.1f%%".format(s * 100 / total) else "-", f2(s))
    }.sortedByDescending { num(it[3]) }
    return Report(
        "Expense Report",
        sub,
        listOf("Category", "Entries", "Share", "Amount"),
        listOf(3f, 1f, 1f, 1.6f),
        1,
        rows,
        listOf("Total", "${exp.size}", "", f2(total)),
    )
}

private fun ReportScope.cashbookReport(): Report {
    val accounts = shop.accounts.filter { it.type.isMoney }
    val ids = accounts.map { it.id }
    val before = shop.entries.filter { it.date < range.first }
    var run = accounts.sumOf { a -> a.openingBalance.rupees() + before.sumOf { shop.accountDelta(it, a.id) } }
    val rows = mutableListOf(listOf("", "", "Opening balance", "", "", "", f2(run)))
    shop.entries.filter { it.date in range }.sortedBy { it.date }.forEach { e ->
        ids.forEach { aid ->
            val d = shop.accountDelta(e, aid)
            if (d != 0.0) {
                run += d
                rows += listOf(
                    e.date.dateStr(),
                    e.numberStr,
                    e.type.label +
                        (
                            (
                                shop.party(e.partyId)?.name ?: e.category.ifBlank {
                                    null
                                }?.let(::t)
                                )?.let { " – $it" } ?: ""
                            ),
                    shop.account(aid)?.name ?: "",
                    if (d > 0) f2(d) else "",
                    if (d < 0) f2(-d) else "",
                    f2(run),
                )
            }
        }
    }
    return Report(
        "Cash & Bank Book",
        "All stores  •  $rangeLabel",
        listOf("Date", "No.", "Particulars", "Account", "In", "Out", "Balance"),
        listOf(1.4f, 0.9f, 2.6f, 1.4f, 1.1f, 1.1f, 1.3f),
        4,
        rows,
        listOf("", "", "Closing balance", "", "", "", f2(run)),
    )
}

private fun ReportScope.gstRegister(sale: Boolean): Report {
    val types = if (sale) {
        listOf(EntryType.SALE, EntryType.SALES_RETURN)
    } else {
        listOf(EntryType.PURCHASE, EntryType.PURCHASE_RETURN)
    }
    val list = inRange.filter { it.type in types }.sortedBy { it.date }
    var tv = 0.0
    var ti = 0.0
    var tc = 0.0
    var ts = 0.0
    var tt = 0.0
    val rows = list.map { e ->
        val sign = if (e.type == types[1]) -1.0 else 1.0
        val p = shop.party(e.partyId)
        val taxable = sign * e.subtotal.rupees()
        val tax = sign * e.tax.rupees()
        val ig = if (e.igst) tax else 0.0
        val (cg, sg) = if (e.igst) 0.0 to 0.0 else com.stockbook.app.data.gstHalves(tax)
        tv += taxable
        ti += ig
        tc += cg
        ts += sg
        tt += sign * e.billTotal.rupees()
        listOf(
            e.date.dateStr(), e.numberStr, p?.name ?: "Cash",
            p?.gstin?.ifBlank { null } ?: if (sale) "B2C" else "-",
            f2(taxable), f2(ig), f2(cg), f2(sg), f2(sign * e.billTotal.rupees()),
        )
    }
    return Report(
        if (sale) "GST Sales Register (GSTR-1)" else "GST Purchase Register",
        sub,
        listOf("Date", "No.", "Party", "GSTIN", "Taxable", "IGST", "CGST", "SGST", "Total"),
        listOf(1.3f, 0.9f, 1.8f, 1.8f, 1.2f, 1f, 1f, 1f, 1.2f),
        4,
        rows,
        listOf(tn(rows.size, "{0} bill", "{0} bills"), "", "", "", f2(tv), f2(ti), f2(tc), f2(ts), f2(tt)),
    )
}

private fun ReportScope.hsnReport(): Report {
    data class H(
        var qty: Double = 0.0,
        var taxable: Double = 0.0,
        var tax: Double = 0.0,
        var rate: Double = 0.0,
        var unit: String = "",
    )
    val m = sortedMapOf<String, H>()
    inRange.filter { it.type == EntryType.SALE || it.type == EntryType.SALES_RETURN }.forEach { e ->
        val sign = if (e.type == EntryType.SALES_RETURN) -1.0 else 1.0
        e.lines.forEach { l ->
            val hsn = shop.lineHsn(l).ifBlank { null } ?: "No HSN"
            // One row per HSN, rate and unit: kilos and pieces of the same code can't be added together.
            val h = m.getOrPut("$hsn@${l.gst}@${l.unit}") { H(rate = l.gst, unit = l.unit) }
            h.qty += sign * l.qty
            h.taxable += sign * l.amount.rupees()
            h.tax += sign * l.tax.rupees()
        }
    }
    val rows = m.map { (k, h) ->
        listOf(
            k.substringBefore('@'),
            "${h.rate.q()}%",
            "${h.qty.q()} ${h.unit}",
            f2(h.taxable),
            f2(h.tax),
            f2(h.taxable + h.tax),
        )
    }
    return Report(
        "HSN Summary (Sales)",
        sub,
        listOf("HSN", "Rate", "Qty", "Taxable", "Tax", "Total"),
        listOf(1.6f, 0.9f, 1.4f, 1.5f, 1.3f, 1.5f),
        1,
        rows,
        listOf(
            "Total",
            "",
            "",
            f2(
                m.values.sumOf {
                    it.taxable
                },
            ),
            f2(m.values.sumOf { it.tax }),
            f2(
                m.values.sumOf {
                    it.taxable +
                        it.tax
                },
            ),
        ),
    )
}

/** The taxable value of a bill's lines with no GST and no cess: nil-rated or exempt goods (loose grain, dal, flour). */
private fun Entry.nilRated(): Double = lines.filter { it.gst == 0.0 && it.cess == 0.0 }.sumOf { it.amount.rupees() }

/**
 * GSTR-3B for checking. Sales split as the return asks: 3.1(a) taxable sales, 3.1(c) nil-rated and exempt sales
 * (a kirana's loose grain is most of its sales, so mixing them in overstated 3.1(a) many times over). Purchases split
 * the same way: input tax credit (4) on taxed purchases, nil-rated and exempt purchases (5) on their own.
 */
private fun ReportScope.gstr3bReport(): Report {
    fun tot(t: EntryType, f: (Entry) -> Double) = inRange.filter { it.type == t }.sumOf(f)
    fun net(t: EntryType, back: EntryType, f: (Entry) -> Double) = tot(t, f) - tot(back, f)
    fun igstOf(t: EntryType, back: EntryType) = net(t, back) { if (it.igst) it.tax.rupees() else 0.0 }
    val outNil = net(EntryType.SALE, EntryType.SALES_RETURN) { it.nilRated() }
    val outTaxable = net(EntryType.SALE, EntryType.SALES_RETURN) { it.subtotal.rupees() } - outNil
    val outTax = net(EntryType.SALE, EntryType.SALES_RETURN) { it.tax.rupees() }
    val inNil = net(EntryType.PURCHASE, EntryType.PURCHASE_RETURN) { it.nilRated() }
    val inTaxable = net(EntryType.PURCHASE, EntryType.PURCHASE_RETURN) { it.subtotal.rupees() } - inNil
    val inTax = net(EntryType.PURCHASE, EntryType.PURCHASE_RETURN) { it.tax.rupees() }
    // Reverse-charge purchases: the shop pays their GST itself (3.1(d)) and claims it back as input credit.
    val rcm = inRange.filter { it.type == EntryType.PURCHASE && it.reverseCharge }
    val rcmTax = rcm.sumOf { it.tax.rupees() }
    fun row(n: String, taxable: Double, tax: Double = 0.0, ig: Double = 0.0) =
        com.stockbook.app.data.gstHalves(tax - ig).let { (c, s) ->
            listOf(n, f2(taxable), f2(ig), f2(c), f2(s), f2(tax))
        }

    // The return takes no minus figures: when more of these goods came back than went out in the period, the row says
    // 0 and the line under it gives the difference, for the accountant to adjust.
    fun nilRows(n: String, v: Double, more: String) =
        if (v < -0.004) listOf(row(n, 0.0), listOf(more, f2(v), "", "", "", "")) else listOf(row(n, v))

    val rows = buildList {
        add(row("3.1(a) Taxable sales", outTaxable, outTax, igstOf(EntryType.SALE, EntryType.SALES_RETURN)))
        addAll(nilRows("3.1(c) Nil-rated and exempt sales", outNil, "More returns than sales in this period"))
        // Only shops that buy under reverse charge get the row.
        if (rcm.isNotEmpty()) {
            add(
                row(
                    "3.1(d) Inward supplies on reverse charge",
                    rcm.sumOf { it.subtotal.rupees() },
                    rcmTax,
                    rcm.filter { it.igst }.sumOf { it.tax.rupees() },
                ),
            )
        }
        val inIgst = igstOf(EntryType.PURCHASE, EntryType.PURCHASE_RETURN)
        add(row("4. Input tax credit (purchases)", inTaxable, inTax, inIgst))
        addAll(nilRows("5. Nil-rated and exempt purchases", inNil, "More returns than purchases in this period"))
    }
    val net = outTax + rcmTax - inTax
    return Report(
        "GSTR-3B Summary",
        "$sub  •  For checking only. File returns on the GST portal.",
        listOf("Section", "Taxable", "IGST", "CGST", "SGST", "Total Tax"),
        listOf(3f, 1.4f, 1.1f, 1.1f, 1.1f, 1.3f),
        1,
        rows,
        listOf(if (net >= 0) "Net GST payable" else "Excess ITC (carry forward)", "", "", "", "", f2(net)),
    )
}

/**
 * F6: every bill with TDS or TCS in the period, with the party's PAN and the amount the tax is on, then what is owed
 * to the government and what can be claimed back: what the CA needs for the quarterly TDS / TCS returns.
 */
private fun ReportScope.atSourceReport(): Report {
    val bills = inRange.filter { it.tdsAmount.isPositive || it.tcsAmount.isPositive }.sortedBy { it.date }
    val owed = mutableMapOf<String, Paise>()
    val rows = bills.flatMap { e ->
        val party = shop.party(e.partyId)
        val sale = e.type == EntryType.SALE
        fun row(kind: String, base: Paise, tax: Paise): List<String> {
            owed[kind] = (owed[kind] ?: Paise.ZERO) + tax
            return listOf(
                e.date.dateStr(), e.numberStr, party?.name ?: "-", party?.pan?.ifBlank { "-" } ?: "-", kind,
                f2(base.rupees()), f2(tax.rupees()),
            )
        }
        listOfNotNull(
            e.tdsAmount.takeIf { it.isPositive }?.let {
                row(if (sale) "TDS by customer" else "TDS kept back", TaxAtSource.base(e), it)
            },
            e.tcsAmount.takeIf { it.isPositive }?.let {
                row(if (sale) "TCS collected" else "TCS by supplier", e.rawTotal - it, it)
            },
        )
    }
    fun total(vararg kinds: String) = kinds.fold(Paise.ZERO) { sum, k -> sum + (owed[k] ?: Paise.ZERO) }
    val toPay = total("TDS kept back", "TCS collected")
    val toClaim = total("TDS by customer", "TCS by supplier")
    val summary = listOf(
        listOf("To pay to the government", "", "", "", "", "", f2(toPay.rupees())),
        listOf("To claim back from the government", "", "", "", "", "", f2(toClaim.rupees())),
    )
    return Report(
        "TDS / TCS Register",
        "$sub  •  Rules as of ${TaxAtSource.RULES_AS_OF}. Check with your CA.",
        listOf("Date", "Bill", "Party", "PAN", "Kind", "Amount", "Tax"),
        listOf(1.3f, 1.1f, 2.2f, 1.6f, 1.6f, 1.4f, 1.2f),
        5,
        rows + summary,
        strong = setOf(rows.size, rows.size + 1),
    )
}

fun reportPdf(shop: ShopQueries, ctx: Context, r: Report): File {
    val p = PdfWriter()
    p.businessHeader(shop)
    // Reports are for the owner: in the app's language, like on the screen.
    p.text(t(r.title), 13f, bold = true)
    p.text(tLine(r.subtitle), 9f)
    p.space(4f)
    p.row(r.headers.map(::t), r.weights, r.rightFrom, bold = true, shade = true)
    r.rows.forEach { p.row(it.map(::tLine), r.weights, r.rightFrom) }
    if (r.rows.isEmpty()) p.text(t("No data for this period"), 10f)
    r.footer?.let { p.row(it.map(::tLine), r.weights, r.rightFrom, bold = true, shade = true) }
    p.space(8f)
    p.text(t("Generated on {0}", System.currentTimeMillis().dateTimeStr()), 8f)
    return p.finish(ctx, r.title.replace(Regex("[^A-Za-z0-9]+"), "_") + "_" + fileStamp() + ".pdf")
}

private val NUMBERISH = Regex("^-?[\\d,]+(\\.\\d+)?$")
private val LEADING_ZERO = Regex("^0\\d+$")

/**
 * One CSV cell: numbers lose their grouping commas so Excel sees numbers; text keeps its commas (quoted).
 * Text starting with = + - @ is prefixed with ' so Excel never runs it as a formula (CSV injection).
 */
fun csvCell(raw: String): String {
    // A code with a first zero (HSN 0402, a phone 09876…) is text: Excel would read it as a number and drop the zero.
    if (LEADING_ZERO.matches(raw.trim())) return "=\"${raw.trim()}\""
    var s = if (NUMBERISH.matches(raw.trim())) raw.trim().replace(",", "") else raw
    if (s.isNotEmpty() && s[0] in "=+-@\t\r" && !NUMBERISH.matches(s)) s = "'" + s
    // Commas, quotes and line breaks only survive inside quotes.
    return if (s.any { it in ",\"\n\r" }) {
        "\"" + s.replace("\"", "\"\"") + "\""
    } else {
        s
    }
}

fun reportCsv(ctx: Context, r: Report): File {
    val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
    val f = File(dir, r.title.replace(Regex("[^A-Za-z0-9]+"), "_") + "_" + fileStamp() + ".csv")
    // In the app's language; the byte-order mark makes Excel read Hindi, Tamil… text correctly.
    val sb = StringBuilder("\uFEFF")
    sb.append(r.headers.joinToString(",") { csvCell(t(it)) }).append('\n')
    r.rows.forEach { sb.append(it.joinToString(",") { c -> csvCell(tLine(c)) }).append('\n') }
    r.footer?.let { sb.append(it.joinToString(",") { c -> csvCell(tLine(c)) }).append('\n') }
    f.writeText(sb.toString())
    return f
}

/**
 * Party groups side by side (backlog 12): for each group, its parties, their sales (less returns) and the money
 * received from them in the period, and what they owe or are owed now. Parties without a group come last.
 */
private fun groupReport(shop: ShopQueries, inRange: List<Entry>, sub: String): Report {
    val bal = shop.partyBalances()
    val byParty = inRange.groupBy { it.partyId }
    val noGroup = t("No group")
    val groups = shop.parties.groupBy { it.group.ifBlank { noGroup } }
        .toList().sortedWith(compareBy({ it.first == noGroup }, { it.first.lowercase() }))
    var tSales = 0.0
    var tRec = 0.0
    var tIn = 0.0
    var tOut = 0.0
    val rows = groups.map { (g, parties) ->
        val es = parties.flatMap { byParty[it.id].orEmpty() }
        val sales = es.filter { it.type == EntryType.SALE }.sumOf { it.billTotal.rupees() } -
            es.filter { it.type == EntryType.SALES_RETURN }.sumOf { it.billTotal.rupees() }
        val rec = es.filter { it.type.partySign > 0 }.sumOf { it.paid.rupees() }
        val b = parties.map { bal[it.id] ?: 0.0 }
        val toIn = b.filter { it > 0 }.sum()
        val toOut = -b.filter { it < 0 }.sum()
        tSales += sales
        tRec += rec
        tIn += toIn
        tOut += toOut
        listOf(g, parties.size.toString(), f2(sales), f2(rec), f2(toIn), f2(toOut))
    }
    return Report(
        "Party Group Report",
        sub,
        listOf("Group", "Parties", "Sales", "Received", "To Receive", "To Pay"),
        listOf(2.2f, 0.9f, 1.4f, 1.4f, 1.4f, 1.4f),
        1,
        rows,
        listOf("Total", shop.parties.size.toString(), f2(tSales), f2(tRec), f2(tIn), f2(tOut)),
    )
}
