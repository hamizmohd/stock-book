package com.stockbook.app.util

import com.stockbook.app.data.Db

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

/** The phrase book for the chosen language (null for English). */
private fun book(): Map<String, String>? = when (Db.settings.language) {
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
 * Counted phrase: tn(n, "{0} item", "{0} items") gives "1 item" / "3 items". A language without its own singular
 * phrase uses its plural one (most Indian languages don't change the noun), never the English singular.
 */
fun tn(n: Number, one: String, many: String, vararg more: Any?): String {
    val b = book()
    val key = if (n.toDouble() == 1.0 && (b == null || b.containsKey(one) || !b.containsKey(many))) one else many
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
