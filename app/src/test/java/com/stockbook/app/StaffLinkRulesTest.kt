package com.stockbook.app

import com.stockbook.app.data.Account
import com.stockbook.app.data.AccountType
import com.stockbook.app.data.Audit
import com.stockbook.app.data.BankLine
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Item
import com.stockbook.app.data.LinkedDevice
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.PartyType
import com.stockbook.app.data.Role
import com.stockbook.app.data.Settings
import com.stockbook.app.data.Staff
import com.stockbook.app.data.StaffLink
import com.stockbook.app.data.Store
import com.stockbook.app.data.sync.StaffLinkRules
import com.stockbook.app.data.sync.StaffLinkServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The owner phone's checks on a linked staff phone (docs/STAFF_PHONES.md): what each role may send, what each role
 * gets back, and that PINs, codes and keys never leave the owner phone. Plain JUnit.
 */
class StaffLinkRulesTest {
    private val ravi = Staff(id = "st1", name = "Ravi", pin = "hash", role = Role.SALES)
    private val admin = Staff(id = "st2", name = "Asha", pin = "hash2", role = Role.ADMIN)
    private val line = EntryLine("i1", "Soap", 2.0, 40.0, 0.0, "PCS")

    private fun put(t: String, v: JSONObject, at: Long = 100) = JSONObject().put("t", t).put("at", at).put("v", v)

    private fun del(t: String, id: String, at: Long = 100) = JSONObject().put("t", t).put("id", id).put("at", at)

    private fun changes(vararg puts: JSONObject, dels: List<JSONObject> = emptyList()) =
        JSONObject().put("now", 500).put("puts", JSONArray(puts.toList())).put("dels", JSONArray(dels))

    private fun ids(o: JSONObject, key: String = "puts") = o.getJSONArray(key).let { a ->
        (0 until a.length()).map {
            a.getJSONObject(it).let { c -> c.optJSONObject("v")?.optString("id") ?: c.optString("id") }
        }
    }

    private fun sale(id: String, by: String, type: EntryType = EntryType.SALE) =
        Entry(id = id, type = type, storeId = "s1", lines = listOf(line), createdById = by, createdBy = "x")

    @Test fun salesStaffMayOnlySendWhatTheirRoleAllows() {
        val c = changes(
            put("entries", sale("e1", "st1").toJson()),
            put("entries", sale("e2", "st1", EntryType.PURCHASE).toJson()),
            put("entries", sale("e3", "someone-else").toJson()),
            put("items", Item(id = "i9", name = "New").toJson()),
            put("parties", Party(id = "p1", name = "Hotel").toJson()),
            put("accounts", Account(id = "a1", name = "Bank", type = AccountType.BANK).toJson()),
            put("staff", ravi.copy(role = Role.ADMIN).toJson()),
            put("stores", Store(id = "s9", name = "Mine").toJson()),
            put("audits", Audit(id = "au1", by = "Ravi", summary = "S-1 added").toJson()),
            put("audits", Audit(id = "au2", by = "Owner").toJson()),
            dels = listOf(del("entries", "e1"), del("parties", "p1")),
        )
        val r = StaffLinkRules.incoming(c, ravi) { _, _ -> null }
        assertEquals(listOf("e1", "p1", "au1"), ids(r.accepted))
        assertEquals("a sales operator can't delete", 0, r.accepted.getJSONArray("dels").length())
        assertEquals(
            setOf("e2", "e3", "i9", "a1", "st1", "s9", "au2", "e1", "p1"),
            r.refused.map { it.second }.toSet(),
        )
        assertEquals(100L, r.newestRefused)
    }

