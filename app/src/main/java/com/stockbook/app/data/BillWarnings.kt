package com.stockbook.app.data

import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.util.q
import com.stockbook.app.util.t

/** Questions shown after hard bill rules pass and before a sale or purchase is written. */
object BillWarnings {
    fun find(shop: ShopQueries, draft: Entry, editing: Entry?, canSeeCost: Boolean): List<String> {
        if (draft.type != EntryType.SALE && draft.type != EntryType.PURCHASE) return emptyList()
        return listOfNotNull(
            belowCost(shop, draft, editing, canSeeCost),
            unusualQuantity(shop, draft, editing),
            duplicate(shop, draft, editing),
        )
    }

    private fun belowCost(shop: ShopQueries, draft: Entry, editing: Entry?, canSeeCost: Boolean): String? {
        if (draft.type != EntryType.SALE || !canSeeCost) return null
        // An unchanged line was already accepted on this bill. Most edit-and-save actions have no new prices,
        // so avoid rebuilding the shop-wide average-cost map until there is a line to check.
        val changedLines = draft.lines.filterNot { line -> editing?.lines?.any { it == line } == true }
        if (changedLines.isEmpty()) return null
        val costs = shop.avgCostMap()
        val line = changedLines.firstOrNull { line ->
            val cost = costs[line.itemId]?.takeIf { it > 0 } ?: shop.item(line.itemId)?.purchasePrice ?: 0.0
            cost > 0 && line.price * (1 - line.discPct / 100.0) + 0.005 < cost
        } ?: return null
        return t("{0}: sale price is below purchase cost.", line.name)
    }

    private fun unusualQuantity(shop: ShopQueries, draft: Entry, editing: Entry?): String? {
        val now = shop.now()
        val since = now - 90L * 86_400_000L
        val line = draft.lines.firstOrNull { line ->
            if (editing?.lines?.any { it == line } == true) return@firstOrNull false
            val recent = shop.entries.asSequence()
                .filter { it.id != editing?.id && it.type == draft.type && it.storeId == draft.storeId }
                .filter { it.createdAt in since..now }
                .flatMap { it.lines.asSequence() }
                .filter { it.itemId == line.itemId && it.qty > 0 }
                .map { it.qty }.sorted().toList()
            val usual = recent.getOrNull(recent.size / 2)
            line.qty >= 1_000 || (usual != null && line.qty >= 100 && line.qty >= usual * 10)
        } ?: return null
        return t("{0}: check the quantity {1}.", line.name, line.qty.q())
    }

    private fun duplicate(shop: ShopQueries, draft: Entry, editing: Entry?): String? {
        val now = shop.now()
        val recentlySaved = shop.audits.asSequence()
            .filter { it.action == "add" && it.at in (now - 60_000L)..now }
            .map { it.entryId }
            .toSet()
        return if (editing == null && shop.entries.any { old ->
                old.id in recentlySaved && likelyDuplicate(old, draft)
            }
        ) {
            t("A matching bill was saved in the last minute. Check before saving again.")
        } else {
            null
        }
    }

    private fun likelyDuplicate(old: Entry, draft: Entry): Boolean =
        old.id != draft.id && old.type == draft.type && old.storeId == draft.storeId &&
            old.partyId == draft.partyId && old.lines == draft.lines && old.billTotal == draft.billTotal
}
