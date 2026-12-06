package com.stockbook.app.data

/**
 * F8: correcting an item whose main unit was set wrongly, say "1 PCS = 12 BOX" for a box of twelve pieces.
 *
 * Every quantity of an item is kept in its main unit: opening stock, low-stock level, bill lines, recipes. A new main
 * unit therefore means working each of them again, with [Plan.factor] of the old main unit making one of the new. The
 * goods stay the same (120 PCS become 10 BOX of 12) and every saved bill keeps its amounts to the paisa: quantity and
 * price change together, so only how the line reads changes. A change that would move any amount by a paisa is
 * refused rather than made.
 */
object UnitFix {
    /** Everything one correction changes, worked out before anything is saved. */
    data class Plan(
        val before: Item,
        val item: Item,
        val factor: Double,
        /** Other items whose recipe uses this one. */
        val recipes: List<Item>,
        val entries: List<Entry>,
        val priceLists: List<PriceList>,
    ) {
        /** Lines of [entries] for this item (a bill can have it on more than one line). */
        val lines: Int get() = entries.sumOf { e -> e.lines.count { it.itemId == item.id } }
    }

    sealed interface Result {
        data class Ok(val plan: Plan) : Result

        /** Why the change can't be made, as a phrase to show (translated by the screen). */
        data class Refused(val reason: String) : Result
    }

    /**
     * Works out the correction of [item] to the main unit [newUnit], of which one is [factor] of its present main
     * unit (1 when only the name was wrong). [items], [entries] and [priceLists] are the shop's.
     */
    fun plan(
        item: Item,
        newUnit: String,
        factor: Double,
        items: List<Item>,
        entries: List<Entry>,
        priceLists: List<PriceList>,
    ): Result {
        val unit = newUnit.trim().uppercase()
        refusal(item, unit, factor)?.let { return Result.Refused(it) }
        val fixed = convertItem(item, unit, factor)
        val recipes = items.filter { o -> o.id != item.id && o.bom.any { it.itemId == item.id } }.map { o ->
            o.copy(bom = o.bom.map { if (it.itemId == item.id) it.copy(qty = it.qty / factor) else it })
        }
        val changed = ArrayList<Entry>()
        for (e in entries) {
            if (e.lines.none { it.itemId == item.id }) continue
            val lines = e.lines.map { if (it.itemId == item.id) convertLine(it, unit, factor) else it }
            if (e.lines.indices.any { !sameMoney(e.lines[it], lines[it]) }) {
                return Result.Refused("The amounts of a saved bill would change by a paisa, so nothing was changed")
            }
            changed += e.copy(lines = lines)
        }
        val lists = priceLists.filter { item.id in it.prices }.map { p ->
            p.copy(prices = p.prices.mapValues { (id, price) -> if (id == item.id) price * factor else price })
        }
        return Result.Ok(Plan(item, fixed, factor, recipes, changed, lists))
    }

    private fun refusal(item: Item, unit: String, factor: Double): String? = when {
        unit.isEmpty() -> "Choose the right main unit"

        !factor.isFinite() || factor <= 0.0 || factor > MAX_FACTOR -> "Enter how many of the old unit make one new unit"

        unit == item.unit.uppercase() && factor == 1.0 -> "This is already the main unit"

        unit == item.unit.uppercase() -> "A different size needs a different unit name"

        item.trackSerial && factor != 1.0 ->
            "Each piece of this item has a serial number, so one of its main unit must stay one piece"

        else -> null
    }

    /**
     * The item in its new main unit. A bigger new unit takes the old one as its second unit (1 BOX = 12 PCS). A
     * smaller one keeps the old second unit when that is smaller still (1 PCS = 4 SACHET), as the second unit is the
     * smaller one. Only a new name keeps the second unit, unless it is the new name itself.
     */
    private fun convertItem(i: Item, unit: String, f: Double): Item {
        val (sec, conv) = when {
            f > 1.0 -> i.unit to f

            i.secUnit.equals(unit, true) || !i.hasSecUnit -> "" to 0.0

            f == 1.0 -> i.secUnit to i.conversion

            i.conversion * f >= 1.0 -> i.secUnit to i.conversion * f

            else -> "" to 0.0
        }
        return i.copy(
            unit = unit,
            secUnit = sec,
            conversion = conv,
            openingStock = i.openingStock / f,
            lowStock = i.lowStock / f,
            purchasePrice = i.purchasePrice * f,
            salePrice = i.salePrice * f,
            mrp = i.mrp * f,
            wholesalePrice = i.wholesalePrice * f,
            bom = i.bom.map { it.copy(qty = it.qty * f) },
        )
    }

    private fun convertLine(l: EntryLine, unit: String, f: Double) = l.copy(
        qty = l.qty / f,
        free = l.free / f,
        price = l.price * f,
        incl = l.incl * f,
        unit = unit,
    )

    private fun sameMoney(a: EntryLine, b: EntryLine) =
        a.gross == b.gross && a.amount == b.amount && a.tax == b.tax && a.cessAmt == b.cessAmt

    /**
     * A line made before its item's unit was corrected, on a phone that didn't know yet (a staff phone, a bill on
     * hold): its quantity is in what is now the item's second unit. Returns it in the main unit, its amounts as they
     * were, or null when the line is already right or can't be told apart.
     */
    fun catchUp(l: EntryLine, item: Item): EntryLine? {
        if (l.itemId != item.id || l.unit.isBlank() || l.unit.equals(item.unit, true)) return null
        if (!item.hasSecUnit || !l.unit.equals(item.secUnit, true)) return null
        val fixed = convertLine(l, item.unit, item.conversion)
        return fixed.takeIf { sameMoney(l, it) }
    }

    /** [e] with every line [catchUp] corrects corrected, or null when none needs it. */
    fun catchUp(e: Entry, items: Map<String, Item>): Entry? {
        var any = false
        val lines = e.lines.map { l ->
            items[l.itemId]?.let { catchUp(l, it) }?.also { any = true } ?: l
        }
        return if (any) e.copy(lines = lines) else null
    }

    /** No real pack holds more than this many of a smaller unit; a bigger number is a typing slip. */
    const val MAX_FACTOR = 100_000.0
}
