package com.stockbook.app

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.stockbook.app.data.*
import com.stockbook.app.ui.AppTheme
import com.stockbook.app.ui.PartiesEvent
import com.stockbook.app.ui.PartiesTab
import com.stockbook.app.ui.PartiesViewModel
import com.stockbook.app.ui.PartyEditScreen
import com.stockbook.app.ui.partyGroups
import com.stockbook.app.util.Period
import com.stockbook.app.util.buildReport
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Party groups (docs/COMPETITORS.md, backlog 12): the owner puts parties in groups (retailers, wholesalers, an
 * area), shows one group at a time with its own totals, and sees sales and dues per group in a report.
 */
@RunWith(RobolectricTestRunner::class)
class PartyGroupsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var soap: Item

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(language = "en", pin = "") }
            testShop.session.user = null
            testShop.session.unlocked = true
            soap = Item(storeId = testShop.storeId, name = "Soap", salePrice = 10.0, openingStock = 100.0)
            testShop.saveItem(soap)
        }
    }

    private fun party(name: String, group: String, type: PartyType = PartyType.CUSTOMER) =
        Party(name = name, group = group, type = type).also { testShop.saveParty(it) }

    private fun sale(p: Party, qty: Double, paid: Double) = Entry(
        type = EntryType.SALE,
        storeId = testShop.storeId,
        partyId = p.id,
        lines = listOf(EntryLine(soap.id, soap.name, qty, 10.0, 0.0, soap.unit)),
        paid = Paise.of(paid),
    ).also { testShop.saveEntry(it) }

    @Test fun theGroupIsKeptAndOldFilesStayAsTheyWere() {
        val p = Party(name = "Ravi", group = "Retailers")
        assertEquals(p, Party.from(p.toJson()))
        assertEquals("Retailers", p.toJson().getString("group"))
        assertFalse("no group, nothing written", Party(name = "Asha").toJson().has("group"))
        assertEquals("", Party.from(Party(name = "Asha").toJson()).group)
    }

    @Test fun eachGroupOnceInOrder() {
        val list = listOf(
            Party(name = "a", group = "wholesale"),
            Party(name = "b", group = "Retailers"),
            Party(name = "c", group = "retailers"),
            Party(name = "d", group = " "),
            Party(name = "e"),
        )
        assertEquals(listOf("Retailers", "wholesale"), partyGroups(list))
    }

    @Test fun oneGroupAtATimeWithItsOwnTotals() {
        val ravi = party("Ravi", "Retailers")
        val asha = party("Asha", "Retailers")
        val bulk = party("Bulk Mart", "Wholesalers")
        party("Walk-in", "")
        sale(ravi, 3.0, 10.0) // owes 20
        sale(asha, 1.0, 0.0) // owes 10
        sale(bulk, 10.0, 0.0) // owes 100

        val vm = PartiesViewModel(testShop.queries)
        assertEquals(listOf("Retailers", "Wholesalers"), vm.state.groups)
        assertEquals(130.0, vm.state.toReceive, 0.001)

        vm.onEvent(PartiesEvent.Group("Retailers"))
        assertEquals(listOf("Asha", "Ravi"), vm.state.rows.map { it.first.name })
        assertEquals("the totals are the group's", 30.0, vm.state.toReceive, 0.001)

        vm.onEvent(PartiesEvent.Group(""))
        vm.onEvent(PartiesEvent.Search("whole"))
        assertEquals("search finds a party by its group", listOf("Bulk Mart"), vm.state.rows.map { it.first.name })
    }

    @Test fun theGroupReportAddsUpEachGroup() {
        val ravi = party("Ravi", "Retailers")
        val asha = party("Asha", "Retailers")
        val bulk = party("Bulk Mart", "Wholesalers")
        val walk = party("Walk-in", "")
        sale(ravi, 3.0, 10.0)
        sale(asha, 1.0, 0.0)
        sale(bulk, 10.0, 40.0)
        sale(walk, 2.0, 20.0)

        val r = buildReport(testShop.queries, "groups", Period.ALL.range(), "All")
        assertEquals(
            listOf(
                listOf("Retailers", "2", "40.00", "10.00", "30.00", "0.00"),
                listOf("Wholesalers", "1", "100.00", "40.00", "60.00", "0.00"),
                listOf("No group", "1", "20.00", "20.00", "0.00", "0.00"),
            ),
            r.rows.map { row -> row.map { it.replace("₹", "").replace(",", "") } },
        )
        assertEquals("4", r.footer!![1])
        assertEquals("90.00", r.footer!![4].replace("₹", "").replace(",", ""))
    }

    @Test fun theGroupChipShowsOneGroup() {
        party("Ravi", "Retailers")
        party("Bulk Mart", "Wholesalers")
        rule.setContent {
            AppTheme {
                val nav = rememberNavController()
                NavHost(nav, "x") { composable("x") { PartiesTab(nav) } }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Bulk Mart").assertExists()
        rule.onNodeWithText("Group").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Retailers").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Ravi").assertExists()
        rule.onNodeWithText("Bulk Mart").assertDoesNotExist()
    }

    @Test fun theFormOffersGroupsAlreadyInUse() {
        party("Ravi", "Retailers")
        rule.setContent {
            AppTheme {
                val nav = rememberNavController()
                NavHost(nav, "x") { composable("x") { PartyEditScreen(nav, "") } }
            }
        }
        rule.waitForIdle()
        rule.onNode(hasSetTextAction() and hasText("Party name", substring = true)).performTextInput("Asha")
        rule.onNodeWithText("Retailers").performScrollTo().performClick()
        rule.onAllNodesWithText("Save").filter(hasClickAction()).onLast().performClick()
        rule.waitForIdle()
        assertEquals("Retailers", testShop.parties.single { it.name == "Asha" }.group)
    }
}
