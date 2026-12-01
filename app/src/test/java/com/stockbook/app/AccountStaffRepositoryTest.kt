package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.data.repo.AccountRepository
import com.stockbook.app.data.repo.ItemRepository
import com.stockbook.app.data.repo.StaffRepository
import com.stockbook.app.data.rules.AccessPolicy
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Account, staff and category rules on their own: a plain ShopState and a fixed role, no testShop and no files. */
class AccountStaffRepositoryTest {
    private val shop = ShopState()
    private val state = shop.writer()
    private var role = Role.OWNER
    private var saves = 0
    private val refuse: (
        Boolean,
        String,
    ) -> SaveResult.Denied? = { ok, _ -> if (ok) null else SaveResult.Denied("role") }
    private val accounts =
        AccountRepository(state, { AccessPolicy(role) }, refuse, { SaveResult.Denied(it) }, { saves++ })
    private val staff = StaffRepository(state, { AccessPolicy(role) }, refuse, { saves++ })
    private val items =
        ItemRepository(state, { AccessPolicy(role) }, refuse, { File("none") }, { SaveResult.Denied(it) }, { saves++ })

    @Test fun deletingABankAccountMovesItsMoneyToCash() {
        accounts.save(Account(id = "hdfc", name = "HDFC", type = AccountType.BANK))
        state.entries += Entry(id = "paid", type = EntryType.PAYMENT_IN, accountId = "hdfc", paid = Paise.of(500.0))
        state.entries += Entry(id = "moved", type = EntryType.CONTRA, accountId = CASH_ACCOUNT, toAccountId = "hdfc")
        state.bankLines += BankLine(id = "l1", accountId = "hdfc", amount = Paise.of(500.0))
        assertEquals(SaveResult.Ok, accounts.delete("hdfc"))
        assertTrue(accounts.all.isEmpty())
        assertEquals(CASH_ACCOUNT, state.entries.first { it.id == "paid" }.accountId)
        assertEquals(CASH_ACCOUNT, state.entries.first { it.id == "moved" }.toAccountId)
        assertTrue("its statement lines go", state.bankLines.isEmpty())
    }

    @Test fun theBuiltInAccountsCantBeDeleted() {
        assertTrue(accounts.delete(CASH_ACCOUNT) is SaveResult.Denied)
        assertTrue(accounts.delete(BANK_ACCOUNT) is SaveResult.Denied)
        assertEquals(0, saves)
    }

    @Test fun onlyMoneyRolesTouchAccountsAndOnlyTheOwnerTouchesStaff() {
        role = Role.ADMIN
        assertEquals(SaveResult.Ok, accounts.save(Account(id = "a", name = "A")))
        assertTrue(staff.save(Staff(name = "Ravi")) is SaveResult.Denied)
        role = Role.SALES
        assertTrue(accounts.save(Account(id = "b", name = "B")) is SaveResult.Denied)
        role = Role.OWNER
        val ravi = Staff(name = "Ravi")
        assertEquals(SaveResult.Ok, staff.save(ravi))
        assertEquals(SaveResult.Ok, staff.delete(ravi.id))
        assertTrue(staff.all.isEmpty())
    }

    @Test fun deletingACategoryKeepsItsItems() {
        items.saveCategory(Category(id = "grain", name = "Grain"))
        items.save(Item(id = "rice", name = "Rice", categoryId = "grain"))
        assertEquals(SaveResult.Ok, items.deleteCategory("grain"))
        assertTrue(items.categories.isEmpty())
        assertNull(items.all.single().categoryId)
    }
}
