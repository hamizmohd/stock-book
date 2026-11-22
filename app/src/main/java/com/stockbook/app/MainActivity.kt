package com.stockbook.app

import android.content.Context
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.stockbook.app.data.Db
import com.stockbook.app.data.Session
import com.stockbook.app.data.storage.ShopStorage
import com.stockbook.app.ui.*
import com.stockbook.app.util.AutoBackup
import com.stockbook.app.util.KeystoreDeviceKey
import com.stockbook.app.util.PdfText
import com.stockbook.app.util.Sync

object Routes {
    fun itemEdit(id: String = "") = "itemEdit?id=$id"
    fun itemDetail(id: String) = "itemDetail/$id"
    fun partyEdit(id: String = "") = "partyEdit?id=$id"
    fun partyDetail(id: String) = "partyDetail/$id"
    fun entryEdit(
        type: String = "",
        id: String = "",
        party: String = "",
        item: String = "",
        from: String = "",
        bank: String = "",
    ) = "entryEdit?type=$type&id=$id&party=$party&item=$item&from=$from&bank=$bank"
    fun bankReco(accountId: String) = "bankReco/$accountId"
    fun entryView(id: String) = "entryView/$id"
    fun report(key: String) = "report/$key"
    const val STORES = "stores"
    const val CATEGORIES = "categories"
    const val REPORTS = "reports"
    const val BUSINESS = "business"
    const val COPY_ITEMS = "copyItems"
    const val CASH_BANK = "cashBank"
    const val STAFF = "staff"
    const val CA_EXPORT = "caExport"
    const val LABELS = "labels"
    const val PRICE_LISTS = "priceLists"
    const val ACTIVITY = "activity"
    const val ACCOUNTS = "accounts"
    const val SYNC = "sync"
}

/** FragmentActivity (a ComponentActivity) so the fingerprint prompt can attach to it. */
class MainActivity : FragmentActivity() {
    companion object {
        /** The data is loaded once per app start, even if the screen is rotated while it loads. */
        @Volatile private var loading = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        PdfText.install(this)
        // The data file's key is locked by this phone's Keystore while a backup password is set.
        Db.deviceKey = KeystoreDeviceKey()
        if (!Db.ready && !loading) {
            loading = true
            val dir = filesDir
            val app = applicationContext
            val main = android.os.Handler(mainLooper)
            Thread {
                // Encrypted data restored from another phone needs the backup password once (DataUnlockScreen).
                val storage = runCatching { Db.storageFor(dir) }.getOrNull()
                if (storage == null) main.post { Db.lockedDir = dir } else loadShop(app, storage)
            }.start()
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
            navigationBarStyle = SystemBarStyle.light(android.graphics.Color.WHITE, android.graphics.Color.WHITE),
        )
        setContent { AppTheme { App() } }
    }
}

/**
 * Reads the shop's data and shows it. A year of a busy shop's data takes a few seconds to read: it is read off the
 * main thread behind a loading screen. Call on a background thread.
 */
fun loadShop(app: Context, storage: ShopStorage) {
    val main = android.os.Handler(android.os.Looper.getMainLooper())
    val t0 = System.currentTimeMillis()
    val data = Db.read(storage)
    val t1 = System.currentTimeMillis()
    main.post {
        Db.apply(storage, data, showNow = false)
        val t2 = System.currentTimeMillis()
        // Totals for the first screen are added up off the screen thread too, so the spinner keeps turning.
        Thread {
            runCatching { Db.warmUp() }
            main.post {
                Db.show()
                android.util.Log.i(
                    "StockBook",
                    "Data read in ${t1 - t0} ms, put in memory in ${t2 - t1} ms, totals in ${System.currentTimeMillis() - t2} ms (${Db.entries.size} bills)",
                )
                // No PIN and no staff: open straight away. Setting a PIN later takes effect on the next start or "Lock app now".
                if (!Session.lockEnabled) Session.unlocked = true
                AutoBackup.runIfDue(Db, app)
                val st = Db.settings
                if (st.syncCode.isNotBlank() && st.syncPeer.isBlank()) Sync.startServer(Db)
                if (st.syncPeer.isNotBlank()) Sync.startAuto(Db)
            }
        }.start()
    }
}

@Composable
fun App() {
    Db.lockedDir?.let { dir ->
        DataUnlockScreen(dir)
        return
    }
    if (!Db.ready) {
        Box(
            Modifier.fillMaxSize().background(Color.White),
            contentAlignment = Alignment.Center,
        ) { CircularProgressIndicator(color = Brand) }
        return
    }
    if (Session.lockEnabled && !Session.unlocked) {
        LockScreen { Session.unlocked = true }
        return
    }
    CrashReportDialog()
    SaveErrorDialog()
    RefusalNotice()
    val nav = rememberNavController()
    fun strArgs(vararg names: String) = names.map { n ->
        navArgument(n) {
            type = NavType.StringType
            defaultValue = ""
        }
    }

    ReadableWidth {
        NavHost(nav, startDestination = "home") {
            composable("home") { HomeScreen(nav) }
            composable("itemEdit?id={id}", strArgs("id")) {
                ItemEditScreen(nav, it.arguments?.getString("id").orEmpty())
            }
            composable("itemDetail/{id}") { ItemDetailScreen(nav, it.arguments?.getString("id").orEmpty()) }
            composable("partyEdit?id={id}", strArgs("id")) {
                PartyEditScreen(nav, it.arguments?.getString("id").orEmpty())
            }
            composable("partyDetail/{id}") { PartyDetailScreen(nav, it.arguments?.getString("id").orEmpty()) }
            composable(
                "entryEdit?type={type}&id={id}&party={party}&item={item}&from={from}&bank={bank}",
                strArgs("type", "id", "party", "item", "from", "bank"),
            ) {
                val a = it.arguments
                EntryEditScreen(
                    nav,
                    typeName = a?.getString("type").orEmpty(),
                    editId = a?.getString("id").orEmpty(),
                    partyId = a?.getString("party").orEmpty(),
                    itemId = a?.getString("item").orEmpty(),
                    fromId = a?.getString("from").orEmpty(),
                    bankLineId = a?.getString("bank").orEmpty(),
                )
            }
            composable("entryView/{id}") { EntryViewScreen(nav, it.arguments?.getString("id").orEmpty()) }
            composable(Routes.LABELS) { LabelsScreen(nav) }
            composable(Routes.PRICE_LISTS) { PriceListsScreen(nav) }
            composable(Routes.ACTIVITY) { ActivityScreen(nav) }
            composable(Routes.ACCOUNTS) { AccountsScreen(nav) }
            composable(Routes.SYNC) { SyncScreen(nav) }
            composable(Routes.STORES) { StoresScreen(nav) }
            composable(Routes.CATEGORIES) { CategoriesScreen(nav) }
            composable(Routes.REPORTS) { ReportsScreen(nav) }
            composable("report/{key}") { ReportScreen(nav, it.arguments?.getString("key").orEmpty()) }
            composable(Routes.BUSINESS) { BusinessScreen(nav) }
            composable(Routes.COPY_ITEMS) { CopyItemsScreen(nav) }
            composable(Routes.CASH_BANK) { CashBankScreen(nav) }
            composable(Routes.STAFF) { StaffScreen(nav) }
            composable(Routes.CA_EXPORT) { CaExportScreen(nav) }
            composable("bankReco/{id}") { BankRecoScreen(nav, it.arguments?.getString("id").orEmpty()) }
        }
    }
}
