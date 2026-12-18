package com.stockbook.app

import com.stockbook.app.data.Account
import com.stockbook.app.data.AccountType
import com.stockbook.app.data.CASH_ACCOUNT
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Item
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.PartyType
import com.stockbook.app.data.Role
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Store
import com.stockbook.app.data.assistant.AssistantIndex
import com.stockbook.app.data.assistant.AssistantIntent
import com.stockbook.app.data.assistant.AssistantIntent.*
import com.stockbook.app.data.assistant.IntentParser
import com.stockbook.app.data.assistant.PeriodWord
import com.stockbook.app.data.assistant.Understood
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.repo.SettingsRepository
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.ui.Dashboard
import com.stockbook.app.ui.HomeViewModel
import com.stockbook.app.ui.assistant.AssistantAction
import com.stockbook.app.ui.assistant.AssistantAnswer
import com.stockbook.app.ui.assistant.AssistantAnswerer
import com.stockbook.app.ui.overdueBills
import com.stockbook.app.util.Period
import com.stockbook.app.util.buildReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import kotlin.math.abs

/**
 * "Ask StockBook" batch B: [AssistantAnswerer] with a plain ShopState (no Robolectric). Every figure must equal the
 * app's own (Home, Dashboard, reports, ShopQueries), every question is checked against every role, commands only
 * open a screen, and names that fit nobody or many are asked about, never guessed.
 */
class AssistantAnswererTest {
    private val now = System.currentTimeMillis()
    private val day = 86_400_000L
    private val shop = ShopState()
    private var rev = 0
    private var role = Role.OWNER

    private val customer = Party(id = "p1", name = "Ramesh Kumar")
    private val supplierRamesh =
        Party(id = "p2", name = "Ramesh Traders", type = PartyType.SUPPLIER, openingBalance = Paise.of(-300.0))
    private val suresh = Party(id = "p3", name = "Suresh Gupta", phone = "9876543210")
    private val mahesh = Party(id = "p4", name = "Mahesh Agarwal", type = PartyType.SUPPLIER)
    private val settled = Party(id = "p5", name = "Sharma Kirana Store")

    private fun line(itemId: String, name: String, qty: Double, price: Double) =
        EntryLine(itemId, name, qty, price, 0.0, "PCS")

    private val w = shop.writer().apply {
        stores += Store(id = "s1", name = "Main")
        settings = settings.copy(currentStoreId = "s1", ownerName = "Ravi Kumar")
        accounts += Account(id = CASH_ACCOUNT, name = "Cash in Hand", type = AccountType.CASH)
        accounts += Account(id = "bank1", name = "SBI", type = AccountType.BANK, openingBalance = Paise.of(1000.0))
        accounts += Account(id = "bank2", name = "HDFC", type = AccountType.BANK, openingBalance = Paise.of(250.0))
        items += Item(
            id = "rice", storeId = "s1", name = "Basmati Rice", openingStock = 100.0, lowStock = 10.0,
            purchasePrice = 40.0, salePrice = 50.0,
        )
        items += Item(
            id = "sugar", storeId = "s1", name = "Sugar", openingStock = 3.0, lowStock = 5.0,
            purchasePrice = 38.0, salePrice = 45.0,
        )
        items += Item(
            id = "milk", storeId = "s1", name = "Amul Milk 500 ml", openingStock = 12.0, trackBatch = true,
            openingBatch = "B1", openingExpiry = now + 10 * day, purchasePrice = 20.0, salePrice = 25.0,
        )
        items += Item(
            id = "salt", storeId = "s1", name = "Tata Salt 1 kg", openingStock = 50.0, lowStock = 5.0,
            purchasePrice = 18.0, salePrice = 22.0,
        )
        parties += listOf(customer, supplierRamesh, suresh, mahesh, settled)
        // Today: a credit sale to Ramesh, a cash sale, a purchase on credit from Mahesh, a cash expense.
        entries += Entry(
            id = "e1", type = EntryType.SALE, number = 1, date = now, storeId = "s1", partyId = "p1",
            lines = listOf(line("rice", "Basmati Rice", 4.0, 50.0)),
        )
        entries += Entry(
            id = "e2", type = EntryType.SALE, number = 2, date = now, storeId = "s1", accountId = CASH_ACCOUNT,
            paid = Paise.of(90.0), lines = listOf(line("sugar", "Sugar", 2.0, 45.0)),
        )
        entries += Entry(
            id = "e3", type = EntryType.PURCHASE, number = 1, date = now, storeId = "s1", partyId = "p4",
            lines = listOf(line("rice", "Basmati Rice", 20.0, 40.0)),
        )
        entries += Entry(
            id = "e4", type = EntryType.EXPENSE, number = 1, date = now, storeId = "s1", accountId = CASH_ACCOUNT,
            paid = Paise.of(120.0), category = "Tea",
        )
        // 40 days ago (never this month): an overdue credit sale to Suresh and an old expense.
        entries += Entry(
            id = "e5", type = EntryType.SALE, number = 3, date = now - 40 * day, dueDate = now - 35 * day,
            storeId = "s1", partyId = "p3", lines = listOf(line("rice", "Basmati Rice", 10.0, 50.0)),
        )
        entries += Entry(
            id = "e6", type = EntryType.EXPENSE, number = 2, date = now - 40 * day, storeId = "s1",
            accountId = CASH_ACCOUNT, paid = Paise.of(300.0), category = "Rent",
        )
    }

