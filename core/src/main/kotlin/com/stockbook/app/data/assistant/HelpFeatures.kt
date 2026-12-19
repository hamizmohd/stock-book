package com.stockbook.app.data.assistant

/** Recognises short feature descriptions even when a user describes the situation in a longer sentence. */
internal object HelpFeatures {
    private val aliases = listOf(
        "create make start creating making", "bill bills invoice invoices billing", "item items product products goods",
        "app application", "return returns returned", "pay paid paying", "owe owes owed", "customer customers",
        "supplier suppliers vendor vendors", "staff employee employees", "buy bought buying purchased",
        "sale sales", "report reports", "record recording log", "printer printers",
        "quantity quantities", "business businesses", "phone phones", "book books", "godown godowns",
        "size sizes", "unit units", "piece pieces", "batch batches", "colour color", "change changing modify",
        "remove delete deleting", "send sending share sharing", "backup backups", "setting settings",
        "count counted counting", "option options", "alert warn warning", "open opens opening",
        "scan scanning scanned", "remind reminder reminders", "price prices", "logo logos",
    )

    private val equivalents = aliases.flatMap { line ->
        val words = Normalizer.tokens(line)
        words.map { it to words.first() }
    }.toMap()

    private class Feature(val topic: String, text: String) {
        val raw = Normalizer.words(text)
        val terms = raw.map { Normalizer.fold(it) }.map { equivalents[it] ?: it }.toSet()
    }

    private val features = checkNotNull(javaClass.getResourceAsStream("/assistant/help_features.txt"))
        .bufferedReader().useLines { lines ->
            lines.filter { it.isNotBlank() && !it.startsWith("#") }.flatMap { line ->
                val parts = line.split('|')
                parts.drop(1).map { Feature(parts.first(), it) }
            }.toList()
        }

    /** When equally specific features disagree, let the ordinary example matcher decide. */
    val vocabulary: Set<String> = (aliases.flatMap(Normalizer::words) + features.flatMap { it.raw }).toSet()

    fun find(tokens: List<String>): String? {
        val terms = tokens.map { equivalents[it] ?: it }.toSet()
        val matches = features.filter { terms.containsAll(it.terms) }
        val size = matches.maxOfOrNull { it.terms.size } ?: return null
        return matches.filter { it.terms.size == size }.map { it.topic }.distinct().singleOrNull()
    }
}
