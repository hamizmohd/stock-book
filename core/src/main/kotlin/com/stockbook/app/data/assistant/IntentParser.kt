package com.stockbook.app.data.assistant

import com.stockbook.app.data.Item
import com.stockbook.app.data.ItemSearch
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.assistant.AssistantIntent.BANK
import com.stockbook.app.data.assistant.AssistantIntent.BEST_SELLERS
import com.stockbook.app.data.assistant.AssistantIntent.BILL_COUNT
import com.stockbook.app.data.assistant.AssistantIntent.CASH
import com.stockbook.app.data.assistant.AssistantIntent.EXPENSES
import com.stockbook.app.data.assistant.AssistantIntent.EXPIRING
import com.stockbook.app.data.assistant.AssistantIntent.ITEM_STOCK
import com.stockbook.app.data.assistant.AssistantIntent.LOW_STOCK
import com.stockbook.app.data.assistant.AssistantIntent.NEW_SALE
import com.stockbook.app.data.assistant.AssistantIntent.OPEN_ITEM
import com.stockbook.app.data.assistant.AssistantIntent.OPEN_PARTY
import com.stockbook.app.data.assistant.AssistantIntent.OVERDUE
import com.stockbook.app.data.assistant.AssistantIntent.PARTY_BALANCE
import com.stockbook.app.data.assistant.AssistantIntent.PROFIT
import com.stockbook.app.data.assistant.AssistantIntent.PURCHASES
import com.stockbook.app.data.assistant.AssistantIntent.RECEIVE_PAYMENT
import com.stockbook.app.data.assistant.AssistantIntent.REORDER
import com.stockbook.app.data.assistant.AssistantIntent.SALES
import com.stockbook.app.data.assistant.AssistantIntent.STOCK_VALUE
import com.stockbook.app.data.assistant.AssistantIntent.UNKNOWN
import com.stockbook.app.data.assistant.AssistantIntent.WHOM_I_OWE
import com.stockbook.app.data.assistant.AssistantIntent.WHO_OWES_ME
import com.stockbook.app.data.assistant.Concept as C

/**
 * The shop's parties and items taken apart once for the assistant: build one when the data changes, off the main
 * thread (all the work is done here, none is left for the first question), and use it until the next change.
 */
class AssistantIndex(parties: List<Party>, items: List<Item>) {
    internal class Named<T>(val value: T, val words: List<String>)

    private val partyList: List<Party> = parties.toList()
    internal val items: List<Item> = items.toList()
    internal val partySearch = PartySearch.Index(partyList)

    /** Each item's words as typed words are compared ([Normalizer.fold], Devanagari spelt out). */
    internal val itemWords: List<List<String>> = this.items.map { keysOf(it.name) }

    /** Full names by their first word, for names typed in full ("Ramesh Kumar ka baki"). */
    internal val partyNames: Map<String, List<Named<Party>>> = byFirstWord(partyList.map { Named(it, keysOf(it.name)) })
    internal val itemNames: Map<String, List<Named<Item>>> =
        byFirstWord(this.items.mapIndexed { i, item -> Named(item, itemWords[i]) })

    /** Every word of every name, sorted, to tell a name from a typo of the assistant's own words. */
    private val nameWords = java.util.TreeSet<String>().apply {
        partyNames.values.forEach { l -> l.forEach { addAll(it.words) } }
        itemWords.forEach(::addAll)
    }

    internal fun isNameWord(word: String): Boolean = nameWords.ceiling(word)?.startsWith(word) == true

    /** Every word of the items, once, with the items that have it: a word shared by many ("Pack") is checked once. */
    private val itemsByWord: Map<String, IntArray> = run {
        val map = HashMap<String, MutableList<Int>>()
        itemWords.forEachIndexed { i, words -> words.distinct().forEach { w -> map.getOrPut(w) { ArrayList() } += i } }
        map.mapValues { (_, list) -> list.toIntArray() }
    }

