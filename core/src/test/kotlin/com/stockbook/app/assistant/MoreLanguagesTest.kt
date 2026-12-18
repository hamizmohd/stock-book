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
 * "Ask StockBook" batch B: everyday shop phrases in Marathi, Gujarati, Tamil, Telugu, Kannada and Malayalam, each in
 * its own script. Party names are typed in English letters inside the sentence (names are saved in English); Marathi
 * may also use Devanagari names. Gates as in [IntentParserTest]: every core phrase passes, 90% of each language
 * passes, and small talk is never taken for a question.
 */
class MoreLanguagesTest {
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

    // ---------------------------------------------------------------- Marathi

    private val marathi = listOf(
        core("आज किती विक्री झाली", SALES, TODAY),
        c("आजची विक्री", SALES, TODAY),
        c("काल किती विक्री झाली", SALES, YESTERDAY),
        c("या महिन्याची विक्री किती", SALES, THIS_MONTH),
        c("मागच्या महिन्याची विक्री", SALES, LAST_MONTH),
        c("या वर्षीची विक्री", SALES, THIS_YEAR),
        c("आज किती बिले बनली", BILL_COUNT, TODAY),
        core("कोणाकडे उधारी आहे", WHO_OWES_ME),
        c("कोणाकडून पैसे यायचे आहेत", WHO_OWES_ME),
        c("सुरेश गुप्ता कडून किती येणे आहे", PARTY_BALANCE, party = "Suresh Gupta"),
        c("Ramesh Kumar चे किती बाकी आहे", PARTY_BALANCE, party = "Ramesh Kumar"),
        core("कोणता माल संपत आला आहे", LOW_STOCK),
        c("कमी स्टॉक असलेला माल", LOW_STOCK),
        c("साखरेचा स्टॉक किती आहे", ITEM_STOCK, item = "Sugar"),
        c("Toor Dal किती शिल्लक आहे", ITEM_STOCK, item = "Toor Dal"),
        core("गल्ल्यात किती रोख आहे", CASH),
        c("हातात किती कॅश आहे", CASH),
        c("बँकेत किती पैसे आहेत", BANK),
        c("या महिन्याचा नफा किती", PROFIT, THIS_MONTH),
        c("आज किती खर्च झाला", EXPENSES, TODAY),
        c("या महिन्यात किती खरेदी झाली", PURCHASES, THIS_MONTH),
        c("काय मागवायचे आहे", REORDER),
        c("कोणता माल लवकर एक्सपायर होतोय", EXPIRING),
        c("7 दिवसांत एक्सपायर होणारा माल", EXPIRING, days = 7),
        c("मला कोणाला पैसे द्यायचे आहेत", WHOM_I_OWE),
        c("मुदत संपलेली बिले", OVERDUE),
        c("Suresh Gupta साठी नवीन बिल बनवा", NEW_SALE, party = "Suresh Gupta"),
        c("रमेश पटेल चे बिल करा", NEW_SALE, party = "रमेश पटेल"),
        c("Suresh Gupta कडून 500 रुपये मिळाले", RECEIVE_PAYMENT, party = "Suresh Gupta", amount = 500.0),
        c("सर्वात जास्त विकणारा माल", BEST_SELLERS),
        c("मालाची किंमत किती आहे", STOCK_VALUE),
    )

    // ---------------------------------------------------------------- Gujarati

