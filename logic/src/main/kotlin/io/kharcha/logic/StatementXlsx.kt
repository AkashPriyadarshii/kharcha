package io.kharcha.logic

import org.dhatim.fastexcel.reader.Cell
import org.dhatim.fastexcel.reader.ReadableWorkbook
import org.dhatim.fastexcel.reader.ReadingOptions
import org.dhatim.fastexcel.reader.Sheet
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalDateTime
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
 * Cell text mirrors SheetJS `format_cell` for the formats statements use:
 * - date formats render through [formatDate], except builtin format 14
 *   (`m/d/yy`), which the JS side normalized with `dateNF: "yyyy-mm-dd"`;
 * - numeric formats support literals, grouping, fixed/optional decimals,
 *   percent and positive/negative/zero sections ([formatNumber]);
 * - everything else falls back to JS General formatting.
 *
 * Known divergences (documented, not silently fixed):
 * - Excel General display caps at ~11 significant digits in SheetJS; this
 *   port uses JS `Number.toString` ([JsCompat.jsNumberToString]).
 * - Exotic number formats (fractions, scientific, phone, conditional
 *   sections) and exotic date formats (elapsed `[h]`, Buddhist era) are not
 *   fully modeled.
 * - Excel's fake 1900-02-29 (serial 60) and time-only serials (< 1) differ:
 *   SheetJS renders day 0 as `1900-01-00`, java.time cannot.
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
     * [xlsxArrayBufferToCsvText]. This is the seam `statementSheetPick` needs
     * to build per-sheet candidates and offer a manual sheet picker.
     *
     * A zero-length buffer yields an empty list, mirroring SheetJS `read` on
     * empty input (an empty workbook). Unreadable input throws
     * `org.dhatim.fastexcel.reader.ExcelReaderException` (or an
     * `IOException`), so callers can map it to `unreadable` rather than
     * conflating it with `no-sheet`.
     */
    fun workbookSheetCsvTexts(buf: ByteArray): List<Pair<String, String>> {
        if (buf.isEmpty()) return emptyList()
        val dimensions = readSheetDimensions(buf)
        // withCellFormat=true: number formats are needed to render cells.
        return ReadableWorkbook(ByteArrayInputStream(buf), ReadingOptions(true, false)).use { workbook ->
            val sheets = workbook.sheets.iterator()
            var index = 0
            val result = mutableListOf<Pair<String, String>>()
            while (sheets.hasNext()) {
                val sheet = sheets.next()
                result.add(sheet.name to sheetToCsv(sheet, dimensions.getOrNull(index++)))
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
        try {
            ZipInputStream(ByteArrayInputStream(buf)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    when {
                        name == "xl/workbook.xml" || name == "xl/_rels/workbook.xml.rels" ->
                            parts[name] = zip.readBytes().toString(Charsets.UTF_8)
                        name.startsWith("xl/worksheets/") && name.endsWith(".xml") ->
                            // The dimension element is near the top; do not hold whole sheets.
                            parts[name] = zip.readPrefix(64 * 1024).toString(Charsets.UTF_8)
                    }
                }
            }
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
     */
    private fun sheetToCsv(sheet: Sheet, dimension: UsedRange?): String {
        val rows = sheet.read()
        val range = dimension ?: run {
            var minRow = Int.MAX_VALUE
            var maxRow = -1
            var minCol = Int.MAX_VALUE
            var maxCol = -1
            for (row in rows) {
                val r = row.rowNum - 1
                minRow = minOf(minRow, r)
                maxRow = maxOf(maxRow, r)
                for (c in 0 until row.cellCount) {
                    if (row.getCell(c) == null) continue
                    minCol = minOf(minCol, c)
                    maxCol = maxOf(maxCol, c)
                }
            }
            if (maxRow < 0 || minCol > maxCol) null else UsedRange(minRow, maxRow, minCol, maxCol)
        } ?: return ""
        val byRow = rows.associateBy { it.rowNum - 1 }
        val sb = StringBuilder()
        for (r in range.minRow..range.maxRow) {
            if (r > range.minRow) sb.append('\n')
            val row = byRow[r]
            for (c in range.minCol..range.maxCol) {
                if (c > range.minCol) sb.append(',')
                sb.append(csvField(cellText(row?.getOptionalCell(c)?.orElse(null))))
            }
        }
        return sb.toString()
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

    private fun cellText(cell: Cell?): String {
        if (cell == null) return ""
        val value = cell.value
        if (value != null) {
            return when (value) {
                is BigDecimal -> numberText(cell, value)
                is Boolean -> if (value) "TRUE" else "FALSE"
                is String -> normalizeString(value)
                else -> cell.text
            }
        }
        // A formula cell without a cached value is dropped by the default
        // XLSX read (cellFormula=false), so it contributes an empty field.
        return ""
    }

    private fun numberText(cell: Cell, value: BigDecimal): String {
        val format = cell.dataFormatString
        if (cell.dataFormatId == 14) {
            // SheetJS read with dateNF "yyyy-mm-dd": fmt 14 is normalized so
            // the DMY statement parser cannot swap month/day.
            val date = cell.asDate()?.toLocalDate() ?: return ""
            return String.format(Locale.ROOT, "%04d-%02d-%02d", date.year, date.monthValue, date.dayOfMonth)
        }
        if (format != null && isDateFormat(format)) {
            val dateTime = cell.asDate() ?: return ""
            return formatDate(dateTime, format)
        }
        if (format != null && !isGeneralFormat(format)) {
            return formatNumber(value, format)
        }
        return JsCompat.jsNumberToString(value.toDouble())
    }

    private fun isGeneralFormat(fmt: String): Boolean = fmt.trim().equals("General", ignoreCase = true)

    // -------------------------------------------------------- number formats

    /**
     * Subset of the SSF numeric engine: section selection
     * (positive;negative;zero), quoted/escaped literals, `[Red]`/`[$₹-4009]`
     * decorations, grouping, fixed/optional decimals, percent scaling.
     * Falls back to General when the format is outside the subset.
     */
    private fun formatNumber(value: BigDecimal, fmt: String): String {
        val sections = splitSections(fmt)
        val v = value.toDouble()
        val sectionIndex = when {
            v > 0 -> 0
            v < 0 -> if (sections.size > 1) 1 else 0
            else -> if (sections.size > 2) 2 else 0
        }
        var section = sections[sectionIndex]
        var wrapParen = false
        if (sections.size == 1) {
            val t = section.trim()
            if (t.startsWith("(") && t.endsWith(")")) {
                section = t.substring(1, t.length - 1)
                wrapParen = v < 0
            }
        }
        val core = findCore(section)
            ?: return if (section.contains('@')) JsCompat.jsNumberToString(v) else renderLiterals(section)
        val coreText = section.substring(core)
        if (coreText.contains('E') || coreText.contains('e')) return JsCompat.jsNumberToString(v)
        val rendered = renderSection(Math.abs(v), if (sections.size == 1) v else Math.abs(v), section, core)
            ?: return JsCompat.jsNumberToString(v)
        return when {
            wrapParen -> "($rendered)"
            sections.size == 1 && v < 0 -> "-$rendered"
            else -> rendered
        }
    }

    private fun splitSections(fmt: String): List<String> {
        val sections = mutableListOf<String>()
        val sb = StringBuilder()
        var i = 0
        while (i < fmt.length) {
            val c = fmt[i]
            when {
                c == ';' -> {
                    sections.add(sb.toString())
                    sb.setLength(0)
                    i++
                }
                c == '"' -> {
                    sb.append(c)
                    i++
                    while (i < fmt.length) {
                        val d = fmt[i]
                        sb.append(d)
                        i++
                        if (d == '"') break
                    }
                }
                c == '\\' || c == '_' || c == '*' -> {
                    sb.append(c)
                    i++
                    if (i < fmt.length) sb.append(fmt[i++])
                }
                else -> {
                    sb.append(c)
                    i++
                }
            }
        }
        sections.add(sb.toString())
        return sections
    }

    private val coreChars = "0#?.,%Ee+-"

    /** First numeric placeholder run (quoted/bracketed text skipped). */
    private fun findCore(section: String): IntRange? {
        var i = 0
        while (i < section.length) {
            when (section[i]) {
                '"' -> {
                    i++
                    while (i < section.length && section[i] != '"') i++
                    i++
                }
                '\\', '_', '*' -> i += 2
                '[' -> {
                    while (i < section.length && section[i] != ']') i++
                    i++
                }
                '0', '#', '?' -> {
                    val start = i
                    i++
                    while (i < section.length && section[i] in coreChars) i++
                    return start until i
                }
                else -> i++
            }
        }
        return null
    }

    private fun renderSection(magnitude: Double, signed: Double, section: String, core: IntRange): String? {
        val coreText = section.substring(core)
        val percent = coreText.count { it == '%' }
        val pattern = coreText.replace("%", "")
        val dot = pattern.indexOf('.')
        val intPattern = if (dot >= 0) pattern.substring(0, dot) else pattern
        val fracPattern = if (dot >= 0) pattern.substring(dot + 1) else ""
        if (intPattern.isEmpty() && fracPattern.isEmpty()) return null
        val decimals = fracPattern.count { it == '0' || it == '#' || it == '?' }
        val mandatoryFrac = fracPattern.count { it == '0' }
        val minInt = intPattern.count { it == '0' }
        val grouping = intPattern.contains(',')
        val scale = Math.pow(100.0, percent.toDouble())
        val signedScaled = signed * scale
        val magnitudeScaled = magnitude * scale

        // SSF rounds the signed value for integer-only cores (`^[#0?]+$`) and
        // the absolute value everywhere else (ties differ only at exact .5).
        val rounded = if (dot < 0) roundTo(signedScaled, 0) else roundTo(magnitudeScaled, decimals)
        val negative = rounded < 0
        val fixed = BigDecimal.valueOf(Math.abs(rounded)).setScale(decimals, RoundingMode.HALF_UP).toPlainString()

        var intPart = fixed.substringBefore('.')
        var frac = fixed.substringAfter('.', "")
        if (intPart == "0" && minInt == 0) intPart = ""
        intPart = intPart.padStart(minInt, '0')
        if (grouping) intPart = groupThousands(intPart)
        while (frac.length > mandatoryFrac && frac.endsWith("0")) frac = frac.dropLast(1)

        val number = intPart + if (frac.isNotEmpty()) ".$frac" else ""
        val prefix = renderLiterals(section.substring(0, core.first))
        val suffix = renderLiterals(section.substring(core.last + 1)) + "%".repeat(percent)
        return (if (negative) "-" else "") + prefix + number + suffix
    }

    private fun roundTo(value: Double, decimals: Int): Double {
        val dd = Math.pow(10.0, decimals.toDouble())
        val scaled = value * dd
        return if (Math.abs(scaled) <= 9_007_199_254_740_991.0) {
            Math.round(scaled) / dd
        } else {
            BigDecimal(scaled).setScale(0, RoundingMode.HALF_UP).toDouble() / dd
        }
    }

    private fun groupThousands(digits: String): String {
        if (digits.length <= 3) return digits
        val sb = StringBuilder()
        for (i in digits.indices) {
            if (i > 0 && (digits.length - i) % 3 == 0) sb.append(',')
            sb.append(digits[i])
        }
        return sb.toString()
    }

    private fun renderLiterals(s: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            when (val c = s[i]) {
                '"' -> {
                    i++
                    while (i < s.length && s[i] != '"') sb.append(s[i++])
                    i++
                }
                '\\' -> {
                    i++
                    if (i < s.length) sb.append(s[i++])
                }
                '_' -> {
                    sb.append(' ')
                    i += 2
                }
                '*' -> {
                    i++
                    if (i < s.length && (s[i] == ' ' || s[i] == '*')) i++
                }
                '[' -> {
                    val close = s.indexOf(']', i)
                    val content = if (close < 0) s.substring(i + 1) else s.substring(i + 1, close)
                    if (content.startsWith("$")) sb.append(content.substring(1).substringBefore('-'))
                    i = if (close < 0) s.length else close + 1
                }
                else -> {
                    sb.append(c)
                    i++
                }
            }
        }
        return sb.toString()
    }

    // ---------------------------------------------------------- date formats

    private enum class DateKind { YEAR, MONTH, MINUTE, DAY, HOUR, SECOND, AMPM, ELAPSED, LITERAL }

    private data class DateToken(val kind: DateKind, val text: String, val length: Int)

    private val monthsShort = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    private val monthsLong = listOf(
        "January", "February", "March", "April", "May", "June",
        "July", "August", "September", "October", "November", "December",
    )
    private val daysShort = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
    private val daysLong = listOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")

    private fun formatDate(dt: LocalDateTime, fmt: String): String {
        val tokens = resolveMinutes(tokenizeDate(fmt))
        val hasAmPm = tokens.any { it.kind == DateKind.AMPM }
        val sb = StringBuilder()
        for (t in tokens) {
            when (t.kind) {
                DateKind.LITERAL -> sb.append(t.text)
                DateKind.YEAR -> if (t.length <= 2) sb.append(pad2(dt.year % 100)) else sb.append(dt.year.toString().padStart(4, '0'))
                DateKind.MONTH -> when (t.length) {
                    1 -> sb.append(dt.monthValue)
                    2 -> sb.append(pad2(dt.monthValue))
                    3 -> sb.append(monthsShort[dt.monthValue - 1])
                    5 -> sb.append(monthsLong[dt.monthValue - 1].first())
                    else -> sb.append(monthsLong[dt.monthValue - 1])
                }
                DateKind.MINUTE -> sb.append(if (t.length >= 2) pad2(dt.minute) else dt.minute.toString())
                DateKind.DAY -> when (t.length) {
                    1 -> sb.append(dt.dayOfMonth)
                    2 -> sb.append(pad2(dt.dayOfMonth))
                    3 -> sb.append(daysShort[dt.dayOfWeek.value % 7])
                    else -> sb.append(daysLong[dt.dayOfWeek.value % 7])
                }
                DateKind.HOUR -> {
                    var h = dt.hour
                    if (hasAmPm) {
                        h %= 12
                        if (h == 0) h = 12
                    }
                    sb.append(if (t.length >= 2) pad2(h) else h.toString())
                }
                DateKind.SECOND -> sb.append(if (t.length >= 2) pad2(dt.second) else dt.second.toString())
                DateKind.AMPM -> sb.append(
                    if (t.length == 3) {
                        if (dt.hour >= 12) t.text[2] else t.text[0]
                    } else if (dt.hour >= 12) {
                        "PM"
                    } else {
                        "AM"
                    },
                )
                DateKind.ELAPSED -> {
                    // Excel serial day 0 is 1899-12-31; the fake 1900-02-29
                    // shifts later dates by one day.
                    val date = dt.toLocalDate()
                    var days = java.time.temporal.ChronoUnit.DAYS.between(LocalDate.of(1899, 12, 31), date)
                    if (!date.isBefore(LocalDate.of(1900, 3, 1))) days += 1
                    val totalSeconds = ((days * 24 + dt.hour) * 60 + dt.minute) * 60 + dt.second
                    val unit = t.text.first()
                    val amount = when (unit) {
                        'h' -> totalSeconds / 3600
                        'm' -> totalSeconds / 60
                        else -> totalSeconds
                    }
                    sb.append(amount.toString().padStart(t.text.length, '0'))
                }
            }
        }
        return sb.toString()
    }

    private fun pad2(n: Int): String = n.toString().padStart(2, '0')

    private fun tokenizeDate(fmt: String): List<DateToken> {
        val tokens = mutableListOf<DateToken>()
        var i = 0
        while (i < fmt.length) {
            val c = fmt[i]
            when {
                c == '"' -> {
                    i++
                    val sb = StringBuilder()
                    while (i < fmt.length && fmt[i] != '"') sb.append(fmt[i++])
                    if (i < fmt.length) i++
                    tokens.add(DateToken(DateKind.LITERAL, sb.toString(), 0))
                }
                c == '\\' -> {
                    i++
                    if (i < fmt.length) tokens.add(DateToken(DateKind.LITERAL, fmt[i].toString(), 0))
                    i++
                }
                c == '_' -> {
                    tokens.add(DateToken(DateKind.LITERAL, " ", 0))
                    i += 2
                }
                c == '*' -> {
                    i++
                    if (i < fmt.length && (fmt[i] == ' ' || fmt[i] == '*')) i++
                }
                c == '[' -> {
                    val close = fmt.indexOf(']', i)
                    val content = if (close < 0) fmt.substring(i + 1) else fmt.substring(i + 1, close)
                    when {
                        content.matches(Regex("[HhMmSs]*")) ->
                            tokens.add(DateToken(DateKind.ELAPSED, content.lowercase(Locale.ROOT), 0))
                        content.startsWith("$") ->
                            tokens.add(DateToken(DateKind.LITERAL, content.substring(1).substringBefore('-'), 0))
                    }
                    i = if (close < 0) fmt.length else close + 1
                }
                c.equals('A', true) -> {
                    val five = fmt.substring(i).take(5)
                    val three = fmt.substring(i).take(3)
                    when {
                        five.equals("AM/PM", true) -> { tokens.add(DateToken(DateKind.AMPM, five, 5)); i += 5 }
                        three.equals("A/P", true) -> { tokens.add(DateToken(DateKind.AMPM, three, 3)); i += 3 }
                        else -> { tokens.add(DateToken(DateKind.LITERAL, c.toString(), 0)); i++ }
                    }
                }
                c.lowercaseChar() in "ymdhseg" -> {
                    val lower = c.lowercaseChar()
                    var len = 0
                    while (i < fmt.length && fmt[i].lowercaseChar() == lower) {
                        len++
                        i++
                    }
                    val kind = when (lower) {
                        'y', 'e', 'g' -> DateKind.YEAR
                        'm' -> DateKind.MONTH
                        'd' -> DateKind.DAY
                        'h' -> DateKind.HOUR
                        's' -> DateKind.SECOND
                        else -> DateKind.YEAR
                    }
                    tokens.add(DateToken(kind, "", len))
                }
                else -> {
                    tokens.add(DateToken(DateKind.LITERAL, c.toString(), 0))
                    i++
                }
            }
        }
        return tokens
    }

    /** SSF's month/minute disambiguation: `m` is minutes after `h` or before `s`. */
    private fun resolveMinutes(tokens: List<DateToken>): List<DateToken> {
        val out = tokens.toMutableList()
        for (idx in out.indices) {
            val t = out[idx]
            if (t.kind != DateKind.MONTH) continue
            var prev: DateToken? = null
            var next: DateToken? = null
            for (j in idx - 1 downTo 0) if (out[j].kind != DateKind.LITERAL) { prev = out[j]; break }
            for (j in idx + 1 until out.size) if (out[j].kind != DateKind.LITERAL) { next = out[j]; break }
            if (prev?.kind == DateKind.HOUR || next?.kind == DateKind.SECOND) {
                out[idx] = t.copy(kind = DateKind.MINUTE)
            }
        }
        return out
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
