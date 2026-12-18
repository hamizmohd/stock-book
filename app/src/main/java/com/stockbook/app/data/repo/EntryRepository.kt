package com.stockbook.app.data.repo

import com.stockbook.app.data.BillNumbers
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Item
import com.stockbook.app.data.Paise
import com.stockbook.app.data.PartyType
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.Settings
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.UnitFix
import com.stockbook.app.data.mapInPlace
import com.stockbook.app.data.newId
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.util.q
import com.stockbook.app.util.t

/** The series proforma invoices are numbered in (quotations sent as proforma invoices). */
const val PROFORMA_PREFIX = "PI-"

/**
 * Bills and other entries: numbering, saving, stock transfers between stores, production, and deleting.
 *
 * Every add, change and delete is written to the activity log ([audit]); [describe] gives the log's wording
 * (ShopData formats the amounts). [refuse] turns a failed role check into the on-screen refusal, [deny] shows any other
 * refusal, [avgCost] gives each item's average purchase cost (ShopData caches it), [save] writes what changed (ShopData's
 * for now).
 */
@Suppress("LongParameterList") // Repository dependencies and optional persistence hooks are injected together.
class EntryRepository(
    private val state: ShopState.Writer,
    access: Access,
    private val audit: AuditRepository,
    private val avgCost: () -> Map<String, Double>,
    private val describe: Describe,
    private val save: () -> Unit,
    private val revision: (() -> Int)? = null,
    private val saveEntry: ((List<Entry>, List<Entry>) -> Unit)? = null,
) {
    /**
     * Who may do what: [policy] is the signed-in role's; [refuse] turns a "not allowed" into the role's refusal
     * (null when allowed); [deny] is a refusal for any other reason, kept so the screen can show it.
     */
    class Access(
        val policy: () -> AccessPolicy,
        val refuse: (allowed: Boolean, action: String) -> SaveResult.Denied?,
        val deny: (reason: String) -> SaveResult.Denied,
    )

    private val policy = access.policy
    private val refuse = access.refuse
    private val deny = access.deny

    /** The activity log's wording for each kind of change. */
    interface Describe {
        fun added(e: Entry): String

        fun changed(old: Entry, new: Entry): String

        fun deleted(e: Entry): String
    }

    val all: List<Entry> get() = state.entries

    /** The series a new bill of [type] dated [date] is numbered in, from today's settings ([BillNumbers]). */
    fun seriesFor(type: EntryType, date: Long = System.currentTimeMillis(), proforma: Boolean = false): String {
        val settings = state.settings
        val code = ownPhoneCode()
        // A proforma invoice is a quotation numbered on its own: PI-1, PI-2… (PI-A/1 on another phone).
        if (proforma) return if (code.isEmpty()) PROFORMA_PREFIX else "$PROFORMA_PREFIX$code/"
        return BillNumbers.series(type, date, settings.salePrefix, settings.yearlyNumbers, code).ifEmpty { type.prefix }
    }

    /**
     * This phone's code in bill numbers (docs/SYNC.md), so two phones never pick the same number: a linked staff
     * phone's code from the owner phone, or the code the main phone gave a phone paired by full shop sync; none on
     * the main phone. Until a phone gets its code (an older pairing that hasn't synced since the update), it uses a
     * small letter made from its device id, which the given codes (capitals and digits) never use.
     */
    fun ownPhoneCode(): String {
        val s = state.settings
        val given = s.staffLink?.series?.takeIf { it.isNotEmpty() } ?: s.phoneCode
        if (given.isNotEmpty() && given.length <= 2) return given
        // A phone that was ever paired (or restored onto another phone) has a device id; the main phone has none.
        val paired = s.staffLink != null || s.deviceId.isNotBlank()
        if (!paired) return ""
        val id = s.staffLink?.deviceId?.ifBlank { null } ?: s.deviceId
        return ('a' + Math.floorMod(id.hashCode(), 26)).toString()
    }

    /**
     * [e] with each line's HSN code filled in from its item where the line has none (T3): the code the bill was made
     * with stays on it, whatever happens to the item later.
     */
    private fun withHsn(e: Entry): Entry {
        val ids = e.lines.filter { it.hsn.isBlank() }.mapTo(HashSet()) { it.itemId }
        if (ids.isEmpty()) return e
        val hsn = state.items.filter { it.id in ids }.associate { it.id to it.hsn }
        return e.copy(
            lines = e.lines.map { l -> if (l.hsn.isNotBlank()) l else l.copy(hsn = hsn[l.itemId].orEmpty()) },
        )
    }

    /** [e] with lines made before their item's unit was corrected put in its main unit ([UnitFix.catchUp]). */
    private fun caughtUp(e: Entry): Entry {
        if (e.lines.isEmpty()) return e
        val ids = e.lines.mapTo(HashSet()) { it.itemId }
        val items = state.items.filter { it.hasSecUnit && it.id in ids }
        if (items.isEmpty()) return e
        return UnitFix.catchUp(e, items.associateBy { it.id }) ?: e
    }

    /**
     * After a merge: bills that another phone made before it knew an item's unit was corrected ([UnitFix.catchUp])
     * are put in the main unit, with their amounts as they were. Returns how many changed.
     */
    fun catchUpUnits(): Int {
        val items = state.items.filter { it.hasSecUnit }.associateBy { it.id }
        if (items.isEmpty()) return 0
        var n = 0
        val entries = state.entries
        for (idx in entries.indices) {
            val e = entries[idx]
            val stale = e.lines.any { l -> items[l.itemId]?.let { l.unit != it.unit } == true }
            val fixed = if (stale) UnitFix.catchUp(e, items) else null
            if (fixed != null) {
                entries[idx] = fixed
                audit.log("edit", fixed, "${e.numberStr}: quantities put in the item's corrected unit", e)
                n++
            }
        }
        return n
    }

    /** The next free number among bills counted together under [key] ([Entry.seriesKey]). */
    private var numberedAtRevision = Int.MIN_VALUE
    private var numberedAtCount = -1
    private var maxNumberBySeries: Map<String, Int> = emptyMap()

    fun nextIn(key: String): Int {
        val currentRevision = revision?.invoke()
            ?: return (state.entries.filter { it.seriesKey == key }.maxOfOrNull { it.number } ?: 0) + 1
        val count = state.entries.size
        if (numberedAtRevision != currentRevision || numberedAtCount != count) {
            val max = HashMap<String, Int>()
            state.entries.forEach { entry ->
                val series = entry.seriesKey
                max[series] = maxOf(max[series] ?: 0, entry.number)
            }
            maxNumberBySeries = max
            numberedAtRevision = currentRevision
            numberedAtCount = count
        }
        return (maxNumberBySeries[key] ?: 0) + 1
    }

    /** The next free number for a new bill of this kind (types that share a prefix share the numbers). */
    fun nextNumber(type: EntryType, date: Long = System.currentTimeMillis(), proforma: Boolean = false): Int =
        nextIn(seriesFor(type, date, proforma).ifEmpty { type.prefix })

    /** The number a new bill of this kind would get, as shown, e.g. "GM/25-26/14". */
    fun nextNumberStr(type: EntryType, date: Long = System.currentTimeMillis(), proforma: Boolean = false): String =
        seriesFor(type, date, proforma).ifEmpty { type.prefix } + nextNumber(type, date, proforma)

    /** [e] (a new bill) in its series with the next free number. */
    fun numbered(e: Entry): Entry {
        val series = seriesFor(e.type, e.date, e.proforma)
        return e.copy(series = series, number = nextIn(series.ifEmpty { e.type.prefix }))
    }

    fun save(e: Entry): SaveResult {
        val entryBase = state.entries.toList()
        val oldIndex = entryBase.indexOfFirst { it.id == e.id }
        val old = state.entries.getOrNull(oldIndex)
        // A new bill needs the right to make that kind of bill; changing one needs the right to edit that bill.
        val actor = policy()
        val allowed = maySave(old, e, actor)
        refuse(allowed, "save ${e.type}")?.let {
            return it
        }
        if (old == null && actor.userId.isNotEmpty() && e.createdById != actor.userId) {
            return deny("Staff identity does not match the signed-in user")
        }
        if (e.type.isOldDue) {
            oldBillIssue(e, state.entries.filter { it.id != e.id })?.let { return deny(it) }
        }
        val isNew = old == null
        val current = caughtUp(e)
        val toSave = if (current.number == 0) numbered(current) else current
        val saved = withHsn(toSave)
        if (oldIndex < 0) state.entries.add(saved) else state.entries[oldIndex] = saved
        val changedEntries = ArrayList<Entry>(2).apply { add(saved) }
        if (isNew) {
            audit.log("add", toSave, describe.added(toSave))
        } else if (old != toSave) {
            audit.log("edit", toSave, describe.changed(old, toSave), old)
        }
        // A sale made from a delivery challan: the challan stops counting stock so it isn't deducted twice.
        billLinkedChallan(e, isNew)?.let(changedEntries::add)
        if (saveEntry == null) save() else saveEntry.invoke(entryBase, changedEntries)
        return SaveResult.Ok
    }

    /** Whether the signed-in person may add [e], a new bill signed by them ([save]'s rules, without a refusal). */
    fun mayAdd(e: Entry): Boolean {
        val actor = policy()
        return actor.canCreate(e.type) && (actor.userId.isEmpty() || e.createdById == actor.userId)
    }

    /**
     * Adds [bills] (new ones this person may add: [mayAdd]) with [settings] in one write, so the two can't be saved
     * without each other, and many bills at once take about as long as one. Returns them as saved, numbered.
     */
    fun addAll(bills: List<Entry>, settings: Settings): List<Entry> {
        val base = state.entries.toList()
        val next = HashMap<String, Int>()
        val saved = bills.map { bill ->
            val series = seriesFor(bill.type, bill.date, bill.proforma)
            val key = series.ifEmpty { bill.type.prefix }
            val number = next[key] ?: nextIn(key)
            next[key] = number + 1
            withHsn(caughtUp(bill).copy(series = series, number = number))
        }
        state.entries.addAll(saved)
        state.settings = settings
        saved.forEach { audit.log("add", it, describe.added(it)) }
        if (saveEntry == null) save() else saveEntry.invoke(base, saved)
        return saved
    }

    private fun billLinkedChallan(e: Entry, isNew: Boolean): Entry? {
        if (!isNew || e.type != EntryType.SALE || e.linkId == null) return null
        val idx = state.entries.toList().indexOfFirst {
            it.id == e.linkId && it.type == EntryType.DELIVERY_CHALLAN
        }
        if (idx < 0) return null
        return state.entries[idx].copy(type = EntryType.CHALLAN_BILLED).also { state.entries[idx] = it }
    }

    /** Save a reviewed file in one shop write; a bad row cannot leave a half-imported file. */
    fun saveOldBills(bills: List<Entry>): SaveResult {
        if (bills.isEmpty()) return deny("No old bills to import")
        if (bills.any { !it.type.isOldDue || !policy().canCreate(it.type) }) return deny("Not allowed")
        reviewOldBills(bills)?.let { return deny(it) }
        bills.forEach { bill ->
            val saved = numbered(bill)
            state.entries.add(saved)
            audit.log("add", saved, describe.added(saved))
        }
        save()
        return SaveResult.Ok
    }

    private fun reviewOldBills(bills: List<Entry>): String? {
        val staged = state.entries.toMutableList()
        for (e in bills) {
            if (staged.any { it.id == e.id }) return "Duplicate old bill identity"
            oldBillIssue(e, staged)?.let { return it }
            staged.add(e)
        }
        return null
    }

    private fun oldBillIssue(e: Entry, others: List<Entry>): String? {
        val party = state.parties.firstOrNull { it.id == e.partyId }
            ?: return "Choose a party for the old bill"
        val expected = if (party.type == PartyType.SUPPLIER) EntryType.OLD_PAYABLE else EntryType.OLD_RECEIVABLE
        val related = others.filter { it.type.isOldDue && it.partyId == party.id }
        val duplicate = related.any { it.oldBillRef.trim().equals(e.oldBillRef.trim(), ignoreCase = true) }
        val debtSign = if (party.type == PartyType.SUPPLIER) {
            party.openingBalance < Paise.ZERO
        } else {
            party.openingBalance > Paise.ZERO
        }
        val applied = related.sumOf { it.openingApplied.v } + e.openingApplied.v
        return when {
            e.type != expected || invalidOldBillFields(e) -> "Check the old bill amount and party"
            duplicate -> "This old bill number already exists for the party"
            e.openingApplied > Paise.ZERO && !debtSign -> "Opening balance has the wrong sign for this party"
            applied > kotlin.math.abs(party.openingBalance.v) -> "Old bills exceed opening balance"
            else -> null
        }
    }

    private fun invalidOldBillFields(e: Entry): Boolean {
        val amount = e.oldDueAmount <= Paise.ZERO || e.openingApplied < Paise.ZERO ||
            e.openingApplied > e.oldDueAmount
        val content = e.oldBillRef.isBlank() || e.lines.isNotEmpty() || e.paid != Paise.ZERO
        val dates = e.date > System.currentTimeMillis() || e.dueDate < e.date
        val extras = e.discount != Paise.ZERO || e.charges != Paise.ZERO || e.roundOff != Paise.ZERO
        return listOf(amount, content, dates, extras).any { it }
    }

    private fun maySave(old: Entry?, next: Entry, actor: AccessPolicy): Boolean = if (old == null) {
        actor.canCreate(next.type)
    } else {
        actor.canEdit(old) && actor.canCreate(next.type) && old.type == next.type &&
            old.createdBy == next.createdBy && old.createdById == next.createdById
    }

    /**
     * Two phones that both made a bill before syncing both used the next free number (two "S-5").
     * After a merge the bill made first keeps the number and the later one takes the next free number.
     * The choice depends only on the bills themselves, so every phone picks the same one, and the renumbered
     * bill travels to the other phones as a normal edit. Returns how many bills were renumbered.
     */
    fun renumberDuplicates(): Int {
        val entries = state.entries
        val seen = HashSet<Pair<String, Int>>()
        if (entries.none { it.number > 0 && !seen.add(it.seriesKey to it.number) }) return 0
        val firstMade = compareBy<Entry>({ it.createdAt }, { it.id })
        val later = entries.filter { it.number > 0 }.groupBy { it.seriesKey to it.number }.values
            .flatMap { it.sortedWith(firstMade).drop(1) }.sortedWith(firstMade)
        val next = HashMap<String, Int>()
        later.forEach { e ->
            val n = next[e.seriesKey] ?: nextIn(e.seriesKey)
            next[e.seriesKey] = n + 1
            val idx = entries.indexOfFirst { it.id == e.id }
            if (idx < 0) return@forEach
            val renumbered = e.copy(number = n)
            entries[idx] = renumbered
            audit.log(
                "edit",
                renumbered,
                "${e.numberStr} is now ${renumbered.numberStr}: another phone used the same number",
                e,
            )
        }
        return later.size
    }

    /**
     * Moves stock from the entry's store to [Entry.otherStoreId]. Items are matched by
     * name in the destination store and created there if missing.
     */
    fun saveTransfer(out: Entry): SaveResult {
        transferRefusal(out)?.let { return it }
        val toStore = out.otherStoreId ?: return nothingMoved()
        val items = state.items
        val inLines = out.lines.mapNotNull { line ->
            val src = items.firstOrNull { it.id == line.itemId } ?: return@mapNotNull null
            val dest = items.firstOrNull { it.storeId == toStore && it.name.equals(src.name, true) }
                ?: src.copy(id = newId(), storeId = toStore, openingStock = 0.0, createdAt = System.currentTimeMillis())
                    .also { items.add(it) }
            line.copy(itemId = dest.id)
        }
        if (inLines.isEmpty()) return nothingMoved()
        // Only the lines that could be received leave the source store, so both halves always carry the same goods.
        val outE = numbered(
            out.copy(type = EntryType.TRANSFER_OUT, lines = out.lines.filter { l -> items.any { it.id == l.itemId } }),
        )
        val inE = Entry(
            type = EntryType.TRANSFER_IN,
            storeId = toStore,
            date = out.date,
            lines = inLines,
            remark = out.remark,
            linkId = outE.id,
            otherStoreId = out.storeId,
            createdBy = outE.createdBy,
            createdById = outE.createdById,
        ).let(::numbered)
        state.entries.add(withHsn(outE.copy(linkId = inE.id)))
        state.entries.add(withHsn(inE))
        save()
        return SaveResult.Ok
    }

    /** Why [out] can't be saved as a stock transfer, or null if it can. */
    private fun transferRefusal(out: Entry): SaveResult.Denied? {
        val actor = policy()
        val toStore = out.otherStoreId
        val allowed = actor.canCreate(EntryType.TRANSFER_OUT) && actor.canCreate(EntryType.TRANSFER_IN)
        return refuse(allowed, "stock transfer")
            ?: when {
                state.entries.any { it.id == out.id } -> deny("An existing transfer cannot be added again")

                actor.userId.isNotEmpty() && out.createdById != actor.userId ->
                    deny("Staff identity does not match the signed-in user")

                toStore == null || toStore == out.storeId || state.stores.none { it.id == toStore } -> nothingMoved()

                else -> null
            }
    }

    private fun nothingMoved() = deny(t("Nothing was transferred: the other store or the items no longer exist"))

    /** Deletes an entry (both halves of a transfer); it goes to the recycle bin through the activity log. */
    fun delete(id: String): SaveResult {
        refuse(policy().canDelete, "delete entry")?.let { return it }
        state.bankLines.mapInPlace { if (it.entryId == id) it.copy(entryId = null, auto = false) else it }
        val e = state.entries.firstOrNull { it.id == id } ?: return deny(t("This entry no longer exists"))
        audit.log("delete", e, describe.deleted(e), e)
        if (e.type.isTransfer) {
            state.entries.firstOrNull { it.id == e.linkId }?.let {
                audit.log("delete", it, "${it.numberStr} deleted (other half of transfer)", it)
            }
        }
        state.entries.removeAll { it.id == id || (e.type.isTransfer && it.id == e.linkId) }
        // Deleting the sale of a billed challan puts the challan back to unbilled.
        val idx = state.entries.indexOfFirst { it.id == e.linkId && it.type == EntryType.CHALLAN_BILLED }
        if (idx >= 0 && e.type == EntryType.SALE) {
            state.entries[idx] = state.entries[idx].copy(type = EntryType.DELIVERY_CHALLAN)
        }
        save()
        return SaveResult.Ok
    }

    /**
     * Makes [qty] units of [item] from its bill of materials: a Stock Out of the raw materials and a Stock In of the
     * finished item at the raw materials' average cost. Returns the Stock In entry.
     */
    fun produce(item: Item, qty: Double, date: Long = System.currentTimeMillis(), remark: String = ""): Entry? {
        if (item.bom.isEmpty() || qty <= 0) return null
        val actor = policy()
        if (refuse(actor.canCreate(EntryType.STOCK_IN) && actor.canCreate(EntryType.STOCK_OUT), "production") != null) {
            return null
        }
        // Every raw material must still be there: making the item from only some of them would be wrong stock.
        if (item.bom.any { b -> state.items.none { it.id == b.itemId } }) return null
        val avg = avgCost()
        val raw = item.bom.mapNotNull { b ->
            state.items.firstOrNull { it.id == b.itemId }?.let { r ->
                EntryLine(r.id, r.name, b.qty * qty, avg[r.id] ?: r.purchasePrice, 0.0, r.unit)
            }
        }
        val cost = raw.sumOf { it.amount.rupees() } / qty
        val note = if (remark.isNotBlank()) " · $remark" else ""
        val outE = Entry(
            type = EntryType.STOCK_OUT,
            storeId = item.storeId,
            date = date,
            lines = raw,
            remark = "Used to make ${qty.q()} ${item.unit} ${item.name}$note",
            createdBy = actor.userName,
            createdById = actor.userId,
        ).let(::numbered)
        val inE = Entry(
            type = EntryType.STOCK_IN,
            storeId = item.storeId,
            date = date,
            lines = listOf(EntryLine(item.id, item.name, qty, cost, 0.0, item.unit)),
            remark = "Production$note",
            linkId = outE.id,
            createdBy = actor.userName,
            createdById = actor.userId,
        ).let(::numbered)
        state.entries.add(withHsn(outE.copy(linkId = inE.id)))
        state.entries.add(withHsn(inE))
        audit.log("add", inE, "Production: ${qty.q()} ${item.unit} ${item.name}")
        save()
        return inE
    }

    /**
     * Stock-taking: makes the app's stock match what was counted. [counted] is item id -> quantity found, [stock] the
     * app's stock now. What was found over the app's stock goes in as one Stock In, what was missing goes out as one
     * Stock Out, both at average cost (so the stock value and average cost stay right) and noted [note]. Items not
     * counted, counted as they are, or tracked by batch or serial number (adjusted on the item's page) are left alone.
     * Returns the bills made (none when nothing differs), or null when this user may not adjust stock.
     */
    fun applyCount(
        counted: Map<String, Double>,
        stock: Map<String, Double>,
        date: Long = System.currentTimeMillis(),
        note: String = "",
    ): List<Entry>? {
        val actor = policy()
        val allowed = actor.canCreate(EntryType.STOCK_IN) && actor.canCreate(EntryType.STOCK_OUT)
        if (refuse(allowed, "stock count") != null) return null
        val avg = avgCost()
        val byId = state.items.associateBy { it.id }
        val changes = counted.mapNotNull { (id, found) ->
            val item = byId[id]?.takeIf { !it.trackBatch && !it.trackSerial } ?: return@mapNotNull null
            val diff = found - (stock[id] ?: 0.0)
            if (kotlin.math.abs(diff) < 1e-9) null else item to diff
        }
        val bills = changes.groupBy { (item, diff) -> item.storeId to (diff > 0) }.map { (key, list) ->
            val (storeId, more) = key
            Entry(
                type = if (more) EntryType.STOCK_IN else EntryType.STOCK_OUT,
                storeId = storeId,
                date = date,
                lines = list.sortedBy { it.first.name.lowercase() }.map { (item, diff) ->
                    val cost = avg[item.id] ?: item.purchasePrice
                    EntryLine(item.id, item.name, kotlin.math.abs(diff), cost, 0.0, item.unit)
                },
                remark = "Stock count" + if (note.isNotBlank()) " · $note" else "",
                createdBy = actor.userName,
                createdById = actor.userId,
            )
        }
        if (bills.isEmpty()) return emptyList()
        // Numbered one at a time as each is added: counts in two stores never get the same number.
        val made = bills.map { b -> numbered(b).also { state.entries.add(it) } }
        made.forEach { e ->
            val what = if (e.type == EntryType.STOCK_IN) "found over the stock" else "missing"
            audit.log("add", e, "Stock count: ${e.lines.size} item(s) $what")
        }
        save()
        return made
    }
}
