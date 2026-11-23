package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.data.sync.HybridClock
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
    private val real = 1_800_000_000_000L // "now" on a correct clock
    private val hour = 3_600_000L
    private lateinit var a: File
    private lateinit var b: File
    private var tick = 0L // real time passing between steps

    @Before fun setUp() {
        testShop.session.user = null
        a = Files.createTempDirectory("phoneA").toFile()
        b = Files.createTempDirectory("phoneB").toFile()
        tick = 0
    }

    @After fun tearDown() {
        testShop.hybridClock = HybridClock { System.currentTimeMillis() }
    }

    /** Switch to a phone (as if it had just been restarted); its clock is [offset] away from the real time. */
    private fun phone(dir: File, offset: Long) {
        testShop.flush()
        testShop.hybridClock = HybridClock { real + tick + offset }
        testShop.reopen(dir)
    }

    private fun later(ms: Long = 60_000) {
        tick += ms
    }

    @Test fun aPhoneWithAFastClockCannotOverwriteALaterEdit() {
        // Phone A's clock runs one hour fast. It has the shop's data and edits the customer's phone number.
        phone(a, offset = hour)
        val ravi = Party(name = "Ravi", phone = "old").also { testShop.saveParty(it) }
        val fromA = testShop.changesSince(0)

        // Phone B (correct clock) joins, then corrects the number five minutes LATER in real time.
        phone(b, offset = 0)
        testShop.applyChanges(fromA, force = true)
        testShop.dropEmptyLocalStores()
        val bSince = testShop.clock()
        later(5 * 60_000)
        testShop.saveParty(testShop.party(ravi.id)!!.copy(phone = "corrected"))
        val fromB = testShop.changesSince(bSince)

        // Back on A: the later correction must win although A's clock says B's edit happened "55 minutes ago".
        later()
        phone(a, offset = hour)
        testShop.applyChanges(fromB)
        assertEquals("the later edit wins whatever the clocks say", "corrected", testShop.party(ravi.id)!!.phone)

        // And A's old copy arriving again on B must not undo it.
        later()
        phone(b, offset = 0)
        testShop.applyChanges(fromA)
        assertEquals("corrected", testShop.party(ravi.id)!!.phone)
    }

    @Test fun joiningAMainPhoneThatHasNoItemsYetKeepsAStore() {
        phone(a, offset = 0)
        Party(name = "Only a customer so far").also { testShop.saveParty(it) }
        val mainStore = testShop.storeId
        val fromA = testShop.changesSince(0)
        phone(b, offset = 0)
        testShop.applyChanges(fromA, force = true)
        testShop.dropEmptyLocalStores()
        assertEquals(
            "this phone's blank store is replaced by the main phone's",
            listOf(mainStore),
            testShop.stores.map {
                it.id
            },
        )
        assertEquals(mainStore, testShop.storeId)
    }

    @Test fun theClockCarriesOnAfterARestart() {
        phone(a, offset = hour)
        val ravi = Party(name = "Ravi", phone = "old").also { testShop.saveParty(it) }
        val fromA = testShop.changesSince(0)
        val stampFromA = fromA.getJSONArray("puts").let { p ->
            (0 until p.length()).maxOf { p.getJSONObject(it).getLong("at") }
        }

        phone(b, offset = 0)
        testShop.applyChanges(fromA, force = true)
        phone(b, offset = 0) // B is restarted before it edits anything
        later()
        testShop.saveParty(testShop.party(ravi.id)!!.copy(phone = "after restart"))
        val out = testShop.changesSince(1).getJSONArray("puts")
        val mine = (0 until out.length()).map { out.getJSONObject(it) }.first {
            it.getJSONObject("v").optString("phone") ==
                "after restart"
        }
        assertTrue(
            "an edit made after a restart is still newer than what was received before it",
            mine.getLong("at") > stampFromA,
        )
    }

    @Test fun aSlowClockDoesNotMakeEditsLose() {
        // The other way round: B's clock is a day behind. Its later edit must still win.
        phone(a, offset = 0)
        val item = Item(storeId = testShop.storeId, name = "Rice", salePrice = 50.0).also { testShop.saveItem(it) }
        val fromA = testShop.changesSince(0)
        phone(b, offset = -24 * hour)
        testShop.applyChanges(fromA, force = true)
        testShop.dropEmptyLocalStores()
        val since = testShop.clock()
        later()
        testShop.saveItem(testShop.item(item.id)!!.copy(salePrice = 55.0))
        val fromB = testShop.changesSince(since)
        later()
        phone(a, offset = 0)
        testShop.applyChanges(fromB)
        assertEquals(55.0, testShop.item(item.id)!!.salePrice, 1e-9)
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
        phone(a, offset = 0)
        testShop.applyChanges(put(one, stamp))
        phone(b, offset = 0)
        testShop.applyChanges(put(two, stamp))
        // They swap.
        testShop.applyChanges(put(one, stamp))
        val onB = testShop.party("p1")!!.phone
        phone(a, offset = 0)
        testShop.applyChanges(put(two, stamp))
        val onA = testShop.party("p1")!!.phone
        assertEquals("both phones keep the same copy", onA, onB)
        // Receiving an identical copy again is not a change.
        assertEquals(0, testShop.applyChanges(put(testShop.party("p1")!!, stamp)))
    }

    @Test fun aDeleteAndAnEditWithTheSameStampEndUpTheSameOnBothPhones() {
        val stamp = real + 5_000
        val p = Party(id = "p1", name = "Ravi", createdAt = 1)
        phone(a, offset = 0)
        testShop.applyChanges(put(p, stamp))
        testShop.applyChanges(del("p1", stamp)) // A: edit, then the delete arrives
        val onA = testShop.party("p1")
        phone(b, offset = 0)
        testShop.applyChanges(del("p1", stamp))
        testShop.applyChanges(put(p, stamp)) // B: delete, then the edit arrives
        val onB = testShop.party("p1")
        assertNull("the delete wins on the phone that had the record", onA)
        assertNull("…and on the phone that got the delete first", onB)
    }

    private fun changes(puts: List<Pair<Party, Long>>, dels: List<Pair<String, Long>> = emptyList()) =
        JSONObject().put("now", real)
            .put(
                "puts",
                JSONArray().apply {
                    puts.forEach { (p, at) -> put(JSONObject().put("t", "parties").put("at", at).put("v", p.toJson())) }
                },
            )
            .put(
                "dels",
                JSONArray().apply {
                    dels.forEach { (id, at) -> put(JSONObject().put("t", "parties").put("id", id).put("at", at)) }
                },
            )

    @Test fun aBatchOfAddsEditsAndDeletesMergesExactly() {
        phone(a, offset = 0)
        val t0 = real + 1_000
        testShop.applyChanges(changes((1..50).map { Party(id = "p$it", name = "Party $it", createdAt = 1) to t0 }))
        assertEquals(50, testShop.parties.size)
        // One batch: edit the odd ones, delete every 5th, add ten new ones, re-add one that the same batch deletes,
        // and an out-of-date edit that must be ignored.
        val edits = (1..50 step 2).map { Party(id = "p$it", name = "Edited $it", createdAt = 1) to t0 + 10 }
        val adds = (51..60).map { Party(id = "p$it", name = "New $it", createdAt = 1) to t0 + 10 }
        val stale = listOf(Party(id = "p2", name = "Stale", createdAt = 1) to t0 - 500)
        val dels = (5..50 step 5).map { "p$it" to t0 + 20 } + ("p51" to t0 + 20)
        val changed = testShop.applyChanges(changes(edits + adds + stale, dels))
        assertEquals(25 + 10 + 11, changed)

        val want = HashMap<String, String>()
        (1..50).forEach { want["p$it"] = if (it % 2 == 1) "Edited $it" else "Party $it" }
        (51..60).forEach { want["p$it"] = "New $it" }
        (5..50 step 5).forEach { want.remove("p$it") }
        want.remove("p51")
        assertEquals(want, testShop.parties.associate { it.id to it.name })
        assertEquals("no record twice", testShop.parties.size, testShop.parties.map { it.id }.toSet().size)
        // After a restart the same data is there (the journal recorded the batch).
        phone(a, offset = 0)
        assertEquals(want, testShop.parties.associate { it.id to it.name })
    }

    /**
     * One large merge: [n] records arrive, the same [n] arrive again with newer stamps (each one is found and
     * replaced), then all [n] are deleted. Returns how long the replace and the delete took, in nanoseconds.
     */
    private fun mergeCycle(n: Int, run: Int): Long {
        val base = real + run * 1_000L
        val ids = (1..n).map { "r$run-$it" }
        testShop.applyChanges(changes(ids.map { Party(id = it, name = it, createdAt = 1) to base + 1 }), force = true)
        val t0 = System.nanoTime()
        testShop.applyChanges(changes(ids.map { Party(id = it, name = "Again $it", createdAt = 1) to base + 5 }))
        testShop.applyChanges(changes(emptyList(), ids.map { it to base + 9 }))
        val ns = System.nanoTime() - t0
        assertTrue("run $run left records behind", testShop.parties.none { it.id.startsWith("r$run-") })
        return ns
    }

    @Test fun aLargeFirstSyncIsQuick() {
        phone(a, offset = 0)
        // Warm-up, so the timings below measure the merge rather than the JVM starting to compile it.
        mergeCycle(1_500, run = 0)
        // A fixed time limit failed on slower machines. What matters is that the merge grows in proportion to the
        // number of records (20x the records, about 20x the time); walking a list per record grows with the square,
        // which would be about 400x. Best of three for each size, to keep one slow moment from deciding the result.
        val small = (1..3).minOf { mergeCycle(1_500, run = it) }
        val large = (4..6).minOf { mergeCycle(30_000, run = it) }
        val ratio = "%.1f".format(java.util.Locale.US, large.toDouble() / small)
        println(
            "merge timing: 1,500 records ${small / 1_000_000} ms, 30,000 records ${large / 1_000_000} ms, ratio $ratio",
        )
        assertTrue(
            "30,000 records took ${large / 1_000_000} ms, 1,500 took ${small / 1_000_000} ms: " +
                "more than 30x, so the merge is not linear",
            large < 30 * small,
        )
    }

    // ---------- stamps from the far future (T2) ----------

    /** The stamp the next local edit gets, without changing anything. */
    private fun nextStamp(): Long {
        testShop.saveCategory(Category(name = "probe ${tick++}"))
        val o = testShop.changesSince(1).getJSONArray("puts")
        return (0 until o.length()).maxOf { o.getJSONObject(it).getLong("at") }
    }

    @Test fun stampsFarAheadAreIgnoredAndDoNotMoveTheClock() {
        phone(a, offset = 0)
        val ravi = Party(id = "p1", name = "Ravi", phone = "old", createdAt = 1).also { testShop.saveParty(it) }
        val oneYear = 365L * 24 * hour
        val before = nextStamp()

        // A phone set a year ahead, and a damaged or hostile one at the very top of the range.
        val justPastLimit = real + HybridClock.MAX_AHEAD_MS + 60_000
        val tooFarAhead = listOf(real + oneYear, Long.MAX_VALUE, Long.MAX_VALUE - 1, justPastLimit)
        for (at in tooFarAhead) {
            assertEquals(0, testShop.applyChanges(put(ravi.copy(phone = "from the future"), at)))
            assertEquals("the record is counted as skipped", 1, testShop.skippedFuture)
            assertEquals("old", testShop.party("p1")!!.phone)
            assertEquals(0, testShop.applyChanges(del("p1", at)))
            assertNotNull("a delete from the future is ignored too", testShop.party("p1"))
        }
        val after = nextStamp()
        assertTrue("the local clock was not dragged forward: $before -> $after", after - before < hour)

        // A normal later edit from the other phone still wins, and the count resets.
        later()
        assertEquals(1, testShop.applyChanges(put(ravi.copy(phone = "new"), real + tick)))
        assertEquals(0, testShop.skippedFuture)
        assertEquals("new", testShop.party("p1")!!.phone)
        // Something a little ahead (clocks a few hours apart) is still accepted.
        assertEquals(1, testShop.applyChanges(put(ravi.copy(phone = "ahead"), real + tick + 3 * hour)))
        assertEquals("ahead", testShop.party("p1")!!.phone)
    }

    @Test fun aFarFutureStampAlreadyOnDiskIsRepairedOnLoad() {
        // An older version accepted a stamp near Long.MAX_VALUE and saved it: the record could never be edited.
        phone(a, offset = 0)
        Party(id = "p1", name = "Ravi", phone = "stuck", createdAt = 1).also { testShop.saveParty(it) }
        testShop.flush()
        File(a, "stockbook.log").appendText(
            JSONObject().put("op", "put").put("t", "parties").put("at", Long.MAX_VALUE - 5)
                .put(
                    "seq",
                    Long.MAX_VALUE - 5,
                ).put("v", Party(id = "p1", name = "Ravi", phone = "stuck", createdAt = 1).toJson()).toString() +
                "\n",
        )
        phone(a, offset = 0)
        assertEquals("stuck", testShop.party("p1")!!.phone)
        assertTrue("the clock was not dragged forward", nextStamp() < real + tick + hour)
        // Edits work again, here and from another phone.
        later()
        testShop.saveParty(testShop.party("p1")!!.copy(phone = "edited here"))
        assertEquals("edited here", testShop.party("p1")!!.phone)
        later()
        assertEquals(
            1,
            testShop.applyChanges(
                put(
                    testShop.party("p1")!!.copy(phone = "edited there"),
                    real + tick + 10 * 60_000,
                ),
            ),
        )
        assertEquals("edited there", testShop.party("p1")!!.phone)
    }
}
