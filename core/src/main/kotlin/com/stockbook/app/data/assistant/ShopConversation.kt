package com.stockbook.app.data.assistant

/** Questions about StockBook itself, separate from ledger lookups and individual help articles. */
enum class GuideTopic { CAPABILITIES, OPTIONS, DAILY_USE, UPDATES, SAFETY, MONEY, OFF_TOPIC }

object ShopConversation {
    private val topics = mapOf(
        GuideTopic.UPDATES to listOf(
            "next update", "next version", "new update", "release date", "upcoming update", "next release",
            "update coming", "update comes", "when update", "when upgrade", "release coming",
            "update available", "new version", "latest update", "update date", "when release",
        ),
        GuideTopic.SAFETY to listOf(
            "app safe", "app safety", "app secure", "app security", "app privacy", "safe stockbook",
            "secure stockbook", "stockbook safety", "stockbook security", "trust stockbook", "trust app",
            "is it safe", "is it secure", "stockbook privacy", "privacy app",
        ),
        GuideTopic.DAILY_USE to listOf(
            "daily use", "daily uses", "daily work", "everyday use", "use every day", "daily billing",
            "daily business", "use daily", "app good", "stockbook good", "stockbook suitable",
        ),
        GuideTopic.OPTIONS to listOf(
            "every option", "every options", "all options", "explain options", "explain features", "all features",
            "each option", "every feature", "show features", "app options", "app features", "walk around app",
            "give tour", "show around", "explain stockbook", "explain app", "how app works",
            "feature list", "what features", "which features", "how does app work", "all tools",
        ),
        GuideTopic.CAPABILITIES to listOf(
            "things help", "what can you do", "what ask", "your capabilities", "what can you help",
            "which can you help", "what services", "what can this app do", "what is stockbook",
            "what can i ask", "what assistance", "what can it do", "help available", "what do you do",
            "how can you help", "what support", "what do you know", "what can stockbook do",
        ),
        GuideTopic.MONEY to listOf(
            "add money", "add cash", "put money", "enter money", "deposit money", "add funds",
            "put cash", "deposit cash", "record money", "bring money", "add balance",
        ),
    )
    private val offTopic = setOf(
        "weather", "cricket", "football", "movies", "movie", "joke", "politics", "song", "songs", "horoscope",
        "recipe", "recipes", "soccer", "politicians", "election", "poem", "temperature",
    )
    private val subjectWords = setOf(
        "purchase", "purchases", "bill", "bills", "sale", "sales", "invoice", "stock", "backup", "printer",
        "staff", "payment", "expense", "account", "customer", "supplier", "barcode", "report", "item", "items",
        "buy", "sell", "due", "dues", "money", "balance", "cash", "bank", "tax", "gst", "product", "orders",
    )
    private val moneyDetails = setOf("customer", "supplier", "transfer", "starting", "opening", "income", "party")
    private val patterns = topics.mapValues { (_, phrases) -> phrases.map { it.split(' ').toSet() } }
    private val vocabulary = patterns.values.flatten().flatten().toSet() + subjectWords + moneyDetails
    private val spelling = HelpSpelling(vocabulary)

    fun guide(question: String): GuideTopic? {
        val raw = Normalizer.words(question).toSet()
        // A spelling guess must never dismiss a shop question ("batch" is one letter from "match").
        if (outsideShop(raw)) return GuideTopic.OFF_TOPIC
        val words = raw.map { spelling.alternatives(it).singleOrNull() ?: it }.toSet()
        val topic = patterns.entries.firstOrNull { (_, rules) -> rules.any(words::containsAll) }?.key
        return when {
            topic == GuideTopic.CAPABILITIES && words.any { it in subjectWords } -> null
            topic == GuideTopic.MONEY && words.any { it in moneyDetails } -> null
            topic == GuideTopic.UPDATES && words.any { it in subjectWords } -> null
            else -> topic
        }
    }

    private fun outsideShop(words: Set<String>): Boolean =
        (words.any { it in offTopic } && words.none { it in subjectWords }) ||
            ("match" in words && "won" in words) ||
            ("market" in words && ("stock" in words || "share" in words))

    private val periodWords = HelpSpelling(setOf("month", "week", "year", "today", "yesterday", "previous"))

    /** A short reply to a period prompt can name the metric again, but cannot introduce a different one. */
    fun followUp(text: String, intent: AssistantIntent): PeriodWord? {
        val words = Normalizer.words(text).filterNot { it in polite }
        val bare = words.filterNot { it in metrics[intent].orEmpty() }.map {
            periodWords.alternatives(it).singleOrNull() ?: it
        }
        return when (val phrase = bare.joinToString(" ")) {
            "all", "whole", "everything", "entire", "lifetime", "overall", "all dates", "all months",
            "whole period", "entire period", "all records", "whole time", "since beginning",
            "all of it", "everything so far", "so far", "from starting", "from day one", "right from start",
            "full history", "whole history", "entire history", "from beginning", "from start",
            -> PeriodWord.ALL

            else -> IntentParser.followUpPeriod(phrase)
        }
    }

    private val polite = setOf("please", "pls", "the", "for", "just", "only", "show", "me", "i", "want", "my", "mean")
    private val metrics = mapOf(
        AssistantIntent.PURCHASES to setOf("purchase", "purchases"),
        AssistantIntent.SALES to setOf("sale", "sales"),
        AssistantIntent.EXPENSES to setOf("expense", "expenses"),
        AssistantIntent.PROFIT to setOf("profit", "profits"),
        AssistantIntent.BILL_COUNT to setOf("bill", "bills"),
    )
}
