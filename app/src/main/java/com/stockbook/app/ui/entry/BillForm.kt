package com.stockbook.app.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.util.*

// The bill being made: where it starts from, what has been typed, and saving it.

/**
 * Where a new or edited bill starts from: the bill being edited, a bill it returns or converts ([madeFrom]), a bill
 * put on hold or copied ([copyOf]), or a bank statement line.
 */
internal class BillStart(
    shop: ShopQueries,
    typeName: String,
    editId: String,
    fromId: String,
    bankLineId: String,
    copyId: String,
    heldId: String,
) {
    val editing: Entry? = shop.entry(editId)

    /** The bill this one is being made from (a return, or an order made into a bill): it starts like that bill. */
    val madeFrom: Entry? = shop.entry(fromId)

    // A bill put on hold (B4), picked up again: filled in exactly as it was held, dated today; a line held before its
    // item's unit was corrected (F8) is put in the corrected unit.
    val held: Entry? = if (editId.isBlank()) {
        HeldBills.get(shop.settings, heldId)?.let { h -> UnitFix.catchUp(h, shop.items.associateBy { it.id }) ?: h }
    } else {
        null
    }

    // A copy of a bill: a new bill, dated today with the next number, filled in like that one but not linked to it.
    val copyOf: Entry? = held ?: if (editId.isBlank()) shop.entry(copyId) else null

    /**
     * The bill this one is linked to and checked against (what is left to return, an order made into a bill):
     * [madeFrom], or for a held bill the one it was made from before it was put on hold.
     */
    val source: Entry? = madeFrom ?: held?.linkId?.let { shop.entry(it) }

    /** A payment made from a bill ("Receive payment" on its page): what is still due on that bill. */
    val dueOnBill: Double? = madeFrom?.takeIf { editing == null }?.let { bill ->
        shop.party(bill.partyId)?.let { p -> shop.outstandingBills(p).firstOrNull { it.first.id == bill.id }?.second }
    }

    // "PROFORMA" opens a quotation sent as a proforma invoice (numbered PI-).
    val proforma: Boolean = editing?.proforma ?: copyOf?.proforma ?: (typeName == "PROFORMA")
    val type: EntryType = editing?.type ?: if (typeName == "PROFORMA") {
        EntryType.QUOTATION
    } else {
        runCatching { EntryType.valueOf(typeName) }.getOrDefault(EntryType.SALE)
    }

    // Returning items from a saved bill (B7): it starts with what is left to return on that bill.
    val returning: Boolean = source != null && Returns.kindFor(source.type) == type
    val storeId: String = editing?.storeId ?: shop.storeId

    // Creating an entry for an unmatched bank statement line: date, amount, account and narration come from the line.
    val bankLine: BankLine? = shop.bankLines.firstOrNull { it.id == bankLineId }

    /** "New Sale", "Edit Proforma Invoice", "New Stock Transfer". */
    fun title(): String {
        val kind = when {
            type == EntryType.TRANSFER_OUT -> t("Stock Transfer")
            proforma -> t("Proforma Invoice")
            else -> type.label
        }
        return t(if (editing != null) "Edit {0}" else "New {0}", kind)
    }
}

