package com.stockbook.app

import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Item
import com.stockbook.app.data.Role
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Store
import com.stockbook.app.data.assistant.AssistantIntent
import com.stockbook.app.data.assistant.GuideTopic
import com.stockbook.app.data.assistant.HelpAsks
import com.stockbook.app.data.assistant.PeriodWord
import com.stockbook.app.data.assistant.Understood
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.ui.ReportViewModel
import com.stockbook.app.ui.assistant.AssistantAction
import com.stockbook.app.ui.assistant.AssistantActions
import com.stockbook.app.ui.assistant.AssistantAnswer
import com.stockbook.app.ui.assistant.AssistantAnswerer
import com.stockbook.app.ui.assistant.AssistantViewModel
import com.stockbook.app.ui.assistant.ChatLog
import com.stockbook.app.ui.assistant.GuideChoices
import com.stockbook.app.ui.assistant.HelpDirectory
import com.stockbook.app.ui.assistant.HelpSection
import com.stockbook.app.ui.assistant.HelpTopics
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
    private val shop = ShopState()
    private val writer = shop.writer().apply {
        stores += Store(id = "s1", name = "Main Store")
        settings = settings.copy(currentStoreId = "s1")
        items += Item(id = "i1", storeId = "s1", name = "Soap")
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

    @Test fun misspeltPurchaseHelpOpensOnlyTheAllowedPurchaseForm() {
        var role = com.stockbook.app.data.Role.OWNER
        val vm = AssistantViewModel(queries) { com.stockbook.app.data.rules.AccessPolicy(role) }
        val store = androidx.lifecycle.ViewModelStore().apply { put("assistant", vm) }
        try {
            for (question in listOf("can you help me to make a purchase?", "can u hlp me to make a purchse")) {
                val help = vm.answerOrHelp(question) as AssistantAnswer.Help
                assertEquals("make_purchase", help.topic)
                assertEquals(AssistantAction.OpenRoute(Routes.entryEdit(type = "PURCHASE")), help.open)
            }
            role = com.stockbook.app.data.Role.VIEWER
            val restricted = vm.answerOrHelp("can you help me make a purcahse?") as AssistantAnswer.Help
            assertNull(restricted.open)
            assertTrue(shop.entries.isEmpty())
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

    @Test fun independentlyWordedQuestionsReachEveryHelpTopic() {
        val vm =
            AssistantViewModel(queries) { com.stockbook.app.data.rules.AccessPolicy(com.stockbook.app.data.Role.OWNER) }
        val store = androidx.lifecycle.ViewModelStore().apply { put("assistant", vm) }
        val cases = listOf("shopkeeper-questions", "paraphrases").flatMap { name ->
            checkNotNull(javaClass.getResource("/assistant/$name.txt")).readText().trim().lines()
        }
        val misses = mutableListOf<String>()
        try {
            assertEquals(HelpAsks.ALL.keys, cases.map { it.substringBefore('|') }.toSet())
            for (case in cases) {
                val topic = case.substringBefore('|')
                val question = case.substringAfter('|')
                val answer = vm.answerOrHelp(question)
                val actual = (answer as? AssistantAnswer.Help)?.topic ?: answer.javaClass.simpleName
                if (actual != topic) misses += "$question | expected $topic | got $actual"
            }
            assertTrue(misses.joinToString("\n"), misses.isEmpty())
        } finally {
            store.clear()
        }
    }

    @Test fun realisticLedgerQuestionsKeepDebtDirectionsAndNeverGuessAnUnsupportedDate() {
        val vm =
            AssistantViewModel(queries) { com.stockbook.app.data.rules.AccessPolicy(com.stockbook.app.data.Role.OWNER) }
        val store = androidx.lifecycle.ViewModelStore().apply { put("assistant", vm) }
        try {
            val figures = mapOf(
                "who do I owe money to" to AssistantIntent.WHOM_I_OWE,
                "which customers owe me money" to AssistantIntent.WHO_OWES_ME,
                "what did I spend last month" to AssistantIntent.EXPENSES,
                "what was my turnover yesterday" to AssistantIntent.SALES,
                "can I see my sales last month" to AssistantIntent.SALES,
                "how many sales invoices did I issue this week" to AssistantIntent.BILL_COUNT,
                "which product is selling fastest" to AssistantIntent.BEST_SELLERS,
                "how much cash is in the drawer" to AssistantIntent.CASH,
                "what amount is in my bank account" to AssistantIntent.BANK,
            )
            for ((question, intent) in figures) {
                val answer = vm.answerOrHelp(question)
                assertTrue(question, answer is AssistantAnswer.Figure || answer is AssistantAnswer.Rows)
                assertEquals(question, intent, answer.understood.intent)
            }
            listOf(
                "profit in January", "compare sales this month and last month", "sales for the past 14 days",
                "sales tomorrow", "sales yesterday and today",
            ).forEach {
                assertTrue(it, vm.answerOrHelp(it) is AssistantAnswer.ChooseDates)
            }
            for (q in listOf("which bills were never paid", "what was my highest sale last week")) {
                assertTrue(q, vm.answerOrHelp(q) is AssistantAnswer.NotUnderstood)
            }
        } finally {
            store.clear()
        }
    }

    private fun withChat(role: Role = Role.OWNER, check: (AssistantViewModel) -> Unit) {
        val vm = AssistantViewModel(queries) { AccessPolicy(role) }
        val store = androidx.lifecycle.ViewModelStore().apply { put("assistant", vm) }
        try {
            check(vm)
        } finally {
            store.clear()
        }
    }

    @Test fun broadQuestionsExplainTheAppOrAskForTheMissingDetail() = withChat { vm ->
        val cases = mapOf(
            "For which of the things you can help me out?" to GuideTopic.CAPABILITIES,
            "when is the next update comes?" to GuideTopic.UPDATES,
            "How can I add money to it?" to GuideTopic.MONEY,
            "can you explain about every options?" to GuideTopic.OPTIONS,
            "Do you think this app is good for daily uses?" to GuideTopic.DAILY_USE,
            "how much safety for this app?" to GuideTopic.SAFETY,
            "when is the next updte coming" to GuideTopic.UPDATES,
            "what is the weather today?" to GuideTopic.OFF_TOPIC,
            "which cricket team had the highest score" to GuideTopic.OFF_TOPIC,
            "which stock has highest revenue in the stock market" to GuideTopic.OFF_TOPIC,
            "what can you help me with" to GuideTopic.CAPABILITIES,
            "is StockBook safe?" to GuideTopic.SAFETY,
            "can you give me a tour?" to GuideTopic.OPTIONS,
        )
        for ((question, topic) in cases) {
            val answer = vm.answerOrHelp(question)
            assertEquals(question, topic, (answer as? AssistantAnswer.Guide)?.topic)
            val reply = replyFor(answer)
            assertTrue(reply.sentence.isNotBlank())
            assertNull(reply.figure)
            assertTrue(reply.actions.isEmpty())
        }
        val money = vm.answerOrHelp("how do I add cash?")
        assertEquals(4, replyFor(money).choices.size)
        val payment = vm.answerOrHelp("from a customer", money) as AssistantAnswer.Help
        assertEquals("receive_payment", payment.topic)
        assertEquals("bank_accounts", GuideChoices.resolve(GuideTopic.MONEY, "transfer"))
        assertEquals("make_purchase", GuideChoices.resolve(GuideTopic.OPTIONS, "Purchase"))
        assertTrue(vm.answerOrHelp("how much did I sell today", money) is AssistantAnswer.Figure)
    }

    @Test fun totalAsksForScopeAndUsesTheSelectedPeriod() = withChat { vm ->
        val lastMonth = AssistantAnswerer.rangeOf(PeriodWord.LAST_MONTH)
        fun purchase(id: String, date: Long, price: Double) = Entry(
            id = id, storeId = "s1", type = EntryType.PURCHASE, date = date,
            lines = listOf(EntryLine("i1", "Soap", 1.0, price, 0.0, "PCS")),
        )
        writer.entries += purchase("p1", lastMonth.first, 125.0)
        writer.entries += purchase("p2", System.currentTimeMillis(), 50.0)
        val prompt = vm.answerOrHelp("how much total purchase")
        assertTrue(prompt is AssistantAnswer.ChooseDates)
        assertNull(replyFor(prompt).figure)
        assertEquals(3, replyFor(prompt).choices.size)
        val totals = mapOf(
            "I mean the whole period" to 175.0, "all of it" to 175.0, "last mnth please" to 125.0,
            "whole purchase" to 175.0, "all time" to 175.0, "this month" to 50.0, "last month" to 125.0,
        )
        totals.forEach { (text, amount) ->
            val answer = vm.answerOrHelp(text, prompt)
            assertTrue("$text returned $answer", answer is AssistantAnswer.Figure)
            val result = answer as AssistantAnswer.Figure
            assertEquals(AssistantIntent.PURCHASES, result.understood.intent)
            assertEquals(text, amount, result.amount, 0.001)
        }
        val explicit = vm.answerOrHelp("total how much purchase had in last month?") as AssistantAnswer.Figure
        assertEquals(125.0, explicit.amount, 0.001)
        assertEquals(lastMonth, explicit.range)
        assertTrue(vm.answerOrHelp("total sales") is AssistantAnswer.ChooseDates)
        assertTrue(vm.answerOrHelp("profit this month", prompt) is AssistantAnswer.Figure)
        assertTrue(vm.answerOrHelp("last month", vm.answerOrHelp("thanks")) !is AssistantAnswer.Figure)
    }

    @Test fun highestRevenueUsesSalesValueAndRoleChecks() {
        writer.items += Item(id = "i2", storeId = "s1", name = "Rice")
        writer.entries += Entry(
            id = "sale", storeId = "s1", type = EntryType.SALE, date = System.currentTimeMillis(),
            lines = listOf(
                EntryLine("i1", "Soap", 10.0, 1.0, 0.0, "PCS"),
                EntryLine("i2", "Rice", 1.0, 40.0, 0.0, "KG"),
            ),
        )
        val question = "which stock is getting highest revenue?"
        withChat { vm ->
            val result = vm.answerOrHelp(question) as AssistantAnswer.Rows
            assertEquals(AssistantIntent.BEST_SELLERS, result.understood.intent)
            assertEquals("Rice", result.rows.first().label)
            val typo = vm.answerOrHelp("which item has the most reveneu last month?")
            assertEquals(AssistantIntent.BEST_SELLERS, typo.understood.intent)
            assertEquals(PeriodWord.LAST_MONTH, typo.understood.period)
            assertEquals(40.0, result.rows.first().amount!!, 0.001)
        }
        withChat(Role.VIEWER) { vm ->
            assertTrue(vm.answerOrHelp(question) is AssistantAnswer.NotAllowed)
            assertTrue(vm.answerOrHelp("how much total purchase") is AssistantAnswer.NotAllowed)
        }
    }

    @Test fun directoryReachesEveryTopicByLabelWithoutGrantingAccess() = withChat(Role.VIEWER) { vm ->
        val options = vm.answerOrHelp("show me all features")
        val menu = vm.answerOrHelp("more", options) as AssistantAnswer.Menu
        assertEquals(HelpSection.INDEX, menu.section)
        val seen = mutableSetOf<String>()
        for (category in replyFor(menu).choices) {
            val section = vm.answerOrHelp(category.label, menu) as AssistantAnswer.Menu
            assertEquals(category.section, section.section)
            for (article in HelpDirectory.choices(section.section)) {
                val answer = vm.answerOrHelp(article.label, section)
                assertTrue("${article.label} returned $answer", answer is AssistantAnswer.Help)
                answer as AssistantAnswer.Help
                assertEquals(article.topic, answer.topic)
                assertTrue(seen.add(answer.topic))
                assertTrue(replyFor(answer).sentence.isNotBlank())
                if (answer.topic == "make_purchase") assertNull(answer.open)
            }
            assertEquals(menu, vm.answerOrHelp("back", section))
        }
        assertEquals(HelpTopics.ALL, seen)
    }

    @Test fun combinationsKeepBothMeasuresAndNeverLoseTheRequestedDates() = withChat { vm ->
        val request = vm.answerOrHelp("show my sales and purchases") as AssistantAnswer.Metrics
        assertTrue(request.figures.isEmpty())
        val result = vm.answerOrHelp("the third one please", request) as AssistantAnswer.Metrics
        assertEquals(listOf(AssistantIntent.SALES, AssistantIntent.PURCHASES), result.measures)
        assertEquals(2, result.figures.size)
        assertEquals(2, replyFor(result).sentence.lines().size)
        assertTrue(result.figures.all { it.understood.period == PeriodWord.LAST_MONTH })
        val next = vm.answerOrHelp("what about profit?", result) as AssistantAnswer.Figure
        assertEquals(AssistantIntent.PROFIT, next.understood.intent)
        assertEquals(PeriodWord.LAST_MONTH, next.understood.period)
        val week = vm.answerOrHelp("and expenses this week?", next) as AssistantAnswer.Figure
        assertEquals(AssistantIntent.EXPENSES, week.understood.intent)
        assertEquals(PeriodWord.THIS_WEEK, week.understood.period)
        val both = vm.answerOrHelp("sales plus profit last week") as AssistantAnswer.Metrics
        val today = vm.answerOrHelp("today", both) as AssistantAnswer.Metrics
        assertEquals(PeriodWord.TODAY, today.understood.period)
        assertEquals(both.measures, today.measures)
    }

    @Test fun datesTyposAndChangingTheSubject() = withChat { vm ->
        val prompt = vm.answerOrHelp("how much total purhcase")
        assertTrue(prompt is AssistantAnswer.ChooseDates)
        for (text in listOf("all purchases", "overall purchase", "whole purchase", "how much did I buy so far")) {
            val result = vm.answerOrHelp(text) as AssistantAnswer.Figure
            assertEquals(text, AssistantIntent.PURCHASES, result.understood.intent)
            assertEquals(text, PeriodWord.ALL, result.understood.period)
        }
        val nov = vm.answerOrHelp("how much did we spend on purchases last month")
        assertEquals(AssistantIntent.PURCHASES, nov.understood.intent)
        assertTrue(nov is AssistantAnswer.Figure)
        val earlier = vm.answerOrHelp("how much revenue did we make last month?")
        assertEquals(AssistantIntent.SALES, earlier.understood.intent)
        assertTrue(earlier is AssistantAnswer.Figure)
        val help = vm.answerOrHelp("can you help me make a purchase", earlier) as AssistantAnswer.Help
        assertEquals("make_purchase", help.topic)
        assertTrue(vm.answerOrHelp("total sales for UnknownGuy") !is AssistantAnswer.Figure)
        assertTrue(vm.answerOrHelp("sales yesterday and purchases today") is AssistantAnswer.ChooseDates)
    }

    @Test fun mixedQuestionsRequirePermissionForEveryMeasure() = withChat(Role.VIEWER) { vm ->
        assertTrue(vm.answerOrHelp("sales today") is AssistantAnswer.Figure)
        assertTrue(vm.answerOrHelp("sales and purchases today") is AssistantAnswer.NotAllowed)
        assertTrue(vm.answerOrHelp("profit and expenses") is AssistantAnswer.NotAllowed)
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
