package com.stockbook.app.data.assistant

/** Recognises short feature descriptions even when a user describes the situation in a longer sentence. */
internal object HelpFeatures {
    private val equivalents = listOf(
        "create make start creating making", "bill bills invoice invoices billing", "item items product products goods",
        "app application", "return returns returned", "pay paid paying", "owe owes owed", "customer customers",
        "supplier suppliers vendor vendors", "staff employee employees", "buy bought buying purchased",
        "sale sales", "report reports", "record recording log", "printer printers",
        "quantity quantities", "business businesses", "phone phones", "book books", "godown godowns",
        "size sizes", "unit units", "piece pieces", "batch batches", "colour color", "change changing modify",
        "remove delete deleting", "send sending share sharing", "backup backups", "setting settings",
        "count counted counting", "option options", "alert warn warning", "open opens opening",
        "scan scanning scanned", "remind reminder reminders", "price prices", "logo logos",
    ).flatMap { line ->
        val words = Normalizer.tokens(line)
        words.map { it to words.first() }
    }.toMap()

    private fun words(text: String): Set<String> = Normalizer.tokens(text).map { equivalents[it] ?: it }.toSet()

    private class Feature(val topic: String, val terms: Set<String>)

    private val features = checkNotNull(javaClass.getResourceAsStream("/assistant/help_features.txt"))
        .bufferedReader().useLines { lines ->
            lines.filter { it.isNotBlank() && !it.startsWith("#") }.flatMap { line ->
                val parts = line.split('|')
                parts.drop(1).map { Feature(parts.first(), words(it)) }
            }.toList()
        }

    /** When equally specific features disagree, let the ordinary example matcher decide. */
    val vocabulary: Set<String> = equivalents.keys + features.flatMap { it.terms }

    fun find(tokens: List<String>): String? {
        val terms = tokens.map { equivalents[it] ?: it }.toSet()
        val matches = features.filter { terms.containsAll(it.terms) }
        val size = matches.maxOfOrNull { it.terms.size } ?: return null
        return matches.filter { it.terms.size == size }.map { it.topic }.distinct().singleOrNull()
    }
}