/** Everything typed on the bill being made, starting from [start] (or the party / item / money preset given). */
internal class BillForm(
    private val shop: ShopQueries,
    private val start: BillStart,
    partyId: String,
    itemId: String,
    preset: MoneyPreset,
) {
    private val editing = start.editing
    private val copyOf = start.copyOf
    private val bankLine = start.bankLine
    val type = start.type
    val storeId = start.storeId
    val isEditing = editing != null
    val editingId: String? = editing?.id

    // A bill made from another starts with its items, discount and charges; a payment made from a bill only with its
    // party and what is still due on it.
    private val itemsFrom = start.madeFrom?.takeIf { !type.noItems }

    var reverseCharge by mutableStateOf(editing?.reverseCharge ?: copyOf?.reverseCharge ?: false)

    /** F6: TDS and TCS on a sale or purchase, as typed. A copy starts without them: they depend on its amounts. */
    var tdsTxt by mutableStateOf(editing?.tds?.rupees()?.field() ?: "")
    var tcsTxt by mutableStateOf(editing?.tcs?.rupees()?.field() ?: "")

    /**
     * The bill offers TDS and TCS: a sale or purchase in a shop that has them on, or a bill that already has them
     * (so turning the setting off never drops what a saved bill holds).
     */
    val showAtSource: Boolean = (type == EntryType.SALE || type == EntryType.PURCHASE) &&
        (shop.settings.taxAtSource || editing?.tds?.isPositive == true || editing?.tcs?.isPositive == true)
    var party by mutableStateOf(
        editing?.partyId ?: start.madeFrom?.partyId ?: copyOf?.partyId ?: partyId.ifBlank {
            null
        },
    )
    var date by mutableLongStateOf(editing?.date ?: bankLine?.date ?: System.currentTimeMillis())
    var discount by mutableStateOf(startDiscount().field())

    /** A new return made from a bill takes the bill's discount for the lines being returned, until one is typed. */
    var discountTyped by mutableStateOf(!start.returning || itemsFrom == null || editing != null)
    var charges by mutableStateOf(
        (editing?.charges ?: itemsFrom?.takeIf { !start.returning }?.charges ?: copyOf?.charges)?.rupees()?.field()
            ?: 0.0.field(),
    )
    var paid by mutableStateOf(startPaid().field())
    var paidTouched by mutableStateOf(
        editing != null || bankLine != null || start.held != null || copyOf?.type?.noItems == true,
    )
    var mode by mutableStateOf((editing ?: copyOf)?.mode?.takeIf { it != "Cash" } ?: "UPI")
    var account by mutableStateOf(startAccount(preset))
    var paymentChoice by mutableStateOf(startPaymentChoice())
    var paymentChoiceTouched by mutableStateOf(editing != null)
    var toAccount by mutableStateOf(
        editing?.toAccountId ?: copyOf?.toAccountId ?: bankLine?.let {
            if (it.amount.isPositive) it.accountId else CASH_ACCOUNT
        } ?: preset.toAccount.ifBlank { null } ?: BANK_ACCOUNT,
    )
    var category by mutableStateOf(editing?.category ?: copyOf?.category ?: preset.category.ifBlank { null } ?: "")
    var remark by mutableStateOf(
        editing?.remark ?: start.madeFrom?.let { "Against ${it.numberStr}" } ?: copyOf?.remark
            ?: bankLine?.desc?.take(120) ?: "",
    )
    var toStore by mutableStateOf(shop.stores.firstOrNull { it.id != start.storeId }?.id)
    val lines = mutableStateListOf<LineState>().apply {
        val init = editing?.lines
            ?: itemsFrom?.let { if (start.returning) Returns.startLines(shop.entries, it) else it.lines }
            ?: copyOf?.lines
        init?.forEach { l -> shop.item(l.itemId)?.let { add(savedLine(it, l)) } }
        if (init == null) shop.item(itemId)?.let { add(newLine(shop, it, 1.0, type, shop.party(party))) }
    }
    var pointsTxt by mutableStateOf((editing?.pointsUsed ?: 0.0).field())
    var vehicleNo by mutableStateOf(editing?.vehicleNo ?: "")
    var distance by mutableStateOf(editing?.distanceKm?.takeIf { it > 0 }?.toString() ?: "")
    var transporter by mutableStateOf(editing?.transporter ?: "")
    var lrNo by mutableStateOf(editing?.lrNo ?: "")
    var showTransport by mutableStateOf(false)

    // The owner's own bill fields (Settings → Custom fields), e.g. PO number.
    var billFields by mutableStateOf(editing?.fields ?: copyOf?.fields ?: emptyMap())

    // Photos kept with the bill (a copy starts without the old bill's photos).
    var photos by mutableStateOf(editing?.attachments ?: emptyList())

    private val pointValue: Double get() = shop.settings.pointValue.takeIf { it > 0 } ?: 1.0

    private fun startDiscount(): Double = editing?.let { it.discount.rupees() - it.pointsUsed * pointValue }
        ?: itemsFrom?.let { bill ->
            if (start.returning) {
                Returns.discountShare(bill, Returns.startLines(shop.entries, bill))
            } else {
                bill.discount.rupees()
            }
        }
        ?: copyOf?.let { it.discount.rupees() - it.pointsUsed * pointValue }
        ?: 0.0

    private fun startPaid(): Double = editing?.paid?.rupees()
        ?: bankLine?.amount?.let { kotlin.math.abs(it.rupees()) }
        ?: (start.held ?: copyOf?.takeIf { it.type.noItems })?.paid?.rupees()
        ?: start.dueOnBill?.takeIf { type.noItems }
        ?: 0.0

    private fun startAccount(preset: MoneyPreset): String = editing?.accountId
        ?: copyOf?.accountId
        ?: bankLine?.let { if (type == EntryType.CONTRA && it.amount.isPositive) CASH_ACCOUNT else it.accountId }
        ?: preset.account.ifBlank { null }
        ?: CASH_ACCOUNT

    private fun startPaymentChoice(): String = when {
        editing?.paid?.isZero == true && editing.partyId != null -> "Credit"
        editing?.accountId == CASH_ACCOUNT -> "Cash"
        editing?.mode == "Card" -> "Card"
        editing != null -> "UPI"
        party != null -> "Credit"
        else -> "Cash"
    }

    val partyObj: Party? get() = shop.party(party)
    val isCashAccount: Boolean get() = shop.account(account)?.type != AccountType.BANK
    val pointsAvail: Double get() = if (type == EntryType.SALE) shop.points(partyObj, editing) else 0.0
    val pointsUsed: Double get() = num(pointsTxt).coerceIn(0.0, pointsAvail)

    /** Points used, in money. */
    val pointsWorth: Double get() = pointsUsed * pointValue

    /** An edited bill keeps its due date; a sale to a party with credit days is due that many days after its date. */
    val dueDate: Long get() {
        val p = partyObj
        return when {
            editing != null && editing.dueDate > 0 && editing.date == date -> editing.dueDate
            type == EntryType.SALE && p != null && p.creditDays > 0 -> date + p.creditDays * 86_400_000L
            else -> 0L
        }
    }

    /** The bill as typed so far, with the id [id] and made by [userName] / [userId] when it is new. */
    fun draft(id: String, userName: String, userId: String): Entry = rounded(
        Entry(
            id = id, type = type, number = editing?.number ?: 0, series = editing?.series ?: "",
            storeId = start.storeId, partyId = party,
            date = date,
            lines = billLines(),
            discount = Paise.of(num(discount) + pointsWorth),
            charges = Paise.of(num(charges)),
            paid = Paise.of(num(paid)), mode = if (isCashAccount) "Cash" else mode, remark = remark.trim(),
            linkId = editing?.linkId ?: start.source?.id,
            otherStoreId = if (type == EntryType.TRANSFER_OUT) toStore else editing?.otherStoreId,
            createdAt = editing?.createdAt ?: System.currentTimeMillis(),
            accountId = account, toAccountId = if (type == EntryType.CONTRA) toAccount else null,
            category = if (type.usesCategory) category.trim().ifBlank { "Other" } else "",
            igst = shop.isInterState(partyObj), dueDate = dueDate,
            createdBy = editing?.createdBy ?: userName,
            createdById = editing?.createdById ?: userId,
            pointsUsed = pointsUsed, vehicleNo = vehicleNo.trim().uppercase(), distanceKm = distance.toIntOrNull() ?: 0,
            transporter = transporter.trim(), lrNo = lrNo.trim().uppercase(),
            fields = billFields.mapValues { it.value.trim() }.filterValues { it.isNotEmpty() },
            proforma = start.proforma && type == EntryType.QUOTATION,
            reverseCharge = reverseCharge && type == EntryType.PURCHASE,
            attachments = photos,
            tds = typedTds(),
            tcs = typedTcs(),
        ),
    )

    /** F6: TDS is kept back by or from a known party, so a bill without one has none. */
    private fun typedTds(): Paise =
        Paise.of(num(tdsTxt)).takeIf { showAtSource && party != null && it.isPositive } ?: Paise.ZERO

    /** F6: TCS is on the bill itself, party or not. */
    private fun typedTcs(): Paise = Paise.of(num(tcsTxt)).takeIf { showAtSource && it.isPositive } ?: Paise.ZERO

    /** The lines as saved; a line with no quantity is left out. */
    private fun billLines(): List<EntryLine> = if (type.noItems) {
        emptyList()
    } else {
        lines.mapNotNull { ls -> shop.item(ls.itemId)?.let(ls::toEntryLine) }.filter { it.qty > 0 }
    }

    /** Round the grand total to the nearest rupee (bills, not stock vouchers). */
    private fun rounded(d: Entry): Entry {
        val stockVoucher = type.isTransfer || type == EntryType.STOCK_IN || type == EntryType.STOCK_OUT
        if (!shop.settings.roundOff || stockVoucher || type.noItems) return d
        return d.copy(roundOff = Paise.of(kotlin.math.round(d.rawTotal.rupees()) - d.rawTotal.rupees()))
    }

    /** On a new return: the discount follows the lines being returned (see [Returns.discountShare]). */
    fun followReturnDiscount(lines: List<EntryLine>) {
        val bill = itemsFrom
        if (discountTyped || bill == null) return
        discount = Returns.discountShare(bill, lines).field()
    }

    /**
     * For cash sales without a party the full amount is considered received; a credit sale starts with nothing
     * received. Only until the owner chooses how it is paid or types the amount.
     */
    fun fillPaid(billTotal: Paise) {
        if (type == EntryType.SALE && !paymentChoiceTouched) {
            paymentChoice = if (party == null) "Cash" else "Credit"
        }
        if (!type.tracksPayment || paidTouched) return
        // Always a dot as the decimal mark: on a phone set to a comma-decimal language "12,50" would read back as 1250.
        paid = if (party == null || (type == EntryType.SALE && paymentChoice != "Credit")) {
            billTotal.takeIf { it > Paise.ZERO }?.let { "%.2f".format(java.util.Locale.US, it.rupees()) } ?: ""
        } else {
            ""
        }
    }

    /** Cash, UPI / Card (into [upiAccount]) or Credit; true when credit was chosen and a party is still needed. */
    fun choosePayment(chosen: String, upiAccount: String): Boolean {
        paymentChoice = chosen
        paymentChoiceTouched = true
        when (chosen) {
            "Cash" -> {
                account = CASH_ACCOUNT
                mode = "Cash"
                paidTouched = false
            }

            "UPI", "Card" -> {
                account = upiAccount
                mode = chosen
                paidTouched = false
            }

            else -> {
                account = CASH_ACCOUNT
                mode = "Cash"
                paid = ""
                paidTouched = true
                return party == null
            }
        }
        return false
    }

    /** Adds [qty] of [found] (one more line, or more on the line it already has); the quantity now on the bill. */
    fun addScanned(found: Item, qty: Double): Double {
        val line = lines.firstOrNull { it.itemId == found.id && !it.useSec }
        if (line != null) {
            line.qty = (num(line.qty) + qty).exact()
        } else {
            lines.add(newLine(shop, found, qty, type, partyObj))
        }
        return lines.filter { it.itemId == found.id && !it.useSec }.sumOf { num(it.qty) }
    }

    /** One tap on a "Most used" item: a line of 1. */
    fun addOne(i: Item) {
        lines.add(newLine(shop, i, 1.0, type, partyObj))
    }

    /** Items chosen in the picker: more on a line the item already has (not for batches), else a new folded line. */
    fun addPicked(picked: List<PickedItem>) {
        picked.forEach { p ->
            val existing = lines.firstOrNull { l -> l.itemId == p.item.id }
            if (existing != null && !p.item.trackBatch) {
                existing.qty = (num(existing.qty) + p.qty).q()
                p.price?.let { existing.price = it.exact() }
            } else {
                lines.add(
                    newLine(shop, p.item, p.qty, type, partyObj, p.price).also {
                        // Only a finished line folds; one still missing something stays open until Done.
                        it.short = !needsInput(p.item, it, type)
                        it.foldable = true
                    },
                )
            }
        }
    }
}

