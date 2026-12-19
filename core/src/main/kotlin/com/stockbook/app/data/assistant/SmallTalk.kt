package com.stockbook.app.data.assistant

/** What a greeting or other everyday words were (docs/ASSISTANT.md): answered kindly, never read as a shop question. */
enum class SmallTalkKind {
    // In order of how much a mixed message says: "ok, thanks" is thanked, "hello, how are you" is asked how it is.
    OKAY,
    HELLO,
    BYE,
    THANKS,
    HOW_ARE_YOU,
    WHO_ARE_YOU,
    HELP,
}

/**
 * Everyday words said to the assistant: "hi", "namaste", "thank you", "kaise ho", "what can you do", in the eight
 * languages and in Hinglish. Only a message made of these words alone counts ("hi, aaj kitna becha" is a sales
 * question). Words are folded as the question reader folds them, so "hiii" is "hi" and "Namaste!" is "namaste".
 */
object SmallTalk {
    /** What [text] says, or null when it says something else too (or nothing). */
    fun of(text: String): SmallTalkKind? {
        val words = Normalizer.tokens(text).filter { it !in FILLER }
        if (words.isEmpty() || words.size > MAX_WORDS) return null
        var i = 0
        var said: SmallTalkKind? = null
        while (i < words.size) {
            val hit = longestAt(words, i) ?: return null
            if (said == null || hit.second.ordinal > said.ordinal) said = hit.second
            i += hit.first
        }
        return said
    }

    /** The longest known phrase starting at [from]: its length in words and what it is. */
    private fun longestAt(words: List<String>, from: Int): Pair<Int, SmallTalkKind>? {
        for (n in minOf(LONGEST, words.size - from) downTo 1) {
            PHRASES[words.subList(from, from + n).joinToString(" ")]?.let { return n to it }
        }
        return null
    }

    private val SAID: Map<SmallTalkKind, List<String>> = mapOf(
        SmallTalkKind.HELLO to listOf(
            "hi", "hello", "hey", "hlo", "helo", "hii", "hai", "yo", "good morning", "good afternoon",
            "good evening", "morning", "gm", "namaste", "namaskar", "namaskaram", "namaskara", "pranam",
            "ram ram", "jai shri krishna", "salaam", "salam", "assalamualaikum", "sat shri akal", "vanakkam",
            "kem cho", "नमस्ते", "नमस्कार", "हेलो", "हैलो", "हाय", "राम राम", "प्रणाम", "નમસ્તે", "કેમ છો",
            "வணக்கம்", "నమస్కారం", "నమస్తే", "ನಮಸ್ಕಾರ", "ನಮಸ್ತೆ", "നമസ്കാരം", "ഹലോ",
        ),
        SmallTalkKind.OKAY to listOf(
            "ok", "okay", "okk", "k", "fine", "good", "nice", "great", "cool", "accha", "acha", "achha",
            "theek hai", "thik hai", "theek", "thik", "badhiya", "wah", "hmm", "ठीक है", "ठीक", "अच्छा", "बढ़िया",
            "बढिया", "ಸರಿ", "சரி", "సరే", "ശരി", "બરાબર", "ठीक आहे", "बरं",
        ),
        SmallTalkKind.BYE to listOf(
            "bye", "goodbye", "good bye", "bye bye", "see you", "good night", "gn", "tata", "alvida",
            "chalo bye", "बाय", "अलविदा", "शुभ रात्रि", "ಬೈ", "பை", "బై", "ബൈ", "આવજો", "पुन्हा भेटू",
        ),
        SmallTalkKind.THANKS to listOf(
            "thanks", "thank you", "thankyou", "thank u", "thanku", "thx", "ty", "shukriya", "dhanyavad",
            "dhanyawad", "dhanyavaad", "meherbani", "aabhar", "nandri", "nanni", "dhanyavadalu",
            "धन्यवाद", "शुक्रिया", "आभार", "આભાર", "நன்றி", "ధన్యవాదాలు", "ಧನ್ಯವಾದ", "ಧನ್ಯವಾದಗಳು", "നന്ദി",
        ),
        SmallTalkKind.HOW_ARE_YOU to listOf(
            "how are you", "how r u", "how are u", "how is it going", "whats up", "what is up", "sup",
            "kaise ho", "kaise hai", "kaise hain", "kaisa hai", "kya haal hai", "kya hal hai", "kasa aahes",
            "kase aahat", "kem cho tame", "कैसे हो", "कैसे हैं", "कैसा है", "क्या हाल है", "कसे आहात", "कसा आहेस",
            "કેમ છો તમે", "எப்படி இருக்கீங்க", "ఎలా ఉన్నారు", "ಹೇಗಿದ್ದೀರಾ", "സുഖമാണോ",
        ),
        SmallTalkKind.WHO_ARE_YOU to listOf(
            "who are you", "who r u", "what are you", "your name", "what is your name", "whats your name",
            "tum kaun ho", "aap kaun ho", "aap kaun hain", "kaun ho", "tera naam kya hai", "aapka naam kya hai",
            "तुम कौन हो", "आप कौन हो", "आप कौन हैं", "कौन हो", "तुम्ही कोण आहात", "તમે કોણ છો", "நீங்கள் யார்",
            "మీరు ఎవరు", "ನೀವು ಯಾರು", "നിങ്ങൾ ആരാണ്",
        ),
        SmallTalkKind.HELP to listOf(
            "help", "help me", "can you help me", "how can you help me", "what can you do",
            "what can i ask", "what do you do", "how to use",
            "how does this work", "madad", "madad karo", "help karo", "kya kar sakte ho", "kya puchu",
            "मदद", "मदद करो", "सहायता", "तुम क्या कर सकते हो", "आप क्या कर सकते हैं", "मदत", "મદદ", "உதவி",
            "సహాయం", "ಸಹಾಯ", "സഹായം",
        ),
    )

    // Said around the words without changing them: "hello ji", "thanks bhai", "hi StockBook".
    private val FILLER: Set<String> = listOf(
        "ji", "jee", "sir", "madam", "bhai", "bhaiya", "dost", "yaar", "there", "dear", "stockbook", "stock book",
        "assistant", "very", "much", "so", "so much", "a lot", "bahut", "bohot", "please", "pls", "plz", "again",
        "जी", "भाई", "दोस्त", "यार", "बहुत", "and", "aur", "और", "too",
    ).flatMap { Normalizer.tokens(it) }.toSet()

    private val PHRASES: Map<String, SmallTalkKind> = SAID.flatMap { (kind, said) ->
        said.map { Normalizer.tokens(it).filter { w -> w !in FILLER }.joinToString(" ") to kind }
    }.filter { it.first.isNotEmpty() }.toMap()

    private val LONGEST = PHRASES.keys.maxOf { it.count { c -> c == ' ' } + 1 }

    /** Longer is a question with a greeting in it, or a sentence of its own. */
    private const val MAX_WORDS = 8
}
