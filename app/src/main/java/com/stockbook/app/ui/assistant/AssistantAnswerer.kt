package com.stockbook.app.ui.assistant

import com.stockbook.app.data.AccountType
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Item
import com.stockbook.app.data.Party
import com.stockbook.app.data.Role
import com.stockbook.app.data.assistant.AssistantIntent
import com.stockbook.app.data.assistant.AssistantIntent.BANK
import com.stockbook.app.data.assistant.AssistantIntent.BEST_SELLERS
import com.stockbook.app.data.assistant.AssistantIntent.BILL_COUNT
import com.stockbook.app.data.assistant.AssistantIntent.CASH
import com.stockbook.app.data.assistant.AssistantIntent.EXPENSES
import com.stockbook.app.data.assistant.AssistantIntent.EXPIRING
import com.stockbook.app.data.assistant.AssistantIntent.ITEM_STOCK
import com.stockbook.app.data.assistant.AssistantIntent.LOW_STOCK
import com.stockbook.app.data.assistant.AssistantIntent.NEW_SALE
import com.stockbook.app.data.assistant.AssistantIntent.OPEN_ITEM
import com.stockbook.app.data.assistant.AssistantIntent.OPEN_PARTY
import com.stockbook.app.data.assistant.AssistantIntent.OVERDUE
import com.stockbook.app.data.assistant.AssistantIntent.PARTY_BALANCE
import com.stockbook.app.data.assistant.AssistantIntent.PROFIT
import com.stockbook.app.data.assistant.AssistantIntent.PURCHASES
import com.stockbook.app.data.assistant.AssistantIntent.RECEIVE_PAYMENT
import com.stockbook.app.data.assistant.AssistantIntent.REORDER
import com.stockbook.app.data.assistant.AssistantIntent.SALES
import com.stockbook.app.data.assistant.AssistantIntent.STOCK_VALUE
import com.stockbook.app.data.assistant.AssistantIntent.UNKNOWN
import com.stockbook.app.data.assistant.AssistantIntent.WHOM_I_OWE
import com.stockbook.app.data.assistant.AssistantIntent.WHO_OWES_ME
import com.stockbook.app.data.assistant.GuideTopic
import com.stockbook.app.data.assistant.PeriodWord
import com.stockbook.app.data.assistant.SmallTalkKind
import com.stockbook.app.data.assistant.Understood
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.ui.Dashboard
import com.stockbook.app.ui.overdueBills
import com.stockbook.app.util.Period
import com.stockbook.app.util.endOfDay
import java.util.Calendar

/**
 * What "Ask StockBook" says back (docs/ASSISTANT.md): plain figures, never screen words (the screen words them).
 * Every answer keeps the question as it was understood, so the screen can say what it answered.
 */
sealed interface AssistantAnswer {
    val understood: Understood

    /**
     * A money figure or a count for a period: sales (with the bills as [count]), bills, profit, expenses, purchases;
     * or one at this moment ([range] null): stock value, cash and bank, with each account in [rows].
     */
    data class Figure(
        override val understood: Understood,
        val range: LongRange?,
        val amount: Double,
        val count: Int? = null,
        val rows: List<Row> = emptyList(),
        val open: AssistantAction? = null,
    ) : AssistantAnswer

    /** What a party owes: more than 0, the party owes the shop; less, the shop owes them. */
    data class PartyBalance(
        override val understood: Understood,
        val party: Party,
        val balance: Double,
        val open: AssistantAction,
    ) : AssistantAnswer

    /** How much of an item is in stock. */
    data class ItemStock(
        override val understood: Understood,
        val item: Item,
        val qty: Double,
        val open: AssistantAction,
    ) : AssistantAnswer

    /** A list, best first: who owes, whom the shop owes, low, reorder, expiring, overdue, best sellers. */
    data class Rows(
        override val understood: Understood,
        val range: LongRange?,
        val rows: List<Row>,
        val total: Double?,
        val open: AssistantAction? = null,
    ) : AssistantAnswer

    /** A screen to open, already filled in; nothing is saved. */
    data class Open(override val understood: Understood, val action: AssistantAction) : AssistantAnswer

    /** Two or more parties or items fit the name: the owner picks. */
    data class WhichOne(override val understood: Understood, val parties: List<Party>, val items: List<Item>) :
        AssistantAnswer