/** This line as saved on the bill: quantity and price in the item's main unit, the price before tax. */
private fun LineState.toEntryLine(item: Item): EntryLine {
    val sec = useSec && item.hasSecUnit
    val typed = if (sec) num(price) * item.conversion else num(price)
    val taxed = incl && gst + cess > 0
    val freeQty = num(free).coerceAtLeast(0.0)
    return EntryLine(
        item.id, item.name,
        if (sec) num(qty) / item.conversion else num(qty),
        if (taxed) typed / (1 + (gst + cess) / 100) else typed, gst, item.unit, num(disc).coerceIn(0.0, 100.0),
        if (item.trackBatch) batch.trim() else "", if (item.trackBatch) expiry else 0L,
        cess,
        if (item.trackSerial) {
            serials.split(',', '\n').map {
                it.trim()
            }.filter { it.isNotEmpty() }.joinToString(", ")
        } else {
            ""
        },
        if (sec) freeQty / item.conversion else freeQty,
        incl = if (taxed) typed else 0.0,
    )
}

/**
 * Saving the bill: the checks that stop it or ask first (credit limit, low stock, unusual prices), then the save.
 * A question on screen remembers whether "Save & View" was tapped.
 */
internal class BillSave(
    private val ctx: Context,
    private val nav: NavController,
    private val vm: EntryEditViewModel,
    private val start: BillStart,
    private val heldId: String,
    private val haptics: Haptics,
) {
    var saving by mutableStateOf(false)
        private set
    var confirmCredit by mutableStateOf<Double?>(null)
    var confirmNeg by mutableStateOf<List<String>?>(null)
    var confirmWarnings by mutableStateOf<List<String>?>(null)
    var viewAfterSave = false
        private set

    /** Checks [draft]; [creditOk] once the owner has agreed to go over the party's credit limit. */
    fun trySave(view: Boolean, draft: Entry, form: BillForm, creditOk: Boolean = false) {
        viewAfterSave = view
        val problem = if (start.type == EntryType.SALE && form.paymentChoice == "Credit" && form.party == null) {
            t("Select party for credit")
        } else {
            missingRequired(vm.shop.settings.fieldsOf(FieldKind.BILL), form.billFields).firstOrNull()
                ?.let { t("Fill in {0}", it) }
        }
        if (problem != null) {
            toast(ctx, problem)
            return
        }
        val asked = BillRules.Asked(typedDiscount = num(form.discount), creditAgreed = creditOk, isOwner = vm.isOwner)
        when (val r = BillRules.check(vm.shop, vm.shop.settings, draft, start.editing, start.source, asked)) {
            is BillRules.Result.Stop -> toast(ctx, r.message)
            is BillRules.Result.AskCredit -> confirmCredit = r.over
            is BillRules.Result.AskStock -> confirmNeg = r.short
            BillRules.Result.Ok -> checkWarnings(view, draft)
        }
    }

    /** Unusual prices or amounts are shown first; otherwise the bill is saved. */
    fun checkWarnings(view: Boolean, draft: Entry) {
        val warnings = BillWarnings.find(vm.shop, draft, start.editing, vm.canSeeCost)
        if (warnings.isNotEmpty()) {
            viewAfterSave = view
            confirmWarnings = warnings
        } else {
            perform(view, draft)
        }
    }

    fun perform(view: Boolean, draft: Entry) {
        if (saving) return
        saving = true
        val before = vm.shop.stockMap()
        val transfer = start.type == EntryType.TRANSFER_OUT && start.editing == null
        // Refused (the reason is shown on screen): stay on the bill so nothing typed is lost.
        if (!vm.save(draft, transfer)) {
            saving = false
            return
        }
        haptics.confirm() // A3: a confirm pulse; a refused save buzzes from RefusalNotice instead
        val app = ctx.container
        if (heldId.isNotBlank()) HeldBills.release(app.settings, heldId)
        if (start.type == EntryType.SALE && start.editing == null && vm.shop.settings.shopKind == "grocery") {
            app.settings.update { it.copy(firstSaleGuideDone = true) }
        }
        val saved = if (transfer) null else draft.id
        notifyLowStock(vm.shop, ctx, before)
        start.bankLine?.let { if (saved != null) vm.matchBankLine(it.id, saved) }
        nav.back()
        // The bill opening says it was saved; a message on top of it only covered the shop's name and GSTIN.
        if (view && saved != null) nav.navigate(Routes.savedBill(saved)) else toast(ctx, t("Saved successfully"))
    }

    /** Hold (B4): sets this half-made bill aside to serve another customer; it waits in Entries. */
    fun hold(draft: Entry, newEntryId: String) {
        val asHeld = draft.copy(id = heldId.ifBlank { newEntryId })
        if (HeldBills.hold(ctx.container.settings, asHeld)) {
            toast(ctx, t("Bill put on hold. Pick it up again in Entries."))
            nav.back()
        } else {
            toast(ctx, t("Up to {0} bills can be on hold", HeldBills.MAX))
        }
    }
}
