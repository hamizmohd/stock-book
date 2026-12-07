package com.stockbook.app.data

import java.util.Calendar
import kotlin.random.Random

/**
 * The demo shop (S5 in the road-to-10 plan): a made-up kirana with a month of bills, to look around in before
 * starting a real shop. It is a business of its own ([com.stockbook.app.util.Businesses], id [ID]), so its data,
 * photos and backups are in its own folders and never mix with the owner's shop; "Start my own shop" deletes it.
 *
 * The month is made the same way every time (a fixed seed), ending on the day it is opened: about 230 cash and UPI
 * sales, some on credit to regular customers with part payments, weekly purchases from three suppliers, rent and an
 * electricity bill. Stock never goes below zero.
 */
object DemoShop {
    const val ID = "demo"
    const val NAME = "Sharma Kirana Store (demo)"
    private const val DAYS = 30

    private data class Product(
        val name: String,
        val unit: String,
        val cost: Double,
        val price: Double,
        val gst: Double,
        val hsn: String,
        val stock: Double,
    )

    private val products = listOf(
        Product("Basmati Rice", "KG", 72.0, 85.0, 5.0, "1006", 120.0),
        Product("Sona Masoori Rice", "KG", 48.0, 56.0, 5.0, "1006", 150.0),
        Product("Wheat Flour (Atta) 5 kg", "PCS", 210.0, 245.0, 5.0, "1101", 40.0),
        Product("Toor Dal", "KG", 120.0, 140.0, 5.0, "0713", 60.0),
        Product("Moong Dal", "KG", 105.0, 125.0, 5.0, "0713", 40.0),
        Product("Sugar", "KG", 40.0, 46.0, 5.0, "1701", 100.0),
        Product("Salt 1 kg", "PCS", 18.0, 22.0, 0.0, "2501", 60.0),
        Product("Sunflower Oil 1 L", "PCS", 125.0, 145.0, 5.0, "1512", 48.0),
        Product("Mustard Oil 1 L", "PCS", 140.0, 165.0, 5.0, "1514", 36.0),
        Product("Tea 250 g", "PCS", 105.0, 125.0, 5.0, "0902", 40.0),
        Product("Turmeric Powder 100 g", "PCS", 22.0, 28.0, 5.0, "0910", 60.0),
        Product("Biscuits", "PCS", 8.0, 10.0, 18.0, "1905", 200.0),
        Product("Instant Noodles", "PCS", 12.0, 14.0, 12.0, "1902", 150.0),
        Product("Bath Soap", "PCS", 32.0, 40.0, 18.0, "3401", 120.0),
        Product("Detergent Powder 1 kg", "PCS", 95.0, 115.0, 18.0, "3402", 50.0),
        Product("Toothpaste 150 g", "PCS", 85.0, 99.0, 18.0, "3306", 40.0),
        Product("Matchbox", "PCS", 1.6, 2.0, 12.0, "3605", 300.0),
    )

    private val customers = listOf(
        "Ramesh Kumar" to "9876500001", "Sunita Devi" to "9876500002", "Anil Sharma" to "9876500003",
        "Priya Verma" to "9876500004", "Mohammed Irfan" to "9876500005", "Lakshmi Iyer" to "9876500006",
    )
    private val suppliers = listOf(
        "Shree Ganesh Traders" to "9876500101", "Gupta Wholesale" to "9876500102",
        "Balaji Distributors" to "9876500103",
    )

    /** True when [shop] is still empty, so [fill] may put the month in it. */
    fun isEmpty(shop: ShopData) = shop.items.isEmpty() && shop.entries.isEmpty() && shop.parties.isEmpty()

    /** Puts the demo month, ending today ([now]), into the empty [shop], in [language]. */
    fun fill(shop: ShopData, language: String, now: Long = System.currentTimeMillis()) {
        val day0 = startOfDay(now) - (DAYS - 1) * DAY
        shop.updateSettings {
            it.copy(
                businessName = NAME, language = language, shopKind = "grocery", simpleMode = true,
                setupComplete = true, firstSaleGuideDone = true, autoBackup = false,
                upi = "sharmakirana@upi", state = "Maharashtra", city = "Pune",
            )
        }
        val month = Month(shop, day0, now)
        for (d in 0 until DAYS) month.day(d)
    }

    /**
     * The month being made: the shop's items and parties, the stock left and what each customer still owes. Nothing
     * is dated after [now]: opened at 1 pm, today has the morning's bills and none from this evening yet.
     */
    private class Month(private val shop: ShopData, day0: Long, private val now: Long) {
        private val rnd = Random(DAYS * 7919)
        private val store = shop.storeId
        private val start = day0
        private val items = products.map { p ->
            Item(
                storeId = store, name = p.name, unit = p.unit, purchasePrice = p.cost, salePrice = p.price,
                gst = p.gst, hsn = p.hsn, openingStock = p.stock, lowStock = (p.stock / 6).toInt().toDouble(),
                createdAt = day0,
            ).also { shop.saveItem(it) }
        }
        private val stock = items.associate { it.id to it.openingStock }.toMutableMap()
        private val people = customers.map { (n, ph) -> party(n, ph, PartyType.CUSTOMER, 15) }
        private val sellers = suppliers.map { (n, ph) -> party(n, ph, PartyType.SUPPLIER, 30) }
        private val owed = people.associate { it.id to 0.0 }.toMutableMap()

