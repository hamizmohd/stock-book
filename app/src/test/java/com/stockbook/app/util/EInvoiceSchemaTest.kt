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
import java.io.File

/**
 * G2 (docs/PLAN_PROGRESS.md): the e-invoice JSON for a set of sample bills (a sale, a credit note, IGST, cess,
 * round-off, very long names and a name with a quote mark) checked against the GST e-invoice schema
 * (src/test/resources/nic/einvoice-1.1.schema.json, from the rules NIC publishes). A field the portal would refuse,
 * e.g. a 17-character invoice number, fails the test.
 */
@RunWith(RobolectricTestRunner::class)
class EInvoiceSchemaTest {
    private val schema = JSONObject(File("src/test/resources/nic/einvoice-1.1.schema.json").readText())

    /**
     * The parts of JSON Schema (draft 7) the e-invoice schema uses: type, required, properties, items, enum,
     * minLength / maxLength, pattern, minimum / maximum, minItems / maxItems. Returns what is wrong, by path.
     */
    private fun check(value: Any?, s: JSONObject, path: String = "$"): List<String> {
        val out = mutableListOf<String>()
        when (s.optString("type")) {
            "object" -> if (value !is JSONObject) return listOf("$path is not an object")
            "array" -> if (value !is JSONArray) return listOf("$path is not a list")
            "string" -> if (value !is String) return listOf("$path is not text")
            "number" -> if (value !is Number) return listOf("$path is not a number")
        }
        s.optJSONArray("enum")?.let { e ->
            if ((0 until e.length()).none { e.get(it) == value }) out += "$path = $value is not one of $e"
        }
        if (value is String) {
            if (s.has("minLength") && value.length < s.getInt("minLength")) out += "$path '$value' is too short"
            val max = s.optInt("maxLength", Int.MAX_VALUE)
            if (value.length > max) out += "$path is longer than $max"
            s.optString("pattern").takeIf { it.isNotEmpty() }?.let { p ->
                if (!Regex(p).containsMatchIn(value)) out += "$path '$value' doesn't match $p"
            }
        }
        if (value is Number) {
            val v = value.toDouble()
            if (s.has("minimum") && v < s.getDouble("minimum")) out += "$path $v is below ${s.get("minimum")}"
            if (s.has("maximum") && v > s.getDouble("maximum")) out += "$path $v is above ${s.get("maximum")}"
        }
        if (value is JSONObject) {
            s.optJSONArray("required")?.let { r ->
                (0 until r.length()).map {
                    r.getString(it)
                }.filter { !value.has(it) }.forEach { out += "$path.$it is missing" }
            }
            s.optJSONObject("properties")?.let { props ->
                props.keys().forEach { k ->
                    if (value.has(k)) out += check(value.get(k), props.getJSONObject(k), "$path.$k")
                }
            }
        }
        if (value is JSONArray) {
            if (s.has("minItems") && value.length() < s.getInt("minItems")) out += "$path has too few items"
            if (s.has("maxItems") && value.length() > s.getInt("maxItems")) out += "$path has too many items"
            s.optJSONObject("items")?.let { item ->
                for (i in 0 until value.length()) out += check(value.get(i), item, "$path[$i]")
            }
        }
        return out
    }

    private lateinit var ravi: Party
    private lateinit var delhi: Party

    @Before fun seed() {
        testShop.reopen(MemoryShopStorage())
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.updateSettings {
            it.copy(
                language = "en", pin = "", gstin = "23AAKPR5678M1Z3", pincode = "452010", state = "Madhya Pradesh",
                city = "Indore", address = "12 MG Road",
                businessName = "Asha Stores \\ Wholesale \"since 1990\" " +
                    "of Indore, dealers in rice, pulses, oil, spices and every kind of grocery for homes and hotels",
            )
        }
        testShop.session.user = null
        testShop.session.unlocked = true
        ravi = Party(
            name = "Ravi Traders " + "and Sons ".repeat(15), gstin = "23ABCDE1234F1Z5", pincode = "452001",
            state = "Madhya Pradesh", city = "Indore", address = "Shop 4, Siyaganj",
        )
        delhi = Party(
            name = "Delhi Mart", gstin = "07ABCDE1234F1Z5", pincode = "110001", state = "Delhi", city = "Delhi",
        )
        testShop.saveParty(ravi)
        testShop.saveParty(delhi)
    }

    private fun item(name: String, gst: Double, cess: Double = 0.0) =
        Item(storeId = testShop.storeId, name = name, hsn = "3401", salePrice = 33.33, gst = gst, cess = cess)
            .also { testShop.saveItem(it) }

    private fun bill(type: EntryType, party: Party, vararg lines: EntryLine, f: (Entry) -> Entry = { it }): Entry {
        val e = f(
            Entry(
                type = type,
                storeId = testShop.storeId,
                partyId = party.id,
                lines = lines.toList(),
                igst = testShop.isInterState(party),
            ),
        )
        assertTrue(testShop.saveEntry(e).ok)
        return testShop.entry(e.id)!!
    }

    private fun line(i: Item, qty: Double) = EntryLine(i.id, i.name, qty, i.salePrice, i.gst, i.unit, cess = i.cess)

    @Test fun sampleBillsMatchTheSchema() {
        val soap = item("Soap 12\" bar " + "extra long description ".repeat(20), 18.0)
        val cola = item("Cola", 28.0, cess = 12.0)
        val bills = listOf(
            bill(EntryType.SALE, ravi, line(soap, 3.0), line(cola, 2.0)),
            bill(EntryType.SALES_RETURN, ravi, line(soap, 1.0)),
            bill(EntryType.SALE, delhi, line(soap, 5.0)), // IGST
            bill(EntryType.SALE, ravi, line(cola, 3.0)) { it.copy(roundOff = Paise.of(0.01)) },
        )
        bills.forEach { e ->
            val problems = check(EInvoice.invoice(testShop.queries, e), schema)
            assertTrue("${e.numberStr}:\n" + problems.joinToString("\n"), problems.isEmpty())
        }
    }

    @Test fun aFieldThePortalWouldRefuseFails() {
        val soap = item("Soap", 18.0)
        val e = bill(EntryType.SALE, ravi, line(soap, 1.0))
        val inv = EInvoice.invoice(testShop.queries, e)
        inv.getJSONObject("DocDtls").put("No", "GM/25-26/ABCDEF/1")
        assertTrue(check(inv, schema).any { it.startsWith("$.DocDtls.No") })
    }
}
