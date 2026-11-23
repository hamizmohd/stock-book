package com.stockbook.app.data

/**
 * Translates the few words the models show themselves (entry type, role and unit names). :core has no translations
 * of its own; the app plugs in its translation function when the shop is made, and plain tests keep English.
 */
fun interface Messages {
    fun translate(en: String): String

    companion object {
        /** The translation in use; English until the app sets it. */
        @Volatile var current: Messages = Messages { it }
    }
}
