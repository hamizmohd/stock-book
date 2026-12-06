@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.Payroll
import com.stockbook.app.data.Presence
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.Staff
import com.stockbook.app.util.*
import java.util.Calendar
import java.util.Locale

/** How each kind of day is named and coloured, everywhere attendance is shown. */
internal val PRESENCE_LABELS = listOf(
    Presence.PRESENT to "Present",
    Presence.HALF to "Half day",
    Presence.ABSENT to "Absent",
    Presence.LEAVE to "Paid leave",
)

internal fun presenceColor(p: Presence): Color = when (p) {
    Presence.PRESENT -> InGreen
    Presence.HALF -> Amber
    Presence.ABSENT -> OutRed
    Presence.LEAVE -> Brand
}

internal fun presenceSoft(p: Presence): Color = when (p) {
    Presence.PRESENT -> InGreenSoft
    Presence.HALF -> MarigoldSoft
    Presence.ABSENT -> OutRedSoft
    Presence.LEAVE -> BrandSoft
}

/** "December 2026" in the app's language. */
internal fun monthTitle(year: Int, month: Int): String {
    val c = Calendar.getInstance().apply {
        clear()
        set(year, month - 1, 1)
    }
    return java.text.SimpleDateFormat("MMMM yyyy", Locale(Display.settings().language)).format(c.time)
}

/** "Dec 2026" in English (payslips and remarks are in English, as bills are). */
internal fun monthEnglish(year: Int, month: Int): String {
    val c = Calendar.getInstance().apply {
        clear()
        set(year, month - 1, 1)
    }
    return java.text.SimpleDateFormat("MMM yyyy", Locale.ENGLISH).format(c.time)
}

/** What a staff member is paid, in a few words: "₹30,000 a month", "₹500 a day", or that none is set. */
internal fun payBasis(s: Staff): String = when {
    s.salary <= 0 -> t("No salary set")
    s.dailyWage -> t("{0} a day", money(s.salary))
    else -> t("{0} a month", money(s.salary))
}

/**
 * Attendance & salary: the month's pay for every staff member (what is still to pay, what was paid), the day's
 * attendance with one tap per person and "Mark all present", and a tap on a person for their month (calendar,
 * salary worked out, payments, pay or give an advance, payslip).
 */
@Composable
fun AttendanceScreen(nav: NavController) {
    val ctx = LocalContext.current
    val app = ctx.container
    val vm = viewModel { AttendanceViewModel(app.shop, app.staff, app.entries, app.policy) }
    var dayMs by rememberSaveable { mutableLongStateOf(System.currentTimeMillis()) }
    val cal = Calendar.getInstance().apply { timeInMillis = dayMs }
    val year = cal.get(Calendar.YEAR)
    val month = cal.get(Calendar.MONTH) + 1
    val day = Payroll.dayOf(dayMs)
    val months = vm.list.map { vm.month(it, year, month) }
    var adding by remember { mutableStateOf(false) }
    Scaffold(
        topBar = { BackBar(t("Attendance & salary"), { nav.back() }) },
        containerColor = Surface2,
        floatingActionButton = {
            if (vm.canEditStaff && vm.list.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = { adding = true },
                    icon = { Icon(Icons.Default.PersonAdd, null) },
                    text = { Text(t("Add worker")) },
                    containerColor = Brand,
                    contentColor = OnBrand,
                )
            }
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(bottom = 96.dp)) {
            item { MonthBar(year, month) { y, m -> dayMs = dayInMonth(dayMs, y, m) } }
            if (vm.list.isEmpty()) {
                item {
                    EmptyState(
                        Icons.Default.Group,
                        t("No staff added yet"),
                        t("Add your workers to mark attendance and work out their salary. They don't need the app."),
                        if (vm.canEditStaff) t("Add worker") to { adding = true } else null,
                    )
                }
                return@LazyColumn
            }
            item {
                HowItWorks(
                    "attendance",
                    "Set a monthly salary or a daily wage, and the app works out their pay from the attendance.",
                    "A monthly salary pays every day except absences; half days count half.",
                    "A daily wage pays the days marked present or on paid leave; half days count half.",
                    modifier = Modifier.padding(16.dp, 8.dp),
                )
            }
            item { PayrollSummary(months) }
            item {
                DayBar(dayMs, months.count { vm.presence(it.staff.id, day) != null }, months.size, vm.canMark, {
                    dayMs = it
                }) {
                    val n = vm.markAllPresent(day)
                    toast(ctx, tn(n, "{0} marked present", "{0} marked present"))
                }
            }
            items(months, key = { it.staff.id }) { m ->
                StaffDayRow(m, vm.presence(m.staff.id, day), vm.canMark, { p -> vm.mark(m.staff.id, day, p) }) {
                    nav.navigate(Routes.staffPay(m.staff.id, year * 100 + month))
                }
            }
        }
    }
    if (adding) {
        SalaryDialog(
            Staff(
                pin = "",
                role = com.stockbook.app.data.Role.VIEWER,
                joinedOn = Payroll.dayOf(System.currentTimeMillis()),
            ),
            onDismiss = { adding = false },
        ) { w ->
            adding = false
            val r = vm.saveStaff(w)
            toast(ctx, if (r is SaveResult.Ok) t("{0} added", w.name) else (r as SaveResult.Denied).reason)
        }
    }
}

/** [dayMs] moved to [year]/[month]: today in the current month, else the same day of the month (or its last). */
internal fun dayInMonth(dayMs: Long, year: Int, month: Int): Long {
    val now = Calendar.getInstance()
    if (now.get(Calendar.YEAR) == year && now.get(Calendar.MONTH) + 1 == month) return now.timeInMillis
    val c = Calendar.getInstance().apply { timeInMillis = dayMs }
    val d = c.get(Calendar.DAY_OF_MONTH).coerceAtMost(Payroll.daysIn(year, month))
    c.set(year, month - 1, d)
    return c.timeInMillis
}

