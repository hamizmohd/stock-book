@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import java.io.File

// The four groups of rows on the owner's Settings tab. SettingsTab keeps the dialogs and pickers; the rows open them
// through SettingsActions. Each row hides itself while a search doesn't match it (LocalSettingsSearch).

/** Owner-selected tools. Turning one off hides its shortcut and leaves every saved bill and setting intact. */
internal fun LazyListScope.featuresSection(vm: SettingsViewModel) {
    item { SectionTitle(t("Features")) }
    item {
        var showOptional by rememberSaveable { mutableStateOf(false) }
        // While searching, the tools are listed too, so a hidden tool is found by its own name; a search for the
        // "Optional tools" row itself lists every tool under it.
        val q = LocalSettingsSearch.current
        val searching = q.isNotBlank()
        val parentMatches = searching &&
            (t("Optional tools").contains(q, true) || t("Choose which extra tools appear").contains(q, true))
        SettingRow(
            Icons.Default.Tune,
            t("Simple mode"),
            t("Show everyday tools first; choose optional tools below"),
            { vm.update { it.copy(simpleMode = !it.simpleMode) } },
        ) {
            Switch(
                vm.settings.simpleMode,
                { value -> vm.update { it.copy(simpleMode = value) } },
                Modifier.semantics { contentDescription = t("Simple mode") },
            )
        }
        if (vm.settings.simpleMode) {
            SettingRow(
                Icons.Default.AddCircleOutline,
                t("Optional tools"),
                t("Choose which extra tools appear"),
                { showOptional = !showOptional },
            ) {
                if (!searching) Icon(if (showOptional) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
            }
        }
        if (vm.settings.simpleMode && (showOptional || searching)) {
            CompositionLocalProvider(LocalSettingsSearch provides if (parentMatches) "" else q) {
                OptionalTools(vm)
            }
        }
    }
}

/** The switches for the tools simple mode hides: each shows or hides one tool. */
@Composable
private fun OptionalTools(vm: SettingsViewModel) {
    listOf(
        Triple(
            ShopFeature.ORDERS,
            "Orders and quotes",
            "Create orders, quotations and delivery notes",
        ),
        Triple(ShopFeature.TRANSFERS, "Transfer to store", "Move stock to another store / godown"),
        Triple(
            ShopFeature.BANK_TRANSFERS,
            "Cash / Bank Transfer",
            "Deposit cash in bank, withdraw cash, move between accounts",
        ),
        Triple(
            ShopFeature.ACCOUNTING,
            "Accounts",
            "Ledgers, trial balance, balance sheet",
        ),
        Triple(ShopFeature.PRICE_LISTS, "Price lists", "Special rates for some customers"),
        Triple(ShopFeature.STAFF, "Staff & roles", "Give each staff member their own PIN and role"),
        Triple(
            ShopFeature.CUSTOM_FIELDS,
            "Custom fields",
            "Your own fields for items, parties and bills",
        ),
        Triple(ShopFeature.STORES, "Manage stores / godowns", "Move stock to another store / godown"),
    ).forEach { (key, label, hint) ->
        val enabled = vm.settings.showsFeature(key)
        SettingRow(Icons.Default.AddCircleOutline, t(label), t(hint), {
            vm.update { it.copy(enabledFeatures = it.enabledFeatures.toggle(key)) }
        }) {
            Switch(
                enabled,
                { value -> vm.update { it.copy(enabledFeatures = it.enabledFeatures.change(key, value)) } },
                Modifier.semantics { contentDescription = t(label) },
            )
        }
    }
}

private fun Set<String>.toggle(value: String): Set<String> = change(value, value !in this)

private fun Set<String>.change(value: String, enabled: Boolean): Set<String> =
    if (enabled) this + value else this - value

/** The shop's own set-up: bills, stores, categories, fields, price lists and other businesses. */
internal fun LazyListScope.businessSection(vm: SettingsViewModel, nav: NavController, gate: OwnerGate) {
    item { SectionTitle(t("Business")) }
    item {
        SettingRow(
            Icons.AutoMirrored.Filled.ReceiptLong,
            t("Bill Settings"),
            t("Business details, bank / UPI and footer on bills"),
            {
                nav.navigate(Routes.BUSINESS)
            },
        )
    }
    if (vm.settings.showsFeature(ShopFeature.STORES)) {
        item {
            SettingRow(
                Icons.Default.Store,
                t("Manage stores / godowns"),
                tn(vm.shop.stores.size, "{0} store", "{0} stores"),
                {
                    nav.navigate(Routes.STORES)
                },
            )
        }
    }
    item {
        SettingRow(
            Icons.Default.Category,
            t("Manage categories"),
            tn(vm.shop.categories.size, "{0} category", "{0} categories"),
            {
                nav.navigate(Routes.CATEGORIES)
            },
        )
    }
    if (vm.settings.showsFeature(ShopFeature.CUSTOM_FIELDS)) {
        item {
            val n = vm.settings.customFields.size
            SettingRow(
                Icons.Default.PlaylistAdd,
                t("Custom fields"),
                if (n == 0) t("Your own fields for items, parties and bills") else tn(n, "{0} field", "{0} fields"),
                { gate.then { nav.navigate(Routes.CUSTOM_FIELDS) } },
            )
        }
    }
    if (vm.access.canManageItems && vm.settings.showsFeature(ShopFeature.PRICE_LISTS)) {
        item {
            SettingRow(Icons.Default.Sell, t("Price lists"), t("Special rates for some customers"), {
                nav.navigate(Routes.PRICE_LISTS)
            })
        }
    }
    // Several businesses in one app (not on a staff phone, which belongs to one shop).
    if (!vm.isStaffPhone) {
        item {
            SettingRow(
                Icons.Default.Storefront,
                t("Businesses"),
                t("Add or open another business on this phone"),
                { gate.then { nav.navigate(Routes.BUSINESSES) } },
            )
        }
    }
    moneySection(vm, nav, gate)
}

/** Cash and bank accounts and staff; then reports, the books and the activity log; then the shop's other phones. */
private fun LazyListScope.moneySection(vm: SettingsViewModel, nav: NavController, gate: OwnerGate) {
    item { SectionTitle(t("Money & staff")) }
    item {
        SettingRow(
            Icons.Default.AccountBalanceWallet,
            t("Cash & Bank"),
            t("Cash in hand, bank accounts, expenses, transfers"),
            { nav.navigate(Routes.CASH_BANK) },
        )
    }
    if (vm.settings.showsFeature(ShopFeature.STAFF)) {
        item {
            val users = vm.shop.staff.count { it.usesApp }
            val staffSummary = if (users == 0) {
                t("Give each staff member their own PIN and role")
            } else {
                tn(users, "{0} staff member · own PIN and role", "{0} staff · each with own PIN and role")
            }
            SettingRow(Icons.Default.Group, t("Staff & roles"), staffSummary, {
                gate.then { nav.navigate(Routes.STAFF) }
            })
        }
    }
    if (vm.settings.showsFeature(ShopFeature.STAFF)) {
        item {
            SettingRow(
                Icons.Default.EventAvailable,
                t("Attendance & salary"),
                t("Mark attendance, pay salary and advances"),
                { nav.navigate(Routes.ATTENDANCE) },
            )
        }
    }
    daySummarySection(vm, gate)
    item { SectionTitle(t("Reports & records")) }
    item {
        SettingRow(
            Icons.Default.Assessment,
            t("Reports"),
            t("Stock, sales, profit, party & day book reports"),
            {
                nav.navigate(Routes.REPORTS)
            },
        )
    }
    if (vm.access.canSeeReports && vm.settings.showsFeature(ShopFeature.ACCOUNTING)) {
        item {
            SettingRow(
                Icons.AutoMirrored.Filled.MenuBook,
                t("Accounts"),
                t("Ledgers, trial balance, balance sheet"),
                { nav.navigate(Routes.ACCOUNTS) },
            )
        }
    }
    if (vm.access.canDelete) {
        item {
            SettingRow(
                Icons.Default.History,
                t("Activity log & recycle bin"),
                t("Who added, changed or deleted bills; restore deleted bills"),
                { nav.navigate(Routes.ACTIVITY) },
            )
        }
    }
    if (vm.access.canSettings) {
        item { SectionTitle(t("Phones")) }
    }
    if (vm.access.canSettings) {
        item {
            SettingRow(
                Icons.Default.Wifi,
                t("Sync shop phones"),
                t("Use Stock Book on 2 or more phones on the same Wi-Fi"),
                { gate.then { nav.navigate(Routes.SYNC) } },
            )
        }
    }
}

/** How bills and stock behave: past dates, remarks, scanning, negative stock, alerts and the UPI QR code. */
internal fun LazyListScope.appSection(vm: SettingsViewModel, ctx: Context, a: SettingsActions) {
    val s = vm.settings
    item {
        HorizontalDivider()
        SectionTitle(t("Bills & stock"))
    }
    item {
        SettingRow(
            Icons.Default.DateRange,
            t("Back-date entry"),
            t("Allow entries with past dates"),
            { vm.update { it.copy(allowBackDate = !it.allowBackDate) } },
        ) {
            Switch(s.allowBackDate, { v -> vm.update { it.copy(allowBackDate = v) } })
        }
    }
    item {
        SettingRow(Icons.AutoMirrored.Filled.Notes, t("Remark field"), t("Show remark / note on entries"), {
            vm.update { it.copy(showRemark = !it.showRemark) }
        }) {
            Switch(s.showRemark, { v -> vm.update { it.copy(showRemark = v) } })
        }
    }
    item {
        SettingRow(
            Icons.Default.QrCodeScanner,
            t("Ask quantity after each scan"),
            t("Scanning on a bill asks how many to add; off: each scan adds one"),
            { vm.update { it.copy(scanAskQty = !it.scanAskQty) } },
        ) {
            Switch(s.scanAskQty, { v -> vm.update { it.copy(scanAskQty = v) } })
        }
    }
    item {
        SettingRow(
            Icons.Default.Percent,
            t("TDS / TCS on bills"),
            t("For traders with turnover over ₹10 crore, or selling scrap or liquor"),
            { vm.update { it.copy(taxAtSource = !it.taxAtSource) } },
        ) {
            Switch(s.taxAtSource, { v -> vm.update { it.copy(taxAtSource = v) } })
        }
    }
    item {
        SettingRow(
            Icons.Default.Block,
            t("Block negative stock"),
            t("Don't allow stock out more than available"),
            { vm.update { it.copy(blockNegativeStock = !it.blockNegativeStock) } },
        ) {
            Switch(s.blockNegativeStock, { v -> vm.update { it.copy(blockNegativeStock = v) } })
        }
    }
    lowStockAlertRow(vm, ctx, a)
    item {
        SettingRow(
            Icons.Default.QrCode2,
            t("UPI QR code on bills"),
            if (s.upi.isBlank()) t("Add your UPI ID in Bill Settings first") else t("Customers scan to pay {0}", s.upi),
            { vm.update { it.copy(showQrOnBill = !it.showQrOnBill) } },
        ) {
            Switch(s.showQrOnBill, { v -> vm.update { it.copy(showQrOnBill = v) } })
        }
    }
    securitySection(vm, ctx, a)
}

/** Low stock alerts, asking for the notification permission first where Android has one. */
private fun LazyListScope.lowStockAlertRow(vm: SettingsViewModel, ctx: Context, a: SettingsActions) {
    val s = vm.settings
    item {
        SettingRow(
            Icons.Default.NotificationsActive,
            t("Low stock alerts"),
            t("Phone notification when an item runs low"),
            {
                // canNotify() is always true before Android 13, so the permission is only asked for where it exists.
                if (!s.lowStockAlert && !canNotify(ctx)) {
                    a.app.askNotify()
                } else {
                    vm.update { it.copy(lowStockAlert = !it.lowStockAlert) }
                }
            },
        ) {
            Switch(s.lowStockAlert && canNotify(ctx), { v ->
                if (v && !canNotify(ctx)) {
                    a.app.askNotify()
                } else {
                    vm.update { it.copy(lowStockAlert = v) }
                }
            })
        }
    }
}

/** The app lock, fingerprint and switching user; then language, currency and the receipt printer. */
private fun LazyListScope.securitySection(vm: SettingsViewModel, ctx: Context, a: SettingsActions) {
    val s = vm.settings
    item { SectionTitle(t("Security")) }
    item {
        SettingRow(Icons.Default.Lock, t("App lock (PIN)"), t(if (s.pin.isEmpty()) "Off" else "On"), a.app.pin)
    }
    if (s.pin.isNotEmpty() && biometricAvailable(ctx)) {
        item {
            SettingRow(
                Icons.Default.Fingerprint,
                t("Unlock with fingerprint"),
                t("Owner can unlock with fingerprint instead of PIN"),
                {
                    if (s.bioUnlock) {
                        a.gate.then {
                            vm.update { it.copy(bioUnlock = false) }
                        }
                    } else {
                        vm.askFingerprint(a.gate)
                    }
                },
            ) {
                Switch(s.bioUnlock, { v ->
                    if (v) vm.askFingerprint(a.gate) else a.gate.then { vm.update { it.copy(bioUnlock = false) } }
                })
            }
        }
    }
    if (vm.lockEnabled) {
        item {
            SettingRow(
                Icons.AutoMirrored.Filled.Logout,
                t("Lock app now"),
                t("Ask for PIN again (switch user)"),
                {
                    vm.lock()
                },
            )
        }
    }
    item { SectionTitle(t("Language & printer")) }
    item {
        SettingRow(
            Icons.Default.Language,
            t("Language"),
            (
                LANGUAGES.firstOrNull { it.first == s.language }
                    ?: LANGUAGES.first()
                ).second,
            a.app.language,
        )
    }
    item { AppearanceRow(vm) }
    item { SettingRow(Icons.Default.CurrencyRupee, t("Currency"), s.currency, a.app.currency) }
    item {
        SettingRow(
            Icons.Default.Print,
            t("Thermal printer"),
            if (s.printerAddress.isBlank()) {
                t("Bluetooth 58 mm / 80 mm receipt printer")
            } else {
                "${s.printerName} · ${if (s.printerChars >= 48) "80 mm" else "58 mm"}"
            },
            a.app.printer,
        )
    }
}

/** F10: the day-end summary row, for people who may change settings. */
private fun LazyListScope.daySummarySection(vm: SettingsViewModel, gate: OwnerGate) {
    if (vm.access.canSettings) item { DaySummaryRow(vm, gate) }
}

/**
 * F10: where the day-end summary goes on WhatsApp, and when. Behind the owner check, so nobody at the counter can send
 * the shop's figures to another number.
 */
@Composable
private fun DaySummaryRow(vm: SettingsViewModel, gate: OwnerGate) {
    var open by remember { mutableStateOf(false) }
    val s = vm.settings
    SettingRow(
        Icons.Default.Summarize,
        t("Day-end summary on WhatsApp"),
        if (s.summaryPhone.isBlank()) {
            t("Get today's sales on WhatsApp at closing time")
        } else {
            t("To {0} after {1}", s.summaryPhone, closingHourLabel(s.closingHour))
        },
        { gate.then { open = true } },
    )
    if (open) DaySummaryDialog { open = false }
}

/** Light, dark or the phone's own choice (C17): this phone only (staff and synced phones keep their own). */
@Composable
private fun AppearanceRow(vm: SettingsViewModel) {
    var open by remember { mutableStateOf(false) }
    val looks = listOf("" to t("Follow phone"), THEME_LIGHT to t("Light"), THEME_DARK to t("Dark"))
    SettingRow(
        Icons.Default.DarkMode,
        t("Appearance"),
        looks.firstOrNull { it.first == vm.settings.theme }?.second ?: looks.first().second,
        { open = true },
    )
    if (open) {
        PickerDialog(t("Appearance"), looks, { it.second }, onDismiss = { open = false }) { l ->
            vm.update { it.copy(theme = l.first) }
        }
    }
}

/** Google backup, daily backups, backup folder and password, sharing and restoring. */
internal fun LazyListScope.backupSection(vm: SettingsViewModel, ctx: Context, a: SettingsActions) {
    val s = vm.settings
    item {
        HorizontalDivider()
        SectionTitle(t("Data backup"))
    }
    item { DriveBackupRow(a.backup.drive) }
    item {
        SettingRow(
            Icons.Default.CloudSync,
            t("Automatic daily backup"),
            when {
                s.phoneBackupFailedAt > 0 ->
                    t("Failed {0}: is the phone's storage full?", s.phoneBackupFailedAt.dateTimeStr())

                s.lastAutoBackup > 0 -> t("Last: {0}", s.lastAutoBackup.dateTimeStr())

                else -> t("Runs once a day when you open the app")
            } + if (s.backupFolder.isNotBlank()) " · " + t("also to your folder") else "",
            { vm.update { it.copy(autoBackup = !it.autoBackup) } },
        ) {
            Switch(s.autoBackup, { v -> vm.update { it.copy(autoBackup = v) } })
        }
    }
    item {
        SettingRow(
            Icons.Default.Folder,
            t("Choose backup folder"),
            if (s.backupFolder.isBlank()) {
                t("Pick e.g. Download/StockBook so backups survive uninstall")
            } else {
                folderSummary(s.backupFolder.toUri())
            },
            a.backup.chooseFolder,
        )
    }
    item {
        SettingRow(
            Icons.Default.History,
            t("Restore automatic backup"),
            t("Last 7 daily backups on this phone"),
            a.backup.auto,
        )
    }
    backupFileItems(ctx, s, a)
    item {
        SettingRow(
            Icons.Default.PhoneAndroid,
            t("Android's phone backup"),
            t(
                "Android can also copy the shop's data (not the photos) to your Google account. Tap to see if it is on.",
            ),
            { openPhoneBackup(ctx) },
        )
    }
}

/** Android's own backup page (Google's on most phones), or the phone's settings with a hint if it has none known. */
private fun openPhoneBackup(ctx: Context) {
    // The phone's settings app's backup page, then Google's: both open the same page on the Vivo test phone.
    val pages = listOf("com.android.settings.BACKUP_SETTINGS", "com.google.android.gms.backup.ACTION_BACKUP_SETTINGS")
    if (pages.any { runCatching { ctx.startActivity(android.content.Intent(it)) }.isSuccess }) return
    runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_SETTINGS)) }
    toast(ctx, t("Search for Backup in the phone's settings"))
}

