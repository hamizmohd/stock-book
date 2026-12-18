package com.stockbook.app.data

/**
 * Finding an item the way a shopkeeper types it (B5 in the road-to-10 plan): a short code or barcode, part of the
 * name, the start of each word ("bas ri" finds Basmati Rice), a small typo ("biscut" finds Biscuits), a Hindi or
 * regional name in English letters or its own script ("chawal", "चावल" and "arisi" find Rice, and "rice" finds an
 * item called Chawal), and spellings that differ only in doubled letters or w / v ("daal", "chaawal").
 *
 * Everything happens on the phone, with a fixed word list; nothing is looked up online.
 */
object ItemSearch {
    /** How well [item] matches [query]: higher is better, 0 = not a match. */
    fun score(item: Item, query: String): Int = Query(query).score(item)

    /**
     * What was typed, taken apart once and then tried on every item of a list: use one for the whole list, so a
     * thousand items are searched between two letters typed.
     */
    class Query(typed: String) {
        private val q = typed.trim()
        private val lower = q.lowercase()
        private val typedWords by lazy(LazyThreadSafetyMode.NONE) { words(q).map(::Typed) }

        /** How well [item] matches: higher is better, 0 = not a match. */
        fun score(item: Item): Int {
            if (q.isEmpty()) return 1
            if (item.code.isNotBlank() && item.code.equals(q, true)) return 100
            if (item.barcode.isNotBlank() && item.barcode == q) return 95
            val name = item.name
            return when {
                name.startsWith(lower, ignoreCase = true) -> 90
                name.contains(lower, ignoreCase = true) -> 80
                item.code.contains(q, true) -> 75
                q.length >= 3 && item.barcode.contains(q) -> 60
                else -> wordScore(nameWords(name), typedWords)
            }
        }

        fun matches(item: Item): Boolean = score(item) > 0
    }

    /** One word typed, with the words that mean the same. */
    private class Typed(val word: String) {
        /**
         * A whole word's groups, or those of the start of one being typed ("chaw"), or of a word in an Indian script
         * with an ending ("साखरेचा", "ખાંડનો": of sugar).
         */
        val groups: List<List<String>> = synonyms[word]
            ?: GROUPS.filter { g -> word.length >= 3 && g.any { it.startsWith(word) || withEnding(it) } }

        // A case ending is short ("ेचा", "નો"): a longer rest is another word ("दालचीनी" is cinnamon, not dal).
        private fun withEnding(groupWord: String): Boolean = groupWord.length >= 3 && groupWord[0] >= '\u0900' &&
            word.length - groupWord.length <= MAX_ENDING && word.startsWith(groupWord)
    }

    /** The words of names already taken apart: the same items are searched again at every letter. */
    private val knownNames = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

    private fun nameWords(name: String): List<String> = knownNames[name] ?: words(name).also {
        if (knownNames.size >= MOST_NAMES) knownNames.clear()
        knownNames[name] = it
    }

    /** The items that match [query], best first; equally good ones keep their order in [items]. */
    fun filter(items: List<Item>, query: String): List<Item> {
        if (query.isBlank()) return items
        val q = Query(query)
        return items.map { it to q.score(it) }.filter { it.second > 0 }
            .sortedByDescending { it.second }.map { it.first }
    }

    fun matches(item: Item, query: String): Boolean = score(item, query) > 0

    /**
     * Every word typed must match a word of the name: its start (70), a word meaning the same (65), or the same word
     * with a small typo (50). The weakest word decides.
     */
    private fun wordScore(name: List<String>, typed: List<Typed>): Int {
        if (typed.isEmpty() || name.isEmpty()) return 0
        return typed.minOf { w -> name.maxOf { n -> wordMatch(n, w) } }
    }

    private fun wordMatch(name: String, typed: Typed): Int = when {
        name.startsWith(typed.word) -> 70
        sameMeaning(name, typed) -> 65
        nearlySame(name, typed.word) -> 50
        else -> 0
    }

    /** Words of [s], folded ([fold]); punctuation separates words. */
    private fun words(s: String): List<String> =
        s.lowercase().split(BETWEEN_WORDS).filter { it.isNotEmpty() }.map(::fold)

    /**
     * Spellings of the same sound in English letters made alike: doubled letters once, "ee" as "i", "oo" as "u",
     * "w" as "v", "z" as "j", "ph" as "f" and the breathy "h" after k, g, c, j, t, d, p, b dropped ("chawal",
     * "chaawal" and "chaval" are one word). Other scripts are left as they are.
     */
    internal fun fold(w: String): String {
        if (w.any { it !in 'a'..'z' && it !in '0'..'9' }) return w
        val s = w.replace("ee", "i").replace("oo", "u").replace("ph", "f").replace('w', 'v').replace('z', 'j')
        val out = StringBuilder(s.length)
        s.forEachIndexed { i, c ->
            val breathy = c == 'h' && i > 0 && s[i - 1] in "kgcjtdpbs"
            if (!breathy && out.lastOrNull() != c) out.append(c)
        }
        return out.toString()
    }

