package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.data.sync.ChangeSource
import com.stockbook.app.data.sync.IncomingCopy
import com.stockbook.app.data.sync.StaffLinkClient
import com.stockbook.app.data.sync.StaffLinkHost
import com.stockbook.app.data.sync.StaffLinkServer
import com.stockbook.app.data.sync.SyncTable
import com.stockbook.app.util.Sync
import com.stockbook.app.util.SyncService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Executors

/**
 * Four years of a busy shop (as [BigShopTest]: 144,000 bills, 2,000 items, 1,000 parties, 5,000 activity rows) going
 * between phones over the real encrypted connection, inside the heap a phone gives an app (384 MB, the
 * `testDebugBigShopTests` task). Each phone has its own memory, so only one phone here is a real shop ([testShop]);
 * the phone at the other end runs the same sync code but makes the shop's records as it sends them, or only counts
 * what it gets ([FourYears], [CountingPhone]).
 *
 * The real phone: gets the whole shop on a new phone's first sync, and as a new staff phone; then, holding the four
 * years itself, serves a new phone's first sync and a new staff phone. Before changes went in pieces each of these
 * built the whole shop as one JSON message, several times over, and could not fit (nor pass the 160 MB message limit).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BigSyncTest {
    private val shop = FourYears()
    private val main = Executors.newSingleThreadExecutor { Thread(it, "main") }.asCoroutineDispatcher()
    private val ports = freePorts(2)
    private val port = ports[0]
    private val report = StringBuilder()

    @Before fun mainThread() = Dispatchers.setMain(main)

    @After fun done() {
        Dispatchers.resetMain()
        main.close()
    }

    private fun step(name: String, f: () -> Unit) {
        val t0 = System.nanoTime()
        f()
        System.gc()
        val used = Runtime.getRuntime().let { (it.totalMemory() - it.freeMemory()) / 1_048_576 }
        report.append("%-40s %6.1f s   %4d MB in use%n".format(name, (System.nanoTime() - t0) / 1e9, used))
    }

    /** An empty shop on disk, as a phone just installed. */
    private fun newPhone() {
        testShop.session.lock()
        testShop.deviceKey = null
        testShop.reopen(Files.createTempDirectory("big-sync").toFile())
    }

    private fun startServing(sync: SyncService) {
        val until = System.currentTimeMillis() + 10_000
        while (!sync.serverRunning && System.currentTimeMillis() < until) {
            sync.startServer() // the port may still be closing after the last test
            Thread.sleep(100)
        }
        assertTrue("sync server started", sync.serverRunning)
    }

    @Test fun fourYearsOfABusyShopGoBetweenPhonesInAPhonesMemory() {
        // 1. This phone joins as a staff phone (sales) of an owner phone with four years.
        newPhone()
        val owner = FourYearsOwner(shop)
        val ownerServer = StaffLinkServer(owner, { true }, { 0L }, port).also { runBlocking { it.start() } }
        step("staff phone gets its copy") {
            val invite = ownerServer.approve(owner.ravi.id, "Counter phone")
            runBlocking { StaffLinkClient(testShop).join("127.0.0.1", invite.text, port) }
        }
        ownerServer.stop()
        assertEquals(shop.bills, testShop.entries.size)
        assertEquals(2_000, testShop.items.size)
        assertTrue("a sales phone never sees purchase prices", testShop.items.all { it.purchasePrice == 0.0 })
        assertTrue("nor the activity log", testShop.audits.none { it.by == "Owner" })

        // 2. A new phone's first sync with a main phone that has four years.
        newPhone()
        val mainPhone = SyncService(FourYearsMain(shop))
        startServing(mainPhone)
        step("new phone's first sync") {
            runBlocking { SyncService(testShop).syncVia("127.0.0.1", Sync.PORT, FourYearsMain.CODE) }
        }
        mainPhone.stopServer()
        assertEquals(shop.bills, testShop.entries.size)
        assertEquals(shop.auditRows, testShop.audits.size)
        assertEquals(1_000, testShop.parties.size)
        assertEquals("the main phone's store replaced this phone's blank one", 1, testShop.stores.size)

        // 3. This phone, now holding the four years, is the main phone for a new phone.
        val code = Sync.newPairingCode()
        testShop.updateSettings { it.copy(syncCode = code) }
        val serving = SyncService(testShop)
        startServing(serving)
        val newOne = CountingPhone()
        step("serve a new phone's first sync") {
            runBlocking { SyncService(newOne).syncVia("127.0.0.1", Sync.PORT, code) }
        }
        serving.stopServer()
        assertEquals(shop.bills, newOne.got["entries"])
        assertEquals(shop.auditRows, newOne.got["audits"])

        // 4. And the owner phone for a new staff phone.
        val ravi = Staff(name = "Ravi", pin = "5790", role = Role.SALES)
        testShop.staffRepo.save(ravi)
        testShop.updateSettings { it.copy(pin = "1234", staffLink = null) }
        val staffServer = StaffLinkServer(testShop, { true }, { 0L }, ports[1]).also { runBlocking { it.start() } }
        val staffPhone = CountingPhone()
        step("serve a new staff phone") {
            val invite = staffServer.approve(ravi.id, "Counter phone")
            runBlocking { StaffLinkClient(staffPhone).join("127.0.0.1", invite.text, ports[1]) }
        }
        staffServer.stop()
        assertEquals(shop.bills, staffPhone.got["entries"])
        assertEquals("the activity log stays on the owner phone", null, staffPhone.got["audits"])

        val heap = Runtime.getRuntime().maxMemory() / 1_048_576
        val text = "Four years of a busy shop between phones, heap limit $heap MB:\n$report"
        File("build/big-sync.txt").writeText(text)
        println(text)
    }
}

