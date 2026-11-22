package com.stockbook.app.data.repo

import com.stockbook.app.data.Account
import com.stockbook.app.data.BANK_ACCOUNT
import com.stockbook.app.data.CASH_ACCOUNT
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.mapInPlace
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.data.upsert
import com.stockbook.app.util.t

/**
 * Cash and bank accounts. [refuse] turns a failed role check into the on-screen refusal; [deny] shows any other
 * refusal; [save] writes what changed (Db's for now).
 */
class AccountRepository(
    private val state: ShopState.Writer,
    private val policy: () -> AccessPolicy,
    private val refuse: (allowed: Boolean, action: String) -> SaveResult.Denied?,
    private val deny: (reason: String) -> SaveResult.Denied,
    private val save: () -> Unit,
) {
    val all: List<Account> get() = state.accounts

    fun save(a: Account): SaveResult {
        refuse(policy().canSeeMoney, "save account")?.let { return it }
        state.accounts.upsert(a) { it.id }
        save()
        return SaveResult.Ok
    }

    /** Deletes a bank account; its entries move to Cash in Hand. The two default accounts can't be deleted. */
    fun delete(id: String): SaveResult {
        refuse(policy().canSeeMoney, "delete account")?.let { return it }
        if (id == CASH_ACCOUNT || id == BANK_ACCOUNT) {
            return deny(t("The Cash and Bank accounts that come with the app can't be deleted"))
        }
        state.accounts.removeAll { it.id == id }
        state.bankLines.removeAll { it.accountId == id }
        state.entries.mapInPlace {
            when {
                it.accountId == id -> it.copy(accountId = CASH_ACCOUNT)
                it.toAccountId == id -> it.copy(toAccountId = CASH_ACCOUNT)
                else -> it
            }
        }
        save()
        return SaveResult.Ok
    }
}
