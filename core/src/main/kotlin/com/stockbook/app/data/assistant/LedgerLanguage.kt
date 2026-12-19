package com.stockbook.app.data.assistant

/**
 * Reads a complete, unfiltered money question. Unknown words (including names), numbers,
 * commands and unsupported dates must go through the normal name-aware parser instead.
 */
object LedgerLanguage {
    data class Request(val measures: List<AssistantIntent>, val period: PeriodWord?, val inheritPeriod: Boolean)

    private val terms = buildMap {
        fun add(intent: AssistantIntent, words: String) = words.split(' ').forEach { put(it, intent) }
        add(AssistantIntent.SALES, "sale sales sold sell revenue turnover selling")
        add(AssistantIntent.PURCHASES, "purchase purchases purchased bought buying buy")
        add(AssistantIntent.EXPENSES, "expense expenses expenditure")
        add(AssistantIntent.PROFIT, "profit profits")
    }
    private val filler = (
        "can could would you please pls kindly tell show give get check calculate find out let me know see " +
            "what s was were is are did do does i my we our the in for during of shop business how much " +
            "money worth value amount made had have has been done on and also plus as well about then " +
            "total totals combined by same period dates instead just only actually mean"
        ).split(' ').toSet()
    private val dates = setOf("last", "this", "previous", "week", "month", "year", "today", "yesterday")
    private val spelling = HelpSpelling(terms.keys + dates + setOf("total", "totals"))
    private val lifetime = setOf("whole", "overall", "lifetime", "entire", "all")
    private val continuation = setOf("and", "also", "about", "same", "instead", "then")
    private val amounts = setOf("much", "total", "totals", "amount", "worth", "value", "revenue", "turnover")
    private val countWords = setOf("many", "number", "count", "quantity", "units")

    private val signals = terms.keys + dates + amounts

    fun read(text: String): Request? {
        val raw = Normalizer.words(text).joinToString(" ")
            .replace("spend on purchases", "purchases")
            .replace("spent on purchases", "purchases")
            .replace("revenue did we make", "revenue")
            .replace("revenue did i make", "revenue")
            .split(' ')
        if (raw.none { it in signals }) return null
        return parse(raw.map(::correct))
    }

    private fun parse(words: List<String>): Request? {
        val measures = words.mapNotNull(terms::get).distinct()
        if (measures.isEmpty() || words.any { it in countWords }) return null
        val rest = words.filterNot { it in terms || it in filler }
        val period = when {
            rest.isEmpty() -> null
            rest.singleOrNull() in lifetime -> PeriodWord.ALL
            rest == listOf("so", "far") -> PeriodWord.ALL
            else -> IntentParser.followUpPeriod(rest.joinToString(" ")) ?: return null
        }
        val followUp = continuesQuestion(words)
        val explicit = period != null || words.any { it in amounts }
        return if (explicit || followUp || measures.size > 1) Request(measures, period, followUp) else null
    }

    private fun continuesQuestion(words: List<String>) =
        words.firstOrNull() in continuation || "instead" in words || "same" in words ||
            words.take(2) == listOf("what", "about") || words.take(2) == listOf("how", "about")

    // Never correct arbitrary names to a financial term. Only repair a unique adjacent swap or omission.
    private fun correct(word: String): String {
        if (word in filler || word in lifetime || word in countWords) return word
        val candidate = spelling.alternatives(word).singleOrNull() ?: return word
        return if (candidate.length > word.length || candidate.toList().sorted() == word.toList().sorted()) {
            candidate
        } else {
            word
        }
    }
}
