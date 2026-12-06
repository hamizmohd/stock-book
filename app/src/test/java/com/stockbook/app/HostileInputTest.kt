package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.util.PartyImport
import com.stockbook.app.util.StatementReader
import com.stockbook.app.util.Sync
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.security.GeneralSecurityException
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * E4, the rest of [ReaderFuzzTest]: the encrypted sync messages, the Excel readers inside the imports, and a live shop
 * fed broken change sets. Every case must be refused cleanly (an ordinary error the app shows, never a crash or an
 * out-of-memory) and leave the shop exactly as it was. Reproducible: each test has its own fixed seed.
 */
class HostileInputTest {
    // ---------- encrypted sync messages ----------

    private val clientKeys = Sync.newKeyPair()
    private val serverKeys = Sync.newKeyPair()

    private fun channel(input: ByteArray, client: Boolean, out: ByteArrayOutputStream = ByteArrayOutputStream()) =
        Sync.Channel(
            DataInputStream(ByteArrayInputStream(input)),
            DataOutputStream(out),
            if (client) clientKeys else serverKeys,
            (if (client) serverKeys else clientKeys).public.encoded,
            client,
        )

    /** Two messages as the client phone sends them, each one with its 4-byte size in front. */
    private fun sent(vararg texts: String): List<ByteArray> {
        val wire = ByteArrayOutputStream()
        val c = channel(ByteArray(0), client = true, out = wire)
        val cuts = texts.map {
            c.write(it)
            wire.size()
        }
        val all = wire.toByteArray()
        return cuts.mapIndexed { i, end -> all.copyOfRange(if (i == 0) 0 else cuts[i - 1], end) }
    }

    private fun refusedCleanly(failure: Throwable?) =
        failure is GeneralSecurityException || failure is IllegalArgumentException || failure is IOException

    @Test fun tamperedReplayedOrReflectedSyncMessagesAreRefused() {
        val random = Random(0xE4_51)
        val (first, second) = sent("""{"puts":[{"t":"items","v":{"id":"a","name":"Rice"}}]}""", """{"dels":[]}""")
        assertEquals("an untouched message reads", '{', channel(first, client = false).read().first())
        repeat(20_000) { i ->
            val (input, reads) = when (i % 6) {
                0 -> flipped(first, random, 1 + random.nextInt(3)) to 1

                1 -> first.copyOf(random.nextInt(first.size)) to 1

                2 -> (ByteArray(4).also(random::nextBytes) + first.copyOfRange(4, first.size)) to 1

                3 -> second to 1

                // out of order: message 1 where 0 is due
                4 -> (first + first) to 2

                // the same message twice
                else -> ByteArray(random.nextInt(200)).also(random::nextBytes) to 1
            }
            val failure = runCatching { channel(input, client = false).let { s -> repeat(reads) { s.read() } } }
                .exceptionOrNull()
            assertTrue("case $i (${i % 6}): ${failure ?: "accepted"}", refusedCleanly(failure))
        }
        // Sent back to the phone that wrote it: the other direction has its own key.
        assertTrue(refusedCleanly(runCatching { channel(first, client = true).read() }.exceptionOrNull()))
    }

    @Test fun aMessageThatUnpacksTooLargeIsRefused() {
        val (big) = sent("x".repeat(200_000))
        val failure = runCatching { channel(big, client = false).read(maxText = Sync.HANDSHAKE_TEXT) }
        assertTrue(failure.exceptionOrNull() is IllegalArgumentException)
        assertEquals(200_000, channel(big, client = false).read().length)
    }

    @Test fun aKeyThatIsNotOnTheAppsCurveIsRefused() {
        val random = Random(0xE4_52)
        repeat(2_000) { i ->
            val key = serverKeys.public.encoded.copyOf()
            if (i % 2 == 0) key[random.nextInt(key.size)] = random.nextInt(256).toByte()
            val bad = if (i % 2 == 0) key else key.copyOf(random.nextInt(key.size))
            val failure = runCatching {
                Sync.Channel(
                    DataInputStream(ByteArrayInputStream(ByteArray(0))),
                    DataOutputStream(ByteArrayOutputStream()),
                    clientKeys,
                    bad,
                    true,
                )
            }.exceptionOrNull()
            // A changed byte can still be a valid point on the curve; then it is simply another phone's key and the
            // pairing-code proof fails later. What must never happen is a crash of another kind.
            assertTrue("case $i: $failure", failure == null || refusedCleanly(failure))
        }
    }

