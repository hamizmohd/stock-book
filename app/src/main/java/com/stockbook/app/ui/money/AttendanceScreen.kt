@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.container
import com.stockbook.app.data.AccountType
import com.stockbook.app.data.CASH_ACCOUNT
import com.stockbook.app.data.Payroll
import com.stockbook.app.data.Presence
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.Staff
import com.stockbook.app.util.*
import java.util.Calendar

/** How each kind of day is shown. */
private val PRESENCE_LABELS = listOf(
    Presence.PRESENT to "Present",
    Presence.HALF to "Half day",
    Presence.ABSENT to "Absent",
    Presence.LEAVE to "Paid leave",
)

/**
 * Attendance & salary: mark each staff member for a day, see their month (days paid, earned, paid, still due), pay
 * them (an expense "Salary" paid to them) and share a payslip.
 */
@Composable
fun AttendanceScreen(nav: NavController) {
    val ctx = LocalContext.current
    val app = ctx.container
    val vm = viewModel { AttendanceViewModel(app.shop, app.staff, app.entries, app.policy) }
    var dayMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val cal = Calendar.getInstance().apply { timeInMillis = dayMs }
    val year = cal.get(Calendar.YEAR)
    val month = cal.get(Calendar.MONTH) + 1
    val monthName = java.text.SimpleDateFormat("MMM yyyy", java.util.Locale.ENGLISH).format(cal.time)
    val day = Payroll.dayOf(dayMs)
    var paying by remember { mutableStateOf<Payroll.Month?>(null) }
    fun move(days: Int) {
        dayMs = Calendar.getInstance().apply {
            timeInMillis = dayMs
            add(Calendar.DAY_OF_YEAR, days)
        }.timeInMillis
    }
    Scaffold(topBar = { BackBar(t("Attendance & salary"), { nav.back() }) }) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { move(-1) }) { Icon(Icons.Default.ChevronLeft, t("Previous day")) }
                    Text(dayMs.dateStr(), Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    TextButton(onClick = { dayMs = System.currentTimeMillis() }) { Text(t("Today")) }
                    IconButton(onClick = { move(1) }) { Icon(Icons.Default.ChevronRight, t("Next day")) }
                }
                Text(
                    t("Monthly salary: mark only absences and half days. Daily wage: mark the days worked."),
                    fontSize = 12.sp,
                    color = TextMuted,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            if (vm.list.isEmpty()) {
                item { EmptyState(Icons.Default.Group, t("No staff added"), t("Add staff in Staff & Roles")) }
            }
            items(vm.list, key = { it.id }) { s ->
                StaffDayCard(s, vm, day, vm.month(s, year, month), monthName, onPay = { paying = it }) { m ->
                    openFile(ctx, "application/pdf") { payslipPdf(app.shop, ctx, m, monthName) }
                }
            }
        }
    }
    paying?.let { m ->
        PayDialog(m, onDismiss = { paying = null }) { amount, accountId ->
            paying = null
            val r = vm.pay(m.staff, amount, accountId, year, month, monthName)
            toast(ctx, if (r is SaveResult.Ok) t("Paid") else (r as SaveResult.Denied).reason)
        }
    }
}

@Composable
private fun StaffDayCard(
    s: Staff,
    vm: AttendanceViewModel,
    day: Int,
    m: Payroll.Month,
    monthName: String,
    onPay: (Payroll.Month) -> Unit,
    onPayslip: (Payroll.Month) -> Unit,
) {
    val now = vm.presence(s.id, day)
    InfoCard(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Text(s.name, fontWeight = FontWeight.Bold)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PRESENCE_LABELS.forEach { (p, label) ->
                FilterChip(
                    selected = now == p,
                    enabled = vm.canMark,
                    onClick = { vm.mark(s.id, day, if (now == p) null else p) },
                    label = { Text(t(label)) },
                )
            }
        }
        Text(
            monthName + ": " +
                t("present {0} · half {1} · absent {2} · leave {3}", m.present, m.half, m.absent, m.leave),
            fontSize = 12.sp,
            color = TextMuted,
        )
        if (s.salary <= 0) {
            Text(t("Set a salary in Edit Staff to see pay."), fontSize = 12.sp, color = Amber)
        } else {
            Text(
                t("Earned {0} · paid {1}", money(m.earned), money(m.paid)) + " · " +
                    if (m.due >= 0) t("due {0}", money(m.due)) else t("advance {0}", money(-m.due)),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (m.due > 0) OutRed else InGreen,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onPay(m) }, enabled = vm.canMark) { Text(t("Pay")) }
                OutlinedButton(onClick = { onPayslip(m) }) { Text(t("Payslip")) }
            }
        }
    }
}

/** How much to pay and from which account (cash or bank). */
@Composable
private fun PayDialog(m: Payroll.Month, onDismiss: () -> Unit, onPay: (Double, String) -> Unit) {
    val shop = LocalContext.current.container.shop
    var amount by remember { mutableStateOf(if (m.due > 0) m.due.field() else "") }
    val accounts = shop.accounts.filter { it.type == AccountType.CASH || it.type == AccountType.BANK }
    var account by remember { mutableStateOf(CASH_ACCOUNT) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Pay {0}", m.staff.name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(amount, { amount = it }, t("Amount"), number = true, prefix = shop.settings.currency)
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    accounts.forEach { a ->
                        FilterChip(account == a.id, { account = a.id }, label = { Text(t(a.name)) })
                    }
                }
                Text(t("Saved as a Salary expense paid to them."), fontSize = 12.sp, color = TextMuted)
            }
        },
        confirmButton = {
            TextButton(enabled = num(amount) > 0, onClick = { onPay(num(amount), account) }) { Text(t("Pay")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}
