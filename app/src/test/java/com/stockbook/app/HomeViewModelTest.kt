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
import com.stockbook.app.data.Role
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Store
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.repo.SettingsRepository
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.ui.HomeViewModel
import com.stockbook.app.util.Books
import com.stockbook.app.util.Period
import com.stockbook.app.util.buildReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** HomeViewModel with a plain ShopState: the home screen's figures without a phone. */
class HomeViewModelTest {
    private val now = System.currentTimeMillis()
    private val day = 86_400_000L
    private val shop = ShopState()
    private var rev = 0
    private var role = Role.OWNER
    private val w = shop.writer().apply {
        stores += Store(id = "s1", name = "Main")
        settings = settings.copy(currentStoreId = "s1", ownerName = "Ravi Kumar")
        accounts += Account(id = CASH_ACCOUNT, name = "Cash in Hand", type = AccountType.CASH)
        items +=
            Item(
                id = "a",
                storeId = "s1",
                name = "Soap",
                openingStock = 10.0,
                lowStock = 12.0,
                purchasePrice = 20.0,
                salePrice = 30.0,
            )
        parties += Party(id = "p1", name = "Hotel")
        // A sale today, paid in cash, and an older unpaid sale past its due date.
        entries += Entry(
            id = "s1",
            type = EntryType.SALE,
            number = 1,
            date = now,
            storeId = "s1",
            accountId = CASH_ACCOUNT,
            paid = Paise.of(60.0),
            lines = listOf(EntryLine("a", "Soap", 2.0, 30.0, 0.0, "PCS")),
        )
        entries += Entry(
            id = "s2",
            type = EntryType.SALE,
            number = 2,
            date = now - 20 * day,
            dueDate = now - 5 * day,
            storeId = "s1",
            partyId = "p1",
            lines = listOf(EntryLine("a", "Soap", 1.0, 30.0, 0.0, "PCS")),
        )
    }
    private val settings = SettingsRepository(w) { rev++ }
    private val vm = HomeViewModel(ShopQueries(shop, revision = { rev }), settings) { AccessPolicy(role) }

    @Test fun todaysCardAddsUpTodaysSalesAndCash() {
        val f = vm.today()
        assertEquals(60.0, f.sales, 1e-9)
        assertEquals(1, f.bills)
        assertEquals(60.0, f.moneyIn, 1e-9)
        assertEquals(60.0, f.cashInHand, 1e-9)
    }

    @Test fun theDashboardShowsStockValueLowItemsAndRecentBills() {
        val d = vm.dashboard(Period.ALL.range())
        assertEquals("7 left at cost 20", 140.0, d.stockValue, 1e-9)
        assertEquals(listOf("Soap"), d.low.map { it.name })
        assertEquals(listOf("s1", "s2"), d.recent.map { it.id })
        assertEquals(90.0, d.sales, 1e-9)
    }

    /** The owner's rule (7 Dec 2026): stock below zero, sold before its purchase was entered, is worth nothing. */
    @Test fun stockBelowZeroCountsAsNoneInEveryStockValue() {
        w.items += Item(id = "b", storeId = "s1", name = "Biscuits", purchasePrice = 10.0, salePrice = 15.0)
        w.entries += Entry(
            id = "s3",
            type = EntryType.SALE,
            number = 3,
            date = now,
            storeId = "s1",
            accountId = CASH_ACCOUNT,
            paid = Paise.of(30.0),
            lines = listOf(EntryLine("b", "Biscuits", 2.0, 15.0, 0.0, "PCS")),
        )
        rev++
        val queries = ShopQueries(shop, revision = { rev })
        assertEquals("the biscuits really are at -2", -2.0, queries.stockMap()["b"] ?: 0.0, 1e-9)
        val d = vm.dashboard(Period.ALL.range())
        assertEquals("only the 7 soaps at cost 20", 140.0, d.stockValue, 1e-9)
        assertEquals("only the 7 soaps at 30", 210.0, d.saleValue, 1e-9)

        val r = buildReport(queries, "stock", Period.ALL.range(), "")
        val biscuits = r.rows.single { it[0] == "Biscuits" }
        assertEquals("the report still shows the real count", "-2 PCS", biscuits[biscuits.size - 4])
        assertEquals(listOf("0.00", "0.00"), biscuits.takeLast(2))
        assertEquals(listOf("140.00", "210.00"), r.footer.orEmpty().takeLast(2))
        assertEquals(140.0, Books.closingStock(queries), 1e-9)
    }

    @Test fun overdueBillsOnlyForPeopleWhoMaySeeMoney() {
        assertEquals(listOf("s2"), vm.overdue().map { it.first.id })
        role = Role.SALES_PURCHASE
        assertTrue(vm.overdue().isEmpty())
    }

    @Test fun gettingStartedAndGreeting() {
        val p = vm.setup()
        assertFalse("no business name yet", p.shopDetails)
        assertTrue(p.item && p.party && p.sale)
        assertEquals("Ravi", vm.ownerFirstName)
        assertTrue(vm.isOwner)
        vm.hideGettingStarted()
        assertTrue(vm.hideGettingStarted)
        role = Role.VIEWER
        assertFalse(vm.canCreateAny)
    }

    /** A new item with no stock isn't "low": nothing has run out. Once it has had stock, 0 left is. */
    @Test fun aNewItemIsNotLowStock() {
        val fresh = Item(id = "new", storeId = "s1", name = "Ghee")
        assertTrue("on its own, 0 is low", com.stockbook.app.ui.isLow(fresh, 0.0))
        assertFalse(com.stockbook.app.ui.isLow(fresh, 0.0, vm.shop))
        val soap = vm.shop.items.single { it.id == "a" }
        assertTrue("sold out after being stocked", com.stockbook.app.ui.isLow(soap.copy(lowStock = 0.0), 0.0, vm.shop))
    }

    /** Get started also asks for a PIN and a copy off the phone; any kind of copy ticks the second. */
    @Test fun gettingStartedAsksForALockAndABackup() {
        settings.update { it.copy(businessName = "Ravi Stores") }
        val p = vm.setup()
        assertFalse("no PIN yet", p.lock)
        assertFalse("no copy off the phone yet", p.backup)
        assertFalse(p.allDone)
        settings.update { it.copy(pin = "p2:hash") }
        assertTrue(vm.setup().lock)
        assertTrue("Google Drive backup is on", vm.setup(driveOn = true).backup)
        settings.update { it.copy(backupFolder = "content://folder") }
        assertTrue("a daily backup folder", vm.setup().backup)
        settings.update { it.copy(backupFolder = "", lastSafeBackup = 1L) }
        assertTrue("a backup shared once", vm.setup().backup)
        assertTrue(vm.setup().allDone)
    }
}
