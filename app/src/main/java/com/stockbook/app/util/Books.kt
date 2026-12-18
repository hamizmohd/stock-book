package com.stockbook.app.util

import com.stockbook.app.data.*
import com.stockbook.app.data.ledger.ShopQueries
import kotlin.math.abs

/**
 * The stock that has a value: below zero (sold before its purchase was entered) counts as none. The item still shows
 * its real count, so the owner sees it went below zero, but every stock value (Home, Items, the item page, the stock
 * report and the closing stock in the books) adds up only what is in hand.
 */
fun stockInHand(qty: Double): Double = qty.coerceAtLeast(0.0)

/**
 * Double-entry books built from the same vouchers as the Tally export, plus opening balances.
 * Every voucher balances, and openings are balanced by the Capital account, so the trial balance
 * always agrees and the balance sheet always tallies.
 */
object Books {
    const val CAPITAL = "Capital Account"
    const val OPENING_STOCK = "Opening Stock"
    const val CASH = "Cash"
    const val LOANS = "Loans (Liability)"
    const val FIXED_ASSETS = "Fixed Assets"

    data class Posting(
        val date: Long,
        val no: String,
        val type: String,
        val narration: String,
        val ledger: String,
        val amount: Double,
    ) // + Dr, - Cr
    data class Bal(val ledger: String, val group: String, val amount: Double) // + Dr, - Cr

    /** Adds money in whole paise, so totals are exact (no 0.30000000000000004 from adding decimals). */
    private inline fun <T> Iterable<T>.sumPaise(f: (T) -> Double): Double = sumOf { toPaise(f(it)) } / 100.0

    /** Rounds a computed value (stock at average cost) to whole paise. */
    private fun toNearestPaise(v: Double): Double = toPaise(v) / 100.0

    private fun accountLedger(a: Account) = if (a.type == AccountType.CASH) CASH else a.name

    /** All postings up to [upTo] (inclusive), openings first. */
    fun postings(shop: ShopQueries, upTo: Long = Long.MAX_VALUE): List<Posting> {
        val out = mutableListOf<Posting>()
        fun opening(ledger: String, amt: Double) {
            if (abs(amt) < 0.005) return
            out += Posting(0, "", "Opening", "Opening balance", ledger, amt)
            out += Posting(0, "", "Opening", "Opening balance of $ledger", CAPITAL, -amt)
        }
        // Old unpaid bills already counted in a party's opening balance, added up once for all parties (going
        // through every bill for every party took seconds on a big shop).
        val appliedBy = shop.entries.filter { it.type.isOldDue && it.date <= upTo && it.partyId != null }
            .groupBy { it.partyId }
            .mapValues { (_, bills) -> bills.sumOf { it.openingApplied.rupees() } }
        shop.parties.forEach { p ->
            val applied = appliedBy[p.id] ?: 0.0
            val sign = if (p.type == PartyType.SUPPLIER) -1 else 1
            opening(p.name, p.openingBalance.rupees() - sign * applied)
        }
        shop.accounts.forEach { opening(accountLedger(it), it.openingBalance.rupees()) }
        opening(OPENING_STOCK, shop.items.sumOf { it.openingStock * it.purchasePrice })
        TallyExport.vouchers(shop, shop.entries.filter { it.date <= upTo }).forEach { v ->
            v.lines.forEach { l -> out += Posting(v.date, v.number, v.type, v.narration, l.ledger, l.amount) }
        }
        return out
    }

    fun groupOf(shop: ShopQueries, ledger: String): String {
        val party = shop.parties.firstOrNull { it.name == ledger }
        // Checked bank, then loan, then asset, should two accounts share a name.
        val accountGroup = ACCOUNT_GROUPS.entries
            .firstOrNull { (type, _) -> shop.accounts.any { it.type == type && it.name == ledger } }?.value
        return when {
            party != null -> if (party.type == PartyType.SUPPLIER) "Sundry Creditors" else "Sundry Debtors"

            ledger == CASH -> "Cash-in-Hand"

            accountGroup != null -> accountGroup

            ledger in FIXED_GROUPS -> FIXED_GROUPS.getValue(ledger)

            ledger.startsWith("Output ") || ledger.startsWith("Input ") || ledger in TallyExport.AT_SOURCE_LEDGERS ->
                "Duties & Taxes"

            shop.entries.any {
                it.type == EntryType.INCOME && it.category.ifBlank { "Other Income" } == ledger
            } -> "Indirect Incomes"

            else -> "Indirect Expenses"
        }
    }

    /** The Tally group of a bank, loan or asset account's ledger. */
    private val ACCOUNT_GROUPS = mapOf(
        AccountType.BANK to "Bank Accounts",
        AccountType.LOAN to LOANS,
        AccountType.ASSET to FIXED_ASSETS,
    )

    /** The Tally group of each ledger the books always have. */
    private val FIXED_GROUPS = mapOf(
        CAPITAL to "Capital Account",
        OPENING_STOCK to "Stock-in-Hand",
        TallyExport.SALES to "Sales Accounts",
        TallyExport.PURCHASE to "Purchase Accounts",
        TallyExport.ROUND to "Indirect Expenses",
    )

    // Each ledger is added up in whole paise, so a balance is exact (no 190989.44000000015 from adding decimals).
    fun trialBalance(shop: ShopQueries, upTo: Long = Long.MAX_VALUE): List<Bal> = postings(shop, upTo).groupBy {
        it.ledger
    }.map { (l, ps) -> Bal(l, groupOf(shop, l), ps.sumPaise { it.amount }) }
        .filter { abs(it.amount) >= 0.005 }.sortedWith(compareBy({ it.group }, { it.ledger }))

