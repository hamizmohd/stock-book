package com.stockbook.app.util

import android.content.Context
import com.stockbook.app.data.AccountType
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Paise
import com.stockbook.app.data.PartyType
import com.stockbook.app.data.Settings
import com.stockbook.app.data.ledger.ShopQueries
import java.util.Calendar

/**
 * F10 (owner away from the shop): the day's figures, sent to the owner's WhatsApp at closing time. Nothing goes
 * through a server: the shop phone opens WhatsApp with the message typed in, and whoever is at the counter taps Send.
 * All stores together; transfers between cash and bank are left out of money in and out.
 */
data class DaySummary(
    val day: Long,
    val sales: Double,
    val bills: Int,
    val returns: Double,
    val cashIn: Double,
    val bankIn: Double,
    val moneyOut: Double,
    val cashInHand: Double,
    val toCollect: Double,
    val lowStock: Int,
)

fun daySummary(shop: ShopQueries, now: Long = shop.now()): DaySummary {
    val today = startOfDay(now)..endOfDay(now)
    val todays = shop.entries.filter { it.date in today }
    val cashIds = shop.accounts.filter { it.type == AccountType.CASH }.mapTo(HashSet()) { it.id }
    val moved = todays.filter { it.type != EntryType.CONTRA }
    val inflows = moved.filter { it.cashDelta > Paise.ZERO }
    return DaySummary(
        day = today.first,
        sales = todays.filter { it.type == EntryType.SALE }.sumOf { it.billTotal.rupees() },
        bills = todays.count { it.type == EntryType.SALE },
        returns = todays.filter { it.type == EntryType.SALES_RETURN }.sumOf { it.billTotal.rupees() },
        cashIn = inflows.filter { it.accountId in cashIds }.sumOf { it.cashDelta.rupees() },
        bankIn = inflows.filter { it.accountId !in cashIds }.sumOf { it.cashDelta.rupees() },
        moneyOut = -moved.filter { it.cashDelta < Paise.ZERO }.sumOf { it.cashDelta.rupees() },
        cashInHand = shop.accounts.filter { it.type == AccountType.CASH }.sumOf { shop.accountBalance(it) },
        toCollect = shop.parties.filter { it.type == PartyType.CUSTOMER }
            .sumOf { shop.partyBalance(it).coerceAtLeast(0.0) },
        // Only items with a low-stock level set: a new item at zero stock isn't news.
        lowStock = shop.items.count { !it.archived && it.lowStock > 0 && shop.stockOf(it.id) <= it.lowStock },
    )
}

/** The WhatsApp message, in the app's language. */
fun daySummaryText(businessName: String, s: DaySummary): String = buildString {
    appendLine("*${businessName.ifBlank { "Stock Book" }}*")
    appendLine(t("Closing summary, {0}", s.day.dateStr()))
    appendLine()
    appendLine(t("Sales: {0} ({1})", money(s.sales), tn(s.bills, "{0} bill", "{0} bills")))
    if (s.returns > 0.004) appendLine(t("Returns: {0}", money(s.returns)))
    val moneyIn = money(s.cashIn + s.bankIn)
    appendLine(t("Money in: {0} (cash {1}, bank / UPI {2})", moneyIn, money(s.cashIn), money(s.bankIn)))
    appendLine(t("Money out: {0}", money(s.moneyOut)))
    appendLine(t("Cash in hand now: {0}", money(s.cashInHand)))
    if (s.toCollect > 0.004) appendLine(t("Customers owe: {0}", money(s.toCollect)))
    if (s.lowStock > 0) appendLine(tn(s.lowStock, "{0} item low on stock", "{0} items low on stock"))
    appendLine()
    append(t("Sent from Stock Book"))
}

/** Whether Home offers the summary now: a number is set, closing time has come, and it wasn't sent today. */
fun daySummaryDue(s: Settings, sentDay: Long, now: Long): Boolean {
    if (s.summaryPhone.isBlank()) return false
    val hour = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
    return hour >= s.closingHour && sentDay != startOfDay(now)
}

/** The day this phone last opened WhatsApp with the summary (start of day), kept on this phone only. */
object DaySummarySent {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("day_summary", Context.MODE_PRIVATE)
    fun day(ctx: Context): Long = prefs(ctx).getLong("sent_day", 0L)
    fun mark(ctx: Context, now: Long) = prefs(ctx).edit().putLong("sent_day", startOfDay(now)).apply()
}

/** Opens WhatsApp to the owner with today's summary; marks it sent for today when WhatsApp opened. */
fun sendDaySummary(ctx: Context, shop: ShopQueries): Boolean {
    val now = shop.now()
    val text = daySummaryText(shop.settings.businessName, daySummary(shop, now))
    val opened = openWhatsApp(ctx, shop.settings.summaryPhone, text)
    if (opened) DaySummarySent.mark(ctx, now)
    return opened
}