    // ---------- Excel files inside the imports ----------

    private fun resource(name: String) = javaClass.classLoader!!.getResourceAsStream(name)!!.readBytes()

    @Test fun damagedExcelFilesAreRefusedOrReadWithoutHarm() {
        val random = Random(0xE4_53)
        val files = listOf(
            "statements/hdfc.xlsx",
            "party-import-500.xlsx",
            "statements/sbi_small.xls",
            "statements/web.xls",
            "statements/tabs.xls",
        ).map(::resource)
        val existing = Party(name = "Existing", phone = "9876543210")
        val before = existing.toJson().toString()
        repeat(10_000) { i ->
            val src = files[i % files.size]
            val bad = when (i / files.size % 4) {
                0 -> flipped(src, random, 1 + random.nextInt(8))

                1 -> src.copyOf(random.nextInt(src.size))

                2 -> src.copyOf().also { b ->
                    val at = random.nextInt(b.size)
                    repeat(minOf(1 + random.nextInt(64), b.size - at)) { b[at + it] = random.nextInt(256).toByte() }
                }

                else -> {
                    val cut = random.nextInt(src.size)
                    src.copyOfRange(0, cut) + src.copyOfRange(random.nextInt(src.size), src.size)
                }
            }
            // The imports never throw: a damaged file is a message on the screen.
            PartyImport.read(bad, listOf(existing))
            StatementReader.read(bad)
            // The readers underneath may throw, but only an ordinary refusal, never a crash or running out of memory.
            val failure = runCatching {
                val zip = bad.size >= 2 && bad[0] == 'P'.code.toByte()
                if (zip) StatementReader.Xlsx.read(bad) else StatementReader.Xls.read(bad)
            }.exceptionOrNull()
            assertTrue("case $i: $failure", failure == null || failure is Exception)
        }
        assertEquals(before, existing.toJson().toString())
    }

    @Test fun excelBombsAreRefusedBeforeTheyFillMemory() {
        fun zip(vararg parts: Pair<String, (ZipOutputStream) -> Unit>) = ByteArrayOutputStream().also { b ->
            ZipOutputStream(b).use { z ->
                parts.forEach { (name, write) ->
                    z.putNextEntry(ZipEntry(name))
                    write(z)
                    z.closeEntry()
                }
            }
        }.toByteArray()
        val zeros = ByteArray(1 shl 20)
        // A few hundred kilobytes that unpack to 64 MB.
        val bomb = zip("xl/worksheets/sheet1.xml" to { z -> repeat(64) { z.write(zeros) } })
        assertTrue(bomb.size < 1_000_000)
        assertTrue(runCatching { StatementReader.Xlsx.read(bomb) }.exceptionOrNull() is IllegalArgumentException)
        val many = zip(*Array(1_000) { "x/$it.xml" to { z: ZipOutputStream -> z.write(1) } })
        assertTrue(runCatching { StatementReader.Xlsx.read(many) }.exceptionOrNull() is IllegalArgumentException)
        assertFalse(PartyImport.read(bomb, emptyList()).ready)
    }

