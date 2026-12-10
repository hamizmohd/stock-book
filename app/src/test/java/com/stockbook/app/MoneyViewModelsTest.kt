package com.stockbook.app

import com.stockbook.app.data.Account
import com.stockbook.app.data.AccountType
import com.stockbook.app.data.BankLine
import com.stockbook.app.data.CASH_ACCOUNT
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.OWNER_PIN
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Role
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Staff
import com.stockbook.app.data.Store
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.repo.AccountRepository
import com.stockbook.app.data.repo.SettingsRepository
import com.stockbook.app.data.repo.StaffRepository
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.ui.CashBankEvent
import com.stockbook.app.ui.CashBankViewModel
import com.stockbook.app.ui.LockViewModel
import com.stockbook.app.ui.StaffViewModel
import com.stockbook.app.ui.Unlock
import com.stockbook.app.util.Period
import com.stockbook.app.util.Pins
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cash & Bank, Staff and lock screen ViewModels with a plain ShopState: no testShop, no Robolectric. */
class MoneyViewModelsTest {
    private val now = System.currentTimeMillis()
    private val shop = ShopState()
    private var rev = 0
    private val w = shop.writer().apply {
        stores += Store(id = "s1", name = "Main")
        settings = settings.copy(currentStoreId = "s1", pin = Pins.hash("1234"))
        accounts +=
            Account(id = CASH_ACCOUNT, name = "Cash in Hand", type = AccountType.CASH, openingBalance = Paise.of(100.0))
        accounts += Account(id = "hdfc", name = "HDFC", type = AccountType.BANK)
        staff += Staff(id = "st", name = "Asha", pin = Pins.hash("5678"), role = Role.SALES_PURCHASE)
        entries +=
            Entry(
                id = "x",
                type = EntryType.EXPENSE,
                number = 1,
                date = now,
                accountId = CASH_ACCOUNT,
                paid = Paise.of(30.0),
            )
        entries +=
            Entry(id = "i", type = EntryType.INCOME, number = 1, date = now, accountId = "hdfc", paid = Paise.of(200.0))
        bankLines += BankLine(id = "l", accountId = "hdfc", amount = Paise.of(200.0))
    }
    private val owner = { AccessPolicy(Role.OWNER) }
    private val refuse: (
        Boolean,
        String,
    ) -> SaveResult.Denied? = { ok, _ -> if (ok) null else SaveResult.Denied("role") }
    private val queries = ShopQueries(shop, revision = { rev })
    private val settings = SettingsRepository(w) { rev++ }
    private val staffRepo = StaffRepository(w, owner, refuse) { rev++ }
    private val accounts = AccountRepository(w, owner, refuse, { SaveResult.Denied(it) }) { rev++ }

    @Test fun cashAndBankShowBalancesMovesAndWhatToReconcile() {
        val vm = CashBankViewModel(queries, accounts)
        vm.onEvent(CashBankEvent.ChangePeriod(Period.ALL, 0L, 0L))
        assertEquals(270.0, vm.total, 1e-9)
        assertEquals(listOf("x", "i").sorted(), vm.moves.map { it.first.id }.sorted())
        vm.onEvent(CashBankEvent.Select("hdfc"))
        assertEquals(listOf("i"), vm.moves.map { it.first.id })
        assertEquals(listOf("HDFC" to 1), vm.banksToReconcile().map { (a, n) -> a.name to n })
        assertTrue(vm.isNew(Account(name = "SBI", type = AccountType.BANK)))
    }

    @Test fun staffPinsMustBeUniqueAndAreStoredHashed(): Unit = runBlocking {
        val vm = StaffViewModel(queries, staffRepo, settings)
        assertTrue(vm.hasOwnerPin)
        assertTrue("the owner's PIN", vm.pinTaken("1234", "new"))
        assertTrue("Asha's PIN", vm.pinTaken("5678", "new"))
        assertFalse("Asha may keep her own", vm.pinTaken("5678", "st"))
        vm.save(Staff(id = "n"), "  Ravi ", "4321", Role.VIEWER)
        val ravi = shop.staff.single { it.id == "n" }
        assertEquals("Ravi", ravi.name)
        assertTrue(Pins.isHashed(ravi.pin))
        assertTrue(Pins.matches("4321", ravi.pin))
        vm.save(ravi, "Ravi", "", Role.ADMIN)
        assertEquals("an empty PIN keeps the old one", ravi.pin, shop.staff.single { it.id == "n" }.pin)
    }