    /** A name was typed that fits no party or item. */
    data class NotFound(override val understood: Understood) : AssistantAnswer

    data class ChooseDates(override val understood: Understood, val unsupported: Boolean = false) : AssistantAnswer

    /** Empty figures mean that a period still needs to be selected. */
    data class Metrics(
        override val understood: Understood,
        val measures: List<AssistantIntent>,
        val figures: List<Figure>,
    ) : AssistantAnswer

    data class Menu(val section: HelpSection) : AssistantAnswer {
        override val understood = Understood(UNKNOWN)
    }

    data class Guide(val topic: GuideTopic) : AssistantAnswer {
        override val understood = Understood(UNKNOWN)
    }

    /** This role may not see this figure. */
    data class NotAllowed(override val understood: Understood) : AssistantAnswer

    /** Not understood, or two questions equally likely: questions to offer instead. */
    data class NotUnderstood(override val understood: Understood, val suggestions: List<AssistantIntent>) :
        AssistantAnswer

    /** "How do I…?" about the app: the help [topic] ([HelpTopics]), and its screen when this role may open it. */
    data class Help(override val understood: Understood, val topic: String, val open: AssistantAction?) :
        AssistantAnswer

    /** "Hi", "thanks", "who are you": answered kindly, with questions to tap where they help. */
    data class Chat(
        override val understood: Understood,
        val kind: SmallTalkKind,
        val suggestions: List<AssistantIntent>,
    ) : AssistantAnswer
}

/** One line of a list answer. */
data class Row(
    val label: String,
    val amount: Double? = null,
    val qty: Double? = null,
    val date: Long? = null,
    val id: String = "",
    val unit: String = "",
)

/** A screen the answer can open. */
sealed interface AssistantAction {
    data class Report(val key: String, val range: LongRange?) : AssistantAction

    data class OpenParty(val partyId: String) : AssistantAction

    data class OpenItem(val itemId: String) : AssistantAction

    data class NewEntry(val type: EntryType, val partyId: String? = null, val amount: Double? = null) : AssistantAction

    /** A help answer's screen, as its route. */
    data class OpenRoute(val route: String) : AssistantAction
}

/**
 * Answers an understood question from the app's own figures (the same code as Home and Reports, so the answer is
 * always the figure the owner would find there), after checking the role. It only reads: a command answers with a
 * screen to open, never a change. Run it off the main thread (with `onShopSnapshot`): some answers add up bills.
 */
class AssistantAnswerer(private val shop: ShopQueries, private val policy: () -> AccessPolicy) {
    /** How to do something in the app ([topic]); its button only where this role may go. */
    fun help(u: Understood, topic: String): AssistantAnswer.Help {
        val route = HelpTopics.route(topic)?.takeIf { HelpTopics.mayOpen(topic, policy()) }
        return AssistantAnswer.Help(u, topic, route?.let { AssistantAction.OpenRoute(it) })
    }

    /** Recheck the permission when a period is selected as well as before offering the choice. */
    fun chooseDates(u: Understood, unsupported: Boolean): AssistantAnswer {
        val access = policy()
        return when {
            !allowed(u.copy(period = PeriodWord.ALL), access) -> AssistantAnswer.NotAllowed(u)
            !unsupported && nameFitsNobody(u) -> AssistantAnswer.NotFound(u)
            else -> AssistantAnswer.ChooseDates(u.copy(period = null), unsupported)
        }
    }

    /** All requested measures must be permitted. Never silently omit one from a combined answer. */
    internal fun metrics(measures: List<AssistantIntent>, period: PeriodWord?): AssistantAnswer {
        val questions = measures.map { Understood(it, period = period) }
        val access = policy()
        val denied = questions.firstOrNull { !allowed(it.copy(period = period ?: PeriodWord.ALL), access) }
        if (denied != null) return AssistantAnswer.NotAllowed(denied)
        val results = if (period == null) emptyList() else questions.map(::answer)
        results.firstOrNull { it !is AssistantAnswer.Figure }?.let { return it }
        return AssistantAnswer.Metrics(questions.first(), measures, results.filterIsInstance<AssistantAnswer.Figure>())
    }

