package com.stockbook.app.data.sync

/**
 * This phone's clock for stamping edits, so the newest edit wins a sync.
 *
 * [now] gives strictly increasing milliseconds, so two changes never share a stamp. The hybrid part is [observe]:
 * every stamp seen from another phone moves this clock past it. An edit made here after a sync is therefore always
 * "newer" than everything received in that sync, whatever the two phones' own clocks say. Without this, a phone
 * whose clock ran an hour fast kept winning for an hour: the other phone's later corrections were stamped earlier
 * and were thrown away. (Edits made on two phones between syncs still go by each phone's clock; see
 * Sync.clockSkewMs.)
 *
 * [wall] is the phone's own clock; tests pass a fake one to act as a phone whose clock is wrong.
 */
class HybridClock(private val wall: () -> Long = System::currentTimeMillis) {
    private var last = 0L

    /** The phone's own (wall) clock right now. */
    fun wall(): Long = wall.invoke()

    /** The next stamp: strictly after every stamp given or observed so far, and never behind the wall clock. */
    fun now(): Long {
        val n = maxOf(wall(), if (last == Long.MAX_VALUE) last else last + 1)
        last = n
        return n
    }

    /** A stamp seen from another phone (or on disk) moves this clock past it. */
    fun observe(stamp: Long) {
        if (stamp > last) last = stamp
    }

    /** Forget every stamp seen, as when another shop's data is opened. */
    fun reset() {
        last = 0L
    }

    /** The latest stamp this phone accepts from another phone (or from its own files) right now. */
    fun limit(): Long {
        val w = wall()
        return if (w > Long.MAX_VALUE - MAX_AHEAD_MS) Long.MAX_VALUE else w + MAX_AHEAD_MS
    }

    /** Whether [stamp] is believable: no more than [MAX_AHEAD_MS] ahead of this phone's own clock. */
    fun accepts(stamp: Long): Boolean = stamp <= limit()

    companion object {
        /**
         * Stamps more than this far ahead of this phone's own clock are not believed. Without a limit, one phone set
         * months ahead dragged every phone's clock forward for good, and a stamp near Long.MAX_VALUE made its record
         * impossible to overwrite (and overflowed [now]). Two days, so a phone whose date is set a day wrong still
         * syncs (its partner's stamps then arrive just over a day ahead), while a phone months ahead is refused.
         */
        const val MAX_AHEAD_MS = 48 * 3_600_000L
    }
}
