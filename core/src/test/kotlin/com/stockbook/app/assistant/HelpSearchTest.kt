package com.stockbook.app.assistant

import com.stockbook.app.data.assistant.HelpAsks
import com.stockbook.app.data.assistant.HelpSearch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Ask StockBook" help: "how do I…?" about the app finds the right topic in every language (docs/ASSISTANT.md). */
class HelpSearchTest {
    private val help = HelpSearch()

    private val misses = mutableListOf<String>()

    @After fun noMisses() {
        assertTrue(misses.joinToString("\n"), misses.isEmpty())
    }

    private fun finds(topic: String, vararg asked: String) = asked.forEach {
        val found = help.find(it)?.topic
        if (topic != found) misses += "$it: expected $topic, got $found"
    }

    @Test fun everyTopicHasQuestionsInEveryLanguage() {
        val scripts = listOf('ऀ', '઀', '஀', 'ఀ', 'ಀ', 'ഀ') // Devanagari … Malayalam
        HelpAsks.ALL.forEach { (topic, asks) ->
            assertTrue("$topic has few questions", asks.size >= 20)
            scripts.forEach { start ->
                val inScript = asks.any { a -> a.any { it in start..start + 0x7F } }
                assertTrue("$topic has none in ${start.code.toString(16)}", inScript)
            }
        }
    }

    @Test fun nearlyEveryExampleFindsItsOwnTopic() {
        val all = HelpAsks.ALL.flatMap { (topic, asks) -> asks.map { it to topic } }
        val missed = all.filter { (asked, topic) -> help.find(asked)?.topic != topic }
        println("Help: ${all.size - missed.size} of ${all.size} examples find their topic")
        missed.take(40).forEach { (asked, topic) -> println("  “$asked” → ${help.find(asked)?.topic} (want $topic)") }
        assertTrue("${missed.size} of ${all.size} missed", missed.size * 100 <= all.size * 8)
    }

    @Test fun questionsWordedNewlyAreFound() {
        finds("make_sale_bill", "how can I make a bill", "naya bill kaise banau", "बिल कैसे बनाते हैं")
        finds("google_drive_backup", "google drive pe backup kaise le", "drive backup")
        finds("change_language", "how to change the language", "app ki bhasha kaise badle")
        finds("app_lock_pin", "how to put a pin on the app", "app par pin lagana hai")
        finds("print_thermal", "how to connect bluetooth printer", "printer kaise jode")
        finds("staff_roles", "how to add my staff", "staff kaise add kare")
        finds("gst_setup", "where do I enter my gstin", "gst number kahan dale")
        finds("restore_new_phone", "I bought a new phone, how to get my data", "naye phone me data kaise laye")
        finds("record_expense", "how to write an expense", "kharcha kaise jode")
    }

    @Test fun conversationalRequestsWorkAcrossTheWholeHelpCatalogue() {
        val requests = listOf(
            "Can you tell me about", "Could you please help me with", "Walk me through",
            "Please explain", "I need help with", "Would you guide me through", "I want to know about",
            "Hey, could you show me how I can", "I’d like to learn more about",
        )
        for ((topic, examples) in HelpAsks.ALL) {
            val english = examples.first { it.all { char -> char.code < 128 } && help.find(it)?.topic == topic }
            for (request in requests) {
                val question = "$request $english, please?"
                finds(topic, question)
            }
        }
        finds("google_drive_backup", "could you help me with drive backup please?")
        finds("print_thermal", "walk me through connecting a bluetooth printer")
        assertNull(help.find("could you please help me to play some music?"))
    }

    @Test fun oneLetterMistakesAcrossTopicsDoNotChangeTheAnswer() {
        val wrong = mutableListOf<String>()
        var correct = 0
        var total = 0
        for ((topic, examples) in HelpAsks.ALL) {
            val phrase = examples.first { Regex("[a-z]{5}").containsMatchIn(it) && it.all { c -> c.code < 128 } }
            val word = Regex("[a-zA-Z]{5,}").findAll(phrase).maxBy { it.value.length }
            val original = word.value
            val i = original.length / 2
            val variants = listOf(
                original.removeRange(i, i + 1), original.replaceRange(i, i + 1, "x"),
                original.replaceRange(i, i, "z"),
                original.replaceRange(i, i + 2, original.substring(i, i + 2).reversed()),
            )
            for (variant in variants) {
                val q = phrase.replaceRange(word.range, variant)
                val found = help.find(q)?.topic
                total++
                if (found == topic) {
                    correct++
                } else if (found != null) {
                    wrong += "$q: $found instead of $topic"
                }
            }
        }
        val unanswered = total - correct - wrong.size
        println("Spelling audit: $correct correct, ${wrong.size} wrong, $unanswered unanswered / $total")
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
        assertTrue("Too many unrecognised spelling variants: $correct/$total", correct * 100 >= total * 95)
    }

    @Test fun typosAndShortWordsStillFind() {
        finds("google_drive_backup", "gogle drive backup")
        finds("barcode_scan", "how to scan barcod")
    }

    @Test fun somethingElseFindsNothing() {
        listOf("play some music", "what is the weather", "asdf qwer", "cricket score", "").forEach {
            assertNull(it, help.find(it))
        }
    }

    @Test fun howToIsToldApartFromADoNow() {
        assertTrue(HelpAsks.isHowTo("bill kaise banaye"))
        assertTrue(HelpAsks.isHowTo("how do I make a bill"))
        assertTrue(HelpAsks.isHowTo("बिल कैसे बनाएं"))
        assertFalse(HelpAsks.isHowTo("ravi ka bill banao"))
        assertFalse(HelpAsks.isHowTo("new sale for ravi"))
        assertFalse(HelpAsks.isHowTo("how much did I sell today"))
        assertFalse(HelpAsks.isHowTo("how many bills today"))
    }

    @Test fun missingOrAmbiguousHelpNeverInventsATopic() {
        assertNull(HelpSearch(emptyMap()).find("help"))
        val ambiguous = HelpSearch(mapOf("one" to listOf("set lock"), "two" to listOf("set lock")))
        assertNull(ambiguous.find("set lock"))
        assertNull(help.find("x".repeat(10000)))
    }

    @Test fun aQuestionIsFoundQuickly() {
        val asked = listOf("how to make a bill", "बिल कैसे बनाएं", "google drive backup kaise le", "gst setup")
        help.find(asked.first())
        val start = System.nanoTime()
        repeat(100) { asked.forEach { help.find(it) } }
        val each = (System.nanoTime() - start) / 400 / 1_000_000.0
        println("Help: %.3f ms a question".format(each))
        assertTrue("$each ms", each < 5.0)
    }
}
