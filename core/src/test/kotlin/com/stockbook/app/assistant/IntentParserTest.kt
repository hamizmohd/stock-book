package com.stockbook.app.assistant

import com.stockbook.app.data.Item
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.PartyType
import com.stockbook.app.data.assistant.AssistantIndex
import com.stockbook.app.data.assistant.AssistantIntent
import com.stockbook.app.data.assistant.AssistantIntent.*
import com.stockbook.app.data.assistant.IntentParser
import com.stockbook.app.data.assistant.PeriodWord
import com.stockbook.app.data.assistant.PeriodWord.*
import com.stockbook.app.data.assistant.Understood
import org.junit.Assert.*
import org.junit.Test

/**
 * "Ask StockBook" batch A: real phrases in English, Hindi (Devanagari) and Hinglish (Latin letters) must give the right
 * question. Table-driven: [core] phrases must all pass, and 95% of the whole table must pass.
 */
class IntentParserTest {
    private val parties = listOf(
        Party(id = "p1", name = "Ramesh Kumar"),
        Party(id = "p2", name = "Ramesh Traders", type = PartyType.SUPPLIER),
        Party(id = "p3", name = "Suresh Gupta", phone = "9876543210"),
        Party(id = "p4", name = "Mahesh Agarwal", type = PartyType.SUPPLIER),
        Party(id = "p5", name = "Sharma Kirana Store", phone = "9123456789"),
        Party(id = "p6", name = "रमेश पटेल"),
    )
    private val items = listOf(
        "Basmati Rice", "Sona Masoori Rice", "Sugar", "Toor Dal", "Sunflower Oil 1 L", "Tata Salt 1 kg",
        "Parle-G Biscuits", "Amul Milk 500 ml",
    ).mapIndexed { i, n -> Item(id = "i$i", name = n) }
    private val index = AssistantIndex(parties, items)

    /** What a phrase should be understood as. A null slot is not checked. */
    private data class Case(
        val text: String,
        val intent: AssistantIntent,
        val period: PeriodWord? = null,
        val party: String? = null,
        val item: String? = null,
        val amount: Double? = null,
        val days: Int? = null,
        val core: Boolean = false,
    )

    private fun parse(text: String) = IntentParser.parse(text, index)

    private fun show(u: Understood) = buildString {
        append(u.intent)
        u.period?.let { append(" period=$it") }
        u.amount?.let { append(" amount=${it.v}p") }
        u.days?.let { append(" days=$it") }
        if (u.parties.isNotEmpty()) append(" parties=${u.parties.map { it.name }}")
        if (u.items.isNotEmpty()) append(" items=${u.items.map { it.name }}")
        if (u.notFound.isNotBlank()) append(" notFound='${u.notFound}'")
        if (u.alternatives.isNotEmpty()) append(" alternatives=${u.alternatives}")
    }

    /** Null when the phrase was understood as expected, else what went wrong. */
    private fun miss(c: Case): String? {
        val u = parse(c.text)
        val wrong = mutableListOf<String>()
        if (u.intent != c.intent) wrong += "intent ${c.intent}"
        if (c.period != null && u.period != c.period) wrong += "period ${c.period}"
        if (c.party != null && u.parties.firstOrNull()?.name != c.party) wrong += "party ${c.party}"
        if (c.item != null && u.items.firstOrNull()?.name != c.item) wrong += "item ${c.item}"
        if (c.amount != null && u.amount != Paise.of(c.amount)) wrong += "amount ${c.amount}"
        if (c.days != null && u.days != c.days) wrong += "days ${c.days}"
        return if (wrong.isEmpty()) null else "'${c.text}' expected ${wrong.joinToString(", ")}; understood: ${show(u)}"
    }

    private fun core(
        text: String,
        intent: AssistantIntent,
        period: PeriodWord? = null,
        party: String? = null,
        item: String? = null,
        amount: Double? = null,
        days: Int? = null,
    ) = Case(text, intent, period, party, item, amount, days, core = true)

    private fun c(
        text: String,
        intent: AssistantIntent,
        period: PeriodWord? = null,
        party: String? = null,
        item: String? = null,
        amount: Double? = null,
        days: Int? = null,
    ) = Case(text, intent, period, party, item, amount, days)

