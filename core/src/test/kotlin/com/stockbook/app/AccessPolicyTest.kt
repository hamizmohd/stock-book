package com.stockbook.app

import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.EntryType.*
import com.stockbook.app.data.Role
import com.stockbook.app.data.rules.AccessPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

/** Every role against every action, written out by hand (not worked out with the same rules). */
class AccessPolicyTest {
    private val all = EntryType.entries.toSet()
    private val salesOnly = setOf(SALE, SALES_RETURN, SALES_ORDER, QUOTATION, PAYMENT_IN, DELIVERY_CHALLAN)

    /** Which entry types each role may create. */
    private val creates = mapOf(
        Role.OWNER to all,
        Role.ADMIN to all,
        Role.SALES_PURCHASE to all - CONTRA - INCOME - OLD_RECEIVABLE - OLD_PAYABLE,
        Role.SALES to salesOnly,
        Role.VIEWER to emptySet(),
    )

    @Test fun createEveryTypeForEveryRole() {
        Role.entries.forEach { role ->
            val p = AccessPolicy(role, "Asha")
            EntryType.entries.forEach { t ->
                assertEquals("$role creates $t", t in creates.getValue(role), p.canCreate(t))
            }
        }
    }

    @Test fun editOwnAndOthersEntriesForEveryRole() {
        Role.entries.forEach { role ->
            val p = AccessPolicy(role, "Asha")
            EntryType.entries.forEach { t ->
                val own = Entry(type = t, createdBy = "Asha")
                val other = Entry(type = t, createdBy = "Ravi")
                val boss = role == Role.OWNER || role == Role.ADMIN
                val operator = role == Role.SALES_PURCHASE || role == Role.SALES
                assertEquals("$role edits own $t", boss || (operator && t in creates.getValue(role)), p.canEdit(own))
                assertEquals("$role edits other's $t", boss, p.canEdit(other))
            }
        }
    }

    /** Which reports each role may open, however it reaches them (ECC review: a link opened any report for anyone). */
    @Test fun reportsEachRoleMayOpen() {
        val keys = listOf("pnl", "daybook", "cashbook", "low", "overdue", "stock", "expiry", "partywise")
        val opens = mapOf(
            Role.OWNER to keys.toSet(),
            Role.ADMIN to keys.toSet(),
            Role.SALES_PURCHASE to setOf("low", "overdue", "stock", "expiry", "partywise"),
            Role.SALES to setOf("low", "overdue"),
            Role.VIEWER to setOf("low", "overdue"),
        )
        Role.entries.forEach { role ->
            val p = AccessPolicy(role)
            keys.forEach { k -> assertEquals("$role opens $k", k in opens.getValue(role), p.canOpenReport(k)) }
        }
    }

    @Test fun everyOtherPermissionForEveryRole() {
        // role to [delete, items, parties, reports, cost, money, settings]
        val expected = mapOf(
            Role.OWNER to listOf(true, true, true, true, true, true, true),
            Role.ADMIN to listOf(true, true, true, true, true, true, false),
            Role.SALES_PURCHASE to listOf(false, true, true, false, true, false, false),
            Role.SALES to listOf(false, false, true, false, false, false, false),
            Role.VIEWER to listOf(false, false, false, false, false, false, false),
        )
        Role.entries.forEach { role ->
            val p = AccessPolicy(role)
            val actual = listOf(
                p.canDelete,
                p.canManageItems,
                p.canManageParties,
                p.canSeeReports,
                p.canSeeCost,
                p.canSeeMoney,
                p.canSettings,
            )
            assertEquals("$role", expected.getValue(role), actual)
        }
    }
}
