package com.stockbook.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.stockbook.app.container
import com.stockbook.app.data.AccountType
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Item
import com.stockbook.app.data.Paise
import com.stockbook.app.data.PartyType
import com.stockbook.app.data.Role
import com.stockbook.app.data.ledger.Batch
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.repo.SettingsRepository
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.util.Period
import com.stockbook.app.util.startOfDay
import com.stockbook.app.util.t

/** Today's figures on the home screen's ledger card. */
data class TodayFigures(
    /** This store's sales today, less returns. */
    val sales: Double,
    val bills: Int,
    /** Money in and out today, all stores and accounts (transfers between accounts left out). */
    val moneyIn: Double,
    val moneyOut: Double,
    val cashInHand: Double,
)

/** Which of the getting-started steps are done. */
data class SetupProgress(
    val shopDetails: Boolean,
    val item: Boolean,
    val party: Boolean,
    val sale: Boolean,
    /** The app asks for a PIN when it opens. */
    val lock: Boolean = false,
    /** A copy of the shop has left the phone, or one will by itself (Google Drive or a backup folder). */
    val backup: Boolean = false,
) {
    val allDone get() = shopDetails && item && party && sale && lock && backup
}

/**
 * The home screen and its Stock tab: the dashboard figures, today's card, what needs attention, the getting-started
 * steps, the greeting, and what this person may do. The home screen's pieces share this one ViewModel
 * ([homeViewModel]).
 */
class HomeViewModel(
    val shop: ShopQueries,
    private val settings: SettingsRepository,
    private val policy: () -> AccessPolicy,
) : ViewModel() {
    /** Keeps the last completed Home summary across tab changes until shop data or the period changes. */
    internal var homeCache: HomeCache? = null

    /** What the logged-in person may do. */
    val access: AccessPolicy get() = policy()

    val isOwner: Boolean get() = policy().role == Role.OWNER
    val canCreateAny: Boolean get() = policy().role != Role.VIEWER

    val businessName: String get() = shop.settings.businessName
    val storeName: String get() = t(shop.currentStore.name)
    val multiStore: Boolean get() = shop.stores.size > 1
    val hideGettingStarted: Boolean get() = shop.settings.hideGettingStarted

    /** The owner's first name for the greeting, or "". */
    val ownerFirstName: String get() = shop.settings.ownerName.trim().substringBefore(' ')

    /** The Stock tab's figures for [range]. */
    internal fun dashboard(range: LongRange): Dashboard = dashboard(shop, range)

    fun today(): TodayFigures {
        val today = Period.TODAY.range()
        val todays = shop.entries.filter { it.date in today }
        val storeToday = todays.filter { it.storeId == shop.storeId }
        return TodayFigures(
            sales = storeToday.filter { it.type == EntryType.SALE }.sumOf { it.billTotal.rupees() } -
                storeToday.filter { it.type == EntryType.SALES_RETURN }.sumOf { it.billTotal.rupees() },
            bills = storeToday.count { it.type == EntryType.SALE },
            moneyIn = todays.filter { it.type != EntryType.CONTRA && it.cashDelta > Paise.ZERO }
                .sumOf { it.cashDelta.rupees() },
            moneyOut = -todays.filter { it.type != EntryType.CONTRA && it.cashDelta < Paise.ZERO }
                .sumOf { it.cashDelta.rupees() },
            cashInHand = shop.accounts.filter { it.type == AccountType.CASH }.sumOf { shop.accountBalance(it) },
        )
    }

    /** Unpaid bills past their due date, for people who may see money; empty for others. */
    fun overdue(): List<Pair<Entry, Double>> = overdueBills(shop, policy())

    /** Batches in this store that expire within [days] days (expired ones included). */
    fun expiring(days: Int = 30): List<Pair<Item, Batch>> = shop.expiringBatches(days)

    /** The getting-started steps done so far; [driveOn] when Google Drive backup is turned on. */
    fun setup(driveOn: Boolean = false): SetupProgress {
        val s = shop.settings
        return SetupProgress(
            s.businessName.isNotBlank(),
            shop.items.isNotEmpty(),
            shop.parties.isNotEmpty(),
            shop.entries.any { it.type == EntryType.SALE },
            lock = s.pin.isNotEmpty(),
            backup = driveOn || s.backupFolder.isNotBlank() || s.lastSafeBackup > 0,
        )
    }

    fun hideGettingStarted() = settings.update { it.copy(hideGettingStarted = true) }

    fun findByBarcode(code: String): Item? = shop.storeItems().firstOrNull { it.barcode == code }

    fun categoryName(id: String?): String? = shop.category(id)?.name
}

/** Customers' unpaid bills past their due date, for [policy]s that may see money; empty for others. */
internal fun overdueBills(shop: ShopQueries, policy: AccessPolicy): List<Pair<Entry, Double>> {
    if (!policy.canSeeMoney) return emptyList()
    val now = shop.now()
    return shop.parties.filter { it.type == PartyType.CUSTOMER }.flatMap { p ->
        shop.outstandingBills(p).filter { (b, _) -> b.dueDate in 1 until startOfDay(now) }
    }
}

/** The home screen's ViewModel; every piece of the home screen gets the same one. */
@Composable
fun homeViewModel(): HomeViewModel {
    val app = LocalContext.current.container
    return viewModel { HomeViewModel(app.shop, app.settings, app.policy) }
}
