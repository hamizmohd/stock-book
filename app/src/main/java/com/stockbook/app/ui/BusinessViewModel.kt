package com.stockbook.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.stockbook.app.data.BANK_ACCOUNT
import com.stockbook.app.data.BillNumbers
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.Settings
import com.stockbook.app.data.Store
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.repo.EntryRepository
import com.stockbook.app.data.repo.SettingsRepository
import com.stockbook.app.data.repo.StoreRepository
import com.stockbook.app.util.Gstin
import com.stockbook.app.util.num
import com.stockbook.app.util.q
import com.stockbook.app.util.t

/** The business & bill settings form as typed (numbers stay text until saved). */
data class BusinessForm(
    val name: String,
    val owner: String,
    val phone: String,
    val email: String,
    val address: String,
    val gstin: String,
    val state: String,
    val city: String,
    val pincode: String,
    val upi: String,
    val bank: String,
    val footer: String,
    val theme: String,
    val roundOff: Boolean,
    val composition: Boolean,
    val compRate: String,
    val loyalty: Boolean,
    val per100: String,
    val pointValue: String,
    val salePrefix: String = "",
    val yearlyNumbers: Boolean = false,
    val showBalance: Boolean = true,
    val terms: String = "",
    val taxSummary: Boolean = true,
    val showMrp: Boolean = false,
    val copies: Int = 1,
    val color: Int = 0,
    val shopKind: String = "",
    val upiAccountId: String = BANK_ACCOUNT,
) {
    /** The settings with this form applied: text trimmed, GSTIN in capitals, numbers checked. */
    fun applyTo(s: Settings): Settings = s.copy(
        businessName = name.trim(),
        ownerName = owner.trim(),
        phone = phone.trim(),
        email = email.trim(),
        address = address.trim(),
        gstin = Gstin.normalized(gstin),
        state = Gstin.state(gstin) ?: state,
        city = city.trim(),
        pincode = pincode.trim(),
        upi = upi.trim(),
        bankDetails = bank.trim(),
        billFooter = footer.trim(),
        billTheme = theme,
        roundOff = roundOff,
        composition = composition,
        compositionRate = num(compRate).takeIf { r -> r > 0 } ?: 1.0,
        loyalty = loyalty,
        pointsPer100 = num(per100).coerceAtLeast(0.0),
        pointValue = num(pointValue).coerceAtLeast(0.0),
        salePrefix = BillNumbers.cleanPrefix(salePrefix),
        yearlyNumbers = yearlyNumbers,
        showBalanceOnBill = showBalance,
        billTerms = terms.trim(),
        showTaxSummary = taxSummary,
        showMrpOnBill = showMrp,
        billCopies = copies.coerceIn(1, 3),
        billColor = color and 0xFFFFFF,
        shopKind = shopKind,
        upiAccountId = upiAccountId,
    )

    companion object {
        fun from(s: Settings) = BusinessForm(
            s.businessName, s.ownerName, s.phone, s.email, s.address, s.gstin, s.state, s.city, s.pincode, s.upi,
            s.bankDetails, s.billFooter, s.billTheme, s.roundOff, s.composition, s.compositionRate.q(), s.loyalty,
            s.pointsPer100.q(), s.pointValue.q(), s.salePrefix, s.yearlyNumbers, s.showBalanceOnBill,
            s.billTerms, s.showTaxSummary, s.showMrpOnBill, s.billCopies, s.billColor, s.shopKind, s.upiAccountId,
        )
    }
}

sealed interface BusinessEvent {
    /** A change to the form, e.g. Edit { it.copy(name = "Chai Corner") }. */
    class Edit(val change: (BusinessForm) -> BusinessForm) : BusinessEvent

    data object Save : BusinessEvent
}

/** The business & bill settings screen: the form, and saving it. [entries] tells the next bill number. */
class BusinessViewModel(private val settings: SettingsRepository, private val entries: EntryRepository? = null) :
    ViewModel() {
    var form by mutableStateOf(BusinessForm.from(settings.current))
        private set

    /** The number the next sale bill would get with the form as typed, e.g. "GM/26-27/1". */
    val nextSaleNumber: String
        get() {
            val series = BillNumbers.series(
                EntryType.SALE,
                System.currentTimeMillis(),
                BillNumbers.cleanPrefix(form.salePrefix),
                form.yearlyNumbers,
                entries?.ownPhoneCode().orEmpty(),
            )
            val key = series.ifEmpty { EntryType.SALE.prefix }
            return key + (entries?.nextIn(key) ?: 1)
        }

    /**
     * Why the bill-number settings as typed can't be saved, or null: with a phone code (this phone has one, or the
     * shop has other phones) some bill could get a number over 16 characters, which GST doesn't allow (docs/SYNC.md).
     */
    val numberProblem: String?
        get() {
            val prefix = BillNumbers.cleanPrefix(form.salePrefix)
            if (!BillNumbers.tooLong(prefix, form.yearlyNumbers, withCode = hasPhoneCodes(settings.current))) {
                return null
            }
            return t(
                "With other phones in the shop, bill numbers would be longer than 16 characters. Use a prefix of " +
                    "at most 4 characters, or turn off yearly numbering.",
            )
        }

    val gstinProblem: String? get() = Gstin.problem(form.gstin)

    /** Saves the form; false (nothing saved) when [numberProblem] says the bill numbers would be too long. */
    fun save(): Boolean {
        if (numberProblem != null || gstinProblem != null) return false
        settings.update { form.applyTo(it) }
        return true
    }

    fun onEvent(e: BusinessEvent) {
        when (e) {
            is BusinessEvent.Edit -> form = e.change(form)
            BusinessEvent.Save -> save()
        }
    }
}

/** One store in the list: how many items it has, their total stock, and whether it is the store being shown. */
data class StoreRow(val store: Store, val items: Int, val stock: Double, val current: Boolean)

data class StoresUiState(val rows: List<StoreRow>, val canDelete: Boolean)

/** Stores / godowns: the list, switching, adding, renaming and deleting. */
class StoresViewModel(
    private val shop: ShopQueries,
    private val stores: StoreRepository,
    private val settings: SettingsRepository,
) : ViewModel() {
    val state: StoresUiState
        get() {
            val current = shop.storeId
            val stock = shop.stockMap()
            val rows = shop.stores.map { s ->
                val its = shop.items.filter { it.storeId == s.id }
                StoreRow(s, its.size, its.sumOf { stock[it.id] ?: 0.0 }, s.id == current)
            }
            return StoresUiState(rows, rows.size > 1)
        }

    /** Returns the result of a save or delete (a refusal is also shown on screen); null for switching stores. */
    fun onEvent(e: StoresEvent): SaveResult? = when (e) {
        is StoresEvent.Select -> {
            settings.selectStore(e.id)
            null
        }

        is StoresEvent.Save -> stores.save(e.store)

        is StoresEvent.Delete -> stores.delete(e.id)
    }
}

sealed interface StoresEvent {
    data class Select(val id: String) : StoresEvent

    data class Save(val store: Store) : StoresEvent

    data class Delete(val id: String) : StoresEvent
}

/** Whether bill numbers on this shop's phones carry a phone code: this phone has one, or other phones are linked. */
fun hasPhoneCodes(s: Settings): Boolean =
    s.phoneCode.isNotEmpty() || s.staffLink != null || s.syncPeer.isNotBlank() || s.syncPhones.isNotEmpty() ||
        s.linkedDevices.any { it.linked }
