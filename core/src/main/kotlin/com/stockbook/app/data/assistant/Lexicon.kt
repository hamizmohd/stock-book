package com.stockbook.app.data.assistant

/** One thing a question can be about; [IntentParser] picks the question from the ones it finds. */
internal enum class Concept {
    SALE,
    PURCHASE,
    PROFIT,
    EXPENSE,
    OWE_ME,
    OWE_THEM,
    BALANCE,
    CASH,
    BANK,
    STOCK,
    ITEMS,
    LOW,
    COUNT,
    BILL,
    MAKE,
    PAYMENT,
    RECEIVE,
    EXPIRY,
    REORDER,
    BEST,
    VALUE,
    OVERDUE,
    WHO,
    OPEN,

    /** "Kitna", "how much": with an item and nothing else, how much of it is left ("toor dal kitna hai"). */
    HOW_MUCH,

    /** Marathi किती, Kannada ಎಷ್ಟು, Malayalam എത്ര: "how much" and "how many" alike; the parser picks one. */
    HOW_MUCH_OR_MANY,
}

/**
 * The assistant's words (docs/ASSISTANT.md), batch A: English, Hindi in Devanagari, and Hindi in English letters as
 * shopkeepers type it. Each line lists the words and phrases for one thing, "|" between them; they go through
 * [Normalizer.tokens] like what is typed, so spellings that fold alike ("udhaar", "udhar") need listing only once.
 */
