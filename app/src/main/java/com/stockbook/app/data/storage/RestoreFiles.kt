package com.stockbook.app.data.storage

import com.stockbook.app.util.Businesses
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Durable rollback copy retained until a restored shop, photos and encryption have all been committed. */
internal class RestoreFiles private constructor(private val dataDir: File) {
    private val root = File(dataDir, ".restore-rollback")
    private val marker = File(root, "pending")
    private val images = Businesses.imagesDirFor(dataDir)

    /** Another business's staff phone secrets are kept outside its data folder ([LinkSecrets.forDataDir]). */
    private val outsideLinks = LinkSecrets.forDataDir(dataDir).takeIf { it.parentFile != dataDir }

    fun prepare() {
        check(!marker.exists()) { "A previous restore needs recovery" }
        if (root.exists()) check(root.deleteRecursively())
        check(root.mkdirs())
        val records = File(root, "records").apply { mkdirs() }
        recordFiles().forEach { copy(it, File(records, it.name)) }
        copyTree(images, File(root, "photos"))
        val manifest = JSONObject()
        listOf(records, File(root, "photos")).forEach { folder ->
            folder.walkTopDown().filter { it.isFile }.forEach { file ->
                manifest.put(file.relativeTo(root).invariantSeparatorsPath, hash(file))
            }
        }
        DiskWrite.replace(File(root, "manifest"), manifest.toString())
    }

    /** After this marker exists, startup recovers the old generation until commit removes it. */
    fun activate() = DiskWrite.replace(marker, "1")

    fun replacePhotos(prepared: File?) {
        if (prepared == null) return
        syncTree(prepared)
        val held = File(root, "live-photos")
        if (images.exists()) check(images.renameTo(held)) { "Couldn't keep existing photos" }
        check(prepared.renameTo(images)) { "Couldn't install restored photos" }
    }

    fun commit() {
        DiskWrite.syncFolder(dataDir)
        DiskWrite.syncFolder(images.parentFile)
        check(marker.delete()) { "Couldn't finish the restore" }
        DiskWrite.syncFolder(root)
        root.deleteRecursively()
    }

    fun discardUnused() {
        if (!marker.exists()) root.deleteRecursively()
    }

    fun recover() {
        if (!marker.exists()) return
        val records = File(root, "records")
        check(records.isDirectory && File(root, "photos").isDirectory) { "Restore recovery copy is incomplete" }
        val manifest = JSONObject(File(root, "manifest").readText())
        val actual = listOf(records, File(root, "photos")).flatMap { folder ->
            folder.walkTopDown().filter { it.isFile }.map { it.relativeTo(root).invariantSeparatorsPath }.toList()
        }.toSet()
        check(actual == manifest.keys().asSequence().toSet()) { "Restore recovery copy is incomplete" }
        manifest.keys().forEach { name ->
            check(!name.contains("..") && (name.startsWith("records/") || name.startsWith("photos/")))
            check(hash(File(root, name)) == manifest.getString(name)) { "Restore recovery copy is damaged" }
        }
        val originals = records.listFiles().orEmpty().associateBy { it.name }
        recordFiles().filter { it.name !in originals }.forEach { check(it.delete()) }
        originals.values.forEach { copy(it, home(it.name)) }
        val recovered = File(root, "recovered-photos")
        if (recovered.exists()) check(recovered.deleteRecursively())
        copyTree(File(root, "photos"), recovered)
        if (images.exists()) check(images.deleteRecursively())
        // A business that never had a photo may not have the folder its photos go in.
        images.parentFile?.mkdirs()
        check(recovered.renameTo(images))
        DiskWrite.syncFolder(images.parentFile)
        check(marker.delete())
        DiskWrite.syncFolder(root)
        root.deleteRecursively()
    }

    private fun recordFiles() = dataDir.listFiles().orEmpty().filter { it.isFile && it.name.startsWith("stockbook.") } +
        listOfNotNull(outsideLinks?.takeIf { it.isFile })

    /** Where the record file called [name] belongs. */
    private fun home(name: String): File = outsideLinks?.takeIf { it.name == name } ?: File(dataDir, name)

    private fun copyTree(from: File, to: File) {
        check(to.mkdirs() || to.isDirectory)
        from.listFiles().orEmpty().forEach { f ->
            if (f.isDirectory) copyTree(f, File(to, f.name)) else copy(f, File(to, f.name))
        }
        DiskWrite.syncFolder(to)
    }

    /** A closed staging stream may still be in the kernel's cache; commit must force the new photo bytes too. */
    private fun syncTree(dir: File) {
        dir.listFiles().orEmpty().forEach { file ->
            if (file.isDirectory) syncTree(file) else FileOutputStream(file, true).use { it.fd.sync() }
        }
        DiskWrite.syncFolder(dir)
    }

    private fun copy(from: File, to: File) {
        val part = File(to.parentFile, to.name + ".restore-part")
        FileOutputStream(part).use { out ->
            from.inputStream().use { it.copyTo(out) }
            out.fd.sync()
        }
        Files.move(part.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING)
        DiskWrite.syncFolder(to.parentFile)
    }

    private fun hash(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        fun forShop(dir: File) = RestoreFiles(dir)

        fun recoverIfNeeded(dir: File) = runCatching { RestoreFiles(dir).recover() }.getOrElse {
            throw RecoveryFailed(it)
        }
    }

    class RecoveryFailed(cause: Throwable) : IllegalStateException("Restore recovery could not finish", cause)
}
