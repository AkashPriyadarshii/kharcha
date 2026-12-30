package io.kharcha.logic

import org.dhatim.fastexcel.reader.Cell
import org.dhatim.fastexcel.reader.ReadableWorkbook
import org.dhatim.fastexcel.reader.ReadingOptions
import org.dhatim.fastexcel.reader.Row
import org.dhatim.fastexcel.reader.Sheet
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.LocalDate
import java.util.Locale
import java.util.zip.ZipInputStream

/** Closed set of the JS `{ error }` strings returned by [StatementXlsx]. */
enum class XlsxError(val code: String) {
    NO_SHEET("no-sheet"),
    UNREADABLE("unreadable"),
}

/** Port of the JS union `{ csvText; sheetName } | { error }`. */
sealed interface XlsxToCsvResult {
    data class Success(val csvText: String, val sheetName: String) : XlsxToCsvResult
    data class Failure(val error: XlsxError) : XlsxToCsvResult
}

/**
 * Port of `statementXlsx.ts`: XLSX bytes in, CSV text out, so XLSX imports
 * reuse [StatementTable.parseStatementCsv] with zero drift.
 *
 * The CSV text mirrors the SheetJS `sheet_to_csv` output the JS oracle
 * produced (SheetJS 0.20.2): the used range is the worksheet `<dimension>`
 * when present (it wins outright), otherwise the union of every present
 * row/cell element; every row spans that column range, fields are quoted only
 * when they contain `,`, `\n` or `"` (a lone `\r` is NOT quoted - legacy quirk
 * preserved), blank rows are kept, and a literal `ID` field is quoted.
 *
 * Cell text mirrors SheetJS `format_cell`: the SSF tokenizer and its number
 * and date writers are ported, so fractions, scientific notation, phone
 * masks, conditional sections, elapsed `[h]` time, Buddhist era years, the
 * fake 1900-02-29 (serial 60), day 0 (`1900-01-00` for time-only serials) and
 * the 1904 date system render exactly like the oracle. Date formats render
 * through the ported SSF writer, except builtin format 14 (`m/d/yy`), which
 * the JS side normalized with `dateNF: "yyyy-mm-dd"`.
 *
 * Known divergence (documented, not silently fixed):
 * - Excel General display caps at ~11 significant digits in SheetJS; this
 *   port uses JS `Number.toString` ([JsCompat.jsNumberToString]).
 */
object StatementXlsx {

    /**
     * Converts a workbook to the CSV text of its first mappable sheet.
     *
     * - Iterates all sheets in workbook order and returns the first sheet
     *   whose CSV text is non-blank and whose header row maps
     *   ([StatementTable.mapStatementHeaders]). Cover/instruction and blank
     *   sheets are skipped. No mappable sheet -> [XlsxError.NO_SHEET].
     * - SheetJS throws on corrupt input but yields an empty workbook for a
     *   zero-length buffer; the empty-buffer case therefore yields
     *   [XlsxError.NO_SHEET] (see [workbookSheetCsvTexts]), everything else
     *   that throws maps to [XlsxError.UNREADABLE].
     * - Only [Exception] is caught (mirroring the non-fatal JS cases); a JVM
     *   [Error] such as OutOfMemoryError still propagates.
     * - Atomic: callers get either complete [XlsxToCsvResult.Success.csvText]
     *   or a failure, never partial text.
     */
    fun xlsxArrayBufferToCsvText(buf: ByteArray): XlsxToCsvResult {
        try {
            for ((sheetName, csvText) in workbookSheetCsvTexts(buf)) {
                if (JsCompat.trimJs(csvText).isEmpty()) continue
                if (StatementTable.parseStatementCsv(csvText).header == null) continue
                return XlsxToCsvResult.Success(csvText, sheetName)
            }
        } catch (_: Exception) {
            return XlsxToCsvResult.Failure(XlsxError.UNREADABLE)
        }
        return XlsxToCsvResult.Failure(XlsxError.NO_SHEET)
    }

    /**
     * Enumerates every worksheet of a workbook as `sheet name to CSV text`,
     * in workbook order (blank sheets included), using the same sheet-to-CSV
     * logic, dimension seeding and number/date formatting as
     * [xlsxArrayBufferToCsvText]. Cell dates honor the workbook's 1904 date
     * system (`ReadableWorkbook.isDate1904`), exactly as SheetJS read does.
     * This is the seam `statementSheetPick` needs to build per-sheet
     * candidates and offer a manual sheet picker.
     *
     * A zero-length buffer yields an empty list, mirroring SheetJS `read` on
     * empty input (an empty workbook). Unreadable input throws
     * `org.dhatim.fastexcel.reader.ExcelReaderException` (or an
     * `IOException`), so callers can map it to `unreadable` rather than
     * conflating it with `no-sheet`.
     *
     * Untrusted input is bounded, never trusted: the zip central directory's
     * declared sizes are capped before the package is opened
     * ([checkDeclaredEntrySizes]) and every sheet is streamed with row, cell
     * and CSV-char budgets ([sheetToCsv]). Past a cap the package is
     * unreadable - an [IOException] is thrown, never a truncated result.
     */
    fun workbookSheetCsvTexts(buf: ByteArray): List<Pair<String, String>> {
        if (buf.isEmpty()) return emptyList()
        checkDeclaredEntrySizes(buf)
        val dimensions = readSheetDimensions(buf)
        // withCellFormat=true: number formats are needed to render cells.
        return ReadableWorkbook(ByteArrayInputStream(buf), ReadingOptions(true, false)).use { workbook ->
            val date1904 = workbook.isDate1904
            val sheets = workbook.sheets.iterator()
            var index = 0
            var csvChars = 0L
            val result = mutableListOf<Pair<String, String>>()
            while (sheets.hasNext()) {
                val sheet = sheets.next()
                val csvText = sheetToCsv(sheet, dimensions.getOrNull(index++), date1904)
                csvChars += csvText.length
                if (csvChars > MAX_WORKBOOK_CSV_CHARS) {
                    throw SheetTooLargeException("workbook CSV text exceeds $MAX_WORKBOOK_CSV_CHARS chars")
                }
                result.add(sheet.name to csvText)
            }
            result
        }
    }

    // ---------------------------------------------------------------- sheets

    /** 0-based inclusive used range of one worksheet. */
    private data class UsedRange(val minRow: Int, val maxRow: Int, val minCol: Int, val maxCol: Int)

    private data class CellPos(val row: Int, val col: Int)

    /**
     * Per-sheet `<dimension ref>` hints in workbook order (null when a sheet
     * part or its dimension element is absent). fastexcel does not expose the
     * dimension, but SheetJS seeds its `!ref` with it, so it is read from the
     * raw package here.
     */
    private fun readSheetDimensions(buf: ByteArray): List<UsedRange?> {
        val parts = HashMap<String, String>()
        var readTotal = 0
        try {
            ZipInputStream(ByteArrayInputStream(buf)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    val bytes: ByteArray? = when {
                        name == "xl/workbook.xml" || name == "xl/_rels/workbook.xml.rels" ->
                            zip.readCapped(MAX_ZIP_ENTRY_BYTES) ?: throw ZipEntryTooLargeException(name)
                        name.startsWith("xl/worksheets/") && name.endsWith(".xml") ->
                            // The dimension element is near the top; do not hold whole sheets.
                            zip.readPrefix(DIMENSION_PREFIX_BYTES)
                        else -> null
                    }
                    if (bytes != null) {
                        readTotal += bytes.size
                        if (readTotal > MAX_ZIP_TOTAL_BYTES) throw ZipEntryTooLargeException(name)
                        parts[name] = bytes.toString(Charsets.UTF_8)
                    }
                }
            }
        } catch (e: ZipEntryTooLargeException) {
            // Oversized parts are reported as unreadable, never truncated.
            throw e
        } catch (_: Exception) {
            // A broken package is reported by the real reader as unreadable.
            return emptyList()
        }

        val workbook = parts["xl/workbook.xml"] ?: return emptyList()
        val rels = parts["xl/_rels/workbook.xml.rels"] ?: ""
        val targets = HashMap<String, String>()
        Regex("<Relationship\\b[^>]*>").findAll(rels).forEach { m ->
            val tag = m.value
            val id = attr(tag, "Id")
            val target = attr(tag, "Target")
            if (id != null && target != null) targets[id] = target
        }