    @Test fun anXlsWhoseSectorsGoRoundInACircleIsRefusedAtOnce() {
        val xls = resource("statements/sbi_small.xls")
        val h = java.nio.ByteBuffer.wrap(xls).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val secSize = 1 shl h.getShort(0x1E).toInt()
        val dirStart = h.getInt(0x30)
        val firstFat = (h.getInt(0x4C) + 1) * secSize
        // The directory's sector says the next one is itself.
        h.putInt(firstFat + dirStart * 4, dirStart)
        val started = System.nanoTime()
        val failure = runCatching { StatementReader.Xls.read(xls) }.exceptionOrNull()
        assertTrue("$failure", failure is IllegalArgumentException)
        assertTrue("took ${(System.nanoTime() - started) / 1_000_000} ms", System.nanoTime() - started < 2_000_000_000L)
        // An impossible sector size is refused before anything is made of it.
        h.putShort(0x1E, 30)
        assertTrue(runCatching { StatementReader.Xls.read(xls) }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun cellsFarOffThePageAreLeftOut() {
        val sheet = """<worksheet><sheetData><row r="1"><c r="A1" t="inlineStr"><is><t>Name</t></is></c>""" +
            """<c r="ZZZZZZZ1" t="inlineStr"><is><t>far</t></is></c><c r="XFD1"><v>1</v></c>""" +
            """<c r="B1" t="inlineStr"><is><t>Phone</t></is></c></row></sheetData></worksheet>"""
        val bytes = ByteArrayOutputStream().also { b ->
            ZipOutputStream(b).use { z ->
                z.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
                z.write(sheet.toByteArray())
                z.closeEntry()
            }
        }.toByteArray()
        assertEquals(listOf(listOf("Name", "Phone")), StatementReader.Xlsx.read(bytes))
    }

    // ---------- a live shop fed broken change sets ----------

    /** Another phone's shop with a little of everything, as a change set. */
    private fun theirChanges(): JSONObject {
        val other = ShopData()
        other.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        val items = (1..6).map { Item(storeId = other.storeId, name = "Item $it", salePrice = 10.0 * it) }
        items.forEach { other.saveItem(it) }
        val party = Party(name = "Ravi", openingBalance = Paise.of(500.0)).also { other.saveParty(it) }
        repeat(8) { n ->
            val i = items[n % items.size]
            other.saveEntry(
                Entry(
                    type = EntryType.SALE,
                    storeId = other.storeId,
                    partyId = party.id.takeIf { n % 2 == 0 },
                    lines = listOf(EntryLine(i.id, i.name, 1.0 + n, i.salePrice, 5.0, "PCS")),
                ),
            )
        }
        return other.changesSince(0)
    }

    /** Copies [set] with every change broken so that it must be refused (whole, or each change on its own). */
    private fun broken(set: JSONObject, random: Random): JSONObject {
        val s = JSONObject(set.toString())
        val puts = s.getJSONArray("puts")
        val far = System.currentTimeMillis() + 3L * 24 * 3_600_000 + random.nextInt(Int.MAX_VALUE)
        when (random.nextInt(7)) {
            // One change that isn't an object at all: the whole set is refused.
            0 -> {
                val junk = listOf("x", 7, JSONArray(), JSONObject.NULL)[random.nextInt(4)]
                puts.put(random.nextInt(puts.length() + 1), junk)
            }

            1 -> s.put("puts", listOf("puts", 42, JSONObject(), true)[random.nextInt(4)])

            else -> for (k in 0 until puts.length()) {
                val c = puts.getJSONObject(k)
                when (random.nextInt(5)) {
                    0 -> c.put("v", listOf("x", 7, JSONArray(), JSONObject.NULL)[random.nextInt(4)])
                    1 -> c.put("t", "t" + random.nextInt(1_000))
                    2 -> c.remove("t")
                    3 -> c.put("at", far)
                    else -> c.getJSONObject("v").remove("id")
                }
            }
        }
        // Deletes of this phone's own records, stamped before its own edits: they don't apply.
        s.put("dels", JSONArray().put(JSONObject().put("t", "items").put("id", "mine").put("at", 1)))
        return s
    }

    @Test fun brokenChangeSetsNeverChangeALiveShop() {
        val random = Random(0xE4_54)
        val set = theirChanges()
        // A phone with its data file, so its own records carry the time they were last edited.
        val shop = ShopData().apply { reopen(com.stockbook.app.data.storage.MemoryShopStorage()) }
        shop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        shop.saveItem(Item(id = "mine", storeId = shop.storeId, name = "My own rice", salePrice = 52.0))
        shop.saveParty(Party(name = "Sunita"))
        val before = shop.toJson().toString()
        repeat(10_000) { i ->
            val failure = runCatching { shop.applyChanges(broken(set, random), false) }.exceptionOrNull()
            assertTrue("case $i: $failure", failure == null || failure is org.json.JSONException)
            assertEquals("case $i changed the shop", before, shop.toJson().toString())
        }
        // The same set unbroken is taken in full, so the trial wasn't refusing everything.
        assertTrue(shop.applyChanges(set, false) >= 15)
        assertEquals(7, shop.items.size)
    }

    /** [src] with [flips] different bits turned over (never the same bit twice, which would put it back). */
    private fun flipped(src: ByteArray, random: Random, flips: Int) = src.copyOf().also { b ->
        val bits = HashSet<Int>()
        while (bits.size < flips) bits += random.nextInt(b.size * 8)
        bits.forEach { b[it / 8] = (b[it / 8].toInt() xor (1 shl (it % 8))).toByte() }
    }
}