    fun answer(u: Understood): AssistantAnswer {
        val access = policy()
        // A name that fits nobody is said so, never answered for the whole shop as if it were theirs.
        return when {
            u.intent == UNKNOWN -> notUnderstood(u, access)
            nameFitsNobody(u) && allowed(u, access) -> AssistantAnswer.NotFound(u)
            u.alternatives.isNotEmpty() -> notUnderstood(u, access)
            !allowed(u, access) -> AssistantAnswer.NotAllowed(u)
            else -> names(u, access) ?: figure(u, access).let { if (access.canSeeReports) it else withoutReport(it) }
        }
    }

    /** The question takes a party or an item, a name was typed, and nothing in the shop fits it. */
    private fun nameFitsNobody(u: Understood): Boolean {
        val takesName = u.intent in PARTY_NEEDED || u.intent in PARTY_OPTIONAL || u.intent in ITEM_NEEDED
        val noName = u.parties.isEmpty() && u.items.isEmpty()
        return u.notFound.isNotBlank() && noName && (takesName || u.intent in ITEM_OPTIONAL)
    }

    /** Reports are for roles that may open Reports: others get the figure without the "Open report" button. */
    private fun withoutReport(a: AssistantAnswer): AssistantAnswer = when {
        a is AssistantAnswer.Figure && a.open is AssistantAction.Report -> a.copy(open = null)
        a is AssistantAnswer.Rows && a.open is AssistantAction.Report -> a.copy(open = null)
        else -> a
    }

    /** Asks which party or item, or says the name fits none; null when the names are clear. */
    private fun names(u: Understood, access: AccessPolicy): AssistantAnswer? = when {
        whichOne(u) != null -> whichOne(u)

        (u.intent in PARTY_NEEDED && u.parties.isEmpty()) || (u.intent in ITEM_NEEDED && u.items.isEmpty()) ->
            AssistantAnswer.NotFound(u)

        // A balance this role may not see stays hidden, as on the party's own screen.
        u.intent == PARTY_BALANCE && access.hidesBalance(u.parties.single()) -> AssistantAnswer.NotAllowed(u)

        else -> null
    }

    /** "Which one?" when the question takes a party or an item and more than one fits the name typed. */
    private fun whichOne(u: Understood): AssistantAnswer.WhichOne? {
        val takesParty = u.intent in PARTY_NEEDED || (u.intent in PARTY_OPTIONAL && u.parties.isNotEmpty())
        val takesItem = u.intent in ITEM_NEEDED || (u.intent in ITEM_OPTIONAL && u.items.isNotEmpty())
        return when {
            takesParty && u.parties.size > 1 -> AssistantAnswer.WhichOne(u, u.parties, emptyList())
            takesItem && u.items.size > 1 -> AssistantAnswer.WhichOne(u, emptyList(), u.items)
            else -> null
        }
    }

    /** The answer, by the kind of question: a figure, a list or a screen to open. */
    private fun figure(u: Understood, access: AccessPolicy): AssistantAnswer = when (u.intent) {
        in LISTS -> list(u, access)
        in COMMANDS -> command(u)
        else -> amount(u)
    }

    /** One figure: sales, bills, purchases, profit, expenses, stock value, cash, bank, a balance, a stock. */
    private fun amount(u: Understood): AssistantAnswer = when (u.intent) {
        SALES, BILL_COUNT -> flow(u, EntryType.SALE, EntryType.SALES_RETURN)

        PURCHASES -> flow(u, EntryType.PURCHASE, EntryType.PURCHASE_RETURN)

        // Profit is the whole shop's (as on Home): a name typed with it is dropped, so the card can't say otherwise.
        PROFIT -> u.copy(parties = emptyList(), items = emptyList()).let { whole ->
            val r = range(whole)
            AssistantAnswer.Figure(whole, r, Dashboard(shop, r).profit, open = report("profit", r))
        }

        EXPENSES -> expenses(u)

        STOCK_VALUE -> AssistantAnswer.Figure(u, null, now().stockValue, open = report("stock", null))

        CASH -> accounts(u, AccountType.CASH)

        BANK -> accounts(u, AccountType.BANK)

        PARTY_BALANCE -> u.parties.single().let { p ->
            AssistantAnswer.PartyBalance(u, p, shop.partyBalance(p), AssistantAction.OpenParty(p.id))
        }

        else -> u.items.single().let { i ->
            AssistantAnswer.ItemStock(u, i, shop.stockOf(i.id), AssistantAction.OpenItem(i.id))
        }
    }

