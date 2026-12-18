package com.stockbook.app

import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Item
import com.stockbook.app.data.Party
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
import com.stockbook.app.data.assistant.PeriodWord
import com.stockbook.app.data.assistant.SmallTalkKind
import com.stockbook.app.data.assistant.Understood
import com.stockbook.app.ui.assistant.AssistantAction
import com.stockbook.app.ui.assistant.AssistantAnswer
import com.stockbook.app.ui.assistant.AssistantAnswerer
import com.stockbook.app.ui.assistant.FigureTone
import com.stockbook.app.ui.assistant.MAX_CHOICES
import com.stockbook.app.ui.assistant.MAX_ROWS
import com.stockbook.app.ui.assistant.Reply
import com.stockbook.app.ui.assistant.Row
import com.stockbook.app.ui.assistant.askLabel
import com.stockbook.app.ui.assistant.replyFor
import com.stockbook.app.util.Period
import com.stockbook.app.util.money
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Ask StockBook": what the assistant says for each answer, in English (the other languages are the same phrases). */
class AssistantReplyTest {
    private val ravi = Party(id = "p1", name = "Ravi")
    private val sugar = Item(id = "i1", name = "Sugar", unit = "kg")
    private val today = Period.TODAY.range()
    private val report = AssistantAction.Report("daybook", today)

    private fun figure(i: AssistantIntent, amount: Double, count: Int? = null, period: PeriodWord? = null): Reply {
        val range = AssistantAnswerer.rangeOf(period ?: PeriodWord.TODAY)
        return replyFor(AssistantAnswer.Figure(Understood(i, period), range, amount, count, open = report))
    }

    private fun rows(i: AssistantIntent, n: Int, total: Double? = null, days: Int? = null) = replyFor(
        AssistantAnswer.Rows(
            Understood(i, days = days),
            null,
            (1..n).map { Row("Name $it", amount = 10.0 * it, qty = it.toDouble(), date = 0L, unit = "pcs") },
            total,
            AssistantAction.Report("low", null),
        ),
    )

    private fun open(u: Understood, action: AssistantAction) = replyFor(AssistantAnswer.Open(u, action))

    private fun Reply.has(text: String) = assertTrue("“$sentence” should contain “$text”", text in sentence)

    @Test fun salesSayTheMoneyTheBillsAndThePeriod() {
        val r = figure(SALES, 10_200.0, 14)
        assertEquals("You sold ${money(10_200.0)} today in 14 bills.", r.sentence)
        assertEquals(money(10_200.0), r.figure)
        assertEquals("You sold ${money(50.0)} today in 1 bill.", figure(SALES, 50.0, 1).sentence)
        assertEquals("Open report", r.actions.single().label)
        assertTrue("the dates are under the sentence", r.detail!!.isNotBlank())
    }

    @Test fun noSalesIsSaidPlainlyWithNoFigure() {
        val r = figure(SALES, 0.0, 0)
        assertEquals("No sales yet today.", r.sentence)
        assertNull(r.figure)
        assertEquals("No sales yesterday.", figure(SALES, 0.0, 0, PeriodWord.YESTERDAY).sentence)
    }

    @Test fun moreReturnsThanSalesIsSaidAsSuch() {
        val r = figure(SALES, -300.0, 0)
        assertEquals("Returns were more than sales today: ${money(300.0)}.", r.sentence)
        assertEquals(FigureTone.BAD, r.tone)
    }

    @Test fun salesForAPartyOrAnItemNameThem() {
        val month = AssistantAnswerer.rangeOf(PeriodWord.THIS_MONTH)
        val party = Understood(SALES, PeriodWord.THIS_MONTH, parties = listOf(ravi))
        val forRavi = replyFor(AssistantAnswer.Figure(party, month, 900.0, 3))
        assertEquals("Ravi bought ${money(900.0)} this month in 3 bills.", forRavi.sentence)
        val item = Understood(SALES, items = listOf(sugar))
        assertEquals("No sales of Sugar today.", replyFor(AssistantAnswer.Figure(item, today, 0.0, 0)).sentence)
    }