/** ‹ December 2026 ›: never past the current month. */
@Composable
internal fun MonthBar(year: Int, month: Int, onMove: (Int, Int) -> Unit) {
    val now = Calendar.getInstance()
    val atNow = year * 12 + month >= now.get(Calendar.YEAR) * 12 + now.get(Calendar.MONTH) + 1
    fun move(by: Int) {
        val i = year * 12 + (month - 1) + by
        onMove(i / 12, i % 12 + 1)
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { move(-1) }) { Icon(Icons.Default.ChevronLeft, t("Previous month")) }
        Text(
            monthTitle(year, month),
            Modifier.weight(1f),
            fontWeight = FontWeight.Bold,
            fontSize = 18.sp,
            textAlign = TextAlign.Center,
        )
        IconButton(onClick = { move(1) }, enabled = !atNow) { Icon(Icons.Default.ChevronRight, t("Next month")) }
    }
}

/** The month at a glance: what is still to pay everyone, what was paid, and who has no salary set. */
@Composable
private fun PayrollSummary(months: List<Payroll.Month>) {
    val toPay = months.sumOf { it.due.coerceAtLeast(0.0) }
    val paid = months.sumOf { it.paid }
    val unset = months.count { it.staff.salary <= 0 }
    Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StatBox(t("Salary to pay"), money(toPay), Modifier.weight(1f), if (toPay > 0) OutRed else InGreen)
        StatBox(t("Paid this month"), money(paid), Modifier.weight(1f), Ink)
    }
    if (unset > 0) {
        Text(
            tn(
                unset,
                "{0} staff member has no salary set: tap them to set it",
                "{0} staff have no salary set: tap them to set it",
            ),
            fontSize = 13.sp,
            color = Amber,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
    }
}

/** The day being marked, how many are marked, and "Mark all present". */
@Composable
private fun DayBar(dayMs: Long, marked: Int, total: Int, canMark: Boolean, onDay: (Long) -> Unit, onAll: () -> Unit) {
    fun move(days: Int) = onDay(
        Calendar.getInstance().apply {
            timeInMillis = dayMs
            add(Calendar.DAY_OF_YEAR, days)
        }.timeInMillis,
    )
    val today = Payroll.dayOf(dayMs) == Payroll.dayOf(System.currentTimeMillis())
    SectionTitle(t("Attendance"), Modifier.padding(top = 8.dp))
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { move(-1) }) { Icon(Icons.Default.ChevronLeft, t("Previous day")) }
        Column(Modifier.weight(1f)) {
            Text(
                if (today) t("Today") + ", " + dayMs.dateStr() else dayMs.dateStr(),
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
            )
            Text(t("{0} of {1} marked", marked, total), fontSize = 12.sp, color = TextMuted)
        }
        if (!today) TextButton(onClick = { onDay(System.currentTimeMillis()) }) { Text(t("Today")) }
        IconButton(onClick = { move(1) }, enabled = !today) { Icon(Icons.Default.ChevronRight, t("Next day")) }
    }
    if (canMark && marked < total) {
        OutlinedButton(
            onClick = onAll,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).heightIn(min = 48.dp),
        ) {
            Icon(Icons.Default.DoneAll, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(t("Mark the rest present"))
        }
    }
}

/** One staff member: name, pay, what is still to pay this month, and the day's mark (tap again to clear). */
@Composable
private fun StaffDayRow(
    m: Payroll.Month,
    now: Presence?,
    canMark: Boolean,
    onMark: (Presence?) -> Unit,
    onOpen: () -> Unit,
) {
    Column(Modifier.listCard(onOpen)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LetterChip(m.staff.name)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    m.staff.name,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    payBasis(m.staff) + if (m.staff.usesApp) "" else " · " + t("no app access"),
                    fontSize = 12.sp,
                    color = if (m.staff.salary <= 0) Amber else TextMuted,
                )
            }
            if (m.staff.salary > 0 || m.paid > 0) DueFigure(m)
            Icon(Icons.Default.ChevronRight, null, tint = IconMuted)
        }
        Spacer(Modifier.height(10.dp))
        PresencePicker(now, canMark, onMark)
    }
}

/** What is still to pay (red), paid ahead (green), or settled. */
@Composable
internal fun DueFigure(m: Payroll.Month) {
    Column(horizontalAlignment = Alignment.End) {
        AmountText(
            money(kotlin.math.abs(m.due)),
            fontSize = 16.sp,
            color = if (m.due > 0) {
                OutRed
            } else if (m.due < 0) {
                InGreen
            } else {
                Ink
            },
        )
        Text(
            when {
                m.due > 0 -> t("to pay")
                m.due < 0 -> t("paid ahead")
                else -> t("settled")
            },
            fontSize = 12.sp,
            color = TextMuted,
        )
    }
}

/** Present / Half day / Absent / Paid leave side by side; the chosen one filled in its colour. */
@Composable
internal fun PresencePicker(now: Presence?, enabled: Boolean, onPick: (Presence?) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PRESENCE_LABELS.forEach { (p, label) ->
            val on = now == p
            val shape = RoundedCornerShape(10.dp)
            Box(
                Modifier.weight(1f).heightIn(min = 40.dp).clip(shape)
                    .background(if (on) presenceColor(p) else Surface2)
                    .border(1.dp, if (on) presenceColor(p) else Hairline, shape)
                    .clickable(enabled = enabled) { onPick(if (on) null else p) }
                    .semantics {
                        role = Role.RadioButton
                        selected = on
                    }
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    t(label),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (on) Surface2 else presenceColor(p),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