    private fun sameMeaning(name: String, typed: Typed): Boolean =
        typed.groups.any { g -> g.any { w -> name == w || (w.length >= 4 && name.startsWith(w)) } }

    /**
     * A typo: one letter wrong, missing, extra or two swapped (two for words of 8 or more letters), against the whole
     * word or its start. The start is tried a letter shorter or longer than what was typed, so a missing letter is
     * caught too ("biscit" is the start of "biscuits" with the u left out). Short words, and words in the list of the
     * same things in other languages ("cheeni" is not a typo of "chilli"), must be typed exactly.
     */
    private fun nearlySame(name: String, typed: String): Boolean {
        if (typed.length < 5 || typed in synonyms) return false
        val allowed = if (typed.length >= 8) 2 else 1
        if (distance(name, typed) <= allowed) return true
        return (typed.length - 1..typed.length + allowed).any { n ->
            name.length > n && distance(name.take(n), typed) <= allowed
        }
    }

    /** Edits (change, add, remove, swap two neighbours) that turn [a] into [b]. */
    private fun distance(a: String, b: String): Int {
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

    /** The two letters before [i] in [a] are the two before [j] in [b], the other way round. */
    private fun swapped(a: String, b: String, i: Int, j: Int) =
        i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]

    private val BETWEEN_WORDS = Regex("[^\\p{L}\\p{M}\\p{N}]+")

    private const val MOST_NAMES = 20_000

    /** The longest case ending a word in an Indian script can carry and still be the word ("साखरेचा" = sugar's). */
    private const val MAX_ENDING = 3

