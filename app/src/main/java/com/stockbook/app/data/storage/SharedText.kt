package com.stockbook.app.data.storage

import com.stockbook.app.data.Account
import com.stockbook.app.data.Audit
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.Item
import com.stockbook.app.data.Party
import com.stockbook.app.data.Store

/**
 * While a shop loads: one copy of each repeated piece of text instead of one per record. Every bill line repeats its
 * item's id, name and unit, every bill its store, party, account and staff member, every activity row its bill's id;
 * read from a file each of those is a new string. Sharing them cuts what a big shop holds in memory by about half.
 *
 * Only for one load (one thread): the table is dropped afterwards. Records are immutable, so sharing is safe.
 */
internal class SharedText {
    private val pool = HashMap<String, String>()

    /** The one copy of [s] (empty text is always the same object). */
    fun of(s: String): String = if (s.isEmpty()) "" else pool.getOrPut(s) { s }

    @JvmName("ofNullable")
    fun of(s: String?): String? = s?.let { of(it) }

    /** Text that is almost always empty and otherwise unique (a note, a deleted bill's copy): only the empty is shared. */
    private fun emptyShared(s: String): String = if (s.isEmpty()) "" else s

    /** [record] with its repeated text shared. Records of other kinds are returned as they are. */
    fun record(record: Any): Any = when (record) {
        is Entry -> entry(record)

        is Item -> record.copy(id = of(record.id), storeId = of(record.storeId), unit = of(record.unit))

        is Party -> record.copy(id = of(record.id))

        is Store -> record.copy(id = of(record.id))

        is Account -> record.copy(id = of(record.id))

        is Audit -> record.copy(
            by = of(record.by), action = of(record.action), entryId = of(record.entryId),
            before = emptyShared(record.before),
        )

        else -> record
    }

    private fun entry(e: Entry): Entry = e.copy(
        id = of(e.id), storeId = of(e.storeId), partyId = of(e.partyId), lines = e.lines.map(::line),
        mode = of(e.mode), remark = emptyShared(e.remark), linkId = of(e.linkId), otherStoreId = of(e.otherStoreId),
        accountId = of(e.accountId), toAccountId = of(e.toAccountId), category = of(e.category),
        createdBy = of(e.createdBy), createdById = of(e.createdById), vehicleNo = of(e.vehicleNo),
        transporter = of(e.transporter), lrNo = of(e.lrNo), series = of(e.series),
    )

    private fun line(l: EntryLine): EntryLine = l.copy(
        itemId = of(l.itemId), name = of(l.name), unit = of(l.unit), batch = of(l.batch),
        serials = emptyShared(l.serials),
    )
}
