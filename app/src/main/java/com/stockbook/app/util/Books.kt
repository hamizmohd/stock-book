package com.stockbook.app.util

import com.stockbook.app.data.*
import com.stockbook.app.data.ledger.ShopQueries
import kotlin.math.abs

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
        shop.parties.forEach { p ->
            val applied = shop.entries.filter { it.partyId == p.id && it.type.isOldDue && it.date <= upTo }
                .sumOf { it.openingApplied.rupees() }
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
        return when {
            party != null -> if (party.type == PartyType.SUPPLIER) "Sundry Creditors" else "Sundry Debtors"

            ledger == CASH -> "Cash-in-Hand"

            shop.accounts.any { it.type == AccountType.BANK && it.name == ledger } -> "Bank Accounts"

            shop.accounts.any { it.type == AccountType.LOAN && it.name == ledger } -> LOANS

            shop.accounts.any { it.type == AccountType.ASSET && it.name == ledger } -> FIXED_ASSETS

            ledger == CAPITAL -> "Capital Account"

            ledger == OPENING_STOCK -> "Stock-in-Hand"

            ledger == TallyExport.SALES -> "Sales Accounts"

            ledger == TallyExport.PURCHASE -> "Purchase Accounts"

            ledger.startsWith("Output ") || ledger.startsWith("Input ") -> "Duties & Taxes"

            ledger == TallyExport.ROUND -> "Indirect Expenses"

            shop.entries.any {
                it.type == EntryType.INCOME && it.category.ifBlank { "Other Income" } == ledger
            } -> "Indirect Incomes"

            else -> "Indirect Expenses"
        }
    }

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
            shop.items.sumOf { (st[it.id] ?: 0.0).coerceAtLeast(0.0) * (avg[it.id] ?: it.purchasePrice) },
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

    data class Sheet(val liabilities: List<Pair<String, Double>>, val assets: List<Pair<String, Double>>) {
        val totalLiabilities get() = liabilities.sumPaise { it.second }
        val totalAssets get() = assets.sumPaise { it.second }
    }

    fun balanceSheet(shop: ShopQueries): Sheet {
        val tb = trialBalance(shop)
        val pnl = profitAndLoss(shop)
        val real = tb.filter { it.group !in NOMINAL }
        val capital = -(real.firstOrNull { it.ledger == CAPITAL }?.amount ?: 0.0)
        val liab = mutableListOf<Pair<String, Double>>()
        val assets = mutableListOf<Pair<String, Double>>()
        liab += "Capital (opening)" to capital
        liab += (if (pnl.netProfit >= 0) "Add: Net Profit" else "Less: Net Loss") to pnl.netProfit
        fun groupSum(g: String, dr: Boolean) =
            real.filter { it.group == g && (it.amount > 0) == dr }.sumPaise { abs(it.amount) }
        groupSum("Sundry Creditors", false).takeIf { it > 0.004 }?.let { liab += "Sundry Creditors (to pay)" to it }
        groupSum("Sundry Debtors", false).takeIf { it > 0.004 }?.let { liab += "Advances from customers" to it }
        val taxNet = real.filter { it.group == "Duties & Taxes" }.sumPaise { it.amount }
        if (taxNet < -0.004) liab += "GST payable" to -taxNet
        // Loans still to repay; one repaid more than was taken shows as an asset (money to get back).
        real.filter { it.group == LOANS && it.amount < 0 }.forEach { liab += "Loan: ${it.ledger}" to -it.amount }
        real.filter { it.group == "Bank Accounts" && it.amount < 0 }.forEach {
            liab +=
                "${it.ledger} (overdraft)" to -it.amount
        }
        real.filter { it.group == "Cash-in-Hand" || (it.group == "Bank Accounts" && it.amount > 0) }.forEach {
            assets +=
                it.ledger to it.amount
        }
        real.filter { it.group == FIXED_ASSETS && it.amount > 0 }.forEach { assets += it.ledger to it.amount }
        real.filter { it.group == LOANS && it.amount > 0 }.forEach { assets += "Loan given: ${it.ledger}" to it.amount }
        groupSum("Sundry Debtors", true).takeIf { it > 0.004 }?.let { assets += "Sundry Debtors (to receive)" to it }
        groupSum("Sundry Creditors", true).takeIf { it > 0.004 }?.let { assets += "Advances to suppliers" to it }
        if (taxNet > 0.004) assets += "GST input credit" to taxNet
        assets += "Closing Stock" to pnl.closingStock
        return Sheet(liab, assets)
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

    fun drCr(v: Double): String = if (abs(v) < 0.005) "0.00" else inr(abs(v)) + if (v > 0) " Dr" else " Cr"
}
