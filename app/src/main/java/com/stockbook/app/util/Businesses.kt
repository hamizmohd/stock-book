package com.stockbook.app.util

import android.content.Context
import com.stockbook.app.data.DemoShop
import com.stockbook.app.data.newId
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

    private fun read(ctx: Context): JSONObject =
        runCatching { JSONObject(file(ctx).readText()) }.getOrElse { JSONObject() }

    private fun write(ctx: Context, o: JSONObject) {
        val f = file(ctx)
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(o.toString())
        if (!tmp.renameTo(f)) {
            f.delete()
            tmp.renameTo(f)
        }
    }

    /** Every business, the first one first. */
    fun list(ctx: Context): List<Business> {
        val a = read(ctx).optJSONArray("list") ?: JSONArray()
        val others = (0 until a.length()).mapNotNull { a.optJSONObject(it) }
            .map { Business(it.optString("id"), it.optString("name")) }
            .filter { it.id.isNotBlank() && it.id != MAIN }
        val mainName = (0 until a.length()).mapNotNull { a.optJSONObject(it) }
            .firstOrNull { it.optString("id") == MAIN }?.optString("name").orEmpty()
        return listOf(Business(MAIN, mainName)) + others
    }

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
