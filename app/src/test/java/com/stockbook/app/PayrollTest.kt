package com.stockbook.app

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.stockbook.app.data.*
import com.stockbook.app.data.sync.StaffLinkRules
import com.stockbook.app.ui.AppTheme
import com.stockbook.app.ui.AttendanceScreen
import com.stockbook.app.ui.AttendanceViewModel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.file.Files

/**
 * Staff attendance and salary (docs/COMPETITORS.md, backlog 6): attendance per day, a month's pay from it, paying
 * as an expense paid to the staff member, kept with the shop's data and never sent to staff phones.
 */
@RunWith(RobolectricTestRunner::class)
class PayrollTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var ravi: Staff
    private lateinit var asha: Staff

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.session.lock()
            testShop.reopen(Files.createTempDirectory("payroll").toFile())
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(language = "en", pin = "") }
            testShop.session.user = null
            testShop.session.unlocked = true
            ravi = Staff(name = "Ravi", pin = "5790", role = Role.SALES, salary = 30_000.0)
            asha = Staff(name = "Asha", pin = "1111", role = Role.SALES, salary = 500.0, dailyWage = true)
            testShop.staffRepo.save(ravi)
            testShop.staffRepo.save(asha)
        }
    }

    private fun mark(s: Staff, day: Int, p: Presence?) =
        rule.runOnUiThread { assertEquals(SaveResult.Ok, testShop.staffRepo.mark(s.id, day, p)) }

    @Test fun keptInTheFilesOnlyWhenSet() {
        assertEquals(ravi, Staff.from(ravi.toJson()))
        assertFalse(Staff(name = "X").toJson().has("salary"))
        val a = Attendance(ravi.id, 20261105, Presence.HALF)
        assertEquals(a, Attendance.from(a.toJson()))
        assertEquals("ravi-day", "${ravi.id}-20261105", a.id)
        assertEquals("x", Entry.from(Entry(paidTo = "x").toJson()).paidTo)
        assertFalse(Entry().toJson().has("paidTo"))
    }

    @Test fun aMonthlySalaryLosesOnlyAbsences() {
        mark(ravi, 20261103, Presence.ABSENT)
        mark(ravi, 20261104, Presence.ABSENT)
        mark(ravi, 20261105, Presence.HALF)
        mark(ravi, 20261106, Presence.PRESENT)
        mark(ravi, 20261201, Presence.ABSENT) // another month
        val m = Payroll.month(ravi, testShop.staffRepo.attendance, testShop.entries, 2026, 11)
        assertEquals(30, m.days)
        assertEquals(27.5, m.paidDays, 0.0)
        assertEquals(27_500.0, m.earned, 0.0)
        assertEquals(listOf(1, 1, 2), listOf(m.present, m.half, m.absent))
    }

    @Test fun aDailyWagePaysTheDaysWorked() {
        (1..20).forEach { mark(asha, 20261100 + it, Presence.PRESENT) }
        mark(asha, 20261121, Presence.HALF)
        mark(asha, 20261122, Presence.HALF)
        mark(asha, 20261123, Presence.LEAVE)
        mark(asha, 20261124, Presence.ABSENT)
        val m = Payroll.month(asha, testShop.staffRepo.attendance, testShop.entries, 2026, 11)
        assertEquals(22.0, m.paidDays, 0.0)
        assertEquals(11_000.0, m.earned, 0.0)
    }

    @Test fun markingAgainReplacesTheDayAndClearingRemovesIt() {
        mark(ravi, 20261110, Presence.ABSENT)
        mark(ravi, 20261110, Presence.PRESENT)
        assertEquals(listOf(Presence.PRESENT), testShop.staffRepo.attendance.map { it.presence })
        mark(ravi, 20261110, null)
        assertTrue(testShop.staffRepo.attendance.isEmpty())
        rule.runOnUiThread {
            testShop.session.user = ravi
            assertTrue(testShop.staffRepo.mark(ravi.id, 20261111, Presence.PRESENT) is SaveResult.Denied)
        }
    }

    @Test fun payingIsAnExpensePaidToThemAndCountsInTheMonth() {
        val vm =
            AttendanceViewModel(testShop.queries, testShop.staffRepo, testShop.entriesRepo) { testShop.session.policy }
        // Paying for a month that is over: dated its last day, so it counts there.
        assertEquals(SaveResult.Ok, vm.pay(ravi, 10_000.0, CASH_ACCOUNT, 2026, 10, "Oct 2026"))
        val paid = testShop.entries.single { it.type == EntryType.EXPENSE }
        assertEquals(ravi.id, paid.paidTo)
        assertEquals("Salary", paid.category)
        assertEquals(Payroll.monthRange(2026, 10).last, paid.date)
        val m = vm.month(ravi, 2026, 10)
        assertEquals(10_000.0, m.paid, 0.0)
        assertEquals(20_000.0, m.due, 0.0)
        assertEquals(0.0, vm.month(ravi, 2026, 11).paid, 0.0)
    }

    @Test fun attendanceIsKeptWithTheDataAndNeverSentToStaffPhones() {
        mark(ravi, 20261105, Presence.ABSENT)
        val dir = Files.createTempDirectory("payroll-reopen").toFile()
        rule.runOnUiThread { testShop.reopen(dir) }
        mark(ravi, 20261106, Presence.HALF)
        rule.runOnUiThread { testShop.reopen(dir) }
        assertEquals(1, testShop.staffRepo.attendance.size)

        val change = JSONObject().put("t", "attendance").put("at", 1L)
            .put("v", Attendance(ravi.id, 20261107, Presence.PRESENT).toJson())
        val set = JSONObject().put("now", 1L).put("puts", JSONArray().put(change)).put("dels", JSONArray())
        assertEquals(0, StaffLinkRules.outgoing(set, ravi).getJSONArray("puts").length())
        val checked = StaffLinkRules.incoming(set, ravi) { _, _ -> null }
        assertEquals(0, checked.accepted.getJSONArray("puts").length())
    }

    @Test fun theScreenMarksADay() {
        rule.setContent {
            AppTheme {
                val nav = rememberNavController()
                NavHost(nav, "x") { composable("x") { AttendanceScreen(nav) } }
            }
        }
        rule.waitForIdle()
        rule.onAllNodesWithText("Absent").onFirst().performClick()
        rule.waitForIdle()
        assertEquals(1, testShop.staffRepo.attendance.count { it.presence == Presence.ABSENT })
        rule.onAllNodesWithText("due", substring = true).onFirst().assertExists()
    }
}