    private val queries = ShopQueries(shop, revision = { rev }, wallClock = { now })
    private val home = HomeViewModel(queries, SettingsRepository(w) { rev++ }) { AccessPolicy(role) }
    private val answerer = AssistantAnswerer(queries) { AccessPolicy(role) }

    private fun ask(u: Understood, asRole: Role = Role.OWNER): AssistantAnswer {
        role = asRole
        return answerer.answer(u)
    }

    @Test fun itemAndPartyTotalsUseBothFilters() {
        val u = Understood(SALES, PeriodWord.ALL, parties = listOf(customer), items = listOf(shop.items.first()))
        val answer = ask(u).mustBe<AssistantAnswer.Figure>()
        assertEquals(200.0, answer.amount, 0.001)
        assertEquals(1, answer.count)
    }

    private fun ask(i: AssistantIntent, period: PeriodWord? = null, asRole: Role = Role.OWNER) =
        ask(Understood(i, period), asRole)

    private inline fun <reified T : AssistantAnswer> AssistantAnswer.mustBe(): T {
        assertTrue("expected ${T::class.simpleName} but got $this", this is T)
        return this as T
    }

    private fun dash(range: LongRange) = Dashboard(queries, range)

    /** The expenses report's own total for [range]. */
    private fun expensesReportTotal(range: LongRange): Double =
        buildReport(queries, "expenses", range, "").footer!!.last().replace(",", "").toDouble()

    // ---------------------------------------------------------------- periods

    @Test fun aNullPeriodMeansTodayForSalesAndBillCount() {
        val today = Period.TODAY.range()
        for (i in listOf(SALES, BILL_COUNT)) {
            assertEquals("$i", today, ask(i).mustBe<AssistantAnswer.Figure>().range)
        }
    }

    @Test fun aNullPeriodMeansThisMonthForProfitExpensesPurchasesAndBestSellers() {
        val month = Period.MONTH.range()
        for (i in listOf(PROFIT, EXPENSES, PURCHASES)) {
            assertEquals("$i", month, ask(i).mustBe<AssistantAnswer.Figure>().range)
        }
        assertEquals(month, ask(BEST_SELLERS).mustBe<AssistantAnswer.Rows>().range)
    }

    @Test fun eachPeriodWordIsTheAppsOwnPeriod() {
        val expected = mapOf(
            PeriodWord.TODAY to Period.TODAY,
            PeriodWord.YESTERDAY to Period.YESTERDAY,
            PeriodWord.THIS_WEEK to Period.WEEK,
            PeriodWord.THIS_MONTH to Period.MONTH,
            PeriodWord.LAST_MONTH to Period.LAST_MONTH,
            PeriodWord.THIS_YEAR to Period.YEAR,
            PeriodWord.ALL to Period.ALL,
        )
        for ((word, period) in expected) {
            assertEquals("$word", period.range(), ask(SALES, word).mustBe<AssistantAnswer.Figure>().range)
        }
    }

    @Test fun lastWeekIsTheSevenDaysBeforeThisWeeksStart() {
        val thisWeek = Period.WEEK.range()
        val r = ask(SALES, PeriodWord.LAST_WEEK).mustBe<AssistantAnswer.Figure>().range!!
        val hour = 3_600_000L
        assertTrue("starts 7 days before this week: $r", abs(r.first - (thisWeek.first - 7 * day)) <= hour)
        assertTrue("ends just before this week: $r", abs(r.last - (thisWeek.first - 1)) <= hour)
    }

