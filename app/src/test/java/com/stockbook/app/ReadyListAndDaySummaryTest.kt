package com.stockbook.app

import com.stockbook.app.data.Account
import com.stockbook.app.data.AccountType
import com.stockbook.app.data.CASH_ACCOUNT
import com.stockbook.app.data.Category
import com.stockbook.app.data.DEFAULT_UNITS
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.GST_RATES
import com.stockbook.app.data.Item
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.ReadyItems
import com.stockbook.app.data.Role
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.Settings
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Store
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.repo.ItemRepository
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.util.ReadyPick
import com.stockbook.app.util.addReadyItems
import com.stockbook.app.util.daySummary
import com.stockbook.app.util.daySummaryDue
import com.stockbook.app.util.daySummaryText
import com.stockbook.app.util.startOfDay
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Calendar

/** S2: the kirana ready list and adding from it. F10: the day-end summary sent to the owner on WhatsApp. */
class ReadyListAndDaySummaryTest {
    private val shop = ShopState()
    private var role = Role.OWNER
    private var saves = 0
    private val w = shop.writer().apply {
        stores += Store(id = "s1", name = "Main")
        stores += Store(id = "s2", name = "Branch")
        settings = settings.copy(currentStoreId = "s1")
        accounts += Account(id = CASH_ACCOUNT, name = "Cash in Hand", type = AccountType.CASH)
        accounts += Account(id = "bank", name = "Bank", type = AccountType.BANK)
    }
    private val queries = ShopQueries(shop, revision = { saves })
    private val items = ItemRepository(
        w,
        policy = { AccessPolicy(role) },
        refuse = { ok, _ -> if (ok) null else SaveResult.Denied("not allowed") },
        photo = { File("unused") },
        deny = { SaveResult.Denied(it) },
        save = { saves++ },
    )

    // ---- S2: the ready list ----

    @Test fun everyReadyItemHasAUnitAnHsnCodeAndARateTheAppOffers() {
        val list = ReadyItems.kirana
        assertTrue("a real list, not a token one: ${list.size}", list.size >= 200)
        for (r in list) {
            assertTrue("${r.name}: unit ${r.unit}", r.unit in DEFAULT_UNITS)
            assertTrue("${r.name}: GST ${r.gst}", r.gst in GST_RATES)
            assertTrue("${r.name}: HSN ${r.hsn}", r.hsn.matches(Regex("[0-9]{4,8}")))
            assertTrue("${r.name}: group", r.group.isNotBlank())
        }
        val names = list.map { it.name.lowercase() }
        assertEquals("names are unique", names.size, names.toSet().size)
    }

    /** GST 2.0: loose staples carry no GST, the same packed and labelled carries 5%, cold drinks 40%. */
    @Test fun readyRatesFollowGstTwo() {
        fun gst(name: String) = ReadyItems.kirana.single { it.name == name }.gst
        assertEquals(0.0, gst("Wheat Atta (loose)"), 0.0)
        assertEquals(5.0, gst("Wheat Atta 5 kg Pack"), 0.0)
        assertTrue(
            ReadyItems.kirana.filter {
                it.group == "Drinks and water" && it.hsn == "2202"
            }.all { it.gst == 40.0 },
        )
        assertTrue(ReadyItems.kirana.filter { it.hsn == "3402" }.all { it.gst == 18.0 })
    }

    @Test fun theReadyListIsOfferedOnlyToShopsItSuits() {
        val suits = listOf("grocery", "distributor", "other", "")
        val others = listOf("pharmacy", "garments", "hardware", "mobile")
        suits.forEach { assertTrue(it, ReadyItems.forKind(it).isNotEmpty()) }
        others.forEach { assertTrue(it, ReadyItems.forKind(it).isEmpty()) }
    }

    @Test fun addingFromTheListSkipsNamesTheStoreHasAndSavesOnce() {
        val (rice, atta, sugar) = ReadyItems.kirana.let { l ->
            Triple(l.first { it.name == "Basmati Rice (loose)" }, l.first { it.name == "Wheat Atta 5 kg Pack" }, l[100])
        }
        w.items += Item(id = "mine", storeId = "s1", name = "basmati rice (LOOSE)", salePrice = 99.0)
        w.items += Item(id = "other", storeId = "s2", name = "Wheat Atta 5 kg Pack")
        w.categories += Category(id = "c1", name = "flour and SOOJI")
        val before = saves

        val n = addReadyItems(queries, items, listOf(ReadyPick(rice, 70.0), ReadyPick(atta, 260.0), ReadyPick(sugar)))

        assertEquals("the store's own rice is kept as it was", 2, n)
        assertEquals("one write for the whole list", before + 1, saves)
        assertEquals(99.0, shop.items.single { it.id == "mine" }.salePrice, 0.0)
        val added = shop.items.single { it.storeId == "s1" && it.name == atta.name }
        assertEquals("PCS", added.unit)
        assertEquals("1101", added.hsn)
        assertEquals(5.0, added.gst, 0.0)
        assertEquals(260.0, added.salePrice, 0.0)
        assertTrue("a shop's price includes GST", added.priceInclGst)
        assertEquals(0.0, added.openingStock, 0.0)
        assertEquals("the existing category is reused, whatever its case", "c1", added.categoryId)
        assertEquals(1, shop.categories.count { it.name.equals("Flour and sooji", true) })
        val third = shop.items.single { it.name == sugar.name }
        assertEquals(sugar.group, shop.categories.single { it.id == third.categoryId }.name)
        assertEquals(0.0, third.salePrice, 0.0)
    }