        private fun party(name: String, phone: String, type: PartyType, days: Int) =
            Party(name = name, phone = phone, type = type, creditDays = days, createdAt = start)
                .also { shop.saveParty(it) }

        private fun line(item: Item, qty: Double, price: Double) =
            EntryLine(item.id, item.name, qty, price, item.gst, item.unit)

        fun day(d: Int) {
            val day = start + d * DAY
            if (d % 7 == 1 && day + RESTOCK_AT <= now) restock(day, sellers[(d / 7) % sellers.size])
            // Through the day, in time order, so bill numbers follow the clock.
            val times = List(6 + rnd.nextInt(4)) { day + 8 * HOUR + rnd.nextLong(12 * HOUR) }.sorted()
            times.forEachIndexed { s, at ->
                // The first bill of every other day is on credit, to the next regular customer in turn.
                if (at <= now) sale(at, if (s == 0 && d % 2 == 0) people[(d / 2) % people.size] else null)
            }
            if (d % 7 == 5 && day + COLLECT_AT <= now) collect(day)
            if (day + EXPENSE_AT <= now) {
                if (d == 10) shop.saveEntry(expense(store, day, 8_000.0, "Rent", "Shop rent"))
                if (d == 20) shop.saveEntry(expense(store, day, 1_450.0, "Electricity", "Electricity bill"))
            }
        }

        /** Once a week, from the next supplier in turn: what has run low, back to its opening stock, half paid now. */
        private fun restock(day: Long, supplier: Party) {
            val lines = items.filter { stock.getValue(it.id) < it.openingStock * 0.7 }.map {
                val qty = (it.openingStock - stock.getValue(it.id)).coerceAtLeast(1.0)
                stock[it.id] = stock.getValue(it.id) + qty
                line(it, qty, it.purchasePrice)
            }
            if (lines.isEmpty()) return
            val bill = Entry(
                type = EntryType.PURCHASE, storeId = store, partyId = supplier.id, lines = lines,
                date = day + RESTOCK_AT, createdAt = day + RESTOCK_AT, mode = "Cash",
            )
            shop.saveEntry(bill.copy(paid = Paise.of((bill.billTotal.rupees() / 2).roundToHundreds())))
        }

        /** A sale of one to four items, paid in cash or by UPI, or on credit to [credit]; never more than is in stock. */
        private fun sale(at: Long, credit: Party?) {
            val lines = items.shuffled(rnd).take(1 + rnd.nextInt(4)).mapNotNull { item ->
                val qty = (1 + rnd.nextInt(if (item.unit == "KG") 5 else 3)).toDouble()
                if (stock.getValue(item.id) < qty) return@mapNotNull null
                stock[item.id] = stock.getValue(item.id) - qty
                line(item, qty, item.salePrice)
            }
            if (lines.isEmpty()) return
            val upi = credit == null && rnd.nextInt(10) < 4
            val bill = Entry(
                type = EntryType.SALE, storeId = store, partyId = credit?.id, lines = lines, date = at,
                createdAt = at, mode = if (upi) "UPI" else "Cash", accountId = if (upi) BANK_ACCOUNT else CASH_ACCOUNT,
            )
            if (credit != null) owed[credit.id] = owed.getValue(credit.id) + bill.billTotal.rupees()
            shop.saveEntry(if (credit != null) bill else bill.copy(paid = bill.billTotal))
        }

        /** Once a week, regular customers pay most of what they owe, by UPI. */
        private fun collect(day: Long) {
            people.filter { owed.getValue(it.id) >= 200 }.forEach { p ->
                val amount = (owed.getValue(p.id) * 0.6).roundToHundreds()
                owed[p.id] = owed.getValue(p.id) - amount
                shop.saveEntry(
                    Entry(
                        type = EntryType.PAYMENT_IN, storeId = store, partyId = p.id, paid = Paise.of(amount),
                        date = day + COLLECT_AT, createdAt = day + COLLECT_AT, mode = "UPI", accountId = BANK_ACCOUNT,
                    ),
                )
            }
        }
    }

    private fun expense(store: String, day: Long, amount: Double, category: String, remark: String) = Entry(
        type = EntryType.EXPENSE, storeId = store, paid = Paise.of(amount), category = category, remark = remark,
        date = day + EXPENSE_AT, createdAt = day + EXPENSE_AT,
    )

    private fun Double.roundToHundreds() = (this / 100).toInt() * 100.0

    private const val HOUR = 3_600_000L
    private const val DAY = 24 * HOUR

    // Times of day: the weekly restock, rent and electricity, and customers paying what they owe.
    private const val RESTOCK_AT = 10 * HOUR
    private const val EXPENSE_AT = 11 * HOUR
    private const val COLLECT_AT = 18 * HOUR

    private fun startOfDay(t: Long): Long = Calendar.getInstance().apply {
        timeInMillis = t
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}
