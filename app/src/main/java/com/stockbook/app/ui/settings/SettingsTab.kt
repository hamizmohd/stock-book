@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.ManagedActivityResultLauncher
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import java.io.File

@Composable
fun SettingsTab(nav: NavController) {
    val vm = settingsViewModel()
    if (!vm.access.canSettings) {
        StaffSettingsTab()
        return
    }
    val ctx = LocalContext.current
    val notifyPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        vm.update { it.copy(lowStockAlert = ok) }
        if (!ok) toast(ctx, t("Allow notifications in phone settings to get low stock alerts"))
    }
    var currencyDlg by remember { mutableStateOf(false) }
    var langDlg by remember { mutableStateOf(false) }
    var pinDlg by remember { mutableStateOf(false) }
    // The backup to restore, opened as a stream when needed (a big shop's backup is never read whole into memory).
    var restoreFrom by remember { mutableStateOf<(() -> java.io.InputStream)?>(null) }
    var backupPwDlg by remember { mutableStateOf(false) }
    var printerDlg by remember { mutableStateOf(false) }
    var autoList by remember { mutableStateOf(false) }
    val backup = rememberBackupActions()
    val restoreLauncher = rememberBackupPicker { restoreFrom = it }

    val gate = rememberOwnerGate()
    val actions =
        SettingsActions(
            app = AppRows(
                language = { langDlg = true },
                currency = { currencyDlg = true },
                pin = { gate.thenWithPin { pinDlg = true } },
                printer = { printerDlg = true },
                askNotify = { notifyPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS) },
            ),
            backup = BackupRows(
                drive = { gate.then { nav.navigate(Routes.CLOUD_BACKUP) } },
                auto = { gate.then { autoList = true } },
                chooseFolder = { gate.then(backup.chooseFolder) },
                saveNow = { gate.then(backup.saveNow) },
                password = { gate.then { backupPwDlg = true } },
                restore = { gate.thenWithPin { restoreLauncher.launch(arrayOf("*/*")) } },
            ),
            gate = gate,
        )

    SettingsList(vm, nav, actions)

    if (currencyDlg) CurrencyPicker(onDismiss = { currencyDlg = false }) { c -> vm.update { it.copy(currency = c) } }
    if (pinDlg) PinSetupDialog(onDismiss = { pinDlg = false })
    if (vm.fingerprintWarning) FingerprintWarning(vm)
    if (langDlg) {
        PickerDialog(t("Select language"), LANGUAGES, { it.second }, onDismiss = { langDlg = false }) { l ->
            vm.update { it.copy(language = l.first) }
        }
    }
    if (printerDlg) PrinterDialog { printerDlg = false }
    if (autoList) {
        AutoBackupPicker(onDismiss = { autoList = false }) { f ->
            if (f.canRead()) restoreFrom = { f.inputStream() } else toast(ctx, t("Could not read backup"))
        }
    }
    if (backupPwDlg) BackupPasswordDialog { backupPwDlg = false }
    restoreFrom?.let { open -> RestoreBackupDialog(open) { restoreFrom = null } }
}

/** The search box and every section, filtered by the search; says so when nothing matches. */
@Composable
private fun SettingsList(vm: SettingsViewModel, nav: NavController, actions: SettingsActions) {
    val ctx = LocalContext.current
    var search by rememberSaveable { mutableStateOf("") }
    // Back first clears a search, then (HomeScreen) goes to the Home tab.
    BackHandler(enabled = search.isNotBlank()) { search = "" }
    val shown = remember { mutableStateSetOf<String>() }
    // A short wait, so the rows of a new search can show before "nothing matches" is said.
    var noMatch by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        snapshotFlow { search.isNotBlank() && shown.isEmpty() }.collectLatest { none ->
            if (none) delay(NO_MATCH_WAIT_MS)
            noMatch = none
        }
    }
    CompositionLocalProvider(LocalSettingsSearch provides search.trim(), LocalSettingsMatches provides shown) {
        Column(Modifier.fillMaxSize().background(Surface2)) {
            SearchBox(search, { search = it }, t("Search settings"), Modifier.padding(12.dp))
            LazyColumn(Modifier.weight(1f)) {
                if (search.isBlank()) {
                    item { BusinessCard(vm.settings) { nav.navigate(Routes.BUSINESS) } }
                }
                if (noMatch) {
                    item {
                        EmptyState(
                            Icons.Default.Search,
                            t("No setting matches “{0}”", search.trim()),
                            t("Try another word, such as backup, bill or language"),
                        )
                    }
                }
                featuresSection(vm)
                businessSection(vm, nav, actions.gate)
                appSection(vm, ctx, actions)
                backupSection(vm, ctx, actions)
                helpSection(ctx)
            }
        }
    }
}

/** The currency symbol shown on amounts (or none). */
@Composable
private fun CurrencyPicker(onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val options = listOf("₹", "$", "€", "£", "AED ", "SAR ", "Rs ", "৳", "Rp ", "RM ", "₦", "KSh ", "")
    PickerDialog(t("Select currency"), options, {
        if (it.isEmpty()) "No symbol" else it.trim()
    }, onDismiss = onDismiss, onPick = onPick)
}

/** A file picker for a backup to restore; [onPicked] gets a way to open it, once it is known to be readable. */
@Composable
internal fun rememberBackupPicker(
    onPicked: (() -> java.io.InputStream) -> Unit,
): ManagedActivityResultLauncher<Array<String>, Uri?> {
    val ctx = LocalContext.current
    return rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val open = { ctx.contentResolver.openInputStream(uri) ?: error("could not open the file") }
        runCatching { open().close() }
            .onSuccess { onPicked(open) }.onFailure { toast(ctx, t("Could not read file")) }
    }
}