    @Test fun addingTheSameTickTwiceAddsItOnce() {
        val r = ReadyItems.kirana[5]
        assertEquals(1, addReadyItems(queries, items, listOf(ReadyPick(r), ReadyPick(r))))
        assertEquals(0, addReadyItems(queries, items, listOf(ReadyPick(r))))
        assertEquals(1, shop.items.size)
    }

    @Test fun someoneWhoMayNotAddItemsAddsNothing() {
        role = Role.VIEWER
        assertEquals(0, addReadyItems(queries, items, ReadyItems.kirana.take(3).map { ReadyPick(it) }))
        assertTrue(shop.items.isEmpty())
        assertTrue(shop.categories.isEmpty())
    }

    // ---- F10: the day-end summary ----

    private val now = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 21) }.timeInMillis

    private fun sale(
        id: String,
        total: Double,
        paid: Double,
        store: String = "s1",
        account: String = CASH_ACCOUNT,
        date: Long = now,
    ) = Entry(
        id = id, type = EntryType.SALE, date = date, storeId = store, accountId = account, partyId = "p1",
        paid = Paise.of(paid), lines = listOf(EntryLine("a", "Soap", 1.0, total, 0.0, "PCS")),
    )

    @Test fun theSummaryAddsUpTodayInEveryStore() {
        w.parties += Party(id = "p1", name = "Hotel")
        w.items += Item(id = "a", storeId = "s1", name = "Soap", openingStock = 3.0, lowStock = 5.0)
        w.items += Item(id = "b", storeId = "s1", name = "Salt", openingStock = 0.0)
        w.entries += sale("t1", 100.0, 100.0)
        w.entries += sale("t2", 250.0, 50.0, store = "s2", account = "bank")
        w.entries += sale("old", 999.0, 0.0, date = now - 3 * 86_400_000L)
        w.entries += Entry(
            id = "r1", type = EntryType.SALES_RETURN, date = now, storeId = "s1", partyId = "p1",
            accountId = CASH_ACCOUNT, paid = Paise.of(20.0),
            lines = listOf(EntryLine("a", "Soap", 1.0, 20.0, 0.0, "PCS")),
        )
        fun paid(id: String, type: EntryType, amount: Double) =
            Entry(id = id, type = type, date = now, accountId = CASH_ACCOUNT, paid = Paise.of(amount))
        w.entries += paid("x", EntryType.EXPENSE, 30.0)
        w.entries += paid("c", EntryType.CONTRA, 40.0)

        val s = daySummary(queries, now)

        assertEquals(startOfDay(now), s.day)
        assertEquals(350.0, s.sales, 1e-9)
        assertEquals(2, s.bills)
        assertEquals(20.0, s.returns, 1e-9)
        assertEquals(100.0, s.cashIn, 1e-9)
        assertEquals(50.0, s.bankIn, 1e-9)
        assertEquals("the refund and the expense; the transfer is left out", 50.0, s.moneyOut, 1e-9)
        assertEquals("the old 999 and the 200 left on today's bill; the return was refunded", 1199.0, s.toCollect, 1e-9)
        assertEquals("Salt has no low-stock level, so it isn't counted", 1, s.lowStock)
    }

    @Test fun theMessageNamesTheShopAndLeavesOutEmptyLines() {
        val text = daySummaryText("Asha Stores", daySummary(queries, now))
        assertTrue(text, text.startsWith("*Asha Stores*"))
        assertTrue(text, text.contains("Sales: "))
        assertTrue(text, text.contains("(0 bills)"))
        assertFalse("no returns today", text.contains("Returns"))
        assertFalse("nobody owes", text.contains("owe"))
        assertFalse(text.contains("low on stock"))
    }

    @Test fun homeOffersTheSummaryAfterClosingUntilItIsSent() {
        val at = { h: Int -> Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, h) }.timeInMillis }
        val on = Settings(summaryPhone = "98765 43210", closingHour = 20)
        assertFalse("no number, no summary", daySummaryDue(Settings(), 0L, at(22)))
        assertFalse("before closing", daySummaryDue(on, 0L, at(19)))
        assertTrue(daySummaryDue(on, 0L, at(20)))
        assertTrue("sent yesterday", daySummaryDue(on, startOfDay(at(20)) - 86_400_000L, at(21)))
        assertFalse("already sent today", daySummaryDue(on, startOfDay(at(20)), at(21)))
    }

    @Test fun theSummaryNumberAndClosingTimeAreSavedWithTheShop() {
        val s = Settings(summaryPhone = "9876543210", closingHour = 22)
        val back = Settings.from(JSONObject(s.toJson().toString()))
        assertEquals("9876543210", back.summaryPhone)
        assertEquals(22, back.closingHour)
        assertEquals(20, Settings.from(JSONObject(Settings().toJson().toString())).closingHour)
        assertEquals(23, Settings.from(JSONObject().put("closingHour", 99)).closingHour)
    }
}
