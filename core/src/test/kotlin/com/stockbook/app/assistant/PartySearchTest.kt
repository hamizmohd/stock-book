package com.stockbook.app.assistant

import com.stockbook.app.data.Party
import com.stockbook.app.data.PartyType
import com.stockbook.app.data.assistant.PartySearch
import org.junit.Assert.*
import org.junit.Test

/** "Ask StockBook" batch A: a typed name finds the right party, even with typos or in the other script. */
class PartySearchTest {
    private val parties = listOf(
        Party(id = "p1", name = "Ramesh Kumar"),
        Party(id = "p2", name = "Ramesh Traders", type = PartyType.SUPPLIER),
        Party(id = "p3", name = "Suresh Gupta", phone = "9876543210"),
        Party(id = "p4", name = "Mahesh Agarwal", type = PartyType.SUPPLIER),
        Party(id = "p5", name = "Sharma Kirana Store", phone = "9123456789"),
        Party(id = "p6", name = "रमेश पटेल"),
    )

    private fun find(typed: String, list: List<Party> = parties) = PartySearch.find(list, typed).map { it.name }

    private fun finds(typed: String, name: String, list: List<Party> = parties) =
        assertTrue("'$typed' should find $name: ${find(typed, list)}", name in find(typed, list))

    private fun misses(typed: String, name: String, list: List<Party> = parties) =
        assertFalse("'$typed' should not find $name: ${find(typed, list)}", name in find(typed, list))

    @Test fun wholeWordsFindTheParty() {
        assertEquals(listOf("Suresh Gupta"), find("suresh"))
        assertEquals(listOf("Suresh Gupta"), find("gupta"))
        assertEquals(listOf("Suresh Gupta"), find("Suresh Gupta"))
        assertEquals(listOf("Suresh Gupta"), find("SURESH GUPTA"))
        assertEquals(listOf("Suresh Gupta"), find("gupta suresh"))
    }

    @Test fun theStartOfAWordOfThreeLettersOrMoreFindsIt() {
        finds("sha", "Sharma Kirana Store")
        finds("kira", "Sharma Kirana Store")
        finds("sure", "Suresh Gupta")
        finds("agar", "Mahesh Agarwal")
    }

    @Test fun aOneLetterTypoInALongWordStillFindsIt() {
        finds("sureh", "Suresh Gupta")
        finds("suresg", "Suresh Gupta")
        finds("agarwel", "Mahesh Agarwal")
        finds("sharmaa kirana", "Sharma Kirana Store")
    }

    @Test fun twoLettersWrongIsNotAMatch() {
        misses("ramesh", "Mahesh Agarwal")
        misses("mahesh", "Ramesh Kumar")
    }

    @Test fun shortWordsMustBeTypedRight() {
        misses("gpt", "Suresh Gupta")
        misses("gupa", "Mahesh Agarwal")
        assertEquals("three letters, one wrong: no typo allowance", emptyList<String>(), find("sxa"))
    }

    @Test fun everyTypedWordMustMatch() {
        assertEquals(listOf("Ramesh Kumar"), find("ramesh kumar"))
        assertEquals(emptyList<String>(), find("ramesh gupta"))
        assertEquals(emptyList<String>(), find("suresh singhania"))
    }

    @Test fun twoPartiesMatchingEquallyBothComeBack() {
        val found = find("ramesh")
        assertTrue("Ramesh Kumar in $found", "Ramesh Kumar" in found)
        assertTrue("Ramesh Traders in $found", "Ramesh Traders" in found)
    }

    @Test fun anExactFullNameBeatsAPartialOne() {
        assertEquals("Ramesh Kumar", find("ramesh kumar").first())
        assertEquals("Ramesh Traders", find("ramesh traders").first())
        val withShort = parties + Party(id = "p7", name = "Ramesh")
        assertEquals("Ramesh", find("ramesh", withShort).first())
        assertEquals("Suresh Gupta", find("suresh gupta").first())
    }

