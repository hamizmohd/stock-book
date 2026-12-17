package com.stockbook.app.data.sync

import com.stockbook.app.data.Account
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Item
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.PartyType
import com.stockbook.app.data.PriceKind
import com.stockbook.app.data.Settings
import com.stockbook.app.data.Staff
import com.stockbook.app.data.rules.AccessPolicy
import org.json.JSONArray
import org.json.JSONObject

/**
 * What a linked staff phone may send to the owner phone and what it gets back (docs/STAFF_PHONES.md). Both work on
 * the change sets of shop sync (`{"now":…, "puts":[{"t","at","v"}], "dels":[{"t","id","at"}]}`), so the merge
 * itself is the same as between owner phones. Pure: no network, no screens, no saved state.
 */
internal object StaffLinkRules {
    /** Tables a staff phone never changes, whatever its role. */
    private val OWNER_ONLY = setOf("stores", "accounts", "staff", "bankLines", "attendance")

    /** Tables a staff phone never receives. */
    private val NEVER_SENT = setOf("bankLines", "audits", "attendance")

    /** Bills that are only about money: hidden from roles that can't see the shop's money. */
    private val MONEY_ONLY = setOf(EntryType.EXPENSE, EntryType.INCOME, EntryType.CONTRA)

    /** What [incoming] kept, and the records it refused ("table" to "id"), to undo on the staff phone. */
    class Checked(val accepted: JSONObject, val refused: List<Pair<String, String>>, val newestRefused: Long)

    /**
     * Keeps only the changes [staff]'s role may make. [existing] gives the owner phone's current copy of a record
     * (null if there is none). Bills must carry the staff member's id; an existing bill may only be changed by
     * someone allowed to edit it.
     */
    fun incoming(changes: JSONObject, staff: Staff, existing: (table: String, id: String) -> Any?): Checked {
        val policy = AccessPolicy(staff.role, staff.name, staff.id)
        val refused = ArrayList<Pair<String, String>>()
        var newest = 0L
        fun refuse(c: JSONObject, t: String, id: String) {
            refused += t to id
            newest = maxOf(newest, c.optLong("at"))
        }
        val puts = JSONArray()
        // A record without content is no change at all: left out, not refused.
        objects(changes.optJSONArray("puts")).filter { it.optJSONObject("v") != null }.forEach { c ->
            val t = c.optString("t")
            val v = c.getJSONObject("v")
            val id = v.optString("id")
            if (mayPut(t, id, v, staff, policy, existing)) {
                puts.put(keepHidden(c, policy, existing))
            } else {
                refuse(c, t, id)
            }
        }
        val dels = JSONArray()
        objects(changes.optJSONArray("dels")).forEach { c ->
            val t = c.optString("t")
            val id = c.optString("id")
            if (mayDelete(t, id, policy, existing)) dels.put(c) else refuse(c, t, id)
        }
        val accepted = JSONObject().put("now", changes.optLong("now")).put("puts", puts).put("dels", dels)
        return Checked(accepted, refused, newest)
    }

    /**
     * A supplier's opening balance is sent blank to a role that can't see cost (see [shownAs]), so a party they
     * change comes back with it blank too: the owner phone's figure is put back rather than lost.
     */
    private fun keepHidden(c: JSONObject, policy: AccessPolicy, existing: (String, String) -> Any?): JSONObject {
        if (policy.canSeeCost || c.optString("t") != "parties") return c
        val v = c.getJSONObject("v")
        val old = existing("parties", v.optString("id")) as? Party
        val supplier = v.optString("type") == PartyType.SUPPLIER.name || old?.type == PartyType.SUPPLIER
        if (!supplier) return c
        val kept = JSONObject(v.toString()).put("openingBalance", (old?.openingBalance ?: Paise.ZERO).rupees())
        return JSONObject(c.toString()).put("v", kept)
    }

