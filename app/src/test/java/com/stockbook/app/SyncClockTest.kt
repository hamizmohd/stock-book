package com.stockbook.app

import com.stockbook.app.data.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Sync must not depend on both phones having the right time. Two phones are played here by two data folders:
 * [phone] switches between them and sets that phone's own clock.
 */
class SyncClockTest {
    private val real = 1_800_000_000_000L          // "now" on a correct clock
    private val hour = 3_600_000L
    private lateinit var a: File
    private lateinit var b: File
    private var tick = 0L                           // real time passing between steps

    @Before fun setUp() {
        Session.user = null
        a = Files.createTempDirectory("phoneA").toFile(); b = Files.createTempDirectory("phoneB").toFile()
        tick = 0
    }

    @After fun tearDown() { Db.wallClock = { System.currentTimeMillis() } }

    /** Switch to a phone (as if it had just been restarted); its clock is [offset] away from the real time. */
    private fun phone(dir: File, offset: Long) {
        Db.flush()
        Db.wallClock = { real + tick + offset }
        Db.reopen(dir)
    }

    private fun later(ms: Long = 60_000) { tick += ms }

    @Test fun aPhoneWithAFastClockCannotOverwriteALaterEdit() {
        // Phone A's clock runs one hour fast. It has the shop's data and edits the customer's phone number.
        phone(a, offset = hour)
        val ravi = Party(name = "Ravi", phone = "old").also { Db.saveParty(it) }
        val fromA = Db.changesSince(0)

        // Phone B (correct clock) joins, then corrects the number five minutes LATER in real time.
        phone(b, offset = 0)
        Db.applyChanges(fromA, force = true); Db.dropEmptyLocalStores()
        val bSince = Db.clock()
        later(5 * 60_000)
        Db.saveParty(Db.party(ravi.id)!!.copy(phone = "corrected"))
        val fromB = Db.changesSince(bSince)

        // Back on A: the later correction must win although A's clock says B's edit happened "55 minutes ago".
        later()
        phone(a, offset = hour)
        Db.applyChanges(fromB)
        assertEquals("the later edit wins whatever the clocks say", "corrected", Db.party(ravi.id)!!.phone)

        // And A's old copy arriving again on B must not undo it.
        later()
        phone(b, offset = 0)
        Db.applyChanges(fromA)
        assertEquals("corrected", Db.party(ravi.id)!!.phone)
    }

    @Test fun joiningAMainPhoneThatHasNoItemsYetKeepsAStore() {
        phone(a, offset = 0)
        Party(name = "Only a customer so far").also { Db.saveParty(it) }
        val mainStore = Db.storeId
        val fromA = Db.changesSince(0)
        phone(b, offset = 0)
        Db.applyChanges(fromA, force = true); Db.dropEmptyLocalStores()
        assertEquals("this phone's blank store is replaced by the main phone's", listOf(mainStore), Db.stores.map { it.id })
        assertEquals(mainStore, Db.storeId)
    }

    @Test fun theClockCarriesOnAfterARestart() {
        phone(a, offset = hour)
        val ravi = Party(name = "Ravi", phone = "old").also { Db.saveParty(it) }
        val fromA = Db.changesSince(0)
        val stampFromA = fromA.getJSONArray("puts").let { p -> (0 until p.length()).maxOf { p.getJSONObject(it).getLong("at") } }

        phone(b, offset = 0)
        Db.applyChanges(fromA, force = true)
        phone(b, offset = 0)                                    // B is restarted before it edits anything
        later()
        Db.saveParty(Db.party(ravi.id)!!.copy(phone = "after restart"))
        val out = Db.changesSince(1).getJSONArray("puts")
        val mine = (0 until out.length()).map { out.getJSONObject(it) }.first { it.getJSONObject("v").optString("phone") == "after restart" }
        assertTrue("an edit made after a restart is still newer than what was received before it", mine.getLong("at") > stampFromA)
    }

    @Test fun aSlowClockDoesNotMakeEditsLose() {
        // The other way round: B's clock is a day behind. Its later edit must still win.
        phone(a, offset = 0)
        val item = Item(storeId = Db.storeId, name = "Rice", salePrice = 50.0).also { Db.saveItem(it) }
        val fromA = Db.changesSince(0)
        phone(b, offset = -24 * hour)
        Db.applyChanges(fromA, force = true); Db.dropEmptyLocalStores()
        val since = Db.clock()
        later()
        Db.saveItem(Db.item(item.id)!!.copy(salePrice = 55.0))
        val fromB = Db.changesSince(since)
        later()
        phone(a, offset = 0)
        Db.applyChanges(fromB)
        assertEquals(55.0, Db.item(item.id)!!.salePrice, 1e-9)
    }

    private fun put(p: Party, at: Long) = JSONObject().put("now", at).put("dels", JSONArray())
        .put("puts", JSONArray().put(JSONObject().put("t", "parties").put("at", at).put("v", p.toJson())))

