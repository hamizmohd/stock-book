package com.stockbook.app.ui.assistant

import androidx.compose.runtime.Immutable
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.assistant.AssistantIntent
import com.stockbook.app.data.assistant.PeriodWord
import com.stockbook.app.data.assistant.SmallTalkKind
import com.stockbook.app.data.assistant.Understood
import com.stockbook.app.util.dateStr
import com.stockbook.app.util.moneyAbs
import com.stockbook.app.util.q
import com.stockbook.app.util.t
import com.stockbook.app.util.tn

/** Whether a reply's figure is good news (owed to the shop), bad news (owed by it, out of stock, a loss) or neither. */
internal enum class FigureTone { NEUTRAL, GOOD, BAD }

/** One line of a list in a reply: a name, its figure, and a small note under it ("Due 5 Dec"). */
@Immutable
internal data class ReplyRow(val label: String, val value: String, val note: String? = null)

/** A button in a reply. The [primary] one is the thing the question asked for ("Start sale"). */
@Immutable
internal data class ReplyAction(val label: String, val action: AssistantAction, val primary: Boolean = false)

/** A name to pick when "Which one?" is asked: picking it answers [understood]. */
@Immutable
internal data class Choice(
    val label: String,
    val understood: Understood,
    val topic: String? = null,
    val section: HelpSection? = null,
    val measures: List<AssistantIntent> = emptyList(),
)

/**
 * What the assistant says back: a full [sentence] first (read out by TalkBack), then what the eye scans: the dates
 * it is for ([detail]), the big [figure], up to [MAX_ROWS] [rows] and how many [more] there are, and buttons.
 * [canRetry]: the owner may say it was "Not what I meant" (not when the reply already offers other questions).
 */
@Immutable
internal data class Reply(
    val sentence: String,
    val detail: String? = null,
    val figure: String? = null,
    val tone: FigureTone = FigureTone.NEUTRAL,
    val rows: List<ReplyRow> = emptyList(),
    val more: String? = null,
    val actions: List<ReplyAction> = emptyList(),
    val choices: List<Choice> = emptyList(),
    val suggestions: List<AssistantIntent> = emptyList(),
    val canRetry: Boolean = true,
)

/** What the assistant says for [a], in the app's language. Plain Kotlin: no screen, no shop. */
@Suppress("CyclomaticComplexMethod") // One branch per sealed answer, with the wording in dedicated functions.
internal fun replyFor(a: AssistantAnswer): Reply = when (a) {
    is AssistantAnswer.Figure -> figureReply(a)
    is AssistantAnswer.PartyBalance -> balanceReply(a)
    is AssistantAnswer.ItemStock -> stockReply(a)
    is AssistantAnswer.Rows -> listReply(a)
    is AssistantAnswer.Open -> commandReply(a)
    is AssistantAnswer.WhichOne -> whichOneReply(a)
    is AssistantAnswer.NotFound -> notFoundReply(a)
    is AssistantAnswer.ChooseDates -> GuideChoices.periods(a)
    is AssistantAnswer.Metrics -> metricsReply(a)
    is AssistantAnswer.Menu -> HelpDirectory.reply(a.section)
    is AssistantAnswer.Guide -> GuideChoices.reply(a.topic)
    is AssistantAnswer.NotAllowed -> notAllowedReply(a)
    is AssistantAnswer.NotUnderstood -> notUnderstoodReply(a)
    is AssistantAnswer.Chat -> chatReply(a)
    is AssistantAnswer.Help -> helpReply(a)
}

private fun metricsReply(a: AssistantAnswer.Metrics): Reply {
    if (a.figures.isEmpty()) {
        val question = GuideChoices.periods(AssistantAnswer.ChooseDates(a.understood))
        return question.copy(choices = question.choices.map { it.copy(measures = a.measures) })
    }
    return Reply(
        a.figures.joinToString("\n") { figureReply(it).sentence },
        detail = datesOf(a.understood, a.figures.first().range),
        canRetry = false,
    )
}

private fun helpReply(a: AssistantAnswer.Help) = Reply(
    HelpTopics.answer(a.topic) ?: t("Sorry, I didn't understand that."),
    actions = listOfNotNull(a.open?.let { ReplyAction(t("Take me there"), it, primary = false) }),
)

/** A period as it sits inside a sentence: "You sold ₹500 *today*". */
internal fun periodPhrase(p: PeriodWord): String = when (p) {
    PeriodWord.TODAY -> t("today")
    PeriodWord.YESTERDAY -> t("yesterday")
    PeriodWord.THIS_WEEK -> t("this week")
    PeriodWord.LAST_WEEK -> t("last week")
    PeriodWord.THIS_MONTH -> t("this month")
    PeriodWord.LAST_MONTH -> t("last month")
    PeriodWord.THIS_YEAR -> t("this year")
    PeriodWord.LAST_YEAR -> t("last year")
    PeriodWord.ALL -> t("so far")
}

