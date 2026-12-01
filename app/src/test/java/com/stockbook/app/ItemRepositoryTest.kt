package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.data.repo.ItemRepository
import com.stockbook.app.data.rules.AccessPolicy
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** ItemRepository on its own: a plain ShopState, a fixed role and counters instead of testShop and files. */
class ItemRepositoryTest {
    private val shop = ShopState()
    private val state = shop.writer()
    private var role = Role.OWNER
    private var saves = 0
    private val photos = Files.createTempDirectory("photos").toFile()
    private val repo = ItemRepository(
        state,
        policy = { AccessPolicy(role) },
        refuse = { ok, _ -> if (ok) null else SaveResult.Denied("not allowed") },
        photo = { File(photos, "$it.jpg") },
        deny = { SaveResult.Denied(it) },
        save = { saves++ },
    )

    private val rice = Item(id = "rice", name = "Rice", unit = "KG")
    private val dal = Item(id = "dal", name = "Dal", unit = "KG")

    private fun bill(id: String, vararg items: Item) =
        Entry(id = id, type = EntryType.SALE, lines = items.map { EntryLine(it.id, it.name, 1.0, 10.0, 0.0, it.unit) })

    /** Saved bills stay as they were (the owner's rule, docs/AUDIT.md finding 1). */
    @Test fun renamingAnItemLeavesItsSavedBillsAsTheyWere() {
        repo.save(rice)
        state.entries += bill("b1", rice, dal)
        val before = state.entries.single()
        assertEquals(SaveResult.Ok, repo.save(rice.copy(name = "Basmati Rice", unit = "BAG")))
        assertEquals(before, state.entries.single())
        assertEquals(listOf("Basmati Rice"), repo.all.map { it.name })
        assertEquals(2, saves)
    }

    @Test fun anItemOnABillCantBeDeletedButOneOnNoBillCan() {
        repo.save(rice)
        repo.save(dal)
        state.entries += bill("riceOnly", rice)
        val before = state.entries.toList()
        val refused = repo.delete("rice")
        assertTrue(refused is SaveResult.Denied)
        assertTrue((refused as SaveResult.Denied).reason, refused.reason.contains("1 bill"))
        assertEquals(before, state.entries.toList())
        assertEquals(1, repo.billsWith("rice"))
        File(photos, "dal.jpg").writeText("photo")
        assertEquals(SaveResult.Ok, repo.delete("dal"))
        assertEquals(listOf("rice"), repo.all.map { it.id })
        assertFalse("the photo goes too", File(photos, "dal.jpg").exists())
    }

    @Test fun rolesThatMayNotAreRefusedAndNothingChanges() {
        repo.save(rice)
        role = Role.SALES
        assertTrue(repo.save(dal) is SaveResult.Denied)
        assertTrue(repo.delete("rice") is SaveResult.Denied)
        assertEquals(listOf("rice"), repo.all.map { it.id })
        assertEquals(1, saves)
    }
}