    /**
     * Words for the same thing in English, in Hindi and other Indian languages written in English letters, and in
     * their own scripts: the everyday goods of a kirana. Each line is one thing.
     */
    private val GROUPS: List<List<String>> = listOf(
        "rice chawal chaval bhat arisi akki biyyam ari tandul chokha चावल तांदूळ ચોખા அரிசி బియ్యం ಅಕ್ಕಿ അരി",
        "flour atta aata gehu wheat godhuma गेहूं आटा લોટ கோதுமை గోధుమ ಗೋಧಿ ഗോതമ്പ്",
        "maida मैदा મેંદો மைதா మైదా ಮೈದಾ മൈദ",
        "semolina suji sooji rava rawa सूजी रवा રવો ரவை రవ్వ ರವೆ റവ",
        "besan बेसन બેસન",
        "sugar chini cheeni shakkar sakkarai sakkare panchadara साखर चीनी शक्कर ખાંડ சர்க்கரை చక్కెర ಸಕ್ಕರೆ പഞ്ചസാര",
        "jaggery gud gur vellam bella गुड़ गूळ ગોળ வெல்லம் బెల్లం ಬೆಲ್ಲ ശർക്കര",
        "salt namak uppu mith meeth नमक मीठ મીઠું உப்பு ఉప్పు ಉಪ್ಪು ഉപ്പ്",
        "oil tel tael ennai nune enne तेल તેલ எண்ணெய் నూనె ಎಣ್ಣೆ എണ്ണ",
        "ghee ghi neyyi nei tup tuup घी तूप ઘી நெய் నెయ్యి ತುಪ್ಪ നെയ്യ്",
        "milk doodh dudh dood paal halu palu दूध दुध દૂધ பால் పాలు ಹಾಲು പാൽ",
        "curd dahi yogurt thayir perugu mosaru दही દહીં தயிர் పెరుగు ಮೊಸರು തൈര്",
        "butter makhan makkhan loni मक्खन लोणी માખણ வெண்ணெய் వెన్న ಬೆಣ್ಣೆ വെണ്ണ",
        "tea chai chaha patti theeyilai टी चाय चहा ચા தேநீர் టీ ಚಹಾ ചായ",
        "coffee kaapi kapi कॉफी કોફી காபி కాఫీ ಕಾಫಿ കാപ്പി",
        "dal daal dhal paruppu pappu bele lentil lentils दाल डाळ દાળ பருப்பு పప్పు ಬೇಳೆ പരിപ്പ്",
        "toor tur arhar tuvar तूर अरहर तुअर તુવેર துவரம் కంది ತೊಗರಿ തുവര",
        "chana chickpea chickpeas chole channa kadalai senagalu चना हरभरा ચણા கொண்டைக்கடலை శనగలు ಕಡಲೆ കടല",
        "rajma kidney राजमा રાજમા ராஜ்மா రాజ్మా ರಾಜ್ಮಾ രാജ്മ",
        "turmeric haldi halad manjal pasupu arishina हल्दी हळद હળદર மஞ்சள் పసుపు ಅರಿಶಿನ മഞ്ഞൾ",
        "chilli chili mirch mirchi milagai mirapakaya menasinakai मिर्च मिरची મરચું மிளகாய் మిరప ಮೆಣಸಿನಕಾಯಿ മുളക്",
        "coriander dhaniya dhania kothamalli kottimeera kothambari धनिया धणे ધાણા கொத்தமல்லி కొత్తిమీర ಕೊತ್ತಂಬರಿ മല്ലി",
        "cumin jeera jira seeragam jilakara jeerige जीरा जिरे જીરું சீரகம் జీలకర్ర ಜೀರಿಗೆ ജീരകം",
        "mustard sarson rai kadugu avalu sasive सरसों राई मोहरी રાઈ கடுகு ఆవాలు ಸಾಸಿವೆ കടുക്",
        "pepper kalimirch milagu miriyalu मिरी મરી மிளகு మిరియాలు ಕಾಳುಮೆಣಸು കുരുമുളക്",
        "cardamom elaichi elakkai yelakulu elakki इलायची वेलची એલચી ஏலக்காய் యాలకులు ಏಲಕ್ಕಿ ഏലം",
        "clove laung lavang kirambu lavangalu लौंग लवंग લવિંગ கிராம்பு లవంగాలు ಲವಂಗ ഗ്രാമ്പൂ",
        "cinnamon dalchini pattai daalchinni दालचीनी દાલચીની பட்டை దాల్చిన ಚಕ್ಕೆ കറുവപ്പട്ട",
        "onion pyaz pyaj kanda vengayam ullipaya eerulli प्याज कांदा ડુંગળી வெங்காயம் ఉల్లిపాయ ಈರುಳ್ಳಿ ഉള്ളി",
        "potato aloo alu batata urulaikizhangu bangaladumpa आलू बटाटा બટાકા உருளைக்கிழங்கு బంగాళదుంప ಆಲೂಗಡ್ಡೆ ഉരുളക്കിഴങ്ങ്",
        "tomato tamatar thakkali tamata टमाटर टोमॅटो ટામેટા தக்காளி టమాటో ಟೊಮೆಟೊ തക്കാളി",
        "garlic lehsun lahsun lasun poondu vellulli bellulli लहसुन लसूण લસણ பூண்டு వెల్లుల్లి ಬೆಳ್ಳುಳ್ಳಿ വെളുത്തുള്ളി",
        "ginger adrak adrakh ale inji allam shunti अदरक आले આદુ இஞ்சி అల్లం ಶುಂಠಿ ഇഞ്ചി",
        "egg eggs anda ande muttai guddu motte अंडा अंडे ઈંડા முட்டை గుడ్డు ಮೊಟ್ಟೆ മുട്ട",
        "coconut nariyal naral thengai kobbari tengu नारियल नारळ નાળિયેર தேங்காய் కొబ్బరి ತೆಂಗಿನಕಾಯಿ തേങ്ങ",
        "soap sabun sabu sopu साबुन साबण સાબુ சோப்பு సబ్బు ಸಾಬೂನು സോപ്പ്",
        "detergent surf sarf डिटर्जेंट",
        "biscuit biscuits biskut biskit बिस्कुट બિસ્કિટ பிஸ்கட் బిస్కెట్ ಬಿಸ್ಕತ್ತು ബിസ്കറ്റ്",
        "matchbox matches machis maachis tikdi आगपेटी माचिस દીવાસળી தீப்பெட்டி అగ్గిపెట్టె ಬೆಂಕಿಪೊಟ್ಟಣ തീപ്പെട്ടി",
        "poha aval atukulu avalakki पोहा પૌંઆ அவல் అటుకులు ಅವಲಕ್ಕಿ അവൽ",
        "noodles maggi नूडल्स",
        "honey shahad madh then tene jenu शहद मध મધ தேன் తేనె ಜೇನು തേൻ",
        "tamarind imli chinch puli chintapandu hunase इमली चिंच આમલી புளி చింతపండు ಹುಣಸೆ പുളി",
        "vermicelli sevai semiya shavige seviyan सेवई शेवया સેવ சேமியா సేమియా ಶಾವಿಗೆ സേമിയ",
    ).map { line -> line.split(' ').filter { it.isNotBlank() }.map { fold(it.lowercase()) }.distinct() }

    /**
     * The words that mean the same as [word] in every language and script ("cheeni": sugar, चीनी, ખાંડ…), folded;
     * the start of one counts from 3 letters, as in a search. Empty when it is in no group.
     */
    internal fun sameMeaning(word: String): List<String> = Typed(fold(word.lowercase())).groups.flatten()

    /** For each word, the groups it is in (a word like "chana" can be in two). */
    private val synonyms: Map<String, List<List<String>>> = buildMap<String, MutableList<List<String>>> {
        GROUPS.forEach { g -> g.forEach { w -> getOrPut(w) { mutableListOf() }.add(g) } }
    }
}