    private val gujarati = listOf(
        core("આજે કેટલું વેચાણ થયું", SALES, TODAY),
        c("આજનું વેચાણ", SALES, TODAY),
        c("ગઈકાલે કેટલું વેચ્યું", SALES, YESTERDAY),
        c("આ મહિનાનું વેચાણ કેટલું", SALES, THIS_MONTH),
        c("ગયા મહિનાનું વેચાણ", SALES, LAST_MONTH),
        c("આ વર્ષનું વેચાણ", SALES, THIS_YEAR),
        c("આજે કેટલા બિલ બન્યા", BILL_COUNT, TODAY),
        core("કોની પાસે ઉધાર બાકી છે", WHO_OWES_ME),
        c("કોની પાસેથી પૈસા લેવાના છે", WHO_OWES_ME),
        c("Suresh Gupta ના કેટલા બાકી છે", PARTY_BALANCE, party = "Suresh Gupta"),
        c("Ramesh Kumar નો હિસાબ", PARTY_BALANCE, party = "Ramesh Kumar"),
        core("કયો માલ ખલાસ થવા આવ્યો છે", LOW_STOCK),
        c("ઓછો સ્ટોક", LOW_STOCK),
        c("ખાંડનો સ્ટોક કેટલો છે", ITEM_STOCK, item = "Sugar"),
        c("Toor Dal કેટલી બાકી છે", ITEM_STOCK, item = "Toor Dal"),
        core("ગલ્લામાં કેટલી રોકડ છે", CASH),
        c("હાથમાં કેટલી કેશ છે", CASH),
        c("બેંકમાં કેટલા પૈસા છે", BANK),
        c("આ મહિનાનો નફો કેટલો", PROFIT, THIS_MONTH),
        c("આજે કેટલો ખર્ચ થયો", EXPENSES, TODAY),
        c("આ મહિને કેટલી ખરીદી કરી", PURCHASES, THIS_MONTH),
        c("શું મંગાવવાનું છે", REORDER),
        c("કયો માલ એક્સપાયર થવાનો છે", EXPIRING),
        c("7 દિવસમાં એક્સપાયર થતો માલ", EXPIRING, days = 7),
        c("મારે કોને પૈસા આપવાના છે", WHOM_I_OWE),
        c("મુદત વીતી ગયેલા બિલ", OVERDUE),
        c("Suresh Gupta માટે નવું બિલ બનાવો", NEW_SALE, party = "Suresh Gupta"),
        c("Suresh Gupta પાસેથી 500 રૂપિયા મળ્યા", RECEIVE_PAYMENT, party = "Suresh Gupta", amount = 500.0),
        c("સૌથી વધારે વેચાતો માલ", BEST_SELLERS),
        c("માલની કિંમત કેટલી છે", STOCK_VALUE),
    )

    // ---------------------------------------------------------------- Tamil

    private val tamil = listOf(
        core("இன்று எவ்வளவு விற்பனை ஆனது", SALES, TODAY),
        c("இன்றைய விற்பனை", SALES, TODAY),
        c("நேற்று எவ்வளவு விற்றது", SALES, YESTERDAY),
        c("இந்த மாத விற்பனை எவ்வளவு", SALES, THIS_MONTH),
        c("கடந்த மாத விற்பனை", SALES, LAST_MONTH),
        c("இந்த வருட விற்பனை", SALES, THIS_YEAR),
        c("இன்றைக்கு எத்தனை பில் போட்டோம்", BILL_COUNT, TODAY),
        core("யாரிடம் கடன் பாக்கி இருக்கு", WHO_OWES_ME),
        c("யார் யார் பணம் தர வேண்டும்", WHO_OWES_ME),
        c("Suresh எவ்வளவு தர வேண்டும்", PARTY_BALANCE, party = "Suresh Gupta"),
        c("Ramesh Kumar பாக்கி எவ்வளவு", PARTY_BALANCE, party = "Ramesh Kumar"),
        core("எந்த சரக்கு தீர்ந்து போகுது", LOW_STOCK),
        c("குறைவான ஸ்டாக் பொருட்கள்", LOW_STOCK),
        c("சர்க்கரை ஸ்டாக் எவ்வளவு இருக்கு", ITEM_STOCK, item = "Sugar"),
        c("Toor Dal எவ்வளவு மிச்சம் இருக்கு", ITEM_STOCK, item = "Toor Dal"),
        core("கல்லாவில் எவ்வளவு பணம் இருக்கு", CASH),
        c("கையில் எவ்வளவு கேஷ் இருக்கு", CASH),
        c("வங்கியில் எவ்வளவு பணம் இருக்கு", BANK),
        c("இந்த மாத லாபம் எவ்வளவு", PROFIT, THIS_MONTH),
        c("இன்று எவ்வளவு செலவு ஆனது", EXPENSES, TODAY),
        c("இந்த மாதம் எவ்வளவு கொள்முதல் செய்தோம்", PURCHASES, THIS_MONTH),
        c("என்ன ஆர்டர் செய்ய வேண்டும்", REORDER),
        c("எந்த பொருள் காலாவதி ஆகப்போகுது", EXPIRING),
        c("7 நாளில் காலாவதி ஆகும் பொருட்கள்", EXPIRING, days = 7),
        c("நான் யாருக்கு பணம் கொடுக்க வேண்டும்", WHOM_I_OWE),
        c("தவணை தாண்டிய பில்கள்", OVERDUE),
        c("Suresh Gupta க்கு புதிய பில் போடு", NEW_SALE, party = "Suresh Gupta"),
        c("Suresh Gupta இடமிருந்து 500 ரூபாய் வந்தது", RECEIVE_PAYMENT, party = "Suresh Gupta", amount = 500.0),
        c("அதிகம் விற்கும் பொருட்கள்", BEST_SELLERS),
        c("சரக்கு மதிப்பு எவ்வளவு", STOCK_VALUE),
    )

