package com.stockbook.app.util

import com.stockbook.app.data.*
import com.stockbook.app.data.storage.MemoryShopStorage
import com.stockbook.app.testShop
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Calendar
import java.util.Random

/**
 * G1 (docs/PLAN_PROGRESS.md): the GST rules themselves, so no future change can break them unnoticed.
 * - Every bill number has at most 16 characters (letters, digits, / and -) and is unique within its financial year,
 *   across the owner phone, a full-sync phone and staff phones.
 * - A saved bill never changes: its tax summary, e-invoice and Tally voucher stay the same whatever happens to the
 *   item, the business settings or the bill design afterwards.
 * - CGST + SGST always add up to the tax, and the tax summary adds up to the bill's totals.
 */
@RunWith(RobolectricTestRunner::class)
class GstRulesTest {
    private lateinit var soap: Item
    private lateinit var oil: Item
    private lateinit var ravi: Party

    @Before fun seed() {
        testShop.reopen(MemoryShopStorage())
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.updateSettings {
            it.copy(
                language = "en", pin = "", gstin = "23AAKPR5678M1Z3", pincode = "452010", state = "Madhya Pradesh",
                businessName = "Asha Stores", roundOff = false,
            )
        }
        testShop.session.user = null
        testShop.session.unlocked = true
        soap = Item(storeId = testShop.storeId, name = "Soap", hsn = "3401", salePrice = 36.5, gst = 18.0)
        oil = Item(storeId = testShop.storeId, name = "Oil", hsn = "1512", salePrice = 152.35, gst = 5.0)
        testShop.saveItem(soap)
        testShop.saveItem(oil)
        ravi = Party(name = "Ravi", gstin = "23ABCDE1234F1Z5", pincode = "452001", state = "Madhya Pradesh")
        testShop.saveParty(ravi)
    }

    private fun day(y: Int, m: Int, d: Int) = Calendar.getInstance().apply { set(y, m - 1, d, 11, 0, 0) }.timeInMillis

    private fun bill(type: EntryType, date: Long, vararg lines: EntryLine): Entry {
        val by = testShop.session.user
        val e = Entry(
            type = type, storeId = testShop.storeId, partyId = ravi.id, date = date, lines = lines.toList(),
            createdBy = by?.name.orEmpty(), createdById = by?.id.orEmpty(),
        )
        val saved = testShop.saveEntry(e)
        assertTrue("$type not saved: $saved", saved.ok)
        return testShop.entry(e.id)!!
    }

    private fun line(i: Item, qty: Double, price: Double = i.salePrice, disc: Double = 0.0, gst: Double = i.gst) =
        EntryLine(i.id, i.name, qty, price, gst, i.unit, discPct = disc)

    /** The owner phone, a full-sync phone (code B) and a staff phone (code A), each making bills of every GST kind. */
    @Test fun billNumbersFitAndNeverRepeatAcrossPhones() {
        // The staff phone is used by a store admin (who may make every kind of bill).
        val admin = Staff(name = "Asha", pin = "1111", role = Role.ADMIN).also { testShop.staffRepo.save(it) }
        val phones = listOf<(Settings) -> Settings>(
            { it.copy(phoneCode = "", deviceId = "", syncPeer = "", staffLink = null) },
            { it.copy(phoneCode = "B", deviceId = "full-sync", syncPeer = "192.168.1.2", staffLink = null) },
            {
                val link = StaffLink("st", staffId = admin.id, series = "A")
                it.copy(phoneCode = "", deviceId = "", syncPeer = "", staffLink = link)
            },
        )
        val gst = listOf(EntryType.SALE, EntryType.SALES_RETURN, EntryType.DELIVERY_CHALLAN, EntryType.PURCHASE_RETURN)
        val numbers = mutableMapOf<String, MutableSet<String>>() // financial year -> numbers
        for (prefix in listOf("", "GM/", "SHOP")) {
            for (yearly in listOf(false, true)) {
                testShop.updateSettings { it.copy(salePrefix = prefix, yearlyNumbers = yearly) }
                for ((i, phone) in phones.withIndex()) {
                    testShop.updateSettings(phone)
                    // On the staff phone the admin is signed in; on the others, the owner.
                    testShop.session.user = admin.takeIf { i == 2 }
                    for (date in listOf(day(2026, 3, 31), day(2026, 4, 1))) {
                        for (t in gst + EntryType.EXPENSE) {
                            val e = if (t == EntryType.EXPENSE) {
                                Entry(
                                    type = t, storeId = testShop.storeId, date = date, paid = Paise.of(5.0),
                                    createdById = testShop.session.user?.id.orEmpty(),
                                )
                                    .also { assertTrue(testShop.saveEntry(it).ok) }.let { testShop.entry(it.id)!! }
                            } else {
                                bill(t, date, line(soap, 1.0))
                            }
                            val n = e.numberStr
                            assertTrue("$n is over 16 characters", n.length <= BillNumbers.MAX_LENGTH)
                            assertTrue("$n has other characters", n.matches(Regex("[A-Za-z0-9/-]+")))
                            val fy = BillNumbers.financialYear(e.date)
                            assertTrue("$n is used twice in $fy", numbers.getOrPut(fy) { mutableSetOf() }.add(n))
                        }
                    }
                }
            }
        }
        // 3 prefixes x 2 numbering styles x 3 phones x 2 dates x 5 kinds: every bill got its own number.
        assertEquals(3 * 2 * 3 * 2 * 5, numbers.values.sumOf { it.size })
    }

