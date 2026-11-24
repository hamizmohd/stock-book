package com.stockbook.app

import com.stockbook.app.data.EntryType
import com.stockbook.app.data.PartyType
import com.stockbook.app.data.Role
import com.stockbook.app.ui.TYPE_HINTS
import com.stockbook.app.util.Period
import com.stockbook.app.util.REPORT_KINDS
import com.stockbook.app.util.buildReport
import java.io.File

/** Every English phrase the app shows: t("…") and tn(…) in the code, plus names and report headings. */
object Phrases {
    fun all(): Set<String> {
        val keys = mutableSetOf<String>()
        val translations = Regex("(Hindi|Marathi|Gujarati|Tamil|Telugu|Kannada|Malayalam)\\.kt")
        File("src/main/java").walkTopDown().filter { it.extension == "kt" && !translations.matches(it.name) }.forEach {
            val text = it.readText()
            Regex("""\bt\("((?:[^"\\]|\\.)+)"""").findAll(text).forEach { m ->
                keys += m.groupValues[1].replace("\\n", "\n")
            }
            // counted phrases: tn(n, "one", "many", …)
            Regex("""\btn\([^,]+,\s*"((?:[^"\\]|\\.)+)",\s*"((?:[^"\\]|\\.)+)"""").findAll(text).forEach { m ->
                keys += m.groupValues[1]
                keys += m.groupValues[2]
            }
            Regex("""\bt\(if \([^)]*\) "((?:[^"\\]|\\.)+)" else "((?:[^"\\]|\\.)+)"""").findAll(text).forEach { m ->
                keys += m.groupValues[1]
                keys += m.groupValues[2]
            }
        }
        keys += EntryType.entries.map { it.en } + Role.entries.flatMap { listOf(it.en, it.enDescription) } +
            PartyType.entries.map { it.en } + Period.entries.map { it.en }
        keys += REPORT_KINDS.flatMap { listOf(it.title, it.description) }
        keys += TYPE_HINTS.values
        keys += listOf("Added", "Changed", "Deleted", "Restored")
        REPORT_KINDS.forEach { k ->
            val r = buildReport(testShop.queries, k.key, Period.ALL.range(), "")
            keys += r.title
            keys += r.headers
        }
        keys += listOf("Home", "Stock", "Items", "Parties", "Entries", "Settings")
        // Only words need translating: numbers, symbols and blanks don't.
        return keys.filter { it.isNotBlank() && !it.matches(Regex("""[\W\d_]+""")) }.toSet()
    }
}