/** A suggestion, as a question the owner could have typed. One ending in "…" needs a name, typed next. */
@Suppress("CyclomaticComplexMethod") // One plain t() per question, so the translation tests see every one.
internal fun askLabel(i: AssistantIntent): String = when (i) {
    AssistantIntent.SALES -> t("How much did I sell today?")
    AssistantIntent.BILL_COUNT -> t("How many bills today?")
    AssistantIntent.WHO_OWES_ME -> t("Who owes me money?")
    AssistantIntent.PARTY_BALANCE -> t("Balance of a party…")
    AssistantIntent.LOW_STOCK -> t("What is running low?")
    AssistantIntent.ITEM_STOCK -> t("Stock of an item…")
    AssistantIntent.CASH -> t("How much cash do I have?")
    AssistantIntent.BANK -> t("What is my bank balance?")
    AssistantIntent.PROFIT -> t("What is my profit this month?")
    AssistantIntent.EXPENSES -> t("What are my expenses this month?")
    AssistantIntent.PURCHASES -> t("What did I buy this month?")
    AssistantIntent.REORDER -> t("What should I reorder?")
    AssistantIntent.EXPIRING -> t("What is expiring soon?")
    AssistantIntent.OVERDUE -> t("Which bills are overdue?")
    AssistantIntent.WHOM_I_OWE -> t("Whom do I owe money?")
    AssistantIntent.NEW_SALE -> t("Make a new bill")
    AssistantIntent.RECEIVE_PAYMENT -> t("Receive a payment")
    AssistantIntent.OPEN_PARTY -> t("Open a party…")
    AssistantIntent.OPEN_ITEM -> t("Open an item…")
    AssistantIntent.BEST_SELLERS -> t("What sells the most?")
    AssistantIntent.STOCK_VALUE -> t("What is my stock worth?")
    AssistantIntent.UNKNOWN -> ""
}

/** The dates a figure is for, as a small line under the sentence ("1 Dec 2026 – 17 Dec 2026"); null for "so far". */
internal fun datesOf(u: Understood, range: LongRange?): String? {
    if (range == null || AssistantAnswerer.periodFor(u) == PeriodWord.ALL) return null
    val from = range.first.dateStr()
    val to = range.last.dateStr()
    return if (from == to) from else "$from – $to"
}

// ---------- party, item ----------

private fun balanceReply(a: AssistantAnswer.PartyBalance): Reply {
    val name = a.party.name
    val open = listOf(ReplyAction(t("Open {0}'s page", name), a.open))
    val owed = moneyAbs(a.balance)
    return when {
        a.balance > SETTLED -> Reply(t("{0} owes you {1}.", name, owed), figure = owed, tone = GOOD, actions = open)
        a.balance < -SETTLED -> Reply(t("You owe {0} {1}.", name, owed), figure = owed, tone = BAD, actions = open)
        else -> Reply(t("{0} is all settled. Nothing pending.", name), actions = open)
    }
}

private fun stockReply(a: AssistantAnswer.ItemStock): Reply {
    val name = a.item.name
    val qty = withUnit(a.qty, a.item.unit)
    val open = listOf(ReplyAction(t("Open {0}", name), a.open))
    val sentence = when {
        a.qty < -NO_STOCK -> t("{0} shows {1} in stock, which is below zero. Please check the stock.", name, qty)
        a.qty <= NO_STOCK -> t("{0} is out of stock.", name)
        else -> t("You have {1} of {0} in stock.", name, qty)
    }
    return Reply(sentence, figure = qty, tone = if (a.qty <= NO_STOCK) BAD else NEUTRAL, actions = open)
}

// ---------- lists ----------

private fun listReply(a: AssistantAnswer.Rows): Reply {
    val n = a.rows.size
    val shown = a.rows.take(MAX_ROWS).map { rowOf(a.understood, it) }
    val more = if (n > MAX_ROWS) t("and {0} more", n - MAX_ROWS) else null
    val report = (a.open as? AssistantAction.Report)?.let { listOf(ReplyAction(t("Open report"), it)) }.orEmpty()
    return Reply(
        listSentence(a),
        detail = listDetail(a),
        rows = shown,
        more = more,
        actions = if (n == 0) emptyList() else report,
    )
}

