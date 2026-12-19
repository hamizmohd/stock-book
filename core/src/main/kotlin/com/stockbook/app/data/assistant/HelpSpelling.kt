package com.stockbook.app.data.assistant

/**
 * Resolves a single missing, extra, mistyped or swapped letter against help vocabulary only.
 * Words one edit apart share either a spelling or a spelling with one letter removed.
 */
internal class HelpSpelling(private val vocabulary: Set<String>) {
    private val candidates = buildMap<String, MutableList<String>> {
        vocabulary.filter(::eligible).forEach { word ->
            signatures(word).forEach { key -> getOrPut(key) { mutableListOf() }.add(word) }
        }
    }

    fun alternatives(word: String): List<String> {
        if (word in vocabulary || !eligible(word)) return emptyList()
        return signatures(word).flatMap { candidates[it].orEmpty() }.distinct()
            .filter { Typos.distance(word, it) == 1 }
    }

    private fun signatures(word: String): Set<String> = buildSet {
        add(word)
        word.indices.forEach { i -> add(word.removeRange(i, i + 1)) }
    }

    private fun eligible(word: String): Boolean = word.length in MIN_LENGTH..MAX_LENGTH && word.all { it in 'a'..'z' }

    private companion object {
        const val MIN_LENGTH = 4
        const val MAX_LENGTH = 24
    }
}
