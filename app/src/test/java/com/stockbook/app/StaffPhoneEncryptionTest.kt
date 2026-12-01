package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.data.storage.FileShopStorage
import com.stockbook.app.util.MemoryDeviceKey
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * T9 (docs/PLAN_PROGRESS.md): a linked staff phone keeps its copy of the shop encrypted, with a key locked to that
 * phone (no password: the copy can always come again from the owner phone). Its files have no readable shop text,
 * another phone can't open them, and unlinking and linking again still works.
 */
class StaffPhoneEncryptionTest {
    private fun staffPhone(key: MemoryDeviceKey): Pair<ShopData, File> {
        val dir = Files.createTempDirectory("staffphone").toFile()
        val phone = ShopData().apply {
            deviceKey = key
            reopen(FileShopStorage(dir))
            restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            saveItem(Item(storeId = storeId, name = "Basmati Rice Premium"))
            saveParty(Party(name = "Ravi Traders"))
            updateSettings { it.copy(staffLink = StaffLink(deviceId = "me", secret = "s", ownerAddress = "x")) }
            flush()
        }
        return phone to dir
    }

    private fun encrypt(phone: ShopData) {
        val switch = phone.encryptStaffPhone() ?: error("nothing to do")
        switch.run()
        assertTrue(phone.finishEncryption(switch))
        phone.flush()
    }

    @Test fun theCopyIsEncryptedAndLockedToThePhone() {
        val key = MemoryDeviceKey()
        val (phone, dir) = staffPhone(key)
        assertTrue("plain before", dir.listFiles()!!.any { it.isFile && it.readText().contains("Basmati") })
        encrypt(phone)
        assertFalse("plain files gone", File(dir, "stockbook.json").exists())
        val files = dir.listFiles()!!.filter { it.isFile && !it.name.endsWith(".links") }
        assertTrue(files.any { it.name == "stockbook.enc" })
        files.forEach { f ->
            val text = f.readText()
            assertFalse("${f.name} is readable", text.contains("Basmati") || text.contains("Ravi Traders"))
        }
        // Still opens on this phone, and new bills keep going to the encrypted files.
        phone.saveItem(Item(storeId = phone.storeId, name = "Toor Dal"))
        phone.flush()
        val again = ShopData().apply { deviceKey = key }
        again.reopen(again.storageFor(dir)!!)
        assertEquals(setOf("Basmati Rice Premium", "Toor Dal"), again.items.map { it.name }.toSet())
        // Another phone can't open it, and no password can (there is none).
        val other = ShopData().apply { deviceKey = MemoryDeviceKey() }
        assertNull(other.storageFor(dir))
        assertNull(other.unlockData(dir, ""))
    }

    @Test fun anOwnerPhoneIsLeftAlone() {
        val (phone, _) = staffPhone(MemoryDeviceKey())
        phone.updateSettings { it.copy(staffLink = null) }
        assertNull(phone.encryptStaffPhone())
    }

    @Test fun unlinkingAndLinkingAgainStillWorks() {
        val key = MemoryDeviceKey()
        val (phone, dir) = staffPhone(key)
        encrypt(phone)
        phone.updateSettings { Settings(language = it.language, deviceId = it.deviceId) } // removed by the owner
        phone.flush()
        phone.updateSettings { it.copy(staffLink = StaffLink(deviceId = "me2", secret = "t", ownerAddress = "x")) }
        assertNull("encrypted already", phone.encryptStaffPhone())
        phone.saveItem(Item(storeId = phone.storeId, name = "Sugar"))
        phone.flush()
        val again = ShopData().apply { deviceKey = key }
        again.reopen(again.storageFor(dir)!!)
        assertTrue(again.items.any { it.name == "Sugar" })
        assertEquals("me2", again.settings.staffLink!!.deviceId)
    }
}