    /** The item words by their first letter. */
    private val wordsByFirstLetter: Map<Char, List<String>> =
        itemsByWord.keys.filter { it.isNotEmpty() }.groupBy { it[0] }

    /**
     * The items (by position) that [raw] words could name, in list order: one of the item's words starts as a word
     * typed does, is a word of the same meaning ("cheeni" for sugar), or is that word with a typo. Only words are
     * compared here, so a big shop where every name ends in "Pack" isn't searched whole for "play"; the item search
     * then scores just these.
     */
    internal fun itemCandidates(raw: List<String>): List<Int> {
        val wanted = HashSet<String>()
        raw.forEach { w ->
            val typed = keyOf(w)
            wordsByFirstLetter[typed.firstOrNull()].orEmpty().filterTo(wanted) { mayBe(it, typed) }
            ItemSearch.sameMeaning(w).forEach { m ->
                val same = keyOf(m)
                wordsByFirstLetter[same.firstOrNull()].orEmpty().filterTo(wanted) { it.startsWith(same) }
            }
        }
        if (wanted.isEmpty()) return emptyList()
        if (wanted.size == 1) return itemsByWord.getValue(wanted.first()).asList()
        // An item can have two of the words: marked once, in list order, with no sorting of boxed numbers.
        val marked = BooleanArray(items.size)
        wanted.forEach { word -> itemsByWord.getValue(word).forEach { marked[it] = true } }
        return marked.indices.filter { marked[it] }
    }

    /**
     * Whether the item word [word] could be what was typed: either starts as the other does, or (for 5 letters or
     * more, as [ItemSearch] allows typos) they differ in at most two letters over the length typed.
     */
    private fun mayBe(word: String, typed: String): Boolean = word.startsWith(typed) || typed.startsWith(word) ||
        (typed.length >= TYPO_LETTERS && (-1..1).any { more -> fewChanges(word.take(typed.length + more), typed) })

    /** At most [TYPO_CHANGES] letters changed, added or left out between [a] and [b]. */
    private fun fewChanges(a: String, b: String): Boolean {
        if (kotlin.math.abs(a.length - b.length) > TYPO_CHANGES) return false
        var row = IntArray(b.length + 1) { it }
        var next = IntArray(b.length + 1)
        for (i in 1..a.length) {
            next[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                next[j] = minOf(row[j] + 1, next[j - 1] + 1, row[j - 1] + cost)
            }
            if (next.min() > TYPO_CHANGES) return false
            val previous = row
            row = next
            next = previous
        }
        return row[b.length] <= TYPO_CHANGES
    }

    private fun keyOf(word: String): String = Normalizer.key(Normalizer.fold(word.lowercase()))

    private fun keysOf(name: String): List<String> = Normalizer.words(name).map { Normalizer.key(Normalizer.fold(it)) }

    private fun <T> byFirstWord(list: List<Named<T>>): Map<String, List<Named<T>>> =
        list.filter { it.words.isNotEmpty() }.groupBy { it.words[0] }

    private companion object {
        /** The shortest word the item search reads a typo in. */
        const val TYPO_LETTERS = 5

        /** The most letters the item search lets a typo change (in words of 8 letters or more). */
        const val TYPO_CHANGES = 2
    }
}

/**
 * Works out which question was asked (docs/ASSISTANT.md), with word lists and rules: no AI model, nothing sent
 * anywhere. Every figure of the answer comes from the app's own reports; this only says which report and for whom.
 *
 * 1. Full names of parties and items are found first, so a name never reads as one of the assistant's words.
 * 2. The assistant's words, periods, amounts and filler; then typos of its longer words.
 * 3. The words left over are names typed in part or with a typo; those that fit nothing are [Understood.notFound].
 * 4. Each question's rule is scored on what was found; the best wins, and questions scoring nearly as well are
 *    [Understood.alternatives], so the app asks instead of guessing.
 */
