package com.stockbook.app.util

import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.PartyType
import java.math.BigDecimal
import java.math.RoundingMode

/** A complete, reviewable import. Nothing is written while this preview is made. */
object PartyImport {
    private const val MAX_FILE_BYTES = 10_000_000
    private const val MAX_ROWS = 5_000

    data class Row(val line: Int, val party: Party?, val action: String, val problem: String = "")

    data class Preview(val rows: List<Row>, val problem: String = "") {
        val ready: Boolean get() = problem.isEmpty() && rows.isNotEmpty() && rows.all { it.problem.isEmpty() }
        val parties: List<Party> get() = rows.mapNotNull { it.party }.associateBy { it.id }.values.toList()
        val added: Int get() = rows.count { it.action == "Add" }
        val updated: Int get() = rows.count { it.action == "Update" }
    }

    /** CSV, Excel .xlsx and Excel .xls. Only a preview is returned; the repository saves after confirmation. */
    fun read(bytes: ByteArray, existing: List<Party>): Preview {
        if (bytes.isEmpty()) return Preview(emptyList(), "The file is empty")
        if (bytes.size > MAX_FILE_BYTES) return Preview(emptyList(), "Choose a file smaller than 10 MB")
        val rows = runCatching {
            when {
                bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() ->
                    StatementReader.Xlsx.read(bytes)

                bytes.size >= 8 && (bytes[0].toInt() and 0xFF) == 0xD0 &&
                    (bytes[1].toInt() and 0xFF) == 0xCF -> StatementReader.Xls.read(bytes)

                else -> csvRows(StatementReader.decodeText(bytes))
            }
        }.getOrElse { return Preview(emptyList(), "Could not read this file: ${it.message ?: "invalid table"}") }
        return plan(rows, existing)
    }

    /** Public for tests and for later import adapters that already have rows. */
    fun plan(rows: List<List<String>>, existing: List<Party>): Preview {
        val content = rows.filter { row -> row.any { it.isNotBlank() } }
        if (content.isEmpty()) return Preview(emptyList(), "The file is empty")
        if (content.size > MAX_ROWS + 1) return Preview(emptyList(), "Import at most $MAX_ROWS parties at a time")
        val columns = Columns(content.first())
        if (columns.name < 0 || columns.type < 0) {
            return Preview(emptyList(), "Add Name and Type columns. Type must be Customer or Supplier.")
        }
        val planner = Planner(columns, existing)
        return Preview(content.drop(1).mapIndexed { index, cells -> planner.row(index + 2, cells) })
    }

    private class Columns(raw: List<String>) {
        private val headers = raw.map { it.trim().lowercase().filter(Char::isLetterOrDigit) }
        private fun find(vararg names: String) = headers.indexOfFirst { it in names }
        val name = find("name", "partyname", "customername", "suppliername", "businessname")
        val type = find("type", "partytype", "customertype")
        val phone = find("phone", "mobile", "mobileno", "phonenumber")
        val gst = find("gstin", "gstnumber", "gstno")
        val balance = find("openingbalance", "balance")
        val receive = find("toreceive", "receivable", "receivableamount")
        val pay = find("topay", "payable", "payableamount")
        val days = find("creditdays", "paymentdays", "termsdays")
        val address = find("address", "billingaddress")
        val state = find("state")
        val city = find("city")
        val pin = find("pincode", "postalcode", "zip")

        fun cell(row: List<String>, index: Int) = row.getOrNull(index)?.trim().orEmpty()
    }

    private class Planner(private val columns: Columns, existing: List<Party>) {
        private val planned = existing.toMutableList()
        private val touched = HashSet<String>()

        fun row(line: Int, cells: List<String>): Row {
            val c = { index: Int -> columns.cell(cells, index) }
            val name = c(columns.name)
            val type = partyType(c(columns.type))
            val phone = c(columns.phone)
            val gstin = Gstin.normalized(c(columns.gst))
            val named = planned.filter { matchesNamePhone(it, name, phone) }
            val candidates = planned.filter { matchesParty(it, gstin, named) }
            val base = candidates.singleOrNull()
            val balanceText = listOf(c(columns.balance), c(columns.receive), c(columns.pay))
            val balance = parseBalance(balanceText[0], balanceText[1], balanceText[2])
            val daysText = c(columns.days)
            val days = daysText.takeIf(String::isNotBlank)?.toIntOrNull()
            val problem = identityProblem(name, type, gstin, named, candidates, base)
                .ifEmpty { financialProblem(balanceText, balance, daysText, days) }
            if (problem.isNotEmpty()) return Row(line, null, "", problem)
            val party = (base ?: Party()).copy(
                name = name,
                phone = phone.ifBlank { base?.phone.orEmpty() },
                type = requireNotNull(type),
                gstin = gstin.ifBlank { base?.gstin.orEmpty() },
                pan = Gstin.pan(gstin) ?: base?.pan.orEmpty(),
                openingBalance = balance ?: base?.openingBalance ?: Paise.ZERO,
                creditDays = days ?: base?.creditDays ?: 0,
                address = c(columns.address).ifBlank { base?.address.orEmpty() },
                state = Gstin.state(gstin) ?: c(columns.state).ifBlank { base?.state.orEmpty() },
                city = c(columns.city).ifBlank { base?.city.orEmpty() },
                pincode = c(columns.pin).ifBlank { base?.pincode.orEmpty() },
            )
            planned.removeAll { it.id == party.id }
            planned += party
            val action = when {
                !touched.add(party.id) -> "Merge"
                base == null -> "Add"
                else -> "Update"
            }
            return Row(line, party, action)
        }

