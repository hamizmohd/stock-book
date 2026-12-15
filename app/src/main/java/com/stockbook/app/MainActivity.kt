package com.stockbook.app

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.stockbook.app.data.AppContainer
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Pro
import com.stockbook.app.data.Role
import com.stockbook.app.data.Session
import com.stockbook.app.data.storage.ShopStorage
import com.stockbook.app.ui.*
import com.stockbook.app.util.PdfText

object Routes {
    fun itemEdit(id: String = "", barcode: String = "", name: String = "") =
        "itemEdit?id=$id&barcode=${android.net.Uri.encode(barcode)}&name=${android.net.Uri.encode(name)}"
    fun itemDetail(id: String) = "itemDetail/$id"
    fun unitFix(id: String) = "unitFix/$id"

    /** A party's form; a new one can start as [type] (a CUSTOMER or SUPPLIER name), e.g. from a purchase bill. */
    fun partyEdit(id: String = "", type: String = "") = "partyEdit?id=$id&type=$type"

    /** What the party form leaves for the screen below it: the id of the party it just added. */
    const val ADDED_PARTY = "addedParty"

    fun partyDetail(id: String) = "partyDetail/$id"
    fun entryEdit(
        type: String = "",
        id: String = "",
        party: String = "",
        item: String = "",
        from: String = "",
        bank: String = "",
    ) = "entryEdit?type=$type&id=$id&party=$party&item=$item&from=$from&bank=$bank&copy="

    /**
     * A new money entry of [type] with its accounts and category filled in, e.g. repaying a loan (a transfer from
     * the bank to the loan) or a fixed asset's depreciation (an expense from the asset).
     */
    fun moneyEntry(type: String, account: String, toAccount: String = "", category: String = "") =
        "entryEdit?type=$type&acc=$account&to=$toAccount&cat=${Uri.encode(category)}"

    /** A new bill of [type] filled in like bill [id] (not linked to it). */
    fun entryCopy(type: String, id: String) = "entryEdit?type=$type&id=&party=&item=&from=&bank=&copy=$id"

    /** Bill [id] put on hold ([com.stockbook.app.data.HeldBills]), picked up again in the bill form. */
    fun entryHeld(type: String, id: String) = "entryEdit?type=$type&id=&party=&item=&from=&bank=&copy=&held=$id"
    fun bankReco(accountId: String) = "bankReco/$accountId"
    fun entryView(id: String) = "entryView/$id"

    /** A staff member's month in Attendance & salary ([yearMonth] = yyyyMM). */
    fun staffPay(id: String, yearMonth: Int) = "staffPay/$id?ym=$yearMonth"
    fun report(key: String) = "report/$key"
    const val STORES = "stores"
    const val CATEGORIES = "categories"
    const val READY_ITEMS = "readyItems"
    const val REPORTS = "reports"
    const val BUSINESS = "business"
    const val SETUP = "setup"
    const val COPY_ITEMS = "copyItems"
    const val CASH_BANK = "cashBank"
    const val STAFF = "staff"
    const val CA_EXPORT = "caExport"
    const val LABELS = "labels"
    const val STOCK_COUNT = "stockCount"
    const val CUSTOM_FIELDS = "customFields"
    const val ATTENDANCE = "attendance"
    const val BUSINESSES = "businesses"
    const val CLOUD_BACKUP = "cloudBackup"
    const val CLOUD_RESTORE = "cloudRestore"
    const val PRICE_LISTS = "priceLists"
    const val ACTIVITY = "activity"
    const val ACCOUNTS = "accounts"
    const val SYNC = "sync"

    /** Settings → Stock Book Pro. */
    const val PRO = "pro"
}

/** FragmentActivity (a ComponentActivity) so the fingerprint prompt can attach to it. */
class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        PdfText.install(this)
        // Reads the shop (once per app start); the data file's key is locked by this phone's Keystore.
        container.startLoading()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
            navigationBarStyle = SystemBarStyle.light(android.graphics.Color.WHITE, android.graphics.Color.WHITE),
        )
        setContent {
            AppTheme {
                App()
                NoticeHost()
            }
        }
    }

    // Messages use the app's own bar only while the app is in front (not behind the barcode camera).
    override fun onResume() {
        super.onResume()
        container.notices.foreground = true
    }

    override fun onPause() {
        container.notices.foreground = false
        super.onPause()
    }

    // Leaving the app: make sure the last bill is on the disk before Android may stop the app, and plan a Drive copy
    // of the day's work (not when the screen only turns).
    override fun onStop() {
        super.onStop()
        container.finishSaving()
        if (!isChangingConfigurations) {
            container.cloud.afterClose()
            container.wentAway()
        }
    }

    // Back after a while away: the PIN is asked again, over the open screens ([AppContainer.cameBack]).
    override fun onStart() {
        super.onStart()
        container.cameBack()
        // A refund or a purchase on another phone of the same Google account shows when the app comes back.
        container.pro.refresh()
    }
}