object IntentParser {
    private val followUpPrefixes = listOf("what about", "how about", "and for", "and", "aur", "और")
        .map(Normalizer::tokens)

    /** Only an entire period phrase can reuse a report. Extra words might change its meaning. */
    fun followUpPeriod(text: String): PeriodWord? {
        val words = Normalizer.tokens(text)
        val prefix = followUpPrefixes.firstOrNull { words.take(it.size) == it }
        val period = words.drop(prefix?.size ?: 0)
        return Lexicon.periods[period]
    }

    fun parse(text: String, index: AssistantIndex): Understood {
        // A question is a few words: pasted text is read only as far as a question could go, so it stays quick.
        val raw = Normalizer.joinPhones(Normalizer.words(text.take(MAX_CHARS)).take(MAX_WORDS))
        if (raw.isEmpty()) return Understood(UNKNOWN)
        return decide(Reading(raw, index).found)
    }

    private fun String.isDigits() = isNotEmpty() && all { it in '0'..'9' }

    // ---------- reading the words ----------

    /** What was found in the words. */
    private class Found {
        val concepts: MutableSet<C> = HashSet()
        var period: PeriodWord? = null
        var amount: Paise? = null
        var days: Int? = null
        var parties: List<Party> = emptyList()
        var partyScore = 0
        var items: List<Item> = emptyList()
        var itemScore = 0
        val notFound: MutableList<String> = ArrayList()
    }

    /** One question read word by word; [found] is the result. */
    private class Reading(private val raw: List<String>, private val index: AssistantIndex) {
        private val folded = raw.map(Normalizer::fold)
        private val keys = folded.map(Normalizer::key)
        private val used = BooleanArray(raw.size)
        private val exactParties = LinkedHashSet<Party>()
        private val exactItems = LinkedHashSet<Item>()
        private var whoDoes = false
        val found = Found()

        init {
            var i = 0
            while (i < raw.size) i += step(i)
            typos()
            // "Kisne paise dene hain": who has to give, so money owed to the shop.
            if (whoDoes && found.concepts.remove(C.OWE_THEM)) found.concepts += C.OWE_ME
            countOrAmount()
            names()
            if (exactParties.isNotEmpty()) {
                found.parties = exactParties.toList()
                found.partyScore = PartySearch.EXACT
            }
            if (exactItems.isNotEmpty()) {
                found.items = exactItems.toList()
                found.itemScore = PartySearch.EXACT
            }
        }

        /** Reads what starts at word [i]; says how many words it moved on (at least one). */
        private fun step(i: Int): Int {
            val period = SlotFinder.period(folded, i)
            val concept = SlotFinder.concept(folded, i)
            val own = maxOf(period?.words ?: 0, concept?.words ?: 0, SlotFinder.filler(folded, i))
            val party = longestName(index.partyNames, i)
            val item = longestName(index.itemNames, i)
            val name = maxOf(party?.first ?: 0, item?.first ?: 0)
            // A full name wins over the assistant's words, but a one-word name ("Cash") doesn't hide one of them;
            // unless it is that word only by its start: a party "मालती" is not "माल~" (goods), "மாதவன்" not "மாத~".
            val byStartOnly = name == 1 && !Lexicon.isWholeOwnWord(folded[i])
            val isName = name > own || (name == own && (name > 1 || byStartOnly))
            if (!isName && folded[i] in Lexicon.whoDoes) whoDoes = true
            val taken = if (isName) {
                party?.takeIf { it.first == name }?.let { exactParties += it.second }
                item?.takeIf { it.first == name }?.let { exactItems += it.second }
                name
            } else {
                own(i, own, concept, period)
            }
            repeat(taken) { used[i + it] = true }
            return maxOf(taken, 1)
        }

