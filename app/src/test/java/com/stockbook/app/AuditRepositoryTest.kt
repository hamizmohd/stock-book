package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.data.repo.AuditRepository
import com.stockbook.app.data.rules.AccessPolicy
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** The activity log and recycle bin on their own: a plain ShopState and a fixed role. */
class AuditRepositoryTest {
    private val shop = ShopState()
    private val state = shop.writer()
    private var role = Role.OWNER
    private var saves = 0
    private val repo = AuditRepository(
        state,
        policy = { AccessPolicy(role) },
        refuse = { ok, _ -> if (ok) null else SaveResult.Denied("role") },
        userName = { "Asha" },
        nextNumber = { t -> (state.entries.filter { it.type.prefix == t.prefix }.maxOfOrNull { it.number } ?: 0) + 1 },
        save = { saves++ },
    )

    @Before fun shop() {
        state.stores += Store(id = "main", name = "Main")
        state.stores += Store(id = "godown", name = "Godown")
        state.items += Item(id = "rice", storeId = "main", name = "Rice")
        state.parties += Party(id = "ravi", name = "Ravi")
        state.accounts += Account(id = CASH_ACCOUNT, name = "Cash", type = AccountType.CASH)
    }

    private fun sale(id: String, number: Int, party: String? = "ravi") = Entry(
        id = id,
        type = EntryType.SALE,
        number = number,
        storeId = "main",
        partyId = party,
        accountId = CASH_ACCOUNT,
        lines = listOf(EntryLine("rice", "Rice", 1.0, 50.0, 0.0, "KG")),
    )

    /** Deletes [e] the way testShop does: log its last version, then take it out. */
    private fun delete(e: Entry) {
        repo.log("delete", e, "${e.numberStr} deleted", e)
        state.entries.removeAll { it.id == e.id }
    }

    @Test fun theLogIsNewestFirstAndKeepsTheLast5000() {
        val e = sale("s1", 1)
        repeat(AuditRepository.MAX + 10) { repo.log("edit", e, "change $it") }
        assertEquals(AuditRepository.MAX, repo.all.size)
        assertEquals("change ${AuditRepository.MAX + 9}", repo.all.first().summary)
        assertEquals("Asha", repo.all.first().by)
    }

    @Test fun aDeletedBillComesBackFromTheRecycleBin() {
        val s1 = sale("s1", 1)
        state.entries += s1
        delete(s1)
        val bin = repo.recycleBin()
        assertEquals(listOf("s1"), bin.map { it.entryId })
        assertTrue(repo.restoreDeleted(bin.single()))
        assertEquals(listOf("s1"), state.entries.map { it.id })
        assertTrue("it leaves the bin", repo.recycleBin().isEmpty())
        assertEquals("restore", repo.all.first().action)
        assertEquals(1, saves)
    }

    @Test fun aRestoredBillWhoseNumberWasTakenGetsTheNextOne() {
        val s1 = sale("s1", 1)
        state.entries += s1
        delete(s1)
        state.entries += sale("s1b", 1) // a new bill took number 1 meanwhile
        assertTrue(repo.restoreDeleted(repo.recycleBin().single()))
        assertEquals(2, state.entries.first { it.id == "s1" }.number)
    }

    @Test fun aBillWhosePartyIsGoneCantComeBack() {
        val s1 = sale("s1", 1)
        state.entries += s1
        delete(s1)
        state.parties.clear()
        assertFalse(repo.restoreDeleted(repo.recycleBin().single()))
        assertTrue(state.entries.isEmpty())
    }

    @Test fun aTransferComesBackAsAPair() {
        val out = Entry(
            id = "out",
            type = EntryType.TRANSFER_OUT,
            number = 1,
            storeId = "main",
            linkId = "in",
            otherStoreId = "godown",
            lines = listOf(EntryLine("rice", "Rice", 2.0, 40.0, 0.0, "KG")),
        )
        val inn = out.copy(
            id = "in",
            type = EntryType.TRANSFER_IN,
            storeId = "godown",
            linkId = "out",
            otherStoreId = "main",
        )
        state.entries += listOf(out, inn)
        delete(out)
        delete(inn)
        assertTrue(repo.restoreDeleted(repo.recycleBin().first { it.entryId == "out" }))
        assertEquals(setOf("out", "in"), state.entries.map { it.id }.toSet())
    }

    @Test fun onlyRolesThatMayDeleteCanRestore() {
        val s1 = sale("s1", 1)
        state.entries += s1
        delete(s1)
        role = Role.SALES
        assertFalse(repo.restoreDeleted(repo.recycleBin().single()))
        assertTrue(state.entries.isEmpty())
        assertEquals(0, saves)
    }
}