/** The business name, owner and phone at the top; tap to edit the business details. */
@Composable
private fun BusinessCard(s: Settings, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(12.dp).softCard(Corners.Panel)
            .clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(54.dp).background(Brand, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                s.businessName.ifBlank {
                    "B"
                }.take(1).uppercase(),
                color = OnBrand,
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
                listOf(s.ownerName, s.phone).filter {
                    it.isNotBlank()
                }.joinToString(" • ").ifBlank { t("Tap to add your business details for bills") },
                color = TextMuted,
                fontSize = 13.sp,
            )
        }
        Icon(Icons.Default.ChevronRight, null, tint = TextMuted)
    }
}

/** T8: said once, at the moment fingerprint unlock is turned on. */
@Composable
private fun FingerprintWarning(vm: SettingsViewModel) {
    // T8: said once, at the moment it is turned on.
    ConfirmDialog(
        t("Unlock with fingerprint?"),
        t(
            "Every fingerprint saved on this phone will open Stock Book as the owner and confirm owner changes. " +
                "Turn this on only if no one else's fingerprint is saved on this phone. Restoring or sharing a " +
                "backup, linking a staff phone and changing the App Lock still ask for the PIN.",
        ),
        t("Turn on"),
        onDismiss = { vm.fingerprintWarning = false },
    ) {
        vm.fingerprintWarning = false
        vm.update { it.copy(bioUnlock = true) }
    }
}

/** The daily backups kept on this phone, newest first. */
@Composable
private fun AutoBackupPicker(onDismiss: () -> Unit, onPick: (File) -> Unit) {
    val files = AutoBackup.list(LocalContext.current)
    PickerDialog(
        t("Restore automatic backup"),
        files,
        {
            it.name.removePrefix("StockBook_auto_").removeSuffix(".json")
        },
        { t("Saved {0}", it.lastModified().dateTimeStr()) },
        onDismiss = onDismiss,
        onPick = onPick,
    )
}

/** Asks before a backup replaces the shop (or asks for its password first), then restores it ([onRestored]). */
@Composable
internal fun RestoreBackupDialog(open: () -> java.io.InputStream, onRestored: () -> Unit = {}, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val locked = remember(open) { runCatching { AutoBackup.isLocked(open) }.getOrDefault(false) }
    if (locked) {
        LockedRestoreDialog(open, onRestored, onDismiss)
    } else {
        ConfirmDialog(
            t("Restore backup?"),
            t("All current data on this phone will be replaced by the backup. Take a backup first if unsure."),
            t("Restore"),
            onDismiss = onDismiss,
        ) {
            restoreInBackground(ctx, open, null) { r ->
                r.onSuccess {
                    // Backups never carry the staff phones' secrets: on a new phone they are linked again.
                    val st = ctx.container.shop.settings
                    val relink = st.linkedDevices.any { it.linked && it.secret.isBlank() } ||
                        st.staffLink?.secret?.isBlank() == true
                    toast(
                        ctx,
                        if (relink) {
                            t("Data restored. Link the staff phones again (Staff & roles → Staff phones).")
                        } else {
                            t("Data restored")
                        },
                    )
                    onRestored()
                }
                    .onFailure { toast(ctx, t("This is not a Stock Book backup file")) }
            }
        }
    }
}

/**
 * Reads and checks the backup off the main thread (a big shop's backup takes seconds), then replaces the shop on
 * the main thread. [done] gets the outcome; nothing is changed unless the whole backup was read and checked.
 */
internal fun restoreInBackground(
    ctx: android.content.Context,
    open: () -> java.io.InputStream,
    password: String?,
    done: (Result<Unit>) -> Unit,
) {
    val shop = ctx.container.backup
    makeInBackground(ctx, { runCatching { AutoBackup.prepareRestore(shop, open, password) } }) { r ->
        // Too little free memory says nothing about the backup: say so instead of calling it a bad file.
        val e = r.exceptionOrNull()
        if (e != null && com.stockbook.app.data.storage.ShopFileReader.outOfMemory(e)) {
            toast(ctx, t("This phone doesn't have enough free memory for this backup. Close other apps and try again."))
            return@makeInBackground
        }
        done(r.map { AutoBackup.applyRestore(shop, it, switchEncryption = false) })
        // The restored settings say whether the data file should be encrypted (a backup password came with it).
        if (r.isSuccess) switchEncryptionInBackground(ctx, shop.settings.backupKey.isNotBlank())
    }
}

/**
 * Encrypts the data file under the backup password ([on]) or puts it back in plain files. Writing and checking the
 * new file takes seconds for a big shop, so it runs off the main thread; the shop keeps working meanwhile.
 */
internal fun switchEncryptionInBackground(ctx: android.content.Context, on: Boolean) {
    val backup = ctx.container.backup
    val switch = backup.prepareEncryption(on) ?: return
    makeInBackground(ctx, { switch.run() }) { backup.finishEncryption(switch) }
}

/** What staff see on the Settings tab: who is logged in and a way to lock the app. */
@Composable
private fun StaffSettingsTab() {
    val vm = settingsViewModel()
    Column(
        Modifier.fillMaxSize().background(Surface2).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LinkedShopCard()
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

/** How long a search must match nothing before the tab says so (the rows of a new search show first). */
private const val NO_MATCH_WAIT_MS = 300L
