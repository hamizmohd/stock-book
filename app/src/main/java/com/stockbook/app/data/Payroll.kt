package com.stockbook.app.data

import java.util.Calendar

/**
 * Staff salary for a month (docs/COMPETITORS.md, backlog 6) from attendance and what was paid.
 *
 * A monthly salary is paid for every day of the month except absences (half a day off counts half), so the owner
 * only marks absences. A daily wage is paid for the days marked present or on paid leave (half days count half).
 * What was paid is every expense paid to the staff member ([Entry.paidTo]) dated in the month: salary, or an advance
 * ([ADVANCE]). What is left over from earlier months (salary not yet paid, or an advance not yet earned) is carried
 * into the month, from the month the app started keeping their pay ([Staff.payFrom]) or an earlier month the owner
 * marked or paid. Nothing is earned before the day they joined ([Staff.joinedOn], when known): the month they joined
 * is paid from that day.
 */
object Payroll {
    /** The expense category of a salary payment. */
    const val SALARY = "Salary"

    /** The expense category of an advance: money given before it is earned, taken off later pay. */
    const val ADVANCE = "Salary advance"

    /** How far back a balance is carried from (two years is plenty for a shop's staff). */
    private const val MAX_MONTHS_BACK = 24

    /** Days marked in a month, by kind. */
    data class Marks(val present: Int, val half: Int, val absent: Int, val leave: Int)

    /**
     * One staff member's month. [carried] is what was left from earlier months (positive: salary still owed;
     * negative: advance still to be earned). [due] is what is owed now (negative: paid ahead).
     */
    class Month(
        val staff: Staff,
        /** yyyyMM. */
        val yearMonth: Int,
        val days: Int,
        val marks: Marks,
        val payments: List<Entry>,
        val carried: Double = 0.0,
        /** The first day of the month that counts (after the day they joined); past [days]: none does. */
        val firstDay: Int = 1,
    ) {
        /** The pay agreed for this month (it may have changed since, [Staff.earlierPay]). */
        val salary: Double
        val dailyWage: Boolean

        init {
            val rate = staff.payIn(yearMonth)
            salary = rate.salary
            dailyWage = rate.dailyWage
        }

        /** Days paid: present, leave and half days for a daily wage; every day counted but absences for a salary. */
        val paidDays: Double = if (dailyWage) {
            marks.present + marks.leave + marks.half * 0.5
        } else {
            (days - firstDay + 1).coerceAtLeast(0) - marks.absent - marks.half * 0.5
        }

        /** True when they joined after this month: nothing is owed for it. */
        val beforeJoining: Boolean get() = firstDay > days

        /** What the month's days earned (to the paisa). */
        val earned: Double =
            toPaise(if (dailyWage) salary * paidDays else salary * paidDays / days) / 100.0

        val present: Int get() = marks.present
        val half: Int get() = marks.half
        val absent: Int get() = marks.absent
        val leave: Int get() = marks.leave
        val paid: Double get() = payments.sumOf { it.paid.rupees() }
        val advances: Double get() = payments.filter { it.category == ADVANCE }.sumOf { it.paid.rupees() }
        val due: Double get() = toPaise(earned + carried - paid) / 100.0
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

    /** yyyyMMdd of day [d] of [year]/[month]. */
    fun dayKey(year: Int, month: Int, d: Int): Int = year * 10_000 + month * 100 + d

    /** Days in [year]/[month]. */
    fun daysIn(year: Int, month: Int): Int = Calendar.getInstance().apply {
        clear()
        set(year, month - 1, 1)
    }.getActualMaximum(Calendar.DAY_OF_MONTH)

    /** [staff]'s marks in [year]/[month], by day of the month (1-31). */
    fun dayMarks(staff: Staff, marks: List<Attendance>, year: Int, month: Int): Map<Int, Presence> {
        val from = year * 10_000 + month * 100
        return marks.filter {
            it.staffId == staff.id && it.day / 100 == from / 100
        }.associate { it.day - from to it.presence }
    }

    /** The first day of [year]/[month] that counts for [staff]: 1, the day they joined, or past the month's end. */
    private fun firstDay(staff: Staff, year: Int, month: Int, days: Int): Int {
        val joined = staff.joinedOn.takeIf { it > 0 } ?: return 1
        val ym = year * 100 + month
        return when {
            joined / 100 > ym -> days + 1
            joined / 100 == ym -> joined % 100
            else -> 1
        }
    }

    /** One month on its own: what was marked, earned and paid in it. */
    private fun alone(staff: Staff, marks: List<Attendance>, entries: List<Entry>, year: Int, month: Int): Month {
        val range = monthRange(year, month)
        val days = daysIn(year, month)
        val first = firstDay(staff, year, month, days)
        val mine = dayMarks(staff, marks, year, month).filterKeys { it >= first }.values
        fun count(p: Presence) = mine.count { it == p }
        val present = count(Presence.PRESENT)
        val half = count(Presence.HALF)
        val absent = count(Presence.ABSENT)
        val leave = count(Presence.LEAVE)
        val payments = entries.filter { it.type == EntryType.EXPENSE && it.paidTo == staff.id && it.date in range }
        return Month(
            staff, year * 100 + month, days, Marks(present, half, absent, leave), payments.sortedBy { it.date },
            firstDay = first,
        )
    }

    /** [staff]'s [year]/[month], with what is carried from the months before it. */
    fun month(staff: Staff, marks: List<Attendance>, entries: List<Entry>, year: Int, month: Int): Month {
        val m = alone(staff, marks, entries, year, month)
        val carried = carriedInto(staff, marks, entries, year, month)
        return Month(staff, m.yearMonth, m.days, m.marks, m.payments, carried, m.firstDay)
    }

    /**
     * What is left from the months before [year]/[month]: earned minus paid in each, from the month the app started
     * keeping [staff]'s pay ([keptFrom]), or an earlier month with a mark or a payment for them (at most
     * [MAX_MONTHS_BACK] months back). A staff member with no salary set earns nothing, so only payments count (as
     * advances).
     */
    fun carriedInto(staff: Staff, marks: List<Attendance>, entries: List<Entry>, year: Int, month: Int): Double {
        val firstMark = marks.filter { it.staffId == staff.id }.minOfOrNull { it.day / 100 }
        val firstPay = entries.filter { it.type == EntryType.EXPENSE && it.paidTo == staff.id }
            .minOfOrNull { dayOf(it.date) / 100 }
        val first = listOfNotNull(firstMark, firstPay, keptFrom(staff) / 100).min()
        var y = year
        var mo = month
        var total = 0L
        repeat(MAX_MONTHS_BACK) {
            mo -= 1
            if (mo == 0) {
                mo = 12
                y -= 1
            }
            if (y * 100 + mo < first) return total / 100.0
            val m = alone(staff, marks, entries, y, mo)
            total += toPaise(m.earned - m.paid)
        }
        return total / 100.0
    }

    /**
     * The first day (yyyyMMdd) whose pay the app has kept for [staff]: the day it started ([Staff.payFrom]), or the
     * day they joined if that is later. The joining day alone is not enough: a worker of two years added today would
     * otherwise be shown two years of salary as owed.
     */
    fun keptFrom(staff: Staff): Int = maxOf(staff.joinedOn, staff.payFrom.takeIf { it > 0 } ?: KEPT_SINCE)

    /**
     * Salaries could first be kept in the app in November 2026 (version 3.1). For staff saved before
     * [Staff.payFrom] was recorded, no month before it was ever kept, so none before it is owed.
     */
    private const val KEPT_SINCE = 20261101
}