    /** A list: who owes, whom the shop owes, low stock, reorder, expiring, overdue, best sellers. */
    private fun list(u: Understood, access: AccessPolicy): AssistantAnswer = when (u.intent) {
        WHO_OWES_ME -> balances(u, access) { it > OWED }

        WHOM_I_OWE -> balances(u, access) { it < -OWED }

        LOW_STOCK -> AssistantAnswer.Rows(
            u,
            null,
            now().low.map { Row(it.name, qty = shop.stockOf(it.id), id = it.id, unit = it.unit) },
            null,
            report("low", null),
        )

        REORDER -> AssistantAnswer.Rows(
            u,
            null,
            shop.reorderList().map { Row(it.item.name, qty = it.suggest, id = it.item.id, unit = it.item.unit) },
            null,
            report("reorder", null),
        )

        EXPIRING -> expiring(u)

        OVERDUE -> overdue(u, access)

        else -> bestSellers(u)
    }

    /** A screen to open, filled in. */
    private fun command(u: Understood): AssistantAnswer = when (u.intent) {
        NEW_SALE -> newEntry(u, EntryType.SALE)
        RECEIVE_PAYMENT -> newEntry(u, EntryType.PAYMENT_IN)
        OPEN_PARTY -> AssistantAnswer.Open(u, AssistantAction.OpenParty(u.parties.single().id))
        else -> AssistantAnswer.Open(u, AssistantAction.OpenItem(u.items.single().id))
    }

    // ---------- the figures ----------

    /** The Stock tab's figures now (stock value, low stock): they don't depend on a period. */
    private fun now(): Dashboard = Dashboard(shop, Period.TODAY.range())

    /**
     * Sales (or purchases) less their returns, and the number of bills, as the Home card and the Stock tab count
     * them; for one party or item when one is named.
     */
    private fun flow(u: Understood, type: EntryType, returns: EntryType): AssistantAnswer {
        val r = range(u)
        val inRange = shop.storeEntries().filter { it.date in r && (it.type == type || it.type == returns) }
        val party = u.parties.singleOrNull()
        val item = u.items.singleOrNull()
        val sign = { e: Entry -> if (e.type == type) 1.0 else -1.0 }
        val amount = when {
            item != null -> inRange.asSequence().filter { party == null || it.partyId == party.id }
                .sumOf { e -> sign(e) * e.lines.filter { it.itemId == item.id }.sumOf(::lineTotal) }

            party != null -> inRange.filter { it.partyId == party.id }.sumOf { sign(it) * it.billTotal.rupees() }

            type == EntryType.SALE -> Dashboard(shop, r).sales

            else -> Dashboard(shop, r).purchase
        }
        val bills = inRange.count { e ->
            e.type == type && (party == null || e.partyId == party.id) &&
                (item == null || e.lines.any { it.itemId == item.id })
        }
        return AssistantAnswer.Figure(u, r, amount, bills, open = report("daybook", r))
    }

    /** Expenses, as the expense report adds them up. */
    private fun expenses(u: Understood): AssistantAnswer {
        val r = range(u)
        val total = shop.storeEntries().filter { it.date in r && it.type == EntryType.EXPENSE }
            .sumOf { it.paid.rupees() }
        return AssistantAnswer.Figure(u, r, total, open = report("expenses", r))
    }

    /** Cash in hand or money in the bank, all stores, as on the Home card; each account a row. */
    private fun accounts(u: Understood, type: AccountType): AssistantAnswer {
        val rows = shop.accounts.filter { it.type == type }
            .map { Row(it.name, amount = shop.accountBalance(it), id = it.id) }
        val total = rows.sumOf { it.amount ?: 0.0 }
        // One account is the total itself: its line is shown only when there are two or more to add up.
        val shown = if (rows.size > 1) rows else emptyList()
        return AssistantAnswer.Figure(u, null, total, rows = shown, open = report("cashbook", null))
    }

