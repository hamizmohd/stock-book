@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*

/** The configured UPI destination, falling back to a real bank account when one was removed. */
internal fun upiBankAccount(settings: Settings, accounts: List<Account>): String =
    accounts.firstOrNull { it.type == AccountType.BANK && it.id == settings.upiAccountId }?.id
        ?: accounts.firstOrNull { it.type == AccountType.BANK }?.id
        ?: BANK_ACCOUNT

/** Payment type appears before bill items so a counter sale needs only one choice. */
@Composable
internal fun BillPaymentTypeChips(selected: String, onChange: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("Cash", "UPI", "Card", "Credit").forEach { method ->
            FilterChip(selected = selected == method, onClick = { onChange(method) }, label = { Text(t(method)) })
        }
    }
}

/** Payment method for bank accounts (UPI, cheque, ...). */
@Composable
internal fun ModeChips(mode: String, onChange: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PAYMENT_MODES.filter {
            it != "Cash"
        }.forEach { m -> FilterChip(selected = mode == m, onClick = { onChange(m) }, label = { Text(m) }) }
    }
}

/**
 * Choose which cash or bank account the money goes into / comes out of. Loans and fixed assets are offered only
 * for transfers ([all]), or when the entry already uses one (a fixed asset's depreciation).
 */
@Composable
fun AccountChips(selected: String, all: Boolean = false, onChange: (String) -> Unit) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val accounts = LocalContext.current.container.shop.accounts
        accounts.filter { all || it.type.isMoney || it.id == selected }.forEach { a ->
            FilterChip(
                selected = selected == a.id,
                onClick = { onChange(a.id) },
                label = { Text(t(a.name)) },
                leadingIcon = {
                    Icon(
                        accountIcon(a.type),
                        null,
                        Modifier.size(16.dp),
                    )
                },
            )
        }
    }
}

/** The icon of an account of [type], the same on every screen. */
fun accountIcon(type: AccountType) = when (type) {
    AccountType.CASH -> Icons.Default.Payments
    AccountType.BANK -> Icons.Default.AccountBalance
    AccountType.LOAN -> Icons.Default.RequestQuote
    AccountType.ASSET -> Icons.Default.Chair
}