/** An empty and a full sentence for each of the 7 lists. */
private fun listSentence(a: AssistantAnswer.Rows): String {
    val n = a.rows.size
    val total = moneyAbs(a.total ?: 0.0)
    val p = periodPhrase(AssistantAnswerer.periodFor(a.understood))
    return when (a.understood.intent) {
        AssistantIntent.WHO_OWES_ME -> none(
            n,
            t("Nobody owes you money right now."),
            tn(n, "{0} person owes you {1} in total.", "{0} people owe you {1} in total.", total),
        )

        AssistantIntent.WHOM_I_OWE -> none(
            n,
            t("You don't owe anyone right now."),
            tn(n, "You owe {1} to {0} person in total.", "You owe {1} to {0} people in total.", total),
        )

        AssistantIntent.LOW_STOCK ->
            none(n, t("No item is running low."), tn(n, "{0} item is running low.", "{0} items are running low."))

        AssistantIntent.REORDER -> none(
            n,
            t("Nothing to reorder right now."),
            tn(n, "{0} item needs reordering.", "{0} items need reordering."),
        )

        AssistantIntent.EXPIRING ->
            none(n, t("Nothing is expiring soon."), tn(n, "{0} item is expiring soon.", "{0} items are expiring soon."))

        AssistantIntent.OVERDUE -> none(
            n,
            t("No bills are overdue."),
            tn(n, "{0} bill is overdue, {1} in total.", "{0} bills are overdue, {1} in total.", total),
        )

        else -> none(
            n,
            t("No sales {0}, so no best sellers yet.", p),
            t("Your best seller {0} is {1}.", p, a.rows.firstOrNull()?.label.orEmpty()),
        )
    }
}

private fun none(n: Int, empty: String, full: String) = if (n == 0) empty else full

/** The small line under a list's sentence: the days looked ahead, or the dates of the best sellers. */
private fun listDetail(a: AssistantAnswer.Rows): String? = when (a.understood.intent) {
    AssistantIntent.EXPIRING -> (a.understood.days ?: EXPIRY_DAYS).let { tn(it, "Next {0} day", "Next {0} days") }
    AssistantIntent.BEST_SELLERS -> datesOf(a.understood, a.range)
    else -> null
}

private fun rowOf(u: Understood, r: Row): ReplyRow {
    val qty = withUnit(r.qty ?: 0.0, r.unit)
    return when (u.intent) {
        AssistantIntent.LOW_STOCK -> ReplyRow(r.label, qty)

        AssistantIntent.REORDER -> ReplyRow(r.label, t("Order {0}", qty))

        AssistantIntent.EXPIRING -> ReplyRow(r.label, r.date?.let { t("Expires {0}", it.dateStr()) }.orEmpty(), qty)

        AssistantIntent.OVERDUE ->
            ReplyRow(r.label, moneyAbs(r.amount ?: 0.0), r.date?.let { t("Due {0}", it.dateStr()) })

        else -> ReplyRow(r.label, moneyAbs(r.amount ?: 0.0))
    }
}

// ---------- commands ----------

private fun commandReply(a: AssistantAnswer.Open): Reply {
    val u = a.understood
    return when (val action = a.action) {
        is AssistantAction.NewEntry -> entryReply(action, u.parties.singleOrNull()?.name)

        is AssistantAction.OpenParty -> u.parties.singleOrNull()?.name.orEmpty().let { name ->
            val open = ReplyAction(t("Open {0}'s page", name), action, primary = true)
            Reply(t("Ready to open {0}'s page.", name), actions = listOf(open))
        }

        else -> u.items.singleOrNull()?.name.orEmpty().let { name ->
            Reply(t("Ready to open {0}.", name), actions = listOf(ReplyAction(t("Open {0}", name), action, true)))
        }
    }
}

/** A new bill or payment: nothing is saved here; the form opens with the party filled in. */
private fun entryReply(action: AssistantAction.NewEntry, party: String?): Reply {
    if (action.type != EntryType.PAYMENT_IN) {
        val sentence = if (party != null) {
            t("Ready to make a new bill for {0}.", party)
        } else {
            t("Ready to make a new bill.")
        }
        return Reply(sentence, actions = listOf(ReplyAction(t("Start sale"), action, primary = true)))
    }
    val sentence = if (party != null) {
        t("Ready to receive a payment from {0}.", party)
    } else {
        t("Ready to receive a payment.")
    }
    // The payment form fills its amount from the bills, so the amount said is only repeated here for the owner.
    val said = action.amount?.let { t("You said {0}. Please enter the amount on the next screen.", moneyAbs(it)) }
    return Reply(sentence, detail = said, actions = listOf(ReplyAction(t("Receive payment"), action, primary = true)))
}

// ---------- when there is no answer ----------

