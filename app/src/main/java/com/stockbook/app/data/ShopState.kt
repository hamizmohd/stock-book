package com.stockbook.app.data

import androidx.annotation.Keep
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList

/**
 * The shop's records in memory: eleven lists and the settings, as Compose snapshot state so screens update when they
 * change. Everyone can read them; only the holder of the [Writer] can change them. The code that builds the
 * repositories asks for the writer once ([writer]) and hands it to the repositories, the sync merge and restore.
 */
class ShopState {
    private val _stores = mutableStateListOf<Store>()
    private val _categories = mutableStateListOf<Category>()
    private val _items = mutableStateListOf<Item>()
    private val _parties = mutableStateListOf<Party>()
    private val _entries = mutableStateListOf<Entry>()
    private val _accounts = mutableStateListOf<Account>()
    private val _staff = mutableStateListOf<Staff>()
    private val _bankLines = mutableStateListOf<BankLine>()
    private val _priceLists = mutableStateListOf<PriceList>()
    private val _audits = mutableStateListOf<Audit>()
    private val _attendance = mutableStateListOf<Attendance>()

    val stores: List<Store> get() = _stores
    val categories: List<Category> get() = _categories
    val items: List<Item> get() = _items
    val parties: List<Party> get() = _parties
    val entries: List<Entry> get() = _entries

    /** Immutable backing list for a consistent, constant-time handoff to background readers. */
    fun entriesSnapshot(): List<Entry> = _entries.toList()
    val accounts: List<Account> get() = _accounts
    val staff: List<Staff> get() = _staff
    val bankLines: List<BankLine> get() = _bankLines
    val priceLists: List<PriceList> get() = _priceLists
    val audits: List<Audit> get() = _audits
    val attendance: List<Attendance> get() = _attendance

    var settings: Settings by mutableStateOf(Settings())
        private set

    private var writerGiven = false

    companion object {
        /** A shop made from fixed lists that nothing can change (the bill preview's sample shop; never saved). */
        fun readOnly(
            settings: Settings,
            stores: List<Store>,
            items: List<Item>,
            parties: List<Party>,
            entries: List<Entry>,
        ) = ShopState().apply {
            _stores += stores
            _items += items
            _parties += parties
            _entries += entries
            this.settings = settings
            writerGiven = true
        }
    }

    /** The one object that may change the records. Can be asked for only once per ShopState. */
    fun writer(): Writer {
        check(!writerGiven) { "ShopState.writer() was already handed out" }
        writerGiven = true
        return Writer()
    }

    /** Changes the records: given only to repositories, the sync merge and restore. */
    @Keep
    inner class Writer {
        /** The same records, read-only, for code that is given the writer. */
        val state: ShopState get() = this@ShopState

        val stores: SnapshotStateList<Store> get() = _stores
        val categories: SnapshotStateList<Category> get() = _categories
        val items: SnapshotStateList<Item> get() = _items
        val parties: SnapshotStateList<Party> get() = _parties
        val entries: SnapshotStateList<Entry> get() = _entries
        val accounts: SnapshotStateList<Account> get() = _accounts
        val staff: SnapshotStateList<Staff> get() = _staff
        val bankLines: SnapshotStateList<BankLine> get() = _bankLines
        val priceLists: SnapshotStateList<PriceList> get() = _priceLists
        val audits: SnapshotStateList<Audit> get() = _audits
        val attendance: SnapshotStateList<Attendance> get() = _attendance

        var settings: Settings
            get() = this@ShopState.settings
            set(v) {
                this@ShopState.settings = v
            }
    }
}
