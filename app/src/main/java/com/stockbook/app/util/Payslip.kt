package com.stockbook.app.util

import android.content.Context
import com.stockbook.app.data.Payroll
import com.stockbook.app.data.ledger.ShopQueries
import java.io.File

/** A staff member's payslip for a month ([Payroll.Month]) as a PDF, in English like bills. */
fun payslipPdf(shop: ShopQueries, ctx: Context, m: Payroll.Month, monthName: String): File = inEnglish {
    val p = PdfWriter()
    p.businessHeader(shop)
    p.title("PAYSLIP")
    p.pair("Name: ${m.staff.name}", monthName, 10f, bold = true)
    p.text(m.staff.role.label, 9f)
    p.space(6f)
    p.rule()
    val rate = money(m.staff.salary)
    val pay = if (m.staff.dailyWage) "Daily wage $rate" else "Monthly salary $rate"
    p.pair(pay, "Days in month: ${m.days}")
    p.pair("Present: ${m.present}   Half days: ${m.half}", "Absent: ${m.absent}   Paid leave: ${m.leave}")
    p.pair("Days paid", m.paidDays.q())
    p.rule()
    p.pair("Earned this month", money(m.earned), 11f, bold = true)
    if (m.carried > 0) p.pair("Still owed from earlier months", money(m.carried))
    if (m.carried < 0) p.pair("Advance from earlier months", "- " + money(-m.carried))
    m.payments.forEach { e ->
        val kind = if (e.category == Payroll.ADVANCE) "Advance" else "Paid"
        p.pair("$kind ${e.date.dateStr()}", money(e.paid.rupees()))
    }
    p.pair("Total paid", money(m.paid), bold = true)
    p.rule()
    p.pair(if (m.due >= 0) "Balance to pay" else "Paid in advance", money(kotlin.math.abs(m.due)), 12f, bold = true)
    p.finish(ctx, "Payslip_${m.staff.name.filter { it.isLetterOrDigit() }}_${fileStamp()}.pdf")
}