        /** One of the assistant's own phrases ([own] words long, 0 for none) or a number at word [i]: words taken. */
        private fun own(i: Int, own: Int, concept: SlotFinder.Found<C>?, period: SlotFinder.Found<PeriodWord>?): Int =
            when {
                own == 0 -> number(i)
                concept != null && concept.words == own -> own.also { found.concepts += concept.value }
                period != null && period.words == own -> own.also { found.period = found.period ?: period.value }
                else -> own
            }

        /** "आज किती बिले", "ಎಷ್ಟು ಬಿಲ್": the same word asks how much and how many; with bills and no sales, a count. */
        private fun countOrAmount() {
            if (!found.concepts.remove(C.HOW_MUCH_OR_MANY)) return
            val bills = C.BILL in found.concepts && C.SALE !in found.concepts
            found.concepts += if (bills) C.COUNT else C.HOW_MUCH
        }

        /** Typos of the assistant's own longer words, unless the word is (the start of) a name in the shop. */
        private fun typos() {
            raw.indices.filter { !used[it] && !index.isNameWord(keys[it]) }.forEach { k ->
                when (val meant = SlotFinder.typo(folded[k])) {
                    is C -> found.concepts += meant
                    is PeriodWord -> found.period = found.period ?: meant
                    else -> return@forEach
                }
                used[k] = true
            }
        }

        /** The full name (length in words, and the parties or items with it) starting at word [at]. */
        private fun <T> longestName(names: Map<String, List<AssistantIndex.Named<T>>>, at: Int): Pair<Int, List<T>>? {
            val fits = names[keys[at]].orEmpty().filter { n ->
                at + n.words.size <= keys.size && keys.subList(at, at + n.words.size) == n.words
            }
            val best = fits.maxOfOrNull { it.words.size } ?: return null
            return best to fits.filter { it.words.size == best }.map { it.value }
        }

        /** A number: an amount ("500", "5 hazar") or days ("7 din"); a phone number is left for the party search. */
        private fun number(at: Int): Int {
            val w = folded[at]
            if (w.length >= PHONE_DIGITS && w.isDigits()) return 0
            return when (val n = SlotFinder.number(folded, at)) {
                is SlotFinder.Number.Amount -> n.words.also { found.amount = found.amount ?: n.paise }
                is SlotFinder.Number.Days -> n.words.also { found.days = found.days ?: n.days }
                null -> 0
            }
        }

        /**
         * The words left: names typed in part, with a typo, or in the other script. Each run of them is tried whole;
         * if nothing fits, shorter pieces are tried, but a piece must match whole words (so "Ramsh Singhania", nobody
         * in the shop, isn't taken for Ramesh because "ramsh" is one letter off). A run that fits nothing is not
         * found. At most [MAX_PIECES] pieces are tried in all, so a big shop stays quick.
         */
        private fun names() {
            var budget = MAX_PIECES
            runs().forEach { run ->
                val words = run.map { raw[it] }
                if (words.sumOf(::letterCount) < MIN_NAME) return@forEach
                var matched = false
                // No name is longer than a few words: a long run (pasted text) is only tried in name-sized pieces.
                var len = minOf(run.size, MAX_NAME_WORDS)
                while (len >= 1 && !matched && budget > 0) {
                    for (start in 0..minOf(run.size - len, budget - 1)) {
                        val piece = run.subList(start, start + len)
                        matched = party(piece, len == run.size) or item(piece, len == run.size) or matched
                        budget--
                    }
                    len--
                }
                if (!matched) found.notFound += words.take(MAX_NAME_WORDS).joinToString(" ")
            }
        }

        private fun party(piece: List<Int>, whole: Boolean): Boolean {
            val least = if (whole) 1 else PIECE_PARTY
            val scored = index.partySearch.scored(piece.map { raw[it] }).filter { it.second >= least }
            val top = scored.maxOfOrNull { it.second } ?: return false
            if (top > found.partyScore) {
                found.partyScore = top
                found.parties = PartySearch.best(scored)
            }
            return true
        }

