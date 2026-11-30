package com.stockbook.app.data

import java.util.Calendar

/**
 * Staff salary for a month (docs/COMPETITORS.md, backlog 6) from attendance and what was paid.
 *
 * A monthly salary is paid for every day of the month except absences (half a day off counts half), so the owner
 * only marks absences. A daily wage is paid for the days marked present or on paid leave (half days count half).
 * What was paid is every expense paid to the staff member ([Entry.paidTo]) dated in the month; paying more than was
 * earned so far is an advance.
 */
object Payroll {
    /** Days marked in a month, by kind. */
    data class Marks(val present: Int, val half: Int, val absent: Int, val leave: Int)

    /** One staff member's month. [due] is what is still owed (negative: paid in advance). */
    class Month(
        val staff: Staff,
        val days: Int,
        val marks: Marks,
        val paidDays: Double,
        val earned: Double,
        val payments: List<Entry>,
    ) {
        val present: Int get() = marks.present
        val half: Int get() = marks.half
        val absent: Int get() = marks.absent
        val leave: Int get() = marks.leave
        val paid: Double get() = payments.sumOf { it.paid.rupees() }
        val due: Double get() = toPaise(earned - paid) / 100.0
    }

    /** yyyyMMdd of a date. */
    fun dayOf(t: Long): Int = Calendar.getInstance().apply { timeInMillis = t }.let {
        it.get(Calendar.YEAR) * 10_000 + (it.get(Calendar.MONTH) + 1) * 100 + it.get(Calendar.DAY_OF_MONTH)
    }

    /** The first moment of yyyyMMdd [day] and of the day after the month's last, for [year]/[month] (1-12). */
    fun monthRange(year: Int, month: Int): LongRange {
        val c = Calendar.getInstance().apply {
            clear()
            set(year, month - 1, 1)
        }
        val start = c.timeInMillis
        c.add(Calendar.MONTH, 1)
        return start until c.timeInMillis
    }

    fun month(staff: Staff, marks: List<Attendance>, entries: List<Entry>, year: Int, month: Int): Month {
        val range = monthRange(year, month)
        val days = Calendar.getInstance().apply { timeInMillis = range.first }.getActualMaximum(Calendar.DAY_OF_MONTH)
        val from = year * 10_000 + month * 100
        val mine = marks.filter { it.staffId == staff.id && it.day in (from + 1)..(from + days) }
        fun count(p: Presence) = mine.count { it.presence == p }
        val present = count(Presence.PRESENT)
        val half = count(Presence.HALF)
        val absent = count(Presence.ABSENT)
        val leave = count(Presence.LEAVE)
        val paidDays = if (staff.dailyWage) present + leave + half * 0.5 else days - absent - half * 0.5
        val earned = if (staff.dailyWage) staff.salary * paidDays else staff.salary * paidDays / days
        val payments = entries.filter { it.type == EntryType.EXPENSE && it.paidTo == staff.id && it.date in range }
        return Month(
            staff, days, Marks(present, half, absent, leave), paidDays, toPaise(earned) / 100.0,
            payments.sortedBy { it.date },
        )
    }
}
