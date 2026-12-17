package com.stockbook.app.assistant

import com.stockbook.app.data.assistant.Normalizer
import org.junit.Assert.*
import org.junit.Test

/** "Ask StockBook" batch A: text clean-up. Only what follows from the clean-up rules is tested, not exact spellings. */
class NormalizerTest {
    private fun t(s: String) = Normalizer.tokens(s)

    private fun same(a: String, b: String) = assertEquals("'$a' and '$b' should give the same tokens", t(b), t(a))

    @Test fun lowercaseAndSplitIntoWords() {
        assertEquals(listOf("aj", "kitna", "beca"), t("Aaj kitna becha?"))
        assertEquals(t("aaj kitna becha"), t("AAJ Kitna BECHA"))
        assertEquals(3, t("  aaj   kitna \t becha ").size)
    }

    @Test fun emptyAndBlankTextGiveNoWords() {
        assertEquals(emptyList<String>(), t(""))
        assertEquals(emptyList<String>(), t("   \n\t "))
        assertEquals(emptyList<String>(), t("?!.,"))
    }

    @Test fun indianDigitsOfManyScriptsBecomeAsciiDigits() {
        assertEquals("Devanagari", listOf("123"), t("१२३"))
        assertEquals("Devanagari 0-9", listOf("9876543210"), t("९८७६५४३२१०"))
        assertEquals("Arabic-Indic", listOf("345"), t("٣٤٥"))
        assertEquals("Bengali", listOf("123"), t("১২৩"))
        assertEquals("Gujarati", listOf("123"), t("૧૨૩"))
        assertEquals("Tamil", listOf("123"), t("௧௨௩"))
        assertEquals("Malayalam", listOf("123"), t("൧൨൩"))
        assertEquals("mixed with ASCII", listOf("1500"), t("१5००"))
    }

    @Test fun digitsInsideASentenceKeepTheirPlace() {
        assertEquals(listOf("5", "k"), t("५k"))
        assertEquals("5 then the word", "5", t("५ हजार").first())
    }

    @Test fun commasInsideNumbersAreDropped() {
        assertEquals(listOf("1200"), t("1,200"))
        assertEquals(listOf("1200"), t("₹1,200"))
        assertEquals("lakh style grouping", listOf("120000"), t("1,20,000"))
        assertEquals(listOf("1200"), t("१,२००"))
        assertEquals(listOf("120000"), t("120,000"))
    }

    @Test fun aListOfNumbersWithCommasStaysAList() {
        assertEquals(listOf("10", "20", "30"), t("10,20,30"))
        assertEquals(listOf("5", "20"), t("5,20"))
        assertEquals("not a number in thousands", listOf("1", "200", "5"), t("1,200,5"))
    }

    @Test fun decimalPointInANumberStays() {
        assertEquals(listOf("1.5"), t("1.5"))
        assertEquals(listOf("1.5"), t("१.५"))
        assertEquals(listOf("1.5") + t("lakh"), t("1.5 lakh"))
    }

    @Test fun aNumberStuckToLettersIsSplit() {
        assertEquals(listOf("500", "rs"), t("500rs"))
        assertEquals(listOf("5", "k"), t("5k"))
        assertEquals(listOf("rs", "500"), t("rs500"))
        assertEquals(listOf("2") + t("lakh"), t("2lakh"))
        assertEquals(listOf("7") + t("din"), t("7din"))
    }

    @Test fun rupeeSignAndPunctuationAreRemoved() {
        assertEquals(listOf("500"), t("₹500"))
        assertEquals(listOf("500"), t("₹ 500"))
        same("Aaj, kitna... becha??", "aaj kitna becha")
        same("\"aaj\" (kitna) becha!", "aaj kitna becha")
        same("aaj-kitna; becha:", "aaj kitna becha")
    }

    @Test fun emojiAreRemoved() {
        same("aaj 😀 kitna becha 💰", "aaj kitna becha")
        assertEquals(emptyList<String>(), t("😀👍"))
    }

    @Test fun nuktaIsRemovedSoBothSpellingsMatch() {
        assertEquals("nukta typed as a separate mark", t("फायदा"), t("फ़ायदा"))
        assertEquals("one-piece letter fa-nukta", t("फायदा"), t("फ़ायदा"))
        assertEquals(t("जरूर"), t("ज़रूर"))
    }

    @Test fun zeroWidthJoinerIsRemoved() {
        assertEquals(t("abc"), t("ab‍c"))
        assertEquals(t("क्या"), t("क‍्या"))
        assertEquals("nothing but joiners", emptyList<String>(), t("‍‍"))
    }

    @Test fun latinWordsAreFoldedLikeItemSearch() {
        same("kitnaa", "kitna")
        same("cheeni", "chini")
        same("doodh", "dudh")
        same("wala", "vala")
        same("zyada", "jyada")
        same("phal", "fal")
        same("khatam", "katam")
        same("bhai", "bai")
        same("Sugar", "sugar")
    }

    @Test fun foldedSpellingsOfTheSameQuestionAgree() {
        same("kitnaa becha aaj", "kitna becha aj")
        same("kaun udhaar rakha hai", "kaun udhar rakha hai")
    }

    @Test fun differentWordsStayDifferent() {
        assertNotEquals(t("rice"), t("sugar"))
        assertNotEquals(t("kal"), t("aaj"))
        assertNotEquals(t("500"), t("5000"))
    }

    // ---- latin(): a key that Devanagari and Latin spellings of a name share ----

    private fun sameKey(deva: String, latinName: String) = assertEquals(
        "'$deva' should give the same key as '$latinName'",
        Normalizer.latin(latinName),
        Normalizer.latin(deva),
    )

    @Test fun devanagariNamesGiveTheSameKeyAsTheirLatinSpelling() {
        sameKey("रमेश", "Ramesh")
        sameKey("सुरेश", "Suresh")
        sameKey("राजू", "Raju")
        sameKey("गुप्ता", "Gupta")
    }

    @Test fun differentNamesGiveDifferentKeys() {
        assertNotEquals(Normalizer.latin("रमेश"), Normalizer.latin("Suresh"))
        assertNotEquals(Normalizer.latin("राजू"), Normalizer.latin("Ramesh"))
        assertNotEquals(Normalizer.latin("Ramesh"), Normalizer.latin("Mahesh"))
    }

    @Test fun aLatinWordIsOnlyFolded() {
        assertEquals(Normalizer.latin("ramesh"), Normalizer.latin("RAMESH"))
        assertEquals(Normalizer.latin("cheeni"), Normalizer.latin("chini"))
        assertEquals("same as the folded token", t("Ramesh").single(), Normalizer.latin("Ramesh"))
    }

    @Test fun otherScriptsAreLeftAsTheyAre() {
        assertEquals("தமிழ்", Normalizer.latin("தமிழ்"))
        assertEquals("ગુજરાતી", Normalizer.latin("ગુજરાતી"))
    }

    @Test fun theKeyOfADevanagariWordHasNoDevanagariLeft() {
        val key = Normalizer.latin("रमेश")
        assertTrue("key '$key' should be Latin", key.isNotEmpty() && key.all { it.code < 0x0900 })
    }
}
