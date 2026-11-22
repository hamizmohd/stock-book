package com.stockbook.app.util

import com.stockbook.app.data.BankLine
import com.stockbook.app.data.Db
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Paise
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.repo.BankRepository
import org.json.JSONObject
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs

/**
 * Reads bank statements saved as CSV from net banking. Works with most Indian bank layouts:
 * finds the header row, guesses which columns are date / narration / debit / credit / balance,
 * understands dd/MM/yyyy, dd-MMM-yy and similar dates, and amounts like "1,250.00 Cr".
 */
object BankImport {

    data class Parsed(val headers: List<String>, val rows: List<List<String>>)

    /** Column positions (-1 = not present). Either debit+credit, or amount (+ optional Dr/Cr column). */
    data class Mapping(
        val date: Int = -1,
        val desc: Int = -1,
        val ref: Int = -1,
        val debit: Int = -1,
        val credit: Int = -1,
        val amount: Int = -1,
        val drcr: Int = -1,
        val balance: Int = -1,
        val dateFormat: String = "",
    ) {
        val valid: Boolean get() = date >= 0 && (debit >= 0 || credit >= 0 || amount >= 0)

        fun toJson(headers: List<String>): String = JSONObject().apply {
            fun name(i: Int) = headers.getOrNull(i) ?: ""
            put("date", name(date))
            put("desc", name(desc))
            put("ref", name(ref))
            put("debit", name(debit))
            put("credit", name(credit))
            put("amount", name(amount))
            put("drcr", name(drcr))
            put("balance", name(balance))
            put("dateFormat", dateFormat)
        }.toString()

        companion object {
            /** Rebuilds a saved mapping against this file's headers (matched by column name). */
            fun fromJson(json: String, headers: List<String>): Mapping? = runCatching {
                val o = JSONObject(json)
                fun idx(k: String) =
                    o.optString(k).let { n -> if (n.isBlank()) -1 else headers.indexOfFirst { it.equals(n, true) } }
                Mapping(
                    idx(
                        "date",
                    ),
                    idx(
                        "desc",
                    ),
                    idx(
                        "ref",
                    ),
                    idx("debit"), idx("credit"), idx("amount"), idx("drcr"), idx("balance"), o.optString("dateFormat"),
                )
                    .takeIf { it.valid }
            }.getOrNull()
        }
    }

    private val DATE_FORMATS = listOf(
        "dd/MM/yyyy", "dd-MM-yyyy", "dd.MM.yyyy", "dd/MM/yy", "dd-MM-yy", "dd-MMM-yyyy", "dd-MMM-yy", "dd MMM yyyy",
        "dd MMM yy", "dd/MMM/yyyy", "d/M/yyyy", "yyyy-MM-dd", "dd-MM-yyyy HH:mm:ss", "dd/MM/yyyy HH:mm:ss",
        "yyyy-MM-dd HH:mm:ss",
        "MM/dd/yyyy",
    )

    private fun norm(s: String) =
        s.trim().lowercase().replace(Regex("[^a-z/ ]"), " ").replace(Regex("\\s+"), " ").trim()

    /** Finds the header row (it has a date column and an amount-type column) and the transaction rows under it. */
    fun parse(text: String): Parsed? = parseRows(StatementReader.delimitedRows(text.removePrefix("\uFEFF")))

    fun parseRows(lines: List<List<String>>): Parsed? {
        val amountWords = listOf("debit", "withdrawal", "credit", "deposit", "amount", "dr", "cr")
        val h = lines.take(60).indexOfFirst { row ->
            val cells = row.map(::norm)
            cells.any { it.contains("date") } && cells.any { c -> amountWords.any { w -> c == w || c.contains(w) } }
        }
        if (h < 0) return null
        val headers = lines[h].map { it.trim() }
        val rows = lines.drop(h + 1).filter { r -> r.count { it.isNotBlank() } >= 2 }
        return Parsed(headers, rows)
    }

    fun guess(headers: List<String>): Mapping {
        val n = headers.map(::norm)
        fun find(vararg keys: String, exclude: List<String> = emptyList()): Int = keys.firstNotNullOfOrNull { k ->
            n.indexOfFirst { it.contains(k) && exclude.none { e -> it.contains(e) } }.takeIf {
                it >=
                    0
            }
        }
            ?: -1
        fun exact(vararg keys: String): Int = n.indexOfFirst { it in keys }
        val date = find("txn date", "tran date", "transaction date", "posting date", "date", exclude = listOf("value"))
            .let { if (it < 0) find("date") else it }
        val debit = find("withdrawal", "debit", exclude = listOf("credit")).let {
            if (it < 0) {
                exact("dr", "debit amount")
            } else {
                it
            }
        }
        val credit = find("deposit", "credit", exclude = listOf("debit")).let { if (it < 0) exact("cr") else it }
        val amount = if (debit < 0 && credit < 0) find("amount") else -1
        return Mapping(
            date = date,
            desc = find("narration", "description", "particulars", "remarks", "details", "transaction"),
            ref = find("chq", "cheque", "ref", "utr"),
            debit = debit,
            credit = credit,
            amount = amount,
            drcr = if (amount >= 0) find("dr/cr", "cr/dr", "type", "dr cr") else -1,
            balance = find("balance"),
        )
    }