        private fun item(piece: List<Int>, whole: Boolean): Boolean {
            val typed = piece.joinToString(" ") { raw[it] }
            val letters = letterCount(typed)
            if (letters < MIN_NAME || index.items.isEmpty()) return false
            val least = if (whole) MIN_ITEM else PIECE_ITEM
            val asTyped = ItemSearch.Query(typed)
            // A name in Devanagari is also tried spelt out, for items saved in English letters (बासमती = Basmati).
            val devanagari = typed.any { it in 'ऀ'..'ॿ' }
            val spelt = if (devanagari) ItemSearch.Query(piece.joinToString(" ") { keys[it] }) else null
            val first = keys[piece[0]]
            val scored = index.itemCandidates(piece.map { raw[it] }).mapNotNull { i ->
                val item = index.items[i]
                val s = maxOf(asTyped.score(item), spelt?.score(item) ?: 0)
                // A short word found only inside a word of the name is not that item ("ram" is not "Cream").
                val inside = letters < SHORT_NAME && s == INSIDE_A_WORD && index.itemWords[i].none {
                    it.startsWith(first)
                }
                // One word of the same meaning ("चीनी", "சர்க்கரை" for Sugar) names the item, as in the item search.
                val sameMeaning = piece.size == 1 && s == SAME_MEANING
                if ((s >= least || sameMeaning) && !inside) item to s else null
            }
            val top = scored.maxOfOrNull { it.second } ?: return false
            if (top > found.itemScore) {
                found.itemScore = top
                found.items = PartySearch.best(scored)
            }
            return true
        }

        /** Runs of consecutive words not used yet, as their positions. */
        private fun runs(): List<List<Int>> {
            val out = ArrayList<List<Int>>()
            var cur = ArrayList<Int>()
            used.forEachIndexed { i, u ->
                if (!u) {
                    cur += i
                } else if (cur.isNotEmpty()) {
                    out += cur
                    cur = ArrayList()
                }
            }
            if (cur.isNotEmpty()) out += cur
            return out
        }
    }

    // ---------- choosing the question ----------

    private enum class Slot { NO, OPTIONAL, NEEDED }

    /**
     * A question: the things it needs (each set: at least one of them), things that may come with it, things that
     * rule it out, and whether it takes a party or an item.
     */
    private class Rule(
        val intent: AssistantIntent,
        val needs: List<Set<C>>,
        related: Set<C> = emptySet(),
        val forbids: Set<C> = emptySet(),
        val party: Slot = Slot.NO,
        val item: Slot = Slot.NO,
        /** How well the name must match when it is all there is ("haal" is not Amul Milk). */
        val strongName: Boolean = false,
    ) {
        /** What doesn't count against it: what it needs, what may come with it, and "open", "who", "how much". */
        val fine: Set<C> = needs.flatten().toSet() + related + C.OPEN + C.WHO + C.HOW_MUCH
    }

