package com.stockbook.app.util

import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.math.RoundingMode
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.TreeMap
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Turns any bank statement file into rows of cells:
 * CSV / TSV / TXT, Excel .xlsx, old Excel .xls (including the HTML and text files many banks save as .xls) and PDF.
 */
object StatementReader {

    sealed class Result {
        data class Ok(val parsed: BankImport.Parsed, val format: String) : Result()

        /** The PDF is locked; ask for the password and call [read] again. */
        object NeedsPassword : Result()
        data class Error(val message: String) : Result()
    }

    /** Set by the app at start-up: opens PDFs (needs Android). Returns text lines, throws [PdfPasswordException] if locked. */
    var pdfText: ((ByteArray, String?) -> List<String>)? = null

    class PdfPasswordException : Exception()

    fun read(bytes: ByteArray, password: String? = null): Result = runCatching {
        when {
            bytes.size >= 4 && bytes[0] == '%'.code.toByte() && bytes[1] == 'P'.code.toByte() &&
                bytes[2] == 'D'.code.toByte() -> readPdf(bytes, password)

            bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() -> tabular(
                Xlsx.read(bytes),
                "Excel (.xlsx)",
            )

            bytes.size >= 8 && (bytes[0].toInt() and 0xFF) == 0xD0 && (bytes[1].toInt() and 0xFF) == 0xCF -> tabular(
                Xls.read(bytes),
                "Excel (.xls)",
            )

            else -> {
                val text = decodeText(bytes)
                if (Regex("<table", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
                    tabular(htmlRows(text), "Excel (.xls, web format)")
                } else {
                    tabular(delimitedRows(text), "CSV / text")
                }
            }
        }
    }.getOrElse { e ->
        if (e is PdfPasswordException) {
            Result.NeedsPassword
        } else {
            Result.Error("Couldn't read this file (${e.message ?: e.javaClass.simpleName}).")
        }
    }

    private fun tabular(rows: List<List<String>>, format: String): Result =
        BankImport.parseRows(rows)?.let { Result.Ok(it, format) }
            ?: Result.Error("No statement table found (a header row with Date and Debit/Credit or Amount).")

    private fun readPdf(bytes: ByteArray, password: String?): Result {
        val reader = pdfText ?: return Result.Error("PDF reading is not available")
        val lines = reader(bytes, password)
        val p = PdfStatement.parse(lines)
            ?: return Result.Error(
                "No transactions found in this PDF. If it is a scanned image, download the e-statement or CSV instead.",
            )
        return Result.Ok(p, "PDF")
    }

    // ---------------- text formats ----------------

    fun decodeText(b: ByteArray): String {
        val s = when {
            b.size >= 2 && (b[0].toInt() and 0xFF) == 0xFF && (b[1].toInt() and 0xFF) == 0xFE -> String(
                b,
                2,
                b.size - 2,
                Charsets.UTF_16LE,
            )

            b.size >= 2 && (b[0].toInt() and 0xFF) == 0xFE && (b[1].toInt() and 0xFF) == 0xFF -> String(
                b,
                2,
                b.size - 2,
                Charsets.UTF_16BE,
            )

            else -> String(b, Charsets.UTF_8).let { if (it.contains('�')) String(b, Charsets.ISO_8859_1) else it }
        }
        return s.removePrefix("\uFEFF")
    }

    /** CSV, TSV, semicolon or pipe separated: the delimiter is picked from the first lines. */
    fun delimitedRows(text: String): List<List<String>> {
        val lines = text.lines()
        val sample = lines.take(40).joinToString("\n")
        val delim = listOf('\t', ',', ';', '|').maxByOrNull { d -> sample.count { it == d } } ?: ','
        return lines.map { split(it, delim) }
    }

    fun split(line: String, delim: Char): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        var q = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                q && c == '"' && i + 1 < line.length && line[i + 1] == '"' -> {
                    sb.append('"')
                    i++
                }

                c == '"' -> q = !q

                !q && c == delim -> {
                    out += sb.toString().trim()
                    sb.clear()
                }

                else -> sb.append(c)
            }
            i++
        }
        out += sb.toString().trim()
        return out
    }

    /** Rows of every HTML table (bank "xls" files are often HTML). */
    fun htmlRows(html: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        Regex(
            "<tr[^>]*>(.*?)</tr>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        ).findAll(html).forEach { tr ->
            val cells = Regex("<t[dh][^>]*>(.*?)</t[dh]>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .findAll(tr.groupValues[1]).map { cleanHtml(it.groupValues[1]) }.toList()
            if (cells.isNotEmpty()) rows += cells
        }
        return rows
    }

    private fun cleanHtml(s: String) =
        s.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), " ").replace(Regex("<[^>]+>"), "")
            .replace("&nbsp;", " ").replace(
                "&amp;",
                "&",
            ).replace("&lt;", "<").replace("&gt;", ">").replace("&#39;", "'").replace("&quot;", "\"")
            .replace(Regex("\\s+"), " ").trim()

    /** Plain decimal text for a number cell (no "1.0E4"). */
    fun numText(d: Double): String = if (d.isNaN() || d.isInfinite()) {
        ""
    } else {
        BigDecimal(d).setScale(6, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    }

    // ---------------- .xlsx (Office Open XML) ----------------

    object Xlsx {
        private const val MAX_ENTRY_BYTES = 20_000_000
        private const val MAX_TOTAL_BYTES = 40_000_000
        private const val MAX_ENTRIES = 256

        fun read(bytes: ByteArray): List<List<String>> {
            val files = HashMap<String, ByteArray>()
            ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
                var e = z.nextEntry
                var entries = 0
                var total = 0
                while (e != null) {
                    entries++
                    require(entries <= MAX_ENTRIES) { "Excel file has too many parts" }
                    if (!e.isDirectory) {
                        val part = readPart(z, MAX_TOTAL_BYTES - total)
                        total += part.size
                        files[e.name.removePrefix("/")] = part
                    }
                    e = z.nextEntry
                }
            }
            val shared = files["xl/sharedStrings.xml"]?.let { sharedStrings(it) } ?: emptyList()
            val sheetPath = firstSheetPath(files) ?: error("no worksheet")
            return sheet(files[sheetPath] ?: error("missing $sheetPath"), shared)
        }

        private fun readPart(z: ZipInputStream, remaining: Int): ByteArray {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8_192)
            while (true) {
                val n = z.read(buffer)
                if (n < 0) break
                require(out.size() + n <= minOf(MAX_ENTRY_BYTES, remaining)) {
                    "Excel file is too large after opening"
                }
                out.write(buffer, 0, n)
            }
            return out.toByteArray()
        }

        private fun doc(b: ByteArray) = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            // A statement file comes from outside: never let its XML pull in other files or web addresses (XXE).
            // Parsers that don't know a feature throw; the remaining ones still apply.
            isExpandEntityReferences = false
            listOf(
                "http://apache.org/xml/features/disallow-doctype-decl" to true,
                "http://xml.org/sax/features/external-general-entities" to false,
                "http://xml.org/sax/features/external-parameter-entities" to false,
                "http://apache.org/xml/features/nonvalidating/load-external-dtd" to false,
            ).forEach { (f, v) -> runCatching { setFeature(f, v) } }
        }.newDocumentBuilder().parse(ByteArrayInputStream(b))

        private fun firstSheetPath(files: Map<String, ByteArray>): String? {
            runCatching {
                val wb = doc(files["xl/workbook.xml"] ?: error("not a valid Excel file (no workbook)"))
                val rid = (wb.getElementsByTagName("sheet").item(0) as Element).getAttribute("r:id")
                val rels = doc(
                    files["xl/_rels/workbook.xml.rels"] ?: error("not a valid Excel file (no sheet list)"),
                ).getElementsByTagName("Relationship")
                for (i in 0 until rels.length) {
                    val r = rels.item(i) as Element
                    if (r.getAttribute("Id") == rid) {
                        val t = r.getAttribute("Target").removePrefix("/")
                        return if (t.startsWith("xl/")) t else "xl/$t"
                    }
                }
            }
            return files.keys.filter { it.startsWith("xl/worksheets/sheet") }.minOrNull()
        }

        private fun sharedStrings(b: ByteArray): List<String> {
            val si = doc(b).getElementsByTagName("si")
            return (0 until si.length).map { i ->
                val ts = (si.item(i) as Element).getElementsByTagName("t")
                (0 until ts.length).joinToString("") { ts.item(it).textContent }
            }
        }

        private fun colIndex(ref: String): Int {
            var n = 0
            for (c in ref) {
                if (c.isLetter()) n = n * 26 + (c.uppercaseChar() - 'A' + 1) else break
            }
            return n - 1
        }

        private fun sheet(b: ByteArray, shared: List<String>): List<List<String>> {
            val rows = doc(b).getElementsByTagName("row")
            val out = mutableListOf<List<String>>()
            for (i in 0 until rows.length) {
                val cells = (rows.item(i) as Element).getElementsByTagName("c")
                val row = ArrayList<String>()
                for (j in 0 until cells.length) {
                    val c = cells.item(j) as Element
                    val col = c.getAttribute("r").let { if (it.isBlank()) row.size else colIndex(it) }
                    val t = c.getAttribute("t")
                    val v = c.getElementsByTagName("v").item(0)?.textContent ?: ""
                    val value = when (t) {
                        "s" -> v.toIntOrNull()?.let { shared.getOrNull(it) } ?: ""

                        "inlineStr" -> c.getElementsByTagName("t").let { ts ->
                            (0 until ts.length).joinToString("") { ts.item(it).textContent }
                        }

                        "str", "b", "e" -> v

                        else -> v.toDoubleOrNull()?.let { numText(it) } ?: v
                    }
                    while (row.size < col) row += ""
                    if (col < row.size) row[col] = value else row += value
                }
                out += row
            }
            return out
        }
    }

    // ---------------- .xls (BIFF8 inside an OLE compound file) ----------------

    object Xls {
        fun read(bytes: ByteArray): List<List<String>> = biff(workbookStream(bytes))

        private fun le(b: ByteArray) = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)

        /** Extracts the "Workbook" (or "Book") stream from the compound file. */
        private fun workbookStream(b: ByteArray): ByteArray {
            val h = le(b)
            val secSize = 1 shl h.getShort(0x1E).toInt()
            val miniSize = 1 shl h.getShort(0x20).toInt()
            val numFat = h.getInt(0x2C)
            val dirStart = h.getInt(0x30)
            val cutoff = h.getInt(0x38)
            val miniFatStart = h.getInt(0x3C)
            var difatNext = h.getInt(0x44)
            fun sectorOff(s: Int) = (s + 1).toLong() * secSize
            val fatSectors = ArrayList<Int>()
            for (i in 0 until 109) {
                val s = h.getInt(0x4C + i * 4)
                if (s >= 0) fatSectors += s
            }
            var guard = 0
            while (difatNext >= 0 && fatSectors.size < numFat && guard++ < 1000) {
                val o = sectorOff(difatNext).toInt()
                for (i in 0 until secSize / 4 - 1) {
                    val s = h.getInt(o + i * 4)
                    if (s >= 0) fatSectors += s
                }
                difatNext = h.getInt(o + secSize - 4)
            }
            val fat = IntArray(fatSectors.size * secSize / 4)
            fatSectors.forEachIndexed { k, s ->
                val o = sectorOff(s).toInt()
                for (i in 0 until secSize / 4) {
                    if (o +
                        i * 4 +
                        4 <=
                        b.size
                    ) {
                        fat[k * secSize / 4 + i] = h.getInt(o + i * 4)
                    }
                }
            }
            fun chain(start: Int): List<Int> {
                val l = ArrayList<Int>()
                var s = start
                var g = 0
                while (s >= 0 && s < fat.size && g++ < 1_000_000) {
                    l += s
                    s = fat[s]
                }
                return l
            }
            fun readChain(start: Int, size: Long): ByteArray {
                val out = ByteArrayOutputStream()
                for (s in chain(start)) {
                    val o = sectorOff(s).toInt()
                    out.write(b, o, minOf(secSize, b.size - o))
                }
                val all = out.toByteArray()
                return if (size in 0..all.size.toLong()) all.copyOf(size.toInt()) else all
            }
            val dir = readChain(dirStart, -1)
            val d = le(dir)
            data class DirEntry(val name: String, val start: Int, val size: Long)
            val entries = (0 until dir.size / 128).map { i ->
                val o = i * 128
                val nameLen = (d.getShort(o + 0x40).toInt() and 0xFFFF).coerceIn(0, 64)
                val name = String(dir, o, maxOf(0, nameLen - 2), Charsets.UTF_16LE)
                DirEntry(name, d.getInt(o + 0x74), d.getInt(o + 0x78).toLong() and 0xFFFFFFFFL)
            }
            val wb =
                entries.firstOrNull { it.name.equals("Workbook", true) }
                    ?: entries.firstOrNull { it.name.equals("Book", true) }
                    ?: error("not an Excel workbook")
            if (wb.size >= cutoff) return readChain(wb.start, wb.size)
            // small stream: lives in the mini stream (root entry's data), indexed by the mini FAT
            val root = entries[0]
            val ministream = readChain(root.start, root.size)
            val miniFatBytes = readChain(miniFatStart, -1)
            val mf = le(miniFatBytes)
            val miniFat = IntArray(miniFatBytes.size / 4) { mf.getInt(it * 4) }
            val out = ByteArrayOutputStream()
            var s = wb.start
            var g = 0
            while (s >= 0 && s < miniFat.size && g++ < 1_000_000) {
                val o = s * miniSize
                if (o < ministream.size) out.write(ministream, o, minOf(miniSize, ministream.size - o))
                s = miniFat[s]
            }
            return out.toByteArray().copyOf(wb.size.toInt())
        }

        /** Reads cells of the first worksheet. */
        private fun biff(w: ByteArray): List<List<String>> {
            val b = le(w)
            data class Rec(val id: Int, val data: ByteArray)
            val recs = ArrayList<Rec>()
            var p = 0
            while (p + 4 <= w.size) {
                val id = b.getShort(p).toInt() and 0xFFFF
                val len = b.getShort(p + 2).toInt() and 0xFFFF
                if (p + 4 + len > w.size) break
                recs += Rec(id, w.copyOfRange(p + 4, p + 4 + len))
                p += 4 + len
            }
            // shared strings (SST + CONTINUE records)
            val sst = ArrayList<String>()
            val si = recs.indexOfFirst { it.id == 0xFC }
            if (si >= 0) {
                val parts = mutableListOf(recs[si].data)
                var k = si + 1
                while (k < recs.size && recs[k].id == 0x3C) {
                    parts += recs[k].data
                    k++
                }
                readSst(parts, sst)
            }
            val cells = sortedMapOf<Int, TreeMap<Int, String>>()
            fun put(r: Int, c: Int, v: String) {
                cells.getOrPut(r) { TreeMap() }[c] = v
            }
            var bof = 0
            var pendingFormula: Pair<Int, Int>? = null
            for (r in recs) {
                val d = le(r.data)
                when (r.id) {
                    0x809 -> {
                        bof++
                        if (bof > 2) break
                    }

                    0x0A -> if (bof >= 2) break
                }
                if (bof < 2) continue
                when (r.id) {
                    0xFD -> put(d.getShort(0).u(), d.getShort(2).u(), sst.getOrElse(d.getInt(6)) { "" })

                    0x203 -> put(d.getShort(0).u(), d.getShort(2).u(), numText(d.getDouble(6)))

                    0x27E -> put(d.getShort(0).u(), d.getShort(2).u(), numText(rk(d.getInt(6))))

                    0xBD -> {
                        val row = d.getShort(0).u()
                        val first = d.getShort(2).u()
                        val n = (r.data.size - 6) / 6
                        for (i in 0 until n) put(row, first + i, numText(rk(d.getInt(4 + i * 6 + 2))))
                    }

                    0x204 -> {
                        val cch = d.getShort(6).u()
                        val flag = r.data[8].toInt()
                        val s = if (flag and 1 == 1) {
                            String(r.data, 9, cch * 2, Charsets.UTF_16LE)
                        } else {
                            String(r.data, 9, cch, Charsets.ISO_8859_1)
                        }
                        put(d.getShort(0).u(), d.getShort(2).u(), s)
                    }

                    0x06 -> {
                        val row = d.getShort(0).u()
                        val col = d.getShort(2).u()
                        if ((r.data[12].toInt() and 0xFF) == 0xFF && (r.data[13].toInt() and 0xFF) == 0xFF) {
                            if (r.data[6].toInt() == 0) pendingFormula = row to col
                        } else {
                            put(row, col, numText(d.getDouble(6)))
                        }
                    }

                    0x207 -> pendingFormula?.let { (row, col) ->
                        val cch = d.getShort(0).u()
                        val flag = r.data[2].toInt()
                        put(
                            row,
                            col,
                            if (flag and 1 == 1) {
                                String(r.data, 3, cch * 2, Charsets.UTF_16LE)
                            } else {
                                String(r.data, 3, cch, Charsets.ISO_8859_1)
                            },
                        )
                        pendingFormula = null
                    }
                }
            }
            return cells.values.map { m ->
                val l = ArrayList<String>()
                m.forEach { (c, v) ->
                    while (l.size < c) {
                        l += ""
                    }
                    l += v
                }
                l
            }
        }

        private fun Short.u() = toInt() and 0xFFFF

        private fun rk(v: Int): Double {
            val d = if (v and 2 != 0) (v shr 2).toDouble() else Double.fromBits((v.toLong() and 0xFFFFFFFCL) shl 32)
            return if (v and 1 != 0) d / 100 else d
        }

        /** SST strings may be split across CONTINUE records; a split inside characters starts with a new flags byte. */
        private fun readSst(parts: List<ByteArray>, out: MutableList<String>) {
            var pi = 0
            var pos = 8
            fun avail() = parts[pi].size - pos
            fun next() {
                pi++
                pos = 0
            }
            fun byte(): Int {
                if (avail() <= 0) next()
                return parts[pi][pos++].toInt() and 0xFF
            }
            fun u16(): Int {
                val a = byte()
                return a or (byte() shl 8)
            }
            fun u32(): Int {
                val a = u16()
                return a or (u16() shl 16)
            }
            fun skip(n: Int) {
                var k = n
                while (k > 0) {
                    if (avail() <= 0) next()
                    val t = minOf(k, avail())
                    pos += t
                    k -= t
                }
            }
            val count = ByteBuffer.wrap(parts[0]).order(ByteOrder.LITTLE_ENDIAN).getInt(4)
            repeat(count) {
                if (pi >= parts.size || (pi == parts.size - 1 && avail() <= 0)) return
                val cch = u16()
                var flags = byte()
                val runs = if (flags and 8 != 0) u16() else 0
                val ext = if (flags and 4 != 0) u32() else 0
                val sb = StringBuilder()
                var left = cch
                while (left > 0) {
                    if (avail() <= 0) {
                        next()
                        flags = byte()
                    }
                    val wide = flags and 1 != 0
                    val take = minOf(left, if (wide) avail() / 2 else avail())
                    if (wide) {
                        sb.append(String(parts[pi], pos, take * 2, Charsets.UTF_16LE))
                        pos += take * 2
                    } else {
                        sb.append(String(parts[pi], pos, take, Charsets.ISO_8859_1))
                        pos += take
                    }
                    left -= take
                }
                skip(runs * 4 + ext)
                out += sb.toString()
            }
        }
    }
}

