package com.stockbook.app

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.stockbook.app.data.*
import com.stockbook.app.ui.AppTheme
import com.stockbook.app.ui.CashBankScreen
import com.stockbook.app.ui.CashBankViewModel
import com.stockbook.app.ui.DEPRECIATION
import com.stockbook.app.util.Books
import com.stockbook.app.util.Period
import com.stockbook.app.util.TallyExport
import com.stockbook.app.util.buildReport
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Loans and fixed assets (docs/COMPETITORS.md, backlog 13): a loan is money the shop owes, a fixed asset is
 * something it owns. They move by transfers and depreciation, show on the balance sheet and in the Tally export,
 * and never count as cash: bills can't be paid into them and the cash totals leave them out.
 */
@RunWith(RobolectricTestRunner::class)
class LoansAndAssetsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val loan = Account(id = "loan1", name = "SBI business loan", type = AccountType.LOAN)
    private val fridge = Account(id = "asset1", name = "Shop fridge", type = AccountType.ASSET)

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(language = "en", pin = "") }
            testShop.session.user = null
            testShop.session.unlocked = true
        }
    }

    private fun money(type: EntryType, from: String, amount: Double, to: String? = null, category: String = "") = Entry(
        type = type,
        storeId = testShop.storeId,
        accountId = from,
        toAccountId = to,
        paid = Paise.of(amount),
        category = category,
    ).also { assertTrue(testShop.saveEntry(it).ok) }

    /** Takes a ₹1,00,000 loan into the bank, repays ₹20,000 and pays ₹1,000 interest; buys a ₹30,000 fridge and
     * writes ₹3,000 off it. */
    private fun aYearOfLoanAndFridge() {
        testShop.saveAccount(loan)
        testShop.saveAccount(fridge)
        money(EntryType.CONTRA, loan.id, 100_000.0, to = BANK_ACCOUNT)
        money(EntryType.CONTRA, BANK_ACCOUNT, 20_000.0, to = loan.id)
        money(EntryType.EXPENSE, BANK_ACCOUNT, 1_000.0, category = "Loan interest")
        money(EntryType.CONTRA, BANK_ACCOUNT, 30_000.0, to = fridge.id)
        money(EntryType.EXPENSE, fridge.id, 3_000.0, category = DEPRECIATION)
    }

    @Test fun theKindIsKeptAndOnlyCashAndBankHoldMoney() {
        assertEquals(loan, Account.from(loan.toJson()))
        assertEquals(fridge, Account.from(fridge.toJson()))
        assertTrue(AccountType.CASH.isMoney && AccountType.BANK.isMoney)
        assertFalse(AccountType.LOAN.isMoney || AccountType.ASSET.isMoney)
    }

    @Test fun balancesFollowTheLoanAndTheAsset() {
        aYearOfLoanAndFridge()
        assertEquals("still owed", -80_000.0, testShop.accountBalance(testShop.account(loan.id)!!), 0.001)
        assertEquals("bought less written off", 27_000.0, testShop.accountBalance(testShop.account(fridge.id)!!), 0.001)
        assertEquals(49_000.0, testShop.accountBalance(testShop.account(BANK_ACCOUNT)!!), 0.001)
    }

    @Test fun theBooksShowTheLoanAndTheAsset() {
        aYearOfLoanAndFridge()
        val q = testShop.queries
        val tb = Books.trialBalance(q)
        assertEquals(0.0, tb.sumOf { it.amount }, 0.001)
        assertEquals(Books.LOANS, tb.single { it.ledger == loan.name }.group)
        assertEquals(Books.FIXED_ASSETS, tb.single { it.ledger == fridge.name }.group)

        val pnl = Books.profitAndLoss(q)
        assertEquals(3_000.0, pnl.expenses.single { it.first == DEPRECIATION }.second, 0.001)
        assertEquals(1_000.0, pnl.expenses.single { it.first == "Loan interest" }.second, 0.001)

        val sheet = Books.balanceSheet(q)
        assertEquals(80_000.0, sheet.liabilities.single { it.first == "Loan: ${loan.name}" }.second, 0.001)
        assertEquals(27_000.0, sheet.assets.single { it.first == fridge.name }.second, 0.001)
        assertEquals("the balance sheet still tallies", sheet.totalAssets, sheet.totalLiabilities, 0.001)

        val ledgers = TallyExport.ledgers(q, TallyExport.vouchers(q, q.entries))
        assertEquals("Loans (Liability)", ledgers.single { it.name == loan.name }.parent)
        assertEquals("Fixed Assets", ledgers.single { it.name == fridge.name }.parent)
    }

    @Test fun loansAndAssetsAreNotCash() {
        aYearOfLoanAndFridge()
        val vm = CashBankViewModel(testShop.queries, app().container.accounts)
        assertEquals(listOf(CASH_ACCOUNT, BANK_ACCOUNT), vm.accountsList.map { it.id })
        assertEquals(listOf(loan.id, fridge.id), vm.loansAndAssets.map { it.id })
        assertEquals("cash + bank only", 49_000.0, vm.total, 0.001)
        val moves = vm.moves.associate { it.first.category.ifBlank { it.first.toAccountId.orEmpty() } to it.second }
        assertEquals("loan money came in", 100_000.0, moves[BANK_ACCOUNT]!!, 0.001)
        assertEquals("the fridge was paid for", -30_000.0, moves[fridge.id]!!, 0.001)
        assertNull("depreciation moves no money", moves[DEPRECIATION])

        val book = buildReport(testShop.queries, "cashbook", Period.ALL.range(), "All")
        assertFalse(book.rows.any { it[3] == loan.name || it[3] == fridge.name })
    }

    @Test fun theScreenOffersRepayAndDepreciation() {
        aYearOfLoanAndFridge()
        rule.setContent {
            AppTheme {
                val nav = rememberNavController()
                NavHost(nav, "x") { composable("x") { CashBankScreen(nav) } }
            }
        }
        rule.waitForIdle()
        val list = rule.onNode(hasScrollToNodeAction())
        list.performScrollToNode(hasText("Loans & fixed assets"))
        list.performScrollToNode(hasText("Repay"))
        rule.onNodeWithText("Repay").assertExists()
        list.performScrollToNode(hasText("Depreciation"))
        rule.onNodeWithText("Depreciation").assertExists()
    }

    private fun app() = androidx.test.core.app.ApplicationProvider.getApplicationContext<StockBookApp>()
}