    // ---------------------------------------------------------------- Telugu

    private val telugu = listOf(
        core("ఈరోజు ఎంత అమ్మకం అయింది", SALES, TODAY),
        c("ఈరోజు అమ్మకాలు", SALES, TODAY),
        c("నిన్న ఎంత అమ్మాను", SALES, YESTERDAY),
        c("ఈ నెల అమ్మకాలు ఎంత", SALES, THIS_MONTH),
        c("గత నెల అమ్మకాలు", SALES, LAST_MONTH),
        c("ఈ సంవత్సరం అమ్మకాలు", SALES, THIS_YEAR),
        c("ఈరోజు ఎన్ని బిల్లులు వేశాం", BILL_COUNT, TODAY),
        core("ఎవరెవరు బాకీ ఉన్నారు", WHO_OWES_ME),
        c("ఎవరి దగ్గర డబ్బులు రావాలి", WHO_OWES_ME),
        c("Suresh ఎంత ఇవ్వాలి", PARTY_BALANCE, party = "Suresh Gupta"),
        c("Ramesh Kumar బాకీ ఎంత", PARTY_BALANCE, party = "Ramesh Kumar"),
        core("ఏ సరుకు అయిపోతోంది", LOW_STOCK),
        c("తక్కువ స్టాక్ ఉన్న వస్తువులు", LOW_STOCK),
        c("చక్కెర స్టాక్ ఎంత ఉంది", ITEM_STOCK, item = "Sugar"),
        c("Toor Dal ఎంత మిగిలింది", ITEM_STOCK, item = "Toor Dal"),
        core("గల్లాలో ఎంత క్యాష్ ఉంది", CASH),
        c("చేతిలో ఎంత నగదు ఉంది", CASH),
        c("బ్యాంకులో ఎంత డబ్బు ఉంది", BANK),
        c("ఈ నెల లాభం ఎంత", PROFIT, THIS_MONTH),
        c("ఈరోజు ఖర్చు ఎంత అయింది", EXPENSES, TODAY),
        c("ఈ నెల ఎంత కొనుగోలు చేశాం", PURCHASES, THIS_MONTH),
        c("ఏమి ఆర్డర్ చేయాలి", REORDER),
        c("ఏ సరుకు గడువు ముగుస్తోంది", EXPIRING),
        c("7 రోజుల్లో గడువు ముగిసే సరుకు", EXPIRING, days = 7),
        c("నేను ఎవరికి డబ్బులు ఇవ్వాలి", WHOM_I_OWE),
        c("గడువు దాటిన బిల్లులు", OVERDUE),
        c("Suresh Gupta కి కొత్త బిల్లు వేయి", NEW_SALE, party = "Suresh Gupta"),
        c("Suresh Gupta దగ్గర నుంచి 500 రూపాయలు వచ్చాయి", RECEIVE_PAYMENT, party = "Suresh Gupta", amount = 500.0),
        c("ఎక్కువగా అమ్ముడయ్యే సరుకులు", BEST_SELLERS),
        c("సరుకు విలువ ఎంత", STOCK_VALUE),
    )