    @Test fun theOwnersPinLogsInAsOwnerAndAStaffPinAsThatPerson(): Unit = runBlocking {
        var who: Staff? = Staff(name = "nobody")
        val vm = LockViewModel(queries, settings, staffRepo) { who = it }
        assertEquals(Unlock.OWNER, vm.check("1234"))
        assertNull(who)
        assertEquals(Unlock.STAFF, vm.check("5678"))
        assertEquals("Asha", who?.name)
        assertTrue(vm.hasStaff)
    }

    /** PINs set before easy ones were refused: learnt when typed, so Home can ask for new ones; a new PIN clears it. */
    @Test fun easyPinsAreNotedWhenTypedAndClearedWhenChanged(): Unit = runBlocking {
        val vm = LockViewModel(queries, settings, staffRepo) { }
        vm.check("1234")
        vm.check("5678")
        assertEquals(setOf(OWNER_PIN, "st"), shop.settings.easyPins)
        val asha = shop.staff.single { it.id == "st" }
        StaffViewModel(queries, staffRepo, settings).save(asha, "Asha", "7391", Role.SALES)
        assertEquals("Asha's new PIN", setOf(OWNER_PIN), shop.settings.easyPins)
        vm.setNewPin("4821")
        assertTrue(shop.settings.easyPins.isEmpty())
        vm.check("4821")
        assertTrue("an ordinary PIN isn't noted", shop.settings.easyPins.isEmpty())
    }

    @Test fun wrongPinsMakeTheKeypadWait(): Unit = runBlocking {
        val vm = LockViewModel(queries, settings, staffRepo) { }
        assertEquals(0, vm.waitSeconds())
        repeat(5) { assertEquals(Unlock.WRONG, vm.check("0000")) }
        assertTrue("5 wrong PINs: a wait", vm.waitSeconds() > 0)
        assertTrue(vm.lockedUntil > 0)
    }

    /** Two guesses at once would get round the wait: a PIN typed while another is checked is neither checked nor counted. */
    @Test fun aPinTypedWhileAnotherIsCheckedIsNotCheckedOrCounted(): Unit = runBlocking {
        var who: Staff? = Staff(name = "nobody")
        val vm = LockViewModel(queries, settings, staffRepo) { who = it }
        val first = async { vm.check("0000") }
        yield()
        assertTrue("the keypad waits while a PIN is checked", vm.checking)
        assertEquals(Unlock.NOT_CHECKED, vm.check("1234"))
        assertEquals(Unlock.WRONG, first.await())
        assertFalse(vm.checking)
        assertEquals("only the first counted", 1, shop.settings.pinFails)
        assertEquals("nobody logged in", "nobody", who?.name)
    }

    /** The wait after wrong PINs is kept by the check itself, not only by the keypad being off. */
    @Test fun duringTheWaitEvenTheRightPinIsNotChecked(): Unit = runBlocking {
        var who: Staff? = Staff(name = "nobody")
        val vm = LockViewModel(queries, settings, staffRepo) { who = it }
        repeat(5) { vm.check("0000") }
        val fails = shop.settings.pinFails
        assertEquals(Unlock.NOT_CHECKED, vm.check("1234"))
        assertEquals("nobody", who?.name)
        assertEquals("not counted either", fails, shop.settings.pinFails)
    }

    @Test fun theOwnerWinsIfAStaffMemberHasTheSamePin(): Unit = runBlocking {
        staffRepo.save(Staff(id = "dup", name = "Copy", pin = Pins.hash("1234"), role = Role.VIEWER))
        var who: Staff? = Staff(name = "nobody")
        val vm = LockViewModel(queries, settings, staffRepo) { who = it }
        assertEquals(Unlock.OWNER, vm.check("1234"))
        assertNull(who)
    }
}