    /** The objects in [a] (none for a missing array). */
    private fun objects(a: JSONArray?): List<JSONObject> =
        if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }

    private fun mayPut(
        t: String,
        id: String,
        v: JSONObject,
        staff: Staff,
        policy: AccessPolicy,
        existing: (String, String) -> Any?,
    ): Boolean {
        if (id.isBlank() || t in OWNER_ONLY) return false
        return when (t) {
            "entries" -> {
                val e = runCatching { Entry.from(v) }.getOrNull() ?: return false
                val old = existing(t, id) as? Entry
                if (old == null) {
                    // A new bill: made by this staff member, of a kind their role may make.
                    e.createdById == staff.id && policy.canCreate(e.type)
                } else {
                    // A change: allowed on the owner phone's copy and on the new one, and who made it can't change.
                    policy.canEdit(old) && policy.canEdit(e) && e.createdById == old.createdById
                }
            }

            "items", "categories", "priceLists" -> policy.canManageItems

            "parties" -> policy.canManageParties

            // Activity log: new rows about this staff member's own changes only; never rewriting an existing row.
            "audits" -> existing(t, id) == null && v.optString("by") == staff.name

            else -> false
        }
    }

    private fun mayDelete(t: String, id: String, policy: AccessPolicy, existing: (String, String) -> Any?): Boolean {
        if (!policy.canDelete || t in OWNER_ONLY) return false
        return when (t) {
            "entries" -> (existing(t, id) as? Entry)?.let { policy.canEdit(it) } ?: true
            "items", "categories", "priceLists" -> policy.canManageItems
            "parties" -> policy.canManageParties
            else -> false
        }
    }

    /**
     * The owner phone's changes as [staff]'s phone may see them: no bank lines or activity log, only the staff
     * member's own staff record, no account balances or purchase prices for roles that can't see money or cost.
     */
    fun outgoing(changes: JSONObject, staff: Staff): JSONObject {
        val filter = Outgoing(staff)
        val puts = JSONArray()
        objects(changes.optJSONArray("puts")).forEach { c -> filter.put(c)?.let { puts.put(it) } }
        val dels = JSONArray()
        objects(changes.optJSONArray("dels")).filter(filter::del).forEach { dels.put(it) }
        return JSONObject().put("now", changes.optLong("now")).put("puts", puts).put("dels", dels)
    }

    /** [outgoing] one change at a time, for a change set sent in pieces. */
    class Outgoing(private val staff: Staff) {
        private val policy = AccessPolicy(staff.role, staff.name, staff.id)

        /** The put as [staff]'s phone may see it, or null to leave it out. */
        fun put(c: JSONObject): JSONObject? {
            val t = c.optString("t")
            val shown = c.optJSONObject("v")?.let { shownAs(t, it, staff, policy) } ?: return null
            return JSONObject().put("t", t).put("at", c.optLong("at")).put("v", shown)
        }

        /** Whether the delete goes to [staff]'s phone. */
        fun del(c: JSONObject): Boolean {
            val t = c.optString("t")
            return t !in NEVER_SENT && (t != "staff" || c.optString("id") == staff.id)
        }
    }

    /** One record as the staff phone may see it, or null to leave it out. */
    private fun shownAs(t: String, v: JSONObject, staff: Staff, policy: AccessPolicy): JSONObject? = when (t) {
        in NEVER_SENT -> null

        "staff" -> v.takeIf { it.optString("id") == staff.id }

        "accounts" -> if (policy.canSeeMoney) {
            v
        } else {
            runCatching { Account.from(v) }.getOrNull()
                ?.copy(openingBalance = Paise.ZERO, details = "", stmtMap = "")?.toJson()
        }

        "items" -> if (policy.canSeeCost) {
            v
        } else {
            runCatching {
                Item.from(v)
            }.getOrNull()?.copy(purchasePrice = 0.0)?.toJson()
        }

        "entries" -> entryShown(v, policy)

        "parties" -> if (policy.canSeeCost) v else partyShown(v)

        else -> v
    }

    /** What the shop owes a supplier is made of purchase bills, so it is hidden with them. */
    private fun partyShown(v: JSONObject): JSONObject? {
        val p = runCatching { Party.from(v) }.getOrNull() ?: return null
        return if (p.type == PartyType.SUPPLIER) p.copy(openingBalance = Paise.ZERO).toJson() else v
    }

    private fun entryShown(v: JSONObject, policy: AccessPolicy): JSONObject? {
        val e = runCatching { Entry.from(v) }.getOrNull() ?: return null
        if (!policy.canSeeMoney && e.type in MONEY_ONLY) return null
        // Purchase-side bills keep their quantities (stock stays right) but lose their amounts.
        if (!policy.canSeeCost && e.type.priceKind == PriceKind.PURCHASE) {
            return e.copy(
                lines = e.lines.map { it.copy(price = 0.0, incl = 0.0) },
                discount = Paise.ZERO,
                charges = Paise.ZERO,
                paid = Paise.ZERO,
                roundOff = Paise.ZERO,
                // An old unpaid purchase's amount, and tax kept back or added, are cost figures too.
                oldDueAmount = Paise.ZERO,
                openingApplied = Paise.ZERO,
                tds = Paise.ZERO,
                tcs = Paise.ZERO,
            ).toJson()
        }
        return v
    }

    /**
     * Records [incoming] refused, sent back so the staff phone undoes them: the owner phone's copy where it has one,
     * otherwise a delete. Stamped [at] (newer than what the staff phone sent) so they win there.
     */
    fun undo(
        refused: List<Pair<String, String>>,
        at: Long,
        current: (table: String, id: String) -> JSONObject?,
    ): JSONObject {
        val puts = JSONArray()
        val dels = JSONArray()
        refused.distinct().forEach { (t, id) ->
            val mine = current(t, id)
            if (mine != null) {
                puts.put(JSONObject().put("t", t).put("at", at).put("v", mine))
            } else {
                dels.put(JSONObject().put("t", t).put("id", id).put("at", at))
            }
        }
        return JSONObject().put("puts", puts).put("dels", dels)
    }

    /** Adds [extra]'s puts and dels to [changes] (the reply to the staff phone). */
    fun plus(changes: JSONObject, extra: JSONObject): JSONObject {
        val puts = changes.optJSONArray("puts") ?: JSONArray()
        val dels = changes.optJSONArray("dels") ?: JSONArray()
        extra.optJSONArray("puts")?.let { a -> for (i in 0 until a.length()) puts.put(a.get(i)) }
        extra.optJSONArray("dels")?.let { a -> for (i in 0 until a.length()) dels.put(a.get(i)) }
        return changes.put("puts", puts).put("dels", dels)
    }

    /**
     * The owner's settings a staff phone needs to make bills like the owner's: business details, bill design and
     * tax rules. Never PINs, pairing codes, backup keys, linked phones or this phone's own preferences.
     */
    fun shopSettings(s: Settings): JSONObject = JSONObject()
        .put("businessName", s.businessName).put("ownerName", s.ownerName).put("phone", s.phone).put("email", s.email)
        .put("address", s.address).put("gstin", s.gstin).put("upi", s.upi).put("bankDetails", s.bankDetails)
        .put("currency", s.currency).put("allowBackDate", s.allowBackDate).put("showRemark", s.showRemark)
        .put("blockNegativeStock", s.blockNegativeStock).put("billFooter", s.billFooter).put("state", s.state)
        .put("city", s.city).put("pincode", s.pincode).put("showQrOnBill", s.showQrOnBill)
        .put("billTheme", s.billTheme).put("roundOff", s.roundOff).put("composition", s.composition)
        .put("compositionRate", s.compositionRate).put("loyalty", s.loyalty).put("pointsPer100", s.pointsPer100)
        .put("pointValue", s.pointValue).put("billTerms", s.billTerms).put("showTaxSummary", s.showTaxSummary)
        .put("showMrpOnBill", s.showMrpOnBill).put("billCopies", s.billCopies).put("billColor", s.billColor)
        .put("salePrefix", s.salePrefix).put("yearlyNumbers", s.yearlyNumbers)
        .put("showBalanceOnBill", s.showBalanceOnBill).put("taxAtSource", s.taxAtSource)
        .put("customFields", JSONArray(s.customFields.map { it.toJson() }))

    /** The staff phone takes the owner's [shopSettings], keeping its own PIN, language, printer and link. */
    fun withShopSettings(mine: Settings, o: JSONObject): Settings {
        val owner = Settings.from(o)
        return mine.copy(
            businessName = owner.businessName, ownerName = owner.ownerName, phone = owner.phone, email = owner.email,
            address = owner.address, gstin = owner.gstin, upi = owner.upi, bankDetails = owner.bankDetails,
            currency = owner.currency, allowBackDate = owner.allowBackDate, showRemark = owner.showRemark,
            blockNegativeStock = owner.blockNegativeStock, billFooter = owner.billFooter, state = owner.state,
            city = owner.city, pincode = owner.pincode, showQrOnBill = owner.showQrOnBill, billTheme = owner.billTheme,
            roundOff = owner.roundOff, composition = owner.composition, compositionRate = owner.compositionRate,
            loyalty = owner.loyalty, pointsPer100 = owner.pointsPer100, pointValue = owner.pointValue,
            billTerms = owner.billTerms, showTaxSummary = owner.showTaxSummary, showMrpOnBill = owner.showMrpOnBill,
            billCopies = owner.billCopies, billColor = owner.billColor, salePrefix = owner.salePrefix,
            yearlyNumbers = owner.yearlyNumbers, showBalanceOnBill = owner.showBalanceOnBill,
            taxAtSource = owner.taxAtSource,
            customFields = owner.customFields,
        )
    }
}
