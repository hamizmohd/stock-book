package com.stockbook.app.data.rules

import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Party
import com.stockbook.app.data.PartyType
import com.stockbook.app.data.PriceKind
import com.stockbook.app.data.Role

/**
 * What a role may do: pure rules, with no idea who is logged in or how the app looks. [Session] holds who is
 * logged in and hands out the matching policy; the data layer and the screens ask the policy.
 *
 * [userName] is the logged-in staff member's name: operators may edit only the entries they made.
 */
class AccessPolicy(val role: Role, val userName: String = "", val userId: String = "") {
    /** Create a new entry of type [t]. */
    fun canCreate(t: EntryType): Boolean = when (role) {
        Role.OWNER, Role.ADMIN -> true
        Role.SALES_PURCHASE -> t != EntryType.CONTRA && t != EntryType.INCOME && !t.isOldDue
        Role.SALES -> t in SALES_TYPES
        Role.VIEWER -> false
    }

    /** Edit an existing entry (owner/admin any; operators only what they could create and made themselves). */
    fun canEdit(e: Entry): Boolean = when (role) {
        Role.OWNER, Role.ADMIN -> true
        Role.VIEWER -> false
        else -> canCreate(e.type) && if (userId.isNotEmpty()) e.createdById == userId else e.createdBy == userName
    }

    val canDelete: Boolean get() = role == Role.OWNER || role == Role.ADMIN
    val canManageItems: Boolean get() = role == Role.OWNER || role == Role.ADMIN || role == Role.SALES_PURCHASE
    val canManageParties: Boolean get() = role != Role.VIEWER
    val canSeeReports: Boolean get() = role == Role.OWNER || role == Role.ADMIN

    /**
     * Whether the report [key] may be opened, however it is reached (a link, a card, a deep link): every report for
     * those who see reports; for staff, only the few their own screens point to, and those that show cost (stock value,
     * the value of expiring batches, purchases by party) only to a role that sees cost.
     */
    fun canOpenReport(key: String): Boolean = canSeeReports || when (key) {
        "low", "overdue" -> true
        "stock", "expiry", "partywise" -> canSeeCost
        else -> false
    }

    /** Purchase prices, stock value and profit. */
    val canSeeCost: Boolean get() = role == Role.OWNER || role == Role.ADMIN || role == Role.SALES_PURCHASE
    val canSeeMoney: Boolean get() = role == Role.OWNER || role == Role.ADMIN

    /**
     * A purchase-side bill's amounts are its cost prices, so a role that can't see cost is shown "hidden" in their
     * place: never the real amounts, and never the 0.00 a linked staff phone receives instead of them.
     */
    fun hidesAmounts(e: Entry): Boolean = !canSeeCost && e.type.priceKind == PriceKind.PURCHASE

    /** A supplier's balance is made of purchase bills, so it is hidden with them. */
    fun hidesBalance(p: Party): Boolean = !canSeeCost && p.type == PartyType.SUPPLIER
    val canSettings: Boolean get() = role == Role.OWNER

    /** Correct an item's main unit (F8): it changes how every saved bill of the item reads, so owner and admin only. */
    val canFixUnits: Boolean get() = role == Role.OWNER || role == Role.ADMIN

    companion object {
        /** The entry types a sales operator may make. */
        val SALES_TYPES = setOf(
            EntryType.SALE,
            EntryType.SALES_RETURN,
            EntryType.SALES_ORDER,
            EntryType.QUOTATION,
            EntryType.PAYMENT_IN,
            EntryType.DELIVERY_CHALLAN,
        )
    }
}
