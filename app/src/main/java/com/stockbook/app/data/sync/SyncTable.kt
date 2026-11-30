package com.stockbook.app.data.sync

import com.stockbook.app.data.Account
import com.stockbook.app.data.Attendance
import com.stockbook.app.data.Audit
import com.stockbook.app.data.BankLine
import com.stockbook.app.data.Category
import com.stockbook.app.data.Entry
import com.stockbook.app.data.Item
import com.stockbook.app.data.Party
import com.stockbook.app.data.PriceList
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Staff
import com.stockbook.app.data.Store
import org.json.JSONObject

/** One synced table: its name, its list, and how a record turns into JSON and back. */
internal class SyncTable(
    val name: String,
    val list: () -> List<Any>,
    val id: (Any) -> String,
    val json: (Any) -> JSONObject,
    val from: (JSONObject) -> Any,
)

/** The shop's eleven tables in the order they are written to the data file, the journal and sync. */
internal fun shopTables(state: ShopState.Writer): List<SyncTable> = listOf(
    table("stores", { state.stores }, Store::id, Store::toJson) { Store.from(it) },
    table("categories", { state.categories }, Category::id, Category::toJson) { Category.from(it) },
    table("items", { state.items }, Item::id, Item::toJson) { Item.from(it) },
    table("parties", { state.parties }, Party::id, Party::toJson) { Party.from(it) },
    table("entries", { state.entries }, Entry::id, Entry::toJson) { Entry.from(it) },
    table("accounts", { state.accounts }, Account::id, Account::toJson) { Account.from(it) },
    table("staff", { state.staff }, Staff::id, Staff::toJson) { Staff.from(it) },
    table("bankLines", { state.bankLines }, BankLine::id, BankLine::toJson) { BankLine.from(it) },
    table("priceLists", { state.priceLists }, PriceList::id, PriceList::toJson) { PriceList.from(it) },
    table("audits", { state.audits }, Audit::id, Audit::toJson) { Audit.from(it) },
    table("attendance", { state.attendance }, Attendance::id, Attendance::toJson) { Attendance.from(it) },
)

@Suppress("UNCHECKED_CAST")
private fun <T : Any> table(
    name: String,
    list: () -> List<T>,
    id: (T) -> String,
    json: (T) -> JSONObject,
    from: (JSONObject) -> T,
) = SyncTable(name, list, { id(it as T) }, { json(it as T) }, from)