    @Test fun billsCanOnlyBeChangedByWhoMayEditThem() {
        val ownerBill = sale("e1", "")
        val ravisBill = sale("e2", "st1")
        val existing: (String, String) -> Any? = { _, id -> mapOf("e1" to ownerBill, "e2" to ravisBill)[id] }
        val c = changes(
            put("entries", ownerBill.copy(remark = "changed by Ravi").toJson()),
            put("entries", ravisBill.copy(remark = "my own").toJson()),
        )
        assertEquals(listOf("e2"), ids(StaffLinkRules.incoming(c, ravi, existing).accepted))
        // Nobody can hand a bill to someone else.
        val moved = changes(put("entries", ravisBill.copy(createdById = "st9").toJson()))
        assertEquals(0, StaffLinkRules.incoming(moved, admin, existing).accepted.getJSONArray("puts").length())
        // An admin may change the owner's bill (keeping who made it) and delete bills, but never touch accounts.
        val byAdmin = changes(
            put("entries", ownerBill.copy(remark = "fixed").toJson()),
            put("accounts", Account(id = "a1").toJson()),
            dels = listOf(del("entries", "e2"), del("staff", "st1")),
        )
        val r = StaffLinkRules.incoming(byAdmin, admin, existing)
        assertEquals(listOf("e1"), ids(r.accepted))
        assertEquals(listOf("e2"), ids(r.accepted, "dels"))
        assertEquals(setOf("a1", "st1"), r.refused.map { it.second }.toSet())
    }

    @Test fun anExistingActivityRowIsNeverRewritten() {
        val c = changes(put("audits", Audit(id = "au1", by = "Ravi").toJson()))
        val r = StaffLinkRules.incoming(c, ravi) { t, _ -> if (t == "audits") Audit(id = "au1") else null }
        assertEquals(0, r.accepted.getJSONArray("puts").length())
    }

    @Test fun salesStaffSeeNoCostsMoneyOrOtherStaff() {
        val purchase = Entry(
            id = "p1", type = EntryType.PURCHASE, storeId = "s1", lines = listOf(line.copy(price = 30.0)),
            paid = Paise.of(60.0), discount = Paise.of(5.0),
        )
        val c = changes(
            put("items", Item(id = "i1", name = "Soap", purchasePrice = 30.0, salePrice = 40.0).toJson()),
            put("entries", purchase.toJson()),
            put("entries", sale("s1", "").toJson()),
            put("entries", Entry(id = "x1", type = EntryType.EXPENSE, paid = Paise.of(500.0)).toJson()),
            put(
                "accounts",
                Account(id = "a1", name = "SBI", openingBalance = Paise.of(9000.0), details = "A/c 123").toJson(),
            ),
            put("staff", ravi.toJson()),
            put("staff", admin.toJson()),
            put("bankLines", BankLine(id = "b1").toJson()),
            put("audits", Audit(id = "au1").toJson()),
            dels = listOf(del("staff", "st2"), del("audits", "au0"), del("entries", "gone")),
        )
        val out = StaffLinkRules.outgoing(c, ravi)
        assertEquals(listOf("i1", "p1", "s1", "a1", "st1"), ids(out))
        val v = (0 until out.getJSONArray("puts").length()).map {
            out.getJSONArray("puts").getJSONObject(it).getJSONObject("v")
        }
        assertEquals(0.0, Item.from(v[0]).purchasePrice, 0.0)
        assertEquals(40.0, Item.from(v[0]).salePrice, 0.0)
        val p = Entry.from(v[1])
        assertEquals("stock still counts", 2.0, p.lines.single().qty, 0.0)
        assertEquals(0.0, p.lines.single().price, 0.0)
        assertEquals(Paise.ZERO, p.paid)
        assertEquals(40.0, Entry.from(v[2]).lines.single().price, 0.0)
        val acc = Account.from(v[3])
        assertEquals("SBI", acc.name)
        assertEquals(Paise.ZERO, acc.openingBalance)
        assertEquals("", acc.details)
        assertEquals(listOf("gone"), ids(out, "dels"))
    }

