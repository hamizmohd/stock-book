package com.stockbook.app.data.assistant

import com.stockbook.app.data.ItemSearch

/**
 * Text clean-up for the assistant (docs/ASSISTANT.md): the same question typed or spoken in different ways gives the
 * same words. Everything here is plain string work on the phone.
 */
object Normalizer {
    /**
     * The words of [text]: lowercase; digits of every Indian script as 0-9; "1,200" and "1,00,000" without their
     * commas ("1.5" keeps its point); a number stuck to letters split off ("500rs", "5k"); punctuation, "₹" and emoji
     * dropped; zero-width joiners and the Devanagari nukta dropped ("फ़ायदा" = "फायदा"); and each word in English
     * letters folded like an item search ([ItemSearch.fold]: "aaj" = "aj", "chaawal" = "chawal").
     */
    fun tokens(text: String): List<String> = words(text).map(::fold)

    /** One word folded as [tokens] folds it; a number is left whole ("500" is not "50"). */
    internal fun fold(word: String): String = if (word.any { it in '0'..'9' }) word else ItemSearch.fold(word)

    /** [tokens] before folding: how many letters were typed counts for prefixes and typos. */
    internal fun words(text: String): List<String> {
        if (text.all { it < '\u0080' && it != ',' && it != '.' }) return plainWords(text)
        var s = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFC).lowercase()
        s = asciiDigits(s).replace(INVISIBLE, "")
        s = s.replace(GROUPED_NUMBER) { it.value.replace(",", "") }
        s = s.replace(NUMBER_THEN_LETTER, "$1 $2").replace(LETTER_THEN_NUMBER, "$1 $2")
        s = s.replace(LONE_POINT, " ")
        return s.split(BETWEEN_WORDS).filter { it.isNotEmpty() }
    }

    /**
     * A word as English letters, folded: a Devanagari word is spelt out by sound (रमेश = Ramesh, गुप्ता = Gupta), so a
     * name saved in one script is found when typed in the other. Other scripts are left as they are.
     */
    fun latin(word: String): String = tokens(word).joinToString(" ") { key(it) }

    /**
     * A phone number typed in parts ("98765 43210", "+91 98765 43210") as one word of digits, so it is found as a
     * phone and not read as amounts.
     */
    internal fun joinPhones(words: List<String>): List<String> {
        val out = ArrayList<String>(words.size)
        for (w in words) {
            val last = out.lastOrNull()
            if (last != null && phoneParts(last, w)) out[out.size - 1] = last + w else out += w
        }
        return out
    }

    private fun phoneParts(a: String, b: String): Boolean {
        val digits = a.isDigits() && b.isDigits() && a.length + b.length in PHONE_DIGITS..MAX_PHONE_DIGITS
        val parts = minOf(a.length, b.length) >= PHONE_PART || ((a == "91" || a == "0") && b.length >= PHONE_DIGITS)
        return digits && parts
    }

    private fun String.isDigits() = isNotEmpty() && all { it in '0'..'9' }

    private const val PHONE_DIGITS = 10
    private const val MAX_PHONE_DIGITS = 13
    private const val PHONE_PART = 3

    /** [latin] for one word already through [tokens]. */
    internal fun key(token: String): String =
        if (token.any { it in DEVANAGARI }) ItemSearch.fold(spellOut(token)) else token

    /**
     * [words] for plain English text with no number punctuation (most names and questions) in one pass, the same
     * words the full clean-up gives: a big party list is taken apart quickly.
     */
    private fun plainWords(text: String): List<String> {
        val out = ArrayList<String>()
        val word = StringBuilder()
        var lastDigit = false
        for (ch in text) {
            val c = ch.lowercaseChar()
            val letter = c in 'a'..'z'
            val digit = c in '0'..'9'
            val wordEnds = !letter && !digit
            val numberMeetsLetter = word.isNotEmpty() && digit != lastDigit
            if (wordEnds || numberMeetsLetter) {
                if (word.isNotEmpty()) out += word.toString()
                word.setLength(0)
            }
            if (letter || digit) {
                word.append(c)
                lastDigit = digit
            }
        }
        if (word.isNotEmpty()) out += word.toString()
        return out
    }

    private fun asciiDigits(s: String): String {
        if (s.none { it.isDigit() && it !in '0'..'9' }) return s
        return buildString(s.length) {
            s.forEach { c -> append(if (c.isDigit() && c !in '0'..'9') '0' + Character.getNumericValue(c) else c) }
        }
    }

    /**
     * Devanagari to English letters by sound: each consonant with its vowel sign, or "a" when it has none and another
     * letter follows (the "a" of a last consonant is not said: राम = ram). Close enough for names, which are then
     * compared allowing a small typo.
     */
    private fun spellOut(w: String): String {
        val out = StringBuilder(w.length * 2)
        var i = 0
        while (i < w.length) {
            val c = w[i]
            val consonant = CONSONANTS[c]
            if (consonant != null) {
                out.append(consonant)
                val next = w.getOrNull(i + 1)
                when {
                    next == null -> Unit

                    next == VIRAMA -> i++

                    next in VOWEL_SIGNS -> {
                        out.append(VOWEL_SIGNS.getValue(next))
                        i++
                    }

                    else -> out.append('a')
                }
            } else {
                val sound = VOWELS[c] ?: VOWEL_SIGNS[c] ?: MARKS[c]
                if (sound != null) {
                    out.append(sound)
                } else if (c !in DEVANAGARI) {
                    out.append(c)
                }
            }
            i++
        }
        return out.toString()
    }

    private val DEVANAGARI = 'ऀ'..'ॿ'
    private const val VIRAMA = '्'

    private val CONSONANTS: Map<Char, String> = mapOf(
        'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "n", 'च' to "ch", 'छ' to "chh", 'ज' to "j",
        'झ' to "jh", 'ञ' to "n", 'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n", 'त' to "t",
        'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n", 'प' to "p", 'फ' to "ph", 'ब' to "b", 'भ' to "bh",
        'म' to "m", 'य' to "y", 'र' to "r", 'ल' to "l", 'ळ' to "l", 'व' to "v", 'श' to "sh", 'ष' to "sh",
        'स' to "s", 'ह' to "h",
    )

    private val VOWELS: Map<Char, String> = mapOf(
        'अ' to "a", 'आ' to "a", 'इ' to "i", 'ई' to "i", 'उ' to "u", 'ऊ' to "u", 'ऋ' to "ri", 'ए' to "e",
        'ऐ' to "ai", 'ओ' to "o", 'औ' to "au", 'ऑ' to "o", 'ऍ' to "e",
    )

    private val VOWEL_SIGNS: Map<Char, String> = mapOf(
        'ा' to "a", 'ि' to "i", 'ी' to "i", 'ु' to "u", 'ू' to "u", 'ृ' to "ri", 'े' to "e", 'ै' to "ai",
        'ो' to "o", 'ौ' to "au", 'ॉ' to "o", 'ॅ' to "e",
    )

    /** Anusvara and chandrabindu (a nasal "n") and visarga. */
    private val MARKS: Map<Char, String> = mapOf('ं' to "n", 'ँ' to "n", 'ः' to "h")

    /** Zero-width joiner and non-joiner, and the nukta (dot below), which typed and spoken text use differently. */
    private val INVISIBLE = Regex("[\\u200B\\u200C\\u200D\\uFEFF\\u093C]")

    /**
     * A number written with commas: in thousands ("120,000") or the Indian way ("1,20,000": pairs, then the last
     * three). "10,20,30" is a list, not a number.
     */
    private val GROUPED_NUMBER = Regex("(?<![\\d,])(?:\\d{1,3}(?:,\\d{3})+|\\d{1,2}(?:,\\d{2})*,\\d{3})(?!,?\\d)")
    private val NUMBER_THEN_LETTER = Regex("(\\d)(\\p{L})")
    private val LETTER_THEN_NUMBER = Regex("(\\p{L}\\p{M}*)(\\d)")

    /** A point that is not between two digits. */
    private val LONE_POINT = Regex("(?<!\\d)\\.|\\.(?!\\d)")
    private val BETWEEN_WORDS = Regex("[^\\p{L}\\p{M}\\p{N}.]+")
}
