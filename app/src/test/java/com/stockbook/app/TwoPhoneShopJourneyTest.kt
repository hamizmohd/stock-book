package com.stockbook.app

import com.stockbook.app.data.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

/** A small shop day, including an offline sale on a second phone and a replacement-phone restore. */
class TwoPhoneShopJourneyTest {
    @Test fun purchaseSalePaymentReturnAndTransferAgreeAfterSyncAndRestore() {
        val ownerDir = Files.createTempDirectory("shop-owner").toFile()
        val secondDir = Files.createTempDirectory("shop-second").toFile()
        testShop.session.lock()
        testShop.reopen(ownerDir)
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        val mainStore = testShop.storeId
        val godown = Store(name = "Godown")
        val rice = Item(storeId = mainStore, name = "Rice", purchasePrice = 40.0, salePrice = 100.0)
        val customer = Party(name = "Asha")
        val supplier = Party(name = "Mill", type = PartyType.SUPPLIER)
        assertEquals(SaveResult.Ok, testShop.saveStore(godown))
        assertEquals(SaveResult.Ok, testShop.saveItem(rice))
        assertEquals(SaveResult.Ok, testShop.saveParty(customer))
        assertEquals(SaveResult.Ok, testShop.saveParty(supplier))
        fun line(qty: Double, price: Double) = EntryLine(rice.id, rice.name, qty, price, 0.0, rice.unit)
        assertEquals(
            SaveResult.Ok,
            testShop.saveEntry(
                Entry(
                    type = EntryType.PURCHASE, storeId = mainStore, partyId = supplier.id,
                    lines = listOf(line(20.0, 40.0)), paid = Paise.of(300.0),
                ),
            ),
        )
        assertEquals(20.0, testShop.stockOf(rice.id), 0.001)
        assertEquals(-500.0, testShop.partyBalance(supplier), 0.001)
        val ownerChanges = testShop.changesSince(0)
        testShop.flush()

        testShop.reopen(secondDir)
        testShop.applyChanges(ownerChanges, force = true)
        testShop.dropEmptyLocalStores()
        val sale = Entry(
            type = EntryType.SALE, storeId = mainStore, partyId = customer.id,
            lines = listOf(line(5.0, 100.0)), discount = Paise.of(50.0), paid = Paise.of(200.0),
        )
        assertEquals(SaveResult.Ok, testShop.saveEntry(sale))
        assertEquals(
            SaveResult.Ok,
            testShop.saveEntry(
                Entry(
                    type = EntryType.PAYMENT_IN, storeId = mainStore,
                    partyId = customer.id, paid = Paise.of(100.0),
                ),
            ),
        )
        assertEquals(
            SaveResult.Ok,
            testShop.saveEntry(
                Entry(
                    type = EntryType.SALES_RETURN, storeId = mainStore,
                    partyId = customer.id, lines = listOf(line(1.0, 100.0)),
                ),
            ),
        )
        assertEquals(
            SaveResult.Ok,
            testShop.saveTransfer(
                Entry(
                    type = EntryType.TRANSFER_OUT, storeId = mainStore,
                    otherStoreId = godown.id, lines = listOf(line(2.0, 40.0)),
                ),
            ),
        )
        assertEquals(14.0, testShop.stockOf(rice.id), 0.001)
        assertEquals(50.0, testShop.partyBalance(customer), 0.001)
        assertEquals(0.0, testShop.accountBalance(testShop.account(CASH_ACCOUNT)!!), 0.001)
        val secondChanges = testShop.changesSince(0)
        testShop.flush()

        testShop.reopen(ownerDir)
        testShop.applyChanges(secondChanges)
        val godownRice = testShop.items.single { it.storeId == godown.id && it.name == rice.name }
        assertEquals(14.0, testShop.stockOf(rice.id), 0.001)
        assertEquals(2.0, testShop.stockOf(godownRice.id), 0.001)
        assertEquals(50.0, testShop.partyBalance(customer), 0.001)
        assertEquals(-500.0, testShop.partyBalance(supplier), 0.001)
        assertEquals(0.0, testShop.accountBalance(testShop.account(CASH_ACCOUNT)!!), 0.001)
        assertEquals(190.0, testShop.profit(testShop.entries.toList()), 0.001)
        assertNotNull(testShop.entry(sale.id))

        val backup = testShop.toJson().toString()
        testShop.reopen(Files.createTempDirectory("shop-replacement").toFile())
        testShop.restore(backup)
        assertEquals(14.0, testShop.stockOf(rice.id), 0.001)
        assertEquals(50.0, testShop.partyBalance(customer), 0.001)
        assertEquals(190.0, testShop.profit(testShop.entries.toList()), 0.001)
    }
}
