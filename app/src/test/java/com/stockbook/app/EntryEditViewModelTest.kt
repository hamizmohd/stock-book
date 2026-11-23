package com.stockbook.app

import com.stockbook.app.data.Account
import com.stockbook.app.data.AccountType
import com.stockbook.app.data.BankLine
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Item
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Role
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Store
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.repo.AuditRepository
import com.stockbook.app.data.repo.BankRepository
import com.stockbook.app.data.repo.EntryRepository
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.ui.EntryEditViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** EntryEditViewModel with a plain ShopState: saving bills and transfers, numbering and bank matching. */
class EntryEditViewModelTest {
    private val shop = ShopState()
    private var rev = 0
    private var role = Role.OWNER
    private val w = shop.writer().apply {
        stores += Store(id = "s1", name = "Main")
        stores += Store(id = "s2", name = "Godown")
        settings = settings.copy(currentStoreId = "s1")
        accounts += Account(id = "hdfc", name = "HDFC", type = AccountType.BANK)
        items += Item(id = "a", storeId = "s1", name = "Soap", openingStock = 10.0)
        bankLines += BankLine(id = "l1", accountId = "hdfc", amount = Paise.of(90.0))
    }
    private val policy = { AccessPolicy(role, if (role == Role.OWNER) "" else "Asha") }
    private val refuse: (
        Boolean,
        String,
    ) -> SaveResult.Denied? = { ok, _ -> if (ok) null else SaveResult.Denied("role") }
    private val queries = ShopQueries(shop, revision = { rev })
    private val audit = AuditRepository(w, policy, refuse, { "Owner" }, { 1 }, { rev++ })
    private val entries = EntryRepository(
        w,
        policy = policy,
        refuse = refuse,
        deny = { SaveResult.Denied(it) },
        audit = audit,
        avgCost = { emptyMap() },
        describe = object : EntryRepository.Describe {
            override fun added(e: Entry) = "added"

            override fun changed(old: Entry, new: Entry) = "changed"

            override fun deleted(e: Entry) = "deleted"
        },
        save = { rev++ },
    )
    private val bank = BankRepository(w, policy, refuse) { rev++ }
    private val vm = EntryEditViewModel(queries, entries, bank, policy)

    private fun sale(id: String) = Entry(
        id = id,
        type = EntryType.SALE,
        storeId = "s1",
        accountId = "hdfc",
        paid = Paise.of(90.0),
        lines = listOf(EntryLine("a", "Soap", 2.0, 45.0, 0.0, "PCS")),
    )

    @Test fun aSaleGetsTheNextNumberAndCanBeMatchedToItsBankLine() {
        assertEquals(1, vm.nextNumber(EntryType.SALE))
        assertTrue(vm.save(sale("b1"), transfer = false))
        assertEquals("S-1", shop.entries.single().numberStr)
        assertEquals(2, vm.nextNumber(EntryType.SALE))
        vm.matchBankLine("l1", "b1")
        assertEquals("b1", shop.bankLines.single().entryId)
    }

    @Test fun aNewBillOffersTheMostUsedItemsFirst() {
        w.items += Item(id = "b", storeId = "s1", name = "Bread")
        w.items += Item(id = "z", storeId = "s2", name = "Elsewhere")
        assertEquals(
            "nothing sold yet: by name",
            listOf("Bread", "Soap"),
            vm.quickItems("s1", EntryType.SALE).map {
                it.name
            },
        )
        vm.save(sale("b1").copy(date = System.currentTimeMillis()), transfer = false)
        rev++
        assertEquals(
            "Soap was sold: it comes first",
            listOf("Soap", "Bread"),
            vm.quickItems("s1", EntryType.SALE).map {
                it.name
            },
        )
        assertEquals(1, vm.quickItems("s1", EntryType.SALE, n = 1).size)
    }

    @Test fun aTransferMakesBothHalves() {
        val out = Entry(
            type = EntryType.TRANSFER_OUT,
            storeId = "s1",
            otherStoreId = "s2",
            lines = listOf(EntryLine("a", "Soap", 3.0, 0.0, 0.0, "PCS")),
        )
        assertTrue(vm.save(out, transfer = true))
        assertEquals(setOf(EntryType.TRANSFER_OUT, EntryType.TRANSFER_IN), shop.entries.map { it.type }.toSet())
    }

    @Test fun aViewerCantMakeASaleAndStaffAreNamedOnTheirBills() {
        assertEquals("", vm.userName)
        role = Role.VIEWER
        assertFalse(vm.save(sale("b2"), transfer = false))
        assertTrue(shop.entries.isEmpty())
        assertEquals("Asha", vm.userName)
    }
}
