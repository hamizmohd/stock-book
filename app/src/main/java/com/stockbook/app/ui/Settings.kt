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
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import java.io.File

@Composable
fun SettingsTab(nav: NavController) {
    if (!Session.canSettings) {
        StaffSettingsTab()
        return
    }
    val ctx = LocalContext.current
    val s = Db.settings
    val notifyPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        Db.updateSettings { it.copy(lowStockAlert = ok) }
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
        Db.updateSettings { it.copy(backupFolder = uri.toString(), autoBackup = true) }
        toast(ctx, AutoBackup.runNow(Db, ctx) ?: "Backup folder set. Backed up now.")
    }

    val backupLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            uri ?: return@rememberLauncherForActivityResult
            runCatching { ctx.contentResolver.openOutputStream(uri)?.use { it.write(AutoBackup.fullZip(Db)) } }
                .onSuccess { toast(ctx, t("Full backup saved")) }.onFailure {
                    toast(
                        ctx,
                        t(
                            "Backup failed: {0}",
                            it.message ?: "",
                        ),
                    )
                }
        }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } }
            .onSuccess { restoreBytes = it }.onFailure { toast(ctx, t("Could not read file")) }
    }

    LazyColumn(Modifier.fillMaxSize().background(Color.White)) {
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
        item { SectionTitle(t("Business")) }
        item {
            SettingRow(
                Icons.Default.Store,
                t(
                    "Manage Stores / Godowns",
                ),
                tn(Db.stores.size, "{0} store", "{0} stores"),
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
                tn(Db.categories.size, "{0} category", "{0} categories"),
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
            val staffSummary = if (Db.staff.isEmpty()) {
                t("Give each staff member their own PIN and role")
            } else {
                tn(Db.staff.size, "{0} staff member · own PIN and role", "{0} staff · each with own PIN and role")
            }
            SettingRow(Icons.Default.Group, t("Staff & Roles"), staffSummary, { nav.navigate(Routes.STAFF) })
        }
        item {
            SettingRow(Icons.Default.Assessment, t("Reports"), t("Stock, sales, profit, party & day book reports"), {
                nav.navigate(Routes.REPORTS)
            })
        }
        if (Session.canSeeReports) {
            item {
                SettingRow(
                    Icons.AutoMirrored.Filled.MenuBook,
                    t("Accounts"),
                    t("Ledgers, trial balance, balance sheet"),
                    { nav.navigate(Routes.ACCOUNTS) },
                )
            }
        }
        if (Session.canDelete) {
            item {
                SettingRow(
                    Icons.Default.History,
                    t("Activity log & recycle bin"),
                    t("Who added, changed or deleted bills; restore deleted bills"),
                    { nav.navigate(Routes.ACTIVITY) },
                )
            }
        }
        if (Session.canManageItems) {
            item {
                SettingRow(Icons.Default.Sell, t("Price lists"), t("Special rates for some customers"), {
                    nav.navigate(Routes.PRICE_LISTS)
                })
            }
        }
        if (Session.canSettings) {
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
                { Db.updateSettings { it.copy(allowBackDate = !it.allowBackDate) } },
            ) {
                Switch(s.allowBackDate, { v -> Db.updateSettings { it.copy(allowBackDate = v) } })
            }
        }
        item {
            SettingRow(Icons.AutoMirrored.Filled.Notes, t("Remark field"), t("Show remark / note on entries"), {
                Db.updateSettings { it.copy(showRemark = !it.showRemark) }
            }) {
                Switch(s.showRemark, { v -> Db.updateSettings { it.copy(showRemark = v) } })
            }
        }
        item {
            SettingRow(
                Icons.Default.Block,
                t("Block negative stock"),
                t("Don't allow stock out more than available"),
                { Db.updateSettings { it.copy(blockNegativeStock = !it.blockNegativeStock) } },
            ) {
                Switch(s.blockNegativeStock, { v -> Db.updateSettings { it.copy(blockNegativeStock = v) } })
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
                        Db.updateSettings { it.copy(lowStockAlert = !it.lowStockAlert) }
                    }
                },
            ) {
                Switch(s.lowStockAlert && canNotify(ctx), { v ->
                    if (v && !canNotify(ctx)) {
                        notifyPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        Db.updateSettings { it.copy(lowStockAlert = v) }
                    }
                })
            }
        }
        item {
            SettingRow(
                Icons.Default.QrCode2,
                t("UPI QR code on bills"),
                if (s.upi.isBlank()) "Add your UPI ID in Bill Settings first" else "Customers scan to pay ${s.upi}",
                { Db.updateSettings { it.copy(showQrOnBill = !it.showQrOnBill) } },
            ) {
                Switch(s.showQrOnBill, { v -> Db.updateSettings { it.copy(showQrOnBill = v) } })
            }
        }
        item {
            SettingRow(Icons.Default.Lock, t("App Lock (PIN)"), if (s.pin.isEmpty()) "Off" else "On", { pinDlg = true })
        }
        if (s.pin.isNotEmpty() && biometricAvailable(ctx)) {
            item {
                SettingRow(
                    Icons.Default.Fingerprint,
                    t("Unlock with fingerprint"),
                    t("Owner can unlock with fingerprint instead of PIN"),
                    { Db.updateSettings { it.copy(bioUnlock = !it.bioUnlock) } },
                ) {
                    Switch(s.bioUnlock, { v -> Db.updateSettings { it.copy(bioUnlock = v) } })
                }
            }
        }
        if (Session.lockEnabled) {
            item {
                SettingRow(Icons.AutoMirrored.Filled.Logout, t("Lock app now"), t("Ask for PIN again (switch user)"), {
                    Session.lock()
                })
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
                "Android copies Stock Book's data and photos to your Google account every day when phone backup is " +
                    "on (Settings → Google → Backup). " +
                    "On a new phone, sign in with the same Google account and install Stock Book to get it back.",
                {
                    runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_SETTINGS)) }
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
                { Db.updateSettings { it.copy(autoBackup = !it.autoBackup) } },
            ) {
                Switch(s.autoBackup, { v -> Db.updateSettings { it.copy(autoBackup = v) } })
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
            SettingRow(Icons.Default.History, t("Restore automatic backup"), t("Last 7 daily backups on this phone"), {
                autoList = true
            })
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
            SettingRow(Icons.Default.Share, t("Share backup"), t("Send the full backup to WhatsApp, Gmail, Drive…"), {
                shareFile(ctx, "application/zip", "Share backup") {
                    val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
                    File(dir, "StockBook_backup_${fileStamp()}.zip").apply { writeBytes(AutoBackup.fullZip(Db)) }
                }
            })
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

    if (currencyDlg) {
        val options = listOf("₹", "$", "€", "£", "AED ", "SAR ", "Rs ", "৳", "Rp ", "RM ", "₦", "KSh ", "")
        PickerDialog(t("Select Currency"), options, { if (it.isEmpty()) "No symbol" else it.trim() }, onDismiss = {
            currencyDlg = false
        }) { c ->
            Db.updateSettings { it.copy(currency = c) }
        }
    }
    if (pinDlg) PinSetupDialog(onDismiss = { pinDlg = false })
    if (langDlg) {
        PickerDialog(t("Select Language"), LANGUAGES, { it.second }, onDismiss = { langDlg = false }) { l ->
            Db.updateSettings { it.copy(language = l.first) }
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
                    AutoBackup.restoreAny(Db, bytes)
                }.onSuccess {
                    toast(ctx, t("Data restored"))
                }.onFailure { toast(ctx, t("This is not a Stock Book backup file")) }
            }
        }
    }
}