private fun whichOneReply(a: AssistantAnswer.WhichOne): Reply {
    val u = a.understood.copy(alternatives = emptyList())
    val parties = a.parties.isNotEmpty()
    val choices = if (parties) {
        // Two parties of one name are told apart by their phone.
        val names = a.parties.groupingBy { it.name }.eachCount()
        a.parties.map { p ->
            val label = if ((names[p.name] ?: 0) > 1 && p.phone.isNotBlank()) "${p.name} · ${p.phone}" else p.name
            Choice(label, u.copy(parties = listOf(p), items = emptyList()))
        }
    } else {
        a.items.map { Choice(it.name, u.copy(items = listOf(it), parties = emptyList())) }
    }
    val sentence = if (parties) {
        t("I found more than one party with that name. Which one?")
    } else {
        t("I found more than one item with that name. Which one?")
    }
    val narrow = if (choices.size > MAX_CHOICES) t("Type more of the name to narrow it down.") else null
    return Reply(sentence, detail = narrow, choices = choices.take(MAX_CHOICES), canRetry = false)
}

private fun notFoundReply(a: AssistantAnswer.NotFound): Reply {
    val name = a.understood.notFound.trim()
    val sentence = when {
        name.isEmpty() -> t("I couldn't find that name in your shop. Please check the spelling.")
        a.understood.intent in ITEM_QUESTIONS -> t("I couldn't find an item named “{0}”.", name)
        a.understood.intent in PARTY_QUESTIONS -> t("I couldn't find a party named “{0}”.", name)
        else -> t("I couldn't find “{0}” in your shop.", name)
    }
    return Reply(sentence)
}

private fun notAllowedReply(a: AssistantAnswer.NotAllowed): Reply {
    val sentence = if (a.understood.intent in COMMANDS) {
        t("Sorry, your role can't do this. Please ask the shop owner.")
    } else {
        t("Sorry, your role can't see this. Please ask the shop owner.")
    }
    return Reply(sentence, canRetry = false)
}

private fun notUnderstoodReply(a: AssistantAnswer.NotUnderstood): Reply {
    val sentence = when {
        a.suggestions.isEmpty() -> t("Sorry, I didn't understand that.")
        a.understood.intent == AssistantIntent.UNKNOWN -> GuideChoices.scope()
        else -> t("Did you mean:")
    }
    return Reply(sentence, suggestions = a.suggestions, canRetry = false)
}

/** Everyday words, answered as a person at the counter would, and back to the shop. */
private fun chatReply(a: AssistantAnswer.Chat): Reply {
    val offer = a.suggestions
    return when (a.kind) {
        SmallTalkKind.HELLO -> Reply(t("Hello! What would you like to know about your shop?"), suggestions = offer)

        SmallTalkKind.HOW_ARE_YOU ->
            Reply(t("I'm doing well, thank you! How can I help with your shop today?"), suggestions = offer)

        SmallTalkKind.THANKS -> Reply(t("You're welcome! Ask me anything else about your shop."))

        SmallTalkKind.BYE -> Reply(t("Bye! I'm here whenever you need me."))

        SmallTalkKind.OKAY -> Reply(t("Okay. Ask me anything about your shop whenever you're ready."))

        SmallTalkKind.WHO_ARE_YOU -> Reply(
            t("I'm the StockBook assistant."),
            detail = t("I answer from your own shop's records, right on this phone, even without internet."),
            suggestions = offer,
        )

        SmallTalkKind.HELP -> Reply(
            t("I can tell you your sales, bills, profit, expenses, cash and bank balance."),
            detail = t("I can also tell you who owes you, what is running low, an item's stock, and start a bill."),
            suggestions = offer,
        )
    }.copy(canRetry = false)
}

/** "12.5 kg": a quantity and its unit. */
internal fun withUnit(qty: Double, unit: String): String =
    listOf(qty.q(), unit.trim()).filter { it.isNotEmpty() }.joinToString(" ")

private val GOOD = FigureTone.GOOD
private val BAD = FigureTone.BAD
private val NEUTRAL = FigureTone.NEUTRAL

/** A balance this close to zero is settled (paise left over by rounding). */
internal const val SETTLED = 0.004

/** Stock this close to zero is none. */
private const val NO_STOCK = 0.0005

/** Rows shown in a list reply; "Open report" has the rest. */
internal const val MAX_ROWS = 5

/** Names offered when "Which one?" is asked. */
internal const val MAX_CHOICES = 6

private const val EXPIRY_DAYS = 30

private val ITEM_QUESTIONS = setOf(AssistantIntent.ITEM_STOCK, AssistantIntent.OPEN_ITEM)
private val PARTY_QUESTIONS = setOf(
    AssistantIntent.PARTY_BALANCE,
    AssistantIntent.OPEN_PARTY,
    AssistantIntent.NEW_SALE,
    AssistantIntent.RECEIVE_PAYMENT,
)
private val COMMANDS = setOf(
    AssistantIntent.NEW_SALE,
    AssistantIntent.RECEIVE_PAYMENT,
    AssistantIntent.OPEN_PARTY,
    AssistantIntent.OPEN_ITEM,
)