    // ---------------------------------------------------------------- English

    private val english = listOf(
        core("today's sales", SALES, TODAY),
        c("how much did I sell today", SALES, TODAY),
        c("sales yesterday", SALES, YESTERDAY),
        c("total sales this month", SALES, THIS_MONTH),
        c("sales last week", SALES, LAST_WEEK),
        c("sales this year", SALES, THIS_YEAR),
        c("how much sale till now", SALES, ALL),
        c("cash sale today", SALES, TODAY),
        c("how many bills today", BILL_COUNT, TODAY),
        c("number of bills this week", BILL_COUNT, THIS_WEEK),
        c("how many invoices yesterday", BILL_COUNT, YESTERDAY),
        core("who owes me money", WHO_OWES_ME),
        c("pending payments from customers", WHO_OWES_ME),
        c("list of people who owe me", WHO_OWES_ME),
        core("how much does Suresh owe", PARTY_BALANCE, party = "Suresh Gupta"),
        c("balance of Ramesh Kumar", PARTY_BALANCE, party = "Ramesh Kumar"),
        c("Sharma Kirana Store balance", PARTY_BALANCE, party = "Sharma Kirana Store"),
        c("low stock items", LOW_STOCK),
        c("what is running out", LOW_STOCK),
        c("which items are almost finished", LOW_STOCK),
        core("how much toor dal left", ITEM_STOCK, item = "Toor Dal"),
        c("sugar stock", ITEM_STOCK, item = "Sugar"),
        c("stock of basmati rice", ITEM_STOCK, item = "Basmati Rice"),
        c("how many amul milk do I have", ITEM_STOCK, item = "Amul Milk 500 ml"),
        core("cash in hand", CASH),
        c("how much cash do I have", CASH),
        c("bank balance", BANK),
        c("money in the bank", BANK),
        core("last month profit", PROFIT, LAST_MONTH),
        c("profit today", PROFIT, TODAY),
        c("net profit this year", PROFIT, THIS_YEAR),
        c("expenses this month", EXPENSES, THIS_MONTH),
        c("how much did I spend today", EXPENSES, TODAY),
        c("purchases this week", PURCHASES, THIS_WEEK),
        c("what did I buy last month", PURCHASES, LAST_MONTH),
        core("what should I reorder", REORDER),
        c("what do I need to order", REORDER),
        c("items expiring in 7 days", EXPIRING, days = 7),
        c("expiry in 30 days", EXPIRING, days = 30),
        c("overdue bills", OVERDUE),
        c("which invoices are overdue", OVERDUE),
        c("whom do I owe", WHOM_I_OWE),
        c("how much do I owe suppliers", WHOM_I_OWE),
        c("new sale for Suresh Gupta", NEW_SALE, party = "Suresh Gupta"),
        c("make a bill for Sharma Kirana Store", NEW_SALE, party = "Sharma Kirana Store"),
        c("new bill", NEW_SALE),
        c("receive payment from Suresh", RECEIVE_PAYMENT, party = "Suresh Gupta"),
        c("received 2000 from Suresh Gupta", RECEIVE_PAYMENT, party = "Suresh Gupta", amount = 2000.0),
        c("Suresh Gupta", OPEN_PARTY, party = "Suresh Gupta"),
        c("basmati rice", OPEN_ITEM, item = "Basmati Rice"),
        c("best selling items", BEST_SELLERS),
        c("top selling items this month", BEST_SELLERS, THIS_MONTH),
        c("stock value", STOCK_VALUE),
        c("what is my stock worth", STOCK_VALUE),
    )

    // ---------------------------------------------------------------- Hinglish

