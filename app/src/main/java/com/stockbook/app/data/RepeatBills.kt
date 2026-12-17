package com.stockbook.app.data

import com.stockbook.app.data.repo.EntryRepository
import com.stockbook.app.data.repo.SettingsRepository
import java.util.Calendar

/**
 * Bills made again every week or month (docs/COMPETITORS.md, backlog 7): rent, a maintenance contract, a regular
 * customer's order. There is no server, so the copies due are made when the app opens ([makeDue]) on the phone where
 * the repeat was set up (schedules are in that phone's settings, so two phones never both make one).
 */
object RepeatBills {
    /**
     * The [k]th repeat of a bill dated [date]: [k] weeks later, or [k] months later on the same day (the 31st falls
     * on a shorter month's last day, and is back on the 31st the month after: no drift).
     */
    fun occurrence(date: Long, monthly: Boolean, k: Int): Long = Calendar.getInstance().apply {
        timeInMillis = date
        if (monthly) add(Calendar.MONTH, k) else add(Calendar.DAY_OF_YEAR, 7 * k)
    }.timeInMillis

    /** The first repeat of a bill dated [date] that is after [after]. */
    fun firstAfter(date: Long, monthly: Boolean, after: Long): Long {
        var k = 1
        while (occurrence(date, monthly, k) <= after) k++
        return occurrence(date, monthly, k)
    }

    /** Starts (or changes) repeating [e], the next copy on its first repeat after [now]; [monthly] null stops it. */
    fun set(settings: SettingsRepository, e: Entry, monthly: Boolean?, now: Long) = settings.update { s ->
        val others = s.repeats.filter { it.entryId != e.id }
        val repeat = monthly?.let { RepeatBill(e.id, it, firstAfter(e.date, it, now)) }
        s.copy(repeats = others + listOfNotNull(repeat))
    }

    /** The repeat of bill [id] on this phone, or null. */
    fun of(settings: Settings, id: String): RepeatBill? = settings.repeats.firstOrNull { it.entryId == id }

    /**
     * Makes every copy due by [now] (catching up if the app wasn't opened for a while), each a new bill dated its
     * day, signed by [by] (name, staff id). A sale or purchase starts unpaid; a payment or expense keeps its amount.
     * A bill that was deleted stops repeating; one this user may not make waits for someone who may. The copies and
     * their next dates are saved together: after months away there can be a hundred, and none may be made twice.
     */
    fun makeDue(
        settings: SettingsRepository,
        entries: EntryRepository,
        now: Long,
        by: Pair<String, String>,
    ): List<Entry> {
        val repeats = settings.current.repeats
        if (repeats.isEmpty()) return emptyList()
        // One look through the bills for all the repeated ones (a copy of the list: years of bills are read fast).
        val wanted = repeats.mapTo(HashSet()) { it.entryId }
        val sources = entries.all.toList().filter { it.id in wanted }.associateBy { it.id }
        val copies = ArrayList<Entry>()
        val s = settings.current
        val kept = repeats.mapNotNull { r ->
            val source = sources[r.entryId] ?: return@mapNotNull null
            val (due, next) = dueDates(source.date, r, now)
            val made = due.map { copyOf(source, it, by, s) }
            if (made.isNotEmpty() && !entries.mayAdd(made.first())) return@mapNotNull r
            copies += made
            r.copy(next = next)
        }
        if (kept == repeats) return emptyList()
        return entries.addAll(copies, settings.current.copy(repeats = kept))
    }

    /** The dates of [r] (repeating a bill dated [date]) due by [now], and the one after them. */
    private fun dueDates(date: Long, r: RepeatBill, now: Long): Pair<List<Long>, Long> {
        val due = ArrayList<Long>()
        var next = r.next
        var k = 1
        while (next <= now) {
            due += next
            while (occurrence(date, r.monthly, k) <= next) k++
            next = occurrence(date, r.monthly, k)
        }
        return due to next
    }

    /**
     * A new bill like [e], dated [date]. Loyalty points spent on [e] are not spent again (their worth comes off the
     * discount), TDS and TCS are kept, the total is rounded as the shop rounds, and the IMEI / serial numbers of the
     * pieces sold are not copied (each piece is sold once).
     */
    private fun copyOf(e: Entry, date: Long, by: Pair<String, String>, s: Settings): Entry {
        val pointsWorth = e.pointsUsed * (s.pointValue.takeIf { it > 0 } ?: 1.0)
        val copy = Entry(
            type = e.type, storeId = e.storeId, partyId = e.partyId, date = date,
            lines = e.lines.map { if (it.serials.isEmpty()) it else it.copy(serials = "") },
            discount = (e.discount - Paise.of(pointsWorth)).coerceAtLeast(Paise.ZERO),
            charges = e.charges, paid = if (e.type.noItems) e.paid else Paise.ZERO, mode = e.mode, remark = e.remark,
            accountId = e.accountId, toAccountId = e.toAccountId, category = e.category, igst = e.igst,
            dueDate = if (e.dueDate > 0) date + (e.dueDate - e.date) else 0, createdBy = by.first,
            createdById = by.second, fields = e.fields, proforma = e.proforma, reverseCharge = e.reverseCharge,
            tds = e.tds, tcs = e.tcs,
        )
        return roundedToRupee(copy, s.roundOff)
    }
}
