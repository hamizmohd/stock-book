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

    @Suppress("CyclomaticComplexMethod", "ReturnCount")
    fun read(bytes: ByteArray, party: Party, storeId: String, existing: List<Entry>, now: Long): Preview {
        if (bytes.isEmpty() || bytes.size > 10_000_000) {
            return Preview(emptyList(), "Choose a nonempty file smaller than 10 MB")
        }
        val table = runCatching {
            when {
                bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() ->
                    StatementReader.Xlsx.read(bytes)

                bytes.size >= 2 && (bytes[0].toInt() and 0xFF) == 0xD0 -> StatementReader.Xls.read(bytes)

                else -> PartyImport.csvRows(StatementReader.decodeText(bytes))
            }
        }.getOrElse { return Preview(emptyList(), "Could not read the old bills file") }
        val content = table.filter { row -> row.any { it.isNotBlank() } }
        if (content.isEmpty() || content.size > 5_001) return Preview(emptyList(), "Use a file with 1 to 5000 bills")
        val headers = content.first().map { it.trim().lowercase().filter(Char::isLetterOrDigit) }
        fun column(vararg names: String) = headers.indexOfFirst { it in names }
        val ref = column("billno", "billnumber", "invoiceno", "invoicenumber")
        val date = column("billdate", "invoicedate", "date")
        val due = column("duedate", "paymentdue")
        val amount = column("amount", "unpaidamount", "outstanding")
        val opening = column("includedinopening", "inopening", "alreadyinopeningbalance")
        if (listOf(ref, date, due, amount, opening).any { it < 0 }) {
            return Preview(emptyList(), "Columns needed: Bill No, Bill Date, Due Date, Amount, Included in Opening")
        }
        val seen = existing.filter { it.partyId == party.id && it.type.isOldDue }
            .map { it.oldBillRef.trim().lowercase() }.toMutableSet()
        var available = abs(party.openingBalance.v) - existing.filter { it.partyId == party.id && it.type.isOldDue }
            .sumOf { it.openingApplied.v }
        val rows = content.drop(1).mapIndexed { index, cells ->
            fun cell(i: Int) = cells.getOrNull(i)?.trim().orEmpty()
            val number = cell(ref)
            val made = parseDate(cell(date))
            val payable = parseDate(cell(due))
            val value = cell(amount).replace(",", "").toDoubleOrNull()
            val paise = value?.takeIf { it.isFinite() && it > 0.0 && it < 10_000_000_000.0 }?.let(Paise::of)
            val included = when (cell(opening).lowercase()) {
                "yes", "y", "true", "1" -> true
                "no", "n", "false", "0" -> false
                else -> null
            }
            val problem = when {
                number.isBlank() -> "Missing bill number"

                number.lowercase() in seen -> "Duplicate bill number for this party"

                made == null || made > now -> "Invalid bill date; use YYYY-MM-DD"

                payable == null || payable < made -> "Invalid due date; use YYYY-MM-DD"

                paise == null || paise <= Paise.ZERO -> "Invalid unpaid amount"

                included == null -> "Included in Opening must be Yes or No"

                included && (
                    if (party.type == PartyType.SUPPLIER) {
                        party.openingBalance >= Paise.ZERO
                    } else {
                        party.openingBalance <= Paise.ZERO
                    }
                    ) -> "Opening balance has the wrong sign"

                included && paise!!.v > available -> "Amount exceeds remaining opening balance"

                else -> ""
            }
            if (problem.isNotEmpty()) {
                Row(index + 2, null, problem)
            } else {
                seen.add(number.lowercase())
                val amountPaise = requireNotNull(paise)
                if (included == true) available -= amountPaise.v
                val type = if (party.type == PartyType.SUPPLIER) EntryType.OLD_PAYABLE else EntryType.OLD_RECEIVABLE
                Row(
                    index + 2,
                    Entry(
                        type = type, storeId = storeId, partyId = party.id, date = made!!, dueDate = payable!!,
                        oldDueAmount = amountPaise, oldBillRef = number,
                        openingApplied = if (included == true) amountPaise else Paise.ZERO,
                    ),
                    "",
                )
            }
        }
        return Preview(rows)
    }

    private fun parseDate(text: String): Long? {
        if (!Regex("\\d{4}-\\d{2}-\\d{2}").matches(text)) return null
        val position = ParsePosition(0)
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }.parse(text, position)
        return date?.time?.takeIf { position.index == text.length }
    }
}
