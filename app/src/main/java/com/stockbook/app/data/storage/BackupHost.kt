package com.stockbook.app.data.storage

import com.stockbook.app.data.Settings
import org.json.JSONObject
import java.io.File

/**
 * What backups need from the shop (ShopData provides it). A backup holds the same lines as the data file (version 3,
 * one record per line), written and read line by line, so a big shop's backup is never all in memory at once.
 */
interface BackupHost {
    val settings: Settings

    fun updateSettings(f: (Settings) -> Settings)

    /** The whole shop as one JSON object (older backups' format; small shops and tests only). */
    fun toJson(): JSONObject

    /** Copies the lists now (main thread) and returns what writes the backup's lines (call it off the main thread). */
    fun backupLines(): (SnapshotWriter) -> Unit

    /**
     * Reads a backup that [source] passes line by line (any thread). Throws if it isn't a Stock Book backup or any
     * record in it is damaged.
     */
    fun readBackup(source: ((String) -> Unit) -> Boolean): ShopFileReader.Loaded

    /** Replaces everything with a backup read by [readBackup] (main thread). */
    fun applyBackup(data: ShopFileReader.Loaded)

    /** Folder for item photos. */
    val imagesDir: File

    /** Replaces everything with a backup given as its whole text (older backups, tests). */
    fun restore(json: String)

    /** Encrypts the data file under the backup password, or puts it back in plain files. */
    fun setDataEncryption(on: Boolean): Boolean
}
