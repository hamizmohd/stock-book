package com.stockbook.app.assistant

import com.stockbook.app.data.assistant.SmallTalk
import com.stockbook.app.data.assistant.SmallTalkKind
import com.stockbook.app.data.assistant.SmallTalkKind.BYE
import com.stockbook.app.data.assistant.SmallTalkKind.HELLO
import com.stockbook.app.data.assistant.SmallTalkKind.HELP
import com.stockbook.app.data.assistant.SmallTalkKind.HOW_ARE_YOU
import com.stockbook.app.data.assistant.SmallTalkKind.OKAY
import com.stockbook.app.data.assistant.SmallTalkKind.THANKS
import com.stockbook.app.data.assistant.SmallTalkKind.WHO_ARE_YOU
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** "Ask StockBook": greetings and other everyday words, in the eight languages and Hinglish. */
class SmallTalkTest {
    private fun said(kind: SmallTalkKind, vararg texts: String) =
        texts.forEach { assertEquals(it, kind, SmallTalk.of(it)) }

    @Test fun greetings() = said(
        HELLO, "hi", "Hi!", "hiii", "Hello", "hello ji", "hey there", "Good morning", "namaste", "Namaste ji 🙏",
        "नमस्ते", "नमस्कार", "राम राम", "vanakkam", "வணக்கம்", "నమస్కారం", "ನಮಸ್ಕಾರ", "നമസ്കാരം", "કેમ છો",
        "hi stockbook",
    )

    @Test fun thanks() = said(
        THANKS, "thanks", "Thank you", "thank you so much", "thanks bhai", "shukriya", "dhanyavad", "धन्यवाद",
        "ok thanks", "நன்றி", "ధన్యవాదాలు", "ಧನ್ಯವಾದಗಳು", "നന്ദി", "આભાર",
    )

    @Test fun howAreYou() = said(
        HOW_ARE_YOU, "how are you", "hello, how are you?", "kaise ho", "कैसे हो", "kya haal hai",
    )

    @Test fun whoAndWhat() {
        said(WHO_ARE_YOU, "who are you", "what is your name", "aap kaun ho", "आप कौन हैं", "tum kaun ho")
        said(HELP, "help", "what can you do", "madad karo", "मदद", "kya kar sakte ho", "hi, what can you do?")
    }

    @Test fun byeAndOkay() {
        said(BYE, "bye", "bye bye", "good night", "alvida", "tata")
        said(OKAY, "ok", "okay", "theek hai", "accha", "ठीक है", "nice", "great")
    }

    @Test fun aShopQuestionIsNeverSmallTalk() {
        listOf(
            "hi, aaj kitna becha", "hello how much did I sell today", "thanks, ravi ka balance",
            "namaste rice ka stock",
            "", "   ", "?", "Hello Traders ka balance", "good morning sales today", "ok cash kitna hai",
        ).forEach { assertNull(it, SmallTalk.of(it)) }
    }
}
