package com.stockbook.app.data.repo

import com.stockbook.app.data.BillNumbers
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Item
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.Settings
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Store
import com.stockbook.app.data.ledger.ShopQueries

/**
 * A small made-up shop with one sale, for the bill preview in Bill Settings: [settings] as typed (not saved yet),
 * a customer who owed ₹1,200 before, and two items. Never saved anywhere.
 */
object SampleBill {
    fun make(settings: Settings): Pair<ShopQueries, Entry> {
        val store = Store(name = "Main Store")
        val rice =
            Item(
                storeId = store.id,
                name = "Basmati Rice 5 kg",
                unit = "BAG",
                salePrice = 520.0,
                gst = 5.0,
                hsn = "1006",
            )
        val oil = Item(storeId = store.id, name = "Sunflower Oil 1 L", salePrice = 145.0, gst = 5.0, hsn = "1512")
        val party =
            Party(
                name = "Ravi Kirana Store",
                phone = "98765 43210",
                state = settings.state,
                openingBalance = Paise.of(1_200.0),
            )
        val now = System.currentTimeMillis()
        val sale = Entry(
            type = EntryType.SALE,
            number = 14,
            series = BillNumbers.series(EntryType.SALE, now, settings.salePrefix, settings.yearlyNumbers),
            storeId = store.id,
            partyId = party.id,
            date = now,
            lines = listOf(
                EntryLine(rice.id, rice.name, 2.0, 520.0, 5.0, "BAG"),
                EntryLine(oil.id, oil.name, 3.0, 145.0, 5.0, "PCS"),
            ),
            paid = Paise.of(500.0),
        )
        val state = ShopState.readOnly(
            settings.copy(currentStoreId = store.id),
            listOf(store),
            listOf(rice, oil),
            listOf(party),
            listOf(sale),
        )
        return ShopQueries(state, revision = { 0 }) to sale
    }
}