    private val hinglish = listOf(
        core("aaj kitna becha", SALES, TODAY),
        c("aaj ki bikri", SALES, TODAY),
        c("kitna becha aaj", SALES, TODAY),
        c("kal ki sale kitni thi", SALES, YESTERDAY),
        c("is mahine ki bikri", SALES, THIS_MONTH),
        c("pichle hafte ki sale", SALES, LAST_WEEK),
        core("aaj kitne bill bane", BILL_COUNT, TODAY),
        c("kal kitne bill bane the", BILL_COUNT, YESTERDAY),
        core("kaun udhaar rakha hai", WHO_OWES_ME),
        c("kisne paise dene hain mujhe", WHO_OWES_ME),
        c("kiska baki hai", WHO_OWES_ME),
        core("Ramesh Kumar ka kitna baki hai", PARTY_BALANCE, party = "Ramesh Kumar"),
        c("suresh ka udhaar kitna hai", PARTY_BALANCE, party = "Suresh Gupta"),
        c("sharma kirana store ka hisab", PARTY_BALANCE, party = "Sharma Kirana Store"),
        c("kaunsa maal khatam ho raha hai", LOW_STOCK),
        c("kam stock wala saman", LOW_STOCK),
        c("kya kya khatam hone wala hai", LOW_STOCK),
        c("basmati rice ka stock", ITEM_STOCK, item = "Basmati Rice"),
        core("sugar kitna bacha hai", ITEM_STOCK, item = "Sugar"),
        c("toor dal kitna hai", ITEM_STOCK, item = "Toor Dal"),
        c("tata salt kitna bacha hai", ITEM_STOCK, item = "Tata Salt 1 kg"),
        c("galle mein kitna cash hai", CASH),
        c("cash kitna hai", CASH),
        core("bank mein kitna hai", BANK),
        c("bank balance batao", BANK),
        core("is mahine kitna munafa hua", PROFIT, THIS_MONTH),
        c("aaj ka profit", PROFIT, TODAY),
        c("pichle saal ka munafa", PROFIT, LAST_YEAR),
        c("profti is hafte", PROFIT, THIS_WEEK),
        c("aaj ka kharcha", EXPENSES, TODAY),
        c("is mahine kitna kharch hua", EXPENSES, THIS_MONTH),
        c("is mahine kitna kharida", PURCHASES, THIS_MONTH),
        c("is hafte ki kharidi", PURCHASES, THIS_WEEK),
        core("kya mangana hai", REORDER),
        c("kya kya order karna hai", REORDER),
        c("expiry wala maal", EXPIRING),
        c("15 din mein expire hone wala maal", EXPIRING, days = 15),
        c("purane baki bill", OVERDUE),
        c("due date nikal gaye bill", OVERDUE),
        c("kisko paise dene hain", WHOM_I_OWE),
        c("supplier ka kitna dena hai", WHOM_I_OWE),
        c("Ramesh Kumar ka bill banao", NEW_SALE, party = "Ramesh Kumar"),
        c("suresh gupta ka naya bill", NEW_SALE, party = "Suresh Gupta"),
        c("naya bill banao", NEW_SALE),
        c("suresh se 500 payment aaya", RECEIVE_PAYMENT, party = "Suresh Gupta", amount = 500.0),
        c("ramesh kumar se 2 hazar mile", RECEIVE_PAYMENT, party = "Ramesh Kumar", amount = 2000.0),
        c("suresh gupta", OPEN_PARTY, party = "Suresh Gupta"),
        c("sona masoori rice", OPEN_ITEM, item = "Sona Masoori Rice"),
        c("sabse zyada kya bika", BEST_SELLERS),
        c("is mahine sabse zyada bikne wala maal", BEST_SELLERS, THIS_MONTH),
        c("stock ki value", STOCK_VALUE),
        c("maal ki keemat kitni hai", STOCK_VALUE),
    )

    // ---------------------------------------------------------------- Hindi in Devanagari

