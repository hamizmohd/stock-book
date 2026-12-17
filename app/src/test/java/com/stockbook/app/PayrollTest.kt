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
import com.stockbook.app.ui.StaffPayScreen
import com.stockbook.app.ui.StaffViewModel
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
        assertEquals(SaveResult.Ok, vm.pay(ravi, 10_000.0, CASH_ACCOUNT, 202610))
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
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("Absent"))
        rule.onAllNodesWithText("Absent").onFirst().performClick()
        rule.waitForIdle()
        assertEquals(1, testShop.staffRepo.attendance.count { it.presence == Presence.ABSENT })
        rule.onAllNodesWithText("to pay").onFirst().assertExists()
    }

    private fun vm() =
        AttendanceViewModel(testShop.queries, testShop.staffRepo, testShop.entriesRepo) { testShop.session.policy }

    /** ECC review #4: a raise used to be applied to every past month, so months already paid in full looked short. */
    @Test fun aRaiseCountsFromThisMonthAndEarlierMonthsKeepTheirPay() {
        val now = Payroll.dayOf(System.currentTimeMillis()) / 100
        val last = if (now % 100 == 1) now - 89 else now - 1
        val vm = vm()
        rule.runOnUiThread { assertEquals(SaveResult.Ok, vm.pay(ravi, 30_000.0, CASH_ACCOUNT, last)) }
        fun saved() = testShop.staffRepo.all.single { it.id == ravi.id }
        rule.runOnUiThread { testShop.staffRepo.save(saved().copy(salary = 36_000.0)) }
        assertEquals(listOf(PayRate(last, 30_000.0)), saved().earlierPay)
        val before = vm.month(saved(), last / 100, last % 100)
        assertEquals(30_000.0, before.salary, 0.0)
        assertEquals("last month was paid in full", 0.0, before.due, 0.0)
        val month = vm.month(saved(), now / 100, now % 100)
        assertEquals(36_000.0, month.salary, 0.0)
        assertEquals("nothing carried from last month", 0.0, month.carried, 0.0)

        // Changed again the same month: the earlier months keep the rate kept the first time.
        rule.runOnUiThread { testShop.staffRepo.save(saved().copy(salary = 40_000.0, dailyWage = false)) }
        assertEquals(listOf(PayRate(last, 30_000.0)), saved().earlierPay)
        assertEquals(saved(), Staff.from(saved().toJson()))
        // Saving the same pay (a new name) keeps the history as it is.
        rule.runOnUiThread { testShop.staffRepo.save(saved().copy(name = "Ravi K", earlierPay = emptyList())) }
        assertEquals(listOf(PayRate(last, 30_000.0)), saved().earlierPay)
    }

    @Test fun eachMonthIsWorkedOutAtThePayAgreedForIt() {
        val raised = ravi.copy(
            salary = 600.0,
            dailyWage = true,
            payFrom = 20260901,
            earlierPay = listOf(PayRate(202609, 24_000.0), PayRate(202610, 27_000.0)),
        )
        assertEquals(PayRate(202609, 24_000.0), raised.payIn(202608))
        assertEquals(27_000.0, raised.payIn(202610).salary, 0.0)
        assertEquals(PayRate(Int.MAX_VALUE, 600.0, true), raised.payIn(202611))
        val sep = Payroll.month(raised, emptyList(), emptyList(), 2026, 9)
        assertEquals(24_000.0, sep.earned, 0.0)
        val nov = Payroll.month(raised, emptyList(), emptyList(), 2026, 11)
        assertTrue("a daily wage counts only days marked", nov.dailyWage)
        assertEquals("September and October at their own salaries", 51_000.0, nov.carried, 0.0)
    }

    /** Salary not paid in one month is still owed in the next; an advance is taken off the next months' pay. */
    @Test fun whatIsLeftIsCarriedIntoTheNextMonth() {
        val vm = vm()
        rule.runOnUiThread { assertEquals(SaveResult.Ok, vm.pay(ravi, 10_000.0, CASH_ACCOUNT, 202610)) }
        val nov = vm.month(ravi, 2026, 11)
        assertEquals("October's unpaid 20,000", 20_000.0, nov.carried, 0.0)
        assertEquals(50_000.0, nov.due, 0.0)

        // A daily-wage worker given an advance before working: paid ahead, and it comes off the next month.
        rule.runOnUiThread { assertEquals(SaveResult.Ok, vm.pay(asha, 2_000.0, CASH_ACCOUNT, 202610, advance = true)) }
        val oct = vm.month(asha, 2026, 10)
        assertEquals(Payroll.ADVANCE, oct.payments.single().category)
        assertEquals(2_000.0, oct.advances, 0.0)
        assertEquals(-2_000.0, oct.due, 0.0)
        (1..10).forEach { mark(asha, 20261100 + it, Presence.PRESENT) }
        val novAsha = vm.month(asha, 2026, 11)
        assertEquals(-2_000.0, novAsha.carried, 0.0)
        assertEquals("10 days at 500, less the advance", 3_000.0, novAsha.due, 0.0)
    }

    /** Someone who joined mid-month is paid from that day, and nothing is owed for the months before. */
    @Test fun payStartsTheDayTheyJoined() {
        val mohan = Staff(name = "Mohan", pin = "2222", role = Role.SALES, salary = 30_000.0, joinedOn = 20261116)
        assertEquals(mohan, Staff.from(mohan.toJson()))
        rule.runOnUiThread { testShop.staffRepo.save(mohan) }
        val oct = vm().month(mohan, 2026, 10)
        assertTrue(oct.beforeJoining)
        assertEquals(0.0, oct.earned, 0.0)
        mark(mohan, 20261110, Presence.ABSENT) // before joining: doesn't count
        val nov = vm().month(mohan, 2026, 11)
        assertEquals(15.0, nov.paidDays, 0.0)
        assertEquals(15_000.0, nov.earned, 0.0)
        assertEquals(0, nov.absent)
        assertEquals("November's half month is owed in December", 15_000.0, vm().month(mohan, 2026, 12).carried, 0.0)
    }

    /** A worker without the app: marked and paid like anyone, but never a way into the app. */
    @Test fun aWorkerWithoutTheAppIsPaidButNeverLogsIn() {
        rule.runOnUiThread {
            testShop.staffRepo.delete(ravi.id)
            testShop.staffRepo.delete(asha.id)
        }
        val helper = Staff(name = "Raju", pin = "", role = Role.VIEWER, salary = 400.0, dailyWage = true)
        rule.runOnUiThread { assertEquals(SaveResult.Ok, vm().saveStaff(helper)) }
        assertFalse(helper.usesApp)
        assertEquals(listOf("Raju"), vm().list.map { it.name })
        val staffScreen = StaffViewModel(testShop.queries, testShop.staffRepo, testShop.settingsRepo)
        assertTrue("not in Staff & roles", staffScreen.list.isEmpty())
        assertFalse("no app lock for a worker", testShop.lockEnabled)
        mark(helper, 20261102, Presence.PRESENT)
        assertEquals(400.0, vm().month(helper, 2026, 11).earned, 0.0)
        rule.runOnUiThread { assertEquals(SaveResult.Ok, vm().removeWorker(helper)) }
        assertTrue(vm().list.isEmpty())
        assertTrue("staff who use the app are removed in Staff & roles", vm().removeWorker(ravi) is SaveResult.Denied)
    }

    /**
     * A worker of nearly two years added today with their real joining day: nothing is owed for the months before
     * the app kept their pay, only from this month on.
     */
    @Test fun aLongTimeWorkerAddedTodayIsNotShownYearsOfSalaryOwed() {
        val today = Payroll.dayOf(System.currentTimeMillis())
        val (y, m) = today / 10_000 to today / 100 % 100
        val ramesh = Staff(name = "Ramesh", pin = "", role = Role.VIEWER, salary = 10_000.0, joinedOn = 20250115)
        rule.runOnUiThread { assertEquals(SaveResult.Ok, vm().saveStaff(ramesh)) }
        val saved = testShop.staffRepo.all.single { it.id == ramesh.id }
        assertEquals("pay is kept from the day the salary was saved", today, saved.payFrom)
        assertEquals(saved, Staff.from(saved.toJson()))
        assertEquals(0.0, vm().month(saved, y, m).carried, 0.0)
        val (ny, nm) = if (m == 12) y + 1 to 1 else y to m + 1
        assertEquals("this month's salary is owed next month", 10_000.0, vm().month(saved, ny, nm).carried, 0.0)

        // Editing them keeps the day; so does the owner fixing the joining day.
        rule.runOnUiThread { vm().saveStaff(saved.copy(payFrom = 0, joinedOn = 20250101, salary = 12_000.0)) }
        assertEquals(today, testShop.staffRepo.all.single { it.id == ramesh.id }.payFrom)
    }

    /** Someone who used the app without a salary: their pay is kept from the day a salary is first set. */
    @Test fun payIsKeptFromWhenASalaryIsFirstSet() {
        val today = Payroll.dayOf(System.currentTimeMillis())
        val clerk = Staff(name = "Clerk", pin = "3333", role = Role.SALES)
        rule.runOnUiThread { testShop.staffRepo.save(clerk) }
        assertEquals("no salary, nothing kept yet", 0, testShop.staffRepo.all.single { it.id == clerk.id }.payFrom)
        rule.runOnUiThread { testShop.staffRepo.save(clerk.copy(salary = 20_000.0)) }
        assertEquals(today, testShop.staffRepo.all.single { it.id == clerk.id }.payFrom)
    }

    /** Staff saved before the day was kept: no month before salaries could be kept in the app is owed. */
    @Test fun olderStaffAreOwedNothingFromBeforeSalariesWereKept() {
        val old = Staff(name = "Old", pin = "", role = Role.VIEWER, salary = 10_000.0, joinedOn = 20250115)
        assertEquals(20261101, Payroll.keptFrom(old))
        assertEquals("November only, not 22 months", 10_000.0, vm().month(old, 2026, 12).carried, 0.0)
        assertEquals("a later joining day still wins", 20261120, Payroll.keptFrom(old.copy(joinedOn = 20261120)))
        // A month the owner marked or paid before that still counts.
        mark(old, 20261015, Presence.ABSENT)
        assertEquals(10_000.0 * 30 / 31 + 10_000.0, vm().month(old, 2026, 12).carried, 0.01)
    }

    @Test fun nothingIsCarriedFromBeforeTheFirstMarkOrPayment() {
        mark(ravi, 20261115, Presence.ABSENT)
        assertEquals(0.0, vm().month(ravi, 2026, 11).carried, 0.0)
        assertEquals("November's pay is owed in December", 29_000.0, vm().month(ravi, 2026, 12).carried, 0.0)
    }

    @Test fun markTheRestPresentKeepsMarksAlreadyMade() {
        mark(ravi, 20261120, Presence.ABSENT)
        val n = rule.runOnUiThread<Int> { vm().markAllPresent(20261120) }
        assertEquals(1, n)
        assertEquals(Presence.ABSENT, vm().presence(ravi.id, 20261120))
        assertEquals(Presence.PRESENT, vm().presence(asha.id, 20261120))
    }

    @Test fun theStaffPageWorksOutThePayAndSetsASalary() {
        val noPay = Staff(name = "Mohan", pin = "2222", role = Role.SALES)
        rule.runOnUiThread { testShop.staffRepo.save(noPay) }
        rule.setContent {
            AppTheme {
                val nav = rememberNavController()
                NavHost(nav, "x") { composable("x") { StaffPayScreen(nav, noPay.id, 202611) } }
            }
        }
        rule.waitForIdle()
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("Set salary"))
        rule.onNodeWithText("No salary set").assertExists()
        rule.onNodeWithText("Set salary").performClick()
        rule.onNode(hasSetTextAction()).performTextInput("15000")
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        assertEquals(15_000.0, testShop.staff.first { it.id == noPay.id }.salary, 0.0)
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("Balance to pay"))
        rule.onNodeWithText("Balance to pay").assertExists()
        rule.onNodeWithText("Earned this month").assertExists()
    }
}
