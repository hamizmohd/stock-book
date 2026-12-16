@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.AccountType
import com.stockbook.app.data.CASH_ACCOUNT
import com.stockbook.app.data.Entry
import com.stockbook.app.data.Payroll
import com.stockbook.app.data.Presence
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.Staff
import com.stockbook.app.util.*
import java.util.Calendar
import java.util.Locale

/**
 * One staff member's month: a calendar to mark each day, their salary worked out (days paid, earned, carried from
 * earlier months, paid, still to pay), their payments, and Pay salary / Give advance / Payslip.
 */
@Composable
fun StaffPayScreen(nav: NavController, staffId: String, yearMonth: Int) {
    val ctx = LocalContext.current
    val app = ctx.container
    val vm = viewModel { AttendanceViewModel(app.shop, app.staff, app.entries, app.policy) }
    val now = Calendar.getInstance()
    var ym by rememberSaveable {
        mutableIntStateOf(yearMonth.takeIf { it > 0 } ?: (now.get(Calendar.YEAR) * 100 + now.get(Calendar.MONTH) + 1))
    }
    val s = vm.staffById(staffId) ?: return
    val year = ym / 100
    val month = ym % 100
    val m = vm.month(s, year, month)
    var paying by remember { mutableStateOf<Boolean?>(null) } // true: an advance
    var settingSalary by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            StaffTopBar(s, vm.canEditStaff, { nav.back() }, { settingSalary = true }) { removing = true }
        },
        containerColor = Surface2,
        bottomBar = {
            if (vm.canMark) PayButtons(m, { paying = false }, { paying = true })
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(bottom = Space.Xxl)) {
            item { MonthBar(year, month) { y, mo -> ym = y * 100 + mo } }
            item {
                MonthCalendar(year, month, vm.dayMarks(s, year, month), vm.canMark) { d, p ->
                    vm.mark(s.id, Payroll.dayKey(year, month, d), p)
                }
            }
            item { MarkCounts(m) }
            item {
                if (s.salary > 0) {
                    SalaryWorkedOut(m, vm.canEditStaff) { settingSalary = true }
                } else {
                    NoSalaryCard(vm.canEditStaff) { settingSalary = true }
                }
            }
            item {
                SectionTitle(t("Payments this month"), Modifier.padding(top = Space.S)) {
                    TextButton(onClick = {
                        shareFile(ctx, "application/pdf", t("Share payslip")) {
                            payslipPdf(app.shop, ctx, m, monthEnglish(year, month))
                        }
                    }) {
                        Icon(Icons.Default.PictureAsPdf, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(Space.Xs))
                        Text(t("Payslip"))
                    }
                }
            }
            if (m.payments.isEmpty()) {
                item {
                    Text(
                        t("Nothing paid this month yet"),
                        color = TextMuted,
                        style = SbType.BodySmall,
                        modifier = Modifier.padding(horizontal = Space.L, vertical = Space.S),
                    )
                }
            }
            items(m.payments, key = { it.id }) { e -> PaymentRow(e) { nav.navigate(Routes.entryView(e.id)) } }
        }
    }
    StaffPayDialogs(vm, s, ym, paying, removing, settingSalary, nav) { what ->
        when (what) {
            "pay" -> paying = null
            "remove" -> removing = false
            else -> settingSalary = false
        }
    }
}

/** The staff member's name and role (or that they are a worker without the app), and a worker's menu. */
@Composable
private fun StaffTopBar(s: Staff, canEdit: Boolean, onBack: () -> Unit, onEdit: () -> Unit, onRemove: () -> Unit) {
    BackBar(s.name, onBack, subtitle = if (s.usesApp) s.role.label else t("Worker · no app access")) {
        if (!s.usesApp && canEdit) {
            MenuButton { close ->
                DropdownMenuItem(
                    text = { Text(t("Change name or pay")) },
                    leadingIcon = { Icon(Icons.Default.Edit, null) },
                    onClick = {
                        close()
                        onEdit()
                    },
                )
                DropdownMenuItem(
                    text = { Text(t("Remove worker"), color = OutRed) },
                    leadingIcon = { Icon(Icons.Default.Delete, null, tint = OutRed) },
                    onClick = {
                        close()
                        onRemove()
                    },
                )
            }
        }
    }
}

