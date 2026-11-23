package com.stockbook.app.data.storage

import com.stockbook.app.data.Settings
import org.json.JSONObject
import java.io.File

/** What backups need from the shop (ShopData provides it). */
interface BackupHost {
    val settings: Settings

    fun updateSettings(f: (Settings) -> Settings)

    /** The whole shop as a backup (single JSON). */
    fun toJson(): JSONObject

    /** Copies the lists now and returns a function that makes the backup text (call it off the main thread). */
    fun snapshotMaker(): () -> String

    /** Folder for item photos. */
    val imagesDir: File

    /** Replaces everything with a backup. */
    fun restore(json: String)

    /** Encrypts the data file under the backup password, or puts it back in plain files. */
    fun setDataEncryption(on: Boolean): Boolean
}