    private val hindi = listOf(
        core("आज कितनी बिक्री हुई", SALES, TODAY),
        c("कल की बिक्री", SALES, YESTERDAY),
        c("इस महीने की बिक्री कितनी है", SALES, THIS_MONTH),
        c("पिछले हफ्ते कितना बेचा", SALES, LAST_WEEK),
        c("अब तक कितनी बिक्री हुई", SALES, ALL),
        c("आज कितने बिल बने", BILL_COUNT, TODAY),
        c("इस हफ्ते कितने बिल बने", BILL_COUNT, THIS_WEEK),
        core("किसने उधार रखा है", WHO_OWES_ME),
        c("किसका बाकी है", WHO_OWES_ME),
        c("किस किस से पैसे लेने हैं", WHO_OWES_ME),
        core("सुरेश गुप्ता का कितना बाकी है", PARTY_BALANCE, party = "Suresh Gupta"),
        c("रमेश पटेल का हिसाब", PARTY_BALANCE, party = "रमेश पटेल"),
        core("कौन सा माल खत्म हो रहा है", LOW_STOCK),
        c("कम स्टॉक वाला सामान", LOW_STOCK),
        c("तूर दाल कितनी बची है", ITEM_STOCK, item = "Toor Dal"),
        c("बासमती का स्टॉक कितना है", ITEM_STOCK, item = "Basmati Rice"),
        c("गल्ले में कितना कैश है", CASH),
        c("कैश कितना है", CASH),
        c("बैंक में कितना है", BANK),
        c("बैंक बैलेंस", BANK),
        c("इस महीने कितना मुनाफा हुआ", PROFIT, THIS_MONTH),
        c("आज का फायदा", PROFIT, TODAY),
        c("पिछले साल का मुनाफा", PROFIT, LAST_YEAR),
        c("इस साल का फ़ायदा", PROFIT, THIS_YEAR),
        c("आज का खर्चा", EXPENSES, TODAY),
        c("इस महीने कितना खर्च हुआ", EXPENSES, THIS_MONTH),
        c("इस महीने कितना खरीदा", PURCHASES, THIS_MONTH),
        c("पिछले हफ्ते की खरीदारी", PURCHASES, LAST_WEEK),
        c("क्या मंगाना है", REORDER),
        c("क्या क्या ऑर्डर करना है", REORDER),
        c("एक्सपायरी वाला माल", EXPIRING),
        c("10 दिन में एक्सपायर होने वाला माल", EXPIRING, days = 10),
        c("७ दिन में एक्सपायर होने वाला माल", EXPIRING, days = 7),
        c("पुराने बाकी बिल", OVERDUE),
        c("किसको पैसे देने हैं", WHOM_I_OWE),
        c("सप्लायर का कितना देना है", WHOM_I_OWE),
        c("नया बिल", NEW_SALE),
        c("सुरेश गुप्ता का बिल बनाओ", NEW_SALE, party = "Suresh Gupta"),
        c("सुरेश से 500 पेमेंट आया", RECEIVE_PAYMENT, party = "Suresh Gupta", amount = 500.0),
        c("सुरेश गुप्ता", OPEN_PARTY, party = "Suresh Gupta"),
        c("रमेश पटेल", OPEN_PARTY, party = "रमेश पटेल"),
        c("सबसे ज्यादा क्या बिका", BEST_SELLERS),
        c("माल की कीमत कितनी है", STOCK_VALUE),
        c("स्टॉक की वैल्यू", STOCK_VALUE),
    )

    // ---------------------------------------------------------------- must be UNKNOWN

    private val unknown = listOf(
        "hello", "hi", "good morning", "namaste", "kaise ho", "kya haal hai", "thank you", "shukriya", "ok",
        "theek hai", "asdf qwer", "qwerty", "xyz abc", "", "   ", "?", "😀", "kya hai bhai", "bhai kya hai",
        "weather kaisa hai", "aaj mausam kaisa hai", "cricket score", "who won the match", "play some music",
        "tell me a joke", "mujhe nahi pata", "नमस्ते", "आप कैसे हैं", "मौसम कैसा है", "क्रिकेट स्कोर",
    )

    private val all get() = english + hinglish + hindi

    // ---------------------------------------------------------------- tests

    @Test fun theTablesAreBigEnough() {
        assertTrue("English ${english.size}", english.size >= 45)
        assertTrue("Hinglish ${hinglish.size}", hinglish.size >= 45)
        assertTrue("Hindi ${hindi.size}", hindi.size >= 40)
        assertEquals("must-be-unknown phrases", 30, unknown.size)
        assertTrue("core phrases ${all.count { it.core }}", all.count { it.core } in 18..30)
    }

    @Test fun everyCorePhrasePasses() {
        val misses = all.filter { it.core }.mapNotNull { miss(it) }
        assertTrue("${misses.size} core phrase(s) missed:\n" + misses.joinToString("\n"), misses.isEmpty())
    }

