package com.stockbook.app

import com.stockbook.app.data.Item
import com.stockbook.app.data.ItemSearch
import org.junit.Assert.*
import org.junit.Test

/** B5: items are found the way shopkeepers type them, with typos, Hindi and regional words, on the phone. */
class ItemSearchTest {
    private val names = listOf(
        "Basmati Rice", "Sona Masoori Rice", "Wheat Flour (Atta) 5 kg", "Toor Dal", "Moong Dal", "Sugar",
        "Salt 1 kg", "Sunflower Oil 1 L", "Mustard Oil 1 L", "Tea 250 g", "Turmeric Powder 100 g", "Biscuits",
        "Instant Noodles", "Bath Soap", "Detergent Powder 1 kg", "Toothpaste 150 g", "Matchbox", "Cow Ghee 500 ml",
        "Toned Milk 500 ml", "Red Chilli Powder", "Jeera 100 g", "Chawal Kolam", "Eggs (tray of 30)", "Onion",
        "Potato", "Garlic", "Coconut Oil", "Jaggery", "Poha", "Rava / Sooji",
    )
    private val items = names.mapIndexed { i, n -> Item(id = "i$i", name = n, barcode = "89010000$i") }

    private fun find(q: String, list: List<Item> = items) = ItemSearch.filter(list, q).map { it.name }

    private fun finds(q: String, name: String, list: List<Item> = items) =
        assertTrue("'$q' should find $name: ${find(q, list)}", name in find(q, list))

    @Test fun partsOfTheNameAndTheStartOfEachWord() {
        finds("basm", "Basmati Rice")
        finds("bas ri", "Basmati Rice")
        finds("RICE", "Sona Masoori Rice")
        assertEquals("a name that starts with it comes first", "Sugar", find("sug").first())
        assertTrue("an empty search shows everything", find("  ").size == items.size)
    }

    @Test fun smallTyposStillFindIt() {
        finds("biscut", "Biscuits")
        finds("basmatti", "Basmati Rice")
        finds("tumeric", "Turmeric Powder 100 g")
        finds("detergnt", "Detergent Powder 1 kg")
        finds("noodels", "Instant Noodles")
        assertFalse("three letters must be typed right", "Tea 250 g" in find("tae"))
    }

    /** Found on the phone: "cream biscit" found nothing, because a missing letter was only checked against "biscui". */
    @Test fun aMissingLetterStillFindsALongerName() {
        finds("biscit", "Biscuits")
        finds("cream biscit", "Cream Biscuits", items + Item(id = "cb", name = "Cream Biscuits"))
        assertEquals("only the biscuits", listOf("Biscuits"), find("biscit"))
    }

    @Test fun hindiAndRegionalWordsInEnglishLettersOrTheirOwnScript() {
        finds("chawal", "Basmati Rice")
        finds("chaawal", "Sona Masoori Rice")
        finds("चावल", "Basmati Rice")
        finds("arisi", "Basmati Rice")
        finds("chaw", "Basmati Rice")
        finds("atta", "Wheat Flour (Atta) 5 kg")
        finds("cheeni", "Sugar")
        finds("चीनी", "Sugar")
        finds("namak", "Salt 1 kg")
        finds("tel", "Sunflower Oil 1 L")
        finds("haldi", "Turmeric Powder 100 g")
        finds("daal", "Toor Dal")
        finds("arhar dal", "Toor Dal")
        finds("sabun", "Bath Soap")
        finds("doodh", "Toned Milk 500 ml")
        finds("ghi", "Cow Ghee 500 ml")
        finds("mirchi", "Red Chilli Powder")
        finds("cumin", "Jeera 100 g")
        finds("anda", "Eggs (tray of 30)")
        finds("pyaz", "Onion")
        finds("kanda", "Onion")
        finds("aloo", "Potato")
        finds("lehsun", "Garlic")
        finds("gud", "Jaggery")
        finds("suji", "Rava / Sooji")
        finds("maachis", "Matchbox")
        finds("chai", "Tea 250 g")
        assertTrue("and English finds a Hindi name", "Chawal Kolam" in find("rice"))
    }