    // ---------------------------------------------------------------- Kannada

    private val kannada = listOf(
        core("ಇವತ್ತು ಎಷ್ಟು ಮಾರಾಟ ಆಯ್ತು", SALES, TODAY),
        c("ಇಂದಿನ ಮಾರಾಟ", SALES, TODAY),
        c("ನಿನ್ನೆ ಎಷ್ಟು ಮಾರಾಟ ಆಯ್ತು", SALES, YESTERDAY),
        c("ಈ ತಿಂಗಳ ಮಾರಾಟ ಎಷ್ಟು", SALES, THIS_MONTH),
        c("ಕಳೆದ ತಿಂಗಳ ಮಾರಾಟ", SALES, LAST_MONTH),
        c("ಈ ವರ್ಷದ ಮಾರಾಟ", SALES, THIS_YEAR),
        c("ಇವತ್ತು ಎಷ್ಟು ಬಿಲ್ ಆಯ್ತು", BILL_COUNT, TODAY),
        core("ಯಾರ ಹತ್ತಿರ ಬಾಕಿ ಇದೆ", WHO_OWES_ME),
        c("ಯಾರು ಹಣ ಕೊಡಬೇಕು", WHO_OWES_ME),
        c("Suresh ಎಷ್ಟು ಕೊಡಬೇಕು", PARTY_BALANCE, party = "Suresh Gupta"),
        c("Ramesh Kumar ಬಾಕಿ ಎಷ್ಟು", PARTY_BALANCE, party = "Ramesh Kumar"),
        core("ಯಾವ ಸರಕು ಖಾಲಿ ಆಗ್ತಿದೆ", LOW_STOCK),
        c("ಕಡಿಮೆ ಸ್ಟಾಕ್ ಇರುವ ವಸ್ತುಗಳು", LOW_STOCK),
        c("ಸಕ್ಕರೆ ಸ್ಟಾಕ್ ಎಷ್ಟಿದೆ", ITEM_STOCK, item = "Sugar"),
        c("Toor Dal ಎಷ್ಟು ಉಳಿದಿದೆ", ITEM_STOCK, item = "Toor Dal"),
        core("ಗಲ್ಲಾದಲ್ಲಿ ಎಷ್ಟು ಕ್ಯಾಶ್ ಇದೆ", CASH),
        c("ಕೈಯಲ್ಲಿ ಎಷ್ಟು ನಗದು ಇದೆ", CASH),
        c("ಬ್ಯಾಂಕಿನಲ್ಲಿ ಎಷ್ಟು ಹಣ ಇದೆ", BANK),
        c("ಈ ತಿಂಗಳ ಲಾಭ ಎಷ್ಟು", PROFIT, THIS_MONTH),
        c("ಇವತ್ತು ಎಷ್ಟು ಖರ್ಚು ಆಯ್ತು", EXPENSES, TODAY),
        c("ಈ ತಿಂಗಳು ಎಷ್ಟು ಖರೀದಿ ಮಾಡಿದ್ವಿ", PURCHASES, THIS_MONTH),
        c("ಏನು ಆರ್ಡರ್ ಮಾಡಬೇಕು", REORDER),
        c("ಯಾವ ಸರಕು ಅವಧಿ ಮುಗಿಯುತ್ತಿದೆ", EXPIRING),
        c("7 ದಿನದಲ್ಲಿ ಅವಧಿ ಮುಗಿಯುವ ಸರಕು", EXPIRING, days = 7),
        c("ನಾನು ಯಾರಿಗೆ ಹಣ ಕೊಡಬೇಕು", WHOM_I_OWE),
        c("ಗಡುವು ಮೀರಿದ ಬಿಲ್", OVERDUE),
        c("Suresh Gupta ಗೆ ಹೊಸ ಬಿಲ್ ಮಾಡಿ", NEW_SALE, party = "Suresh Gupta"),
        c("Suresh Gupta ಅವರಿಂದ 500 ರೂಪಾಯಿ ಬಂತು", RECEIVE_PAYMENT, party = "Suresh Gupta", amount = 500.0),
        c("ಹೆಚ್ಚು ಮಾರಾಟ ಆಗುವ ಸರಕುಗಳು", BEST_SELLERS),
        c("ಸರಕಿನ ಮೌಲ್ಯ ಎಷ್ಟು", STOCK_VALUE),
    )

