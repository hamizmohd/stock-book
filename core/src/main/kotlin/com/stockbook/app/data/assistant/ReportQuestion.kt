package com.stockbook.app.data.assistant

/** Date requests the relative-period reader cannot represent as one report. Never substitute its default dates. */
object ReportQuestion {
    private val dated = setOf(
        AssistantIntent.SALES, AssistantIntent.PURCHASES, AssistantIntent.BILL_COUNT, AssistantIntent.EXPENSES,
        AssistantIntent.PROFIT, AssistantIntent.BEST_SELLERS,
    )
    private val customDate = Regex(
        """\b(?:between|since(?! (?:start|the beginning)\b)|quarter|tomorrow|forecast|compare|versus|vs)\b|""" +
            """\b(?:past|last|next)\s+(?:\d+|two|three|seven|thirty)\s+(?:days?|weeks?|months?|years?)\b|""" +
            """\b(?:19|20)\d{2}\b|\b\d{1,2}[/-]\d{1,2}\b|""" +
            """\b(?:in|for|from|on|of|during)\s+(?:the\s+)?(?:jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|""" +
            """apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|""" +
            """sep(?:tember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val unpaid = Regex("""\b(?:never paid|not (?:been )?paid|haven't been paid|unpaid bills?)\b""")
    private val singleBill = Regex("""\b(?:highest|largest|biggest|smallest|lowest) (?:sale|purchase|bill|invoice)\b""")

    private val totals = Normalizer.tokens("total totals combined कुल kul").toSet()
    private val ranking = setOf("highest", "top", "most", "maximum", "best", "largest", "leading")
    private val products = setOf("stock", "product", "products", "item", "items", "sku", "inventory")

    private val sales = setOf("revenue", "turnover", "sales")
    private val spelling = HelpSpelling(ranking + products + sales)

    fun asksForTotal(text: String, u: Understood): Boolean =
        u.sure && u.intent in dated && u.period == null && Normalizer.tokens(text).any { it in totals }

    /** The item-wise report ranks items by sales value after returns. */
    fun byRevenue(text: String): Boolean {
        val raw = Normalizer.words(text)
        if (raw.none { it in ranking || it in sales }) return false
        val words = raw.map { spelling.alternatives(it).singleOrNull() ?: it }
        return words.any { it in products } && words.any { it in ranking } && words.any { it in sales }
    }

    fun needsDates(text: String, understood: Understood): Boolean {
        if (understood.intent !in dated) return false
        if (customDate.containsMatchIn(text)) return true
        val words = Normalizer.tokens(text)
        val periods = mutableSetOf<PeriodWord>()
        var i = 0
        while (i < words.size) {
            val match = SlotFinder.period(words, i)
            if (match != null) periods += match.value
            i += match?.words ?: 1
        }
        return periods.size > 1
    }

    fun clarify(text: String): Understood? {
        val question = text.lowercase()
        return when {
            unpaid.containsMatchIn(question) -> Understood(
                AssistantIntent.OVERDUE, alternatives = listOf(AssistantIntent.WHO_OWES_ME),
            )

            singleBill.containsMatchIn(question) -> Understood(
                AssistantIntent.SALES, alternatives = listOf(AssistantIntent.BEST_SELLERS, AssistantIntent.BILL_COUNT),
            )

            else -> null
        }
    }
}
