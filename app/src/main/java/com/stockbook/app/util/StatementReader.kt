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

    class PdfPasswordException(cause: Throwable? = null) : Exception(cause)

    /** What a file is, from its first bytes (not its name, which is often wrong for bank downloads). */
    private enum class Kind { PDF, XLSX, XLS, TEXT }

    private fun kindOf(b: ByteArray): Kind = when {
        b.size >= 4 && b.startsWith("%PD") -> Kind.PDF
        b.size >= 4 && b.startsWith("PK") -> Kind.XLSX
        b.size >= 8 && (b[0].toInt() and 0xFF) == 0xD0 && (b[1].toInt() and 0xFF) == 0xCF -> Kind.XLS
        else -> Kind.TEXT
    }

    private fun ByteArray.startsWith(s: String) = s.indices.all { this[it] == s[it].code.toByte() }

    fun read(bytes: ByteArray, password: String? = null): Result = runCatching {
        when (kindOf(bytes)) {
            Kind.PDF -> readPdf(bytes, password)
            Kind.XLSX -> tabular(Xlsx.read(bytes), "Excel (.xlsx)")
            Kind.XLS -> tabular(Xls.read(bytes), "Excel (.xls)")
            Kind.TEXT -> readText(decodeText(bytes))
        }
    }.getOrElse { e ->
        if (e is PdfPasswordException) {
            Result.NeedsPassword
        } else {
            Result.Error("Couldn't read this file (${e.message ?: e.javaClass.simpleName}).")
        }
    }

    /** CSV or tab-separated text, or an HTML table saved as ".xls" by many banks' websites. */
    private fun readText(text: String): Result = if (Regex("<table", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
        tabular(htmlRows(text), "Excel (.xls, web format)")
    } else {
        tabular(delimitedRows(text), "CSV / text")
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

    /**
     * A table read from a file never has more columns than this (wider cells are left out: no statement or import
     * needs them) or more cells than [MAX_CELLS], gaps included. A damaged or hostile file naming column "ZZZZZZ" or
     * row after row of far-off cells would otherwise fill memory with empty cells.
     */
    private const val MAX_COLS = 256
    private const val MAX_CELLS = 4_000_000

    /** [row] padded with empty cells up to [col] and [value] put there; false when it is beyond [MAX_COLS]. */
    private fun setCell(row: MutableList<String>, col: Int, value: String): Boolean {
        if (col !in 0 until MAX_COLS) return false
        while (row.size < col) row += ""
        if (col < row.size) row[col] = value else row += value
        return true
    }

    /** Counts a finished row's cells towards [MAX_CELLS]; returns the new total. */
    private fun counted(total: Long, row: List<String>): Long =
        (total + row.size).also { require(it <= MAX_CELLS) { "Excel file is too large after opening" } }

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

        /** "C7" is column 2; a reference past [MAX_COLS] (or not a column at all) is -1, and the cell is left out. */
        private fun colIndex(ref: String): Int {
            var n = 0
            for (c in ref) {
                if (c !in 'A'..'Z' && c !in 'a'..'z') break
                n = n * 26 + (c.uppercaseChar() - 'A' + 1)
                if (n > MAX_COLS) return -1
            }
            return n - 1
        }

        /** A cell's text: a shared string, text typed in the cell, or a number written plainly. */
        private fun cellText(c: Element, shared: List<String>): String {
            val v = c.getElementsByTagName("v").item(0)?.textContent ?: ""
            return when (c.getAttribute("t")) {
                "s" -> v.toIntOrNull()?.let { shared.getOrNull(it) } ?: ""

                "inlineStr" -> c.getElementsByTagName("t").let { ts ->
                    (0 until ts.length).joinToString("") { ts.item(it).textContent }
                }

                "str", "b", "e" -> v

                else -> v.toDoubleOrNull()?.let { numText(it) } ?: v
            }
        }

        private fun sheet(b: ByteArray, shared: List<String>): List<List<String>> {
            val rows = doc(b).getElementsByTagName("row")
            val out = mutableListOf<List<String>>()
            var total = 0L
            for (i in 0 until rows.length) {
                val row = row(rows.item(i) as Element, shared)
                total = counted(total, row)
                out += row
            }
            return out
        }

        /** One row's cells, each at its column ("C7" is the third); a cell without a reference follows the last. */
        private fun row(r: Element, shared: List<String>): List<String> {
            val cells = r.getElementsByTagName("c")
            val row = ArrayList<String>()
            for (j in 0 until cells.length) {
                val c = cells.item(j) as Element
                val ref = c.getAttribute("r")
                setCell(row, if (ref.isBlank()) row.size else colIndex(ref), cellText(c, shared))
            }
            return row
        }
    }

    // ---------------- .xls (BIFF8 inside an OLE compound file) ----------------

    object Xls {
        fun read(bytes: ByteArray): List<List<String>> = biff(workbookStream(bytes))

        private fun le(b: ByteArray) = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)

        /** Extracts the "Workbook" (or "Book") stream from the compound file. */
        private fun workbookStream(b: ByteArray): ByteArray = CompoundFile(b).workbook()

        /**
         * An OLE compound file, the container of an .xls: sectors of 512 or 4,096 bytes, a table (the FAT) saying
         * which sector follows which, a directory of named streams, and a mini stream of 64-byte sectors for small
         * streams. Every number in it is checked against the file's own size, so a damaged file is refused rather
         * than followed round a loop or into a table of a billion sectors.
         */
        private class CompoundFile(private val b: ByteArray) {
            private val h = le(b)
            private val secSize: Int

            // A file of n bytes has fewer than n / secSize sectors: no table, chain or stream in it can be longer.
            private val maxSectors: Int
            private val fat: IntArray

            init {
                val secShift = h.getShort(0x1E).toInt()
                require(secShift == 9 || secShift == 12) { "not an Excel workbook" }
                require(h.getShort(0x20).toInt() == 6) { "not an Excel workbook" }
                secSize = 1 shl secShift
                maxSectors = b.size / secSize + 1
                fat = readFat(fatSectors())
            }

            private fun sectorOff(s: Int) = (s + 1).toLong() * secSize

            /** Where the FAT is: up to 109 sectors listed in the header, then further lists chained after it. */
            private fun fatSectors(): List<Int> {
                val wanted = minOf(h.getInt(0x2C), maxSectors)
                val out = (0 until 109).map { h.getInt(0x4C + it * 4) }.filterTo(ArrayList()) { it >= 0 }
                var next = h.getInt(0x44)
                var guard = 0
                while (next >= 0 && out.size < wanted && guard++ < maxSectors) {
                    val o = sectorOff(next).toInt()
                    (0 until secSize / 4 - 1).map { h.getInt(o + it * 4) }.filterTo(out) { it >= 0 }
                    next = h.getInt(o + secSize - 4)
                }
                require(out.size <= maxSectors) { "damaged Excel file" }
                return out
            }

            private fun readFat(sectors: List<Int>): IntArray {
                val perSector = secSize / 4
                val table = IntArray(sectors.size * perSector)
                sectors.forEachIndexed { k, s ->
                    val o = sectorOff(s).toInt()
                    for (i in 0 until perSector) {
                        if (o + i * 4 + 4 <= b.size) table[k * perSector + i] = h.getInt(o + i * 4)
                    }
                }
                return table
            }

            /**
             * The sectors from [start] on, as [next] links them, to the first negative number. One that comes back to
             * a sector it has passed is damaged: followed blindly, a file of a few kilobytes was read as hundreds of
             * megabytes.
             */
            private fun chain(start: Int, next: IntArray): List<Int> {
                val l = ArrayList<Int>()
                val seen = BooleanArray(next.size)
                var s = start
                while (s >= 0 && s < next.size) {
                    require(!seen[s]) { "damaged Excel file" }
                    seen[s] = true
                    l += s
                    s = next[s]
                }
                return l
            }

            private fun readChain(start: Int, size: Long): ByteArray {
                val out = ByteArrayOutputStream()
                for (s in chain(start, fat)) {
                    val o = sectorOff(s).toInt()
                    out.write(b, o, minOf(secSize, b.size - o))
                }
                val all = out.toByteArray()
                return if (size in 0..all.size.toLong()) all.copyOf(size.toInt()) else all
            }

            private data class DirEntry(val name: String, val start: Int, val size: Long)

            private fun directory(): List<DirEntry> {
                val dir = readChain(h.getInt(0x30), -1)
                val d = le(dir)
                return (0 until dir.size / 128).map { i ->
                    val o = i * 128
                    val nameLen = (d.getShort(o + 0x40).toInt() and 0xFFFF).coerceIn(0, 64)
                    val name = String(dir, o, maxOf(0, nameLen - 2), Charsets.UTF_16LE)
                    DirEntry(name, d.getInt(o + 0x74), d.getInt(o + 0x78).toLong() and 0xFFFFFFFFL)
                }
            }

            fun workbook(): ByteArray {
                val entries = directory()
                val wb = entries.firstOrNull { it.name.equals("Workbook", true) }
                    ?: entries.firstOrNull { it.name.equals("Book", true) }
                    ?: error("not an Excel workbook")
                require(wb.size <= b.size) { "damaged Excel file" }
                return if (wb.size >= h.getInt(0x38)) readChain(wb.start, wb.size) else miniStream(entries[0], wb)
            }

            /** A small stream lives in the mini stream (the root entry's data), its sectors linked by the mini FAT. */
            private fun miniStream(root: DirEntry, wb: DirEntry): ByteArray {
                val ministream = readChain(root.start, root.size)
                val miniFatBytes = readChain(h.getInt(0x3C), -1)
                val mf = le(miniFatBytes)
                val miniFat = IntArray(miniFatBytes.size / 4) { mf.getInt(it * 4) }
                val out = ByteArrayOutputStream()
                for (s in chain(wb.start, miniFat)) {
                    val o = s * MINI_SECTOR
                    if (o < ministream.size) out.write(ministream, o, minOf(MINI_SECTOR, ministream.size - o))
                }
                return out.toByteArray().copyOf(wb.size.toInt())
            }

            private companion object {
                const val MINI_SECTOR = 64
            }
        }

        private class Rec(val id: Int, val data: ByteArray)

        /** Reads cells of the first worksheet. */
        private fun biff(w: ByteArray): List<List<String>> {
            val recs = records(w)
            val sheet = Sheet(sharedStrings(recs))
            firstSheet(recs).forEach(sheet::take)
            return sheet.rows()
        }

        /** The stream as records: a 2-byte type, a 2-byte length and that many bytes; a cut-off last one is left out. */
        private fun records(w: ByteArray): List<Rec> {
            val b = le(w)
            val recs = ArrayList<Rec>()
            var p = 0
            while (p + 4 <= w.size) {
                val len = b.getShort(p + 2).u()
                if (p + 4 + len > w.size) break
                recs += Rec(b.getShort(p).u(), w.copyOfRange(p + 4, p + 4 + len))
                p += 4 + len
            }
            return recs
        }

        /** The workbook's shared strings: an SST record and the CONTINUE records after it. */
        private fun sharedStrings(recs: List<Rec>): List<String> {
            val si = recs.indexOfFirst { it.id == SST }
            if (si < 0) return emptyList()
            val parts = listOf(recs[si].data) + recs.drop(si + 1).takeWhile { it.id == CONTINUE }.map { it.data }
            return SstReader(parts).read()
        }

        /** The records of the first worksheet: after the workbook's own BOF and the sheet's, up to its end (EOF). */
        private fun firstSheet(recs: List<Rec>): List<Rec> {
            val starts = recs.indices.filter { recs[it].id == BOF }
            if (starts.size < 2) return emptyList()
            val from = starts[1]
            val end = (from + 1 until recs.size).firstOrNull { recs[it].id == BOF || recs[it].id == EOF } ?: recs.size
            return recs.subList(from + 1, end)
        }

        /** The cells of a worksheet as its records give them. */
        private class Sheet(private val sst: List<String>) {
            private val cells = sortedMapOf<Int, TreeMap<Int, String>>()

            // A formula whose text result comes in the next STRING record.
            private var pendingFormula: Pair<Int, Int>? = null

            private fun put(r: Int, c: Int, v: String) {
                cells.getOrPut(r) { TreeMap() }[c] = v
            }

            fun take(r: Rec) {
                val d = le(r.data)
                when (r.id) {
                    0xFD -> put(d.getShort(0).u(), d.getShort(2).u(), sst.getOrElse(d.getInt(6)) { "" })

                    0x203 -> put(d.getShort(0).u(), d.getShort(2).u(), numText(d.getDouble(6)))

                    0x27E -> put(d.getShort(0).u(), d.getShort(2).u(), numText(rk(d.getInt(6))))

                    0xBD -> mulRk(r.data, d)

                    0x204 -> put(d.getShort(0).u(), d.getShort(2).u(), text(r.data, 9, d.getShort(6).u(), r.data[8]))

                    0x06 -> formula(r.data, d)

                    0x207 -> pendingFormula?.let { (row, col) ->
                        put(row, col, text(r.data, 3, d.getShort(0).u(), r.data[2]))
                        pendingFormula = null
                    }
                }
            }

            /** Several numbers in a row of cells. */
            private fun mulRk(data: ByteArray, d: ByteBuffer) {
                val row = d.getShort(0).u()
                val first = d.getShort(2).u()
                val n = (data.size - 6) / 6
                for (i in 0 until n) put(row, first + i, numText(rk(d.getInt(4 + i * 6 + 2))))
            }

            /** A formula's number, or a note that its text comes next. */
            private fun formula(data: ByteArray, d: ByteBuffer) {
                val row = d.getShort(0).u()
                val col = d.getShort(2).u()
                if ((data[12].toInt() and 0xFF) == 0xFF && (data[13].toInt() and 0xFF) == 0xFF) {
                    if (data[6].toInt() == 0) pendingFormula = row to col
                } else {
                    put(row, col, numText(d.getDouble(6)))
                }
            }

            /** [cch] characters at [at]: two bytes each when [flags] says so, else one. */
            private fun text(data: ByteArray, at: Int, cch: Int, flags: Byte) = if (flags.toInt() and 1 == 1) {
                String(data, at, cch * 2, Charsets.UTF_16LE)
            } else {
                String(data, at, cch, Charsets.ISO_8859_1)
            }

            fun rows(): List<List<String>> {
                var total = 0L
                return cells.values.map { m ->
                    val l = ArrayList<String>()
                    m.forEach { (c, v) -> setCell(l, c, v) }
                    total = counted(total, l)
                    l
                }
            }
        }

        private fun Short.u() = toInt() and 0xFFFF

        private fun rk(v: Int): Double {
            val d = if (v and 2 != 0) (v shr 2).toDouble() else Double.fromBits((v.toLong() and 0xFFFFFFFCL) shl 32)
            return if (v and 1 != 0) d / 100 else d
        }

        /**
         * The shared strings, which may be split across CONTINUE records; a split inside a string's characters starts
         * the next record with a new flags byte (one or two bytes a character).
         */
        private class SstReader(private val parts: List<ByteArray>) {
            private var pi = 0
            private var pos = 8

            private fun avail() = parts[pi].size - pos

            private fun next() {
                pi++
                pos = 0
            }

            private fun byte(): Int {
                if (avail() <= 0) next()
                return parts[pi][pos++].toInt() and 0xFF
            }

            private fun u16(): Int = byte() or (byte() shl 8)

            private fun u32(): Int = u16() or (u16() shl 16)

            private fun skip(n: Int) {
                var k = n
                while (k > 0) {
                    if (avail() <= 0) next()
                    val t = minOf(k, avail())
                    pos += t
                    k -= t
                }
            }

            private fun ended() = pi >= parts.size || (pi == parts.size - 1 && avail() <= 0)

            fun read(): List<String> {
                val out = ArrayList<String>()
                val count = ByteBuffer.wrap(parts[0]).order(ByteOrder.LITTLE_ENDIAN).getInt(4)
                var n = 0
                while (n++ < count && !ended()) out += string()
                return out
            }

            private fun string(): String {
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
                    // A record that ends in half a character is damaged; reading on would never move.
                    require(take > 0) { "damaged Excel file" }
                    sb.append(String(parts[pi], pos, if (wide) take * 2 else take, if (wide) UTF16 else LATIN1))
                    pos += if (wide) take * 2 else take
                    left -= take
                }
                skip(runs * 4 + ext)
                return sb.toString()
            }

            private companion object {
                val UTF16 = Charsets.UTF_16LE
                val LATIN1 = Charsets.ISO_8859_1
            }
        }

        private const val BOF = 0x809
        private const val EOF = 0x0A
        private const val SST = 0xFC
        private const val CONTINUE = 0x3C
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
        val scan = Scan()
        lines.forEach(scan::line)
        val good = scan.txs.filter { it.amount != null && it.amount != 0.0 }
        if (good.isEmpty()) return null
        var prev = scan.opening
        val rows = good.map { t ->
            val amt = kotlin.math.abs(t.amount ?: 0.0)
            val credit = isCredit(t, prev, amt)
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

    /**
     * Money in or out: the Cr/Dr mark when there is one, else whichever way the running balance moved from [before],
     * else words in the narration.
     */
    private fun isCredit(t: Tx, before: Double?, amt: Double): Boolean {
        val after = t.balance
        return when {
            t.mark != null -> t.mark == "cr"
            before != null && after != null && kotlin.math.abs(before + amt - after) < 0.011 -> true
            before != null && after != null && kotlin.math.abs(before - amt - after) < 0.011 -> false
            else -> CREDIT_WORDS.any { t.desc.toString().lowercase().contains(it) }
        }
    }

    /**
     * The statement's text read line by line: the opening balance, each line that starts with a date as a new
     * transaction, and up to three lines after it as the rest of its narration and amounts.
     */
    private class Scan {
        val txs = ArrayList<Tx>()
        var opening: Double? = null
        private var cur: Tx? = null
        private var extra = 0

        fun line(raw: String) {
            val line = raw.replace(' ', ' ').replace(Regex("\\s+"), " ").trim()
            if (line.isBlank()) return
            val low = line.lowercase()
            if (opening == null && OPENING_WORDS.any { low.contains(it) }) {
                opening = MONEY.findAll(line).lastOrNull()?.let(::signedMoney)
                return
            }
            val dm = DATE.find(line)
            val last = cur
            if (dm != null) {
                start(line.substring(dm.range.last + 1).trim(), dm.value)
            } else if (last != null && extra < 3 && !isNoise(low)) {
                if (last.amount == null) takeAmounts(line, last) else last.desc.append(' ').append(line)
                extra++
            }
        }

        /** An amount with "Dr" after it is money out. */
        private fun signedMoney(m: MatchResult): Double? =
            money(m.groupValues[1])?.let { if (m.groupValues[2].trim().equals("dr", true)) -it else it }

        private fun start(afterDate: String, date: String) {
            var rest = afterDate
            // a value date after the transaction date
            DATE.find(rest)?.let { if (it.range.first == 0) rest = rest.substring(it.range.last + 1).trim() }
            val tx = Tx(date, StringBuilder(), null, null, null)
            takeAmounts(rest, tx)
            txs += tx
            cur = tx
            extra = 0
        }
    }

    private val OPENING_WORDS = listOf("opening balance", "balance b/f", "brought forward")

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