    /** Everything a reprint or an export reads from a bill. */
    private fun whatTheBillSays(e: Entry): String {
        val q = testShop.queries
        val inv = EInvoice.invoice(q, e)
        val rows = taxRows(q, e).joinToString("|") { "${it.hsn},${it.gst},${it.taxable},${it.tax},${it.cess}" }
        return listOf(
            rows,
            taxSplit(e).toString(),
            inv.getJSONObject("DocDtls").toString(),
            inv.getJSONArray("ItemList").toString(),
            inv.getJSONObject("ValDtls").toString(),
            TallyExport.vouchers(q, listOf(e)).joinToString { v -> v.number + v.lines },
            e.billTotal.toString(),
        ).joinToString("\n")
    }

    @Test fun aSavedBillNeverChanges() {
        val e = bill(EntryType.SALE, day(2026, 6, 10), line(soap, 3.0, disc = 5.0), line(oil, 2.0))
        val before = whatTheBillSays(e)
        // The item changes name, price, HSN code and GST rate; the business, its design and numbering change.
        val newSoap = testShop.item(soap.id)!!.copy(name = "Soap Bar", salePrice = 99.0, hsn = "9999", gst = 28.0)
        testShop.saveItem(newSoap)
        testShop.saveItem(testShop.item(oil.id)!!.copy(hsn = "", gst = 12.0))
        testShop.updateSettings {
            it.copy(businessName = "Asha Mart", billTheme = "modern", salePrefix = "AM/", yearlyNumbers = true)
        }
        assertEquals(before, whatTheBillSays(testShop.entry(e.id)!!))
        testShop.deleteItem(oil.id)
        assertEquals("even with the item deleted", before, whatTheBillSays(testShop.entry(e.id)!!))
    }

    @Test fun theTaxAlwaysAddsUp() {
        val random = Random(42)
        val rates = listOf(0.0, 5.0, 12.0, 18.0, 28.0)
        repeat(300) {
            val lines = (1..1 + random.nextInt(5)).map {
                val price = (1 + random.nextInt(99_999)) / 100.0
                val qty = listOf(1.0, 2.0, 3.0, 0.5, 1.25, 7.0)[random.nextInt(6)]
                val disc = listOf(0.0, 0.0, 2.5, 10.0)[random.nextInt(4)]
                line(soap, qty, price, disc = disc, gst = rates[random.nextInt(5)])
            }
            val e = bill(EntryType.SALE, day(2026, 6, 10), *lines.toTypedArray())
            val tax = e.tax.rupees()
            val split = taxSplit(e).filter { it.first == "CGST" || it.first == "SGST" }.sumOf { toPaise(it.second) }
            if (tax > 0) assertEquals("CGST + SGST on the bill", toPaise(tax), split)
            val rows = taxRows(testShop.queries, e)
            assertEquals("the tax summary's tax", e.tax, Paise(rows.sumOf { it.tax.v }))
            assertEquals(
                "the tax summary's taxable value",
                e.lines.filter { it.gst > 0 }.sumOf { it.amount.v },
                rows.sumOf { it.taxable.v },
            )
            val inv = EInvoice.invoice(testShop.queries, e)
            val items = inv.getJSONArray("ItemList")
            for (i in 0 until items.length()) {
                val it = items.getJSONObject(i)
                assertEquals(
                    "CGST + SGST of e-invoice line ${i + 1}",
                    toPaise(e.lines[i].tax.rupees()),
                    toPaise(it.getDouble("CgstAmt")) + toPaise(it.getDouble("SgstAmt")),
                )
            }
            val v = inv.getJSONObject("ValDtls")
            assertEquals(toPaise(tax), toPaise(v.getDouble("CgstVal")) + toPaise(v.getDouble("SgstVal")))
        }
    }
}