    /** Parties whose balance [owed] says, largest first; balances this role may not see are left out. */
    private fun balances(u: Understood, access: AccessPolicy, owed: (Double) -> Boolean): AssistantAnswer {
        val all = shop.partyBalances()
        val rows = shop.parties.filter { !access.hidesBalance(it) }.mapNotNull { p ->
            val balance = all[p.id] ?: p.openingBalance.rupees()
            if (owed(balance)) Row(p.name, amount = balance, id = p.id) else null
        }.sortedByDescending { kotlin.math.abs(it.amount ?: 0.0) }
        return AssistantAnswer.Rows(u, null, rows, rows.sumOf { it.amount ?: 0.0 }, report("balances", null))
    }

    private fun expiring(u: Understood): AssistantAnswer {
        val rows = shop.expiringBatches(u.days ?: EXPIRY_DAYS).map { (item, batch) ->
            Row(item.name, qty = batch.qty, date = batch.expiry, id = item.id, unit = item.unit)
        }
        return AssistantAnswer.Rows(u, null, rows, null, report("expiry", null))
    }

    /** Unpaid bills past their due date, the Home card's own list, largest first. */
    private fun overdue(u: Understood, access: AccessPolicy): AssistantAnswer {
        val rows = overdueBills(shop, access).map { (bill, due) ->
            Row(shop.party(bill.partyId)?.name ?: "#${bill.number}", amount = due, date = bill.dueDate, id = bill.id)
        }.sortedByDescending { it.amount }
        return AssistantAnswer.Rows(u, null, rows, rows.sumOf { it.amount ?: 0.0 }, report("overdue", null))
    }

    /** Items by net sales in the period, as the item-wise report adds them up, at most [BEST]. */
    private fun bestSellers(u: Understood): AssistantAnswer {
        val r = range(u)
        val qty = HashMap<String, Double>()
        val amount = HashMap<String, Double>()
        shop.storeEntries().filter { it.date in r && saleSign(it) != 0.0 }.forEach { e ->
            val sign = saleSign(e)
            e.lines.forEach { l ->
                qty[l.itemId] = (qty[l.itemId] ?: 0.0) + sign * l.moved
                amount[l.itemId] = (amount[l.itemId] ?: 0.0) + sign * lineTotal(l)
            }
        }
        val names = shop.storeItems().associateBy { it.id }
        val rows = amount.entries.filter { it.value > 0 && it.key in names }.sortedByDescending { it.value }.take(BEST)
            .map { (id, a) -> Row(names.getValue(id).name, amount = a, qty = qty[id], id = id) }
        return AssistantAnswer.Rows(u, r, rows, null, report("itemwise", r))
    }

    private fun newEntry(u: Understood, type: EntryType): AssistantAnswer =
        AssistantAnswer.Open(u, AssistantAction.NewEntry(type, u.parties.singleOrNull()?.id, u.amount?.rupees()))

    private fun lineTotal(l: EntryLine): Double = l.amount.rupees() + l.tax.rupees()

    private fun saleSign(e: Entry): Double = when (e.type) {
        EntryType.SALE -> 1.0
        EntryType.SALES_RETURN -> -1.0
        else -> 0.0
    }

    private fun report(key: String, range: LongRange?) = AssistantAction.Report(key, range)

    /** The dates the question is about, as the app's own periods give them (so "Open report" shows the same). */
    internal fun range(u: Understood): LongRange = rangeOf(periodFor(u))

    // ---------- who may ask what ----------

    /** The rule of docs/ASSISTANT.md: never more than this role's own screens show. */
    private fun allowed(u: Understood, a: AccessPolicy): Boolean = when (u.intent) {
        // Today's sales and bills are on everyone's Home card; other periods, a party or an item are not.
        SALES, BILL_COUNT -> a.canSeeCost || (todayOnly(u) && u.parties.isEmpty() && u.items.isEmpty())

        else -> WHO_MAY_ASK[u.intent]?.invoke(a) ?: false
    }

    private fun todayOnly(u: Understood) = (u.period ?: PeriodWord.TODAY) == PeriodWord.TODAY