    @Test fun billsCountOneAndMany() {
        assertEquals("You made 1 bill today.", figure(BILL_COUNT, 50.0, 1).sentence)
        assertEquals("You made 14 bills today.", figure(BILL_COUNT, 50.0, 14).sentence)
        assertEquals("14 bills", figure(BILL_COUNT, 50.0, 14).figure)
        assertEquals("No bills made yet today.", figure(BILL_COUNT, 0.0, 0).sentence)
    }

    @Test fun profitLossAndEven() {
        val month = PeriodWord.THIS_MONTH
        assertEquals(FigureTone.GOOD, figure(PROFIT, 500.0, period = month).tone)
        figure(PROFIT, 500.0, period = month).has("profit of ${money(500.0)} this month")
        figure(PROFIT, -200.0, period = month).has("loss of ${money(200.0)}")
        assertEquals("You broke even this month.", figure(PROFIT, 0.0, period = month).sentence)
    }

    @Test fun purchasesAndExpenses() {
        val month = PeriodWord.THIS_MONTH
        figure(PURCHASES, 4_000.0, 2, month).has("bought goods worth ${money(4_000.0)} this month")
        assertEquals("No purchases this month.", figure(PURCHASES, 0.0, 0, month).sentence)
        assertEquals("No expenses this month.", figure(EXPENSES, 0.0, period = month).sentence)
        figure(EXPENSES, 300.0, period = month).has("expenses this month are ${money(300.0)}")
    }

    @Test fun cashAndBankAboveAtAndBelowZero() {
        val cash = { v: Double -> replyFor(AssistantAnswer.Figure(Understood(CASH), null, v)) }
        assertEquals("You have ${money(283.0)} cash in hand.", cash(283.0).sentence)
        assertEquals("You have no cash in hand.", cash(0.0).sentence)
        assertEquals("Cash in hand is below zero: ${money(-283.3)}.", cash(-283.3).sentence)
        assertEquals(FigureTone.BAD, cash(-283.3).tone)
        assertNull("a figure for now has no dates", cash(283.0).detail)
        val bank = replyFor(AssistantAnswer.Figure(Understood(BANK), null, 0.0))
        assertEquals("Your bank balance is zero.", bank.sentence)
        val stock = replyFor(AssistantAnswer.Figure(Understood(STOCK_VALUE), null, 9_000.0))
        assertEquals("Your stock is worth ${money(9_000.0)}.", stock.sentence)
    }

    @Test fun aPartysBalanceSaysWhoOwesWhom() {
        val u = Understood(PARTY_BALANCE, parties = listOf(ravi))
        val open = AssistantAction.OpenParty("p1")
        val owes = replyFor(AssistantAnswer.PartyBalance(u, ravi, 101.91, open))
        assertEquals("Ravi owes you ${money(101.91)}.", owes.sentence)
        assertEquals(FigureTone.GOOD, owes.tone)
        assertEquals("Open Ravi's page", owes.actions.single().label)
        val owed = replyFor(AssistantAnswer.PartyBalance(u, ravi, -50.0, open))
        assertEquals("You owe Ravi ${money(50.0)}.", owed.sentence)
        val settled = replyFor(AssistantAnswer.PartyBalance(u, ravi, 0.003, open))
        assertEquals("Ravi is all settled. Nothing pending.", settled.sentence)
        assertNull(settled.figure)
    }

    @Test fun anItemsStockInStockOutAndBelowZero() {
        val u = Understood(ITEM_STOCK, items = listOf(sugar))
        val open = AssistantAction.OpenItem("i1")
        val some = replyFor(AssistantAnswer.ItemStock(u, sugar, 12.0, open))
        assertEquals("You have 12 kg of Sugar in stock.", some.sentence)
        assertEquals("Sugar is out of stock.", replyFor(AssistantAnswer.ItemStock(u, sugar, 0.0, open)).sentence)
        val below = replyFor(AssistantAnswer.ItemStock(u, sugar, -3.0, open))
        below.has("below zero")
        assertEquals(FigureTone.BAD, below.tone)
    }

