package com.stockbook.app

import com.stockbook.app.data.Account
import com.stockbook.app.data.AccountType
import com.stockbook.app.data.BANK_ACCOUNT
import com.stockbook.app.data.CASH_ACCOUNT
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Item
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Store
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.util.REPORT_KINDS
import com.stockbook.app.util.ReportsHtml
import com.stockbook.app.util.buildReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

/** F13: every report for a period in one web page for the CA's laptop, with the app's own numbers, and read only. */
class ReportsHtmlTest {
    private val shop = ShopState()
    private val day = Calendar.getInstance().apply { set(2026, 10, 12, 12, 0, 0) }.timeInMillis
    private val month = Calendar.getInstance().apply {
        set(2026, 10, 1, 0, 0, 0)
    }.timeInMillis..Calendar.getInstance().apply { set(2026, 10, 30, 23, 59, 59) }.timeInMillis

    init {
        shop.writer().apply {
            stores += Store(id = "s1", name = "Main")
            settings = settings.copy(
                currentStoreId = "s1",
                businessName = "Tom & Jerry <Traders>",
                gstin = "27AAAAA0000A1Z5",
            )
            accounts += Account(id = CASH_ACCOUNT, name = "Cash in Hand", type = AccountType.CASH)
            accounts += Account(id = BANK_ACCOUNT, name = "Bank Account", type = AccountType.BANK)
            items += Item(
                id = "a", storeId = "s1", name = "Soap <b>bold</b>",
                openingStock = 10.0, purchasePrice = 6.0, salePrice = 10.0,
            )
            parties += Party(id = "p", name = "Ravi \"R\" & Sons")
            entries += Entry(
                id = "e1", type = EntryType.SALE, storeId = "s1", partyId = "p", date = day, number = 1,
                lines = listOf(EntryLine("a", "Soap <b>bold</b>", 3.0, 10.0, 0.0, "PCS")), paid = Paise.of(10.0),
            )
        }
    }

    private val queries = ShopQueries(shop, revision = { 1 })
    private val html = ReportsHtml.build(queries, month, "November 2026", day)

    @Test fun oneSelfContainedPageThatCannotRunAnything() {
        assertTrue(html.startsWith("<!DOCTYPE html>"))
        assertTrue("UTF-8, so Hindi or Tamil names show", html.contains("<meta charset=\"utf-8\">"))
        assertTrue("nothing loads from the internet", html.contains("default-src 'none'"))
        assertFalse("no scripts", html.contains("<script", ignoreCase = true))
        assertFalse("no links out", Regex("""(href|src)="(https?:)?//""").containsMatchIn(html))
        assertTrue(html.contains("<html lang=\"en\">"))
    }

    @Test fun everyReportIsThereWithALinkFromTheContents() {
        val shown = REPORT_KINDS.filter { it.shownFor(queries) }
        assertTrue("the TDS / TCS register only where it is used", shown.none { it.key == "tdstcs" })
        shown.forEach { k ->
            assertTrue("${k.key} section", html.contains("<section id=\"${k.key}\">"))
            assertTrue("${k.key} in the contents", html.contains("<a href=\"#${k.key}\">"))
        }
        assertEquals(shown.size, Regex("<section id=").findAll(html).count())
    }

    @Test fun theNumbersAreTheAppsOwn() {
        for (key in listOf("daybook", "pnl", "balances", "stock")) {
            val r = buildReport(queries, key, month, "November 2026")
            (r.rows.flatten() + r.footer.orEmpty()).filter { it.isNotBlank() }.forEach { cell ->
                assertTrue("$key: $cell", html.contains(">" + ReportsHtml.esc(cell) + "<"))
            }
        }
        assertTrue("the stock report says it is a picture of that day", html.contains("As on 12"))
        assertTrue(html.contains("Reports for November 2026"))
    }

    @Test fun namesShowAsTypedAndNeverAsPartOfThePage() {
        assertFalse(html.contains("<b>bold</b>"))
        assertTrue(html.contains("Soap &lt;b&gt;bold&lt;/b&gt;"))
        assertTrue(html.contains("Tom &amp; Jerry &lt;Traders&gt;"))
        assertTrue(html.contains("Ravi &quot;R&quot; &amp; Sons"))
        assertEquals("&lt;&gt;&amp;&quot;&#39;", ReportsHtml.esc("<>&\"'"))
    }
}
