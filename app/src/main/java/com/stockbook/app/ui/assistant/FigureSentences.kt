package com.stockbook.app.ui.assistant

import com.stockbook.app.data.assistant.AssistantIntent
import com.stockbook.app.data.assistant.PeriodWord
import com.stockbook.app.util.money
import com.stockbook.app.util.moneyAbs
import com.stockbook.app.util.t
import com.stockbook.app.util.tn
import kotlin.math.abs

/**
 * What the assistant says for one figure ([replyFor]): sales, bills and purchases for a period (for one party or item
 * when named), profit, expenses, stock value, cash and bank. The sentence names the period, the party or item; the
 * dates under it show exactly what was added up, so a question taken wrongly can't pass for the right answer.
 */
internal fun figureReply(a: AssistantAnswer.Figure): Reply {
    val report = (a.open as? AssistantAction.Report)?.let { listOf(ReplyAction(t("Open report"), it)) }.orEmpty()
    val base = when (a.understood.intent) {
        AssistantIntent.SALES -> sales(a)
        AssistantIntent.BILL_COUNT -> bills(a)
        AssistantIntent.PURCHASES -> purchases(a)
        AssistantIntent.PROFIT -> profit(a)
        AssistantIntent.EXPENSES -> expenses(a)
        AssistantIntent.CASH, AssistantIntent.BANK -> account(a)
        else -> stockValue(a)
    }
    return base.copy(detail = base.detail ?: datesOf(a.understood, a.range), actions = report)
}

/** Nothing at all: no bill and no money. */
private fun AssistantAnswer.Figure.isNothing() = (count ?: 0) == 0 && abs(amount) <= SETTLED

private fun AssistantAnswer.Figure.period(): PeriodWord = AssistantAnswerer.periodFor(understood)

private fun sales(a: AssistantAnswer.Figure): Reply {
    val p = periodPhrase(a.period())
    val bills = a.count ?: 0
    val m = money(a.amount)
    val party = a.understood.parties.singleOrNull()?.name
    val item = a.understood.items.singleOrNull()?.name
    val sentence = when {
        a.amount < -SETTLED -> t("Returns were more than sales {0}: {1}.", p, moneyAbs(a.amount))
        party != null && a.isNothing() -> t("No sales to {0} {1}.", party, p)
        party != null -> tn(bills, "{1} bought {2} {3} in {0} bill.", "{1} bought {2} {3} in {0} bills.", party, m, p)
        item != null && a.isNothing() -> t("No sales of {0} {1}.", item, p)
        item != null -> tn(bills, "{1} sold for {2} {3} in {0} bill.", "{1} sold for {2} {3} in {0} bills.", item, m, p)
        a.isNothing() && a.period() == PeriodWord.TODAY -> t("No sales yet today.")
        a.isNothing() -> t("No sales {0}.", p)
        else -> tn(bills, "You sold {1} {2} in {0} bill.", "You sold {1} {2} in {0} bills.", m, p)
    }
    return Reply(sentence, figure = if (a.isNothing()) null else m, tone = toneOf(a.amount, goodWhenUp = false))
}

private fun bills(a: AssistantAnswer.Figure): Reply {
    val p = periodPhrase(a.period())
    val n = a.count ?: 0
    val party = a.understood.parties.singleOrNull()?.name
    val item = a.understood.items.singleOrNull()?.name
    val sentence = when {
        party != null && n == 0 -> t("No bills for {0} {1}.", party, p)
        party != null -> tn(n, "{0} bill for {1} {2}.", "{0} bills for {1} {2}.", party, p)
        item != null && n == 0 -> t("No bills with {0} {1}.", item, p)
        item != null -> tn(n, "{0} bill with {1} {2}.", "{0} bills with {1} {2}.", item, p)
        n == 0 && a.period() == PeriodWord.TODAY -> t("No bills made yet today.")
        n == 0 -> t("No bills made {0}.", p)
        else -> tn(n, "You made {0} bill {1}.", "You made {0} bills {1}.", p)
    }
    return Reply(sentence, figure = if (n == 0) null else tn(n, "{0} bill", "{0} bills"))
}

private fun purchases(a: AssistantAnswer.Figure): Reply {
    val p = periodPhrase(a.period())
    val m = money(a.amount)
    val party = a.understood.parties.singleOrNull()?.name
    val item = a.understood.items.singleOrNull()?.name
    val sentence = when {
        a.amount < -SETTLED -> t("Returns were more than purchases {0}: {1}.", p, moneyAbs(a.amount))
        party != null && a.isNothing() -> t("No purchases from {0} {1}.", party, p)
        party != null -> t("Purchases from {0} {1}: {2}.", party, p, m)
        item != null && a.isNothing() -> t("No purchases of {0} {1}.", item, p)
        item != null -> t("Purchases of {0} {1}: {2}.", item, p, m)
        a.isNothing() -> t("No purchases {0}.", p)
        else -> t("You bought goods worth {0} {1}.", m, p)
    }
    return Reply(sentence, figure = if (a.isNothing()) null else m)
}

private fun profit(a: AssistantAnswer.Figure): Reply {
    val p = periodPhrase(a.period())
    val sentence = when {
        a.amount > SETTLED -> t("You made a profit of {0} {1}.", moneyAbs(a.amount), p)
        a.amount < -SETTLED -> t("You made a loss of {0} {1}.", moneyAbs(a.amount), p)
        else -> t("You broke even {0}.", p)
    }
    return Reply(sentence, figure = money(a.amount), tone = toneOf(a.amount, goodWhenUp = true))
}

private fun expenses(a: AssistantAnswer.Figure): Reply {
    val p = periodPhrase(a.period())
    if (abs(a.amount) <= SETTLED) return Reply(t("No expenses {0}.", p))
    return Reply(t("Your expenses {0} are {1}.", p, money(a.amount)), figure = money(a.amount))
}

private fun stockValue(a: AssistantAnswer.Figure): Reply {
    if (abs(a.amount) <= SETTLED) return Reply(t("No stock value yet."))
    return Reply(t("Your stock is worth {0}.", money(a.amount)), figure = money(a.amount))
}

/** Cash in hand or the bank: below zero is said plainly, as it means an entry is missing. */
private fun account(a: AssistantAnswer.Figure): Reply {
    val cash = a.understood.intent == AssistantIntent.CASH
    val m = money(a.amount)
    val sentence = when {
        a.amount < -SETTLED && cash -> t("Cash in hand is below zero: {0}.", m)
        a.amount < -SETTLED -> t("Your bank balance is below zero: {0}.", m)
        a.amount <= SETTLED && cash -> t("You have no cash in hand.")
        a.amount <= SETTLED -> t("Your bank balance is zero.")
        cash -> t("You have {0} cash in hand.", m)
        else -> t("You have {0} in the bank.", m)
    }
    val rows = a.rows.map { ReplyRow(it.label, money(it.amount ?: 0.0)) }
    val tone = if (a.amount < -SETTLED) FigureTone.BAD else FigureTone.NEUTRAL
    return Reply(sentence, figure = m, tone = tone, rows = rows)
}

/** Red below zero; green above it only where more is good news in itself (profit). */
private fun toneOf(v: Double, goodWhenUp: Boolean): FigureTone = when {
    v < -SETTLED -> FigureTone.BAD
    goodWhenUp && v > SETTLED -> FigureTone.GOOD
    else -> FigureTone.NEUTRAL
}