    /** Picks the date format that reads the most rows. */
    fun detectDateFormat(rows: List<List<String>>, col: Int): String {
        val samples = rows.mapNotNull { it.getOrNull(col)?.trim() }.filter { it.isNotBlank() }.take(40)
        return DATE_FORMATS.maxByOrNull { f -> samples.count { parseDate(it, f) != null } } ?: DATE_FORMATS.first()
    }

    fun parseDate(s: String, format: String): Long? = excelSerial(s) ?: runCatching {
        val f = SimpleDateFormat(format, Locale.ENGLISH).apply { isLenient = false }
        val p = ParsePosition(0)
        val d = f.parse(s.trim(), p) ?: return null
        if (p.index < s.trim().length && format.length < 12 && s.trim().length > p.index + 9) return null
        // two-digit years: treat as 20xx
        val c = Calendar.getInstance().apply { time = d }
        if (c.get(Calendar.YEAR) < 100) c.add(Calendar.YEAR, 2000)
        if (c.get(Calendar.YEAR) !in 2000..2100) return null
        c.set(Calendar.HOUR_OF_DAY, 12)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.timeInMillis
    }.getOrNull()

    /** Excel stores dates as day numbers (e.g. 46330 = 3 Nov 2026) when the cell is a real date. */
    private fun excelSerial(s: String): Long? {
        val v = s.trim().toDoubleOrNull() ?: return null
        if (v !in 30000.0..80000.0) return null
        val c = Calendar.getInstance().apply {
            clear()
            set(1899, 11, 30, 12, 0, 0)
        }
        c.add(Calendar.DAY_OF_MONTH, v.toInt())
        return c.timeInMillis
    }

    /**
     * Reads a statement's Dr/Cr (or "Type") cell: -1 money out, +1 money in, 0 unknown.
     * Whole words are checked before single letters, so "Deposit" is money in although it starts with D.
     */
    fun drCr(cell: String): Int {
        val t = cell.trim().lowercase()
        return when {
            t.isEmpty() -> 0
            t.contains("deposit") || t.contains("credit") || t.contains("receipt") -> 1
            t.contains("withdraw") || t.contains("debit") || t.contains("payment") -> -1
            t == "cr" || t == "cr." || t == "c" -> 1
            t == "dr" || t == "dr." || t == "d" -> -1
            t.startsWith("cr") -> 1
            t.startsWith("dr") -> -1
            else -> 0
        }
    }

    /** "1,250.50", "Rs. 1250", "(500.00)", "1,250.00 Cr", "-300", "300-" → signed number, or null if blank. */
    fun parseAmount(raw: String): Double? {
        var s = raw.trim()
        if (s.isBlank() || s == "-") return null
        var sign = 1.0
        val low = s.lowercase()
        if (low.endsWith("dr")) {
            sign = -1.0
            s = s.dropLast(2)
        } else if (low.endsWith("cr")) {
            s = s.dropLast(2)
        }
        if (s.trim().startsWith("(") &&
            s.trim().endsWith(")")
        ) {
            sign = -sign
            s = s.trim().removePrefix("(").removeSuffix(")")
        }
        // Whatever stands before the first digit is a currency mark or a sign, never part of the number:
        // the dot of "Rs." used to turn "Rs. 1250" into 0.125.
        val first = s.indexOfFirst { it.isDigit() }
        if (first < 0) return null
        val head = s.substring(0, first)
        if ('-' in head) sign = -sign
        val leadingDot = if (head.endsWith(".") && head.none { it.isLetter() }) "." else "" // ".50" is 0.50
        var digits = leadingDot + s.substring(first).replace(Regex("[^0-9.\\-]"), "")
        // Some banks print the minus after the number ("300.00-").
        if (digits.endsWith("-")) {
            sign = -sign
            digits = digits.dropLast(1)
        }
        return digits.toDoubleOrNull()?.let { it * sign }
    }