        private fun matchesNamePhone(p: Party, name: String, phone: String): Boolean =
            name.isNotBlank() && p.name.equals(name, true) &&
                (phone.isBlank() || p.phone.isBlank() || digits(p.phone) == digits(phone))

        private fun matchesParty(p: Party, gstin: String, named: List<Party>): Boolean =
            (gstin.isNotBlank() && p.gstin.equals(gstin, true)) ||
                (p in named && (gstin.isBlank() || p.gstin.isBlank()))

        private fun identityProblem(
            name: String,
            type: PartyType?,
            gstin: String,
            named: List<Party>,
            candidates: List<Party>,
            base: Party?,
        ): String = when {
            name.isBlank() -> "Name is required"

            type == null -> "Type must be Customer or Supplier"

            candidates.size > 1 -> "Several existing parties match; resolve this row manually"

            named.any { gstin.isNotBlank() && it.gstin.isNotBlank() && !it.gstin.equals(gstin, true) } ->
                "Matching name and phone has a different GSTIN"

            base != null && base.type != type -> "A matching party has the other type"

            Gstin.problem(gstin) != null -> requireNotNull(Gstin.problem(gstin))

            else -> ""
        }

        private fun financialProblem(balanceText: List<String>, balance: Paise?, daysText: String, days: Int?): String =
            when {
                balanceText.any(String::isNotBlank) && balance == null -> "Check the opening balance"
                daysText.isNotBlank() && (days == null || days !in 0..3650) -> "Credit days must be 0 to 3650"
                else -> ""
            }
    }

    private fun partyType(text: String): PartyType? = when (text.lowercase()) {
        "customer", "customers", "debtor" -> PartyType.CUSTOMER
        "supplier", "suppliers", "vendor", "creditor" -> PartyType.SUPPLIER
        else -> null
    }

    private fun digits(text: String) = text.filter(Char::isDigit)

    private fun parseMoney(raw: String): Paise? {
        if (raw.isBlank()) return Paise.ZERO
        return runCatching {
            val value = raw.replace("₹", "").replace(",", "").trim()
            val amount = if (value.startsWith('(') && value.endsWith(')')) {
                BigDecimal(value.drop(1).dropLast(1)).negate()
            } else {
                BigDecimal(value)
            }
            Paise(amount.setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact())
        }.getOrNull()
    }

    private fun parseBalance(balance: String, receive: String, pay: String): Paise? {
        val amounts = listOf(balance, receive, pay).map(::parseMoney)
        val b = amounts[0] ?: Paise.ZERO
        val r = amounts[1] ?: Paise.ZERO
        val p = amounts[2] ?: Paise.ZERO
        val directional = listOf(receive, pay).any(String::isNotBlank)
        val hasMultipleSources = balance.isNotBlank() && directional
        val invalid = amounts.any { it == null } || listOf(r, p).any { it.v < 0 } ||
            (r.v > 0 && p.v > 0) || hasMultipleSources
        return when {
            invalid -> null
            directional -> r - p
            balance.isNotBlank() -> b
            else -> null
        }
    }

    /** Quoted commas, escaped quotes and addresses with line breaks are kept in one cell. */
    internal fun csvRows(text: String): List<List<String>> {
        val headerLine = text.lineSequence().firstOrNull().orEmpty()
        val delimiter = listOf(',', ';', '\t').maxBy { d -> headerLine.count { it == d } }
        return CsvParser(delimiter).parse(text)
    }

    private class CsvParser(private val delimiter: Char) {
        private val rows = ArrayList<List<String>>()
        private val row = ArrayList<String>()
        private val cell = StringBuilder()
        private var quoted = false

        private fun endCell() {
            row += cell.toString().trim()
            cell.clear()
        }

        private fun endRow() {
            endCell()
            rows += row.toList()
            row.clear()
        }

        fun parse(text: String): List<List<String>> {
            var i = 0
            while (i < text.length) {
                i += consume(text, i)
            }
            if (quoted) error("Unclosed quoted cell")
            if (cell.isNotEmpty() || row.isNotEmpty()) endRow()
            return rows
        }

        private fun consume(text: String, i: Int): Int {
            val c = text[i]
            when {
                escapedQuote(text, i) -> {
                    cell.append('"')
                    return 2
                }

                c == '"' -> quoted = !quoted

                !quoted && c == delimiter -> endCell()

                !quoted && c == '\n' -> endRow()

                !quoted && c == '\r' -> endRow()

                else -> cell.append(c)
            }
            return if (crLf(text, i)) 2 else 1
        }

        private fun escapedQuote(text: String, i: Int): Boolean =
            quoted && text[i] == '"' && text.getOrNull(i + 1) == '"'

        private fun crLf(text: String, i: Int): Boolean = !quoted && text[i] == '\r' && text.getOrNull(i + 1) == '\n'
    }
}