/**
 * Reads transactions from the text of a PDF statement. Each transaction line starts with a date;
 * amounts are read from the end of the line (amount, then balance). Debit or credit is worked out
 * from the change in balance, or from Cr/Dr marks and words like "BY TRANSFER" / "DEPOSIT".
 */
object PdfStatement {
    private const val MON = "(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*"
    private val DATE = Regex(
        "^(\\d{1,2}[/.-]\\d{1,2}[/.-]\\d{2,4}|\\d{1,2}[ -]$MON[ ,-]*\\d{2,4}|\\d{4}-\\d{2}-\\d{2})",
        RegexOption.IGNORE_CASE,
    )
    private val MONEY =
        Regex(
            "(?<![\\w/.-])(-?\\d{1,3}(?:,\\d{2,3})*(?:\\.\\d{1,2})|-?\\d+\\.\\d{2})(\\s*(?:cr|dr)\\b)?",
            RegexOption.IGNORE_CASE,
        )
    private val CREDIT_WORDS =
        listOf(
            "by ", "cr ", "/cr/", "credit", "deposit", "neft cr", "imps cr", "rtgs cr", "int.pd",
            "interest", "refund", "reversal", "cash dep", "received",
        )

    private data class Tx(
        var date: String,
        var desc: StringBuilder,
        var amount: Double?,
        var balance: Double?,
        var mark: String?,
    )