    @Test fun lastYearIsTheWholeCalendarYearBefore() {
        val thisYear = Period.YEAR.range()
        val r = ask(SALES, PeriodWord.LAST_YEAR).mustBe<AssistantAnswer.Figure>().range!!
        val jan1 = Calendar.getInstance().apply {
            timeInMillis = thisYear.first
            add(Calendar.YEAR, -1)
        }.timeInMillis
        assertEquals("starts on 1 January last year", jan1, r.first)
        assertTrue("ends the moment this year starts: $r", abs(r.last - (thisYear.first - 1)) <= 1000)
    }

    // ---------------------------------------------------------------- figures equal the app's own

    @Test fun salesAndBillsTodayEqualTheHomeCard() {
        val f = ask(SALES, PeriodWord.TODAY).mustBe<AssistantAnswer.Figure>()
        assertEquals(home.today().sales, f.amount, 1e-9)
        assertEquals(290.0, f.amount, 1e-9)
        assertEquals(home.today().bills, f.count)
        assertEquals(2, ask(BILL_COUNT, PeriodWord.TODAY).mustBe<AssistantAnswer.Figure>().count)
    }

    @Test fun salesPurchasesAndProfitForARangeEqualTheDashboard() {
        for (word in listOf(PeriodWord.THIS_MONTH, PeriodWord.THIS_YEAR, PeriodWord.ALL, PeriodWord.TODAY)) {
            val sales = ask(SALES, word).mustBe<AssistantAnswer.Figure>()
            val d = dash(sales.range!!)
            assertEquals("sales $word", d.sales, sales.amount, 1e-9)
            val purchases = ask(PURCHASES, word).mustBe<AssistantAnswer.Figure>().amount
            assertEquals("purchases $word", d.purchase, purchases, 1e-9)
            assertEquals("profit $word", d.profit, ask(PROFIT, word).mustBe<AssistantAnswer.Figure>().amount, 1e-9)
        }
        assertEquals(800.0, ask(PURCHASES, PeriodWord.THIS_MONTH).mustBe<AssistantAnswer.Figure>().amount, 1e-9)
    }

    @Test fun stockValueEqualsTheDashboardAndHasNoRange() {
        val f = ask(STOCK_VALUE).mustBe<AssistantAnswer.Figure>()
        assertNull(f.range)
        assertEquals(dash(Period.ALL.range()).stockValue, f.amount, 1e-9)
    }

    @Test fun expensesEqualTheExpenseReportTotal() {
        val month = ask(EXPENSES, PeriodWord.THIS_MONTH).mustBe<AssistantAnswer.Figure>()
        assertEquals(expensesReportTotal(Period.MONTH.range()), month.amount, 1e-9)
        assertEquals(120.0, month.amount, 1e-9)
        val all = ask(EXPENSES, PeriodWord.ALL).mustBe<AssistantAnswer.Figure>()
        assertEquals(expensesReportTotal(Period.ALL.range()), all.amount, 1e-9)
        assertEquals(420.0, all.amount, 1e-9)
    }

    @Test fun cashEqualsTheHomeCashInHandWithNoLineForItsOneAccount() {
        val f = ask(CASH).mustBe<AssistantAnswer.Figure>()
        assertNull(f.range)
        assertEquals(home.today().cashInHand, f.amount, 1e-9)
        assertTrue("one account is the total itself, not a line under it", f.rows.isEmpty())
    }

    @Test fun bankIsTheSumOfEveryBankAccountWithOneRowEach() {
        val f = ask(BANK).mustBe<AssistantAnswer.Figure>()
        val banks = queries.accounts.filter { it.type == AccountType.BANK }
        assertEquals(banks.sumOf { queries.accountBalance(it) }, f.amount, 1e-9)
        assertEquals(1250.0, f.amount, 1e-9)
        assertEquals(setOf("SBI", "HDFC"), f.rows.map { it.label }.toSet())
        assertNull(f.range)
    }

    @Test fun aPartyBalanceEqualsTheAppsAndOpensThePartyPage() {
        for (p in listOf(customer, suresh, mahesh, supplierRamesh)) {
            val a = ask(Understood(PARTY_BALANCE, parties = listOf(p))).mustBe<AssistantAnswer.PartyBalance>()
            assertEquals(p.name, queries.partyBalance(p), a.balance, 1e-9)
            assertEquals(p.id, a.party.id)
            assertEquals(AssistantAction.OpenParty(p.id), a.open)
        }
        val owes = ask(Understood(PARTY_BALANCE, parties = listOf(suresh))).mustBe<AssistantAnswer.PartyBalance>()
        assertEquals("they owe the shop: positive", 500.0, owes.balance, 1e-9)
        val owed = ask(Understood(PARTY_BALANCE, parties = listOf(mahesh))).mustBe<AssistantAnswer.PartyBalance>()
        assertEquals("the shop owes them: negative", -800.0, owed.balance, 1e-9)
    }