/** Paying (salary or an advance), removing a worker and setting the pay; [onClose] says which one closed. */
@Composable
private fun StaffPayDialogs(
    vm: AttendanceViewModel,
    s: Staff,
    ym: Int,
    paying: Boolean?,
    removing: Boolean,
    settingSalary: Boolean,
    nav: NavController,
    onClose: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val m = vm.month(s, ym / 100, ym % 100)
    paying?.let { advance ->
        PayDialog(m, advance, onDismiss = { onClose("pay") }) { amount, accountId ->
            onClose("pay")
            val r = vm.pay(s, amount, accountId, ym, advance)
            val done = t(if (advance) "Advance given" else "Salary paid")
            toast(ctx, if (r is SaveResult.Ok) done else (r as SaveResult.Denied).reason)
        }
    }
    if (removing) {
        ConfirmDialog(
            t("Remove {0}?", s.name),
            t("Their attendance and payments stay in the books; they leave the attendance list."),
            t("Remove"),
            onDismiss = { onClose("remove") },
        ) {
            onClose("remove")
            if (vm.removeWorker(s) is SaveResult.Ok) nav.back()
        }
    }
    if (settingSalary) {
        SalaryDialog(s, onDismiss = { onClose("salary") }) { changed ->
            onClose("salary")
            val r = vm.saveStaff(changed)
            if (r is SaveResult.Denied) toast(ctx, r.reason)
        }
    }
}

/** Pay salary (the balance) and Give advance, at the bottom of the screen. */
@Composable
private fun PayButtons(m: Payroll.Month, onPay: () -> Unit, onAdvance: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Surface2).navigationBarsPadding().padding(Space.M),
        horizontalArrangement = Arrangement.spacedBy(Space.S),
    ) {
        OutlinedButton(onClick = onAdvance, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) {
            Text(t("Give advance"))
        }
        Button(onClick = onPay, modifier = Modifier.weight(1f).heightIn(min = 52.dp), enabled = m.staff.salary > 0) {
            Text(if (m.due > 0) t("Pay {0}", money(m.due)) else t("Pay salary"))
        }
    }
}

/**
 * The month as a calendar: each day in its mark's colour (no colour: not marked), today outlined. Tap a day up to
 * today to mark it; the days to come can't be marked yet.
 */