internal object Lexicon {
    private val CONCEPTS: List<Pair<Concept, String>> = listOf(
        Concept.SALE to "sale|sales|turnover|sales revenue|revenue from sales|sold|sell|sells|selling|" +
            "becha|beche|bechi|bechna|bechne|bikri|bikree|bika|biki|" +
            "bike|bik|bikta|bikti|bikte|bikne|vikri|बेचा|बेचे|बेची|बेचना|बिक्री|बिका|बिकी|बिके|बिकता|बिकने|सेल|सेल्स",
        Concept.HOW_MUCH to "kitna|kitni|kitnaa|how much|कितना|कितनी",
        Concept.PURCHASE to "purchase|purchases|purchased|bought|did i buy|did we buy|i bought|kharida|kharidi|" +
            "kharide|kharid|kharidari|mangaya|" +
            "mangwaya|खरीदा|खरीदी|खरीदे|खरीद|खरीदारी|परचेज|मंगाया|मंगवाया",
        Concept.PROFIT to "profit|profits|munafa|fayda|faida|fayada|kamai|kamaya|earning|earnings|margin|labh|" +
            "मुनाफा|फायदा|कमाई|लाभ|प्रॉफिट|मार्जिन",
        Concept.EXPENSE to "expense|expenses|outgoings|business expenses|expenditure|spent|spend|spending|" +
            "kharcha|kharche|kharch|kharchi|" +
            "खर्च|खर्चा|खर्चे",
        Concept.OWE_ME to "udhaar|udhari|baki|bakaya|due|dues|owe|owes|owed|owe me|owes me|owe us|owes us|lena|lene|" +
            "leni|receivable|outstanding|pending|pay me|to pay me|has to pay|have to pay me|उधार|उधारी|बाकी|बकाया|" +
            "लेना|लेने|लेनी",
        Concept.OWE_THEM to "dena|dene|deni|i owe|we owe|do i owe|payable|pay karna|chukana|i have to pay|" +
            "i need to pay|we have to pay|to pay|देना|देने|देनी|चुकाना",
        Concept.BALANCE to "balance|hisab|hisaab|khata|ledger|account|हिसाब|बैलेंस|खाता",
        Concept.CASH to "cash|cash in hand|in hand|nakad|nakadi|nakd|galla|galle|haath mein|hath me|" +
            "नकद|नकदी|कैश|गल्ला|गल्ले",
        Concept.BANK to "bank|banks|bank account|बैंक",
        Concept.STOCK to "stock|stocks|stok|in stock|left|remaining|bacha|bache|bachi|available|maujood|mojud|" +
            "do i have|do we have|i have|we have|have|" +
            "स्टॉक|बचा|बचे|बची|मौजूद",
        Concept.ITEMS to "item|items|product|products|saman|samaan|maal|cheez|cheeze|cheezein|chij|goods|माल|सामान|" +
            "चीज|चीजें|आइटम",
        Concept.LOW to "low|kam|khatam|khatm|khtm|khatam ho|running out|run out|out of stock|finish|finished|short|" +
            "shortage|nahi bacha|कम|खत्म|समाप्त",
        Concept.COUNT to "how many|kitne|number of|count|ginti|कितने|गिनती",
        Concept.BILL to "bill|bills|invoice|invoices|receipt|parchi|parcha|challan|बिल|बिलों|रसीद|पर्ची",
        Concept.MAKE to "banao|banana|bana|bana do|bana de|banado|banade|create|make|new|naya|nayi|naye|start karo|" +
            "kato|kaato|kaat do|बनाओ|बनाना|बना|बना दो|नया|नई|नए|काटो",
        Concept.PAYMENT to "payment|payments|paid|jama|jama kiya|paise aaye|पेमेंट|भुगतान|जमा",
        Concept.RECEIVE to "receive|received|receiving|got|mila|mile|mili|aaya|aaye|aayi|le liya|liya|collect|" +
            "collected|vasool|vasuli|मिला|मिले|मिली|आया|आए|आई|वसूल|लिया",
        Concept.EXPIRY to "expiry|expire|expires|expired|expiring|expiry date|kharab|kharab hone|date nikal|" +
            "date khatam|एक्सपायरी|एक्सपायर|खराब|डेट खत्म",
        Concept.REORDER to "reorder|re order|order|order karna|order karne|mangana|mangwana|mangao|mangwao|kya lana|" +
            "kharidna|kharidne|buy|to buy|need to buy|should buy|restock|refill|मंगाना|मंगवाना|खरीदना|ऑर्डर",
        Concept.BEST to "best|top|sabse zyada|sabse jyada|sabse adhik|sabse jada|most|highest|best seller|" +
            "selling fastest|fastest selling|best selling|bestselling|fastest moving|fast moving|zyada|jyada|" +
            "सबसे ज्यादा|सबसे अधिक|ज्यादा",
        Concept.VALUE to "value|worth|keemat|kimat|mulya|कीमत|मूल्य|वैल्यू",
        Concept.OVERDUE to "overdue|late|due date|time nikal|purana|purane|purani|der se|bahut din|पुराना|पुराने|" +
            "पुरानी|समय निकल",
        Concept.WHO to "who|whom|kaun|kon|kis|kisne|kisko|kise|kisse|kiska|kiske|kiski|which party|" +
            "which customer|कौन|किस|किसने|किसको|किसका|किसके|किसकी|किसे",
        Concept.OPEN to "open|show|dikhao|dikha|dikhado|dikha do|kholo|khol|details|detail|page|दिखाओ|दिखा|खोलो",
    )

    private val PERIODS: List<Pair<PeriodWord, String>> = listOf(
        PeriodWord.TODAY to "aaj|today|aaj ka|aaj ki|aaj ke|आज|आज का|आज की",
        PeriodWord.YESTERDAY to "kal|yesterday|kal ka|kal ki|kal ke|कल|कल का|कल की",
        PeriodWord.THIS_WEEK to "is hafte|is hafta|iss hafte|this week|is week|hafte|hafta|week|इस हफ्ते|इस सप्ताह|" +
            "हफ्ते|हफ्ता|सप्ताह",
        PeriodWord.LAST_WEEK to "pichle hafte|pichla hafta|pichhle hafte|last week|previous week|pichle week|" +
            "पिछले हफ्ते|पिछले सप्ताह|पिछला हफ्ता",
        PeriodWord.THIS_MONTH to "is mahine|is mahina|iss mahine|this month|is month|mahine|mahina|month|इस महीने|" +
            "महीने|महीना",
        PeriodWord.LAST_MONTH to "pichle mahine|pichla mahina|pichhle mahine|last month|previous month|pichle month|" +
            "पिछले महीने|पिछला महीना",
        PeriodWord.THIS_YEAR to "is saal|iss saal|this year|is year|saal|year|varsh|इस साल|इस वर्ष|साल|वर्ष",
        PeriodWord.LAST_YEAR to "pichle saal|pichla saal|pichhle saal|last year|previous year|पिछले साल|पिछला साल",
        PeriodWord.ALL to "all time|lifetime|since the beginning|from the beginning|ab tak|abtak|" +
            "till now|till date|shuru se|since start|अब तक|शुरू से",
    )