        val result = mutableListOf<UsedRange?>()
        Regex("<sheet\\b[^>]*>").findAll(workbook).forEach { m ->
            val tag = m.value
            val rid = Regex("(?:\\w+:)?id=\"([^\"]+)\"").find(tag)?.groupValues?.get(1)
            val part = rid?.let { targets[it] }?.let { normalizePart(it) }
            val xml = part?.let { parts[it] }
            val ref = xml?.let {
                Regex("<(?:\\w+:)?dimension\\b[^>]*\\bref=\"([^\"]+)\"").find(it)?.groupValues?.get(1)
            }
            result.add(ref?.let { decodeRange(it) })
        }
        return result
    }

    private fun ZipInputStream.readPrefix(limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        while (out.size() < limit) {
            val n = read(chunk, 0, minOf(chunk.size, limit - out.size()))
            if (n < 0) break
            out.write(chunk, 0, n)
        }
        return out.toByteArray()
    }

    /**
     * Untrusted zip entries: cap what one part and the whole package may make
     * this reader hold. Worksheet XML is only ever read as a
     * [DIMENSION_PREFIX_BYTES] prefix, so the per-entry cap effectively guards
     * workbook.xml and its rels.
     */
    private const val MAX_ZIP_ENTRY_BYTES = 8 * 1024 * 1024
    private const val MAX_ZIP_TOTAL_BYTES = 32 * 1024 * 1024
    private const val DIMENSION_PREFIX_BYTES = 64 * 1024

    /**
     * Decompressed-size bounds for the real read path. fastexcel decompresses
     * whole package parts (shared strings, styles, each sheet's XML), so a
     * 16 MB zip at a few hundred times deflate ratio could otherwise expand to
     * multiple GB. Declared central-directory sizes are capped before the
     * package is opened ([checkDeclaredEntrySizes]) and sheet rows are streamed
     * under their own budgets ([sheetToCsv]).
     */
    private const val MAX_READ_ENTRY_BYTES = 32 * 1024 * 1024
    private const val MAX_READ_TOTAL_BYTES = 128 * 1024 * 1024
    private const val MAX_SHEET_CELLS_READ = 2_000_000L
    private const val MAX_SHEET_CSV_CHARS = 32 * 1024 * 1024
    private const val MAX_WORKBOOK_CSV_CHARS = 64 * 1024 * 1024

    /** An untrusted zip part past the read caps; callers map it to `unreadable`. */
    private class ZipEntryTooLargeException(entryName: String) :
        IOException("XLSX zip entry exceeds the read cap: $entryName")

    /** An untrusted sheet past the streaming read caps; callers map it to `unreadable`. */
    private class SheetTooLargeException(detail: String) :
        IOException("XLSX sheet exceeds the read cap: $detail")

    /** [readPrefix] that refuses an entry larger than [limit] instead of truncating it. */
    private fun ZipInputStream.readCapped(limit: Int): ByteArray? {
        val bytes = readPrefix(limit + 1)
        return if (bytes.size > limit) null else bytes
    }

    /**
     * Rejects a package whose central directory declares an entry (or the
     * archive as a whole) past [MAX_READ_ENTRY_BYTES]/[MAX_READ_TOTAL_BYTES],
     * before fastexcel can materialize it. Declared sizes alone cannot prove
     * safety (a hostile zip may understate them), but they are the only bound
     * available for parts fastexcel decompresses whole; worksheet rows are
     * additionally bounded while streamed ([sheetToCsv]).
     *
     * A buffer that is not a readable zip is left for the real reader to
     * reject, so malformed input keeps its existing error contract.
     */
    private fun checkDeclaredEntrySizes(buf: ByteArray) {
        val eocd = findEndOfCentralDirectory(buf) ?: return
        var cdOffset = readU32(buf, eocd + 16)
        var cdSize = readU32(buf, eocd + 12)
        if (cdOffset == U32_MAX || cdSize == U32_MAX) {
            // ZIP64: the 20-byte locator sits immediately before the EOCD.
            val locator = eocd - 20
            if (locator < 0 || readU32(buf, locator) != ZIP64_LOCATOR_SIGNATURE) {
                throw ZipEntryTooLargeException("zip64")
            }
            val z64 = readU64(buf, locator + 8)
            if (z64 < 0 || z64 > buf.size - 56 || readU32(buf, z64.toInt()) != ZIP64_EOCD_SIGNATURE) {
                throw ZipEntryTooLargeException("zip64")
            }
            cdSize = readU64(buf, z64.toInt() + 40)
            cdOffset = readU64(buf, z64.toInt() + 48)
        }
        if (cdOffset < 0 || cdSize < 0 || cdOffset + cdSize > buf.size) return
        var pos = cdOffset.toInt()
        val end = (cdOffset + cdSize).toInt()
        var total = 0L
        while (pos + 46 <= end) {
            if (readU32(buf, pos) != CENTRAL_DIRECTORY_SIGNATURE) return
            val nameLen = readU16(buf, pos + 28)
            val extraLen = readU16(buf, pos + 30)
            val commentLen = readU16(buf, pos + 32)
            val next = pos + 46 + nameLen + extraLen + commentLen
            if (next <= pos || next > end) return
            var size = readU32(buf, pos + 24)
            if (size == U32_MAX) size = zip64UncompressedSize(buf, pos + 46 + nameLen, extraLen)
            val name = String(buf, pos + 46, nameLen, Charsets.UTF_8)
            if (size < 0 || size > MAX_READ_ENTRY_BYTES) throw ZipEntryTooLargeException(name)
            total += size
            if (total > MAX_READ_TOTAL_BYTES) throw ZipEntryTooLargeException(name)
            pos = next
        }
    }

    /** Offset of the end-of-central-directory record, or null when absent. */
    private fun findEndOfCentralDirectory(buf: ByteArray): Int? {
        if (buf.size < 22) return null
        val first = maxOf(0, buf.size - 22 - 0xFFFF)
        for (pos in buf.size - 22 downTo first) {
            if (readU32(buf, pos) != EOCD_SIGNATURE) continue
            // A trailing comment may contain the signature; the length must line up.
            if (readU16(buf, pos + 20) == buf.size - pos - 22) return pos
        }
        return null
    }

    /** Uncompressed size from a central-directory entry's ZIP64 extra field. */
    private fun zip64UncompressedSize(buf: ByteArray, extraStart: Int, extraLen: Int): Long {
        var at = extraStart
        val end = minOf(extraStart + extraLen, buf.size)
        while (at + 4 <= end) {
            val id = readU16(buf, at)
            val len = readU16(buf, at + 2)
            val data = at + 4
            if (data + len > end) break
            if (id == 0x0001 && len >= 8) return readU64(buf, data)
            at = data + len
        }
        // No usable size: treat the entry as oversized, never as small.
        return U32_MAX
    }

    private fun readU16(buf: ByteArray, at: Int): Int =
        (buf[at].toInt() and 0xFF) or ((buf[at + 1].toInt() and 0xFF) shl 8)

    private fun readU32(buf: ByteArray, at: Int): Long =
        readU16(buf, at).toLong() or (readU16(buf, at + 2).toLong() shl 16)

    private fun readU64(buf: ByteArray, at: Int): Long =
        readU32(buf, at) or (readU32(buf, at + 4) shl 32)

    private const val U32_MAX = 0xFFFFFFFFL
    private const val EOCD_SIGNATURE = 0x06054b50L
    private const val CENTRAL_DIRECTORY_SIGNATURE = 0x02014b50L
    private const val ZIP64_EOCD_SIGNATURE = 0x06064b50L
    private const val ZIP64_LOCATOR_SIGNATURE = 0x07064b50L

    private fun attr(tag: String, name: String): String? =
        Regex("\\b$name=\"([^\"]*)\"").find(tag)?.groupValues?.get(1)

    private fun normalizePart(target: String): String {
        val raw = if (target.startsWith("/")) target.substring(1) else "xl/$target"
        val stack = ArrayDeque<String>()
        for (seg in raw.split('/')) {
            when (seg) {
                "", "." -> Unit
                ".." -> if (stack.isNotEmpty()) stack.removeLast()
                else -> stack.addLast(seg)
            }
        }
        return stack.joinToString("/")
    }

    /**
     * A worksheet `<dimension>` is untrusted metadata: a lying ref such as
     * `A1:XFD1048576` would make [sheetToCsv] materialize billions of empty
     * fields (OOM/hang). Absurd refs are therefore ignored (falling back to the
     * actual row/cell union); real statements stay far below the cap.
     */
    private const val MAX_DIMENSION_CELLS = 2_000_000L
    private const val MAX_SHEET_ROWS = 1_048_576 // Excel grid limit
    private const val MAX_SHEET_COLS = 16_384 // Excel grid limit

    private fun decodeRange(ref: String): UsedRange? {
        val parts = ref.split(":")
        val a = decodeCell(parts[0]) ?: return null
        val b = decodeCell(if (parts.size > 1) parts[1] else parts[0]) ?: return null
        if (a.row > b.row || a.col > b.col) return null
        val cells = (b.row - a.row + 1).toLong() * (b.col - a.col + 1)
        if (cells > MAX_DIMENSION_CELLS) return null
        return UsedRange(a.row, b.row, a.col, b.col)
    }

    private fun decodeCell(ref: String): CellPos? {
        val m = Regex("^([A-Za-z]+)([0-9]+)$").find(ref.replace("$", "").trim()) ?: return null
        var col = 0L
        for (ch in m.groupValues[1].uppercase(Locale.ROOT)) {
            col = col * 26 + (ch - 'A' + 1)
            if (col > MAX_SHEET_COLS) return null
        }
        // toIntOrNull, not toInt: a dimension row beyond Int.MAX must not throw
        // out of workbookSheetCsvTexts (documented to throw only reader errors).
        val row = m.groupValues[2].toIntOrNull() ?: return null
        if (row < 1 || row > MAX_SHEET_ROWS) return null
        return CellPos(row - 1, (col - 1).toInt())
    }

    /**
     * SheetJS `sheet_to_csv` with default options. Bounds are SheetJS `!ref`:
     * the worksheet `<dimension>` when present (it wins outright), otherwise
     * the union of every present row/cell element (empty styled cells count).
     * Merged cells need no special handling: XLSX stores the value only in the
     * top-left cell, which is exactly what SheetJS emits too.
     *
     * Rows are streamed from fastexcel, never materialized as a whole list: at
     * most [MAX_SHEET_ROWS] rows and [MAX_SHEET_CELLS_READ] cells are read per
     * sheet, and the CSV text is capped at [MAX_SHEET_CSV_CHARS] chars. A sheet
     * past a cap is unreadable ([SheetTooLargeException], an [IOException]),
     * so a zip bomb cannot expand into multi-GB rows or strings.
     */
    private fun sheetToCsv(sheet: Sheet, dimension: UsedRange?, date1904: Boolean): String {
        val range = dimension ?: usedRangeOf(sheet) ?: return ""
        val sb = StringBuilder()
        var next = range.minRow
        forEachRow(sheet) { row ->
            val r = row.rowNum - 1
            if (r < range.minRow) return@forEachRow true
            if (r > range.maxRow) return@forEachRow false
            while (next < r) {
                appendCsvRow(sb, next, range, null, date1904)
                next++
            }
            if (next == r) {
                appendCsvRow(sb, next, range, row, date1904)
                next++
            }
            true
        }
        while (next <= range.maxRow) {
            appendCsvRow(sb, next, range, null, date1904)
            next++
        }
        return sb.toString()
    }

    /** Union of every present row/cell element, SheetJS `!ref` without a dimension. */
    private fun usedRangeOf(sheet: Sheet): UsedRange? {
        var minRow = Int.MAX_VALUE
        var maxRow = -1
        var minCol = Int.MAX_VALUE
        var maxCol = -1
        forEachRow(sheet) { row ->
            val r = row.rowNum - 1
            minRow = minOf(minRow, r)
            maxRow = maxOf(maxRow, r)
            for (c in 0 until row.cellCount) {
                if (row.getCell(c) == null) continue
                minCol = minOf(minCol, c)
                maxCol = maxOf(maxCol, c)
            }
            true
        }
        return if (maxRow < 0 || minCol > maxCol) null else UsedRange(minRow, maxRow, minCol, maxCol)
    }

    /**
     * Streams a sheet's rows lazily and stops when [onRow] returns false. The
     * row and cell budgets are enforced before a row is handed over, so a
     * hostile sheet cannot make the caller hold an unbounded row list.
     */
    private fun forEachRow(sheet: Sheet, onRow: (Row) -> Boolean) {
        val stream = sheet.openStream()
        try {
            val rows = stream.iterator()
            var rowCount = 0
            var cellCount = 0L
            while (rows.hasNext()) {
                val row = rows.next()
                rowCount++
                if (rowCount > MAX_SHEET_ROWS) {
                    throw SheetTooLargeException("more than $MAX_SHEET_ROWS rows")
                }
                cellCount += row.cellCount
                if (cellCount > MAX_SHEET_CELLS_READ) {
                    throw SheetTooLargeException("more than $MAX_SHEET_CELLS_READ cells")
                }
                if (!onRow(row)) return
            }
        } finally {
            stream.close()
        }
    }

    private fun appendCsvRow(
        sb: StringBuilder,
        r: Int,
        range: UsedRange,
        row: Row?,
        date1904: Boolean,
    ) {
        if (r > range.minRow) sb.append('\n')
        for (c in range.minCol..range.maxCol) {
            if (c > range.minCol) sb.append(',')
            sb.append(csvField(cellText(row?.getOptionalCell(c)?.orElse(null), date1904)))
        }
        if (sb.length > MAX_SHEET_CSV_CHARS) {
            throw SheetTooLargeException("CSV text exceeds $MAX_SHEET_CSV_CHARS chars")
        }
    }

    /** SheetJS `make_csv_row` field quoting (including the `ID` quirk). */
    private fun csvField(txt: String): String {
        if (txt == "ID") return "\"ID\""
        for (ch in txt) {
            if (ch == ',' || ch == '\n' || ch == '"') {
                return "\"" + txt.replace("\"", "\"\"") + "\""
            }
        }
        return txt
    }

    // ----------------------------------------------------------------- cells

    private val ooxmlEscape = Regex("_x([0-9A-Fa-f]{4})_")

    /** SheetJS `unescapexml(..., true)`: `_xHHHH_` escapes, CRLF -> LF. */
    private fun normalizeString(s: String): String =
        ooxmlEscape.replace(s) { m -> m.groupValues[1].toInt(16).toChar().toString() }
            .replace("\r\n", "\n")

    private fun cellText(cell: Cell?, date1904: Boolean): String {
        if (cell == null) return ""
        val value = cell.value
        if (value != null) {
            return when (value) {
                is BigDecimal -> numberText(cell, value, date1904)
                is Boolean -> if (value) "TRUE" else "FALSE"
                is String -> normalizeString(value)
                else -> cell.text
            }
        }
        // A formula cell without a cached value is dropped by the default
        // XLSX read (cellFormula=false), so it contributes an empty field.
        return ""
    }

    private fun numberText(cell: Cell, value: BigDecimal, date1904: Boolean): String {
        var format = cell.dataFormatString
        // SheetJS read is called with dateNF "yyyy-mm-dd" and formats by the
        // numeric id, so only builtin format 14 is normalized: a custom
        // format whose code is literally m/d/yy is left alone. The DMY
        // statement parser must not see "2/1/26" for US-style date cells.
        if (cell.dataFormatId == 14) format = "yyyy-mm-dd"
        val v = value.toDouble()
        if (format == null) return JsCompat.jsNumberToString(v)
        return ssfFormat(format, v, date1904)
    }

    // ------------------------------------------------------------ SSF engine
    //
    // Faithful port of the SheetJS SSF engine (xlsx 0.20.2) that the JS oracle
    // delegates to: tokenizer, section choice and the number/date writers.

    private class SsfTok(var t: Char, var v: String)

    /** Port of the SSF date code `{D,T,u,y,m,d,H,M,S,q}` (T is not needed). */
    private class SsfDateCode(var D: Int, var u: Double) {
        var y = 0
        var mo = 0
        var da = 0
        var H = 0
        var M = 0
        var S = 0
        var q = 0
    }

    private val monthsShort = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    private val monthsLong = listOf(
        "January", "February", "March", "April", "May", "June",
        "July", "August", "September", "October", "November", "December",
    )
    private val daysShort = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
    private val daysLong = listOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")

    /** SSF `fill`: repeat [s] until [n] chars. */
    private fun fill(s: String, n: Int): String {
        if (n <= 0 || s.isEmpty()) return ""
        val sb = StringBuilder()
        while (sb.length < n) sb.append(s)
        return sb.substring(0, n)
    }

    private fun pad0Text(t: String, d: Int): String = if (t.length >= d) t else "0".repeat(d - t.length) + t
    private fun pad0(v: Int, d: Int): String = pad0Text(v.toString(), d)
    private fun pad0(v: Long, d: Int): String = pad0Text(v.toString(), d)
    private fun pad0(v: Double, d: Int): String = pad0Text(JsCompat.jsNumberToString(v), d)
    private fun pad0(v: String, d: Int): String = pad0Text(v, d)

    private fun pad_(v: Double, d: Int): String {
        val t = JsCompat.jsNumberToString(v)
        return if (t.length >= d) t else " ".repeat(d - t.length) + t
    }

    private fun rpad_(v: Double, d: Int): String {
        val t = JsCompat.jsNumberToString(v)
        return if (t.length >= d) t else t + " ".repeat(d - t.length)
    }

    /** JS `String.prototype.substr(start, length)`. */
    private fun jsSubstr(s: String, start0: Int, length: Int? = null): String {
        var start = if (start0 < 0) maxOf(s.length + start0, 0) else start0
        if (start > s.length) start = s.length
        val end = if (length == null) s.length else minOf(start + maxOf(length, 0), s.length)
        return s.substring(start, end)
    }

    private fun strrev(s: String): String = s.reversed()

    /** SSF `hashq`: `#` is dropped, `?` is a space, `0` stays. */
    private fun hashq(s: String): String {
        val sb = StringBuilder()
        for (ch in s) {
            when (ch) {
                '#' -> Unit
                '?' -> sb.append(' ')
                '0' -> sb.append('0')
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun commaify(s: String): String {
        val w = 3
        if (s.length <= w) return s
        var j = s.length % w
        var o = s.substring(0, j)
        while (j != s.length) {
            o += (if (o.isNotEmpty()) "," else "") + jsSubstr(s, j, w)
            j += w
        }
        return o
    }

    private fun ssfIsGeneral(s: String, start: Int = 0): Boolean {
        val g = "general"
        if (s.length < 7 + start) return false
        for (k in 0 until 7) if (s[start + k].lowercaseChar() != g[k]) return false
        return true
    }

    // JS Number.prototype.toPrecision for v >= 0 (the only use: XL serials).
    private fun jsToPrecision(v: Double, p: Int): String {
        if (v == 0.0) return if (p == 1) "0" else "0." + "0".repeat(p - 1)
        val rounded = BigDecimal(v).round(MathContext(p, RoundingMode.HALF_UP))
        val e = rounded.precision() - rounded.scale() - 1
        var digits = rounded.unscaledValue().toString()
        if (digits.startsWith("-")) digits = digits.substring(1)
        digits = digits.padEnd(p, '0')
        return if (e < -6 || e >= p) {
            val mant = digits[0].toString() + (if (p > 1) "." + digits.substring(1) else "")
            mant + "e" + (if (e >= 0) "+" else "-") + Math.abs(e)
        } else if (e >= 0) {
            val ip = digits.substring(0, e + 1)
            val fp = digits.substring(e + 1)
            ip + (if (fp.isEmpty()) "" else "." + fp)
        } else {
            "0." + "0".repeat(-e - 1) + digits
        }
    }

    /** SSF `normalize_xl_unsafe`: round a serial to 16 significant digits. */
    private fun normalizeXlUnsafe(v: Double): Double {
        val s = jsToPrecision(v, 16)
        val eIdx = s.indexOf('e')
        if (eIdx > -1) {
            var m = s.substring(0, eIdx)
            m = if (m.contains('.')) m.take(if (m.startsWith("0.")) 17 else 16)
            else m.take(15) + "0".repeat(maxOf(m.length - 15, 0))
            return (m + s.substring(eIdx)).toDouble()
        }
        val n = if (s.contains('.')) s.take(if (s.startsWith("0.")) 17 else 16)
        else s.take(15) + "0".repeat(maxOf(s.length - 15, 0))
        return n.toDouble()
    }

    /**
     * SSF `parse_date_code`: Excel serial -> calendar fields, including the
     * fake 1900-02-29 (serial 60), day 0 for time-only serials and the 1462
     * day shift of the 1904 date system. Deliberately not java.time-based:
     * java.time cannot represent `1900-02-29` or `1900-01-00`.
     */
    private fun parseDateCode(v0: Double, date1904: Boolean, b2: Boolean = false): SsfDateCode? {
        if (v0 > 2958465 || v0 < 0) return null
        val v = normalizeXlUnsafe(v0)
        var date = v.toInt()
        var time = Math.floor(86400 * (v - date)).toInt()
        var dow = 0
        var dout: IntArray
        val out = SsfDateCode(date, 86400 * (v - date) - time)
        if (Math.abs(out.u) < 1e-6) out.u = 0.0
        if (date1904) date += 1462
        if (out.u > 0.9999) {
            out.u = 0.0
            if (++time == 86400) {
                time = 0
                date++
                out.D++
            }
        }
        if (date == 60) {
            dout = if (b2) intArrayOf(1317, 10, 29) else intArrayOf(1900, 2, 29)
            dow = 3
        } else if (date == 0) {
            dout = if (b2) intArrayOf(1317, 8, 29) else intArrayOf(1900, 1, 0)
            dow = 6
        } else {
            if (date > 60) date--
            // 1 = Jan 1 1900 in the Gregorian calendar.
            val d = LocalDate.of(1900, 1, 1).plusDays((date - 1).toLong())
            dout = intArrayOf(d.year, d.monthValue, d.dayOfMonth)
            dow = d.dayOfWeek.value % 7
            if (date < 60) dow = (dow + 6) % 7
            if (b2) dout[0] -= 581
        }
        out.y = dout[0]
        out.mo = dout[1]
        out.da = dout[2]
        out.S = time % 60
        time /= 60
        out.M = time % 60
        time /= 60
        out.H = time
        out.q = dow
        return out
    }

    /** SSF `write_date`: renders one date/time token. */
    private fun writeDate(type: Char, fmt: String, d: SsfDateCode, ss0: Int): String {
        var out = 0.0
        var outl = 0
        var ss = 0.0
        var tt = 0.0
        val y = if (type == 'b') d.y + 543 else d.y
        when (type) {
            'b', 'y' -> when (fmt.length) {
                1, 2 -> { out = (y % 100).toDouble(); outl = 2 }
                else -> { out = (y % 10000).toDouble(); outl = 4 }
            }
            'm' -> when (fmt.length) {
                1, 2 -> { out = d.mo.toDouble(); outl = fmt.length }
                3 -> return monthsShort[d.mo - 1]
                5 -> return monthsLong[d.mo - 1].substring(0, 1)
                else -> return monthsLong[d.mo - 1]
            }
            'd' -> when (fmt.length) {
                1, 2 -> { out = d.da.toDouble(); outl = fmt.length }
                3 -> return daysShort[d.q]
                else -> return daysLong[d.q]
            }
            'h' -> when (fmt.length) {
                1, 2 -> { out = (1 + (d.H + 11) % 12).toDouble(); outl = fmt.length }
                else -> throw IllegalArgumentException("bad hour format: $fmt")
            }
            'H' -> when (fmt.length) {
                1, 2 -> { out = d.H.toDouble(); outl = fmt.length }
                else -> throw IllegalArgumentException("bad hour format: $fmt")
            }
            'M' -> when (fmt.length) {
                1, 2 -> { out = d.M.toDouble(); outl = fmt.length }
                else -> throw IllegalArgumentException("bad minute format: $fmt")
            }
            's' -> {
                if (fmt != "s" && fmt != "ss" && fmt != ".0" && fmt != ".00" && fmt != ".000") {
                    throw IllegalArgumentException("bad second format: $fmt")
                }
                if (d.u == 0.0 && (fmt == "s" || fmt == "ss")) return pad0(d.S, fmt.length)
                tt = when {
                    ss0 >= 2 -> if (ss0 == 3) 1000.0 else 100.0
                    ss0 == 1 -> 10.0
                    else -> 1.0
                }
                ss = Math.round(tt * (d.S + d.u)).toDouble()
                if (ss >= 60 * tt) ss = 0.0
                if (fmt == "s") return if (ss == 0.0) "0" else JsCompat.jsNumberToString(ss / tt)
                val o = pad0(ss, 2 + ss0)
                if (fmt == "ss") return o.substring(0, 2)
                return "." + jsSubstr(o, 2, fmt.length - 1)
            }
            'Z' -> {
                out = when (fmt) {
                    "[h]", "[hh]" -> (d.D * 24 + d.H).toDouble()
                    "[m]", "[mm]" -> ((d.D * 24 + d.H) * 60 + d.M).toDouble()
                    "[s]", "[ss]" -> (((d.D * 24 + d.H) * 60 + d.M) * 60 + (if (ss0 == 0) Math.round(d.S + d.u).toInt() else d.S)).toDouble()
                    else -> throw IllegalArgumentException("bad abstime format: $fmt")
                }
                outl = if (fmt.length == 3) 1 else 2
            }
            'e' -> { out = y.toDouble(); outl = 1 }
        }
        return if (outl > 0) pad0(out, outl) else ""
    }

    /** SSF `frac`: best rational approximation of [x] with denominator <= [D]. */
    private fun ssfFrac(x0: Double, D: Double, mixed: Boolean): DoubleArray {
        val sgn = if (x0 < 0) -1.0 else 1.0
        var B = x0 * sgn
        var P2 = 0.0
        var P1 = 1.0
        var P = 0.0
        var Q2 = 1.0
        var Q1 = 0.0
        var Q = 0.0
        var A = Math.floor(B)
        while (Q1 < D) {
            A = Math.floor(B)
            P = A * P1 + P2
            Q = A * Q1 + Q2
            if (B - A < 0.00000005) break
            B = 1 / (B - A)
            P2 = P1
            P1 = P
            Q2 = Q1
            Q1 = Q
        }
        if (Q > D) {
            if (Q1 > D) { Q = Q2; P = P2 } else { Q = Q1; P = P1 }
        }
        if (!mixed) return doubleArrayOf(0.0, sgn * P, Q)
        val q = Math.floor(sgn * P / Q)
        return doubleArrayOf(q, sgn * P - q * Q, Q)
    }

    private fun rnd(v: Double, d: Int): String {
        val dd = Math.pow(10.0, d.toDouble())
        return JsCompat.jsNumberToString(Math.round(v * dd) / dd)
    }

    private fun dec(value: Double, d: Int): Double {
        val frac = value - Math.floor(value)
        val dd = Math.pow(10.0, d.toDouble())
        if (d < JsCompat.jsNumberToString(Math.round(frac * dd).toDouble()).length) return 0.0
        return Math.round(frac * dd).toDouble()
    }

    private fun carry(value: Double, d: Int): Int {
        val frac = value - Math.floor(value)
        val dd = Math.pow(10.0, d.toDouble())
        return if (d < JsCompat.jsNumberToString(Math.round(frac * dd).toDouble()).length) 1 else 0
    }

    private fun flr(v: Double): String {
        if (v < 2147483647 && v > -2147483648) {
            return JsCompat.jsNumberToString((if (v >= 0) v.toInt() else (v - 1).toInt()).toDouble())
        }
        return JsCompat.jsNumberToString(Math.floor(v))
    }

    /**
     * SSF `pad0r`: round to an integer, then zero-pad. Both SSF branches
     * (above/below 2^32) stringify the same rounded number, so one is enough.
     */
    private fun pad0r(v: Double, d: Int): String = pad0(Math.round(v), d)

    private fun writeNumPct(type: Char, fmt: String, value: Double): String {
        val sfmt = fmt.replace("%", "")
        val mul = fmt.length - sfmt.length
        return writeNum(type, sfmt, value * Math.pow(10.0, 2.0 * mul)) + fill("%", mul)
    }

    private fun writeNumCm(type: Char, fmt: String, value: Double): String {
        var idx = fmt.length - 1
        while (idx > 0 && fmt[idx - 1] == ',') idx--
        return writeNum(type, fmt.substring(0, idx), value / Math.pow(10.0, 3.0 * (fmt.length - idx)))
    }

    /** JS `Math.LOG10E`; Java's Math has no such constant. */
    private const val LOG10E = 0.4342944819032518

    /** SSF `write_num_exp`: scientific-notation writer. */
    private fun writeNumExp(fmt: String, value0: Double): String {
        var o: String
        val idx = fmt.indexOf('E') - fmt.indexOf('.') - 1
        if (Regex("^#+0.0E\\+0$").matches(fmt)) {
            var value = value0
            if (value == 0.0) return "0.0E+0"
            if (value < 0) return "-" + writeNumExp(fmt, -value)
            var period = fmt.indexOf('.')
            if (period == -1) period = fmt.indexOf('E')
            var ee = Math.floor(Math.log(value) * LOG10E).toInt() % period
            if (ee < 0) ee += period
            o = jsToPrecision(value / Math.pow(10.0, ee.toDouble()), idx + 1 + (period + ee) % period)
            if (!o.contains('e')) {
                val fakee = Math.floor(Math.log(value) * LOG10E).toInt()
                o = if (!o.contains('.')) {
                    o[0].toString() + "." + o.substring(1) + "E+" + (fakee - o.length + ee)
                } else {
                    o + "E+" + (fakee - ee)
                }
                while (o.startsWith("0.")) {
                    o = o[0].toString() + jsSubstr(o, 2, period) + "." + jsSubstr(o, 2 + period)
                    o = Regex("^0+([1-9])").replace(o) { it.groupValues[1] }.replace(Regex("^0+\\."), "0.")
                }
                o = o.replace("+-", "-")
            }
            val mm = Regex("^([+-]?)(\\d*)\\.(\\d*)[Ee]").find(o)
            if (mm != null) {
                val g = mm.groupValues
                o = g[1] + g[2] + jsSubstr(g[3], 0, (period + ee) % period) + "." + jsSubstr(g[3], ee) + "E" + o.substring(mm.range.last + 1)
            }
        } else {
            o = jsToExponential(value0, idx)
        }
        if (Regex("E\\+00$").containsMatchIn(fmt) && Regex("e[+-]\\d$").containsMatchIn(o)) {
            o = o.dropLast(1) + "0" + o.last()
        }
        if (Regex("E-").containsMatchIn(fmt) && Regex("e\\+").containsMatchIn(o)) o = o.replace("e+", "e")
        return o.replaceFirst("e", "E")
    }

    /** SSF `write_num_f1`: fixed-denominator fraction (`# ?/8`). */
    private fun writeNumF1(r: MatchResult, aval: Double, sign: String): String {
        val den = r.groupValues[4].toInt()
        val rr = Math.round(aval * den)
        val base = rr / den
        val myn = rr - base * den
        val myd = den
        return sign + (if (base == 0L) "" else base.toString()) + " " +
            if (myn == 0L) {
                " ".repeat(r.groupValues[1].length + 1 + r.groupValues[4].length)
            } else {
                pad_(myn.toDouble(), r.groupValues[1].length) + r.groupValues[2] + "/" + r.groupValues[3] +
                    pad0(myd, r.groupValues[4].length)
            }
    }

    /** SSF `write_num_f2`: integer-only fraction path. */
    private fun writeNumF2(r: MatchResult, aval: Double, sign: String): String =
        sign + (if (aval == 0.0) "" else JsCompat.jsNumberToString(aval)) +
            " ".repeat(r.groupValues[1].length + 2 + r.groupValues[4].length)

    private val frac1 = Regex("# (\\?+)( ?)/( ?)(\\d+)")
    private val dec1 = Regex("^#*0*\\.([0#]+)")
    private val closeparen = Regex("\\)[^)]*[0#]")
    private val phone = Regex("\\(###\\) ###\\\\?-####")

    private fun writeNum(type: Char, fmt: String, value: Double): String =
        if (isInt32(value)) writeNumInt(type, fmt, value) else writeNumFlt(type, fmt, value)

    /** JS `(val|0) === val`: integer and inside the int32 range. */
    private fun isInt32(v: Double): Boolean =
        v == Math.floor(v) && v >= -2147483648.0 && v <= 2147483647.0

    /** SSF `write_num_flt`. */
    private fun writeNumFlt(type: Char, fmt0: String, value: Double): String {
        var fmt = fmt0
        if (type == '(' && !closeparen.containsMatchIn(fmt)) {
            val ffmt = fmt.replace(Regex("\\( *"), "").replace(Regex(" \\)"), "").replace(Regex("\\)"), "")
            return if (value >= 0) writeNumFlt('n', ffmt, value)
            else "(" + writeNumFlt('n', ffmt, -value) + ")"
        }
        if (fmt.lastOrNull() == ',') return writeNumCm(type, fmt, value)
        if (fmt.contains('%')) return writeNumPct(type, fmt, value)
        if (fmt.contains('E')) return writeNumExp(fmt, value)
        if (fmt.startsWith("$")) {
            return "$" + writeNumFlt(type, fmt.substring(if (fmt.getOrNull(1) == ' ') 2 else 1), value)
        }
        val aval = Math.abs(value)
        val sign = if (value < 0) "-" else ""
        if (Regex("^00+$").matches(fmt)) return sign + pad0r(aval, fmt.length)
        if (Regex("^[#?]+$").matches(fmt)) {
            var o = pad0r(value, 0)
            if (o == "0") o = ""
            return if (o.length > fmt.length) o else hashq(fmt.substring(0, fmt.length - o.length)) + o
        }
        frac1.find(fmt)?.let { return writeNumF1(it, aval, sign) }
        if (Regex("^#+0+$").matches(fmt)) return sign + pad0r(aval, fmt.length - fmt.indexOf('0'))
        dec1.find(fmt)?.let { r ->
            var o = rnd(value, r.groupValues[1].length)
            o = Regex("^([^.]+)$").replace(o) { it.groupValues[1] + "." + hashq(r.groupValues[1]) }
            o = Regex("\\.$").replace(o) { "." + hashq(r.groupValues[1]) }
            o = Regex("\\.(\\d*)$").replace(o) { m ->
                "." + m.groupValues[1] +
                    "0".repeat(maxOf(hashq(r.groupValues[1]).length - m.groupValues[1].length, 0))
            }
            return if (fmt.contains("0.")) o else Regex("^0\\.").replace(o) { "." }
        }
        fmt = Regex("^#+([0.])").replace(fmt) { it.groupValues[1] }
        Regex("^(0*)\\.(#*)$").find(fmt)?.let { r ->
            return sign + rnd(aval, r.groupValues[2].length)
                .replace(Regex("\\.(\\d*[1-9])0*$")) { "." + it.groupValues[1] }
                .replace(Regex("^(-?\\d*)$")) { it.groupValues[1] + "." }
                .replace(Regex("^0\\.")) { if (r.groupValues[1].isNotEmpty()) "0." else "." }
        }
        Regex("^#{1,3},##0(\\.?)$").find(fmt)?.let { return sign + commaify(pad0r(aval, 0)) }
        Regex("^#,##0\\.([#0]*0)$").find(fmt)?.let { r ->
            if (value < 0) return "-" + writeNumFlt(type, fmt, -value)
            return commaify(JsCompat.jsNumberToString(Math.floor(value) + carry(value, r.groupValues[1].length))) +
                "." + pad0(dec(value, r.groupValues[1].length), r.groupValues[1].length)
        }
        Regex("^#,#*,#0").find(fmt)?.let { return writeNumFlt(type, Regex("^#,#*,").replace(fmt, ""), value) }
        Regex("^([0#]+)(\\\\?-([0#]+))+$").find(fmt)?.let {
            val o = strrev(writeNumFlt(type, fmt.replace(Regex("[\\\\-]"), ""), value))
            var ri = 0
            val sb = StringBuilder()
            for (ch in strrev(fmt.replace(Regex("\\\\"), ""))) {
                if (ch == '0' || ch == '#') {
                    if (ri < o.length) sb.append(o[ri++]) else if (ch == '0') sb.append('0')
                } else {
                    sb.append(ch)
                }
            }
            return strrev(sb.toString())
        }
        if (phone.containsMatchIn(fmt)) {
            val o = writeNumFlt(type, "##########", value)
            return "(" + jsSubstr(o, 0, 3) + ") " + jsSubstr(o, 3, 3) + "-" + jsSubstr(o, 6)
        }
        Regex("^([#0?]+)( ?)/( ?)([#0?]+)$").find(fmt)?.let { r ->
            val ri = minOf(r.groupValues[4].length, 7)
            val ff = ssfFrac(aval, Math.pow(10.0, ri.toDouble()) - 1, false)
            var o = sign
            var oa = writeNum('n', r.groupValues[1], ff[1])
            if (oa.lastOrNull() == ' ') oa = oa.dropLast(1) + "0"
            o += oa + r.groupValues[2] + "/" + r.groupValues[3]
            oa = rpad_(ff[2], ri)
            if (oa.length < r.groupValues[4].length) {
                oa = hashq(jsSubstr(r.groupValues[4], r.groupValues[4].length - oa.length)) + oa
            }
            return o + oa
        }
        Regex("^# ([#0?]+)( ?)/( ?)([#0?]+)").find(fmt)?.let { r ->
            val ri = minOf(maxOf(r.groupValues[1].length, r.groupValues[4].length), 7)
            val ff = ssfFrac(aval, Math.pow(10.0, ri.toDouble()) - 1, true)
            return sign + (if (ff[0] != 0.0) JsCompat.jsNumberToString(ff[0]) else if (ff[1] != 0.0) "" else "0") +
                " " +
                if (ff[1] != 0.0) {
                    pad_(ff[1], ri) + r.groupValues[2] + "/" + r.groupValues[3] + rpad_(ff[2], ri)
                } else {
                    " ".repeat(2 * ri + 1 + r.groupValues[2].length + r.groupValues[3].length)
                }
        }
        Regex("^[#0?]+$").find(fmt)?.let {
            val o = pad0r(value, 0)
            if (fmt.length <= o.length) return o
            return hashq(fmt.substring(0, fmt.length - o.length)) + o
        }
        Regex("^([#0?]+)\\.([#0]+)$").find(fmt)?.let { r ->
            val o = jsToFixed(value, minOf(r.groupValues[2].length, 10))
                .replace(Regex("([^0])0+$")) { it.groupValues[1] }
            val ri = o.indexOf('.')
            val lres = fmt.indexOf('.') - ri
            val rres = fmt.length - o.length - lres
            return hashq(jsSubstr(fmt, 0, lres) + o + jsSubstr(fmt, fmt.length - rres))
        }
        Regex("^00,000\\.([#0]*0)$").find(fmt)?.let { r ->
            val ri = dec(value, r.groupValues[1].length)
            if (value < 0) return "-" + writeNumFlt(type, fmt, -value)
            var o = commaify(flr(value))
            o = Regex("^\\d,\\d{3}$").replace(o) { "0" + it.value }
            o = Regex("^\\d*$").replace(o) { m ->
                "00," + (if (m.value.length < 3) pad0(0, 3 - m.value.length) else "") + m.value
            }
            return o + "." + pad0(ri, r.groupValues[1].length)
        }
        return when (fmt) {
            "###,##0.00" -> writeNumFlt(type, "#,##0.00", value)
            "###,###", "##,###", "#,###" -> {
                val x = commaify(pad0r(aval, 0))
                if (x != "0") sign + x else ""
            }
            "###,###.00" -> writeNumFlt(type, "###,##0.00", value).replace(Regex("^0\\."), ".")
            "#,###.00" -> writeNumFlt(type, "#,##0.00", value).replace(Regex("^0\\."), ".")
            else -> throw IllegalArgumentException("unsupported format |$fmt|")
        }
    }

    /** SSF `write_num_int`. */
    private fun writeNumInt(type: Char, fmt0: String, value: Double): String {
        var fmt = fmt0
        if (type == '(' && !closeparen.containsMatchIn(fmt)) {
            val ffmt = fmt.replace(Regex("\\( *"), "").replace(Regex(" \\)"), "").replace(Regex("\\)"), "")
            return if (value >= 0) writeNumInt('n', ffmt, value)
            else "(" + writeNumInt('n', ffmt, -value) + ")"
        }
        if (fmt.lastOrNull() == ',') return writeNumCm(type, fmt, value)
        if (fmt.contains('%')) return writeNumPct(type, fmt, value)
        if (fmt.contains('E')) return writeNumExp(fmt, value)
        if (fmt.startsWith("$")) {
            return "$" + writeNumInt(type, fmt.substring(if (fmt.getOrNull(1) == ' ') 2 else 1), value)
        }
        val aval = Math.abs(value)
        val sign = if (value < 0) "-" else ""
        if (Regex("^00+$").matches(fmt)) return sign + pad0(aval, fmt.length)
        if (Regex("^[#?]+$").matches(fmt)) {
            var o = JsCompat.jsNumberToString(value)
            if (value == 0.0) o = ""
            return if (o.length > fmt.length) o else hashq(fmt.substring(0, fmt.length - o.length)) + o
        }
        frac1.find(fmt)?.let { return writeNumF2(it, aval, sign) }
        if (Regex("^#+0+$").matches(fmt)) return sign + pad0(aval, fmt.length - fmt.indexOf('0'))
        dec1.find(fmt)?.let { r ->
            var o = JsCompat.jsNumberToString(value)
            o = Regex("^([^.]+)$").replace(o) { it.groupValues[1] + "." + hashq(r.groupValues[1]) }
            o = Regex("\\.$").replace(o) { "." + hashq(r.groupValues[1]) }
            o = Regex("\\.(\\d*)$").replace(o) { m ->
                "." + m.groupValues[1] +
                    "0".repeat(maxOf(hashq(r.groupValues[1]).length - m.groupValues[1].length, 0))
            }
            return if (fmt.contains("0.")) o else Regex("^0\\.").replace(o) { "." }
        }
        fmt = Regex("^#+([0.])").replace(fmt) { it.groupValues[1] }
        Regex("^(0*)\\.(#*)$").find(fmt)?.let { r ->
            return sign + JsCompat.jsNumberToString(aval)
                .replace(Regex("\\.(\\d*[1-9])0*$")) { "." + it.groupValues[1] }
                .replace(Regex("^(-?\\d*)$")) { it.groupValues[1] + "." }
                .replace(Regex("^0\\.")) { if (r.groupValues[1].isNotEmpty()) "0." else "." }
        }
        Regex("^#{1,3},##0(\\.?)$").find(fmt)?.let { return sign + commaify(JsCompat.jsNumberToString(aval)) }
        Regex("^#,##0\\.([#0]*0)$").find(fmt)?.let { r ->
            if (value < 0) return "-" + writeNumInt(type, fmt, -value)
            return commaify(JsCompat.jsNumberToString(value)) + "." + "0".repeat(r.groupValues[1].length)
        }
        Regex("^#,#*,#0").find(fmt)?.let { return writeNumInt(type, Regex("^#,#*,").replace(fmt, ""), value) }
        Regex("^([0#]+)(\\\\?-([0#]+))+$").find(fmt)?.let {
            val o = strrev(writeNumInt(type, fmt.replace(Regex("[\\\\-]"), ""), value))
            var ri = 0
            val sb = StringBuilder()
            for (ch in strrev(fmt.replace(Regex("\\\\"), ""))) {
                if (ch == '0' || ch == '#') {
                    if (ri < o.length) sb.append(o[ri++]) else if (ch == '0') sb.append('0')
                } else {
                    sb.append(ch)
                }
            }
            return strrev(sb.toString())
        }
        if (phone.containsMatchIn(fmt)) {
            val o = writeNumInt(type, "##########", value)
            return "(" + jsSubstr(o, 0, 3) + ") " + jsSubstr(o, 3, 3) + "-" + jsSubstr(o, 6)
        }
        Regex("^([#0?]+)( ?)/( ?)([#0?]+)").find(fmt)?.let { r ->
            val ri = minOf(r.groupValues[4].length, 7)
            val ff = ssfFrac(aval, Math.pow(10.0, ri.toDouble()) - 1, false)
            var o = sign
            var oa = writeNum('n', r.groupValues[1], ff[1])
            if (oa.lastOrNull() == ' ') oa = oa.dropLast(1) + "0"
            o += oa + r.groupValues[2] + "/" + r.groupValues[3]
            oa = rpad_(ff[2], ri)
            if (oa.length < r.groupValues[4].length) {
                oa = hashq(jsSubstr(r.groupValues[4], r.groupValues[4].length - oa.length)) + oa
            }
            return o + oa
        }
        Regex("^# ([#0?]+)( ?)/( ?)([#0?]+)").find(fmt)?.let { r ->
            val ri = minOf(maxOf(r.groupValues[1].length, r.groupValues[4].length), 7)
            val ff = ssfFrac(aval, Math.pow(10.0, ri.toDouble()) - 1, true)
            return sign + (if (ff[0] != 0.0) JsCompat.jsNumberToString(ff[0]) else if (ff[1] != 0.0) "" else "0") +
                " " +
                if (ff[1] != 0.0) {
                    pad_(ff[1], ri) + r.groupValues[2] + "/" + r.groupValues[3] + rpad_(ff[2], ri)
                } else {
                    " ".repeat(2 * ri + 1 + r.groupValues[2].length + r.groupValues[3].length)
                }
        }
        Regex("^[#0?]+$").find(fmt)?.let {
            val o = JsCompat.jsNumberToString(value)
            if (fmt.length <= o.length) return o
            return hashq(fmt.substring(0, fmt.length - o.length)) + o
        }
        Regex("^([#0]+)\\.([#0]+)$").find(fmt)?.let { r ->
            val o = jsToFixed(value, minOf(r.groupValues[2].length, 10))
                .replace(Regex("([^0])0+$")) { it.groupValues[1] }
            val ri = o.indexOf('.')
            val lres = fmt.indexOf('.') - ri
            val rres = fmt.length - o.length - lres
            return hashq(jsSubstr(fmt, 0, lres) + o + jsSubstr(fmt, fmt.length - rres))
        }
        Regex("^00,000\\.([#0]*0)$").find(fmt)?.let { r ->
            if (value < 0) return "-" + writeNumInt(type, fmt, -value)
            var o = commaify(JsCompat.jsNumberToString(value))
            o = Regex("^\\d,\\d{3}$").replace(o) { "0" + it.value }
            o = Regex("^\\d*$").replace(o) { m ->
                "00," + (if (m.value.length < 3) pad0(0, 3 - m.value.length) else "") + m.value
            }
            return o + "." + pad0(0, r.groupValues[1].length)
        }
        when (fmt) {
            "###,###", "##,###", "#,###" -> {
                val x = commaify(JsCompat.jsNumberToString(aval))
                return if (x != "0") sign + x else ""
            }
        }
        if (Regex("\\.[0#?]*$").containsMatchIn(fmt)) {
            val dot = fmt.lastIndexOf('.')
            return writeNumInt(type, fmt.substring(0, dot), value) + hashq(fmt.substring(dot))
        }
        throw IllegalArgumentException("unsupported format |$fmt|")
    }

    /** JS `Number.prototype.toFixed` (v < 1e21). */
    private fun jsToFixed(v: Double, digits: Int): String {
        if (Math.abs(v) >= 1e21) return JsCompat.jsNumberToString(v)
        return BigDecimal(v).setScale(digits, RoundingMode.HALF_UP).toPlainString()
    }

    /** JS `Number.prototype.toExponential(digits)`. */
    private fun jsToExponential(v: Double, digits: Int): String {
        if (v == 0.0) {
            val d = if (digits == 0) "" else "." + "0".repeat(digits)
            return "0${d}e+0"
        }
        val neg = v < 0
        val bd = BigDecimal(Math.abs(v))
        var e = bd.precision() - bd.scale() - 1
        var m = bd.movePointLeft(e).round(MathContext(digits + 1, RoundingMode.HALF_UP))
        if (m >= BigDecimal.TEN) {
            m = m.movePointLeft(1).round(MathContext(digits + 1, RoundingMode.HALF_UP))
            e++
        }
        val unscaled = m.unscaledValue().toString().padEnd(digits + 1, '0')
        val mant = unscaled[0].toString() + (if (digits > 0) "." + unscaled.substring(1, digits + 1) else "")
        return (if (neg) "-" else "") + mant + "e" + (if (e >= 0) "+" else "-") + Math.abs(e)
    }

    // ------------------------------------------------------- format sections

    /** SSF `split_fmt`. */
    private fun ssfSplitFmt(fmt: String): List<String> {
        val out = mutableListOf<String>()
        var inStr = false
        var j = 0
        var i = 0
        while (i < fmt.length) {
            when (fmt[i]) {
                '"' -> inStr = !inStr
                '_', '*', '\\' -> i++
                ';' -> {
                    out.add(fmt.substring(j, i))
                    j = i + 1
                }
            }
            i++
        }
        out.add(fmt.substring(j))
        if (inStr) throw IllegalArgumentException("Format |$fmt| unterminated string ")
        return out
    }

    private val cfregex2 = Regex("\\[(=|>[=]?|<[>=]?)(-?\\d+(?:\\.\\d*)?)]")

    private fun chkcond(v: Double, rr: MatchResult?): Boolean {
        if (rr == null) return false
        val thresh = rr.groupValues[2].toDouble()
        return when (rr.groupValues[1]) {
            "=" -> v == thresh
            ">" -> v > thresh
            "<" -> v < thresh
            "<>" -> v != thresh
            ">=" -> v >= thresh
            "<=" -> v <= thresh
            else -> false
        }
    }

    /** SSF `choose_fmt`: section selection by sign or `[condition]`. */
    private fun chooseFmt(f: String, v: Double): Pair<Int, String> {
        var fmt = ssfSplitFmt(f)
        var l = fmt.size
        val lat = fmt[l - 1].indexOf("@")
        if (l < 4 && lat > -1) l--
        if (fmt.size > 4) throw IllegalArgumentException("cannot find right format for |" + fmt.joinToString("|") + "|")
        fmt = when (fmt.size) {
            1 -> if (lat > -1) listOf("General", "General", "General", fmt[0]) else listOf(fmt[0], fmt[0], fmt[0], "@")
            2 -> if (lat > -1) listOf(fmt[0], fmt[0], fmt[0], fmt[1]) else listOf(fmt[0], fmt[1], fmt[0], "@")
            3 -> if (lat > -1) listOf(fmt[0], fmt[1], fmt[0], fmt[2]) else listOf(fmt[0], fmt[1], fmt[2], "@")
            else -> fmt
        }
        val ff = when {
            v > 0 -> fmt[0]
            v < 0 -> fmt[1]
            else -> fmt[2]
        }
        if (!fmt[0].contains('[') && !fmt[1].contains('[')) return l to ff
        if (fmt[0].contains(Regex("\\[[=<>]")) || fmt[1].contains(Regex("\\[[=<>]"))) {
            val m1 = cfregex2.find(fmt[0])
            val m2 = cfregex2.find(fmt[1])
            return l to when {
                chkcond(v, m1) -> fmt[0]
                chkcond(v, m2) -> fmt[1]
                else -> fmt[if (m1 != null && m2 != null) 2 else 1]
            }
        }
        return l to ff
    }

    // ------------------------------------------------------------- tokenizer

    private val elapsedRegex = Regex("\\[[HhMmSs\\u0E0A\\u0E19\\u0E17]*]")

    /** SSF `eval_fmt`: tokenize, then render number and date tokens. */
    private fun evalFmt(fmt: String, v: Double, date1904: Boolean, flen: Int): String {
        val out = ArrayList<SsfTok?>()
        var i = 0
        var lst = 't'
        var dt: SsfDateCode? = null
        var hr = 'H'

        fun dateLetter(c: Char): Boolean {
            val lc = c.lowercaseChar()
            if (dt == null) dt = parseDateCode(v, date1904)
            if (dt == null) return false
            var o = lc.toString()
            i++
            while (i < fmt.length && fmt[i].lowercaseChar() == lc) {
                o += lc
                i++
            }
            var t = lc
            if (lc == 'm' && lst.lowercaseChar() == 'h') t = 'M'
            if (lc == 'h') t = hr
            out.add(SsfTok(t, o))
            lst = t
            return true
        }

        while (i < fmt.length) {
            val c = fmt[i]
            when (c) {
                'G' -> {
                    if (!ssfIsGeneral(fmt, i)) throw IllegalArgumentException("unrecognized character $c in $fmt")
                    out.add(SsfTok('G', "General"))
                    i += 7
                }
                '"' -> {
                    var o = ""
                    i++
                    while (i < fmt.length && fmt[i] != '"') {
                        o += fmt[i]
                        i++
                    }
                    out.add(SsfTok('t', o))
                    i++
                }
                '\\' -> {
                    i++
                    if (i < fmt.length) {
                        val w = fmt[i]
                        out.add(SsfTok(if (w == '(' || w == ')') w else 't', w.toString()))
                    }
                    i++
                }
                '_' -> {
                    out.add(SsfTok('t', " "))
                    i += 2
                }
                '@' -> {
                    out.add(SsfTok('T', JsCompat.jsNumberToString(v)))
                    i++
                }
                'B', 'b' -> {
                    if (fmt.getOrNull(i + 1) == '1' || fmt.getOrNull(i + 1) == '2') {
                        if (dt == null) {
                            dt = parseDateCode(v, date1904, fmt[i + 1] == '2')
                            if (dt == null) return ""
                        }
                        out.add(SsfTok('X', fmt.substring(i, i + 2)))
                        lst = c
                        i += 2
                    } else {
                        if (!dateLetter(c)) return ""
                    }
                }
                'M', 'D', 'Y', 'H', 'S', 'E', 'm', 'd', 'y', 'h', 's', 'e', 'g' -> {
                    if (v < 0) return ""
                    if (!dateLetter(c)) return ""
                }
                'A', 'a', '上' -> {
                    val q = SsfTok(c, c.toString())
                    if (dt == null) dt = parseDateCode(v, date1904)
                    val curDt = dt
                    val tail3 = fmt.substring(i).take(3).uppercase(Locale.ROOT)
                    val tail5 = fmt.substring(i).take(5).uppercase(Locale.ROOT)
                    when {
                        tail3 == "A/P" -> {
                            if (curDt != null) q.v = (if (curDt.H >= 12) fmt[i + 2] else c).toString()
                            q.t = 'T'
                            hr = 'h'
                            i += 3
                        }
                        tail5 == "AM/PM" -> {
                            if (curDt != null) q.v = if (curDt.H >= 12) "PM" else "AM"
                            q.t = 'T'
                            i += 5
                            hr = 'h'
                        }
                        tail5 == "上午/下午" -> {
                            if (curDt != null) q.v = if (curDt.H >= 12) "下午" else "上午"
                            q.t = 'T'
                            i += 5
                            hr = 'h'
                        }
                        else -> {
                            q.t = 't'
                            i++
                        }
                    }
                    if (dt == null && q.t == 'T') return ""
                    out.add(q)
                    lst = c
                }
                '[' -> {
                    var o = "["
                    i++
                    while (i < fmt.length && fmt[i] != ']') {
                        o += fmt[i]
                        i++
                    }
                    if (i < fmt.length) {
                        o += "]"
                        i++
                    }
                    if (o.lastOrNull() != ']') throw IllegalArgumentException("unterminated \"[\" block: |$o|")
                    if (elapsedRegex.containsMatchIn(o)) {
                        if (dt == null) {
                            dt = parseDateCode(v, date1904)
                            if (dt == null) return ""
                        }
                        out.add(SsfTok('Z', o.lowercase(Locale.ROOT)))
                        lst = o[1]
                    } else if (o.contains('$')) {
                        val g = Regex("\\$([^-\\[\\]]*)").find(o)?.groupValues?.get(1)
                        val lit = if (g.isNullOrEmpty()) "$" else g
                        if (!isDateFormat(fmt)) out.add(SsfTok('t', lit))
                    }
                }
                '.', '0', '#' -> {
                    if (c == '.' && dt != null) {
                        var o = "."
                        i++
                        while (i < fmt.length && fmt[i] == '0') {
                            o += '0'
                            i++
                        }
                        out.add(SsfTok('s', o))
                    } else {
                        var o = c.toString()
                        i++
                        while (i < fmt.length && "0#?.,E+-%".contains(fmt[i])) {
                            o += fmt[i]
                            i++
                        }
                        out.add(SsfTok('n', o))
                    }
                }
                '?' -> {
                    var o = "?"
                    i++
                    while (i < fmt.length && fmt[i] == '?') {
                        o += '?'
                        i++
                    }
                    out.add(SsfTok('?', o))
                    lst = '?'
                }
                '*' -> {
                    i++
                    if (fmt.getOrNull(i) == ' ' || fmt.getOrNull(i) == '*') i++
                }
                '(', ')' -> {
                    out.add(SsfTok(if (flen == 1) 't' else c, c.toString()))
                    i++
                }
                '1', '2', '3', '4', '5', '6', '7', '8', '9' -> {
                    var o = c.toString()
                    i++
                    while (i < fmt.length && fmt[i] in '0'..'9') {
                        o += fmt[i]
                        i++
                    }
                    out.add(SsfTok('D', o))
                }
                ' ' -> {
                    out.add(SsfTok(' ', " "))
                    i++
                }
                '$' -> {
                    out.add(SsfTok('t', "$"))
                    i++
                }
                else -> {
                    if (!",\$-+/():!^&'~{}<>=€acfijklopqrtuvwxzP".contains(c)) {
                        throw IllegalArgumentException("unrecognized character $c in $fmt")
                    }
                    out.add(SsfTok('t', c.toString()))
                    i++
                }
            }
        }

        // Scan for date/time parts.
        var bt = 0
        var ss0 = 0
        lst = 't'
        for (k in out.indices.reversed()) {
            val tok = out[k] ?: continue
            when (tok.t) {
                'h', 'H' -> {
                    tok.t = hr
                    lst = 'h'
                    if (bt < 1) bt = 1
                }
                's' -> {
                    val ssm = Regex("\\.0+$").find(tok.v)
                    if (ssm != null) {
                        ss0 = maxOf(ss0, ssm.value.length - 1)
                        bt = 4
                    }
                    if (bt < 3) bt = 3
                    lst = tok.t
                }
                'd', 'y', 'e' -> lst = tok.t
                'M' -> {
                    lst = tok.t
                    if (bt < 2) bt = 2
                }
                'm' -> if (lst == 's') {
                    tok.t = 'M'
                    if (bt < 2) bt = 2
                }
                'Z' -> {
                    if (bt < 1 && Regex("[Hh]").containsMatchIn(tok.v)) bt = 1
                    if (bt < 2 && Regex("[Mm]").containsMatchIn(tok.v)) bt = 2
                    if (bt < 3 && Regex("[Ss]").containsMatchIn(tok.v)) bt = 3
                }
            }
        }

        // Time rounding depends on the presence of minute/second/usec fields.
        val activeDt = dt
        if (bt > 0 && activeDt != null) {
            var cur = activeDt
            when (bt) {
                1, 2, 3 -> {
                    if (cur.u >= 0.5) {
                        cur.u = 0.0
                        cur.S++
                    }
                    if (cur.S >= 60) {
                        cur.S = 0
                        cur.M++
                    }
                    if (cur.M >= 60) {
                        cur.M = 0
                        cur.H++
                    }
                    if (cur.H >= 24) {
                        cur.H = 0
                        cur.D++
                        val nd = parseDateCode(cur.D.toDouble(), false)
                        if (nd != null) {
                            nd.u = cur.u
                            nd.S = cur.S
                            nd.M = cur.M
                            nd.H = cur.H
                            cur = nd
                        }
                    }
                }
                4 -> {
                    when (ss0) {
                        1 -> cur.u = Math.round(cur.u * 10) / 10.0
                        2 -> cur.u = Math.round(cur.u * 100) / 100.0
                        3 -> cur.u = Math.round(cur.u * 1000) / 1000.0
                    }
                    if (cur.u >= 1) {
                        cur.u = 0.0
                        cur.S++
                    }
                    if (cur.S >= 60) {
                        cur.S = 0
                        cur.M++
                    }
                    if (cur.M >= 60) {
                        cur.M = 0
                        cur.H++
                    }
                    if (cur.H >= 24) {
                        cur.H = 0
                        cur.D++
                        val nd = parseDateCode(cur.D.toDouble(), false)
                        if (nd != null) {
                            nd.u = cur.u
                            nd.S = cur.S
                            nd.M = cur.M
                            nd.H = cur.H
                            cur = nd
                        }
                    }
                }
            }
            dt = cur
        }

        // Replace fields.
        var nstr = ""
        i = 0
        while (i < out.size) {
            val tok = out[i]
            if (tok != null) {
                when (tok.t) {
                    't', 'T', ' ', 'D' -> Unit
                    'X' -> {
                        tok.v = ""
                        tok.t = ';'
                    }
                    'd', 'm', 'y', 'h', 'H', 'M', 's', 'e', 'b', 'Z' -> {
                        val dateCode = requireNotNull(dt) { "missing date code for token ${tok.t}" }
                        tok.v = writeDate(tok.t, tok.v, dateCode, ss0)
                        tok.t = 't'
                    }
                    'n', '?' -> {
                        var jj = i + 1
                        while (true) {
                            val oj = out.getOrNull(jj) ?: break
                            val cj = oj.t
                            val nxt = out.getOrNull(jj + 1)
                            val merge = cj == '?' || cj == 'D' ||
                                ((cj == ' ' || cj == 't') && nxt != null &&
                                    (nxt.t == '?' || (nxt.t == 't' && nxt.v == "/"))) ||
                                (tok.t == '(' && (cj == ' ' || cj == 'n' || cj == ')')) ||
                                (cj == 't' && (oj.v == "/" ||
                                    (oj.v == " " && nxt != null && nxt.t == '?')))
                            if (!merge) break
                            tok.v += oj.v
                            out[jj] = SsfTok(';', "")
                            jj++
                        }
                        nstr += tok.v
                        i = jj - 1
                    }
                    'G' -> {
                        tok.t = 't'
                        tok.v = JsCompat.jsNumberToString(v)
                    }
                }
            }
            i++
        }

        var vv = ""
        if (nstr.isNotEmpty()) {
            val ostr: String
            if (nstr[0] == '(') {
                ostr = writeNum('n', nstr, if (v < 0 && nstr[0] == '-') -v else v)
            } else {
                val myv = if (v < 0 && flen > 1) -v else v
                var rendered = writeNum('n', nstr, myv)
                val firstTok = out[0]
                if (myv < 0 && firstTok != null && firstTok.t == 't') {
                    rendered = rendered.substring(1)
                    firstTok.v = "-" + firstTok.v
                }
                ostr = rendered
            }
            var jj = ostr.length - 1
            var decpt = out.size
            for (k in out.indices) {
                val tok = out[k]
                if (tok != null && tok.t != 't' && tok.v.contains('.')) {
                    decpt = k
                    break
                }
            }
            var lasti = out.size
            if (decpt == out.size && !ostr.contains('E')) {
                for (k in out.indices.reversed()) {
                    val tok = out[k]
                    if (tok == null || !"n?".contains(tok.t)) continue
                    val len = tok.v.length
                    if (jj >= len - 1) {
                        jj -= len
                        tok.v = jsSubstr(ostr, jj + 1, len)
                    } else if (jj < 0) {
                        tok.v = ""
                    } else {
                        tok.v = ostr.substring(0, jj + 1)
                        jj = -1
                    }
                    tok.t = 't'
                    lasti = k
                }
                if (jj >= 0 && lasti < out.size) {
                    val lastTok = out[lasti]
                    if (lastTok != null) {
                        lastTok.v = ostr.substring(0, jj + 1) + lastTok.v
                    }
                }
            } else if (decpt != out.size && !ostr.contains('E')) {
                jj = ostr.indexOf('.') - 1
                for (k in decpt downTo 0) {
                    val tok = out[k]
                    if (tok == null || !"n?".contains(tok.t)) continue
                    var j = if (tok.v.contains('.') && k == decpt) tok.v.indexOf('.') - 1
                    else tok.v.length - 1
                    vv = jsSubstr(tok.v, j + 1)
                    while (j >= 0) {
                        if (jj >= 0 && (tok.v[j] == '0' || tok.v[j] == '#')) {
                            vv = ostr[jj] + vv
                            jj--
                        }
                        j--
                    }
                    tok.v = vv
                    tok.t = 't'
                    lasti = k
                }
                if (jj >= 0 && lasti < out.size) {
                    val lastTok = out[lasti]
                    if (lastTok != null) {
                        lastTok.v = ostr.substring(0, jj + 1) + lastTok.v
                    }
                }
                jj = ostr.indexOf('.') + 1
                for (k in decpt until out.size) {
                    val tok = out[k]
                    if (tok == null || (!"n?(".contains(tok.t) && k != decpt)) continue
                    var j = if (tok.v.contains('.') && k == decpt) tok.v.indexOf('.') + 1 else 0
                    vv = tok.v.substring(0, j)
                    while (j < tok.v.length) {
                        if (jj < ostr.length) vv += ostr[jj++]
                        j++
                    }
                    tok.v = vv
                    tok.t = 't'
                    lasti = k
                }
            }
        }
        for (k in out.indices) {
            val tok = out[k] ?: continue
            if ("n?".contains(tok.t)) {
                val myv = if (flen > 1 && v < 0 && k > 0 && out[k - 1]?.v == "-") -v else v
                tok.v = writeNum(tok.t, tok.v, myv)
                tok.t = 't'
            }
        }
        val retval = StringBuilder()
        for (k in out.indices) {
            val tok = out[k] ?: continue
            retval.append(tok.v)
        }
        return retval.toString()
    }

    /**
     * SSF `format(fmt, v, { date1904 })`. Used for every numeric cell; the
     * General case keeps the documented 11-significant-digit divergence.
     */
    internal fun ssfFormat(fmt: String, v: Double, date1904: Boolean = false): String {
        if (ssfIsGeneral(fmt, 0)) return JsCompat.jsNumberToString(v)
        val f = chooseFmt(fmt, v)
        if (ssfIsGeneral(f.second, 0)) return JsCompat.jsNumberToString(v)
        return evalFmt(f.second, v, date1904, f.first)
    }

    // -------------------------------------------------------- date detection

    /** Port of SheetJS `fmt_is_date` (SSF): does a number format contain date tokens? */
    private fun isDateFormat(fmt: String): Boolean {
        var i = 0
        while (i < fmt.length) {
            when (fmt[i]) {
                'G' -> {
                    if (isGeneral(fmt, i)) i += 6
                    i++
                }
                '"' -> {
                    i++
                    while (i < fmt.length && fmt[i] != '"') i++
                    i++
                }
                '\\', '_' -> i += 2
                '@' -> i++
                'B', 'b', 'M', 'D', 'Y', 'H', 'S', 'E',
                'm', 'd', 'y', 'h', 's', 'e', 'g',
                -> return true
                'A', 'a', '上' -> {
                    val tail3 = fmt.substring(i).take(3).uppercase(Locale.ROOT)
                    val tail5 = fmt.substring(i).take(5).uppercase(Locale.ROOT)
                    if (tail3 == "A/P" || tail5 == "AM/PM" || tail5 == "上午/下午") return true
                    i++
                }
                '[' -> {
                    val close = fmt.indexOf(']', i)
                    val bracket = if (close < 0) fmt.substring(i) else fmt.substring(i, close + 1)
                    if (Regex("\\[[HhMmSs\\u0E0A\\u0E19\\u0E17]*]").matches(bracket)) return true
                    i = if (close < 0) fmt.length else close + 1
                }
                '.', '0', '#' -> {
                    i++
                    while (i < fmt.length && (
                            fmt[i] in "0#?.,E+-%" ||
                                (fmt[i] == '\\' && fmt.getOrNull(i + 1) == '-' &&
                                    (fmt.getOrNull(i + 2) == '0' || fmt.getOrNull(i + 2) == '#'))
                            )
                    ) i++
                }
                '?' -> {
                    val c = fmt[i]
                    i++
                    while (i < fmt.length && fmt[i] == c) i++
                }
                '*' -> {
                    i++
                    if (fmt.getOrNull(i) == ' ' || fmt.getOrNull(i) == '*') i++
                }
                '(', ')', ' ' -> i++
                '1', '2', '3', '4', '5', '6', '7', '8', '9' -> {
                    i++
                    while (i < fmt.length && fmt[i] in '0'..'9') i++
                }
                else -> i++
            }
        }
        return false
    }

    private fun isGeneral(s: String, i: Int): Boolean =
        s.regionMatches(i, "General", 0, 7, ignoreCase = true)
}