/** Settings' first backup row: Google Drive backup, on or off, and how the last copy went. */
@Composable
private fun DriveBackupRow(open: () -> Unit) {
    val cloud = LocalContext.current.container.cloud
    val problem = cloud.state?.problem.orEmpty()
    val last = cloud.state?.lastCopy ?: 0L
    val sub = when {
        cloud.account.isBlank() -> t("Off: keep a copy in your Google Drive, ready for a new phone")
        problem.isNotEmpty() -> problemText(problem)
        last > 0 -> t("On · last safe copy {0}", last.dateTimeStr())
        else -> t("On · {0}", cloud.account)
    }
    SettingRow(Icons.Default.Cloud, t("Google Drive backup"), sub, open)
}

/** Backing up now, sharing a backup, the backup password and restoring from a file. */
private fun LazyListScope.backupFileItems(ctx: Context, s: Settings, a: SettingsActions) {
    item {
        SettingRow(
            Icons.Default.Backup,
            t("Save a backup file now"),
            t("Full backup with photos, to Drive or any folder you choose in the save screen"),
            a.backup.saveNow,
        )
    }
    item {
        SettingRow(
            Icons.Default.Share,
            t("Share backup"),
            t("Send the full backup to WhatsApp, Gmail, Drive…"),
            {
                a.gate.thenWithPin {
                    shareFile(ctx, "application/zip", t("Share backup")) {
                        val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
                        File(dir, "StockBook_backup_${fileStamp()}.zip").apply {
                            AutoBackup.fullZip(ctx.container.backup, outputStream())
                        }
                    }
                }
            },
        )
    }
    item {
        SettingRow(
            Icons.Default.Lock,
            t("Backup password"),
            if (s.backupKey.isNotBlank()) {
                t("On: a backup can be restored only with the password")
            } else {
                t("Off: anyone with a backup file can read it")
            },
            a.backup.password,
        )
    }
    item {
        SettingRow(
            Icons.Default.Restore,
            t("Restore from backup"),
            t("From Google Drive, Downloads or WhatsApp (.zip or .json)"),
            a.backup.restore,
        )
    }
}