    /** Turns statement rows into bank lines using the mapping. Rows without a valid date or amount are skipped. */
    fun toLines(p: Parsed, m: Mapping, accountId: String): Pair<List<BankLine>, Int> {
        val fmt = m.dateFormat.ifBlank { detectDateFormat(p.rows, m.date) }
        var skipped = 0
        val out = p.rows.mapNotNull { r ->
            fun c(i: Int) = if (i >= 0) r.getOrNull(i)?.trim().orEmpty() else ""
            val date = parseDate(c(m.date), fmt)
            val amt: Double? = when {
                m.amount >= 0 -> parseAmount(c(m.amount))?.let { a ->
                    val t = c(m.drcr).lowercase()
                    when (drCr(t)) {
                        -1 -> -abs(a)
                        1 -> abs(a)
                        else -> a
                    }
                }

                else -> {
                    val d = parseAmount(c(m.debit))?.let { abs(it) } ?: 0.0
                    val cr = parseAmount(c(m.credit))?.let { abs(it) } ?: 0.0
                    if (d == 0.0 && cr == 0.0) null else cr - d
                }
            }
            if (date == null || amt == null || amt == 0.0) {
                skipped++
                null
            } else {
                BankLine(
                    accountId = accountId,
                    date = date,
                    desc = c(m.desc).replace(Regex("\\s+"), " "),
                    ref = c(m.ref),
                    amount = Paise(Math.round(amt * 100)),
                    balance = parseAmount(c(m.balance))?.let { Paise.of(it) },
                )
            }
        }
        return out to skipped
    }

    // ---------------- matching ----------------

    private const val DAY = 86_400_000L

    /** Book entries that could be this bank line: same account, same amount, within 7 days, not already reconciled. */
    fun candidates(shop: ShopQueries, line: BankLine, taken: Set<String> = shop.reconciledIds()): List<Entry> =
        shop.entries.filter { e ->
            e.id !in taken && abs(shop.accountDelta(e, line.accountId) - line.amount.rupees()) < 0.01 &&
                abs(e.date - line.date) <= 7 * DAY
        }.sortedWith(compareBy<Entry>({ if (nameInDesc(shop, it, line)) 0 else 1 }, { abs(it.date - line.date) }))

    /** Words too common in shop names to identify a party ("Store", "Traders", ...). */
    private val COMMON = setOf(
        "store", "stores", "traders", "trader", "trading", "general", "enterprises", "enterprise", "mart", "shop",
        "agency", "agencies",
        "private", "limited", "company", "sons", "brothers", "kirana", "medical", "wholesale", "retail", "centre",
        "center", "india",
        "industries", "corporation", "services", "supplies", "suppliers", "distributors", "bank", "payment", "transfer",
    )

    /** The distinctive words of a party name (4+ letters, not common business words). */
    private fun nameWords(name: String) = name.lowercase().split(Regex("[^a-z0-9]+")).filter {
        it.length >= 4 &&
            it !in COMMON
    }

    /** How many distinctive words of the party's name appear in the narration. */
    private fun nameScore(name: String, desc: String): Int {
        val d = desc.lowercase()
        return nameWords(name).count { d.contains(it) }
    }

    private fun nameInDesc(shop: ShopQueries, e: Entry, l: BankLine): Boolean {
        val p = shop.party(e.partyId)?.name ?: return false
        return nameScore(p, l.desc) > 0 || l.desc.lowercase().contains(e.numberStr.lowercase())
    }

    /** Links lines that have exactly one obvious book entry. Returns how many were matched. */
    fun autoMatch(shop: ShopQueries, bank: BankRepository, accountId: String): Int {
        val taken = shop.reconciledIds().toMutableSet()
        var n = 0
        shop.bankLines.filter {
            it.accountId == accountId && !it.matched && !it.ignored
        }.sortedBy { it.date }.forEach { l ->
            val c = candidates(shop, l, taken)
            val pick = when {
                c.size == 1 -> c[0]
                c.size > 1 && nameInDesc(shop, c[0], l) && !nameInDesc(shop, c[1], l) -> c[0]
                c.size > 1 && abs(c[0].date - l.date) < DAY && abs(c[1].date - l.date) >= DAY -> c[0]
                else -> null
            }
            if (pick != null) {
                bank.match(l.id, pick.id, auto = true)
                taken += pick.id
                n++
            }
        }
        return n
    }

    /** Party whose name appears in the narration (e.g. "UPI/RAVI KIRANA/..."), for pre-filling new entries. */
    fun guessParty(shop: ShopQueries, desc: String): String? = shop.parties.map {
        it to nameScore(it.name, desc)
    }.filter { it.second > 0 }.maxByOrNull { it.second }?.first?.id

    /** Entry types offered for an unmatched line: money in or money out. */
    fun typesFor(l: BankLine): List<EntryType> = if (l.amount.isPositive) {
        listOf(EntryType.PAYMENT_IN, EntryType.INCOME, EntryType.CONTRA, EntryType.SALE)
    } else {
        listOf(EntryType.PAYMENT_OUT, EntryType.EXPENSE, EntryType.CONTRA, EntryType.PURCHASE)
    }
}