    @Test fun listsSayHowManyShowFiveAndCountTheRest() {
        val seven = rows(LOW_STOCK, 7)
        assertEquals("7 items are running low.", seven.sentence)
        assertEquals(MAX_ROWS, seven.rows.size)
        assertEquals("and 2 more", seven.more)
        assertEquals("1 pcs", seven.rows.first().value)
        assertEquals("1 item is running low.", rows(LOW_STOCK, 1).sentence)
        assertNull(rows(LOW_STOCK, 5).more)
    }

    @Test fun anEmptyListSaysSoAndOffersNoReport() {
        val empty = rows(WHO_OWES_ME, 0, 0.0)
        assertEquals("Nobody owes you money right now.", empty.sentence)
        assertTrue(empty.actions.isEmpty())
        assertEquals("No item is running low.", rows(LOW_STOCK, 0).sentence)
        assertEquals("Nothing to reorder right now.", rows(REORDER, 0).sentence)
        assertEquals("Nothing is expiring soon.", rows(EXPIRING, 0).sentence)
        assertEquals("No bills are overdue.", rows(OVERDUE, 0, 0.0).sentence)
        assertEquals("You don't owe anyone right now.", rows(WHOM_I_OWE, 0, 0.0).sentence)
    }

    @Test fun owedTotalsAreSaidWithoutASign() {
        assertEquals("3 people owe you ${money(600.0)} in total.", rows(WHO_OWES_ME, 3, 600.0).sentence)
        assertEquals("You owe ${money(600.0)} to 3 people in total.", rows(WHOM_I_OWE, 3, -600.0).sentence)
        assertEquals("1 bill is overdue, ${money(10.0)} in total.", rows(OVERDUE, 1, 10.0).sentence)
    }

    @Test fun expiringSaysHowFarAheadItLooked() {
        assertEquals("Next 30 days", rows(EXPIRING, 2).detail)
        assertEquals("Next 1 day", rows(EXPIRING, 2, days = 1).detail)
        assertTrue(rows(EXPIRING, 2).rows.first().value.startsWith("Expires "))
    }

    @Test fun bestSellersNameTheTopOne() {
        rows(BEST_SELLERS, 3).has("best seller this month is Name 1")
    }

    @Test fun commandsWaitForATapAndNeverSave() {
        val sale = open(Understood(NEW_SALE, parties = listOf(ravi)), AssistantAction.NewEntry(EntryType.SALE, "p1"))
        assertEquals("Ready to make a new bill for Ravi.", sale.sentence)
        assertTrue(sale.actions.single().primary)
        assertEquals("Start sale", sale.actions.single().label)
        val pay = open(Understood(RECEIVE_PAYMENT), AssistantAction.NewEntry(EntryType.PAYMENT_IN, null, 500.0))
        assertEquals("Ready to receive a payment.", pay.sentence)
        assertEquals("You said ${money(500.0)}. Please enter the amount on the next screen.", pay.detail)
        val party = open(Understood(OPEN_PARTY, parties = listOf(ravi)), AssistantAction.OpenParty("p1"))
        assertEquals("Open Ravi's page", party.actions.single().label)
        val item = open(Understood(OPEN_ITEM, items = listOf(sugar)), AssistantAction.OpenItem("i1"))
        assertEquals("Open Sugar", item.actions.single().label)
    }

    @Test fun whichOneOffersAtMostSixAndToldApartByPhone() {
        val many = (1..8).map { Party(id = "r$it", name = "Ramesh", phone = "98000000$it") }
        val r = replyFor(AssistantAnswer.WhichOne(Understood(PARTY_BALANCE, parties = many), many, emptyList()))
        assertEquals(MAX_CHOICES, r.choices.size)
        assertEquals("Ramesh · 980000001", r.choices.first().label)
        assertEquals(listOf(many.first()), r.choices.first().understood.parties)
        assertEquals("Type more of the name to narrow it down.", r.detail)
        assertFalse(r.canRetry)
    }