    // ---------------------------------------------------------------- Malayalam

    private val malayalam = listOf(
        core("ഇന്ന് എത്ര വിൽപ്പന ഉണ്ടായി", SALES, TODAY),
        c("ഇന്നത്തെ വിൽപ്പന", SALES, TODAY),
        c("ഇന്നലെ എത്ര വിറ്റു", SALES, YESTERDAY),
        c("ഈ മാസത്തെ വിൽപ്പന എത്ര", SALES, THIS_MONTH),
        c("കഴിഞ്ഞ മാസത്തെ വിൽപ്പന", SALES, LAST_MONTH),
        c("ഈ വർഷത്തെ വിൽപ്പന", SALES, THIS_YEAR),
        c("ഇന്ന് എത്ര ബില്ല് അടിച്ചു", BILL_COUNT, TODAY),
        core("ആർക്കൊക്കെ കടം ബാക്കിയുണ്ട്", WHO_OWES_ME),
        c("ആരാണ് പണം തരാനുള്ളത്", WHO_OWES_ME),
        c("Suresh എത്ര തരാനുണ്ട്", PARTY_BALANCE, party = "Suresh Gupta"),
        c("Ramesh Kumar ബാക്കി എത്ര", PARTY_BALANCE, party = "Ramesh Kumar"),
        core("ഏത് സാധനം തീരാറായി", LOW_STOCK),
        c("സ്റ്റോക്ക് കുറവുള്ള സാധനങ്ങൾ", LOW_STOCK),
        c("പഞ്ചസാര സ്റ്റോക്ക് എത്ര ഉണ്ട്", ITEM_STOCK, item = "Sugar"),
        c("Toor Dal എത്ര ബാക്കിയുണ്ട്", ITEM_STOCK, item = "Toor Dal"),
        core("കയ്യിൽ എത്ര ക്യാഷ് ഉണ്ട്", CASH),
        c("ഗല്ലയിൽ എത്ര പണം ഉണ്ട്", CASH),
        c("ബാങ്കിൽ എത്ര പണം ഉണ്ട്", BANK),
        c("ഈ മാസത്തെ ലാഭം എത്ര", PROFIT, THIS_MONTH),
        c("ഇന്ന് എത്ര ചെലവ് ആയി", EXPENSES, TODAY),
        c("ഈ മാസത്തെ പർച്ചേസ് എത്ര", PURCHASES, THIS_MONTH),
        c("എന്തൊക്കെ ഓർഡർ ചെയ്യണം", REORDER),
        c("ഏത് സാധനം കാലാവധി കഴിയാറായി", EXPIRING),
        c("7 ദിവസത്തിനുള്ളിൽ കാലാവധി കഴിയുന്ന സാധനങ്ങൾ", EXPIRING, days = 7),
        c("ഞാൻ ആർക്കാണ് പണം കൊടുക്കാനുള്ളത്", WHOM_I_OWE),
        c("കാലാവധി കഴിഞ്ഞ ബില്ലുകൾ", OVERDUE),
        c("Suresh Gupta ന് പുതിയ ബില്ല് ഉണ്ടാക്കൂ", NEW_SALE, party = "Suresh Gupta"),
        c("Suresh Gupta ഇൽ നിന്ന് 500 രൂപ കിട്ടി", RECEIVE_PAYMENT, party = "Suresh Gupta", amount = 500.0),
        c("ഏറ്റവും കൂടുതൽ വിൽക്കുന്ന സാധനങ്ങൾ", BEST_SELLERS),
        c("സാധനങ്ങളുടെ മൂല്യം എത്ര", STOCK_VALUE),
    )

