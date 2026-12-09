package com.stockbook.app.util

import android.content.Context
import com.stockbook.app.data.DemoShop
import com.stockbook.app.data.newId
import com.stockbook.app.data.storage.DiskWrite
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Several businesses in one app (docs/COMPETITORS.md, backlog 8): each is a shop of its own, with its own data
 * folder, settings, PIN, backups, photos and sync; only one is open at a time. The first business is the app's data
 * folder as it always was ([MAIN]), so nothing moves for a shop that never adds another. Others live in
 * `businesses/<id>/`, their photos in `business_images/<id>/`, their automatic backups in `backups/<id>/`.
 *
 * The list is kept in `businesses.json` in the app's files: which businesses there are, their names as last seen
 * (shown in the switcher), and which one is open.
 */
object Businesses {
    const val MAIN = "main"

    data class Business(val id: String, val name: String)

    private fun file(ctx: Context) = File(ctx.filesDir, "businesses.json")

    /** The list as it was before the last change: read when a power cut left no list, or a broken one. */
    private fun kept(ctx: Context) = File(ctx.filesDir, "businesses.json.old")

    private fun read(ctx: Context): JSONObject = parse(file(ctx)) ?: parse(kept(ctx)) ?: JSONObject()

    private fun parse(f: File): JSONObject? = runCatching { JSONObject(f.readText()) }.getOrNull()

    /**
     * Saved so a power cut leaves the old list or the new one, never half of one ([DiskWrite]). Should even that fail,
     * nothing is lost: [list] still finds every business by its folder.
     */
    private fun write(ctx: Context, o: JSONObject) {
        runCatching { DiskWrite.replace(file(ctx), o.toString(), keep = kept(ctx)) }
    }

    /**
     * Every business, the first one first. A business whose folder holds data but which the list doesn't name (the
     * list was lost or damaged) is still there, by its folder, without a name until it is opened.
     */
    fun list(ctx: Context): List<Business> {
        val a = read(ctx).optJSONArray("list") ?: JSONArray()
        val others = (0 until a.length()).mapNotNull { a.optJSONObject(it) }
            .map { Business(it.optString("id"), it.optString("name")) }
            .filter { it.id.isNotBlank() && it.id != MAIN }
            .distinctBy { it.id }
        val mainName = (0 until a.length()).mapNotNull { a.optJSONObject(it) }
            .firstOrNull { it.optString("id") == MAIN }?.optString("name").orEmpty()
        val unlisted = folders(ctx).filter { id -> others.none { it.id == id } }.map { Business(it, "") }
        return listOf(Business(MAIN, mainName)) + others + unlisted
    }

    /** The ids of the businesses with a data folder that isn't empty, in name order. */
    private fun folders(ctx: Context): List<String> = File(ctx.filesDir, "businesses").listFiles().orEmpty()
        .filter { it.isDirectory && it.name != MAIN && !it.list().isNullOrEmpty() }
        .map { it.name }
        .sorted()

    /** The business that is open (the first one unless another was chosen). */
    fun current(ctx: Context): String = read(ctx).optString("current").takeIf { id -> list(ctx).any { it.id == id } }
        ?: MAIN

    /** The data folder of business [id]. */
    fun dir(ctx: Context, id: String): File =
        if (id == MAIN) ctx.filesDir else File(ctx.filesDir, "businesses/$id").apply { mkdirs() }

    /** Adds a business called [name] (empty, opened next by the caller). */
    fun add(ctx: Context, name: String): Business {
        val b = Business(newId().replace("-", "").take(12), name.trim())
        save(ctx, list(ctx) + b, current(ctx))
        dir(ctx, b.id)
        return b
    }

    /** Adds the demo shop ([DemoShop]) under its own id, unless it is there already. */
    fun addDemo(ctx: Context) {
        if (list(ctx).none {
                it.id == DemoShop.ID
            }
        ) {
            save(ctx, list(ctx) + Business(DemoShop.ID, DemoShop.NAME), current(ctx))
        }
        dir(ctx, DemoShop.ID)
    }

    /**
     * Deletes business [id] with everything of it (data, photos, automatic backups). Only for one that isn't open:
     * the caller switches away first. The first business can't be removed.
     */
    fun remove(ctx: Context, id: String) {
        require(id != MAIN) { "The first business can't be removed" }
        File(ctx.filesDir, "businesses/$id").deleteRecursively()
        File(ctx.filesDir, "business_images/$id").deleteRecursively()
        File(AutoBackup.baseDir(ctx), id).deleteRecursively()
        val cur = current(ctx)
        save(ctx, list(ctx).filter { it.id != id }, if (cur == id) MAIN else cur)
    }

    fun setCurrent(ctx: Context, id: String) = save(ctx, list(ctx), id)

    /** Remembers [name] for business [id] (its business name, shown in the switcher while another is open). */
    fun rename(ctx: Context, id: String, name: String) {
        val l = list(ctx)
        if (l.firstOrNull { it.id == id }?.name == name) return
        save(ctx, l.map { if (it.id == id) it.copy(name = name) else it }, current(ctx))
    }

    private fun save(ctx: Context, l: List<Business>, current: String) = write(
        ctx,
        JSONObject().put("current", current)
            .put("list", JSONArray(l.map { JSONObject().put("id", it.id).put("name", it.name) })),
    )

    /**
     * Where the photos of the business whose data is in [dataDir] are kept: `images` next to the first business's
     * data as always, `business_images/<id>` for the others (kept out of `businesses/`, so Google's automatic backup
     * of the data doesn't grow with photos).
     */
    fun imagesDirFor(dataDir: File): File {
        val parent = dataDir.parentFile
        return if (parent?.name == "businesses") {
            File(parent.parentFile, "business_images/${dataDir.name}")
        } else {
            File(dataDir, "images")
        }
    }
}
