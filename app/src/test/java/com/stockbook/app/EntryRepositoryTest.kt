package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.data.repo.AuditRepository
import com.stockbook.app.data.repo.EntryRepository
import com.stockbook.app.data.rules.AccessPolicy
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** EntryRepository on its own: a plain ShopState, a fixed role and a real AuditRepository. */
class EntryRepositoryTest {
    private val shop = ShopState()
    private val state = shop.writer()
    private var role = Role.OWNER
    private var user = ""
    private var saves = 0
    private var revision = 0
    private val refuse: (
        Boolean,
        String,
    ) -> SaveResult.Denied? = { ok, _ -> if (ok) null else SaveResult.Denied("role") }
    private lateinit var repo: EntryRepository
    private lateinit var audit: AuditRepository

    @Before fun shop() {
        audit =
            AuditRepository(state, {
                AccessPolicy(role, user)
            }, refuse, { "Asha" }, { repo.nextIn(it) }, {
                saves++
                revision++
            })
        repo = EntryRepository(
            state,
            EntryRepository.Access({ AccessPolicy(role, user) }, refuse, { SaveResult.Denied(it) }),
            audit = audit,
            avgCost = { emptyMap() },
            describe = object : EntryRepository.Describe {
                override fun added(e: Entry) = "added ${e.numberStr}"

                override fun changed(old: Entry, new: Entry) = "changed ${new.numberStr}"

                override fun deleted(e: Entry) = "deleted ${e.numberStr}"
            },
            save = {
                saves++
                revision++
            },
            revision = { revision },
        )
        state.stores += Store(id = "main", name = "Main")
        state.stores += Store(id = "godown", name = "Godown")
        state.items += Item(id = "rice", storeId = "main", name = "Rice", unit = "KG")
    }

    private fun line(qty: Double = 1.0) = EntryLine("rice", "Rice", qty, 50.0, 0.0, "KG")

    @Test fun nextNumberIndexUpdatesAfterSavingAndWithinABatch() {
        assertEquals(1, repo.nextIn("S-"))
        assertEquals(1, repo.nextIn("S-"))
        state.entries += Entry(id = "one", type = EntryType.SALE, storeId = "main", number = 1)
        assertEquals(2, repo.nextIn("S-"))
        state.entries[0] = state.entries[0].copy(number = 5)
        revision++
        assertEquals(6, repo.nextIn("S-"))
    }

    @Test fun oldBillsImportAtomicallyAndOnlyOwnerMayAddThem() {
        state.parties += Party(id = "p", name = "Ravi", openingBalance = Paise.of(1_500.0))
        fun old(ref: String, amount: Double) = Entry(
            type = EntryType.OLD_RECEIVABLE, storeId = "main", partyId = "p",
            date = 1_000L, dueDate = 2_000L,
            oldBillRef = ref, oldDueAmount = Paise.of(amount), openingApplied = Paise.of(amount),
        )
        val first = old("A-1", 1_000.0)
        val bad = old("A-2", 600.0)
        assertTrue(repo.saveOldBills(listOf(first, bad)) is SaveResult.Denied)
        assertTrue(state.entries.isEmpty())
        assertEquals(0, saves)
        assertEquals(SaveResult.Ok, repo.saveOldBills(listOf(first, old("A-2", 500.0))))
        assertEquals(2, state.entries.size)
        assertEquals(1, saves)
        assertEquals(listOf("A-1", "A-2"), state.entries.map { it.numberStr })
        role = Role.SALES
        assertTrue(repo.save(old("A-3", 10.0)) is SaveResult.Denied)
    }

