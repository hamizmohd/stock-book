package com.stockbook.app

import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Item
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.ShopData
import com.stockbook.app.data.storage.MemoryShopStorage
import com.stockbook.app.data.sync.HybridClock
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

/**
 * T4 (Road to 10): property tests for the sync merge, on the real merge code. In each random case three phones start
 * from the same shop and make random edits to the same records (prices, names, new and deleted items, bills, parties).
 * Their clocks are frozen at nearly the same time, so two phones often stamp an edit with exactly the same time and
 * the tie rules are exercised too. Then:
 *  - order doesn't matter: phones that receive the three change sets in every possible order end with the same shop;
 *  - receiving twice changes nothing;
 *  - two phones that exchange changes end with the same shop.
 * A failure names the seed, so the case can be run again exactly.
 */
class SyncMergePropertyTest {
    private val start = 1_800_000_000_000L

    private fun phone(wall: Long): ShopData = ShopData().apply {
        hybridClock = HybridClock { wall }
        reopen(MemoryShopStorage())
        session.unlocked = true
    }

    /** The shop every phone starts from. */
    private fun base(): ShopData = phone(start).apply {
        restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        for (n in 1..4) saveItem(Item(id = "item$n", storeId = storeId, name = "Item $n", salePrice = 10.0 * n))
        for (n in 1..2) saveParty(Party(id = "party$n", name = "Party $n"))
    }

    /** A phone holding exactly [from]'s shop, with its clock frozen at [wall]. */
    private fun copyOf(from: ShopData, wall: Long): ShopData = phone(wall).apply {
        replaceAllWith(from.changesSince(0))
    }

    /**
     * A phone that makes bills: like every synced phone, it has its own bill series ([tag]), so two phones never give
     * out the same number (docs/SYNC.md). Clashing numbers are renumbered, which depends on what arrived first; that
     * is checked in MultiPhoneSyncTest.
     */
    private fun billingCopyOf(from: ShopData, wall: Long, tag: String): ShopData = copyOf(from, wall).apply {
        updateSettings { it.copy(phoneCode = tag) }
    }

    /** What the owner sees: every item, party and bill, independent of list order. */
    private fun books(p: ShopData): List<String> =
        (p.items.map { it.toJson() } + p.parties.map { it.toJson() } + p.entries.map { it.toJson() })
            .map { it.toString() }
            .sorted()

    /** Random edits on one phone, mostly to the records the other phones edit too. */
    private fun edit(p: ShopData, rnd: Random, tag: String) {
        repeat(1 + rnd.nextInt(8)) { step ->
            val items = p.items
            val parties = p.parties
            when (rnd.nextInt(7)) {
                0 -> items.randomOrNull(rnd)?.let { p.saveItem(it.copy(salePrice = (1 + rnd.nextInt(999)).toDouble())) }

                1 -> items.randomOrNull(rnd)?.let { p.saveItem(it.copy(name = it.name + " $tag")) }

                2 -> p.saveItem(Item(id = "$tag-new$step", storeId = p.storeId, name = "New $tag $step"))

                3 -> items.randomOrNull(rnd)?.let { p.deleteItem(it.id) }

                4 -> parties.randomOrNull(rnd)?.let { p.saveParty(it.copy(phone = "98${rnd.nextInt(100_000_000)}")) }

                5 -> items.randomOrNull(rnd)?.let { item ->
                    val qty = (1 + rnd.nextInt(20)).toDouble()
                    p.saveEntry(
                        Entry(
                            id = "$tag-bill$step",
                            type = EntryType.SALE,
                            storeId = p.storeId,
                            partyId = parties.randomOrNull(rnd)?.id,
                            lines = listOf(EntryLine(item.id, item.name, qty, item.salePrice, 0.0, item.unit)),
                            paid = Paise.of(qty * item.salePrice),
                        ),
                    )
                }

                else -> p.entries.randomOrNull(rnd)?.let { p.deleteEntry(it.id) }
            }
        }
    }

    private fun <T> permutations(list: List<T>): List<List<T>> = if (list.size <= 1) {
        listOf(list)
    } else {
        list.indices.flatMap { i -> permutations(list - list[i]).map { listOf(list[i]) + it } }
    }

    @Test fun phonesAgreeWhateverOrderTheChangesArriveIn() {
        val base = base()
        repeat(CASES) { seed ->
            val rnd = Random(seed)
            // Clocks a few milliseconds apart at most: stamps from different phones often tie.
            val phones = listOf("A", "B", "C").map { it to billingCopyOf(base, start + rnd.nextInt(3), it) }
            phones.forEach { (tag, p) -> edit(p, rnd, tag) }
            val changes = phones.map { (_, p) -> p.changesSince(0) }

            val results = permutations(changes.indices.toList()).map { order ->
                val target = copyOf(base, start)
                order.forEach { target.applyChanges(changes[it]) }
                order to target
            }
            val expected = books(results.first().second)
            for ((order, target) in results) {
                assertEquals("seed $seed: changes in the order $order", expected, books(target))
                changes.forEach { target.applyChanges(it) }
                assertEquals("seed $seed: the same changes received twice ($order)", expected, books(target))
            }
        }
    }

    @Test fun twoPhonesThatExchangeChangesEndTheSame() {
        val base = base()
        repeat(CASES) { seed ->
            val rnd = Random(seed + 100_000)
            val a = billingCopyOf(base, start + rnd.nextInt(3), "A")
            val b = billingCopyOf(base, start + rnd.nextInt(3), "B")
            edit(a, rnd, "A")
            edit(b, rnd, "B")
            val fromA = a.changesSince(0)
            val fromB = b.changesSince(0)
            a.applyChanges(fromB)
            b.applyChanges(fromA)
            assertEquals("seed $seed", books(a), books(b))
        }
    }

    private companion object {
        /** Random cases per property; -Dstockbook.propertyCases=N runs more (as a long nightly run would). */
        val CASES = System.getProperty("stockbook.propertyCases")?.toIntOrNull() ?: 300
    }
}