    private fun money(s: String): Double? = BankImport.parseAmount(s)

    fun parse(lines: List<String>): BankImport.Parsed? {
        val txs = ArrayList<Tx>()
        var opening: Double? = null
        var cur: Tx? = null
        var extra = 0
        for (raw in lines) {
            val line = raw.replace(' ', ' ').replace(Regex("\\s+"), " ").trim()
            if (line.isBlank()) continue
            val low = line.lowercase()
            if (opening == null &&
                (low.contains("opening balance") || low.contains("balance b/f") || low.contains("brought forward"))
            ) {
                opening =
                    MONEY.findAll(line).lastOrNull()?.let { m ->
                        money(m.groupValues[1])?.let { if (m.groupValues[2].trim().equals("dr", true)) -it else it }
                    }
                continue
            }
            val dm = DATE.find(line)
            if (dm != null) {
                var rest = line.substring(dm.range.last + 1).trim()
                // value date
                DATE.find(rest)?.let { if (it.range.first == 0) rest = rest.substring(it.range.last + 1).trim() }
                val tx = Tx(dm.value, StringBuilder(), null, null, null)
                takeAmounts(rest, tx)
                txs += tx
                cur = tx
                extra = 0
            } else if (cur != null && extra < 3 && !isNoise(low)) {
                if (cur.amount == null) takeAmounts(line, cur) else cur.desc.append(' ').append(line)
                extra++
            }
        }
        val good = txs.filter { it.amount != null && it.amount != 0.0 }
        if (good.isEmpty()) return null
        var prev = opening
        val rows = good.map { t ->
            val amt = kotlin.math.abs(t.amount ?: 0.0)
            val before = prev
            val after = t.balance
            val credit: Boolean = when {
                t.mark != null -> t.mark == "cr"
                before != null && after != null && kotlin.math.abs(before + amt - after) < 0.011 -> true
                before != null && after != null && kotlin.math.abs(before - amt - after) < 0.011 -> false
                else -> CREDIT_WORDS.any { t.desc.toString().lowercase().contains(it) }
            }
            if (t.balance != null) prev = t.balance
            listOf(
                t.date,
                t.desc.toString().trim(),
                "",
                if (credit) "" else StatementReader.numText(amt),
                if (credit) StatementReader.numText(amt) else "",
                t.balance?.let { StatementReader.numText(it) } ?: "",
            )
        }
        return BankImport.Parsed(listOf("Date", "Narration", "Ref No", "Withdrawal", "Deposit", "Balance"), rows)
    }

    /** Pulls the trailing amount (and balance) off a line; whatever is before them is narration. */
    private fun takeAmounts(text: String, tx: Tx) {
        val ms = MONEY.findAll(text).toList()
        if (ms.isEmpty()) {
            tx.desc.append(' ').append(text)
            return
        }
        val tail = ms.takeLast(if (ms.size >= 2) 2 else 1)
        val first = tail.first()
        tx.desc.append(' ').append(text.substring(0, first.range.first).trim())
        if (tail.size == 2) {
            tx.amount = money(tail[0].groupValues[1])
            val bal = money(tail[1].groupValues[1])
            tx.balance = if (bal != null && tail[1].groupValues[2].trim().equals("dr", true)) -bal else bal
            tail[0].groupValues[2].trim().lowercase().takeIf { it.isNotEmpty() }?.let { tx.mark = it }
        } else {
            tx.amount = money(first.groupValues[1])
            first.groupValues[2].trim().lowercase().takeIf { it.isNotEmpty() }?.let { tx.mark = it }
        }
    }

    private fun isNoise(low: String) = listOf(
        "page ", "statement of", "account no", "generated on", "closing balance", "total",
        "this is a computer", "customer id", "ifsc",
    )
        .any { low.contains(it) }
}