    private val languages: Map<String, List<Case>> = linkedMapOf(
        "Marathi" to marathi,
        "Gujarati" to gujarati,
        "Tamil" to tamil,
        "Telugu" to telugu,
        "Kannada" to kannada,
        "Malayalam" to malayalam,
    )

    // ---------------------------------------------------------------- must be UNKNOWN (5 per language)

    private val unknown: Map<String, List<String>> = linkedMapOf(
        "Marathi" to listOf("नमस्कार", "कसे आहात", "आज हवामान कसे आहे", "धन्यवाद", "क्रिकेट स्कोर"),
        "Gujarati" to listOf("નમસ્તે", "કેમ છો", "આજે હવામાન કેવું છે", "આભાર", "ક્રિકેટ સ્કોર"),
        "Tamil" to listOf("வணக்கம்", "எப்படி இருக்கீங்க", "இன்று வானிலை எப்படி", "நன்றி", "கிரிக்கெட் ஸ்கோர்"),
        "Telugu" to listOf("నమస్కారం", "ఎలా ఉన్నారు", "ఈరోజు వాతావరణం ఎలా ఉంది", "ధన్యవాదాలు", "క్రికెట్ స్కోర్"),
        "Kannada" to listOf("ನಮಸ್ಕಾರ", "ಹೇಗಿದ್ದೀರಿ", "ಇವತ್ತು ಹವಾಮಾನ ಹೇಗಿದೆ", "ಧನ್ಯವಾದ", "ಕ್ರಿಕೆಟ್ ಸ್ಕೋರ್"),
        "Malayalam" to listOf("നമസ്കാരം", "സുഖമാണോ", "ഇന്ന് കാലാവസ്ഥ എങ്ങനെ", "നന്ദി", "ക്രിക്കറ്റ് സ്കോർ"),
    )

    /** A sales question with only a period word changed: the period must be read in each language. */
    private val periodPhrases: Map<String, List<Pair<String, PeriodWord>>> = linkedMapOf(
        "Marathi" to listOf(
            "आज विक्री" to TODAY, "काल विक्री" to YESTERDAY,
            "या महिन्यात विक्री" to THIS_MONTH, "मागच्या महिन्यात विक्री" to LAST_MONTH,
        ),
        "Gujarati" to listOf(
            "આજે વેચાણ" to TODAY, "ગઈકાલે વેચાણ" to YESTERDAY,
            "આ મહિને વેચાણ" to THIS_MONTH, "ગયા મહિને વેચાણ" to LAST_MONTH,
        ),
        "Tamil" to listOf(
            "இன்றைக்கு விற்பனை" to TODAY, "நேற்றைக்கு விற்பனை" to YESTERDAY,
            "இந்த மாதம் விற்பனை" to THIS_MONTH, "கடந்த மாதம் விற்பனை" to LAST_MONTH,
        ),
        "Telugu" to listOf(
            "ఈరోజు అమ్మకాలు" to TODAY, "నిన్న అమ్మకాలు" to YESTERDAY,
            "ఈ నెల అమ్మకాలు" to THIS_MONTH, "గత నెల అమ్మకాలు" to LAST_MONTH,
        ),
        "Kannada" to listOf(
            "ಇವತ್ತು ಮಾರಾಟ" to TODAY, "ನಿನ್ನೆ ಮಾರಾಟ" to YESTERDAY,
            "ಈ ತಿಂಗಳು ಮಾರಾಟ" to THIS_MONTH, "ಕಳೆದ ತಿಂಗಳು ಮಾರಾಟ" to LAST_MONTH,
        ),
        "Malayalam" to listOf(
            "ഇന്ന് വിൽപ്പന" to TODAY, "ഇന്നലെ വിൽപ്പന" to YESTERDAY,
            "ഈ മാസം വിൽപ്പന" to THIS_MONTH, "കഴിഞ്ഞ മാസം വിൽപ്പന" to LAST_MONTH,
        ),
    )

