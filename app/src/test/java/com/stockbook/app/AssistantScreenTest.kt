package com.stockbook.app

import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Item
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Store
import com.stockbook.app.data.assistant.AssistantIntent
import com.stockbook.app.data.assistant.HelpAsks
import com.stockbook.app.data.assistant.PeriodWord
import com.stockbook.app.data.assistant.Understood
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.ui.ReportViewModel
import com.stockbook.app.ui.assistant.AssistantAction
import com.stockbook.app.ui.assistant.AssistantActions
import com.stockbook.app.ui.assistant.AssistantAnswer
import com.stockbook.app.ui.assistant.AssistantAnswerer
import com.stockbook.app.ui.assistant.AssistantViewModel
import com.stockbook.app.ui.assistant.ChatLog
import com.stockbook.app.ui.assistant.replyFor
import com.stockbook.app.util.Period
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** "Ask StockBook" batch C: where each answer's button goes, and that a report opens on the dates it answered. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AssistantScreenTest {
    private val shop = ShopState().apply {
        writer().apply {
            stores += Store(id = "s1", name = "Main Store")
            settings = settings.copy(currentStoreId = "s1")
            items += Item(id = "i1", storeId = "s1", name = "Soap")
        }
    }
    private val queries = ShopQueries(shop, revision = { 0 }, wallClock = { System.currentTimeMillis() })

    @Before fun mainDispatcher() = Dispatchers.setMain(StandardTestDispatcher())

    @After fun resetMainDispatcher() = Dispatchers.resetMain()

    @Test fun howToQuestionsGetHelpButHowMuchGetsTheActualFigure() {
        val vm =
            AssistantViewModel(queries) { com.stockbook.app.data.rules.AccessPolicy(com.stockbook.app.data.Role.OWNER) }
        val store = androidx.lifecycle.ViewModelStore().apply { put("assistant", vm) }
        try {
            val help = vm.answerOrHelp("how to write an expense") as AssistantAnswer.Help
            assertEquals("record_expense", help.topic)
            val settings = vm.answerOrHelp("Can you tell me about bill settings?") as AssistantAnswer.Help
            assertEquals("bill_settings", settings.topic)
            assertEquals(AssistantAction.OpenRoute(Routes.BUSINESS), settings.open)
            val bill = vm.answerOrHelp("Can you help me to make a new bill?") as AssistantAnswer.Help
            assertEquals("make_sale_bill", bill.topic)
            assertEquals(AssistantAction.OpenRoute(Routes.entryEdit(type = "SALE")), bill.open)
            val sales = vm.answerOrHelp("how much did I sell today") as AssistantAnswer.Figure
            val earlier = vm.answerOrHelp("what about last month?", sales) as AssistantAnswer.Figure
            assertEquals(AssistantIntent.SALES, earlier.understood.intent)
            assertEquals(PeriodWord.LAST_MONTH, earlier.understood.period)
            assertEquals(AssistantAnswerer.rangeOf(PeriodWord.LAST_MONTH), earlier.range)
            assertTrue(vm.answerOrHelp("yesterday", help) !is AssistantAnswer.Figure)
            val filtered = sales.copy(understood = sales.understood.copy(items = listOf(shop.items.single())))
            val itemSales = vm.answerOrHelp("and yesterday?", filtered) as AssistantAnswer.Figure
            assertEquals(filtered.understood.items, itemSales.understood.items)
            val expenses = vm.answerOrHelp("business expenses last week", sales) as AssistantAnswer.Figure
            assertEquals(AssistantIntent.EXPENSES, expenses.understood.intent)
            assertEquals(PeriodWord.LAST_WEEK, expenses.understood.period)
            assertTrue(vm.answerOrHelp("ravi ka bill banao") !is AssistantAnswer.Help)
            assertTrue(vm.answerOrHelp("play some music") is AssistantAnswer.NotUnderstood)
        } finally {
            store.clear()
        }
    }

    @Test fun politeRequestsReachHelpThroughTheChatRouterForEveryTopic() {
        val vm =
            AssistantViewModel(queries) { com.stockbook.app.data.rules.AccessPolicy(com.stockbook.app.data.Role.OWNER) }
        val store = androidx.lifecycle.ViewModelStore().apply { put("assistant", vm) }
        try {
            for ((topic, examples) in HelpAsks.ALL) {
                val question = "Could you please help me with " + examples.first { it.all { c -> c.code < 128 } }
                val answer = vm.answerOrHelp(question)
                assertEquals(question, topic, (answer as? AssistantAnswer.Help)?.topic)
            }
        } finally {
            store.clear()
        }
    }

    @Test fun finishedRepliesBringABurstBackToTheHistoryLimit() {
        val waiting = (0..ChatLog.MAX).map { ex(it, null) }
        val resolved = ChatLog.resolve(waiting, 0, cash)
        assertEquals(ChatLog.MAX, resolved.size)
        assertTrue(resolved.all { it.id > 0 })
    }

    @Test fun eachActionOpensTheAppsOwnScreen() {
        assertEquals("partyDetail/p1", AssistantActions.route(AssistantAction.OpenParty("p1")))
        assertEquals("itemDetail/i1", AssistantActions.route(AssistantAction.OpenItem("i1")))
        assertEquals(
            Routes.entryEdit(type = "SALE", party = "p1"),
            AssistantActions.route(AssistantAction.NewEntry(EntryType.SALE, "p1")),
        )
        assertEquals(
            Routes.entryEdit(type = "PAYMENT_IN"),
            AssistantActions.route(AssistantAction.NewEntry(EntryType.PAYMENT_IN)),
        )
        assertEquals("report/stock", AssistantActions.route(AssistantAction.Report("stock", null)))
        assertEquals("report/profit?from=1&to=2", AssistantActions.route(AssistantAction.Report("profit", 1L..2L)))
    }

    @Test fun aReportOpensOnTheDatesTheAnswerWasFor() {
        val cases = mapOf(
            PeriodWord.TODAY to Period.TODAY,
            PeriodWord.YESTERDAY to Period.YESTERDAY,
            PeriodWord.THIS_MONTH to Period.MONTH,
            PeriodWord.LAST_MONTH to Period.LAST_MONTH,
            PeriodWord.LAST_WEEK to Period.CUSTOM,
            PeriodWord.LAST_YEAR to Period.CUSTOM,
        )
        for ((word, period) in cases) {
            val range = AssistantAnswerer.rangeOf(word)
            val ui = ReportViewModel(queries, "daybook", Dispatchers.Unconfined, range).state
            assertEquals("$word", period, ui.period)
            assertEquals("$word dates", range, ui.period.range(ui.from, ui.to))
        }
    }

    @Test fun aReportWithNoDatesStillOpensOnThisMonth() {
        assertEquals(Period.MONTH, ReportViewModel(queries, "daybook", Dispatchers.Unconfined).state.period)
    }

    private fun ex(id: Int, answer: AssistantAnswer?) = AssistantViewModel.Exchange(id, "q$id", answer)

    private val cash = AssistantAnswer.Figure(Understood(AssistantIntent.CASH), null, 10.0)

    @Test fun theChatKeepsTheNewest20AndNeverAQuestionStillBeingAnswered() {
        val full = (0 until ChatLog.MAX).map { ex(it, cash) }
        val one = ChatLog.trimmed(full + ex(ChatLog.MAX, null))
        assertEquals(ChatLog.MAX, one.size)
        assertEquals("the oldest goes first", 1, one.first().id)
        val waiting = (0 until ChatLog.MAX).map { ex(it, null) } + ex(ChatLog.MAX, null)
        assertEquals("questions still being answered all stay", ChatLog.MAX + 1, ChatLog.trimmed(waiting).size)
    }

    @Test fun anAnswerFillsInItsOwnQuestionInPlace() {
        val list = listOf(ex(1, cash), ex(2, null), ex(3, null))
        val done = ChatLog.resolve(list, 2, cash)
        assertEquals(listOf(1, 2, 3), done.map { it.id })
        assertEquals(cash, done[1].answer)
        assertNull(done[2].answer)
        val gone = ChatLog.resolve(list, 9, cash)
        assertEquals("a question trimmed away meanwhile is left out", list.map { it.id }, gone.map { it.id })
    }

    @Test fun theListScrollsToTheNewestQuestionAfterTheGreeting() {
        assertEquals(0, ChatLog.newestQuestionIndex(emptyList()))
        assertEquals(1, ChatLog.newestQuestionIndex(listOf(ex(0, cash))))
        assertEquals(5, ChatLog.newestQuestionIndex(listOf(ex(0, cash), ex(1, cash), ex(2, null))))
    }

    @Test fun notWhatIMeantIsOnlyUnderTheNewestAnswerThatAnsweredSomething() {
        val unsure = AssistantAnswer.NotUnderstood(Understood(AssistantIntent.UNKNOWN), listOf(AssistantIntent.CASH))
        val retry = { ex: AssistantViewModel.Exchange, list: List<AssistantViewModel.Exchange> ->
            ChatLog.showRetry(ex, replyFor(ex.answer ?: cash), list)
        }
        val list = listOf(ex(0, cash), ex(1, cash))
        assertFalse(retry(list[0], list))
        assertTrue(retry(list[1], list))
        val last = listOf(ex(0, cash), ex(1, unsure))
        assertFalse("“didn't understand” already offers what to ask", retry(last[1], last))
        assertFalse("not while it is being answered", retry(ex(2, null), listOf(ex(2, null))))
    }
}