@Composable
private fun PrinterDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    LaunchedEffect(Unit) { ThermalPrinter.permission?.let { if (!ThermalPrinter.hasPermission(ctx)) perm.launch(it) } }
    val devices = remember(refresh) { ThermalPrinter.paired(ctx) }
    val s = Db.settings
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color.White,
        shape = RoundedCornerShape(20.dp),
        title = { Text(t("Thermal Printer"), fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    t(
                        "Pair the printer in your phone's Bluetooth settings first (PIN is often 0000 or 1234), then choose it here.",
                    ),
                    fontSize = 13.sp,
                    color = TextMuted,
                )
                if (!ThermalPrinter.hasPermission(ctx)) {
                    TextButton(onClick = {
                        ThermalPrinter.permission?.let { perm.launch(it) }
                    }) { Text(t("Allow Bluetooth access")) }
                } else if (devices.isEmpty()) {
                    Text(t("No paired Bluetooth devices found"), color = OutRed, fontSize = 13.sp)
                }
                devices.forEach { d ->
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            Db.updateSettings { it.copy(printerAddress = d.address, printerName = d.name) }
                        }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(s.printerAddress == d.address, {
                            Db.updateSettings { it.copy(printerAddress = d.address, printerName = d.name) }
                        })
                        Column {
                            Text(d.name, fontWeight = FontWeight.Medium)
                            Text(d.address, fontSize = 11.sp, color = TextMuted)
                        }
                    }
                }
                Text(t("Paper width"), fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = s.printerChars < 48, onClick = {
                        Db.updateSettings { it.copy(printerChars = 32) }
                    }, label = { Text(t("58 mm (2 inch)")) })
                    FilterChip(selected = s.printerChars >= 48, onClick = {
                        Db.updateSettings { it.copy(printerChars = 48) }
                    }, label = { Text(t("80 mm (3 inch)")) })
                }
            }
        },
        confirmButton = {
            TextButton(enabled = s.printerAddress.isNotBlank(), onClick = {
                toast(ctx, t("Printing test…"))
                ThermalPrinter.send(Db.queries, ctx, ThermalPrinter.test(Db.queries)) { err ->
                    toast(
                        ctx,
                        err ?: "Test printed",
                    )
                }
            }) { Text(t("Test print")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Done")) } },
    )
}

/** What staff see on the Settings tab: who is logged in and a way to lock the app. */
@Composable
private fun StaffSettingsTab() {
    Column(
        Modifier.fillMaxSize().background(Color.White).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        InfoCard(Modifier.fillMaxWidth()) {
            Text(t("Logged in as"), fontSize = 13.sp, color = TextMuted)
            Text(Session.name, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Text(Session.role.label, color = Brand, fontWeight = FontWeight.SemiBold)
            Text(Session.role.description, fontSize = 13.sp, color = TextMuted)
        }
        Button(onClick = { Session.lock() }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            Icon(Icons.AutoMirrored.Filled.Logout, null)
            Spacer(Modifier.width(8.dp))
            Text(t("Lock app / switch user"))
        }
        Text(t("Ask the owner for settings, reports or backup."), fontSize = 13.sp, color = TextMuted)
    }
}

/** Sets, changes or removes the password that locks backup files. */
@Composable
private fun BackupPasswordDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val hasKey = Db.settings.backupKey.isNotBlank()
    var pw by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    val mismatch = again.isNotEmpty() && again != pw
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Backup password")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    t("New backups are locked with this password. Without it they can't be restored, so keep it safe."),
                    fontSize = 13.sp,
                )
                OutlinedTextField(
                    pw,
                    { pw = it },
                    label = { Text(t("Password (at least 6 characters)")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                )
                OutlinedTextField(
                    again,
                    { again = it },
                    label = { Text(t("Type it again")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    isError = mismatch,
                )
                if (mismatch) Text(t("Passwords don't match"), color = OutRed, fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(
                enabled = pw.length >= BackupCrypto.MIN_PASSWORD && pw == again,
                onClick = {
                    Db.updateSettings { it.copy(backupKey = BackupCrypto.newStoredKey(pw)) }
                    // The data file on this phone is encrypted too, under the same password (see Db.setDataEncryption).
                    Db.setDataEncryption(true)
                    toast(ctx, t("Backup password set"))
                    onDismiss()
                },
            ) { Text(t("Save")) }
        },
        dismissButton = {
            Row {
                if (hasKey) {
                    TextButton(onClick = {
                        Db.updateSettings { it.copy(backupKey = "") }
                        Db.setDataEncryption(false)
                        toast(ctx, t("Backup password removed"))
                        onDismiss()
                    }) { Text(t("Remove password")) }
                }
                TextButton(onClick = onDismiss) { Text(t("Cancel")) }
            }
        },
    )
}

/** Restoring a backup locked with a backup password: asks for it, and says plainly when it is wrong. */
@Composable
private fun LockedRestoreDialog(bytes: ByteArray, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var pw by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Restore backup?")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(t("All current data on this phone will be replaced by the backup. Take a backup first if unsure."))
                Text(t("This backup is locked. Type its backup password."), fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    pw,
                    {
                        pw = it
                        wrong = false
                    },
                    label = { Text(t("Backup password")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    isError = wrong,
                )
                if (wrong) Text(t("Wrong backup password"), color = OutRed, fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(enabled = pw.isNotEmpty(), onClick = {
                runCatching { AutoBackup.restoreAny(Db, bytes, pw) }
                    .onSuccess {
                        toast(ctx, t("Data restored"))
                        onDismiss()
                    }.onFailure { e ->
                        if (e is BackupCrypto.WrongPassword) {
                            wrong = true
                        } else {
                            toast(ctx, t("This is not a Stock Book backup file"))
                            onDismiss()
                        }
                    }
            }) { Text(t("Restore")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}

@Composable
private fun PinSetupDialog(onDismiss: () -> Unit) {
    val hasPin = Db.settings.pin.isNotEmpty()
    var pin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (hasPin) "App Lock" else "Set PIN Lock") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (hasPin) {
                        "Enter a new 4-digit PIN to change it, or remove the lock."
                    } else {
                        "The app will ask for this PIN every time it opens."
                    },
                )
                OutlinedTextField(
                    pin,
                    {
                        if (it.length <= 4 && it.all(Char::isDigit)) {
                            pin = it
                        }
                    },
                    label = { Text(t("New PIN")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                )
                OutlinedTextField(
                    confirm,
                    {
                        if (it.length <= 4 && it.all(Char::isDigit)) {
                            confirm = it
                        }
                    },
                    label = { Text(t("Confirm PIN")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = pin.length == 4 && pin == confirm,
                onClick = {
                    Db.updateSettings { it.copy(pin = Pins.hash(pin)) }
                    onDismiss()
                },
            ) { Text(t("Save PIN")) }
        },
        dismissButton = {
            Row {
                if (hasPin && Db.staff.isEmpty()) {
                    TextButton(onClick = {
                        Db.updateSettings {
                            it.copy(
                                pin = "",
                                bioUnlock = false,
                            )
                        }
                        onDismiss()
                    }) { Text(t("Remove lock"), color = OutRed) }
                }
                TextButton(onClick = onDismiss) { Text(t("Cancel")) }
            }
        },
    )
}