    @Test fun noWrongItems() {
        assertEquals(listOf("Sugar"), find("cheeni"))
        assertFalse("salt is not sugar", "Sugar" in find("salt"))
        assertFalse("oil is not soap", "Bath Soap" in find("tel"))
        assertFalse("chilli is not pepper or rice", find("mirchi").any { "Rice" in it })
        assertTrue("nothing for nonsense", find("xyzzy").isEmpty())
    }

    @Test fun codesAndBarcodesComeFirst() {
        val coded = items + Item(id = "c", name = "Loose Rice", code = "R1")
        assertEquals("Loose Rice", ItemSearch.filter(coded, "r1").first().name)
        assertEquals("Toor Dal", ItemSearch.filter(items, "890100003").first().name)
        assertEquals(100, ItemSearch.score(coded.last(), "R1"))
    }

    /**
     * The plan's target (95% of real searches find the item), on searches written the way shops in the beta are
     * expected to type them. Real searches from beta shops replace this list when there are some.
     */
    @Test fun atLeast95PercentOfEverydaySearchesFindTheItem() {
        val searches = listOf(
            "rice" to "Basmati Rice", "basmati" to "Basmati Rice", "chawal" to "Basmati Rice",
            "chaval" to "Sona Masoori Rice", "sona" to "Sona Masoori Rice", "masuri" to "Sona Masoori Rice",
            "atta" to "Wheat Flour (Atta) 5 kg", "aata" to "Wheat Flour (Atta) 5 kg",
            "gehu" to "Wheat Flour (Atta) 5 kg",
            "flour" to "Wheat Flour (Atta) 5 kg", "toor" to "Toor Dal", "tur dal" to "Toor Dal", "arhar" to "Toor Dal",
            "moong" to "Moong Dal", "mung" to "Moong Dal", "dal" to "Moong Dal", "sugar" to "Sugar", "chini" to "Sugar",
            "shakkar" to "Sugar", "salt" to "Salt 1 kg", "namak" to "Salt 1 kg", "oil" to "Sunflower Oil 1 L",
            "sunflower" to "Sunflower Oil 1 L", "sarson tel" to "Mustard Oil 1 L", "mustard" to "Mustard Oil 1 L",
            "tea" to "Tea 250 g", "chai" to "Tea 250 g", "chai patti" to "Tea 250 g",
            "haldi" to "Turmeric Powder 100 g",
            "turmeric" to "Turmeric Powder 100 g", "biskut" to "Biscuits", "biscuit" to "Biscuits",
            "noodle" to "Instant Noodles", "maggi" to "Instant Noodles", "soap" to "Bath Soap", "sabun" to "Bath Soap",
            "surf" to "Detergent Powder 1 kg", "detergent" to "Detergent Powder 1 kg",
            "toothpaste" to "Toothpaste 150 g",
            "tooth paste" to "Toothpaste 150 g", "machis" to "Matchbox", "match box" to "Matchbox",
            "ghee" to "Cow Ghee 500 ml",
            "doodh" to "Toned Milk 500 ml", "milk" to "Toned Milk 500 ml", "mirch" to "Red Chilli Powder",
            "chilli" to "Red Chilli Powder", "chili" to "Red Chilli Powder", "jeera" to "Jeera 100 g",
            "jira" to "Jeera 100 g", "anda" to "Eggs (tray of 30)", "egg" to "Eggs (tray of 30)", "pyaj" to "Onion",
            "onion" to "Onion", "aalu" to "Potato", "batata" to "Potato", "lahsun" to "Garlic",
            "nariyal tel" to "Coconut Oil",
            "gur" to "Jaggery", "poha" to "Poha", "rawa" to "Rava / Sooji", "sooji" to "Rava / Sooji",
        )
        val missed = searches.filter { (q, name) -> name !in find(q) }
        val found = searches.size - missed.size
        assertTrue("found $found of ${searches.size}; missed $missed", found * 100 >= searches.size * 95)
    }
}