    /** Value of the stock in hand today at average purchase cost. */
    fun closingStock(shop: ShopQueries): Double {
        val st = shop.stockMap()
        val avg = shop.avgCostMap()
        return toNearestPaise(
            shop.items.sumOf { stockInHand(st[it.id] ?: 0.0) * (avg[it.id] ?: it.purchasePrice) },
        )
    }

    private val NOMINAL =
        setOf("Sales Accounts", "Purchase Accounts", "Indirect Expenses", "Indirect Incomes", "Stock-in-Hand")

    data class Pnl(
        val openingStock: Double,
        val purchases: Double,
        val sales: Double,
        val closingStock: Double,
        val grossProfit: Double,
        val incomes: List<Pair<String, Double>>,
        val expenses: List<Pair<String, Double>>,
        val netProfit: Double,
    )

    fun profitAndLoss(shop: ShopQueries): Pnl {
        val tb = trialBalance(shop)
        val open = tb.firstOrNull { it.ledger == OPENING_STOCK }?.amount ?: 0.0
        val purchases = tb.filter { it.group == "Purchase Accounts" }.sumPaise { it.amount }
        val sales = -tb.filter { it.group == "Sales Accounts" }.sumPaise { it.amount }
        val closing = closingStock(shop)
        val gross = listOf(sales, closing, -open, -purchases).sumPaise { it }
        val inc = tb.filter { it.group == "Indirect Incomes" }.map { it.ledger to -it.amount }
        val exp = tb.filter { it.group == "Indirect Expenses" }.map { it.ledger to it.amount }
        return Pnl(
            open,
            purchases,
            sales,
            closing,
            gross,
            inc,
            exp,
            (listOf(gross) + inc.map { it.second } + exp.map { -it.second }).sumPaise { it },
        )
    }

    /** The balance sheet line for a loss: it lowers the total, but is shown as the amount lost. */
    const val NET_LOSS = "Less: Net Loss"

    /** [line]'s amount as printed: "Less: Net Loss 500.00", not "-500.00". */
    fun shown(line: Pair<String, Double>): Double = if (line.first == NET_LOSS) -line.second else line.second

    data class Sheet(val liabilities: List<Pair<String, Double>>, val assets: List<Pair<String, Double>>) {
        val totalLiabilities get() = liabilities.sumPaise { it.second }
        val totalAssets get() = assets.sumPaise { it.second }
    }

    fun balanceSheet(shop: ShopQueries): Sheet {
        val pnl = profitAndLoss(shop)
        val real = trialBalance(shop).filter { it.group !in NOMINAL }
        val capital = -(real.firstOrNull { it.ledger == CAPITAL }?.amount ?: 0.0)

        // Every balance on the trial balance is non-zero: a ledger is either a debit (amount > 0) or a credit.
        fun ledgers(group: String, debit: Boolean) = real.filter { it.group == group && (it.amount > 0) == debit }
        fun groupSum(group: String, debit: Boolean) = ledgers(group, debit).sumPaise { abs(it.amount) }
        val taxNet = real.filter { it.group == "Duties & Taxes" }.sumPaise { it.amount }

        val liab = mutableListOf(
            "Capital (opening)" to capital,
            (if (pnl.netProfit >= 0) "Add: Net Profit" else NET_LOSS) to pnl.netProfit,
        )
        liab.addIfAny("Sundry Creditors (to pay)", groupSum("Sundry Creditors", debit = false))
        liab.addIfAny("Advances from customers", groupSum("Sundry Debtors", debit = false))
        liab.addIfAny("GST payable", -taxNet)
        // Loans still to repay; one repaid more than was taken shows as an asset (money to get back).
        liab += ledgers(LOANS, debit = false).map { t("Loan: {0}", t(it.ledger)) to -it.amount }
        liab += ledgers("Bank Accounts", debit = false).map { t("{0} (overdraft)", t(it.ledger)) to -it.amount }

        // Cash and money in the bank, in the trial balance's order (by group, then name).
        val assets = real.filter { it.group == "Cash-in-Hand" || (it.group == "Bank Accounts" && it.amount > 0) }
            .map { it.ledger to it.amount }.toMutableList()
        assets += ledgers(FIXED_ASSETS, debit = true).map { it.ledger to it.amount }
        assets += ledgers(LOANS, debit = true).map { t("Loan given: {0}", t(it.ledger)) to it.amount }
        assets.addIfAny("Sundry Debtors (to receive)", groupSum("Sundry Debtors", debit = true))
        assets.addIfAny("Advances to suppliers", groupSum("Sundry Creditors", debit = true))
        assets.addIfAny("GST input credit", taxNet)
        assets += "Closing Stock" to pnl.closingStock
        return Sheet(liab, assets)
    }

    /** Adds a line for [amount] when it is at least a paisa. */
    private fun MutableList<Pair<String, Double>>.addIfAny(label: String, amount: Double) {
        if (amount > 0.004) this += label to amount
    }

    /** One ledger's postings with a running balance. */
    fun ledger(shop: ShopQueries, name: String, range: LongRange? = null): Pair<Double, List<Pair<Posting, Double>>> {
        val ps = postings(shop).filter { it.ledger == name }
        val opening = ps.filter { range != null && it.date < range.first }.sumOf { toPaise(it.amount) }
        var run = opening
        val rows = ps.filter { range == null || it.date in range }.map {
            run += toPaise(it.amount)
            it to run / 100.0
        }
        return opening / 100.0 to rows
    }

    fun drCr(v: Double): String = when {
        abs(v) < 0.005 -> "0.00"
        v > 0 -> t("{0} Dr", inr(v))
        else -> t("{0} Cr", inr(-v))
    }
}