    private val RULES: List<Rule> = listOf(
        Rule(
            SALES, listOf(setOf(C.SALE)), related = setOf(C.CASH, C.ITEMS, C.BILL),
            forbids = setOf(C.MAKE, C.COUNT, C.BEST, C.PROFIT, C.PURCHASE, C.REORDER),
            party = Slot.OPTIONAL, item = Slot.OPTIONAL,
        ),
        Rule(
            BILL_COUNT, listOf(setOf(C.COUNT), setOf(C.BILL, C.SALE)), related = setOf(C.MAKE),
            party = Slot.OPTIONAL,
        ),
        Rule(
            WHO_OWES_ME, listOf(setOf(C.OWE_ME)), related = setOf(C.BALANCE, C.BEST, C.ITEMS, C.PAYMENT),
            forbids = setOf(C.OWE_THEM, C.MAKE, C.SALE, C.RECEIVE),
        ),
        Rule(
            PARTY_BALANCE, listOf(setOf(C.OWE_ME, C.OWE_THEM, C.BALANCE)), related = setOf(C.PAYMENT, C.BILL),
            party = Slot.NEEDED,
        ),
        Rule(LOW_STOCK, listOf(setOf(C.LOW)), related = setOf(C.STOCK, C.ITEMS), forbids = setOf(C.SALE, C.PROFIT)),
        // "Sugar kitna baki hai" asks what is left: with an item, "baki" is stock, not money; so is "toor dal kitna".
        Rule(
            ITEM_STOCK, listOf(setOf(C.STOCK, C.LOW, C.OWE_ME, C.HOW_MUCH)), related = setOf(C.ITEMS, C.COUNT),
            forbids = setOf(C.VALUE, C.SALE, C.PURCHASE), item = Slot.NEEDED,
        ),
        Rule(
            CASH, listOf(setOf(C.CASH)), related = setOf(C.BALANCE, C.STOCK),
            forbids = setOf(C.SALE, C.PURCHASE, C.EXPENSE, C.BANK, C.PROFIT),
        ),
        Rule(BANK, listOf(setOf(C.BANK)), related = setOf(C.BALANCE, C.CASH), forbids = setOf(C.SALE, C.PURCHASE)),
        Rule(
            PROFIT, listOf(setOf(C.PROFIT)), related = setOf(C.SALE, C.ITEMS),
            party = Slot.OPTIONAL, item = Slot.OPTIONAL,
        ),
        Rule(EXPENSES, listOf(setOf(C.EXPENSE))),
        Rule(
            PURCHASES, listOf(setOf(C.PURCHASE)), related = setOf(C.BILL, C.ITEMS),
            forbids = setOf(C.REORDER, C.MAKE, C.COUNT), party = Slot.OPTIONAL, item = Slot.OPTIONAL,
        ),
        Rule(REORDER, listOf(setOf(C.REORDER)), related = setOf(C.ITEMS, C.STOCK, C.LOW, C.PURCHASE)),
        Rule(EXPIRING, listOf(setOf(C.EXPIRY)), related = setOf(C.ITEMS, C.STOCK)),
        Rule(OVERDUE, listOf(setOf(C.OVERDUE)), related = setOf(C.BILL, C.OWE_ME, C.PAYMENT)),
        Rule(WHOM_I_OWE, listOf(setOf(C.OWE_THEM)), related = setOf(C.BALANCE, C.PAYMENT), forbids = setOf(C.OWE_ME)),
        Rule(
            NEW_SALE, listOf(setOf(C.MAKE), setOf(C.BILL, C.SALE)), forbids = setOf(C.COUNT, C.PURCHASE),
            party = Slot.OPTIONAL, item = Slot.OPTIONAL,
        ),
        Rule(
            RECEIVE_PAYMENT, listOf(setOf(C.RECEIVE, C.PAYMENT)), forbids = setOf(C.OWE_THEM, C.OWE_ME, C.MAKE),
            party = Slot.OPTIONAL,
        ),
        Rule(OPEN_PARTY, emptyList(), related = setOf(C.BALANCE), party = Slot.NEEDED, strongName = true),
        Rule(OPEN_ITEM, emptyList(), related = setOf(C.ITEMS), item = Slot.NEEDED, strongName = true),
        Rule(BEST_SELLERS, listOf(setOf(C.BEST)), related = setOf(C.SALE, C.ITEMS)),
        Rule(STOCK_VALUE, listOf(setOf(C.STOCK, C.ITEMS), setOf(C.VALUE))),
    )

    private fun decide(f: Found): Understood {
        val scored = RULES.mapNotNull { r -> score(r, f)?.let { r to it } }.sortedByDescending { it.second }
        val (best, top) = scored.firstOrNull()?.takeIf { it.second >= MIN_SCORE }
            ?: return Understood(UNKNOWN, period = f.period, notFound = f.notFound.joinToString(", "))
        val alternatives = scored.drop(1).filter { it.second >= top - NEARLY && it.second >= MIN_SCORE }
            .map { it.first.intent }.filter { it != best.intent }.distinct()
        val takesNames = best.party != Slot.NO || best.item != Slot.NO
        return Understood(
            intent = best.intent,
            period = f.period,
            amount = f.amount,
            days = f.days,
            parties = if (best.party != Slot.NO) f.parties else emptyList(),
            items = if (best.item != Slot.NO) f.items else emptyList(),
            notFound = if (takesNames) f.notFound.joinToString(", ") else "",
            alternatives = alternatives,
        )
    }