    private fun del(id: String, at: Long) = JSONObject().put("now", at).put("puts", JSONArray())
        .put("dels", JSONArray().put(JSONObject().put("t", "parties").put("id", id).put("at", at)))

    @Test fun editsWithTheSameStampEndUpTheSameOnBothPhones() {
        val stamp = real + 5_000
        val one = Party(id = "p1", name = "Ravi", phone = "111", createdAt = 1)
        val two = one.copy(phone = "222")
        // Phone A holds "111", phone B holds "222", both stamped at exactly the same millisecond.
        phone(a, offset = 0); Db.applyChanges(put(one, stamp))
        phone(b, offset = 0); Db.applyChanges(put(two, stamp))
        // They swap.
        Db.applyChanges(put(one, stamp)); val onB = Db.party("p1")!!.phone
        phone(a, offset = 0); Db.applyChanges(put(two, stamp)); val onA = Db.party("p1")!!.phone
        assertEquals("both phones keep the same copy", onA, onB)
        // Receiving an identical copy again is not a change.
        assertEquals(0, Db.applyChanges(put(Db.party("p1")!!, stamp)))
    }

    @Test fun aDeleteAndAnEditWithTheSameStampEndUpTheSameOnBothPhones() {
        val stamp = real + 5_000
        val p = Party(id = "p1", name = "Ravi", createdAt = 1)
        phone(a, offset = 0); Db.applyChanges(put(p, stamp)); Db.applyChanges(del("p1", stamp))      // A: edit, then the delete arrives
        val onA = Db.party("p1")
        phone(b, offset = 0); Db.applyChanges(del("p1", stamp)); Db.applyChanges(put(p, stamp))      // B: delete, then the edit arrives
        val onB = Db.party("p1")
        assertNull("the delete wins on the phone that had the record", onA)
        assertNull("…and on the phone that got the delete first", onB)
    }

    private fun changes(puts: List<Pair<Party, Long>>, dels: List<Pair<String, Long>> = emptyList()) = JSONObject().put("now", real)
        .put("puts", JSONArray().apply { puts.forEach { (p, at) -> put(JSONObject().put("t", "parties").put("at", at).put("v", p.toJson())) } })
        .put("dels", JSONArray().apply { dels.forEach { (id, at) -> put(JSONObject().put("t", "parties").put("id", id).put("at", at)) } })

    @Test fun aBatchOfAddsEditsAndDeletesMergesExactly() {
        phone(a, offset = 0)
        val t0 = real + 1_000
        Db.applyChanges(changes((1..50).map { Party(id = "p$it", name = "Party $it", createdAt = 1) to t0 }))
        assertEquals(50, Db.parties.size)
        // One batch: edit the odd ones, delete every 5th, add ten new ones, re-add one that the same batch deletes,
        // and an out-of-date edit that must be ignored.
        val edits = (1..50 step 2).map { Party(id = "p$it", name = "Edited $it", createdAt = 1) to t0 + 10 }
        val adds = (51..60).map { Party(id = "p$it", name = "New $it", createdAt = 1) to t0 + 10 }
        val stale = listOf(Party(id = "p2", name = "Stale", createdAt = 1) to t0 - 500)
        val dels = (5..50 step 5).map { "p$it" to t0 + 20 } + ("p51" to t0 + 20)
        val changed = Db.applyChanges(changes(edits + adds + stale, dels))
        assertEquals(25 + 10 + 11, changed)

        val want = HashMap<String, String>()
        (1..50).forEach { want["p$it"] = if (it % 2 == 1) "Edited $it" else "Party $it" }
        (51..60).forEach { want["p$it"] = "New $it" }
        (5..50 step 5).forEach { want.remove("p$it") }; want.remove("p51")
        assertEquals(want, Db.parties.associate { it.id to it.name })
        assertEquals("no record twice", Db.parties.size, Db.parties.map { it.id }.toSet().size)
        // After a restart the same data is there (the journal recorded the batch).
        phone(a, offset = 0)
        assertEquals(want, Db.parties.associate { it.id to it.name })
    }

    @Test fun aLargeFirstSyncIsQuick() {
        phone(a, offset = 0)
        val n = 30_000
        val all = changes((1..n).map { Party(id = "p$it", name = "Party $it", createdAt = 1) to real + 1 })
        Db.applyChanges(all, force = true)
        val t0 = System.nanoTime()
        // The same 30,000 arrive again with newer stamps (every one is found and replaced), then are all deleted.
        Db.applyChanges(changes((1..n).map { Party(id = "p$it", name = "Again $it", createdAt = 1) to real + 5 }))
        Db.applyChanges(changes(emptyList(), (1..n).map { "p$it" to real + 9 }))
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue(Db.parties.isEmpty())
        // Walking the list per record was 30,000 x 30,000 steps twice over; by position it is well under this.
        assertTrue("merging and deleting $n records took $ms ms", ms < 8_000)
    }
}