    @Test fun aWholeWordBeatsAPrefixOrATypo() {
        val list = listOf(Party(name = "Sureshwar Rao"), Party(name = "Suresh Rao"), Party(name = "Sureshan Rao"))
        assertEquals("Suresh Rao", find("suresh", list).first())
    }

    @Test fun nothingComesBackForANameThatMatchesNobody() {
        assertEquals(emptyList<String>(), find("singhania"))
        assertEquals(emptyList<String>(), find("xyz"))
        assertEquals(emptyList<String>(), find("zzzzzz"))
        assertEquals(emptyList<String>(), find("ramsh singhania"))
    }

    @Test fun blankTextFindsNobody() {
        assertEquals(emptyList<String>(), find(""))
        assertEquals(emptyList<String>(), find("   "))
    }

    @Test fun noPartiesFindNobody() {
        assertEquals(emptyList<String>(), find("ramesh", emptyList()))
    }

    @Test fun devanagariAndLatinNamesMatchEachOther() {
        finds("Ramesh Patel", "रमेश पटेल")
        finds("patel", "रमेश पटेल")
        finds("रमेश", "Ramesh Kumar")
        finds("रमेश", "Ramesh Traders")
        finds("रमेश", "रमेश पटेल")
        finds("सुरेश", "Suresh Gupta")
        finds("सुरेश गुप्ता", "Suresh Gupta")
        finds("पटेल", "रमेश पटेल")
        misses("सुरेश", "Ramesh Kumar")
    }

    @Test fun theDevanagariFullNameComesFirst() {
        assertEquals("रमेश पटेल", find("रमेश पटेल").first())
        assertEquals("रमेश पटेल", find("ramesh patel").first())
    }

    @Test fun aTenDigitPhoneNumberFindsTheParty() {
        assertEquals(listOf("Suresh Gupta"), find("9876543210"))
        assertEquals(listOf("Sharma Kirana Store"), find("9123456789"))
    }

    @Test fun theLastFourDigitsFindTheParty() {
        assertEquals(listOf("Suresh Gupta"), find("3210"))
        assertEquals(listOf("Sharma Kirana Store"), find("6789"))
        assertEquals("only the last four digits count", emptyList<String>(), find("1234"))
    }

    @Test fun aPhoneNumberThatMatchesNobodyFindsNobody() {
        assertEquals(emptyList<String>(), find("9999999999"))
        assertEquals(emptyList<String>(), find("0000"))
    }

    @Test fun partiesWithoutAPhoneAreNotFoundByDigits() {
        assertEquals(emptyList<String>(), find("0000", listOf(Party(name = "No Phone"))))
    }

    @Test fun resultsKeepTheOriginalPartyObjects() {
        val found = PartySearch.find(parties, "suresh")
        assertEquals(1, found.size)
        assertSame(parties[2], found.single())
    }

    @Test fun specialCharactersDoNotBreakTheSearch() {
        assertEquals(emptyList<String>(), find("'; drop table parties; --"))
        assertEquals(emptyList<String>(), find("😀"))
        finds("suresh?!", "Suresh Gupta")
    }

    @Test fun aPhoneWithTheCountryCodeOrALeadingZeroFindsTheParty() {
        assertEquals(listOf("Suresh Gupta"), find("919876543210"))
        assertEquals(listOf("Suresh Gupta"), find("+91 9876543210"))
        assertEquals(listOf("Suresh Gupta"), find("09876543210"))
    }

    @Test fun aBigPartyListIsStillFastEnough() {
        val big = (1..10_000).map { Party(id = "b$it", name = "Customer$it Verma") } + parties
        val start = System.nanoTime()
        val found = PartySearch.find(big, "ramesh kumar").map { it.name }
        val ms = (System.nanoTime() - start) / 1_000_000
        assertEquals("Ramesh Kumar", found.first())
        assertTrue("10,000 parties took $ms ms", ms < 500)
    }
}
