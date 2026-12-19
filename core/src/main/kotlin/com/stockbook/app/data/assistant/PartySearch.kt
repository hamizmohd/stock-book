package com.stockbook.app.data.assistant

import com.stockbook.app.data.Party

/**
 * Finding a party the way the owner types or says the name (docs/ASSISTANT.md): any word of the name, the start of a
 * word (3+ letters), a one-letter typo in a word of 5+ letters, the name in the other script (रमेश = Ramesh), or the
 * phone number (all of it, with or without +91 or a 0 in front, or its last 4 digits). Two parties that match
 * equally both come back, so the owner is asked which.
 */
object PartySearch {
    /** The parties [typed] names, best first; empty when none fits. */
    fun find(parties: List<Party>, typed: String): List<Party> = Index(parties).find(Normalizer.words(typed))

    /**
     * The parties taken apart once, for many searches: build it when the data changes, off the main thread (all the
     * work is done here, none is left for the first search).
     */
    internal class Index(parties: List<Party>) {
        private class Entry(val party: Party, val words: List<String>, val phone: String)

        private val entries: List<Entry> = parties.map { p ->
            Entry(p, Normalizer.words(p.name).map(::keyOf), p.phone.filter { it in '0'..'9' })
        }

        /** The entries with a word starting with each letter: a search looks only at those (a typo keeps the first). */
        private val byFirstLetter: Map<Char, List<Int>> = run {
            val map = HashMap<Char, MutableList<Int>>()
            entries.forEachIndexed { i, e ->
                e.words.mapNotNull { it.firstOrNull() }.distinct().forEach { c -> map.getOrPut(c) { ArrayList() } += i }
            }
            map
        }

        private val withPhone: List<Int> = entries.indices.filter { entries[it].phone.isNotEmpty() }

        /** Every party that fits all of [typed] (words as [Normalizer.words] gives them), with how well (1-100). */
        fun scored(typed: List<String>): List<Pair<Party, Int>> {
            val words = Normalizer.joinPhones(typed).map { Typed(it, keyOf(it)) }.filter { it.key.isNotEmpty() }
            if (words.isEmpty()) return emptyList()
            return candidates(words[0]).mapNotNull { i ->
                val e = entries[i]
                score(e, words).takeIf { it > 0 }?.let { e.party to it }
            }
        }

        fun find(typed: List<String>): List<Party> = best(scored(typed))

        /** The entries the first typed word could match, in list order. */
        private fun candidates(w: Typed): List<Int> {
            val byName = byFirstLetter[w.key[0]].orEmpty()
            return if (w.isNumber) (byName + withPhone).distinct().sorted() else byName
        }

        private fun score(e: Entry, typed: List<Typed>): Int {
            var weakest = EXACT
            val matched = HashSet<Int>()
            for (w in typed) {
                val best = if (w.isNumber && phoneMatches(e.phone, w.raw)) {
                    PHONE
                } else {
                    var top = 0
                    e.words.forEachIndexed { i, n ->
                        val s = wordScore(n, w)
                        if (s == EXACT) matched += i
                        top = maxOf(top, s)
                    }
                    top
                }
                if (best == 0) return 0
                weakest = minOf(weakest, best)
            }
            // Every typed word is a whole word of the name: the whole name typed is the best match of all.
            return if (weakest == EXACT && matched.size < e.words.size) WHOLE_WORDS else weakest
        }
    }

    private class Typed(val raw: String, val key: String) {
        val isNumber = raw.all { it in '0'..'9' }
    }

    private fun keyOf(raw: String): String = Normalizer.key(Normalizer.fold(raw))

    /** The number typed is the phone's end (4+ digits), or the whole phone with "91" or "0" in front. */
    private fun phoneMatches(phone: String, typed: String): Boolean = phone.isNotEmpty() &&
        ((typed.length >= PHONE_END && phone.endsWith(typed)) || (phone.length >= FULL_PHONE && typed.endsWith(phone)))

    private fun wordScore(name: String, typed: Typed): Int {
        val w = typed.key
        return when {
            name == w -> EXACT

            typed.isNumber -> 0

            typed.raw.length >= MIN_START && name.startsWith(w) -> START

            // Folding can shrink a word to almost nothing ("zzzzzz" is "j"): a typo needs letters left to compare.
            typed.raw.length >= MIN_TYPO && w.length >= MIN_TYPO - 1 && nearlySame(name, w) -> TYPO

            else -> 0
        }
    }

    /** One letter wrong, missing, extra or two swapped, against the whole word or its start. */
    private fun nearlySame(name: String, typed: String): Boolean = oneEdit(name, name.length, typed) ||
        (name.length > typed.length && oneEdit(name, typed.length, typed))

    /** Compare a prefix directly: one insertion, deletion, substitution or adjacent swap, with no matrix allocation. */
    private fun oneEdit(name: String, length: Int, typed: String): Boolean {
        if (kotlin.math.abs(length - typed.length) > 1) return false
        val common = minOf(length, typed.length)
        var i = 0
        while (i < common && name[i] == typed[i]) i++
        if (i == common) return true
        return when {
            length > typed.length -> name.regionMatches(i + 1, typed, i, common - i)

            length < typed.length -> name.regionMatches(i, typed, i + 1, common - i)

            name.regionMatches(i + 1, typed, i + 1, common - i - 1) -> true

            else -> i + 1 < common && name[i] == typed[i + 1] && name[i + 1] == typed[i] &&
                name.regionMatches(i + 2, typed, i + 2, common - i - 2)
        }
    }

    /**
     * The best of [scored], best first: only the full names when one was typed in full, otherwise all within a few
     * points of the best (equally good matches are asked about, not guessed), at most [MOST].
     */
    internal fun <T> best(scored: List<Pair<T, Int>>): List<T> {
        val top = scored.maxOfOrNull { it.second } ?: return emptyList()
        val floor = if (top == EXACT) EXACT else top - CLOSE
        return scored.filter { it.second >= floor }.sortedByDescending { it.second }.take(MOST).map { it.first }
    }

    internal const val EXACT = 100
    private const val WHOLE_WORDS = 95
    private const val PHONE = 90
    private const val START = 75
    private const val TYPO = 55
    private const val CLOSE = 10
    private const val MOST = 5
    private const val MIN_START = 3
    private const val MIN_TYPO = 5
    private const val PHONE_END = 4
    private const val FULL_PHONE = 10
}
