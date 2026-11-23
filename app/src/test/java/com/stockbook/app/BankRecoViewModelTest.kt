package com.stockbook.app

import com.stockbook.app.data.Account
import com.stockbook.app.data.AccountType
import com.stockbook.app.data.BankLine
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.Role
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Store
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.repo.AccountRepository
import com.stockbook.app.data.repo.BankRepository
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.ui.BankRecoViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** BankRecoViewModel with a plain ShopState: the statement against the books, without a phone. */
class BankRecoViewModelTest {
    private val day = 86_400_000L
    private val t0 = 1_700_000_000_000L
    private val shop = ShopState()
    private var rev = 0
    private var role = Role.OWNER
    private val w = shop.writer().apply {
        stores += Store(id = "s1", name = "Main")
        settings = settings.copy(currentStoreId = "s1")
        accounts += Account(id = "hdfc", name = "HDFC", type = AccountType.BANK)
        parties += Party(id = "p1", name = "Ravi Traders")
        // Two payments in the books: one is on the statement, the other isn't.
        entries +=
            Entry(
                id = "in1",
                type = EntryType.PAYMENT_IN,
                number = 1,
                date = t0,
                partyId = "p1",
                accountId = "hdfc",
                paid = Paise.of(500.0),
            )
        entries +=
            Entry(
                id = "in2",
                type = EntryType.PAYMENT_IN,
                number = 2,
                date = t0 + day,
                partyId = "p1",
                accountId = "hdfc",
                paid = Paise.of(70.0),
            )
        bankLines +=
            BankLine(
                id = "l1",
                accountId = "hdfc",
                date = t0,
                desc = "UPI RAVI TRADERS",
                ref = "R1",
                amount = Paise.of(500.0),
            )
        bankLines +=
            BankLine(
                id = "l2",
                accountId = "hdfc",
                date = t0 + 2 * day,
                desc = "ATM",
                ref = "R2",
                amount = Paise.of(-100.0),
                balance = Paise.of(400.0),
            )
    }
    private val policy = { AccessPolicy(role) }
    private val refuse: (
        Boolean,
        String,
    ) -> SaveResult.Denied? = { ok, _ -> if (ok) null else SaveResult.Denied("role") }
    private val queries = ShopQueries(shop, revision = { rev })
    private val bank = BankRepository(w, policy, refuse) { rev++ }
    private val accounts =
        AccountRepository(w, policy = policy, refuse = refuse, deny = { SaveResult.Denied(it) }, save = { rev++ })
    private val vm = BankRecoViewModel(queries, bank, accounts, policy, "hdfc")

    @Test fun autoMatchLinksTheObviousLineAndLeavesTheRest() {
        assertEquals(2, vm.state!!.toCheck.size)
        assertEquals(1, vm.autoMatch())
        rev++
        val s = vm.state!!
        assertEquals(listOf("l1"), s.matched.map { it.id })
        assertEquals(listOf("l2"), s.toCheck.map { it.id })
        assertEquals("the 70 payment is only in the books", listOf("in2"), s.booksOnly.map { it.id })
        assertEquals(400.0, s.bankBalance!!, 1e-9)
        assertEquals(570.0, s.bookBalance, 1e-9)
    }

    @Test fun theReconciliationReportEndsWithTheExpectedBankBalance() {
        vm.autoMatch()
        rev++
        val r = vm.report()!!
        assertEquals("Bank Reconciliation – HDFC", r.title)
        // 570 in the books, -100 only in the bank, +70 only in the books: the bank should show 400.
        assertEquals("400.00", r.footer!!.last())
    }

    @Test fun importingRemembersTheColumnsAndSkipsLinesAlreadyThere() {
        val again =
            BankLine(
                id = "new",
                accountId = "hdfc",
                date = t0,
                desc = "UPI RAVI TRADERS",
                ref = "R1",
                amount = Paise.of(500.0),
            )
        val (added, _) = vm.import("""{"date":0}""", listOf(again))
        assertEquals("the same line was imported before", 0, added)
        assertEquals("""{"date":0}""", shop.accounts.single { it.id == "hdfc" }.stmtMap)
    }

    @Test fun onlyAllowedEntryTypesAreOfferedAndClearingEmptiesTheStatement() {
        val line = shop.bankLines.first()
        assertTrue(vm.typesFor(line).isNotEmpty())
        role = Role.VIEWER
        assertTrue(vm.typesFor(line).isEmpty())
        role = Role.OWNER
        vm.clear()
        assertTrue(shop.bankLines.isEmpty())
        assertNull(BankRecoViewModel(queries, bank, accounts, policy, "gone").state)
    }
}
