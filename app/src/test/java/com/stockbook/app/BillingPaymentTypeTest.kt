package com.stockbook.app

import com.stockbook.app.data.Account
import com.stockbook.app.data.AccountType
import com.stockbook.app.data.BANK_ACCOUNT
import com.stockbook.app.data.CASH_ACCOUNT
import com.stockbook.app.data.Settings
import com.stockbook.app.ui.BusinessForm
import com.stockbook.app.ui.upiBankAccount
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BillingPaymentTypeTest {
    private val accounts = listOf(
        Account(CASH_ACCOUNT, "Cash", AccountType.CASH),
        Account(BANK_ACCOUNT, "Bank Account", AccountType.BANK),
        Account("upi-bank", "UPI Bank", AccountType.BANK),
    )

    @Test fun upiUsesTheBankChosenForUpi() {
        val settings = Settings(upiAccountId = "upi-bank")
        assertEquals("upi-bank", upiBankAccount(settings, accounts))
        assertEquals("upi-bank", Settings.from(settings.toJson()).upiAccountId)
        assertEquals("upi-bank", BusinessForm.from(settings).applyTo(settings).upiAccountId)
    }

    @Test fun removedUpiBankFallsBackToAnExistingBank() {
        assertEquals(BANK_ACCOUNT, upiBankAccount(Settings(upiAccountId = "removed"), accounts))
    }
}