    @Test fun anItemsStockEqualsTheAppsAndOpensTheItemPage() {
        val riceItem = queries.items.first { it.id == "rice" }
        val a = ask(Understood(ITEM_STOCK, items = listOf(riceItem))).mustBe<AssistantAnswer.ItemStock>()
        assertEquals(queries.stockOf("rice"), a.qty, 1e-9)
        assertEquals(106.0, a.qty, 1e-9)
        assertEquals("rice", a.item.id)
        assertEquals(AssistantAction.OpenItem("rice"), a.open)
    }

    @Test fun lowStockListsTheDashboardsLowItems() {
        val r = ask(LOW_STOCK).mustBe<AssistantAnswer.Rows>()
        val expected = dash(Period.ALL.range()).low
        assertEquals(expected.map { it.name }, r.rows.map { it.label })
        assertEquals(expected.map { it.id }, r.rows.map { it.id })
        assertTrue("sugar is low", "Sugar" in r.rows.map { it.label })
        assertNull("a stock list has no total", r.total)
    }

    @Test fun reorderListsTheAppsReorderList() {
        val r = ask(REORDER).mustBe<AssistantAnswer.Rows>()
        val expected = queries.reorderList()
        assertTrue("something to reorder", expected.isNotEmpty())
        assertEquals(expected.map { it.item.name }, r.rows.map { it.label })
        assertNull(r.total)
    }

    @Test fun expiringDefaultsToThirtyDaysAndFollowsTheDaysAsked() {
        val thirty = ask(EXPIRING).mustBe<AssistantAnswer.Rows>()
        assertEquals(queries.expiringBatches(30).map { it.first.name }, thirty.rows.map { it.label })
        assertEquals(listOf("Amul Milk 500 ml"), thirty.rows.map { it.label })
        val five = ask(Understood(EXPIRING, days = 5)).mustBe<AssistantAnswer.Rows>()
        assertEquals(queries.expiringBatches(5).map { it.first.name }, five.rows.map { it.label })
        assertTrue("milk expires in 10 days", five.rows.isEmpty())
        assertEquals(1, ask(Understood(EXPIRING, days = 15)).mustBe<AssistantAnswer.Rows>().rows.size)
    }

    @Test fun overdueEqualsTheSharedOverdueBills() {
        val r = ask(OVERDUE).mustBe<AssistantAnswer.Rows>()
        val expected = overdueBills(queries, AccessPolicy(Role.OWNER))
        assertEquals(listOf("e5"), expected.map { it.first.id })
        assertEquals(expected.size, r.rows.size)
        assertEquals(expected.sumOf { it.second }, r.rows.sumOf { it.amount ?: 0.0 }, 1e-9)
        assertEquals(expected.sumOf { it.second }, r.total!!, 1e-9)
        role = Role.OWNER
        assertEquals(home.overdue().map { it.first.id }, expected.map { it.first.id })
    }

    @Test fun whoOwesMeListsOwingPartiesLargestFirstWithTheirTotal() {
        val r = ask(WHO_OWES_ME).mustBe<AssistantAnswer.Rows>()
        assertEquals(listOf("Suresh Gupta", "Ramesh Kumar"), r.rows.map { it.label })
        assertEquals(listOf(500.0, 200.0), r.rows.map { it.amount })
        assertEquals(700.0, r.total!!, 1e-9)
        assertFalse("a party at 0 is left out", "Sharma Kirana Store" in r.rows.map { it.label })
        assertEquals(listOf("p3", "p1"), r.rows.map { it.id })
    }

    @Test fun whomIOweListsPartiesTheShopOwesLargestFirst() {
        val r = ask(WHOM_I_OWE).mustBe<AssistantAnswer.Rows>()
        assertEquals(listOf("Mahesh Agarwal", "Ramesh Traders"), r.rows.map { it.label })
        assertEquals(listOf(800.0, 300.0), r.rows.map { abs(it.amount!!) })
        assertEquals(1100.0, abs(r.total!!), 1e-9)
    }

