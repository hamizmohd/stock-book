package com.stockbook.app

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.stockbook.app.data.*
import com.stockbook.app.ui.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Makes the Play Store images into publish/store/: phone screenshots of the real screens with sample shop data,
 * the 512 px icon and the 1024×500 feature graphic.
 * Run with:  set STORE_ASSETS=1 && gradlew testDebugUnitTest --tests com.stockbook.app.StoreAssetsTest
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StoreAssetsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = File("../publish/store").apply { mkdirs() }
    private var screen by mutableStateOf<(@Composable (NavController) -> Unit)?>(null)
    private var started = false

    private fun save(bmp: Bitmap, name: String) = File(out, name).outputStream().use {
        bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
    }

    /** Draws the whole window into a bitmap (Robolectric's native graphics), optionally cropped to one node. */
    private fun capture(tag: String? = null): Bitmap {
        rule.waitForIdle()
        var bmp: Bitmap? = null
        rule.runOnUiThread {
            val v = rule.activity.window.decorView
            val full = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(android.graphics.Canvas(full))
            bmp = full
        }
        val full = bmp!!
        if (tag == null) return full
        val b = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInWindow
        return Bitmap.createBitmap(full, b.left.toInt(), b.top.toInt(), b.width.toInt(), b.height.toInt())
    }

    private fun shot(name: String, content: @Composable (NavController) -> Unit) {
        rule.runOnUiThread { screen = content }
        if (!started) {
            started = true
            rule.setContent {
                AppTheme {
                    val nav = rememberNavController()
                    NavHost(nav, "x") { composable("x") { screen?.invoke(nav) } }
                }
            }
        }
        rule.waitForIdle()
        // A screen that adds its figures up in the background shows grey rows until they are ready.
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("skeleton").fetchSemanticsNodes().isEmpty() }
        save(capture(), name)
    }

    private fun seedShop(): Map<String, String> {
        val ids = HashMap<String, String>()
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings {
                it.copy(
                    businessName = "Gupta Wholesale Mart", ownerName = "Anil Gupta", phone = "98765 43210",
                    state = "Madhya Pradesh",
                    city = "Indore", pincode = "452002", gstin = "23AAAPG1234K1Z9", upi = "guptamart@upi",
                    address = "12 Sadar Bazaar, Indore",
                    lowStockAlert = false, autoBackup = false,
                    // A shop that keeps its backups: Home's "keep your shop safe" reminders don't show in the shots.
                    lastSafeBackup = System.currentTimeMillis(),
                    backupKey = com.stockbook.app.util.BackupCrypto.newStoredKey("sample-shop"),
                )
            }
            testShop.session.user = null
            testShop.session.unlocked = true
            val now = System.currentTimeMillis()
            val day = 86_400_000L
            testShop.saveStore(testShop.currentStore.copy(name = "Main Shop"))
            testShop.saveAccount(
                testShop.account(BANK_ACCOUNT)!!.copy(name = "HDFC Bank", openingBalance = Paise.of(42_500.0)),
            )
            testShop.saveAccount(testShop.account(CASH_ACCOUNT)!!.copy(openingBalance = Paise.of(8_000.0)))
            val groc = Category(name = "Grocery").also { testShop.saveCategory(it) }
            val snacks = Category(name = "Snacks & Tea").also { testShop.saveCategory(it) }
            fun item(
                n: String,
                c: Category,
                unit: String,
                pp: Double,
                sp: Double,
                open: Double,
                low: Double,
                gst: Double,
                hsn: String,
            ) = Item(
                storeId = testShop.storeId, name = n, categoryId = c.id, unit = unit,
                purchasePrice = pp, salePrice = sp,
                openingStock = open, lowStock = low, gst = gst,
                hsn = hsn,
            )
                .also { testShop.saveItem(it) }
            val rice = item("Basmati Rice 25 kg", groc, "BAG", 1450.0, 1650.0, 20.0, 5.0, 5.0, "1006")
            val dal = item("Toor Dal 1 kg", groc, "PKT", 118.0, 135.0, 60.0, 20.0, 0.0, "0713")
            val oil = item("Sunflower Oil 1 L", groc, "PCS", 128.0, 150.0, 48.0, 24.0, 5.0, "1512")
            val tea = item("Tea Powder 500 g", snacks, "PKT", 190.0, 230.0, 30.0, 10.0, 5.0, "0902")
            val bis = item("Glucose Biscuits", snacks, "BOX", 380.0, 450.0, 4.0, 5.0, 18.0, "1905")
            item("Iodised Salt 1 kg", groc, "PKT", 18.0, 24.0, 100.0, 30.0, 0.0, "2501")
            val ravi = Party(
                name = "Ravi Kirana Store",
                phone = "9876500022",
                state = "Madhya Pradesh",
                city = "Indore",
                creditDays = 15,
                gstin = "23AAKPR5678M1Z3",
                openingBalance = Paise.of(1200.0),
            ).also { testShop.saveParty(it) }
            val sup = Party(
                name = "Sharma Traders",
                phone = "9876500011",
                type = PartyType.SUPPLIER,
                state = "Gujarat",
                openingBalance = Paise.of(-5000.0),
            )
                .also { testShop.saveParty(it) }
            fun l(i: Item, q: Double, p: Double = i.salePrice) = EntryLine(i.id, i.name, q, p, i.gst, i.unit)
            testShop.saveEntry(
                Entry(
                    type = EntryType.PURCHASE, storeId = testShop.storeId, partyId = sup.id, date = now - 9 * day,
                    lines = listOf(l(rice, 10.0, 1450.0)),
                    paid = Paise.of(10000.0),
                    igst = true, accountId = BANK_ACCOUNT, mode = "UPI",
                ),
            )
            testShop.saveEntry(
                Entry(
                    type = EntryType.SALE,
                    storeId = testShop.storeId,
                    partyId = ravi.id,
                    date = now - 2 * day,
                    lines = listOf(l(rice, 3.0, 1580.0), l(dal, 10.0), l(oil, 6.0)),
                    paid = Paise.of(3000.0),
                    dueDate = now + 13 * day,
                ),
            )
            testShop.saveEntry(
                Entry(
                    type = EntryType.SALE,
                    storeId = testShop.storeId,
                    date = now - 3_600_000,
                    lines = listOf(l(tea, 2.0), l(bis, 2.0)),
                ).let { e ->
                    e.copy(
                        roundOff =
                        Paise.of(Math.round(e.rawTotal.rupees()) - e.rawTotal.rupees()),
                    )
                }.let { e -> e.copy(paid = e.billTotal) },
            )
            testShop.saveEntry(
                Entry(
                    type = EntryType.EXPENSE,
                    storeId = testShop.storeId,
                    date = now - day,
                    paid = Paise.of(1840.0),
                    category = "Electricity",
                ),
            )
            testShop.saveEntry(
                Entry(
                    type = EntryType.PAYMENT_IN,
                    storeId = testShop.storeId,
                    partyId = ravi.id,
                    date =
                    now - 3_000_000,
                    paid = Paise.of(2000.0),
                    accountId = BANK_ACCOUNT,
                    mode = "UPI",
                ),
            )
            ids["sale"] = testShop.entries.first { it.type == EntryType.SALE && it.partyId == ravi.id }.id
            ids["ravi"] = ravi.id
        }
        return ids
    }

    @Test
    @Config(qualifiers = "w360dp-h720dp-xxhdpi")
    fun phoneScreenshots() {
        assumeTrue(System.getenv("STORE_ASSETS") != null)
        val ids = seedShop()
        shot("screenshot_1_stock.png") { HomeScreen(it) }
        shot("screenshot_2_bill.png") { EntryViewScreen(it, ids.getValue("sale")) }
        shot("screenshot_3_party.png") { PartyDetailScreen(it, ids.getValue("ravi")) }
        shot("screenshot_4_reports.png") { ReportsScreen(it) }
        shot("screenshot_5_accounts.png") { AccountsScreen(it) }
        shot("screenshot_6_ca.png") { CaExportScreen(it) }
        rule.runOnUiThread { testShop.updateSettings { s -> s.copy(language = "hi") } }
        shot("screenshot_7_hindi.png") { HomeScreen(it) }
        rule.runOnUiThread { testShop.updateSettings { s -> s.copy(language = "ta") } }
        shot("screenshot_8_tamil.png") { HomeScreen(it) }
        rule.runOnUiThread { testShop.updateSettings { s -> s.copy(language = "en") } }
    }

    private fun reviewShot(dir: String, name: String, content: @Composable (NavController) -> Unit) {
        rule.runOnUiThread { screen = content }
        if (!started) {
            started = true
            rule.setContent {
                AppTheme {
                    val nav = rememberNavController()
                    NavHost(nav, "x") { composable("x") { screen?.invoke(nav) } }
                }
            }
        }
        rule.waitForIdle()
        val d = File("build/review/$dir").apply { mkdirs() }
        File(d, name).outputStream().use { capture().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** What a brand-new user sees: no business, no items, no parties. */
    @Test
    @Config(qualifiers = "w360dp-h720dp-xxhdpi")
    fun reviewFirstRun() {
        assumeTrue(System.getenv("STORE_ASSETS") != null)
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.session.user = null
            testShop.session.unlocked = true
        }
        reviewShot("first", "1_home.png") { HomeScreen(it) }
        reviewShot("first", "2_items.png") { ItemsTab(it) }
        reviewShot("first", "3_parties.png") { PartiesTab(it) }
        reviewShot("first", "4_entries.png") { EntriesTab(it) }
        reviewShot("first", "5_sale.png") { EntryEditScreen(it, "SALE", "", "", "", "") }
        reviewShot("first", "6_reports.png") { ReportsScreen(it) }
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun reviewSmallPhone() {
        assumeTrue(System.getenv("STORE_ASSETS") != null)
        val ids = seedShop()
        val rice = testShop.items.first { it.name.startsWith("Basmati") }
        reviewShot("small", "1_home.png") { HomeScreen(it) }
        reviewShot("small", "2_sale.png") { EntryEditScreen(it, "SALE", "", ids.getValue("ravi"), rice.id, "") }
        reviewShot("small", "3_bill.png") { EntryViewScreen(it, ids.getValue("sale")) }
        reviewShot("small", "4_party.png") { PartyDetailScreen(it, ids.getValue("ravi")) }
        reviewShot("small", "5_cash.png") { CashBankScreen(it) }
        reviewShot("small", "6_item.png") { ItemDetailScreen(it, rice.id) }
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-hdpi")
    fun reviewTablet() {
        assumeTrue(System.getenv("STORE_ASSETS") != null)
        val ids = seedShop()
        reviewShot("tablet", "1_home.png") { HomeScreen(it) }
        reviewShot("tablet", "2_bill.png") { EntryViewScreen(it, ids.getValue("sale")) }
        reviewShot("tablet", "3_items.png") { ItemsTab(it) }
        reviewShot("tablet", "4_settings.png") { SettingsTab(it) }
    }

    /** Every screen as a picture (build/review/) for a design review; not for the store. */
    @Test
    @Config(qualifiers = "w360dp-h720dp-xxhdpi")
    fun reviewAllScreens() {
        assumeTrue(System.getenv("STORE_ASSETS") != null)
        val ids = seedShop()
        val rev = File("build/review").apply { mkdirs() }
        fun shotTo(name: String, content: @Composable (NavController) -> Unit) {
            rule.runOnUiThread { screen = content }
            if (!started) {
                started = true
                rule.setContent {
                    AppTheme {
                        val nav = rememberNavController()
                        NavHost(nav, "x") { composable("x") { screen?.invoke(nav) } }
                    }
                }
            }
            rule.waitForIdle()
            File(rev, name).outputStream().use { capture().compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        val rice = rule.runOnUiThread { }.let { testShop.items.first { it.name.startsWith("Basmati") } }
        shotTo("01_items.png") { ItemsTab(it) }
        shotTo("02_parties.png") { PartiesTab(it) }
        shotTo("03_entries.png") { EntriesTab(it) }
        shotTo("04_settings.png") { SettingsTab(it) }
        shotTo("05_sale_editor.png") { EntryEditScreen(it, "SALE", "", ids.getValue("ravi"), rice.id, "") }
        shotTo("06_expense_editor.png") { EntryEditScreen(it, "EXPENSE", "", "", "", "") }
        shotTo("07_item_edit.png") { ItemEditScreen(it, "") }
        shotTo("08_item_detail.png") { ItemDetailScreen(it, rice.id) }
        shotTo("09_party_edit.png") { PartyEditScreen(it, "") }
        shotTo("10_cash_bank.png") { CashBankScreen(it) }
        shotTo("11_business.png") { BusinessScreen(it) }
        shotTo("12_report_stock.png") { ReportScreen(it, "stock") }
        shotTo("13_activity.png") { ActivityScreen(it) }
        shotTo("14_sync.png") { SyncScreen(it) }
        shotTo("15_staff.png") { StaffScreen(it) }
        shotTo("16_lock.png") { _ -> LockScreen {} }
        shotTo("17_labels.png") { LabelsScreen(it) }
        shotTo("18_stores.png") { StoresScreen(it) }
    }

    @Test
    @Config(qualifiers = "w1100dp-h1100dp-mdpi")
    fun iconAndFeatureGraphic() {
        assumeTrue(System.getenv("STORE_ASSETS") != null)
        val blue = Color(0xFF2F3BD6)
        rule.setContent {
            Column {
                Box(Modifier.size(512.dp).background(blue).testTag("icon"), contentAlignment = Alignment.Center) {
                    Image(painterResource(R.drawable.ic_launcher_fg), null, Modifier.requiredSize(900.dp))
                }
                Row(
                    Modifier.size(1024.dp, 500.dp).background(blue).testTag("feature").padding(56.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(260.dp).clip(RoundedCornerShape(56.dp)).background(Color(0xFF4652E6)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(painterResource(R.drawable.ic_launcher_fg), null, Modifier.requiredSize(460.dp))
                    }
                    Spacer(Modifier.width(48.dp))
                    Column {
                        Text("Stock Book", color = Color.White, fontSize = 76.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "Stock · GST Bills · Accounts",
                            color = Color(0xFFFFD54F),
                            fontSize = 36.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(18.dp))
                        Text("Free · Works offline · 8 Indian languages", color = Color(0xFFDDE2FF), fontSize = 28.sp)
                    }
                }
            }
        }
        rule.waitForIdle()
        save(capture("icon"), "icon_512.png")
        save(capture("feature"), "feature_graphic_1024x500.png")
    }
}