/** Four years of a busy shop, made one record at a time as it is sent: nothing of it is kept in memory. */
private class FourYears {
    val bills = 144_000
    val auditRows = com.stockbook.app.data.repo.AuditRepository.MAX
    private val start = System.currentTimeMillis() - 4L * 365 * 86_400_000
    val store = Store(name = "Main Store")
    private val items = (1..2_000).map {
        Item(
            storeId = store.id, name = "Item $it", unit = "PCS", salePrice = 50.0, purchasePrice = 40.0,
            openingStock = 1e6,
        )
    }
    private val parties = (1..1_000).map { Party(name = "Party $it", phone = "98765${it.toString().padStart(5, '0')}") }

    /** Every record, as sync changes (`{"t","at","v"}`). */
    fun each(put: (JSONObject) -> Unit) {
        fun p(t: String, at: Long, v: JSONObject) = put(JSONObject().put("t", t).put("at", at).put("v", v))
        p("stores", start, store.toJson())
        items.forEach { p("items", start, it.toJson()) }
        parties.forEach { p("parties", start, it.toJson()) }
        for (k in 0 until bills) {
            val e = Entry(
                id = "bill-$k", type = EntryType.SALE, number = k + 1, storeId = store.id,
                partyId = parties[k % 1_000].id, date = start + k * 864_000L, createdBy = "Owner",
                lines = (0 until 4).map { j ->
                    items[(k * 7 + j) % 2_000].let { EntryLine(it.id, it.name, 2.0, 50.0, 5.0, it.unit) }
                },
                paid = Paise.of(420.0),
            )
            p("entries", start + k, e.toJson())
        }
        for (k in bills - auditRows until bills) {
            p(
                "audits", start + k,
                Audit(at = start + k, by = "Owner", action = "add", entryId = "bill-$k", summary = "S-${k + 1} added")
                    .toJson(),
            )
        }
    }

    fun changes(): ChangeSource = ChangeSource(System.currentTimeMillis(), ::each) {}
}

/** A phone at the other end that takes changes and only counts them, per table. */
private open class CountingPhone : StaffLinkHost {
    override var settings = Settings()
    val got = HashMap<String, Int>()

    override fun updateSettings(f: (Settings) -> Settings) {
        settings = f(settings)
    }

    override fun wallClock() = System.currentTimeMillis()

    override fun changesSince(since: Long) = noChanges()

    override fun noChanges(): JSONObject =
        JSONObject().put("now", wallClock()).put("puts", JSONArray()).put("dels", JSONArray())

    override fun applyChanges(o: JSONObject, force: Boolean): Int {
        val puts = o.optJSONArray("puts") ?: return 0
        for (i in 0 until puts.length()) got.merge(puts.getJSONObject(i).getString("t"), 1, Int::plus)
        return puts.length()
    }

    override fun isEmptyShop() = true

    override fun dropEmptyLocalStores() = Unit

    override val skippedFuture = 0
    override val staffMembers: List<Staff> = emptyList()

    override fun recordOf(table: String, id: String): Any? = null

    override fun localStamp(table: String, id: String) = -1L

    override fun observeStamp(at: Long) = Unit

    override fun restamp(table: String, id: String): JSONObject? = null

    override fun replaceAllWith(changes: JSONObject) = Unit

    /** A copy that keeps only each record's id. */
    override fun newCopy() = IncomingCopy(
        listOf(
            "stores", "categories", "items", "parties", "entries", "accounts", "staff", "bankLines", "priceLists",
            "audits",
        )
            .map {
                SyncTable(it, { emptyList() }, { id -> id as String }, { JSONObject() }) { v -> v.getString("id") }
            },
    )

    override fun replaceAllWith(copy: IncomingCopy) {
        copy.records.forEach { (t, records) -> if (records.isNotEmpty()) got[t] = records.size }
    }

    override fun saveNow() = Unit
}

/** A main phone with four years, made as it is sent. */
private class FourYearsMain(private val shop: FourYears) : CountingPhone() {
    override var settings = Settings(syncCode = CODE)

    override fun changesSource(since: Long) = shop.changes()

    companion object {
        const val CODE = "K7M2Q9XW4R"
    }
}

/** An owner phone with four years and a sales staff member, Ravi. */
private class FourYearsOwner(private val shop: FourYears) : CountingPhone() {
    val ravi = Staff(name = "Ravi", pin = "5790", role = Role.SALES)
    override var settings = Settings(pin = "1234", businessName = "Big Shop")
    override val staffMembers = listOf(ravi)

    override fun changesSource(since: Long) = shop.changes()
}
