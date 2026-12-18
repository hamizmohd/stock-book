package com.stockbook.app

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.stockbook.app.data.*
import com.stockbook.app.ui.AppTheme
import com.stockbook.app.ui.CatalogDialog
import com.stockbook.app.util.Catalog
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Sharing a catalogue (docs/COMPETITORS.md, backlog 9): which items go in, and what a card says. The PDF itself
 * is drawn on the phone (Robolectric has no PdfDocument).
 */
@RunWith(RobolectricTestRunner::class)
class CatalogTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val soaps = Category(name = "Soaps")

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(language = "en", pin = "") }
            testShop.session.user = null
            testShop.session.unlocked = true
            testShop.itemsRepo.saveCategory(soaps)
            val s = testShop.storeId
            testShop.saveItem(
                Item(storeId = s, name = "Rin", categoryId = soaps.id, salePrice = 10.0, openingStock = 5.0),
            )
            testShop.saveItem(Item(storeId = s, name = "Dove", categoryId = soaps.id, salePrice = 45.0, mrp = 50.0))
            testShop.saveItem(Item(storeId = s, name = "Atta", salePrice = 300.0, openingStock = 2.0))
        }
    }

    /** ECC review: archived items are no longer sold, so the customer's catalogue leaves them out. */
    @Test fun archivedItemsAreLeftOut() {
        rule.runOnUiThread {
            val rin = testShop.queries.storeItems().single { it.name == "Rin" }
            testShop.saveItem(rin.copy(archived = true))
        }
        assertEquals(listOf("Atta", "Dove"), Catalog.items(testShop.queries, Catalog.Options()).map { it.name })
    }

    @Test fun itemsByCategoryAndStockInNameOrder() {
        val q = testShop.queries
        assertEquals(listOf("Atta", "Dove", "Rin"), Catalog.items(q, Catalog.Options()).map { it.name })
        assertEquals(listOf("Dove", "Rin"), Catalog.items(q, Catalog.Options(categoryId = soaps.id)).map { it.name })
        assertEquals(listOf("Atta", "Rin"), Catalog.items(q, Catalog.Options(inStockOnly = true)).map { it.name })
    }

    @Test fun aCardShowsTheSalePriceAndAHigherMrp() {
        val items = Catalog.items(testShop.queries, Catalog.Options())
        assertEquals("₹45.00   MRP ₹50.00", Catalog.priceText(items.single { it.name == "Dove" }))
        assertEquals("₹10.00", Catalog.priceText(items.single { it.name == "Rin" }))
    }

    @Test fun theDialogPassesTheChoices() {
        var made: Catalog.Options? = null
        rule.setContent { AppTheme { CatalogDialog(onDismiss = {}) { made = it } } }
        rule.onNodeWithText("Soaps").performClick()
        rule.onNodeWithText("Only items in stock").performClick()
        rule.onNodeWithText("Show prices").performClick()
        rule.onNodeWithText("Make PDF").performClick()
        assertEquals(Catalog.Options(soaps.id, inStockOnly = true, showPrice = false), made)
    }
}