    /**
     * Questions to offer, only ones this role may ask: those it hesitated between, or when it understood nothing
     * (or only questions this role may not ask), what owners ask most.
     */
    private fun notUnderstood(u: Understood, a: AccessPolicy): AssistantAnswer {
        val asked = if (u.intent == UNKNOWN) emptyList() else listOf(u.intent) + u.alternatives
        val mayAsk = { list: List<AssistantIntent> -> list.distinct().filter { allowed(Understood(it), a) } }
        val offer = mayAsk(asked).ifEmpty { mayAsk(SUGGESTED) }
        return AssistantAnswer.NotUnderstood(u, offer.take(SUGGESTIONS))
    }

    internal companion object {
        private const val OWED = 0.004
        private const val EXPIRY_DAYS = 30
        private const val BEST = 10
        private const val SUGGESTIONS = 3
        private const val WEEK_DAYS = 7

        private val PARTY_NEEDED = setOf(PARTY_BALANCE, OPEN_PARTY)
        private val PARTY_OPTIONAL = setOf(NEW_SALE, RECEIVE_PAYMENT, SALES, BILL_COUNT, PURCHASES)
        private val ITEM_OPTIONAL = setOf(SALES, BILL_COUNT, PURCHASES)
        private val ITEM_NEEDED = setOf(ITEM_STOCK, OPEN_ITEM)
        private val LISTS = setOf(WHO_OWES_ME, WHOM_I_OWE, LOW_STOCK, REORDER, EXPIRING, OVERDUE, BEST_SELLERS)
        private val COMMANDS = setOf(NEW_SALE, RECEIVE_PAYMENT, OPEN_PARTY, OPEN_ITEM)

        /** Who may ask each question (sales and bills are worked out apart): what the role's own screens show. */
        private val WHO_MAY_ASK: Map<AssistantIntent, (AccessPolicy) -> Boolean> = buildMap {
            listOf(WHO_OWES_ME, CASH, BANK, EXPENSES, OVERDUE, PARTY_BALANCE).forEach { put(it) { a -> a.canSeeMoney } }
            put(PROFIT) { a -> a.canSeeMoney && a.canSeeCost }
            listOf(PURCHASES, REORDER, WHOM_I_OWE, STOCK_VALUE).forEach { put(it) { a -> a.canSeeCost } }
            put(BEST_SELLERS) { a -> a.canSeeReports }
            listOf(LOW_STOCK, ITEM_STOCK, EXPIRING, OPEN_ITEM).forEach { put(it) { _ -> true } }
            put(OPEN_PARTY) { a -> a.role != Role.VIEWER }
            put(NEW_SALE) { a -> a.canCreate(EntryType.SALE) }
            put(RECEIVE_PAYMENT) { a -> a.canCreate(EntryType.PAYMENT_IN) }
        }

        /** Offered when a question isn't understood: what owners ask most. */
        private val SUGGESTED = listOf(SALES, LOW_STOCK, WHO_OWES_ME, ITEM_STOCK, CASH, EXPIRING)

        /** The period a question is about: the one asked, or today for sales and bills, else this month. */
        fun periodFor(u: Understood): PeriodWord = u.period
            ?: if (u.intent == SALES || u.intent == BILL_COUNT) PeriodWord.TODAY else PeriodWord.THIS_MONTH

        /** The dates of [p], from the app's own periods; last week and last year are worked out the same way. */
        fun rangeOf(p: PeriodWord): LongRange = when (p) {
            PeriodWord.TODAY -> Period.TODAY.range()
            PeriodWord.YESTERDAY -> Period.YESTERDAY.range()
            PeriodWord.THIS_WEEK -> Period.WEEK.range()
            PeriodWord.LAST_WEEK -> before(Period.WEEK.range().first, Calendar.DAY_OF_MONTH, -WEEK_DAYS)
            PeriodWord.THIS_MONTH -> Period.MONTH.range()
            PeriodWord.LAST_MONTH -> Period.LAST_MONTH.range()
            PeriodWord.THIS_YEAR -> Period.YEAR.range()
            PeriodWord.LAST_YEAR -> before(Period.YEAR.range().first, Calendar.YEAR, -1)
            PeriodWord.ALL -> Period.ALL.range()
        }

        /** From [start] moved by [amount] of [field], up to the moment before [start]. */
        private fun before(start: Long, field: Int, amount: Int): LongRange {
            val from = Calendar.getInstance().apply {
                timeInMillis = start
                add(field, amount)
            }.timeInMillis
            return from..endOfDay(start - 1)
        }
    }
}