    /**
     * ECC review #7: a role that can't see cost still got what the shop owes its suppliers: an old unpaid purchase's
     * amount, TDS and TCS on purchases, and a supplier's opening balance.
     */
    @Test fun salesStaffGetNoSupplierDues() {
        val oldDue = Entry(id = "o1", type = EntryType.OLD_PAYABLE, oldDueAmount = Paise.of(7000.0))
        val purchase = Entry(
            id = "p1", type = EntryType.PURCHASE, storeId = "s1", lines = listOf(line.copy(price = 30.0)),
            tds = Paise.of(6.0), tcs = Paise.of(1.0), openingApplied = Paise.of(50.0),
        )
        val supplier =
            Party(id = "sup", name = "Gupta Traders", type = PartyType.SUPPLIER, openingBalance = Paise.of(900.0))
        val customer = Party(id = "cus", name = "Meena", openingBalance = Paise.of(300.0))
        val c = changes(
            put("entries", oldDue.toJson()), put("entries", purchase.toJson()),
            put("parties", supplier.toJson()), put("parties", customer.toJson()),
        )
        val v = StaffLinkRules.outgoing(c, ravi).getJSONArray("puts").let { a ->
            (0 until a.length()).map { a.getJSONObject(it).getJSONObject("v") }
        }
        assertEquals(Paise.ZERO, Entry.from(v[0]).oldDueAmount)
        val p = Entry.from(v[1])
        assertEquals(listOf(Paise.ZERO, Paise.ZERO, Paise.ZERO), listOf(p.tds, p.tcs, p.openingApplied))
        assertEquals(Paise.ZERO, Party.from(v[2]).openingBalance)
        assertEquals("Gupta Traders", Party.from(v[2]).name)
        assertEquals("a customer's balance is a sale figure", Paise.of(300.0), Party.from(v[3]).openingBalance)

        val adminSees = StaffLinkRules.outgoing(c, admin).getJSONArray("puts").getJSONObject(2).getJSONObject("v")
        assertEquals(Paise.of(900.0), Party.from(adminSees).openingBalance)
    }

    /** A supplier changed on a sales phone (a new phone number) keeps the owner's opening balance, not the blank. */
    @Test fun aSupplierChangedOnASalesPhoneKeepsTheOwnersBalance() {
        val owners =
            Party(id = "sup", name = "Gupta Traders", type = PartyType.SUPPLIER, openingBalance = Paise.of(900.0))
        val sent = owners.copy(phone = "9000000001", openingBalance = Paise.ZERO)
        val checked = StaffLinkRules.incoming(changes(put("parties", sent.toJson())), ravi) { t, id ->
            owners.takeIf { t == "parties" && id == "sup" }
        }
        val kept = Party.from(checked.accepted.getJSONArray("puts").getJSONObject(0).getJSONObject("v"))
        assertEquals("9000000001", kept.phone)
        assertEquals(Paise.of(900.0), kept.openingBalance)

        val fromAdmin = StaffLinkRules.incoming(changes(put("parties", sent.toJson())), admin) { _, _ -> owners }
        val adminSent = Party.from(fromAdmin.accepted.getJSONArray("puts").getJSONObject(0).getJSONObject("v"))
        assertEquals("an admin sees the balance, so what they send is kept", Paise.ZERO, adminSent.openingBalance)
    }

    @Test fun anAdminSeesCostsAndMoney() {
        val c = changes(
            put("items", Item(id = "i1", purchasePrice = 30.0).toJson()),
            put("entries", Entry(id = "x1", type = EntryType.EXPENSE, paid = Paise.of(500.0)).toJson()),
        )
        val out = StaffLinkRules.outgoing(c, admin)
        assertEquals(listOf("i1", "x1"), ids(out))
        assertEquals(30.0, Item.from(out.getJSONArray("puts").getJSONObject(0).getJSONObject("v")).purchasePrice, 0.0)
    }

