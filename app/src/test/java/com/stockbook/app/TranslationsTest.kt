package com.stockbook.app

import com.stockbook.app.util.GUJARATI
import com.stockbook.app.util.KANNADA
import com.stockbook.app.util.MALAYALAM
import com.stockbook.app.util.MARATHI
import com.stockbook.app.util.TAMIL
import com.stockbook.app.util.TELUGU
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * Every new phrase must be translated into every language. Hindi is complete (AppLogicTest checks it); the other six
 * still lack some older phrases, listed in src/test/resources/translations/missing-<language>.txt. A phrase that is
 * not translated and not on its language's list fails the build, so the lists can only get shorter.
 *
 * After translating phrases, delete them from the list. To write the lists again from the code (only after
 * translating, never to let a new phrase through), run the tests with -Pstockbook.recordMissing=true.
 */
class TranslationsTest {
    private val languages = mapOf(
        "marathi" to MARATHI,
        "gujarati" to GUJARATI,
        "kannada" to KANNADA,
        "malayalam" to MALAYALAM,
        "tamil" to TAMIL,
        "telugu" to TELUGU,
    )

    // Report headings are read from real reports, which need a shop (with its store).
    @Before fun emptyShop() {
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
    }

    private fun listFile(language: String) = File("src/test/resources/translations/missing-$language.txt")

    @Test fun newPhrasesAreTranslatedIntoEveryLanguage() {
        val phrases = Phrases.all()
        assertTrue("found the screens' phrases", phrases.size > 300)
        val problems = languages.mapNotNull { (language, book) ->
            val missing = phrases.filter { it !in book }.sorted()
            val file = listFile(language)
            if (System.getProperty("stockbook.recordMissing") == "true") {
                file.parentFile.mkdirs()
                // One phrase per line; a phrase with a line break is written with \n.
                file.writeText(missing.joinToString("\n", postfix = "\n") { it.replace("\n", "\\n") })
                return@mapNotNull null
            }
            val known = file.readLines().filter { it.isNotEmpty() }.map { it.replace("\\n", "\n") }.toSet()
            val new = missing.filter { it !in known }
            if (new.isEmpty()) null else "$language: $new"
        }
        val message = "Translate these phrases (or the build stays red):\n" + problems.joinToString("\n")
        assertTrue(message, problems.isEmpty())
    }
}