    @Test fun aPartyWithAnAlmostZeroBalanceIsNotListed() {
        w.parties += Party(id = "tiny", name = "Tiny Dues", openingBalance = Paise.of(0.003))
        w.parties += Party(id = "tinyNeg", name = "Tiny Owed", openingBalance = Paise.of(-0.003))
        rev++
        assertFalse("Tiny Dues" in ask(WHO_OWES_ME).mustBe<AssistantAnswer.Rows>().rows.map { it.label })
        assertFalse("Tiny Owed" in ask(WHOM_I_OWE).mustBe<AssistantAnswer.Rows>().rows.map { it.label })
    }

    @Test fun bestSellersAreItemsByNetSalesAmountInThePeriod() {
        val month = ask(BEST_SELLERS, PeriodWord.THIS_MONTH).mustBe<AssistantAnswer.Rows>()
        assertEquals(listOf("Basmati Rice", "Sugar"), month.rows.map { it.label })
        assertEquals(listOf(200.0, 90.0), month.rows.map { it.amount })
        val all = ask(BEST_SELLERS, PeriodWord.ALL).mustBe<AssistantAnswer.Rows>()
        assertEquals(listOf(700.0, 90.0), all.rows.map { it.amount })
    }

    @Test fun aSalesReturnTakesOffTheItemsNetSales() {
        w.entries += Entry(
            id = "r1", type = EntryType.SALES_RETURN, number = 1, date = now, storeId = "s1",
            lines = listOf(line("sugar", "Sugar", 2.0, 45.0)),
        )
        rev++
        val rows = ask(BEST_SELLERS, PeriodWord.THIS_MONTH).mustBe<AssistantAnswer.Rows>().rows
        assertEquals("sugar nets to nothing", listOf("Basmati Rice"), rows.map { it.label })
    }

    @Test fun bestSellersShowAtMostTenItemsBestFirst() {
        for (n in 1..12) {
            w.items += Item(id = "x$n", storeId = "s1", name = "Item $n", openingStock = 100.0)
            w.entries += Entry(
                id = "bx$n", type = EntryType.SALE, number = 100 + n, date = now, storeId = "s1",
                lines = listOf(line("x$n", "Item $n", n.toDouble(), 100.0)),
            )
        }
        rev++
        val rows = ask(BEST_SELLERS, PeriodWord.THIS_MONTH).mustBe<AssistantAnswer.Rows>().rows
        assertEquals(10, rows.size)
        assertEquals("Item 12", rows.first().label)
        assertEquals(rows.map { it.amount!! }.sortedDescending(), rows.map { it.amount!! })
    }

    @Test fun answersFollowNewRecords() {
        val before = ask(SALES, PeriodWord.TODAY).mustBe<AssistantAnswer.Figure>().amount
        w.entries += Entry(
            id = "late", type = EntryType.SALE, number = 50, date = now, storeId = "s1", accountId = CASH_ACCOUNT,
            paid = Paise.of(100.0), lines = listOf(line("rice", "Basmati Rice", 2.0, 50.0)),
        )
        rev++
        assertEquals(before + 100.0, ask(SALES, PeriodWord.TODAY).mustBe<AssistantAnswer.Figure>().amount, 1e-9)
    }

    // ---------------------------------------------------------------- every question x every role

    /** What each role may ask, written from the plan's table (docs/ASSISTANT.md), not from the implementation. */
    private fun mayAsk(i: AssistantIntent, r: Role, period: PeriodWord? = null, named: Boolean = false): Boolean {
        val p = AccessPolicy(r)
        return when (i) {
            SALES, BILL_COUNT -> ((period == null || period == PeriodWord.TODAY) && !named) || p.canSeeCost
            WHO_OWES_ME, CASH, BANK, EXPENSES, OVERDUE, PARTY_BALANCE -> p.canSeeMoney
            PROFIT -> p.canSeeMoney && p.canSeeCost
            PURCHASES, REORDER, WHOM_I_OWE, STOCK_VALUE -> p.canSeeCost
            BEST_SELLERS -> p.canSeeReports
            LOW_STOCK, ITEM_STOCK, EXPIRING, OPEN_ITEM -> true
            OPEN_PARTY -> r != Role.VIEWER
            NEW_SALE -> p.canCreate(EntryType.SALE)
            RECEIVE_PAYMENT -> p.canCreate(EntryType.PAYMENT_IN)
            UNKNOWN -> true
        }
    }

