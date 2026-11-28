package com.stockbook.app

import com.stockbook.app.data.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class StaffIdentityTest {
    private lateinit var first: Staff
    private lateinit var second: Staff

    @Before fun setup() {
        testShop.session.lock()
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.session.staffRecords = { testShop.staff }
        first = Staff(name = "Same", pin = "1111", role = Role.SALES)
        second = Staff(name = "Same", pin = "2222", role = Role.SALES)
        testShop.staffRepo.save(first)
        testShop.staffRepo.save(second)
    }

    @Test fun duplicateNamesCannotEditEachOthersEntries() {
        testShop.session.user = first
        val entry = Entry(
            type = EntryType.SALE, storeId = testShop.storeId, createdBy = first.name,
            createdById = first.id,
        )
        assertEquals(SaveResult.Ok, testShop.entriesRepo.save(entry))
        testShop.session.user = second
        assertFalse(testShop.session.canEdit(entry))
        assertTrue(testShop.entriesRepo.save(entry.copy(remark = "changed")) is SaveResult.Denied)
    }

    @Test fun roleAndRemovalTakeEffectWithoutLoggingOut() {
        testShop.session.user = first
        assertTrue(testShop.session.canCreate(EntryType.SALE))
        testShop.session.user = null
        testShop.staffRepo.save(first.copy(role = Role.VIEWER))
        testShop.session.user = first
        assertFalse(testShop.session.canCreate(EntryType.SALE))
        testShop.session.user = null
        testShop.staffRepo.delete(first.id)
        testShop.session.user = first
        assertEquals(Role.VIEWER, testShop.session.role)
    }

    @Test fun editCannotChangeTypeOrCreator() {
        testShop.session.user = first
        val entry = Entry(
            type = EntryType.SALE, storeId = testShop.storeId, createdBy = first.name,
            createdById = first.id,
        )
        assertEquals(SaveResult.Ok, testShop.entriesRepo.save(entry))
        assertTrue(testShop.entriesRepo.save(entry.copy(type = EntryType.INCOME)) is SaveResult.Denied)
        assertTrue(testShop.entriesRepo.save(entry.copy(createdById = second.id)) is SaveResult.Denied)
    }

    @Test fun transferCannotImpersonateAnotherStaffMemberOrBeAddedTwice() {
        first = first.copy(role = Role.SALES_PURCHASE)
        testShop.staffRepo.save(first)
        val destination = Store(name = "Godown")
        testShop.storesRepo.save(destination)
        val item = Item(storeId = testShop.storeId, name = "Rice", openingStock = 5.0)
        testShop.itemsRepo.save(item)
        testShop.session.user = first
        val transfer = Entry(
            type = EntryType.TRANSFER_OUT, storeId = testShop.storeId, otherStoreId = destination.id,
            lines = listOf(EntryLine(item.id, item.name, 1.0, 0.0, 0.0, item.unit)),
            createdBy = first.name, createdById = first.id,
        )
        assertTrue(testShop.entriesRepo.saveTransfer(transfer.copy(createdById = second.id)) is SaveResult.Denied)
        assertEquals(SaveResult.Ok, testShop.entriesRepo.saveTransfer(transfer))
        assertTrue(testShop.entriesRepo.saveTransfer(transfer) is SaveResult.Denied)
        assertEquals(2, testShop.entries.size)
    }
}
