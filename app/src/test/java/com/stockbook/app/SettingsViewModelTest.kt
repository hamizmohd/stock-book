package com.stockbook.app

import com.stockbook.app.data.Role
import com.stockbook.app.data.Settings
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Staff
import com.stockbook.app.data.Store
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.repo.SettingsRepository
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.data.storage.BackupHost
import com.stockbook.app.ui.SettingsViewModel
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** SettingsViewModel with a plain ShopState and a fake backup host: no testShop, no Robolectric. */
class SettingsViewModelTest {
    private val shop = ShopState()
    private var rev = 0
    private var role = Role.OWNER
    private val w = shop.writer().apply {
        stores += Store(id = "s1", name = "Main")
        settings = settings.copy(currentStoreId = "s1")
    }
    private var encrypted: Boolean? = null
    private var locked = 0
    private val backup = object : BackupHost {
        override val settings: Settings get() = shop.settings
        override val hasData: Boolean
            get() = shop.items.isNotEmpty() || shop.parties.isNotEmpty() || shop.entries.isNotEmpty()

        override fun updateSettings(f: (Settings) -> Settings) = Unit

        override fun toJson() = JSONObject()

        override fun backupLines(): (com.stockbook.app.data.storage.SnapshotWriter) -> Unit = {}

        override fun readBackup(source: ((String) -> Unit) -> Boolean) = error("not used")

        override fun applyBackup(data: com.stockbook.app.data.storage.ShopFileReader.Loaded) = Unit

        override fun prepareEncryption(on: Boolean): com.stockbook.app.data.storage.DataEncryptionSwitch? = null

        override fun finishEncryption(switch: com.stockbook.app.data.storage.DataEncryptionSwitch) = false

        override val imagesDir = File("images")

        override fun restore(json: String) = Unit

        override fun setDataEncryption(on: Boolean): Boolean {
            encrypted = on
            return true
        }
    }
    private val vm = SettingsViewModel(
        ShopQueries(shop, revision = { rev }),
        SettingsRepository(w) { rev++ },
        { AccessPolicy(role, if (role == Role.OWNER) "" else "Asha") },
        backup,
    ) { locked++ }

    @Test fun switchesChangeTheSettings() {
        val before = vm.settings.allowBackDate
        vm.update { it.copy(allowBackDate = !before, currency = "Rs ") }
        assertEquals(!before, shop.settings.allowBackDate)
        assertEquals("Rs ", vm.settings.currency)
    }

    @Test fun theAppCanBeLockedOnlyOnceAPinOrStaffIsSet() {
        assertFalse(vm.lockEnabled)
        w.staff += Staff(name = "Asha", pin = "x", role = Role.VIEWER)
        assertTrue(vm.lockEnabled)
        vm.lock()
        assertEquals(1, locked)
    }

    @Test fun staffSeeTheirOwnNameAndRoleButNotTheSettings() {
        assertTrue(vm.access.canSettings)
        role = Role.VIEWER
        assertFalse(vm.access.canSettings)
        assertEquals("Asha", vm.userName)
        assertEquals(Role.VIEWER, vm.access.role)
    }

    @Test fun encryptionGoesThroughTheBackupHost() {
        assertTrue(vm.setDataEncryption(true))
        assertEquals(true, encrypted)
    }
}
