package com.stockbook.app

import com.stockbook.app.data.sync.ChangeSource
import com.stockbook.app.util.Sync
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Change sets go between phones in pieces ([Sync.sendChanges], [Sync.readChanges]), so a big shop's first sync is
 * never one huge message: every change arrives once and in order, puts before deletes, and a set that was cut short
 * or lost a piece is refused instead of being taken as complete.
 */
class SyncPiecesTest {
    /** Two ends of one encrypted connection on this computer: [phone] talks to [main]. */
    private class Link(val phone: Sync.Channel, val main: Sync.Channel, val sockets: List<Socket>) {
        fun close() = sockets.forEach { it.close() }
    }

    private fun connect(): Link {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            val a = Socket(InetAddress.getLoopbackAddress(), server.localPort)
            val b = server.accept()
            val ka = Sync.newKeyPair()
            val kb = Sync.newKeyPair()
            fun ch(s: Socket, mine: java.security.KeyPair, theirs: java.security.KeyPair, client: Boolean) =
                Sync.Channel(
                    DataInputStream(s.getInputStream()), DataOutputStream(s.getOutputStream()), mine,
                    theirs.public.encoded, client,
                )
            return Link(ch(a, ka, kb, true), ch(b, kb, ka, false), listOf(a, b))
        }
    }

    /** [n] bills' worth of changes (about 300 characters each), then [dels] deletes. */
    private fun changes(n: Int, dels: Int = 0, now: Long = 77): ChangeSource {
        val puts = JSONArray()
        repeat(n) { k ->
            puts.put(
                JSONObject().put("t", "entries").put("at", k.toLong())
                    .put("v", JSONObject().put("id", "bill-$k").put("remark", "x".repeat(250))),
            )
        }
        val d = JSONArray()
        repeat(dels) { k -> d.put(JSONObject().put("t", "items").put("id", "gone-$k").put("at", k.toLong())) }
        return ChangeSource.of(JSONObject().put("now", now).put("puts", puts).put("dels", d))
    }

    @Test fun aBigSetGoesInSeveralPiecesAndArrivesWholeAndInOrder() {
        val link = connect()
        try {
            val sent = 12_000
            var count = 0
            val sender = thread { count = Sync.sendChanges(link.phone, changes(sent, dels = 30)) }
            val pieces = ArrayList<JSONObject>()
            val now = runBlocking { Sync.readChanges(link.main) { pieces += it } }
            assertEquals(77L, now)
            assertTrue("several pieces, not one message: ${pieces.size}", pieces.size >= 3)
            pieces.forEach {
                assertTrue("a piece is about 1 MB at most", it.toString().length < Sync.PIECE_TEXT + 1_000)
            }
            val ids = pieces.flatMap { p ->
                val a = p.optJSONArray("puts") ?: JSONArray()
                (0 until a.length()).map { a.getJSONObject(it).getJSONObject("v").getString("id") }
            }
            assertEquals((0 until sent).map { "bill-$it" }, ids)
            val dels = pieces.dropWhile { it.has("puts") }
            assertTrue("deletes come after every put", dels.isNotEmpty() && dels.none { it.has("puts") })
            assertEquals(30, dels.sumOf { it.getJSONArray("dels").length() })
            sender.join()
            assertEquals(sent + 30, count)
        } finally {
            link.close()
        }
    }

    @Test fun anEmptySetIsJustTheEnd() {
        val link = connect()
        try {
            thread { Sync.sendChanges(link.phone, changes(0, now = 5)) }
            var pieces = 0
            assertEquals(5L, runBlocking { Sync.readChanges(link.main) { pieces++ } })
            assertEquals(0, pieces)
        } finally {
            link.close()
        }
    }

    @Test fun whatTheOtherPhoneMayNotSeeIsLeftOut() {
        val link = connect()
        try {
            thread {
                Sync.sendChanges(
                    link.phone, changes(10, dels = 4),
                    put = { c -> c.takeIf { it.getJSONObject("v").getString("id") != "bill-3" } },
                    del = { it.getString("id") != "gone-0" },
                )
            }
            var puts = 0
            var dels = 0
            runBlocking {
                Sync.readChanges(link.main) {
                    puts += it.optJSONArray("puts")?.length() ?: 0
                    dels += it.optJSONArray("dels")?.length() ?: 0
                }
            }
            assertEquals(9, puts)
            assertEquals(3, dels)
        } finally {
            link.close()
        }
    }

    @Test fun aSetCutShortIsNotTakenAsComplete() {
        val link = connect()
        try {
            thread {
                // Two pieces, then the connection drops before the end.
                link.phone.write(JSONObject().put("puts", JSONArray().put(JSONObject().put("t", "items"))).toString())
                link.phone.write(JSONObject().put("puts", JSONArray().put(JSONObject().put("t", "items"))).toString())
                link.sockets[0].close()
            }
            var pieces = 0
            val r = runCatching { runBlocking { Sync.readChanges(link.main) { pieces++ } } }
            assertTrue("refused: ${r.exceptionOrNull()}", r.isFailure)
            assertEquals(2, pieces)
        } finally {
            link.close()
        }
    }

    @Test fun anEndThatDoesNotMatchWhatArrivedIsRefused() {
        val link = connect()
        try {
            thread {
                link.phone.write(JSONObject().put("puts", JSONArray().put(JSONObject().put("t", "items"))).toString())
                link.phone.write(JSONObject().put("end", true).put("now", 1).put("count", 2).toString())
            }
            val r = runCatching { runBlocking { Sync.readChanges(link.main) {} } }
            val why = r.exceptionOrNull()?.message.orEmpty()
            assertTrue(why, why.contains("Not all"))
        } finally {
            link.close()
        }
    }
}