    @Test fun notFoundSaysWhatWasLookedFor() {
        val notFound = { i: AssistantIntent, name: String ->
            replyFor(AssistantAnswer.NotFound(Understood(i, notFound = name)))
        }
        assertEquals("I couldn't find a party named “Ramsh”.", notFound(PARTY_BALANCE, "Ramsh").sentence)
        assertEquals("I couldn't find an item named “Sugr”.", notFound(ITEM_STOCK, "Sugr").sentence)
        assertEquals("I couldn't find “xyz” in your shop.", notFound(SALES, "xyz").sentence)
        notFound(SALES, "").has("check the spelling")
    }

    @Test fun aRefusalIsPoliteAndSaysWhomToAsk() {
        replyFor(AssistantAnswer.NotAllowed(Understood(CASH))).has("can't see this. Please ask the shop owner.")
        replyFor(AssistantAnswer.NotAllowed(Understood(NEW_SALE))).has("can't do this")
    }

    @Test fun notUnderstoodOffersQuestionsToTap() {
        val r = replyFor(AssistantAnswer.NotUnderstood(Understood(UNKNOWN), listOf(SALES, CASH)))
        assertEquals("Sorry, I didn't understand that. You can ask:", r.sentence)
        assertEquals(listOf(SALES, CASH), r.suggestions)
        assertFalse(r.canRetry)
        val unsure = Understood(CASH, alternatives = listOf(BANK))
        assertEquals("Did you mean:", replyFor(AssistantAnswer.NotUnderstood(unsure, listOf(CASH, BANK))).sentence)
        val nothing = replyFor(AssistantAnswer.NotUnderstood(Understood(UNKNOWN), emptyList()))
        assertEquals("Sorry, I didn't understand that.", nothing.sentence)
    }

    @Test fun hiAndThanksAreAnsweredKindlyAndLeadBackToTheShop() {
        val chat = { kind: SmallTalkKind ->
            replyFor(AssistantAnswer.Chat(Understood(UNKNOWN), kind, listOf(SALES, CASH)))
        }
        val hello = chat(SmallTalkKind.HELLO)
        assertEquals("Hello! What would you like to know about your shop?", hello.sentence)
        assertEquals(listOf(SALES, CASH), hello.suggestions)
        assertTrue("thanks needs no list of questions", chat(SmallTalkKind.THANKS).suggestions.isEmpty())
        chat(SmallTalkKind.WHO_ARE_YOU).has("StockBook assistant")
        assertTrue(chat(SmallTalkKind.WHO_ARE_YOU).detail!!.contains("without internet"))
        SmallTalkKind.entries.forEach { kind ->
            val r = chat(kind)
            assertTrue(r.sentence.isNotBlank())
            assertFalse("$kind: nothing to take back", r.canRetry)
            assertNull("$kind: no figure", r.figure)
        }
    }

    @Test fun everyQuestionHasItsOwnTapLabel() {
        val labels = AssistantIntent.entries.filter { it != UNKNOWN }.map(::askLabel)
        assertTrue(labels.all { it.isNotBlank() })
        assertEquals(labels.size, labels.toSet().size)
    }

    @Test fun noSentenceLeavesAPlaceholderUnfilled() {
        val replies = AssistantIntent.entries.filter { it != UNKNOWN }.flatMap { i ->
            listOf(figure(i, 0.0, 0), figure(i, 25.0, 2), figure(i, -25.0, 0), rows(i, 0, 0.0), rows(i, 7, 70.0))
        }
        replies.forEach { assertFalse(it.sentence, Regex("""\{\d}""").containsMatchIn(it.sentence)) }
    }
}
