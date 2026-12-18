package com.stockbook.app.data.assistant

/**
 * The help topics' example questions, in the eight languages (docs/ASSISTANT.md), read once from
 * `assistant/help_asks.txt` (one topic a line: `id|question|question|…`). Kept as a file, not code: a few
 * thousand questions are too many for one Kotlin function.
 */
object HelpAsks {
    /** Every topic and how it may be asked. */
    val ALL: Map<String, List<String>> by lazy {
        val text = HelpAsks::class.java.getResourceAsStream(FILE)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        checkNotNull(text) { "$FILE is missing from the app" }
        text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.associate { line ->
            val parts = line.split('|').map { it.trim() }.filter { it.isNotEmpty() }
            parts.first() to parts.drop(1)
        }
    }

    /**
     * How a how-to question is worded ("how", "kaise", "कैसे", "எப்படி"): with one of these, a question that looks
     * like a command ("bill kaise banaye") is looked up in the help first.
     */
    val HOW_WORDS: Set<String> = folded(
        "how", "kaise", "kaisey", "kese", "kaisa", "where", "kahan", "kaha", "explain", "meaning", "matlab",
        "samjhao", "samjhaye", "steps", "tarika", "कैसे", "कैसा", "कहाँ", "कहां", "मतलब", "समझाओ", "तरीका", "कसे",
        "कसा", "कुठे", "कशी", "કેવી", "રીતે", "ક્યાં", "எப்படி", "எங்கே", "ఎలా", "ఎక్కడ", "ಹೇಗೆ", "ಎಲ್ಲಿ", "എങ്ങനെ",
        "എവിടെ", "kasa", "kashi", "kevi", "eppadi", "ela", "hege", "engane",
    )

    /**
     * Words that only make a question a question, in each language: they say nothing about which topic it is.
     * ("how do I make a bill" is about "make" and "bill".)
     */
    val QUESTION_WORDS: Set<String> = HOW_WORDS + folded(
        "do", "does", "i", "me", "my", "can", "could", "to", "a", "an", "the", "is", "are", "am", "it", "this",
        "what", "which", "when", "why", "please", "pls", "tell", "want", "need", "should", "would", "will", "in",
        "on", "of", "for", "from", "with", "par", "stockbook", "kya", "kyu", "ka", "ki", "ke", "ko", "se",
        "mein", "main", "mai", "hai", "hain", "ho", "hota", "hoti", "karu", "kare", "karen", "karein",
        "karna", "karte", "kar", "sakte", "sakta", "sakti", "mujhe", "muje", "apna", "apne", "mera", "meri",
        "mere", "batao", "bataye", "bataiye", "क्या", "का", "की", "के", "को", "से", "में", "मैं", "है", "हैं",
        "हो", "करें", "करे", "करूँ", "करूं", "करना", "कर", "सकते", "मुझे", "मेरा", "मेरी", "बताओ", "बताइए",
        "मला", "माझे", "आहे", "करायचे", "करायचा", "करू", "शकतो", "મારે", "છે", "કરવું", "કરવી",
        "செய்வது", "நான்", "చేయాలి", "నేను", "ಮಾಡುವುದು", "ನಾನು", "ചെയ്യാം", "ഞാൻ",
    )

    // Strip only an introductory request. Names and other words inside the actual question stay intact.
    private val introduction = Regex(
        """^(?:(?:hi|hello|hey)[,!]?\s+)?(?:please\s+)?(?:(?:can|could|would)\s+you\s+(?:please\s+)?)?""" +
            """(?:tell me (?:more )?about|help me(?: (?:with|to))?|guide me (?:through|on)|walk me through|""" +
            """show me how (?:i can|to)|explain(?: to me)?|i need (?:some )?help (?:with|to)|""" +
            """(?:i want|i would like|i['’]d like) to (?:know|learn) (?:more )?(?:about|how to))\s+""",
        RegexOption.IGNORE_CASE,
    )

    private val politeEnd = Regex("""[, ]+please[?!.]*$""", RegexOption.IGNORE_CASE)

    fun subject(question: String): String = question.trim().replaceFirst(introduction, "").replace(politeEnd, "")

    /** Whether [question] is worded as how-to ("how", "kaise", "कैसे" …). */
    fun isHowTo(question: String): Boolean {
        val words = Normalizer.tokens(question)
        // A request for a figure is not an instruction question ("how much did I sell?").
        if (words.windowed(2).any { it in AMOUNT_WORDS }) return false
        return introduction.containsMatchIn(question.trim()) || words.any { it in HOW_WORDS }
    }

    private val AMOUNT_WORDS = listOf("how much", "how many").map(Normalizer::tokens)

    private const val FILE = "/assistant/help_asks.txt"

    private fun folded(vararg words: String): Set<String> = words.flatMap { Normalizer.tokens(it) }.toSet()
}