@Composable
private fun MonthCalendar(
    year: Int,
    month: Int,
    marks: Map<Int, Presence>,
    canMark: Boolean,
    onMark: (Int, Presence?) -> Unit,
) {
    val first = Calendar.getInstance().apply {
        clear()
        set(year, month - 1, 1)
    }
    val lead = (first.get(Calendar.DAY_OF_WEEK) - first.firstDayOfWeek + 7) % 7
    val days = Payroll.daysIn(year, month)
    val today = Payroll.dayOf(System.currentTimeMillis())
    val names = java.text.DateFormatSymbols(Locale(Display.settings().language)).shortWeekdays
    InfoCard(Modifier.fillMaxWidth().padding(horizontal = Space.M, vertical = Space.Xs)) {
        Row(Modifier.fillMaxWidth()) {
            for (i in 0 until 7) {
                Text(
                    names[(first.firstDayOfWeek - 1 + i) % 7 + 1],
                    Modifier.weight(1f),
                    style = SbType.Caption,
                    color = TextMuted,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.height(Space.Xs))
        for (week in 0 until (lead + days + 6) / 7) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.Xs)) {
                for (col in 0 until 7) {
                    val d = week * 7 + col - lead + 1
                    Box(Modifier.weight(1f).aspectRatio(1f).padding(vertical = 2.dp)) {
                        if (d in 1..days) {
                            val key = Payroll.dayKey(year, month, d)
                            DayCell(d, marks[d], key == today, canMark && key <= today) { onMark(d, it) }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(Space.S))
        Legend()
    }
}

/** One day: its number on its mark's colour; a tap opens the four marks and Clear. */
@Composable
private fun DayCell(d: Int, mark: Presence?, today: Boolean, canMark: Boolean, onMark: (Presence?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val shape = Corners.Small
    val label = mark?.let { m -> t(PRESENCE_LABELS.first { it.first == m }.second) } ?: t("Not marked")
    Box(
        Modifier.fillMaxSize().clip(shape)
            .background(mark?.let { presenceSoft(it) } ?: if (canMark) CardGray else Color.Transparent)
            .border(if (today) 2.dp else 0.dp, if (today) Brand else Color.Transparent, shape)
            .clickable(enabled = canMark) { open = true }
            .semantics { contentDescription = "$d · $label" },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "$d",
            style = SbType.Body,
            fontWeight = if (mark != null || today) FontWeight.Bold else FontWeight.Normal,
            color = mark?.let { presenceColor(it) } ?: if (canMark) Ink else TextMuted,
        )
        DayMenu(open, mark, { open = false }, onMark)
    }
}

/** The four marks for a day (the current one ticked) and Clear. */
@Composable
private fun DayMenu(open: Boolean, mark: Presence?, onClose: () -> Unit, onMark: (Presence?) -> Unit) {
    DropdownMenu(open, onClose) {
        PRESENCE_LABELS.forEach { (p, name) ->
            DropdownMenuItem(
                text = { Text(t(name)) },
                leadingIcon = { Box(Modifier.size(14.dp).background(presenceColor(p), CircleShape)) },
                trailingIcon = { if (mark == p) Icon(Icons.Default.Check, null) },
                onClick = {
                    onClose()
                    onMark(p)
                },
            )
        }
        if (mark != null) {
            DropdownMenuItem(text = {
                Text(t("Clear"))
            }, leadingIcon = { Icon(Icons.Default.Close, null) }, onClick = {
                onClose()
                onMark(null)
            })
        }
    }
}

@Composable
private fun Legend() {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.M)) {
        PRESENCE_LABELS.forEach { (p, name) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(presenceColor(p), CircleShape))
                Spacer(Modifier.width(Space.Xs))
                Text(t(name), style = SbType.Caption, color = TextMuted)
            }
        }
    }
}

/** The month's marks as four figures. */
@Composable
private fun MarkCounts(m: Payroll.Month) {
    Row(
        Modifier.padding(horizontal = Space.M, vertical = Space.Xs),
        horizontalArrangement = Arrangement.spacedBy(Space.Xs),
    ) {
        listOf(m.present, m.half, m.absent, m.leave).zip(PRESENCE_LABELS).forEach { (n, pl) ->
            Column(
                Modifier.weight(1f).clip(Corners.Small).background(presenceSoft(pl.first))
                    .padding(vertical = Space.S),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("$n", fontWeight = FontWeight.Bold, style = SbType.Title, color = presenceColor(pl.first))
                Text(t(pl.second), style = SbType.Caption, color = presenceColor(pl.first), maxLines = 1)
            }
        }
    }
}

