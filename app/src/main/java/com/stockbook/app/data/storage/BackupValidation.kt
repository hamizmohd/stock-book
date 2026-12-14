package com.stockbook.app.data.storage

import com.stockbook.app.data.Account
import com.stockbook.app.data.Attendance
import com.stockbook.app.data.Audit
import com.stockbook.app.data.BankLine
import com.stockbook.app.data.Category
import com.stockbook.app.data.Entry
import com.stockbook.app.data.Item
import com.stockbook.app.data.Party
import com.stockbook.app.data.PriceList
import com.stockbook.app.data.Settings
import com.stockbook.app.data.Staff
import com.stockbook.app.data.Store
import org.json.JSONObject

/** Decode and discard each record: verification uses the model parsers without retaining another shop. */
object BackupValidation {
    fun record(table: String, json: JSONObject) {
        when (table) {
            "stores" -> Store.from(json)
            "categories" -> Category.from(json)
            "items" -> Item.from(json)
            "parties" -> Party.from(json)
            "entries" -> Entry.from(json)
            "accounts" -> Account.from(json)
            "staff" -> Staff.from(json)
            "bankLines" -> BankLine.from(json)
            "priceLists" -> PriceList.from(json)
            "audits" -> Audit.from(json)
            "attendance" -> Attendance.from(json)
            else -> error("Unknown backup table")
        }
    }

    fun header(json: JSONObject) {
        Settings.from(json.getJSONObject("settings"))
    }
}