    /** Words that carry nothing for the question ("ka", "hai", "please", "how"). */
    private const val FILLER = "ka|ki|ke|ko|se|me|mein|main|mai|ne|par|pe|pr|hai|hain|h|he|tha|thi|the|hua|hui|hue|" +
        "ho|hoga|hogi|raha|rahi|rahe|gaya|gayi|gaye|kya|kitne ka|kitne ki|kitne ke|batao|bata|btao|bolo|" +
        "did i issue|did we issue|have i issued|have we issued|" +
        "had|people|log|logon|almost|lagbhag|jaldi|soon|net|gross|need|होने|होना|होगा|सप्लायर|लोग|" +
        "bol|bataiye|please|plz|pls|bhai|bhaiya|ji|yaar|sir|mera|meri|mere|humara|hamara|hamare|apna|apni|apne|ab|" +
        "abhi|sab|sabhi|saare|sare|total|kul|wala|wali|wale|kuch|koi|aur|ya|or|and|a|an|of|for|to|is|are|was|were|" +
        "be|am|do|does|did|my|our|we|i|what|whats|which|tell|give|get|much|many|how|in|on|at|from|by|with|there|it|" +
        "its|this|that|s|karo|karna|kar|kiya|kiye|kare|hona|hone|hota|hoti|chahiye|should|supplier|suppliers|" +
        "customer|customers|grahak|party|parties|money|paise|paisa|rupees|rupee|rupaye|rupay|rs|inr|amount|status|" +
        "report|list|kaunsa|konsa|kaun sa|kaun se|kon sa|bane|bani|banaye|pichle|pichla|last|previous|me|current|" +
        "का|की|के|को|से|में|ने|पर|है|हैं|था|थी|थे|हुआ|हुई|हुए|हो|रहा|रही|रहे|गया|गई|गए|क्या|बताओ|बताइए|" +
        "मेरा|मेरी|मेरे|हमारा|अपना|अब|अभी|सब|सारे|कुल|वाला|वाली|वाले|कुछ|कोई|और|या|करो|करना|किया|चाहिए|ग्राहक|" +
        "पार्टी|पैसे|पैसा|रुपये|रुपए|कौन सा|कौन से|बने|बनी|rakha|rakhe|rakhi|रखा|रखे|" +
        "mujhe|muje|mujhko|humein|hamein|hume|hame|मुझे|हमें|मुझको"

    /**
     * "Kisne" (who, doing it) makes "dene" (to give) money owed to the shop: "kisne paise dene hain" asks who owes the
     * shop, "kisko paise dene hain" whom the shop owes. ("Mujhe paise dene hain" is "I have to pay", so "mujhe" alone
     * changes nothing.)
     */
    private const val WHO_DOES = "kisne|किसने"

    private val MULTIPLIERS: List<Pair<Double, String>> = listOf(
        100.0 to "sau|hundred|सौ",
        1_000.0 to "hazar|hazaar|hajar|thousand|k|हजार",
        100_000.0 to "lakh|lac|lakhs|laakh|लाख",
        10_000_000.0 to "crore|karod|karor|करोड",
    )

    private const val DAYS = "din|dino|dinon|day|days|दिन|दिनों"

    /** A word start in [MoreLanguages]: the phrase's last word may have any ending. */
    private const val STEM = '~'

    /** The shortest word start, in letters: shorter ones would catch unrelated words. */
    private const val MIN_STEM = 2

    private fun phrases(line: String): List<List<String>> =
        line.split('|').filter { !it.endsWith(STEM) }.map(Normalizer::tokens).filter { it.isNotEmpty() }.distinct()