/** How the month's pay is worked out, line by line, ending in what is still to pay. */
@Composable
private fun SalaryWorkedOut(m: Payroll.Month, canEdit: Boolean, onEdit: () -> Unit) {
    InfoCard(Modifier.fillMaxWidth().padding(horizontal = Space.M, vertical = Space.Xs)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(t("Salary"), fontWeight = FontWeight.Bold, style = SbType.Body, modifier = Modifier.weight(1f))
            if (canEdit) TextButton(onClick = onEdit) { Text(t("Change")) }
        }
        PayLine(if (m.staff.dailyWage) t("Daily wage") else t("Monthly salary"), money(m.staff.salary))
        if (m.staff.joinedOn > 0 && m.firstDay > 1) PayLine(t("Joined on"), dayMillis(m.staff.joinedOn).dateStr())
        PayLine(
            t("Days paid"),
            if (m.staff.dailyWage) m.paidDays.q() else t("{0} of {1}", m.paidDays.q(), m.days),
        )
        PayLine(t("Earned this month"), money(m.earned))
        if (m.carried > 0) PayLine(t("Still owed from earlier months"), "+ " + money(m.carried))
        if (m.carried < 0) PayLine(t("Advance from earlier months"), "− " + money(-m.carried))
        if (m.paid > 0) PayLine(t("Paid this month"), "− " + money(m.paid))
        HorizontalDivider(Modifier.padding(vertical = Space.S), color = Hairline)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (m.due >= 0) t("Balance to pay") else t("Paid ahead"),
                fontWeight = FontWeight.Bold,
                style = SbType.Body,
                modifier = Modifier.weight(1f),
            )
            AmountText(money(kotlin.math.abs(m.due)), style = SbType.H2, color = if (m.due > 0) OutRed else InGreen)
        }
        if (!m.staff.dailyWage) {
            Text(
                t("A monthly salary pays every day except absences; half days count half."),
                style = SbType.Caption,
                color = TextMuted,
                modifier = Modifier.padding(top = Space.Xs),
            )
        } else {
            Text(
                t("A daily wage pays the days marked present or on paid leave; half days count half."),
                style = SbType.Caption,
                color = TextMuted,
                modifier = Modifier.padding(top = Space.Xs),
            )
        }
    }
}

