package com.stockbook.app

import com.stockbook.app.data.Account
import com.stockbook.app.data.AccountType
import com.stockbook.app.data.BankLine
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.Role
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Store
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.repo.AuditRepository
import com.stockbook.app.data.repo.EntryRepository
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.ui.EntryViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** EntryViewModel with a plain ShopState: the bill screen's lookups and permissions, without a phone. */
class EntryViewModelTest {
    private val shop = ShopState()
    private var rev = 0
    private var role = Role.OWNER
    private val w = shop.writer().apply {
        stores += Store(id = "s1", name = "Main")
        settings = settings.copy(currentStoreId = "s1")
        accounts += Account(id = "bank1", name = "HDFC", type = AccountType.BANK)
        parties += Party(id = "p1", name = "Ravi")
        entries += Entry(id = "so", type = EntryType.SALES_ORDER, number = 1, storeId = "s1", partyId = "p1")
        entries += Entry(
            id = "s",
            type = EntryType.SALE,
            number = 1,
            storeId = "s1",
            partyId = "p1",
            linkId = "so",
            accountId = "bank1",
            paid = Paise.of(50.0),
            lines = listOf(EntryLine("i1", "Tea", 2.0, 100.0, 0.0, "PCS")),
        )
        bankLines += BankLine(id = "b1", accountId = "bank1", entryId = "s", amount = Paise.of(50.0))
    }
    private val refuse: (
        Boolean,
        String,
    ) -> SaveResult.Denied? = { ok, _ -> if (ok) null else SaveResult.Denied("role") }
    private val queries = ShopQueries(shop, revision = { rev })
    private val audit = AuditRepository(w, { AccessPolicy(role) }, refuse, { "Owner" }, { 1 }, { rev++ })
    private val entries = EntryRepository(
        w,
        policy = { AccessPolicy(role) },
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

    private fun vm(id: String) = EntryViewModel(queries, entries, { AccessPolicy(role) }, id)

    @Test fun aSaleShowsItsPartyStoreLinkedOrderAndBankMatch() {
        val s = vm("s").state!!
        assertEquals("Ravi", s.party?.name)
        assertEquals("Main", s.storeName)
        assertEquals("so", s.linked?.id)
        assertEquals("b1", s.bankLine?.id)
        assertEquals("HDFC", s.bankAccountName)
        assertEquals(150.0, s.partyBalance!!, 1e-9)
        assertEquals("HDFC", vm("s").accountName("bank1"))
        assertNull("a sale isn't converted", s.convertTo)
        assertFalse(s.printerSet)
    }

    @Test fun anOrderCanBeTurnedIntoASaleByWhoMayMakeSales() {
        assertEquals(EntryType.SALE, vm("so").state!!.convertTo)
        role = Role.VIEWER
        assertNull(vm("so").state!!.convertTo)
        assertFalse(vm("so").state!!.canEdit)
        assertFalse(vm("so").state!!.canDelete)
    }

    @Test fun deletingTheBillLeavesNoState() {
        val v = vm("s")
        assertTrue(v.delete())
        rev++
        assertNull(v.state)
    }

    @Test fun staffWhoMayNotDeleteCannot() {
        role = Role.VIEWER
        assertFalse(vm("s").delete())
        assertTrue(shop.entries.any { it.id == "s" })
    }
}