    private fun stems(line: String): List<List<String>> =
        line.split('|').filter { it.endsWith(STEM) }.map { Normalizer.tokens(it.dropLast(1)) }
            .filter { it.isNotEmpty() }.distinct()

    private val allConcepts = CONCEPTS + MoreLanguages.CONCEPTS
    private val allPeriods = PERIODS + MoreLanguages.PERIODS
    private const val ALL_FILLER = FILLER + "|" + MoreLanguages.FILLER
    private const val ALL_DAYS = DAYS + "|" + MoreLanguages.DAYS

    /** Every phrase, as its words, with what it means; and the word starts, the same way. */
    val concepts: Map<List<String>, Concept> = buildMap {
        allConcepts.forEach { (c, line) -> phrases(line).forEach { putIfAbsent(it, c) } }
    }
    val conceptStems: Map<List<String>, Concept> = buildMap {
        allConcepts.forEach { (c, line) -> stems(line).forEach { putIfAbsent(it, c) } }
    }
    val periods: Map<List<String>, PeriodWord> = buildMap {
        allPeriods.forEach { (p, line) -> phrases(line).forEach { putIfAbsent(it, p) } }
    }
    val periodStems: Map<List<String>, PeriodWord> = buildMap {
        allPeriods.forEach { (p, line) -> stems(line).forEach { putIfAbsent(it, p) } }
    }
    val filler: Set<List<String>> = phrases(ALL_FILLER).toHashSet()
    val fillerStems: Map<List<String>, Boolean> = stems(ALL_FILLER).associateWith { true }
    val whoDoes: Set<String> = phrases(WHO_DOES + "|" + MoreLanguages.WHO_DOES).map { it.single() }.toHashSet()
    val multipliers: Map<String, Double> = buildMap {
        MULTIPLIERS.forEach { (m, line) -> phrases(line).forEach { put(it.single(), m) } }
    }
    private val days: Set<String> = phrases(ALL_DAYS).map { it.single() }.toHashSet()
    private val dayStems: Map<List<String>, Boolean> = stems(ALL_DAYS).associateWith { true }

    /** The longest phrase of any table, in words. */
    val longest: Int =
        (concepts.keys + conceptStems.keys + periods.keys + periodStems.keys + filler + fillerStems.keys)
            .maxOf { it.size }

    /**
     * What [piece] means by a word start of [stems]: its last word begins with one ("महिन्याची" for "महिन्या~").
     * Only words in Indian scripts: English and Hinglish words are listed whole.
     */
    fun <T> stemmed(piece: List<String>, stems: Map<List<String>, T>): T? {
        val last = piece.last()
        if (last.all { it < '\u0080' }) return null
        val head = piece.subList(0, piece.size - 1)
        for (k in last.length downTo MIN_STEM) {
            stems[head + last.substring(0, k)]?.let { return it }
        }
        return null
    }

    /** Whether [word] is "days" ("din", "दिवसांत", "நாளில்"). */
    fun isDays(word: String): Boolean = word in days || stemmed(listOf(word), dayStems) != null

    /** Single words of 5+ letters a typo of which is still read ("profti" = profit). */
    val typoTargets: List<Pair<String, Any>> =
        (concepts.entries.map { it.key to it.value } + periods.entries.map { it.key to it.value })
            .filter { (words, _) -> words.size == 1 && words[0].length >= 5 && words[0].all { it in 'a'..'z' } }
            .map { (words, meaning) -> words[0] to meaning }

    /** Whether [word] is one of the assistant's own words (so a one-word party or item name doesn't hide it). */
    fun isOwnWord(word: String): Boolean {
        val w = listOf(word)
        return isWholeOwnWord(word) || isDays(word) || stemmed(w, conceptStems) != null ||
            stemmed(w, periodStems) != null || stemmed(w, fillerStems) != null
    }

    /** Whether [word] is one of the assistant's words as it is, not only by a word start ("मालती" is not "माल~"). */
    fun isWholeOwnWord(word: String): Boolean {
        val w = listOf(word)
        return w in concepts || w in periods || w in filler || word in multipliers || word in days
    }
}