    private fun understoodFor(i: AssistantIntent, period: PeriodWord? = null): Understood = Understood(
        i,
        period = period,
        parties = if (i in setOf(PARTY_BALANCE, NEW_SALE, RECEIVE_PAYMENT, OPEN_PARTY)) {
            listOf(customer)
        } else {
            emptyList()
        },
        items = if (i in setOf(ITEM_STOCK, OPEN_ITEM)) listOf(queries.items.first { it.id == "rice" }) else emptyList(),
    )

    @Test fun everyQuestionAgainstEveryRole() {
        val wrong = mutableListOf<String>()
        for (i in AssistantIntent.entries) {
            for (r in Role.entries) {
                val a = ask(understoodFor(i), r)
                val denied = a is AssistantAnswer.NotAllowed
                val said = if (denied) "refused" else "answered"
                if (denied == mayAsk(i, r)) wrong += "$i as $r: $said (${a::class.simpleName})"
            }
        }
        assertTrue("${wrong.size} wrong:\n" + wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test fun aRefusalKeepsTheQuestionAndCarriesNoFigure() {
        val u = Understood(WHO_OWES_ME)
        assertEquals(u, ask(u, Role.SALES).mustBe<AssistantAnswer.NotAllowed>().understood)
        for (i in listOf(WHO_OWES_ME, CASH, BANK, EXPENSES, OVERDUE, PROFIT, PURCHASES, STOCK_VALUE, WHOM_I_OWE)) {
            assertEquals("$i", AssistantAnswer.NotAllowed(Understood(i)), ask(Understood(i), Role.VIEWER))
        }
    }

    @Test fun aRoleThatMaySeeNoMoneyNeverGetsAMoneyFigure() {
        val moneyQuestions = listOf(WHO_OWES_ME, PARTY_BALANCE, CASH, BANK, PROFIT, EXPENSES, OVERDUE)
        for (r in Role.entries.filter { !AccessPolicy(it).canSeeMoney }) {
            for (i in moneyQuestions) {
                val a = ask(understoodFor(i, PeriodWord.THIS_MONTH), r)
                assertFalse(
                    "$i as $r leaked ${a::class.simpleName}",
                    a is AssistantAnswer.Figure || a is AssistantAnswer.Rows || a is AssistantAnswer.PartyBalance,
                )
            }
        }
    }

    @Test fun todaysSalesAndBillsAreForEveryoneAsOnTheHomeCard() {
        for (r in Role.entries) {
            for (i in listOf(SALES, BILL_COUNT)) {
                assertTrue("$i today as $r", ask(Understood(i, PeriodWord.TODAY), r) is AssistantAnswer.Figure)
                assertTrue("$i with no period as $r", ask(Understood(i), r) is AssistantAnswer.Figure)
            }
        }
    }

    @Test fun otherPeriodsOrANamedPartyOrItemNeedToSeeCost() {
        for (r in Role.entries) {
            for (i in listOf(SALES, BILL_COUNT)) {
                val words = listOf(PeriodWord.YESTERDAY, PeriodWord.THIS_WEEK, PeriodWord.THIS_MONTH, PeriodWord.ALL)
                for (word in words) {
                    val a = ask(Understood(i, word), r)
                    assertEquals("$i $word as $r", mayAsk(i, r, word), a !is AssistantAnswer.NotAllowed)
                }
                val withParty = ask(Understood(i, PeriodWord.TODAY, parties = listOf(customer)), r)
                val partyOk = withParty !is AssistantAnswer.NotAllowed
                assertEquals("$i with a party as $r", AccessPolicy(r).canSeeCost, partyOk)
                val withItem = ask(Understood(i, PeriodWord.TODAY, items = listOf(queries.items.first())), r)
                val itemOk = withItem !is AssistantAnswer.NotAllowed
                assertEquals("$i with an item as $r", AccessPolicy(r).canSeeCost, itemOk)
            }
        }
    }

    @Test fun overdueIsRefusedNotAnEmptyListForARoleWithoutMoney() {
        assertTrue(ask(OVERDUE, asRole = Role.SALES_PURCHASE) is AssistantAnswer.NotAllowed)
    }

    @Test fun aSupplierBalanceIsShownToOwnerAndAdminButNeverToAStaffRole() {
        val u = Understood(PARTY_BALANCE, parties = listOf(mahesh))
        assertTrue(ask(u, Role.OWNER) is AssistantAnswer.PartyBalance)
        assertTrue(ask(u, Role.ADMIN) is AssistantAnswer.PartyBalance)
        for (r in listOf(Role.SALES_PURCHASE, Role.SALES, Role.VIEWER)) {
            assertTrue("supplier balance as $r", ask(u, r) is AssistantAnswer.NotAllowed)
        }
    }

    // ---------------------------------------------------------------- names

    private val twoRameshes = listOf(customer, supplierRamesh)
    private val rice = Item(id = "rice", storeId = "s1", name = "Basmati Rice")
    private val sonaRice = Item(id = "rice2", storeId = "s1", name = "Sona Masoori Rice")

    @Test fun twoPartiesAreAskedWhichOne() {
        for (i in listOf(PARTY_BALANCE, NEW_SALE, RECEIVE_PAYMENT, OPEN_PARTY)) {
            val a = ask(Understood(i, parties = twoRameshes)).mustBe<AssistantAnswer.WhichOne>()
            assertEquals("$i", twoRameshes.map { it.id }, a.parties.map { it.id })
            assertTrue("$i", a.items.isEmpty())
        }
    }

    @Test fun twoItemsAreAskedWhichOne() {
        for (i in listOf(OPEN_ITEM, ITEM_STOCK)) {
            val a = ask(Understood(i, items = listOf(rice, sonaRice))).mustBe<AssistantAnswer.WhichOne>()
            assertEquals("$i", listOf("rice", "rice2"), a.items.map { it.id })
            assertTrue("$i", a.parties.isEmpty())
        }
    }

    @Test fun aNameThatFitsNobodyIsNotFound() {
        for (i in listOf(PARTY_BALANCE, NEW_SALE, RECEIVE_PAYMENT, OPEN_PARTY)) {
            val u = Understood(i, notFound = "Ramsh")
            assertEquals("$i", AssistantAnswer.NotFound(u), ask(u))
        }
        for (i in listOf(ITEM_STOCK, OPEN_ITEM)) {
            val u = Understood(i, notFound = "Sugr")
            assertEquals("$i", AssistantAnswer.NotFound(u), ask(u))
        }
    }

    @Test fun aNewSaleForOnePartyOpensTheSaleScreenForThem() {
        val a = ask(Understood(NEW_SALE, parties = listOf(customer))).mustBe<AssistantAnswer.Open>()
        assertEquals(AssistantAction.NewEntry(EntryType.SALE, "p1"), a.action)
    }

    @Test fun aNewSaleWithNoNameOpensAnEmptySaleScreen() {
        val a = ask(Understood(NEW_SALE)).mustBe<AssistantAnswer.Open>()
        assertEquals(AssistantAction.NewEntry(EntryType.SALE, null), a.action)
    }

    @Test fun receivingPaymentCarriesTheAmountInRupees() {
        val u = Understood(RECEIVE_PAYMENT, amount = Paise.of(1500.0), parties = listOf(customer))
        assertEquals(
            AssistantAction.NewEntry(EntryType.PAYMENT_IN, "p1", 1500.0),
            ask(u).mustBe<AssistantAnswer.Open>().action,
        )
        val noAmount = ask(Understood(RECEIVE_PAYMENT, parties = listOf(customer))).mustBe<AssistantAnswer.Open>()
        assertEquals(AssistantAction.NewEntry(EntryType.PAYMENT_IN, "p1", null), noAmount.action)
    }

    @Test fun openingAPartyOrItemOpensItsPage() {
        val p = ask(Understood(OPEN_PARTY, parties = listOf(suresh))).mustBe<AssistantAnswer.Open>()
        assertEquals(AssistantAction.OpenParty("p3"), p.action)
        val i = ask(Understood(OPEN_ITEM, items = listOf(rice))).mustBe<AssistantAnswer.Open>()
        assertEquals(AssistantAction.OpenItem("rice"), i.action)
    }

    @Test fun commandsNeverChangeTheShop() {
        val cashAccount = queries.accounts.first { it.id == CASH_ACCOUNT }
        val entries = queries.entries.size
        val parties = queries.parties.size
        val items = queries.items.size
        val cash = queries.accountBalance(cashAccount)
        val commands = listOf(
            Understood(NEW_SALE, parties = listOf(customer)),
            Understood(NEW_SALE),
            Understood(RECEIVE_PAYMENT, amount = Paise.of(500.0), parties = listOf(suresh)),
            Understood(OPEN_PARTY, parties = listOf(suresh)),
            Understood(OPEN_ITEM, items = listOf(rice)),
            Understood(NEW_SALE, parties = twoRameshes),
        )
        for (u in commands) ask(u)
        assertEquals(entries, queries.entries.size)
        assertEquals(parties, queries.parties.size)
        assertEquals(items, queries.items.size)
        assertEquals(cash, queries.accountBalance(cashAccount), 1e-9)
        assertEquals(500.0, queries.partyBalance(suresh), 1e-9)
    }

    @Test fun commandsAreRefusedToARoleThatCannotDoThem() {
        val sale = Understood(NEW_SALE, parties = listOf(customer))
        val pay = Understood(RECEIVE_PAYMENT, parties = listOf(customer))
        assertTrue(ask(sale, Role.VIEWER) is AssistantAnswer.NotAllowed)
        assertTrue(ask(pay, Role.VIEWER) is AssistantAnswer.NotAllowed)
        assertTrue(ask(sale, Role.SALES) is AssistantAnswer.Open)
        assertTrue(ask(pay, Role.SALES) is AssistantAnswer.Open)
    }

    // ---------------------------------------------------------------- not understood

    @Test fun anUnknownQuestionOffersThreeThingsTheRoleMayAsk() {
        for (r in Role.entries) {
            val a = ask(Understood(UNKNOWN), r).mustBe<AssistantAnswer.NotUnderstood>()
            assertEquals("as $r: ${a.suggestions}", 3, a.suggestions.size)
            assertEquals("as $r: no repeats", 3, a.suggestions.toSet().size)
            assertFalse("as $r: UNKNOWN is not a suggestion", UNKNOWN in a.suggestions)
            for (s in a.suggestions) assertTrue("as $r: $s is not allowed", mayAsk(s, r))
        }
    }

    @Test fun aQuestionThatIsNotSureOffersItselfAndItsAlternatives() {
        val u = Understood(CASH, alternatives = listOf(BANK))
        assertFalse(u.sure)
        val a = ask(u).mustBe<AssistantAnswer.NotUnderstood>()
        assertEquals(listOf(CASH, BANK), a.suggestions)
        assertEquals(u, a.understood)
    }

    @Test fun neverMoreThanThreeSuggestions() {
        val u = Understood(SALES, alternatives = listOf(PROFIT, PURCHASES, EXPENSES, CASH))
        val a = ask(u).mustBe<AssistantAnswer.NotUnderstood>()
        assertTrue("${a.suggestions}", a.suggestions.size <= 3)
        assertEquals(SALES, a.suggestions.first())
    }

    // ---------------------------------------------------------------- end to end through the parser

    private fun said(text: String, asRole: Role = Role.OWNER): AssistantAnswer =
        ask(IntentParser.parse(text, AssistantIndex(queries.parties, queries.items)), asRole)

    @Test fun todaysSalesEndToEnd() {
        val f = said("today's sales").mustBe<AssistantAnswer.Figure>()
        assertEquals(home.today().sales, f.amount, 1e-9)
    }

    @Test fun aPartyBalanceEndToEnd() {
        val a = said("how much does Suresh owe").mustBe<AssistantAnswer.PartyBalance>()
        assertEquals("p3", a.party.id)
        assertEquals(500.0, a.balance, 1e-9)
    }

    @Test fun anItemsStockEndToEnd() {
        val a = said("sugar stock").mustBe<AssistantAnswer.ItemStock>()
        assertEquals("sugar", a.item.id)
        assertEquals(queries.stockOf("sugar"), a.qty, 1e-9)
    }

    @Test fun anAmbiguousNameEndToEnd() {
        val a = said("how much does Ramesh owe").mustBe<AssistantAnswer.WhichOne>()
        assertEquals(setOf("p1", "p2"), a.parties.map { it.id }.toSet())
    }

    @Test fun aNewSaleEndToEnd() {
        val a = said("new sale for Suresh Gupta").mustBe<AssistantAnswer.Open>()
        assertEquals(AssistantAction.NewEntry(EntryType.SALE, "p3"), a.action)
    }

    @Test fun aMissingNameEndToEnd() {
        said("how much does Zzyzx owe").mustBe<AssistantAnswer.NotFound>()
    }

    @Test fun smallTalkEndToEnd() {
        assertEquals(3, said("hello").mustBe<AssistantAnswer.NotUnderstood>().suggestions.size)
    }

    @Test fun aRolesRefusalEndToEnd() {
        said("who owes me money", Role.SALES).mustBe<AssistantAnswer.NotAllowed>()
        said("cash in hand", Role.VIEWER).mustBe<AssistantAnswer.NotAllowed>()
        said("low stock items", Role.VIEWER).mustBe<AssistantAnswer.Rows>()
    }
}