    @Test fun pairedPhonesUseSeparatePrintedBillSeries() {
        val main = repo.seriesFor(EntryType.SALE)
        state.settings = state.settings.copy(
            syncPeer = "192.168.1.2", deviceId = "aaaaaaaa-0000-0000-0000-000000000000",
        )
        val first = repo.seriesFor(EntryType.SALE)
        state.settings = state.settings.copy(syncPeer = "")
        assertEquals("disconnecting keeps printed numbers in the same series", first, repo.seriesFor(EntryType.SALE))
        state.settings = state.settings.copy(deviceId = "bbbbbbbb-0000-0000-0000-000000000000")
        val second = repo.seriesFor(EntryType.SALE)
        assertNotEquals(main, first)
        assertNotEquals(first, second)
        assertTrue(first.endsWith("/"))
    }

    @Test fun billsAreNumberedPerTypeAndLogged() {
        repo.save(Entry(id = "s1", type = EntryType.SALE, storeId = "main", lines = listOf(line())))
        repo.save(Entry(id = "s2", type = EntryType.SALE, storeId = "main", lines = listOf(line())))
        repo.save(Entry(id = "p1", type = EntryType.PURCHASE, storeId = "main", lines = listOf(line())))
        assertEquals(listOf(1, 2, 1), listOf("s1", "s2", "p1").map { id -> state.entries.first { it.id == id }.number })
        repo.save(state.entries.first { it.id == "s1" }.copy(lines = listOf(line(3.0))))
        assertEquals(listOf("edit", "add", "add", "add"), audit.all.map { it.action })
        assertTrue("the edit keeps the old version", audit.all.first().before.isNotBlank())
    }

    @Test fun billingAChallanMarksItBilledAndDeletingTheSaleUnbillsIt() {
        repo.save(Entry(id = "dc", type = EntryType.DELIVERY_CHALLAN, storeId = "main", lines = listOf(line())))
        repo.save(Entry(id = "sale", type = EntryType.SALE, storeId = "main", linkId = "dc", lines = listOf(line())))
        assertEquals(EntryType.CHALLAN_BILLED, state.entries.first { it.id == "dc" }.type)
        assertEquals(SaveResult.Ok, repo.delete("sale"))
        assertEquals(EntryType.DELIVERY_CHALLAN, state.entries.single().type)
    }

    @Test fun aTransferMakesBothHalvesAndTheItemInTheOtherStore() {
        val out =
            Entry(
                id = "t",
                type = EntryType.TRANSFER_OUT,
                storeId = "main",
                otherStoreId = "godown",
                lines = listOf(line(2.0)),
            )
        assertEquals(SaveResult.Ok, repo.saveTransfer(out))
        val tOut = state.entries.first { it.type == EntryType.TRANSFER_OUT }
        val tIn = state.entries.first { it.type == EntryType.TRANSFER_IN }
        assertEquals(tIn.id, tOut.linkId)
        assertEquals(tOut.id, tIn.linkId)
        val copy = state.items.single { it.storeId == "godown" }
        assertEquals("Rice", copy.name)
        assertEquals(0.0, copy.openingStock, 0.0)
        assertEquals(copy.id, tIn.lines.single().itemId)
        assertEquals(SaveResult.Ok, repo.delete(tIn.id))
        assertTrue("deleting one half deletes both", state.entries.isEmpty())
    }

    @Test fun aTransferToTheSameOrAMissingStoreIsRefused() {
        val same = Entry(type = EntryType.TRANSFER_OUT, storeId = "main", otherStoreId = "main", lines = listOf(line()))
        assertTrue(repo.saveTransfer(same) is SaveResult.Denied)
        assertTrue(repo.saveTransfer(same.copy(otherStoreId = "gone")) is SaveResult.Denied)
        assertTrue(state.entries.isEmpty())
    }

    @Test fun rolesAreChecked() {
        role = Role.SALES
        user = "Ravi"
        assertTrue(
            "sales staff can't purchase",
            repo.save(Entry(type = EntryType.PURCHASE, storeId = "main")) is SaveResult.Denied,
        )
        assertEquals(
            SaveResult.Ok,
            repo.save(Entry(id = "s", type = EntryType.SALE, storeId = "main", createdBy = "Ravi")),
        )
        assertTrue("or delete", repo.delete("s") is SaveResult.Denied)
        assertEquals(1, state.entries.size)
    }
}
