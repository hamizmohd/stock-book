package com.stockbook.app.data

import com.stockbook.app.data.repo.SettingsRepository

/**
 * Bills put on hold (B4 in the road-to-10 plan): a half-made bill set aside to serve another customer, then picked
 * up again with nothing lost. A held bill is the unsaved bill itself ([Entry]) kept in this phone's settings: it has
 * no number, moves no stock or money, and isn't synced, since it belongs to whoever is at this counter. Saving it
 * removes it from the list.
 */
object HeldBills {
    /** At most this many bills on hold at once: a counter, not a second list of bills. */
    const val MAX = 10

    /** Bills on hold, the most recently held first. */
    fun list(settings: Settings): List<Entry> = settings.held.sortedByDescending { it.createdAt }

    fun get(settings: Settings, id: String): Entry? = settings.held.firstOrNull { it.id == id }

    /**
     * Puts [draft] on hold (replacing it if it was already held, when picked up and held again). False when
     * [MAX] other bills are already on hold or the bill has no items.
     */
    fun hold(repo: SettingsRepository, draft: Entry, now: Long = System.currentTimeMillis()): Boolean {
        if (draft.lines.isEmpty()) return false
        val others = repo.current.held.filter { it.id != draft.id }
        if (others.size >= MAX) return false
        repo.update { it.copy(held = others + draft.copy(number = 0, series = "", createdAt = now)) }
        return true
    }

    /** Takes bill [id] off hold (it was saved, or the owner discarded it). */
    fun release(repo: SettingsRepository, id: String) {
        if (repo.current.held.any { it.id == id }) repo.update { s -> s.copy(held = s.held.filter { it.id != id }) }
    }
}
