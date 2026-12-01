package com.stockbook.app

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.stockbook.app.data.*
import com.stockbook.app.data.sync.StaffLinkRules
import com.stockbook.app.ui.AppTheme
import com.stockbook.app.ui.CustomFieldsScreen
import com.stockbook.app.ui.ItemEditScreen
import com.stockbook.app.util.Period
import com.stockbook.app.util.ThermalPrinter
import com.stockbook.app.util.buildReport
import com.stockbook.app.util.importItemsCsv
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Custom fields (docs/COMPETITORS.md, backlog 3): the owner's own fields for items, parties and bills. Values are
 * kept on the records (and in their files, sync and backups); those ticked "On bills" print on bills; items can be
 * searched, imported and exported by them; staff phones get the field names.
 */
@RunWith(RobolectricTestRunner::class)
class CustomFieldsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val brand = CustomField(name = "Brand", kind = FieldKind.ITEM, onBill = true)
    private val code = CustomField(name = "Supplier code", kind = FieldKind.ITEM)
    private val licence = CustomField(name = "DL no", kind = FieldKind.PARTY, onBill = true)
    private val po = CustomField(name = "PO number", kind = FieldKind.BILL, onBill = true)

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings {
                it.copy(language = "en", pin = "", customFields = listOf(brand, code, licence, po))
            }
            testShop.session.user = null
            testShop.session.unlocked = true
        }
    }

    @Test fun valuesAreKeptAndOldFilesStayAsTheyWere() {
        val item = Item(name = "Tea", fields = mapOf(brand.id to "Tata", code.id to "T-9"))
        assertEquals(item, Item.from(item.toJson()))
        val party = Party(name = "Medplus", fields = mapOf(licence.id to "20B-123"))
        assertEquals(party, Party.from(party.toJson()))
        val bill = Entry(fields = mapOf(po.id to "4512"))
        assertEquals(bill.fields, Entry.from(bill.toJson()).fields)
        assertFalse("no fields, nothing written", Item(name = "Rice").toJson().has("fields"))
        assertFalse(Entry().toJson().has("fields"))
        assertFalse(Settings().toJson().has("customFields"))
        val s = Settings(customFields = listOf(brand, licence))
        assertEquals(s.customFields, Settings.from(s.toJson()).customFields)
        assertEquals(listOf(brand, code), testShop.settings.fieldsOf(FieldKind.ITEM))
        assertEquals(listOf("Brand: Tata"), fieldLines(listOf(brand, code), item.fields, onBill = true))
        assertEquals(listOf("Brand: Tata", "Supplier code: T-9"), fieldLines(listOf(brand, code), item.fields))
    }

    @Test fun staffPhonesGetTheFieldNames() {
        val sent = StaffLinkRules.shopSettings(testShop.settings)
        assertEquals(testShop.settings.customFields, StaffLinkRules.withShopSettings(Settings(), sent).customFields)
    }

    @Test fun fieldsTickedOnBillsPrintOnTheBill() {
        val tea = Item(storeId = testShop.storeId, name = "Tea", fields = mapOf(brand.id to "Tata", code.id to "T-9"))
        val shop = Party(name = "Medplus", fields = mapOf(licence.id to "20B-123"))
        val bill = Entry(
            type = EntryType.SALE, storeId = testShop.storeId, partyId = shop.id, number = 1,
            lines = listOf(EntryLine(tea.id, tea.name, 1.0, 100.0, 0.0, tea.unit)), fields = mapOf(po.id to "4512"),
        )
        rule.runOnUiThread {
            testShop.saveItem(tea)
            testShop.saveParty(shop)
        }
        val text = String(ThermalPrinter.receipt(testShop.queries, bill), Charsets.US_ASCII)
        assertTrue(text, text.contains("Brand: Tata"))
        assertTrue(text, text.contains("DL no: 20B-123"))
        assertTrue(text, text.contains("PO number: 4512"))
        assertFalse("not ticked On bills", text.contains("T-9"))
        // The PDF bill prints the same lines (Robolectric has no PdfDocument: checked on a phone).
    }

    @Test fun itemsAreImportedExportedAndSearchedByTheirFields() {
        val csv = "Item Name,Sale Price,Brand\nTea,120,Tata\nSalt,20,\n"
        rule.runOnUiThread { assertEquals(2, importItemsCsv(testShop.queries, testShop.itemsRepo, csv).added) }
        val tea = testShop.items.single { it.name == "Tea" }
        assertEquals(mapOf(brand.id to "Tata"), tea.fields)
        assertTrue(testShop.items.single { it.name == "Salt" }.fields.isEmpty())
        val r = buildReport(testShop.queries, "stock", Period.ALL.range(), "All time")
        assertEquals(listOf("Item", "Category", "Brand", "Supplier code"), r.headers.take(4))
        assertEquals("Tata", r.rows.single { it[0] == "Tea" }[2])
    }

    @Test fun theOwnerAddsAFieldAndFillsItIn() {
        rule.runOnUiThread { testShop.updateSettings { it.copy(customFields = emptyList()) } }
        rule.setContent {
            AppTheme {
                val nav = rememberNavController()
                NavHost(nav, "x") { composable("x") { CustomFieldsScreen(nav) } }
            }
        }
        rule.waitForIdle()
        rule.onAllNodesWithText("Add field", substring = true).onFirst().performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction() and hasText("Field name")).performTextInput("Material")
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        val material = testShop.settings.fieldsOf(FieldKind.ITEM).single()
        assertEquals("Material", material.name)
    }

    @Test fun typesChoicesAndRequiredAreKept() {
        val kind = CustomField(
            name = "Shop type", kind = FieldKind.PARTY, type = FieldType.CHOICE,
            options = listOf("Retail", "Wholesale"), required = true,
        )
        assertEquals(kind, CustomField.from(kind.toJson()))
        // A field saved by an older version is text, optional.
        val old = CustomField.from(JSONObject().put("id", "x").put("name", "Brand").put("kind", "ITEM"))
        assertEquals(FieldType.TEXT, old.type)
        assertFalse(old.required)
        assertFalse("text fields write nothing new", brand.toJson().has("type"))
        assertEquals(listOf("Shop type"), missingRequired(listOf(kind, licence), emptyMap()))
        assertTrue(missingRequired(listOf(kind), mapOf(kind.id to "Retail")).isEmpty())
    }

    @Test fun aRequiredFieldMustBeFilledAndAChoiceIsATap() {
        val size = CustomField(
            name = "Size", kind = FieldKind.ITEM, type = FieldType.CHOICE, options = listOf("Small", "Large"),
            required = true,
        )
        rule.runOnUiThread { testShop.updateSettings { it.copy(customFields = listOf(brand, size)) } }
        rule.setContent {
            AppTheme {
                val nav = rememberNavController()
                NavHost(nav, "x") { composable("x") { ItemEditScreen(nav, "") } }
            }
        }
        rule.waitForIdle()
        rule.onNode(hasSetTextAction() and hasText("Item name", substring = true)).performTextInput("Soap")
        rule.onAllNodesWithText("Save").filter(hasClickAction()).onLast().performClick()
        rule.waitForIdle()
        assertTrue("not saved without its size", testShop.items.none { it.name == "Soap" })
        rule.onNodeWithText("Large").performScrollTo().performClick()
        rule.onAllNodesWithText("Save").filter(hasClickAction()).onLast().performClick()
        rule.waitForIdle()
        assertEquals("Large", testShop.items.single { it.name == "Soap" }.fields[size.id])
    }

    @Test fun theItemFormHasTheOwnersFields() {
        rule.setContent {
            AppTheme {
                val nav = rememberNavController()
                NavHost(nav, "x") { composable("x") { ItemEditScreen(nav, "") } }
            }
        }
        rule.waitForIdle()
        rule.onNode(hasSetTextAction() and hasText("Item name", substring = true)).performTextInput("Soap")
        rule.onNode(hasSetTextAction() and hasText("Brand")).performTextInput("Lux")
        rule.onAllNodesWithText("Save").filter(hasClickAction()).onLast().performClick()
        rule.waitForIdle()
        assertEquals("Lux", testShop.items.single { it.name == "Soap" }.fields[brand.id])
    }
}