    @Test fun atLeast95PercentOfAllPhrasesPass() {
        val misses = all.mapNotNull { miss(it) }
        val passed = all.size - misses.size
        val percent = passed * 100.0 / all.size
        println("Phrase table: $passed of ${all.size} passed (%.1f%%)".format(percent))
        misses.forEach { println("MISS $it") }
        assertTrue(
            "only %.1f%% passed ($passed of ${all.size}); misses:\n".format(percent) + misses.joinToString("\n"),
            percent >= 95.0,
        )
    }

    @Test fun eachLanguagePassesAtLeast90Percent() {
        for ((name, list) in listOf("English" to english, "Hinglish" to hinglish, "Hindi" to hindi)) {
            val misses = list.mapNotNull { miss(it) }
            val percent = (list.size - misses.size) * 100.0 / list.size
            assertTrue("$name only %.1f%%; misses:\n".format(percent) + misses.joinToString("\n"), percent >= 90.0)
        }
    }

    @Test fun everyMustBeUnknownPhraseIsUnknown() {
        val wrong = unknown.map { it to parse(it) }.filter { it.second.intent != UNKNOWN }
            .map { "'${it.first}' understood as ${show(it.second)}" }
        assertTrue("${wrong.size} phrase(s) should be UNKNOWN:\n" + wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test fun unknownIsNeverSure() {
        assertFalse(parse("hello").sure)
        assertFalse(parse("").sure)
    }

    @Test fun aClearQuestionIsSure() {
        for (text in listOf("aaj kitna becha", "who owes me money", "आज कितनी बिक्री हुई")) {
            val u = parse(text)
            assertTrue("'$text' should be sure: ${show(u)}", u.sure)
        }
    }

    // ---- names

    @Test fun twoPartiesWithTheSameFirstNameAreBothOffered() {
        val u = parse("ramesh ka baki")
        assertEquals(show(u), PARTY_BALANCE, u.intent)
        val names = u.parties.map { it.name }
        assertTrue("Ramesh Kumar in ${show(u)}", "Ramesh Kumar" in names)
        assertTrue("Ramesh Traders in ${show(u)}", "Ramesh Traders" in names)
        assertEquals("nothing is not found", "", u.notFound)
    }

    @Test fun theFullNameChoosesOneOfTwoSimilarParties() {
        val u = parse("Ramesh Traders ka baki")
        assertEquals(show(u), PARTY_BALANCE, u.intent)
        assertEquals(show(u), "Ramesh Traders", u.parties.first().name)
    }

    @Test fun aNameThatMatchesNobodyIsReportedAsNotFound() {
        val u = parse("Ramsh Singhania ka baki")
        assertEquals(show(u), PARTY_BALANCE, u.intent)
        assertTrue("no party guessed: ${show(u)}", u.parties.isEmpty())
        assertTrue("notFound should say what was not found: ${show(u)}", u.notFound.isNotBlank())
    }

    @Test fun aNameThatMatchesNobodyInEnglishIsAlsoNotFound() {
        val u = parse("how much does Singhania owe")
        assertEquals(show(u), PARTY_BALANCE, u.intent)
        assertTrue(show(u), u.parties.isEmpty())
        assertTrue(show(u), u.notFound.isNotBlank())
    }

    @Test fun aNewSaleForAnAmbiguousNameOffersBoth() {
        val u = parse("ramesh ka bill banao")
        assertEquals(show(u), NEW_SALE, u.intent)
        assertTrue(show(u), u.parties.map { it.name }.containsAll(listOf("Ramesh Kumar", "Ramesh Traders")))
    }

    @Test fun anItemNameFillsTheItemNotTheParty() {
        val u = parse("sugar kitna bacha hai")
        assertEquals(show(u), listOf("Sugar"), u.items.map { it.name })
        assertTrue(show(u), u.parties.isEmpty())
    }

    @Test fun aQuestionWithoutANameHasNoPartyAndNoItem() {
        val u = parse("aaj kitna becha")
        assertTrue(show(u), u.parties.isEmpty() && u.items.isEmpty())
        assertEquals(show(u), "", u.notFound)
    }

    @Test fun cashSaleWordsGoToSalesNotCash() {
        for (text in listOf("cash sale today", "aaj ki cash sale", "cash bikri aaj")) {
            val u = parse(text)
            assertEquals("'$text' -> ${show(u)}", SALES, u.intent)
        }
    }

    // ---- slots

    private fun slot(text: String, check: (Understood) -> Boolean, what: String) {
        val u = parse(text)
        assertTrue("'$text' should give $what; understood: ${show(u)}", check(u))
    }

    @Test fun amountsAreFoundInTheWaysShopkeepersWriteThem() {
        val amounts = listOf(
            "suresh se 500 payment aaya" to 500.0,
            "suresh se ₹500 payment aaya" to 500.0,
            "suresh se 500rs payment aaya" to 500.0,
            "suresh se 5 hazar payment aaya" to 5000.0,
            "suresh se 5 hazaar payment aaya" to 5000.0,
            "receive 5 thousand from suresh" to 5000.0,
            "receive 5k from suresh" to 5000.0,
            "suresh se 2 lakh payment aaya" to 200000.0,
            "receive 1.5 lakh from suresh" to 150000.0,
            "receive 1,200 from suresh" to 1200.0,
            "सुरेश से ५०० पेमेंट आया" to 500.0,
        )
        for ((text, rupees) in amounts) slot(text, { it.amount == Paise.of(rupees) }, "amount $rupees rupees")
    }

    @Test fun aNumberOfDaysIsDaysNotAnAmount() {
        for ((text, days) in listOf(
            "items expiring in 7 days" to 7,
            "expiry in 30 days" to 30,
            "7 din mein expire hone wala maal" to 7,
            "१० दिन में एक्सपायर होने वाला माल" to 10,
        )) {
            slot(text, { it.days == days && it.amount == null }, "days $days and no amount")
        }
    }

    @Test fun periodWordsGiveThePeriod() {
        val periods = listOf(
            "aaj kitna becha" to TODAY,
            "today sales" to TODAY,
            "आज की बिक्री" to TODAY,
            "kal ki sale" to YESTERDAY,
            "sales yesterday" to YESTERDAY,
            "कल की बिक्री" to YESTERDAY,
            "is hafte ki sale" to THIS_WEEK,
            "sales this week" to THIS_WEEK,
            "pichle hafte ki sale" to LAST_WEEK,
            "sales last week" to LAST_WEEK,
            "is mahine ki sale" to THIS_MONTH,
            "sales this month" to THIS_MONTH,
            "इस महीने की बिक्री" to THIS_MONTH,
            "pichle mahine ki sale" to LAST_MONTH,
            "sales last month" to LAST_MONTH,
            "पिछले महीने की बिक्री" to LAST_MONTH,
            "is saal ki sale" to THIS_YEAR,
            "sales this year" to THIS_YEAR,
            "pichle saal ki sale" to LAST_YEAR,
            "sales last year" to LAST_YEAR,
            "ab tak ki sale" to ALL,
            "sales till now" to ALL,
            "all time sales" to ALL,
        )
        for ((text, period) in periods) slot(text, { it.period == period }, "period $period")
    }

    @Test fun noPeriodWordMeansNoPeriod() {
        for (text in listOf("who owes me money", "bank balance", "sales", "kaunsa maal khatam ho raha hai")) {
            slot(text, { it.period == null }, "no period")
        }
    }

    @Test fun lastMonthIsNotThisMonth() {
        assertEquals(LAST_MONTH, parse("last month profit").period)
        assertEquals(THIS_MONTH, parse("profit this month").period)
        assertEquals(LAST_WEEK, parse("last week sales").period)
        assertEquals(LAST_YEAR, parse("last year profit").period)
    }

    // ---- safety

    @Test fun typingMistakesInShortWordsDoNotMakeAQuestion() {
        for (text in listOf("kitn", "bcha", "xx")) {
            val u = parse(text)
            assertEquals("'$text' -> ${show(u)}", UNKNOWN, u.intent)
        }
    }

    @Test fun upperCaseAndPunctuationDoNotChangeTheAnswer() {
        assertEquals(parse("aaj kitna becha").intent, parse("AAJ KITNA BECHA???").intent)
        assertEquals(parse("who owes me money").intent, parse("Who owes me money?!").intent)
        assertEquals(parse("bank balance").intent, parse("  Bank   Balance 😀 ").intent)
    }

    @Test fun veryLongTextDoesNotBreakTheParser() {
        val u = parse("aaj kitna becha ".repeat(2000))
        assertNotNull(show(u))
        val start = System.nanoTime()
        parse("ramesh ka kitna baki hai " + "blah ".repeat(500))
        assertTrue("took ${(System.nanoTime() - start) / 1_000_000} ms", (System.nanoTime() - start) / 1_000_000 < 500)
    }

    @Test fun aPhoneNumberTypedInTwoPartsFindsTheParty() {
        val u = parse("98765 43210 ka baki")
        assertEquals(show(u), PARTY_BALANCE, u.intent)
        assertEquals(show(u), "Suresh Gupta", u.parties.first().name)
        assertNull("a phone is not an amount: ${show(u)}", u.amount)
    }

    @Test fun aShortNameInsideAnItemWordIsNotThatItem() {
        val shop = AssistantIndex(parties, items + Item(id = "cream", name = "Fresh Cream"))
        val u = IntentParser.parse("ram ka baki", shop)
        assertEquals(show(u), PARTY_BALANCE, u.intent)
        assertTrue(show(u), u.items.isEmpty())
        assertTrue(show(u), u.parties.any { it.name == "Ramesh Kumar" })
    }

    /** The plan's big shop (docs/ASSISTANT.md): 5,000 parties and 20,000 items, names spread over the alphabet. */
    @Test fun aBigShopIsReadQuickly() {
        val letters = "abcdefghijklmnopqrstuvwxyz"
        fun name(i: Int, what: String) = "${letters[i % 26]}${letters[i / 26 % 26]}$what$i"
        val bigParties = (1..5_000).map { Party(id = "bp$it", name = "${name(it, "nil")} Verma") } + parties
        val bigItems = (1..20_000).map { Item(id = "bi$it", name = "${name(it, "ron")} Pack") } + items
        val shop = AssistantIndex(bigParties, bigItems)
        val questions = all.map { it.text } + unknown
        questions.forEach { IntentParser.parse(it, shop) } // the first runs warm the JVM up
        val timed = questions.map { q ->
            val start = System.nanoTime()
            IntentParser.parse(q, shop)
            q to (System.nanoTime() - start) / 1_000_000.0
        }.sortedBy { it.second }
        val times = timed.map { it.second }
        val median = times[times.size / 2]
        println("Big shop: median %.2f ms, worst %.2f ms a question".format(median, times.last()))
        timed.takeLast(5).forEach { (q, ms) -> println("  slow: %.2f ms '%s'".format(ms, q)) }
        assertEquals(PARTY_BALANCE, IntentParser.parse("ramesh kumar ka kitna baki hai", shop).intent)
        assertTrue("median %.2f ms".format(median), median < 5)
        assertTrue("worst %.2f ms".format(times.last()), times.last() < 50)
    }

    @Test fun aWordOfTheSameMeaningStillFindsTheItem() {
        for (text in listOf("cheeni kitni bachi hai", "चीनी कितनी बची है")) {
            val u = parse(text)
            assertEquals("'$text' -> ${show(u)}", ITEM_STOCK, u.intent)
            assertEquals("'$text' -> ${show(u)}", "Sugar", u.items.firstOrNull()?.name)
        }
    }

    @Test fun anEmptyShopStillUnderstandsQuestionsWithoutNames() {
        val empty = AssistantIndex(emptyList(), emptyList())
        assertEquals(SALES, IntentParser.parse("aaj kitna becha", empty).intent)
        assertEquals(UNKNOWN, IntentParser.parse("hello", empty).intent)
        val u = IntentParser.parse("Ramesh ka kitna baki hai", empty)
        assertEquals(show(u), PARTY_BALANCE, u.intent)
        assertTrue(show(u), u.parties.isEmpty())
    }
}
