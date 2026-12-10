package com.stockbook.app.ui

import androidx.lifecycle.ViewModel
import com.stockbook.app.data.BankLine
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.Returns
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.Settings
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.repo.EntryRepository
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.util.dateStr
import com.stockbook.app.util.inEnglish
import com.stockbook.app.util.moneyAbs
import com.stockbook.app.util.t
import com.stockbook.app.util.upiLink

/** Everything the bill screen shows besides the bill's own fields, already looked up. */
data class EntryUiState(
    val entry: Entry,
    val party: Party?,
    val settings: Settings,
    val storeName: String,
    /** The other store of a stock transfer, or null. */
    val otherStoreName: String?,
    /** The order / challan this bill was made from (not for transfers), or null. */
    val linked: Entry?,
    /** The party's balance after everything, or null without a party. */
    val partyBalance: Double?,
    /** Previous balance and total due shown on the bill ([ShopQueries.billBalance]), or null. */
    val billBalance: com.stockbook.app.data.ledger.BillBalance? = null,
    /** The bank statement line matched to this bill, and its account's name. */
    val bankLine: BankLine?,
    val bankAccountName: String?,
    val canEdit: Boolean,
    val canDelete: Boolean,

    /** A new bill can be made from this one ("Make a copy"). */
    val canCopy: Boolean,
    /** An order or challan that may be turned into a bill: the bill type to make, else null. */
    val convertTo: EntryType?,
    /** What is still unpaid on this bill (oldest bills are settled first), 0 when paid or not a credit bill. */
    val stillDue: Double = 0.0,
    /** Of what this bill left due, how much was paid or settled by a return since ([ShopQueries.paidLater]). */
    val paidLater: Double = 0.0,
    /** The payment that settles it (Payment In for sales, Payment Out for purchases), if this user may make it. */
    val settleWith: EntryType? = null,
    /** The return this bill's items can be taken back with (B7), if this user may make it and anything is left. */
    val returnAs: EntryType? = null,
    /** A purchase-side bill seen by a role that can't see cost: quantities only ([AccessPolicy.hidesAmounts]). */
    val amountsHidden: Boolean = false,
) {
    val printerSet: Boolean get() = settings.printerAddress.isNotBlank()
}

/** One bill on screen: its lookups, who may edit, delete or convert it, and deleting it. */
class EntryViewModel(
    /** The shop, for the bill's PDF, receipt and UPI link. */
    val shop: ShopQueries,
    private val entries: EntryRepository,
    private val policy: () -> AccessPolicy,
    private val id: String,
) : ViewModel() {
    /** Null once the bill is gone (deleted here or on another phone). */
    val state: EntryUiState?
        get() {
            val e = shop.entry(id) ?: return null
            val party = shop.party(e.partyId)
            val p = policy()
            val target = if (e.type == EntryType.PURCHASE_ORDER) EntryType.PURCHASE else EntryType.SALE
            val bank = shop.bankLines.firstOrNull { it.entryId == e.id }
            // A staff phone gets these entries with their amounts at 0, so anything worked out from them is left out.
            val hidden = p.hidesAmounts(e)
            return EntryUiState(
                entry = e,
                party = party,
                settings = shop.settings,
                storeName = shop.store(e.storeId)?.name?.let(::t) ?: "",
                otherStoreName = e.otherStoreId?.let { shop.store(it)?.name?.let(::t) ?: "" },
                linked = e.linkId?.let { shop.entry(it) }?.takeIf { !e.type.isTransfer },
                partyBalance = party?.takeUnless { p.hidesBalance(it) }?.let { shop.partyBalance(it) },
                billBalance = if (hidden) null else shop.billBalance(e),
                bankLine = bank,
                bankAccountName = bank?.let { shop.account(it.accountId)?.name?.let(::t) },
                canEdit = !e.type.isTransfer && !e.type.isOldDue && p.canEdit(e),
                canDelete = p.canDelete,
                amountsHidden = hidden,
                canCopy = !e.type.isTransfer && !e.type.isOldDue &&
                    e.type != EntryType.CHALLAN_BILLED && p.canCreate(e.type),
                convertTo = target.takeIf { e.type.isOrder && p.canCreate(it) },
                stillDue = if (hidden) 0.0 else stillDue(e, party),
                paidLater = if (hidden) 0.0 else shop.paidLater(e),
                settleWith = settleWith(e).takeIf { !hidden && it != null && p.canCreate(it) },
                returnAs = Returns.kindFor(e.type)?.takeIf { p.canCreate(it) && Returns.anythingLeft(shop.entries, e) },
            )
        }

    private fun stillDue(e: Entry, party: Party?): Double {
        if (party == null || !e.type.tracksPayment) return 0.0
        return shop.outstandingBills(party).firstOrNull { it.first.id == e.id }?.second ?: 0.0
    }

    private fun settleWith(e: Entry): EntryType? = when (e.type) {
        EntryType.SALE -> EntryType.PAYMENT_IN
        EntryType.PURCHASE -> EntryType.PAYMENT_OUT
        EntryType.OLD_RECEIVABLE -> EntryType.PAYMENT_IN
        EntryType.OLD_PAYABLE -> EntryType.PAYMENT_OUT
        else -> null
    }

    /** A short WhatsApp / SMS message asking for this bill's payment. */
    fun reminderText(): String {
        val s = state ?: return ""
        val e = s.entry
        return "Hi ${s.party?.name.orEmpty()}, bill ${e.numberStr} of ${inEnglish { e.date.dateStr() }} " +
            "for ${moneyAbs(e.billTotal.rupees())}: ${moneyAbs(s.stillDue)} is still due " +
            "at ${shop.settings.businessName.ifBlank { "our shop" }}. Thank you!"
    }

    /** The customer's UPI app link for what is still due on this bill, or null (no UPI ID set, nothing due). */
    fun upiForDue(): String? {
        val s = state ?: return null
        if (s.settleWith != EntryType.PAYMENT_IN || s.stillDue <= 0.004) return null
        return upiLink(shop, s.stillDue, s.entry.numberStr)
    }

    /**
     * B6: the customer paid what is still due by scanning the bill's UPI QR. Saved as a Payment In from the party
     * into the bank account set for UPI, like "Receive payment" would. It is the shop's word that the money came:
     * the app can't see it arrive.
     */
    fun receiveByUpi(): SaveResult {
        val s = state ?: return SaveResult.Denied(t("This entry no longer exists"))
        val party = s.party
        if (party == null || s.settleWith != EntryType.PAYMENT_IN || s.stillDue <= 0.004) {
            return SaveResult.Denied(t("Nothing is due on this bill"))
        }
        val p = policy()
        return entries.save(
            Entry(
                type = EntryType.PAYMENT_IN,
                storeId = s.entry.storeId,
                partyId = party.id,
                paid = Paise.of(s.stillDue),
                accountId = upiBankAccount(shop.settings, shop.accounts),
                mode = "UPI",
                remark = "UPI for ${s.entry.numberStr}",
                // Against this bill: it is this bill the payment settles ([Totals.outstandingBills]).
                linkId = s.entry.id,
                createdBy = p.userName,
                createdById = p.userId,
            ),
        )
    }

    /** An account's name (payments, transfers), or null. */
    fun accountName(accountId: String?): String? = shop.account(accountId)?.name?.let(::t)

    /** Deletes the bill (both halves of a transfer); true if it was deleted. */
    fun delete(): Boolean = entries.delete(id).ok
}
