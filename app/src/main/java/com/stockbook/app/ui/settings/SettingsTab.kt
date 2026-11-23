@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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

@Composable
fun SettingsTab(nav: NavController) {
    val vm = settingsViewModel()
    if (!vm.access.canSettings) {
        StaffSettingsTab()
        return
    }
    val ctx = LocalContext.current
    val s = vm.settings
    val notifyPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        vm.update { it.copy(lowStockAlert = ok) }
        if (!ok) toast(ctx, t("Allow notifications in phone settings to get low stock alerts"))
    }
    var currencyDlg by remember { mutableStateOf(false) }
    var langDlg by remember { mutableStateOf(false) }
    var pinDlg by remember { mutableStateOf(false) }
    var restoreBytes by remember { mutableStateOf<ByteArray?>(null) }
    var backupPwDlg by remember { mutableStateOf(false) }
    var printerDlg by remember { mutableStateOf(false) }
    var autoList by remember { mutableStateOf(false) }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching {
            ctx.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        vm.update { it.copy(backupFolder = uri.toString(), autoBackup = true) }
        makeInBackground(ctx, { AutoBackup.runNow(ctx.container.backup, ctx) }) { err ->
            toast(ctx, err ?: "Backup folder set. Backed up now.")
        }
    }

    val backupLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            uri ?: return@rememberLauncherForActivityResult
            // Zipping a year of data takes a while: off the main thread. A failure says what went wrong.
            makeInBackground(ctx, {
                runCatching {
                    ctx.contentResolver.openOutputStream(uri)?.use {
                        it.write(AutoBackup.fullZip(ctx.container.backup))
                    }
                }
            }) { r ->
                r.onSuccess { toast(ctx, t("Full backup saved")) }
                    .onFailure { toast(ctx, t("Backup failed: {0}", it.message ?: "")) }
            }
        }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } }
            .onSuccess { restoreBytes = it }.onFailure { toast(ctx, t("Could not read file")) }
    }

    var search by rememberSaveable { mutableStateOf("") }
    CompositionLocalProvider(LocalSettingsSearch provides search.trim()) {
        LazyColumn(Modifier.fillMaxSize().background(Color.White)) {
            item {
                SearchBox(search, {
                    search = it
                }, t("Search settings"), Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp))
            }
            if (search.isBlank()) {
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(12.dp).softCard(20)
                            .clickable { nav.navigate(Routes.BUSINESS) }.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(54.dp).background(Brand, CircleShape), contentAlignment = Alignment.Center) {
                            Text(
                                s.businessName.ifBlank {
                                    "B"
                                }.take(1).uppercase(),
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 22.sp,
                            )
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                s.businessName.ifBlank {
                                    t("Add business name")
                                },
                                fontWeight = FontWeight.Bold,
                                fontSize = 17.sp,
                            )
                            Text(
                                listOf(
                                    s.ownerName,
                                    s.phone,
                                ).filter {
                                    it.isNotBlank()
                                }.joinToString(" • ").ifBlank { t("Tap to add your business details for bills") },
                                color = TextMuted,
                                fontSize = 13.sp,
                            )
                        }
                        Icon(Icons.Default.ChevronRight, null, tint = TextMuted)
                    }
                }
            }
            item { SectionTitle(t("Business")) }
            item {
                SettingRow(
                    Icons.Default.Store,
                    t(
                        "Manage Stores / Godowns",
                    ),
                    tn(vm.shop.stores.size, "{0} store", "{0} stores"),
                    {
                        nav.navigate(Routes.STORES)
                    },
                )
            }
            item {
                SettingRow(
                    Icons.Default.Category,
                    t(
                        "Manage Categories",
                    ),
                    tn(vm.shop.categories.size, "{0} category", "{0} categories"),
                    {
                        nav.navigate(Routes.CATEGORIES)
                    },
                )
            }
            item {
                SettingRow(
                    Icons.Default.AccountBalanceWallet,
                    t("Cash & Bank"),
                    t("Cash in hand, bank accounts, expenses, transfers"),
                    { nav.navigate(Routes.CASH_BANK) },
                )
            }
            item {
                val staffSummary = if (vm.shop.staff.isEmpty()) {
                    t("Give each staff member their own PIN and role")
                } else {
                    tn(
                        vm.shop.staff.size,
                        "{0} staff member · own PIN and role",
                        "{0} staff · each with own PIN and role",
                    )
                }
                SettingRow(Icons.Default.Group, t("Staff & Roles"), staffSummary, { nav.navigate(Routes.STAFF) })
            }
            item {
                SettingRow(
                    Icons.Default.Assessment,
                    t(
                        "Reports",
                    ),
                    t("Stock, sales, profit, party & day book reports"),
                    {
                        nav.navigate(Routes.REPORTS)
                    },
                )
            }
            if (vm.access.canSeeReports) {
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
            if (vm.access.canManageItems) {
                item {
                    SettingRow(Icons.Default.Sell, t("Price lists"), t("Special rates for some customers"), {
                        nav.navigate(Routes.PRICE_LISTS)
                    })
                }
            }
            if (vm.access.canSettings) {
                item {
                    SettingRow(
                        Icons.Default.Wifi,
                        t("Sync shop phones"),
                        t("Use Stock Book on 2 or more phones on the same Wi-Fi"),
                        { nav.navigate(Routes.SYNC) },
                    )
                }
            }
            item {
                SettingRow(
                    Icons.AutoMirrored.Filled.ReceiptLong,
                    t(
                        "Bill Settings",
                    ),
                    t("Business details, bank / UPI and footer on bills"),
                    {
                        nav.navigate(Routes.BUSINESS)
                    },
                )
            }
            item {
                HorizontalDivider()
                SectionTitle(t("App Settings"))
            }
            item {
                SettingRow(
                    Icons.Default.Language,
                    t("Language"),
                    (
                        LANGUAGES.firstOrNull { it.first == s.language }
                            ?: LANGUAGES.first()
                        ).second,
                    { langDlg = true },
                )
            }
            item { SettingRow(Icons.Default.CurrencyRupee, t("Currency"), s.currency, { currencyDlg = true }) }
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
                    Icons.Default.Block,
                    t("Block negative stock"),
                    t("Don't allow stock out more than available"),
                    { vm.update { it.copy(blockNegativeStock = !it.blockNegativeStock) } },
                ) {
                    Switch(s.blockNegativeStock, { v -> vm.update { it.copy(blockNegativeStock = v) } })
                }
            }
            item {
                SettingRow(
                    Icons.Default.NotificationsActive,
                    t(
                        "Low stock alerts",
                    ),
                    t("Phone notification when an item runs low"),
                    {
                        // canNotify() is always true before Android 13, so the permission is only asked for where it exists.
                        if (!s.lowStockAlert && !canNotify(ctx)) {
                            notifyPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            vm.update { it.copy(lowStockAlert = !it.lowStockAlert) }
                        }
                    },
                ) {
                    Switch(s.lowStockAlert && canNotify(ctx), { v ->
                        if (v && !canNotify(ctx)) {
                            notifyPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            vm.update { it.copy(lowStockAlert = v) }
                        }
                    })
                }
            }
            item {
                SettingRow(
                    Icons.Default.QrCode2,
                    t("UPI QR code on bills"),
                    if (s.upi.isBlank()) "Add your UPI ID in Bill Settings first" else "Customers scan to pay ${s.upi}",
                    { vm.update { it.copy(showQrOnBill = !it.showQrOnBill) } },
                ) {
                    Switch(s.showQrOnBill, { v -> vm.update { it.copy(showQrOnBill = v) } })
                }
            }
            item {
                SettingRow(Icons.Default.Lock, t("App Lock (PIN)"), if (s.pin.isEmpty()) "Off" else "On", {
                    pinDlg =
                        true
                })
            }
            if (s.pin.isNotEmpty() && biometricAvailable(ctx)) {
                item {
                    SettingRow(
                        Icons.Default.Fingerprint,
                        t("Unlock with fingerprint"),
                        t("Owner can unlock with fingerprint instead of PIN"),
                        { vm.update { it.copy(bioUnlock = !it.bioUnlock) } },
                    ) {
                        Switch(s.bioUnlock, { v -> vm.update { it.copy(bioUnlock = v) } })
                    }
                }
            }
            if (vm.lockEnabled) {
                item {
                    SettingRow(
                        Icons.AutoMirrored.Filled.Logout,
                        t(
                            "Lock app now",
                        ),
                        t("Ask for PIN again (switch user)"),
                        {
                            vm.lock()
                        },
                    )
                }
            }
            item {
                SettingRow(
                    Icons.Default.Print,
                    t("Thermal Printer"),
                    if (s.printerAddress.isBlank()) {
                        "Bluetooth 58 mm / 80 mm receipt printer"
                    } else {
                        "${s.printerName} · ${if (s.printerChars >= 48) "80 mm" else "58 mm"}"
                    },
                    { printerDlg = true },
                )
            }
            item {
                HorizontalDivider()
                SectionTitle(t("Data Backup"))
            }
            item {
                SettingRow(
                    Icons.Default.Cloud,
                    t("Google Drive backup (automatic)"),
                    "Android copies Stock Book's data and photos to your Google account every day " +
                        "when phone backup is " +
                        "on (Settings → Google → Backup). " +
                        "On a new phone, sign in with the same Google account and install Stock Book to get it back.",
                    {
                        runCatching {
                            ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_SETTINGS))
                        }
                    },
                )
            }
            item {
                SettingRow(
                    Icons.Default.CloudSync,
                    t("Automatic daily backup"),
                    (
                        if (s.lastAutoBackup > 0) {
                            "Last: ${s.lastAutoBackup.dateTimeStr()}"
                        } else {
                            "Runs once a day when you open the app"
                        }
                        ) +
                        if (s.backupFolder.isNotBlank()) " · also to your folder" else "",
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
                        "Pick e.g. Download/StockBook so backups survive uninstall"
                    } else {
                        (s.backupFolder.toUri().lastPathSegment ?: "Folder chosen")
                    },
                    { folderPicker.launch(null) },
                )
            }
            item {
                SettingRow(
                    Icons.Default.History,
                    t(
                        "Restore automatic backup",
                    ),
                    t("Last 7 daily backups on this phone"),
                    {
                        autoList = true
                    },
                )
            }
            item {
                SettingRow(
                    Icons.Default.Backup,
                    t("Back up to Google Drive now"),
                    t("Full backup with photos. Choose Drive (or any folder) in the save screen"),
                    { backupLauncher.launch("StockBook_backup_${fileStamp()}.zip") },
                )
            }
            item {
                SettingRow(
                    Icons.Default.Share,
                    t(
                        "Share backup",
                    ),
                    t("Send the full backup to WhatsApp, Gmail, Drive…"),
                    {
                        shareFile(ctx, "application/zip", "Share backup") {
                            val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
                            val zip = AutoBackup.fullZip(ctx.container.backup)
                            File(dir, "StockBook_backup_${fileStamp()}.zip").apply { writeBytes(zip) }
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
                    { backupPwDlg = true },
                )
            }
            item {
                SettingRow(
                    Icons.Default.Restore,
                    t("Restore from backup"),
                    t("From Google Drive, Downloads or WhatsApp (.zip or .json)"),
                    { restoreLauncher.launch(arrayOf("*/*")) },
                )
            }
            item {
                HorizontalDivider()
                SectionTitle(t("Help"))
            }
            item {
                SettingRow(
                    Icons.Default.Feedback,
                    t(
                        "Send feedback",
                    ),
                    t("Report a problem or ask for a feature on WhatsApp or email"),
                    {
                        sendFeedback(ctx)
                    },
                )
            }
            item {
                SettingRow(
                    Icons.Default.Star,
                    t(
                        "Rate Stock Book",
                    ),
                    t("Tell other shop owners what you think on Play Store"),
                    {
                        rateApp(ctx)
                    },
                )
            }
            item {
                HorizontalDivider()
                Text(
                    t(
                        "Stock Book v{0} • Your data is on this phone and in your Google backup. Take regular backups.",
                        appVersion(ctx),
                    ),
                    fontSize = 12.sp,
                    color = TextMuted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                )
            }
        }
    }

    if (currencyDlg) {
        val options = listOf("₹", "$", "€", "£", "AED ", "SAR ", "Rs ", "৳", "Rp ", "RM ", "₦", "KSh ", "")
        PickerDialog(t("Select Currency"), options, { if (it.isEmpty()) "No symbol" else it.trim() }, onDismiss = {
            currencyDlg = false
        }) { c ->
            vm.update { it.copy(currency = c) }
        }
    }
    if (pinDlg) PinSetupDialog(onDismiss = { pinDlg = false })
    if (langDlg) {
        PickerDialog(t("Select Language"), LANGUAGES, { it.second }, onDismiss = { langDlg = false }) { l ->
            vm.update { it.copy(language = l.first) }
        }
    }
    if (printerDlg) PrinterDialog { printerDlg = false }
    if (autoList) {
        val files = AutoBackup.list(ctx)
        PickerDialog(
            t("Restore automatic backup"),
            files,
            {
                it.name.removePrefix("StockBook_auto_").removeSuffix(".json")
            },
            { "Saved ${it.lastModified().dateTimeStr()}" },
            onDismiss = { autoList = false },
        ) { f ->
            runCatching {
                f.readBytes()
            }.onSuccess { restoreBytes = it }.onFailure { toast(ctx, t("Could not read backup")) }
        }
    }
    if (backupPwDlg) BackupPasswordDialog { backupPwDlg = false }
    restoreBytes?.let { bytes ->
        if (BackupCrypto.isLocked(bytes)) {
            LockedRestoreDialog(bytes) { restoreBytes = null }
        } else {
            ConfirmDialog(
                t("Restore backup?"),
                t("All current data on this phone will be replaced by the backup. Take a backup first if unsure."),
                t("Restore"),
                onDismiss = { restoreBytes = null },
            ) {
                runCatching {
                    AutoBackup.restoreAny(ctx.container.backup, bytes)
                }.onSuccess {
                    toast(ctx, t("Data restored"))
                }.onFailure { toast(ctx, t("This is not a Stock Book backup file")) }
            }
        }
    }
}

/** What staff see on the Settings tab: who is logged in and a way to lock the app. */
@Composable
private fun StaffSettingsTab() {
    val vm = settingsViewModel()
    Column(
        Modifier.fillMaxSize().background(Color.White).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        InfoCard(Modifier.fillMaxWidth()) {
            Text(t("Logged in as"), fontSize = 13.sp, color = TextMuted)
            Text(vm.userName, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Text(vm.access.role.label, color = Brand, fontWeight = FontWeight.SemiBold)
            Text(vm.access.role.description, fontSize = 13.sp, color = TextMuted)
        }
        Button(onClick = { vm.lock() }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            Icon(Icons.AutoMirrored.Filled.Logout, null)
            Spacer(Modifier.width(8.dp))
            Text(t("Lock app / switch user"))
        }
        Text(t("Ask the owner for settings, reports or backup."), fontSize = 13.sp, color = TextMuted)
    }
}
