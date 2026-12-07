package com.stockbook.app.util

import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.PartyType
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.abs

/** One party at a time: Bill No, Bill Date, Due Date, Amount, Included in Opening (Yes/No). */
object OldBillImport {
    data class Row(val line: Int, val bill: Entry?, val problem: String)
    data class Preview(val rows: List<Row>, val problem: String = "") {
        val ready: Boolean get() = problem.isBlank() && rows.isNotEmpty() && rows.all { it.problem.isBlank() }
        val bills: List<Entry> get() = rows.mapNotNull { it.bill }
    }

    fun read(bytes: ByteArray, party: Party, storeId: String, existing: List<Entry>, now: Long): Preview {
        val (content, problem) = content(bytes)
        if (problem.isNotEmpty()) return Preview(emptyList(), problem)
        val columns = Columns.of(content.first())
            ?: return Preview(emptyList(), "Columns needed: Bill No, Bill Date, Due Date, Amount, Included in Opening")
        val reader = RowReader(party, storeId, existing, now, columns)
        return Preview(content.drop(1).mapIndexed { index, cells -> reader.row(index + 2, cells) })
    }

    /** The file's rows that have something in them, or why the file cannot be used. */
    private fun content(bytes: ByteArray): Pair<List<List<String>>, String> {
        if (bytes.isEmpty() || bytes.size > 10_000_000) {
            return emptyList<List<String>>() to "Choose a nonempty file smaller than 10 MB"
        }
        val table = runCatching { table(bytes) }.getOrNull()
            ?: return emptyList<List<String>>() to "Could not read the old bills file"
        val rows = table.filter { row -> row.any { it.isNotBlank() } }
        return rows to if (rows.isEmpty() || rows.size > 5_001) "Use a file with 1 to 5000 bills" else ""
    }

    /** Excel (.xlsx or old .xls, told apart by their first bytes) or CSV. */
    private fun table(bytes: ByteArray): List<List<String>> = when {
        bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() ->
            StatementReader.Xlsx.read(bytes)

        bytes.size >= 2 && (bytes[0].toInt() and 0xFF) == 0xD0 -> StatementReader.Xls.read(bytes)

        else -> PartyImport.csvRows(StatementReader.decodeText(bytes))
    }

    /** Where each needed column is in the file. */
    private class Columns(val ref: Int, val date: Int, val due: Int, val amount: Int, val opening: Int) {
        companion object {
            /** Found from the header row (any capitals, spaces or punctuation); null when one is missing. */
            fun of(header: List<String>): Columns? {
                val headers = header.map { it.trim().lowercase().filter(Char::isLetterOrDigit) }
                fun column(vararg names: String) = headers.indexOfFirst { it in names }
                val c = Columns(
                    ref = column("billno", "billnumber", "invoiceno", "invoicenumber"),
                    date = column("billdate", "invoicedate", "date"),
                    due = column("duedate", "paymentdue"),
                    amount = column("amount", "unpaidamount", "outstanding"),
                    opening = column("includedinopening", "inopening", "alreadyinopeningbalance"),
                )
                return c.takeIf { listOf(c.ref, c.date, c.due, c.amount, c.opening).all { it >= 0 } }
            }
        }
    }

    /** One row's cells as read: null where the cell could not be understood. */
    private class Typed(
        val number: String,
        val made: Long?,
        val payable: Long?,
        val paise: Paise?,
        val included: Boolean?,
    )

    /**
     * Reads the rows one by one, remembering the bill numbers already used and how much of the party's opening
     * balance is still free for bills "included in opening".
     */
    private class RowReader(
        private val party: Party,
        private val storeId: String,
        existing: List<Entry>,
        private val now: Long,
        private val columns: Columns,
    ) {
        private val old = existing.filter { it.partyId == party.id && it.type.isOldDue }
        private val seen = old.map { it.oldBillRef.trim().lowercase() }.toMutableSet()
        private var available = abs(party.openingBalance.v) - old.sumOf { it.openingApplied.v }
        private val type = if (party.type == PartyType.SUPPLIER) EntryType.OLD_PAYABLE else EntryType.OLD_RECEIVABLE

        /** A supplier's opening balance must be owed to them, a customer's owed by them. */
        private val openingSignOk = if (party.type == PartyType.SUPPLIER) {
            party.openingBalance < Paise.ZERO
        } else {
            party.openingBalance > Paise.ZERO
        }

        fun row(line: Int, cells: List<String>): Row {
            fun cell(i: Int) = cells.getOrNull(i)?.trim().orEmpty()
            val value = cell(columns.amount).replace(",", "").toDoubleOrNull()
            val typed = Typed(
                number = cell(columns.ref),
                made = parseDate(cell(columns.date)),
                payable = parseDate(cell(columns.due)),
                paise = value?.takeIf { it.isFinite() && it > 0.0 && it < 10_000_000_000.0 }?.let(Paise::of),
                included = when (cell(columns.opening).lowercase()) {
                    "yes", "y", "true", "1" -> true
                    "no", "n", "false", "0" -> false
                    else -> null
                },
            )
            val problem = problem(typed)
            return if (problem.isNotEmpty()) Row(line, null, problem) else Row(line, accept(typed), "")
        }

        /** Why row [b] cannot be imported, or "" when it can. */
        private fun problem(b: Typed): String = when {
            b.number.isBlank() -> "Missing bill number"
            b.number.lowercase() in seen -> "Duplicate bill number for this party"
            b.made == null || b.made > now -> "Invalid bill date; use YYYY-MM-DD"
            b.payable == null || b.payable < b.made -> "Invalid due date; use YYYY-MM-DD"
            b.paise == null || b.paise <= Paise.ZERO -> "Invalid unpaid amount"
            b.included == null -> "Included in Opening must be Yes or No"
            b.included -> openingProblem(b.paise)
            else -> ""
        }

        /** A bill already counted in the opening balance must fit in what is left of it. */
        private fun openingProblem(amount: Paise): String = when {
            !openingSignOk -> "Opening balance has the wrong sign"
            amount.v > available -> "Amount exceeds remaining opening balance"
            else -> ""
        }

        /** The bill for a row without problems; its number is now taken and its amount used from the opening. */
        private fun accept(b: Typed): Entry {
            seen.add(b.number.lowercase())
            val amount = requireNotNull(b.paise)
            val inOpening = b.included == true
            if (inOpening) available -= amount.v
            return Entry(
                type = type, storeId = storeId, partyId = party.id, date = requireNotNull(b.made),
                dueDate = requireNotNull(b.payable), oldDueAmount = amount, oldBillRef = b.number,
                openingApplied = if (inOpening) amount else Paise.ZERO,
            )
        }
    }

    private fun parseDate(text: String): Long? {
        if (!Regex("\\d{4}-\\d{2}-\\d{2}").matches(text)) return null
        val position = ParsePosition(0)
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }.parse(text, position)
        return date?.time?.takeIf { position.index == text.length }
    }
}
