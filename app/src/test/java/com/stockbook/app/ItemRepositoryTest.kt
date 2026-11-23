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
    private var tidied = 0
    private val photos = Files.createTempDirectory("photos").toFile()
    private val repo = ItemRepository(
        state,
        policy = { AccessPolicy(role) },
        refuse = { ok, _ -> if (ok) null else SaveResult.Denied("not allowed") },
        photo = { File(photos, "$it.jpg") },
        afterLinesRemoved = { tidied++ },
        save = { saves++ },
    )

    private val rice = Item(id = "rice", name = "Rice", unit = "KG")
    private val dal = Item(id = "dal", name = "Dal", unit = "KG")

    private fun bill(id: String, vararg items: Item) =
        Entry(id = id, type = EntryType.SALE, lines = items.map { EntryLine(it.id, it.name, 1.0, 10.0, 0.0, it.unit) })

    @Test fun renamingAnItemRenamesItOnItsBills() {
        repo.save(rice)
        state.entries += bill("b1", rice, dal)
        assertEquals(SaveResult.Ok, repo.save(rice.copy(name = "Basmati Rice", unit = "BAG")))
        val line = state.entries.single().lines.first { it.itemId == "rice" }
        assertEquals("Basmati Rice", line.name)
        assertEquals("BAG", line.unit)
        assertEquals(listOf("Basmati Rice"), repo.all.map { it.name })
        assertEquals(2, saves)
    }

    @Test fun deletingAnItemTakesItOffBillsAndDropsEmptyBills() {
        repo.save(rice)
        repo.save(dal)
        state.entries += bill("both", rice, dal)
        state.entries += bill("riceOnly", rice)
        File(photos, "rice.jpg").writeText("photo")
        assertEquals(SaveResult.Ok, repo.delete("rice"))
        assertEquals(listOf("dal"), repo.all.map { it.id })
        assertEquals(listOf("both"), state.entries.map { it.id })
        assertEquals(listOf("dal"), state.entries.single().lines.map { it.itemId })
        assertFalse("the photo goes too", File(photos, "rice.jpg").exists())
        assertEquals(1, tidied)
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