    @Test fun refusedChangesAreSentBackToBeUndone() {
        val undo = StaffLinkRules.undo(listOf("entries" to "e1", "items" to "i9", "entries" to "e1"), 900) { t, id ->
            if (t == "entries" && id == "e1") sale("e1", "").toJson() else null
        }
        assertEquals(listOf("e1"), ids(undo))
        assertEquals(900L, undo.getJSONArray("puts").getJSONObject(0).getLong("at"))
        assertEquals(listOf("i9"), ids(undo, "dels"))
        val reply = StaffLinkRules.plus(changes(put("parties", Party(id = "p1").toJson())), undo)
        assertEquals(listOf("p1", "e1"), ids(reply))
    }

    @Test fun onlyBillAndTaxSettingsTravelAndTheStaffPhoneKeepsItsOwn() {
        val owner = Settings(
            businessName = "Gupta Mart", gstin = "23AAAPG1234K1Z9", billColor = 0x1A56DB, pin = "owner-hash",
            backupKey = "key", syncCode = "CODE", language = "hi",
            linkedDevices = listOf(LinkedDevice(id = "d1", secret = "s")),
        )
        val sent = StaffLinkRules.shopSettings(owner)
        listOf("pin", "backupKey", "syncCode", "syncPeer", "linkedDevices", "staffLink", "language", "deviceId")
            .forEach { assertFalse("$it must not be sent", sent.has(it)) }
        val link = StaffLink(deviceId = "d1", secret = "s", staffId = "st1")
        val mine = Settings(pin = "", language = "ta", deviceId = "phone2", staffLink = link)
        val after = StaffLinkRules.withShopSettings(mine, sent)
        assertEquals("Gupta Mart", after.businessName)
        assertEquals(0x1A56DB, after.billColor)
        assertEquals("ta", after.language)
        assertEquals("phone2", after.deviceId)
        assertEquals(link, after.staffLink)
        assertTrue(after.linkedDevices.isEmpty())
    }

    /** T1: one character per phone (A, B…), never one another phone ever had, staff phone or full-sync phone. */
    @Test fun eachPhoneGetsAShortBillSeriesOfItsOwn() {
        assertEquals("A", StaffLinkServer.seriesCode(Settings()))
        val linked = listOf(LinkedDevice("d1", "st1", "Redmi", "s", Role.SALES, 5, 6, series = "A"))
        assertEquals("B", StaffLinkServer.seriesCode(Settings(linkedDevices = linked)))
        assertEquals(
            "a full-sync phone's code is taken too",
            "C",
            StaffLinkServer.seriesCode(Settings(linkedDevices = linked, syncPhones = mapOf("x" to "B"))),
        )
        val removed = linked.map { it.copy(removedAt = 9) }
        val code = StaffLinkServer.seriesCode(Settings(linkedDevices = removed))
        assertEquals("a removed phone keeps its code", "B", code)
    }

    /** The secrets are never in the settings' JSON (T4): they are kept in their own file, locked to the phone. */
    @Test fun linkedPhonesAreSavedAndOldFilesStayTheSame() {
        val s = Settings(
            linkedDevices = listOf(LinkedDevice("d1", "st1", "Redmi", "secret", Role.SALES, 5, 6)),
            staffLink = StaffLink("d1", "secret", "st1", "192.168.1.8", "Gupta Mart", 5, 7, 8),
        )
        val back = Settings.from(JSONObject(s.toJson().toString()))
        assertEquals(s.linkedDevices.map { it.copy(secret = "") }, back.linkedDevices)
        assertEquals(s.staffLink!!.copy(secret = ""), back.staffLink)
        assertFalse("no secret in the JSON", s.toJson().toString().contains("secret"))
        // An older file with the secret inside still opens with it (it then moves to the secrets file).
        val old = s.toJson().apply { getJSONArray("linkedDevices").getJSONObject(0).put("secret", "secret") }
        assertEquals("secret", Settings.from(old).linkedDevices.single().secret)
        val plain = Settings().toJson()
        assertFalse(plain.has("linkedDevices"))
        assertFalse(plain.has("staffLink"))
        assertNull(Settings.from(plain).staffLink)
    }
}
