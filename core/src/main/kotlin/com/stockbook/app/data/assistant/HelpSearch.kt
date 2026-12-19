package com.stockbook.app.data.assistant

import kotlin.math.ln

/**
 * "How do I…?" and "what is…?" about the app (docs/ASSISTANT.md): finds the help topic a question is about, in any
 * of the eight languages, from each topic's example questions ([HelpAsks]). Plain word matching on the phone: a
 * word few topics share counts for more ("gst" says more than "bill"), the question words ("how", "kaise", "कैसे")
 * count for nothing, and a word typed with a slip or cut short still counts.
 */
class HelpSearch(asks: Map<String, List<String>> = HelpAsks.ALL) {
    /** What was found: the [topic], how sure ([score], 0 to 1), and the next best ones, for "Related". */
    data class Found(val topic: String, val score: Double, val related: List<String>)

    private val useFeatures = asks === HelpAsks.ALL
    private val examples = asks.mapValues { (_, said) -> said.map { words(it).toSet() } }
    private val topics = examples.mapValues { (_, said) -> said.flatten().toSet() }
    private val exact = asks.flatMap { (id, said) -> said.map { key(it) to id } }
        .groupBy({ it.first }, { it.second }).mapValues { (_, ids) -> ids.distinct() }
    private val weight = topics.values.flatten().groupingBy { it }.eachCount()
        .mapValues { (_, inTopics) -> ln(1.0 + topics.size.toDouble() / inTopics) }
    private val spelling = HelpSpelling(
        asks.values.flatten().flatMap(Normalizer::words).toSet() + HelpAsks.QUESTION_WORDS +
            if (useFeatures) HelpFeatures.vocabulary else emptySet(),
    )

    private val known = weight.keys.groupBy { it.first() }

    /** The topic [question] is about, or null when none fits well enough to answer with. */
    fun find(question: String): Found? {
        if (question.length > MAX_CHARS) return null
        val subject = HelpAsks.subject(question)
        val original = Normalizer.words(subject)
        val raw = original.map(Normalizer::fold)
        if (raw.isEmpty() || raw.size > MAX_WORDS || topics.isEmpty()) return null
        val alternatives = original.map(spelling::alternatives)
        val corrected = original.indices.map { i -> Normalizer.fold(alternatives[i].singleOrNull() ?: original[i]) }
        val typed = corrected.filter { it !in HelpAsks.QUESTION_WORDS }.distinct()
        val matching = exact[raw.joinToString(" ")] ?: exact[corrected.joinToString(" ")]
            ?: correctedExample(corrected, alternatives)
        matching?.let { ids -> return ids.singleOrNull()?.let { Found(it, 1.0, emptyList()) } }
        val feature = if (useFeatures) HelpFeatures.find(corrected) else null
        return feature?.let { Found(it, COVERAGE, emptyList()) } ?: fuzzy(typed)
    }

    /** The other words can resolve a spelling with two candidates, when only one complete example fits. */
    private fun correctedExample(words: List<String>, alternatives: List<List<String>>): List<String>? {
        val hits = mutableSetOf<String>()
        val candidate = words.toMutableList()
        alternatives.forEachIndexed { i, options ->
            if (options.size > 1) {
                for (option in options) {
                    candidate[i] = Normalizer.fold(option)
                    exact[candidate.joinToString(" ")]?.let(hits::addAll)
                }
                candidate[i] = words[i]
            }
        }
        return hits.toList().ifEmpty { null }
    }

    private fun fuzzy(typed: List<String>): Found? {
        if (typed.isEmpty()) return null
        val asked = typed.map { word ->
            val same = word.takeIf { it in weight } ?: closest(word)
            same to (same?.let { weight.getValue(it) * (if (it == word) 1.0 else NEAR) } ?: UNKNOWN_WORD)
        }
        // One familiar word in unrelated text isn't enough, however rare that word is.
        if (asked.count { it.first != null } * 5 < asked.size * 3) return null
        return choose(scored(asked))
    }

    private fun scored(asked: List<Pair<String?, Double>>): List<Pair<String, Double>> {
        val worth = asked.sumOf { it.second }
        return examples.map { (id, said) ->
            id to said.maxOf { phrase ->
                val overlap = asked.sumOf { (same, w) -> if (same in phrase) w else 0.0 }
                val phraseWorth = phrase.sumOf { weight.getValue(it) }
                val specificity = if (phraseWorth == 0.0) 0.0 else (overlap / phraseWorth).coerceAtMost(1.0)
                overlap / worth * (COVERAGE + (1 - COVERAGE) * specificity)
            }
        }.sortedByDescending { it.second }
    }

    private fun choose(scored: List<Pair<String, Double>>): Found? {
        val best = scored.first()
        if (best.second < LEAST || (scored.getOrNull(1)?.second ?: 0.0) > best.second - MARGIN) return null
        val related = scored.drop(1).takeWhile { it.second >= best.second * RELATED }.take(MAX_RELATED).map { it.first }
        return Found(best.first, best.second, related)
    }

    /** The known word [typed] most likely means: cut short ("invent" for "inventory") or one letter off. */
    private fun closest(typed: String): String? {
        if (typed.length < SHORTEST) return null
        val near = known[typed.first()].orEmpty()
        return near.firstOrNull { it.startsWith(typed) && typed.length * 2 >= it.length }
            ?: near.firstOrNull { typed.length >= TYPO_LETTERS && oneOff(it, typed) }
    }

    private companion object {
        /** A question longer than this is pasted text, not a question about the app. */
        const val MAX_WORDS = 20
        const val MAX_CHARS = 200
        const val COVERAGE = 0.8
        const val MARGIN = 0.025

        /** At least this much of what was asked must fit the topic. */
        const val LEAST = 0.55
        const val RELATED = 0.8
        const val MAX_RELATED = 2

        /** A word cut short or typed with a slip says a little less than the word itself. */
        const val NEAR = 0.8

        /** A word no topic has ("ramesh" in "how do I bill ramesh"): it counts against every topic alike. */
        const val UNKNOWN_WORD = 0.6
        const val SHORTEST = 3
        const val TYPO_LETTERS = 5

        /** The words that carry the meaning: folded, without the question words and fillers of each language. */
        fun words(text: String): List<String> = Normalizer.tokens(text).filter { it !in HelpAsks.QUESTION_WORDS }

        fun key(text: String): String = Normalizer.tokens(text).joinToString(" ")

        /** One letter changed, added or left out. */
        fun oneOff(a: String, b: String): Boolean {
            if (kotlin.math.abs(a.length - b.length) > 1) return false
            var i = 0
            var j = 0
            var slips = 0
            while (i < a.length && j < b.length) {
                if (a[i] == b[j]) {
                    i++
                    j++
                } else {
                    if (++slips > 1) return false
                    when {
                        a.length > b.length -> i++

                        a.length < b.length -> j++

                        else -> {
                            i++
                            j++
                        }
                    }
                }
            }
            return slips + (a.length - i) + (b.length - j) <= 1
        }
    }
}
