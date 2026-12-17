package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.data.repo.BankRepository
import com.stockbook.app.data.rules.AccessPolicy
import org.junit.Assert.*
import org.junit.Test

/** BankRepository on its own: a plain ShopState and a fixed role. */
class BankRepositoryTest {
    private val shop = ShopState()
    private val state = shop.writer()
    private var role = Role.OWNER
    private var saves = 0
    private val repo = BankRepository(
        state,
        policy = { AccessPolicy(role) },
        refuse = { ok, _ -> if (ok) null else SaveResult.Denied("role") },
        save = { saves++ },
    )

    private fun line(id: String, ref: String, amount: Double) = BankLine(
        id = id,
        accountId = BANK_ACCOUNT,
        date = 1_000,
        desc = "UPI $ref",
        ref = ref,
        amount = Paise.of(amount),
    )

    @Test fun importingTheSameStatementTwiceAddsEachLineOnce() {
        assertEquals(2, repo.add(listOf(line("a", "R1", 500.0), line("b", "R2", -20.0))))
        assertEquals(0, repo.add(listOf(line("c", "R1", 500.0), line("d", "R2", -20.0))))
        assertEquals(listOf("a", "b"), repo.all.map { it.id })
    }

    /** ECC review #5: two equal lines on one statement (same day, amount and text) were imported as one. */
    @Test fun twoEqualLinesOnOneStatementAreBothKept() {
        val tea = listOf(line("a", "", -20.0), line("b", "", -20.0), line("c", "R2", 500.0))
        assertEquals(3, repo.add(tea))
        assertEquals("the same statement again adds nothing", 0, repo.add(tea.map { it.copy(id = it.id + "2") }))
        // A later statement that overlaps: the two teas again and one new line.
        val next = listOf(line("d", "", -20.0), line("e", "", -20.0), line("f", "R3", 75.0))
        assertEquals(1, repo.add(next))
        assertEquals(listOf("a", "b", "c", "f"), repo.all.map { it.id })
    }

    @Test fun matchingTicksALineOffAndADeletedBillUnticksIt() {
        repo.add(listOf(line("a", "R1", 500.0)))
        state.entries +=
            Entry(id = "bill", type = EntryType.PAYMENT_IN, paid = Paise.of(500.0), accountId = BANK_ACCOUNT)
        repo.match("a", "bill", auto = true)
        assertEquals("bill", repo.all.single().entryId)
        assertTrue(repo.all.single().auto)
        state.entries.clear()
        repo.unlinkOrphans()
        assertNull("back to 'to check'", repo.all.single().entryId)
        assertFalse(repo.all.single().auto)
    }

    @Test fun clearingRemovesOnlyThatAccountsStatement() {
        repo.add(listOf(line("a", "R1", 500.0), line("x", "X1", 1.0).copy(accountId = "other")))
        assertEquals(SaveResult.Ok, repo.clear(BANK_ACCOUNT))
        assertEquals(listOf("x"), repo.all.map { it.id })
    }

    @Test fun rolesThatCantSeeMoneyAreRefused() {
        role = Role.SALES_PURCHASE
        assertEquals(0, repo.add(listOf(line("a", "R1", 500.0))))
        assertTrue(repo.update(line("a", "R1", 500.0)) is SaveResult.Denied)
        assertTrue(repo.clear(BANK_ACCOUNT) is SaveResult.Denied)
        assertTrue(repo.all.isEmpty())
        assertEquals(0, saves)
    }
}
