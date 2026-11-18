package com.stockbook.app.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The shop's records in memory: ten lists and the settings, as Compose snapshot state so screens update when they
 * change. Repositories (data/repo/) change them; Db still hands them out to existing callers.
 */
class ShopState {
    val stores = mutableStateListOf<Store>()
    val categories = mutableStateListOf<Category>()
    val items = mutableStateListOf<Item>()
    val parties = mutableStateListOf<Party>()
    val entries = mutableStateListOf<Entry>()
    val accounts = mutableStateListOf<Account>()
    val staff = mutableStateListOf<Staff>()
    val bankLines = mutableStateListOf<BankLine>()
    val priceLists = mutableStateListOf<PriceList>()
    val audits = mutableStateListOf<Audit>()
    var settings by mutableStateOf(Settings())
}