@Composable
private fun PayLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = Space.Xs)) {
        Text(label, style = SbType.BodySmall, color = TextMuted, modifier = Modifier.weight(1f))
        Text(value, style = SbType.BodySmall, color = Ink, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun NoSalaryCard(canEdit: Boolean, onSet: () -> Unit) {
    InfoCard(Modifier.fillMaxWidth().padding(horizontal = Space.M, vertical = Space.Xs)) {
        Text(t("No salary set"), fontWeight = FontWeight.Bold, style = SbType.Body)
        Text(
            t("Set a monthly salary or a daily wage, and the app works out their pay from the attendance."),
            style = SbType.BodySmall,
            color = TextMuted,
        )
        if (canEdit) {
            Button(onClick = onSet, modifier = Modifier.padding(top = Space.S).heightIn(min = 48.dp)) {
                Text(t("Set salary"))
            }
        } else {
            Text(t("Only the owner can set a salary."), style = SbType.Caption, color = Amber)
        }
    }
}

/** A payment to the staff member: its kind, date and account, and amount. Tap to open it. */
@Composable
private fun PaymentRow(e: Entry, onOpen: () -> Unit) {
    val shop = LocalContext.current.container.shop
    val advance = e.category == Payroll.ADVANCE
    Row(Modifier.listCard(onOpen), verticalAlignment = Alignment.CenterVertically) {
        IconChip(if (advance) Icons.Default.Savings else Icons.Default.Payments, if (advance) Amber else Brand)
        Spacer(Modifier.width(Space.M))
        Column(Modifier.weight(1f)) {
            Text(t(if (advance) "Advance" else "Salary"), fontWeight = FontWeight.SemiBold)
            Text(
                e.date.dateStr() + " · " + t(
                    shop.accounts.firstOrNull {
                        it.id == e.accountId
                    }?.name ?: "Cash in Hand",
                ),
                style = SbType.Caption,
                color = TextMuted,
            )
        }
        AmountText(money(e.paid.rupees()), style = SbType.Body)
    }
}

/** How much to pay (or give as an advance) and from which account. */
@Composable
private fun PayDialog(m: Payroll.Month, advance: Boolean, onDismiss: () -> Unit, onPay: (Double, String) -> Unit) {
    val shop = LocalContext.current.container.shop
    var amount by remember { mutableStateOf(if (!advance && m.due > 0) m.due.field() else "") }
    val accounts = shop.accounts.filter { it.type == AccountType.CASH || it.type == AccountType.BANK }
    var account by remember { mutableStateOf(CASH_ACCOUNT) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (advance) t("Give {0} an advance", m.staff.name) else t("Pay {0}", m.staff.name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
                Field(amount, { amount = it }, t("Amount"), number = true, prefix = shop.settings.currency)
                Text(t("Paid from"), style = SbType.BodySmall, color = TextMuted)
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(Space.Xs),
                ) {
                    accounts.forEach { a ->
                        FilterChip(account == a.id, { account = a.id }, label = { Text(t(a.name)) })
                    }
                }
                Text(
                    if (advance) {
                        t("Taken off their pay: the balance to pay goes down by this much.")
                    } else {
                        t("Saved as a Salary expense paid to them.")
                    },
                    style = SbType.Caption,
                    color = TextMuted,
                )
            }
        },
        confirmButton = {
            TextButton(enabled = num(amount) > 0, onClick = { onPay(num(amount), account) }) {
                Text(if (advance) t("Give") else t("Pay"))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}

/**
 * A staff member's pay: a monthly salary or a daily wage, how much, and the day they joined. For a worker without app
 * access (or a new one, [s] with no name yet) also their name. [onSave] gets the staff member as changed.
 */
@Composable
internal fun SalaryDialog(s: Staff, onDismiss: () -> Unit, onSave: (Staff) -> Unit) {
    val isNew = s.name.isBlank()
    var name by remember { mutableStateOf(s.name) }
    var amount by remember { mutableStateOf(if (s.salary > 0) s.salary.field() else "") }
    var daily by remember { mutableStateOf(s.dailyWage) }
    var joined by remember { mutableIntStateOf(s.joinedOn) }
    var pickJoin by remember { mutableStateOf(false) }
    val currency = LocalContext.current.container.shop.settings.currency
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) t("Add worker") else t("Salary of {0}", s.name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
                if (!s.usesApp) Field(name, { name = it.take(40) }, t("Name"))
                if (isNew) {
                    Text(
                        t("For attendance and salary only: no PIN, they don't use the app."),
                        style = SbType.Caption,
                        color = TextMuted,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
                    FilterChip(!daily, { daily = false }, label = { Text(t("Monthly salary")) })
                    FilterChip(daily, { daily = true }, label = { Text(t("Daily wage")) })
                }
                Field(
                    amount,
                    { amount = it },
                    if (daily) t("Pay for a day") else t("Pay for a month"),
                    number = true,
                    prefix = currency,
                )
                OutlinedButton(onClick = { pickJoin = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Event, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(Space.S))
                    Text(if (joined > 0) t("Joined on {0}", dayMillis(joined).dateStr()) else t("Joined on: not set"))
                }
                Text(t("No pay is worked out before the day they joined."), style = SbType.Caption, color = TextMuted)
            }
        },
        confirmButton = {
            TextButton(enabled = num(amount) > 0 && name.isNotBlank(), onClick = {
                onSave(s.copy(name = name.trim(), salary = num(amount), dailyWage = daily, joinedOn = joined))
            }) { Text(t("Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
    if (pickJoin) {
        DatePick(if (joined > 0) dayMillis(joined) else System.currentTimeMillis(), onDismiss = { pickJoin = false }) {
            joined = Payroll.dayOf(it)
        }
    }
}

/** yyyyMMdd [day] as a time at noon that day. */
private fun dayMillis(day: Int): Long = Calendar.getInstance().apply {
    clear()
    set(day / 10_000, day / 100 % 100 - 1, day % 100, 12, 0)
}.timeInMillis
