package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.data.repo.PartyRepository
import com.stockbook.app.data.rules.AccessPolicy
import org.junit.Assert.*
import org.junit.Test

/** PartyRepository on its own: a plain ShopState, a fixed role and a list for the activity log. */
class PartyRepositoryTest {
    private val shop = ShopState()
    private val state = shop.writer()
    private var role = Role.OWNER
    private var saves = 0
    private var tidied = 0
    private val logged = mutableListOf<String>()
    private val repo = PartyRepository(
        state,
        policy = { AccessPolicy(role) },
        refuse = { ok, _ -> if (ok) null else SaveResult.Denied("role") },
        logDeleted = { e, summary -> logged += "${e.id}: $summary" },
        afterEntriesRemoved = { tidied++ },
        save = { saves++ },
    )

    @Test fun deletingAPartyDeletesItsBillsAndLogsEachOne() {
        repo.save(Party(id = "ravi", name = "Ravi"))
        repo.save(Party(id = "asha", name = "Asha"))
        state.entries += Entry(id = "r1", type = EntryType.SALE, partyId = "ravi", number = 7)
        state.entries += Entry(id = "a1", type = EntryType.SALE, partyId = "asha")
        assertEquals(SaveResult.Ok, repo.delete("ravi"))
        assertEquals(listOf("asha"), repo.all.map { it.id })
        assertEquals(listOf("a1"), state.entries.map { it.id })
        assertEquals(1, logged.size)
        assertTrue(
            logged.single(),
            logged.single().startsWith("r1: ") && logged.single().endsWith("deleted with party Ravi"),
        )
        assertEquals(1, tidied)
    }

    @Test fun deletingAPriceListPutsItsPartiesBackOnNormalPrices() {
        repo.savePriceList(PriceList(id = "hotels", name = "Hotels"))
        repo.save(Party(id = "ravi", name = "Ravi", priceListId = "hotels"))
        assertEquals(SaveResult.Ok, repo.deletePriceList("hotels"))
        assertTrue(repo.priceLists.isEmpty())
        assertNull(repo.all.single().priceListId)
    }

    @Test fun rolesThatMayNotAreRefused() {
        role = Role.VIEWER
        assertTrue(repo.save(Party(name = "X")) is SaveResult.Denied)
        role = Role.SALES
        assertEquals(SaveResult.Ok, repo.save(Party(id = "y", name = "Y")))
        assertTrue("sales staff can't delete", repo.delete("y") is SaveResult.Denied)
        assertTrue("or change price lists", repo.savePriceList(PriceList(name = "P")) is SaveResult.Denied)
        assertEquals(1, saves)
    }
}
