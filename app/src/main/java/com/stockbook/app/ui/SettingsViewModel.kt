package com.stockbook.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.stockbook.app.container
import com.stockbook.app.data.Settings
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.repo.SettingsRepository
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.data.storage.BackupHost

/**
 * The Settings tab and its dialogs (printer, PIN, backup password): reading and changing the settings, what this
 * person may do, locking the app, and turning the data file's encryption on or off with the backup password.
 */
class SettingsViewModel(
    val shop: ShopQueries,
    private val settingsRepo: SettingsRepository,
    private val policy: () -> AccessPolicy,
    private val backup: BackupHost,
    private val lockApp: () -> Unit,
) : ViewModel() {
    /** Turning fingerprint unlock on: the warning that any saved fingerprint will work is showing (T8). */
    var fingerprintWarning by mutableStateOf(false)

    /** After "Confirm it's you", shows the fingerprint warning; the owner then turns it on or not. */
    fun askFingerprint(gate: OwnerGate) = gate.then { fingerprintWarning = true }

    val settings: Settings get() = settingsRepo.current

    fun update(f: (Settings) -> Settings) = settingsRepo.update(f)

    val access: AccessPolicy get() = policy()

    /** This phone is a linked staff phone (it belongs to one shop: no other businesses). */
    val isStaffPhone: Boolean get() = settings.staffLink != null

    /** The logged-in staff member's name ("" for the owner). */
    val userName: String get() = policy().userName

    /** A PIN or staff members are set, so the app can be locked. */
    val lockEnabled: Boolean get() = settings.pin.isNotEmpty() || shop.staff.any { it.usesApp }

    fun lock() = lockApp()

    /** Encrypts the data file under the backup password (on) or puts it back in plain files (off). */
    fun setDataEncryption(on: Boolean): Boolean = backup.setDataEncryption(on)
}

/** The Settings screen's ViewModel; the tab and its dialogs share the same one. */
@Composable
fun settingsViewModel(): SettingsViewModel {
    val app = LocalContext.current.container
    return viewModel { SettingsViewModel(app.shop, app.settings, app.policy, app.backup, app::lock) }
}
