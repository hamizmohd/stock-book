package com.stockbook.app.data.assistant

import com.stockbook.app.data.Paise

/**
 * The pieces of a question besides its names (docs/ASSISTANT.md): the period, an amount ("500", "5 hazar", "2 lakh")
 * and a number of days ("7 din"). Each finder looks at the words from [at] and says how many it used.
 */
internal object SlotFinder {
    class Found<T>(val value: T, val words: Int)

    /** A period phrase starting at [at], the longest one. */
    fun period(words: List<String>, at: Int): Found<PeriodWord>? =
        longest(words, at, Lexicon.periods, Lexicon.periodStems)

    /** A thing the question is about ([Concept]) starting at [at], the longest phrase. */
    fun concept(words: List<String>, at: Int): Found<Concept>? =
        longest(words, at, Lexicon.concepts, Lexicon.conceptStems)

    /** Filler words starting at [at] ("kitne ka" before "kitne", which counts bills). */
    fun filler(words: List<String>, at: Int): Int {
        for (n in minOf(Lexicon.longest, words.size - at) downTo 1) {
            val piece = words.subList(at, at + n)
            if (piece in Lexicon.filler || Lexicon.stemmed(piece, Lexicon.fillerStems) != null) return n
        }
        return 0
    }

    /** A number at [at], with the word after it when that is "hazar", "lakh" (an amount) or "din" (days). */
    fun number(words: List<String>, at: Int): Number? {
        val n = words[at].toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 } ?: return null
        val next = words.getOrNull(at + 1)
        val times = next?.let(Lexicon.multipliers::get)
        return when {
            times != null -> Number.Amount(n * times, 2)
            next != null && Lexicon.isDays(next) && n == kotlin.math.floor(n) && n <= MAX_DAYS -> Number.Days(n.toInt())
            else -> Number.Amount(n, 1)
        }
    }

    sealed class Number(val words: Int) {
        class Amount(rupees: Double, words: Int) : Number(words) {
            val paise: Paise = Paise.of(rupees)
        }

        class Days(val days: Int, words: Int = 2) : Number(words)
    }

    /** The longest phrase of [table] at [at], whole or by a word start of [stems] ("महिन्याची" for "महिन्या~"). */
    private fun <T> longest(
        words: List<String>,
        at: Int,
        table: Map<List<String>, T>,
        stems: Map<List<String>, T>,
    ): Found<T>? {
        for (n in minOf(Lexicon.longest, words.size - at) downTo 1) {
            val piece = words.subList(at, at + n)
            (table[piece] ?: Lexicon.stemmed(piece, stems))?.let { return Found(it, n) }
        }
        return null
    }

    /**
     * A typo of one of the assistant's words of 5+ letters ("profti", "yesterdy"): the closest one, or null when
     * none is close or two that mean different things are equally close (better to ask than to guess).
     */
    fun typo(word: String): Any? {
        if (word.length < MIN_TYPO || word.any { it !in 'a'..'z' }) return null
        val allowed = if (word.length >= LONG_WORD) 2 else 1
        val near = Lexicon.typoTargets.map { (target, meaning) -> Typos.distance(target, word) to meaning }
            .filter { it.first <= allowed }
        val closest = near.minOfOrNull { it.first } ?: return null
        return near.filter { it.first == closest }.map { it.second }.distinct().singleOrNull()
    }

    private const val MIN_TYPO = 5
    private const val LONG_WORD = 8

    private const val MAX_DAYS = 3650.0
}

/** Edits (change, add, remove, swap two neighbours) between two words: the same count as the item search uses. */
internal object Typos {
    fun distance(a: String, b: String): Int {
        if (kotlin.math.abs(a.length - b.length) > 2) return 3
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) {
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
                if (swapped(a, b, i, j)) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
            }
        }
        return d[a.length][b.length]
    }

    /** The letters before position [i] of [a] and [j] of [b] are the same two, swapped ("tf" and "ft"). */
    private fun swapped(a: String, b: String, i: Int, j: Int): Boolean =
        i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]
}