/** Feedback, rating and the app version. */
internal fun LazyListScope.helpSection(ctx: Context) {
    item {
        HorizontalDivider()
        SectionTitle(t("Help"))
    }
    item {
        SettingRow(
            Icons.Default.Feedback,
            t("Send a problem report"),
            t("Report a problem or ask for a feature on WhatsApp or email"),
            {
                sendProblemReport(ctx)
            },
        )
    }
    if (fromPlayStore(ctx)) {
        item {
            SettingRow(
                Icons.Default.Star,
                t("Rate Stock Book"),
                t("Tell other shop owners what you think on Play Store"),
                { rateApp(ctx) },
            )
        }
    }
    item {
        HorizontalDivider()
        Text(
            t(
                "Stock Book v{0} • Your data is on this phone. Keep a verified backup off the phone.",
                appVersion(ctx),
            ),
            fontSize = 12.sp,
            color = TextMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(24.dp),
        )
    }
}

/**
 * The chosen backup folder and where it is (T7): a cloud folder counts as off the phone once the file is written
 * (the cloud app uploads it later); for an unknown place the app can't tell, so it keeps reminding.
 */
private fun folderSummary(uri: android.net.Uri): String {
    val name = uri.lastPathSegment ?: t("Folder chosen")
    return name + " · " + t(
        when (AutoBackup.placeOf(uri)) {
            AutoBackup.Place.OFF_PHONE -> "Off this phone (the cloud app uploads it)"
            AutoBackup.Place.ON_PHONE -> "On this phone: lost if the phone is lost"
            AutoBackup.Place.UNKNOWN -> "We can't tell whether this folder is off the phone"
        },
    )
}