    /** How well [r] fits what was found, or null when it doesn't. */
    private fun score(r: Rule, f: Found): Double? {
        val fits = r.needs.all { group -> group.any { it in f.concepts } } && r.forbids.none { it in f.concepts } &&
            (!r.strongName || strongName(r, f))
        val party = slot(r.party, f.parties.isNotEmpty(), f.partyScore, f.notFound.isNotEmpty())
        val item = slot(r.item, f.items.isNotEmpty(), f.itemScore, f.notFound.isNotEmpty())
        if (!fits || party == null || item == null) return null
        return NEED * r.needs.size - EXTRA * f.concepts.count { it !in r.fine } + party + item
    }

    /** A name typed in full or nearly, for a question that is only the name. */
    private fun strongName(r: Rule, f: Found): Boolean =
        (r.party != Slot.NO && f.parties.isNotEmpty() && f.partyScore >= STRONG_PARTY) ||
            (r.item != Slot.NO && f.items.isNotEmpty() && f.itemScore >= STRONG_ITEM)

    /** What a party or item adds: a name it takes, minus one it would ignore; null when a needed one is missing. */
    private fun slot(slot: Slot, present: Boolean, match: Int, unmatchedName: Boolean): Double? = when {
        present && slot != Slot.NO -> NAME + match / NAME_QUALITY

        present -> -IGNORED_NAME

        // A name was typed but is in no party or item: still this question, so the app can say it wasn't found.
        slot == Slot.NEEDED && unmatchedName -> UNMATCHED_NAME

        slot == Slot.NEEDED -> null

        else -> 0.0
    }

    private const val NEED = 10.0
    private const val EXTRA = 4.0
    private const val NAME = 5.0
    private const val NAME_QUALITY = 50.0
    private const val IGNORED_NAME = 3.0
    private const val UNMATCHED_NAME = 1.0

    /** A piece of the leftover words counts only as whole words of a party, or a strong item match. */
    private const val PIECE_PARTY = 95
    private const val PIECE_ITEM = 80
    private const val MIN_SCORE = 5.0
    private const val NEARLY = 2.0
    private const val MIN_NAME = 3
    private const val MAX_NAME_WORDS = 6
    private const val MAX_WORDS = 64
    private const val MAX_CHARS = 1_000

    /** A name alone opens its page only if it is typed in full or nearly (start of a word, or a strong item match). */
    private const val STRONG_PARTY = 75
    private const val STRONG_ITEM = 80
    private const val MIN_ITEM = 50
    private const val PHONE_DIGITS = 10

    /** Pieces of leftover words tried as names, in all: a question has few such words. */
    private const val MAX_PIECES = 12

    /** A name of fewer letters must start a word of the item, not sit inside one. */
    private const val SHORT_NAME = 5

    /** [ItemSearch.Query.score] for a name containing what was typed, not at its start. */
    private const val INSIDE_A_WORD = 80

    /** [ItemSearch.Query.score] for a word that means the same as a word of the name ("cheeni" for sugar). */
    private const val SAME_MEANING = 65

    /** The vowel signs of Indian scripts (ी, ા, ு), which Unicode calls marks, not letters. */
    private val VOWEL_SIGNS = setOf(CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK)

    /** Letters and digits in [s], vowel signs counted: "चीनी", "ખાંડ" are 4 letters, not 2 or 3. */
    private fun letterCount(s: String): Int = s.count { it.isLetterOrDigit() || it.category in VOWEL_SIGNS }
}
