package com.stockbook.app.util

/**
 * App language. Screens call t("English text"); in Hindi mode the Hindi text from [HINDI] is shown,
 * and anything not yet translated falls back to English.
 */
val LANGUAGES = listOf(
    "en" to "English",
    "hi" to "हिन्दी (Hindi)",
    "mr" to "मराठी (Marathi)",
    "gu" to "ગુજરાતી (Gujarati)",
    "ta" to "தமிழ் (Tamil)",
    "te" to "తెలుగు (Telugu)",
    "kn" to "ಕನ್ನಡ (Kannada)",
    "ml" to "മലയാളം (Malayalam)",
)

// Bills, receipts and labels are made in English (customers and accountants read them), whatever the screens show.
private val englishOnly = ThreadLocal<Boolean>()

/** Runs [block] with t() and dates in English: for bills, receipts and labels. */
fun <T> inEnglish(block: () -> T): T {
    val was = englishOnly.get()
    englishOnly.set(true)
    try {
        return block()
    } finally {
        englishOnly.set(was)
    }
}

/** The language text and dates are shown in right now: the app's, or "en" inside [inEnglish]. */
fun shownLanguage(): String = if (englishOnly.get() == true) "en" else Display.settings().language

/** The phrase book for the chosen language (null for English). */
private fun book(): Map<String, String>? = when (shownLanguage()) {
    "hi" -> HINDI
    "mr" -> MARATHI
    "gu" -> GUJARATI
    "ta" -> TAMIL
    "te" -> TELUGU
    "kn" -> KANNADA
    "ml" -> MALAYALAM
    else -> null
}

fun t(en: String): String = book()?.get(en) ?: en

/**
 * A line made of parts joined by "  •  " (a report's subtitle, a row of a list): each part that is a known phrase is
 * translated; "As of <date>" too. Names, numbers and dates stay as they are.
 */
fun tLine(s: String): String = s.split("  •  ").joinToString("  •  ") { part ->
    when {
        part.startsWith("As of ") -> t("As of {0}", part.removePrefix("As of "))
        else -> t(part)
    }
}

/**
 * Counted phrase: tn(n, "{0} item", "{0} items") gives "1 item" / "3 items". A language without its own singular
 * phrase uses its plural one (most Indian languages don't change the noun), never the English singular.
 */
fun tn(n: Number, one: String, many: String, vararg more: Any?): String {
    val b = book()
    // The singular phrase in English, or when the language has one (or has neither: then t() leaves it English).
    val singularKnown = b == null || b.containsKey(one) || !b.containsKey(many)
    val key = if (n.toDouble() == 1.0 && singularKnown) one else many
    var s = t(key)
    (listOf<Any?>(n) + more).forEachIndexed { i, a -> s = s.replace("{$i}", a.toString()) }
    return s
}

/** Template version: t("Total {0} items", n) — {0}, {1}… are replaced after translating. */
fun t(en: String, vararg args: Any?): String {
    var s = t(en)
    args.forEachIndexed { i, a -> s = s.replace("{$i}", a.toString()) }
    return s
}