    private val all get() = languages.values.flatten()

    // ---------------------------------------------------------------- tests

    @Test fun theTablesAreBigEnough() {
        for ((name, list) in languages) {
            assertTrue("$name has ${list.size} phrases", list.size >= 25)
            assertTrue("$name core phrases ${list.count { it.core }}", list.count { it.core } in 3..4)
        }
        for ((name, list) in unknown) assertEquals("$name must-be-unknown phrases", 5, list.size)
        assertEquals(languages.keys, unknown.keys)
        assertEquals(languages.keys, periodPhrases.keys)
    }

    @Test fun everyCorePhrasePasses() {
        val misses = all.filter { it.core }.mapNotNull { miss(it) }
        assertTrue("${misses.size} core phrase(s) missed:\n" + misses.joinToString("\n"), misses.isEmpty())
    }

    @Test fun eachLanguagePassesAtLeast90Percent() {
        for ((name, list) in languages) {
            val misses = list.mapNotNull { miss(it) }
            val percent = (list.size - misses.size) * 100.0 / list.size
            println("$name: ${list.size - misses.size} of ${list.size} passed (%.1f%%)".format(percent))
            misses.forEach { println("MISS $name $it") }
            assertTrue("$name only %.1f%%; misses:\n".format(percent) + misses.joinToString("\n"), percent >= 90.0)
        }
    }

    @Test fun everyMustBeUnknownPhraseIsUnknown() {
        val wrong = unknown.flatMap { (lang, list) ->
            list.map { lang to it }.map { (l, text) -> Triple(l, text, parse(text)) }
                .filter { it.third.intent != UNKNOWN }
                .map { "$lang '${it.second}' understood as ${show(it.third)}" }
        }
        assertTrue("${wrong.size} phrase(s) should be UNKNOWN:\n" + wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test fun smallTalkIsNeverSure() {
        for ((lang, list) in unknown) {
            for (text in list) {
                assertFalse("$lang '$text' must not be sure", parse(text).sure)
            }
        }
    }

    @Test fun aPeriodWordInEachLanguageGivesTheRightPeriod() {
        val wrong = periodPhrases.flatMap { (lang, list) ->
            list.mapNotNull { (text, period) ->
                val u = parse(text)
                val right = u.period == period && u.intent == SALES
                if (right) null else "$lang '$text' expected SALES $period; understood: ${show(u)}"
            }
        }
        assertTrue("${wrong.size} period phrase(s) missed:\n" + wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test fun everyLanguageCoversTheMainPeriods() {
        for ((name, list) in languages) {
            val seen = list.mapNotNull { it.period }.toSet()
            assertTrue("$name periods $seen", seen.containsAll(listOf(TODAY, YESTERDAY, THIS_MONTH, LAST_MONTH)))
        }
    }

    @Test fun aNativeScriptQuestionWithAnEnglishNameFindsTheParty() {
        for ((name, list) in languages) {
            val c = list.first { it.intent == PARTY_BALANCE }
            val u = parse(c.text)
            assertEquals("$name: ${show(u)}", PARTY_BALANCE, u.intent)
            assertTrue("$name: ${show(u)}", u.parties.isNotEmpty())
        }
    }
}