/** Reads the shop's data from [storage] and shows it ([AppContainer.load]); any thread may call it. */
fun loadShop(app: Context, storage: ShopStorage) = app.container.load(storage)

@Composable
fun App() {
    val app = LocalContext.current.container
    val locked = app.lockedDir
    when {
        app.restoreRecoveryFailed -> {
            Box(Modifier.fillMaxSize().background(Surface2), contentAlignment = Alignment.Center) {
                androidx.compose.material3.Text(
                    com.stockbook.app.util.t(
                        "Restore recovery needs attention. Keep app data and backups; check free storage and restart the app.",
                    ),
                    modifier = Modifier.padding(24.dp),
                )
            }
        }

        locked != null -> DataUnlockScreen(locked)

        app.notEnoughMemory -> NotEnoughMemoryScreen { app.retryLoading() }

        !app.ready -> {
            Box(
                Modifier.fillMaxSize().background(Surface2),
                contentAlignment = Alignment.Center,
            ) { CircularProgressIndicator(color = Brand) }
        }

        app.needsPin -> LockScreen { app.unlocked() }

        else -> {
            if (app.awayLocked) AwayLock { app.unlockedAfterAway() }
            // Someone else unlocked after the app was away: everything starts again from Home.
            key(app.screensKey) { Screens(app) }
        }
    }
}

/** Everything behind the lock: the app's notices and dialogs and its screens. */
@Composable
private fun Screens(app: AppContainer) {
    if (app.restoring) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = {},
            properties = androidx.compose.ui.window.DialogProperties(
                dismissOnBackPress = false,
                dismissOnClickOutside = false,
            ),
        ) {
            CircularProgressIndicator(color = Brand)
        }
    }
    CrashReportDialog()
    ChangedCopyNotice()
    SaveErrorDialog()
    RefusalNotice()
    LoadNoticeDialog()
    MakingFileNotice()
    RemovedPhoneNotice()
    val nav = rememberNavController()
    val host = LocalContext.current.applicationContext as StockBookApp
    val firstRoute = remember {
        if (host.showFirstRunSetup && !app.settings.current.setupComplete && app.policy().role == Role.OWNER) {
            Routes.SETUP
        } else {
            "home"
        }
    }

    ReadableWidth {
        NavHost(nav, startDestination = firstRoute) {
            screen("home") { HomeScreen(nav) }
            screen(Routes.SETUP) { SetupScreen(nav) }
            screen("itemEdit?id={id}&barcode={barcode}&name={name}", strArgs("id", "barcode", "name")) {
                ItemEditScreen(
                    nav,
                    it.arguments?.getString("id").orEmpty(),
                    it.arguments?.getString("barcode").orEmpty(),
                    it.arguments?.getString("name").orEmpty(),
                )
            }
            screen("itemDetail/{id}") { ItemDetailScreen(nav, it.arguments?.getString("id").orEmpty()) }
            screen("unitFix/{id}") { UnitFixScreen(nav, it.arguments?.getString("id").orEmpty()) }
            screen("partyEdit?id={id}&type={type}", strArgs("id", "type")) {
                PartyEditScreen(nav, it.arguments?.getString("id").orEmpty(), it.arguments?.getString("type").orEmpty())
            }
            screen("partyDetail/{id}") { PartyDetailScreen(nav, it.arguments?.getString("id").orEmpty()) }
            entryEditRoute(nav)
            screen("entryView/{id}") { EntryViewScreen(nav, it.arguments?.getString("id").orEmpty()) }
            toolScreens(nav)
            screen(Routes.ACCOUNTS) { AccountsScreen(nav) }
            screen(Routes.SYNC) { SyncScreen(nav) }
            screen("staffDevices") { StaffDevicesScreen(nav) }
            screen("staffWorkspace") { StaffJoinScreen { nav.popBackStack() } }
            screen(Routes.STORES) { StoresScreen(nav) }
            screen(Routes.CATEGORIES) { CategoriesScreen(nav) }
            screen(Routes.READY_ITEMS) { ReadyListScreen(nav) }
            screen(Routes.REPORTS) { ReportsScreen(nav) }
            screen("report/{key}") {
                val key = it.arguments?.getString("key").orEmpty()
                // The free reports open for everyone; the advanced ones need Pro (docs/FREE_PRO.md).
                ProRoute(Pro.ofReport(key)) { ReportScreen(nav, key) }
            }
            screen(Routes.PRO) { ProScreen(nav) }
            screen(Routes.BUSINESS) { BusinessScreen(nav) }
            screen(Routes.COPY_ITEMS) { CopyItemsScreen(nav) }
            screen(Routes.CASH_BANK) { CashBankScreen(nav) }
            screen(Routes.STAFF) { StaffScreen(nav) }
            screen(Routes.CA_EXPORT) { CaExportScreen(nav) }
            screen("bankReco/{id}") { BankRecoScreen(nav, it.arguments?.getString("id").orEmpty()) }
        }
    }
}

/**
 * Every screen of the app. A screen that belongs to Stock Book Pro ([Pro.ofRoute]) shows the Pro offer instead while
 * the phone has no Pro, so no menu, link or old shortcut can open it (docs/FREE_PRO.md). Screens are added only here.
 */
private fun androidx.navigation.NavGraphBuilder.screen(
    route: String,
    arguments: List<androidx.navigation.NamedNavArgument> = emptyList(),
    content: @Composable (androidx.navigation.NavBackStackEntry) -> Unit,
) {
    val feature = Pro.ofRoute(route)
    composable(route, arguments) { entry -> ProRoute(feature) { content(entry) } }
}

/** Optional text arguments of a route ("" when the link leaves them out). */
private fun strArgs(vararg names: String) = names.map { n ->
    navArgument(n) {
        type = NavType.StringType
        defaultValue = ""
    }
}

/** The bill / entry form: new, edit, copy, from a bank line, or a money entry with its accounts filled in. */
private fun androidx.navigation.NavGraphBuilder.entryEditRoute(nav: androidx.navigation.NavHostController) {
    screen(
        "entryEdit?type={type}&id={id}&party={party}&item={item}&from={from}&bank={bank}&copy={copy}" +
            "&acc={acc}&to={to}&cat={cat}&held={held}",
        strArgs("type", "id", "party", "item", "from", "bank", "copy", "acc", "to", "cat", "held"),
    ) {
        val a = it.arguments
        // A new order, challan, store transfer or cash/bank transfer needs Pro; saved ones open and print without it.
        val newType = a?.getString("type").orEmpty().takeIf { a?.getString("id").isNullOrEmpty() }
        val feature = newType?.let { name ->
            EntryType.entries.firstOrNull { e -> e.name == name }
        }?.let(Pro::ofEntryType)
        ProRoute(feature) {
            EntryEditScreen(
                nav,
                typeName = a?.getString("type").orEmpty(),
                editId = a?.getString("id").orEmpty(),
                partyId = a?.getString("party").orEmpty(),
                itemId = a?.getString("item").orEmpty(),
                fromId = a?.getString("from").orEmpty(),
                bankLineId = a?.getString("bank").orEmpty(),
                copyId = a?.getString("copy").orEmpty(),
                heldId = a?.getString("held").orEmpty(),
                preset = MoneyPreset(
                    a?.getString("acc").orEmpty(),
                    a?.getString("to").orEmpty(),
                    a?.getString("cat").orEmpty(),
                ),
            )
        }
    }
}

/** The tool and settings screens reached from menus: labels, stock count, fields, staff pay, businesses, lists. */
private fun androidx.navigation.NavGraphBuilder.toolScreens(nav: androidx.navigation.NavHostController) {
    screen(Routes.LABELS) { LabelsScreen(nav) }
    screen(Routes.STOCK_COUNT) { StockCountScreen(nav) }
    screen(Routes.CUSTOM_FIELDS) { CustomFieldsScreen(nav) }
    screen(Routes.ATTENDANCE) { AttendanceScreen(nav) }
    screen("staffPay/{id}?ym={ym}", strArgs("ym")) {
        StaffPayScreen(
            nav,
            it.arguments?.getString("id").orEmpty(),
            it.arguments?.getString("ym")?.toIntOrNull() ?: 0,
        )
    }
    screen(Routes.BUSINESSES) { BusinessesScreen(nav) }
    screen(Routes.CLOUD_BACKUP) { CloudBackupScreen(nav) }
    screen(Routes.CLOUD_RESTORE) { CloudRestoreScreen(nav) }
    screen(Routes.PRICE_LISTS) { PriceListsScreen(nav) }
    screen(Routes.ACTIVITY) { ActivityScreen(nav) }
}
