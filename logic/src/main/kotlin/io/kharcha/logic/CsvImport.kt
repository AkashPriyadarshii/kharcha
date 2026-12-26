package io.kharcha.logic

import java.math.BigInteger
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

data class ParsedCsvTransaction(
    val amountPaise: Long, val merchant: String, val category: String,
    val note: String? = null, val timestampMs: Long? = null, val isIncome: Boolean? = null,
    val upiRef: String? = null, val paymentMethod: String? = null,
)
data class CsvParseError(val line: Int, val message: String)
data class CsvImportResult(val rows: List<ParsedCsvTransaction>, val errors: List<CsvParseError>)
data class RowFixReparse(val fixed: String, val result: CsvImportResult)

/** Physical-line split on CRLF/LF/CR (CRLF = one break); trailing break yields trailing "". */
internal fun splitPhysicalLines(source: String): List<String> {
    val out = mutableListOf<String>()
    var start = 0; var i = 0
    while (i < source.length) {
        val ch = source[i]
        if (ch == '\r') {
            out.add(source.substring(start, i))
            i += if (i + 1 < source.length && source[i + 1] == '\n') 2 else 1
            start = i
        } else if (ch == '\n') {
            out.add(source.substring(start, i)); i += 1; start = i
        } else i += 1
    }
    out.add(source.substring(start))
    return out
}

object CsvImport {
    const val MAX_CSV_CHARS = 1_000_000
    private val maxSafe = BigInteger.valueOf(9007199254740991L)

    fun formatCsvErrorReport(errors: List<CsvParseError>, source: String = ""): String {
        if (errors.isEmpty()) return "0 errors"
        val sourceLines = splitPhysicalLines(source)
        val lines = mutableListOf("${errors.size} error${if (errors.size == 1) "" else "s"}")
        for (error in errors) {
            lines.add("Line ${error.line}: ${error.message}")
            val sourceLine = sourceLines.getOrNull(error.line - 1)?.trim()
            if (!sourceLine.isNullOrEmpty()) lines.add("Source: $sourceLine")
        }
        return lines.joinToString("\n")
    }

    private fun stripFormulaPrefix(value: String): String =
        value.replace(Regex("^'(?=\\s*[=+\\-@\\t\\r\\n])"), "")

    private data class Matrix(val rows: List<List<String>>, val rowLines: List<Int>, val unclosedQuoteLine: Int?)

    private fun parseCsvMatrix(text: String): Matrix {
        val rows = mutableListOf<List<String>>()
        val rowLines = mutableListOf<Int>()
        var row = mutableListOf<String>()
        var cell = StringBuilder()
        var inQuotes = false
        var quoteStartLine = 1
        var currentLine = 1
        var rowStartLine = 1
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') { cell.append('"'); i++ }
                    else inQuotes = false
                } else if (ch == '\r') {
                    currentLine++; cell.append(ch)
                    if (i + 1 < text.length && text[i + 1] == '\n') { cell.append('\n'); i++ }
                } else {
                    if (ch == '\n') currentLine++
                    cell.append(ch)
                }
                i++; continue
            }
            if (ch == '"') {
                inQuotes = true; quoteStartLine = currentLine
            } else if (ch == ',') {
                row.add(cell.toString()); cell = StringBuilder()
            } else if (ch == '\r') {
                if (i + 1 < text.length && text[i + 1] == '\n') i++
                currentLine++; row.add(cell.toString()); rows.add(row); rowLines.add(rowStartLine)
                row = mutableListOf(); cell = StringBuilder(); rowStartLine = currentLine
            } else if (ch == '\n') {
                currentLine++; row.add(cell.toString()); rows.add(row); rowLines.add(rowStartLine)
                row = mutableListOf(); cell = StringBuilder(); rowStartLine = currentLine
            } else {
                cell.append(ch)
            }
            i++
        }
        if (inQuotes) return Matrix(emptyList(), emptyList(), quoteStartLine)
        if (cell.isNotEmpty() || row.isNotEmpty()) {
            row.add(cell.toString()); rows.add(row); rowLines.add(rowStartLine)
        }
        return Matrix(rows, rowLines, null)
    }

    private data class ParsedAmount(val amountPaise: Long, val isNegative: Boolean)

    private fun parseAmountToPaise(raw: String, isPaise: Boolean): ParsedAmount? {
        var cleaned = stripFormulaPrefix(raw.trim()).replace(Regex("[₹,\\s]"), "")
        var isNegative = false
        if (cleaned.startsWith("-")) { isNegative = true; cleaned = cleaned.substring(1) }
        else if (cleaned.startsWith("+")) cleaned = cleaned.substring(1)
        if (cleaned.isEmpty() || !Regex("^\\d+(\\.\\d{1,2})?$").matches(cleaned)) return null
        val paise: BigInteger = if (isPaise) {
            if (cleaned.contains('.')) return null
            // 17+ significant digits is already > maxSafe; skip the huge parse.
            val digits = cleaned.trimStart('0').ifEmpty { "0" }
            if (digits.length > 16) return null
            try { BigInteger(digits) } catch (_: Exception) { return null }
        } else {
            val parts = cleaned.split(".")
            // 17+ significant digits is already > maxSafe; skip the huge parse.
            val intDigits = parts[0].trimStart('0').ifEmpty { "0" }
            if (intDigits.length > 16) return null
            val whole = try { BigInteger(intDigits) } catch (_: Exception) { return null }
            val frac = if (parts.size > 1) parts[1] else ""
            whole.multiply(BigInteger.valueOf(100)).add(BigInteger.valueOf(frac.padEnd(2, '0').ifEmpty { "0" }.toLong()))
        }
        return if (paise > BigInteger.ZERO && paise <= maxSafe) ParsedAmount(paise.toLong(), isNegative) else null
    }

    private fun makeValidatedLocalTime(year: Int, month: Int, day: Int, hour: Int = 0, minute: Int = 0, second: Int = 0): Long? {
        if (month < 1 || month > 12 || day < 1 || day > 31) return null
        return try {
            val dt = LocalDateTime.of(year, month, day, hour, minute, second)
            if (dt.year != year || dt.monthValue != month || dt.dayOfMonth != day) null
            else dt.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        } catch (_: Exception) { null }
    }

    private fun parseTimestampMs(raw: String): Long? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (Regex("^\\d{10,13}$").matches(trimmed)) {
            val num = trimmed.toLong()
            return if (trimmed.length == 10) num * 1000 else num
        }
        val dmy = Regex("^(\\d{1,2})[/-](\\d{1,2})[/-](\\d{4})(?:\\s+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?)?$").matchEntire(trimmed)
        if (dmy != null) {
            return makeValidatedLocalTime(
                dmy.groupValues[3].toInt(), dmy.groupValues[2].toInt(), dmy.groupValues[1].toInt(),
                dmy.groupValues.getOrNull(4)?.toIntOrNull() ?: 0,
                dmy.groupValues.getOrNull(5)?.toIntOrNull() ?: 0,
                dmy.groupValues.getOrNull(6)?.toIntOrNull() ?: 0,
            )
        }
        val ymd = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$").matchEntire(trimmed)
        if (ymd != null) return makeValidatedLocalTime(ymd.groupValues[1].toInt(), ymd.groupValues[2].toInt(), ymd.groupValues[3].toInt())
        // JS Date.parse accepts common bank-statement formats beyond ISO;
        // cover them strictly (uuuu = proleptic year for STRICT resolution).
        // Doubt review 2026-12-19: "2026-12-25 10:00:00", "Dec 25, 2026", "2026/12/25".
        val bankPatterns = listOf(
            "uuuu-MM-dd HH:mm:ss", "uuuu-MM-dd HH:mm",
            "uuuu/MM/dd HH:mm:ss", "uuuu/MM/dd HH:mm", "uuuu/MM/dd",
            "MMM d, uuuu", "MMM d, uuuu HH:mm", "MMM d, uuuu HH:mm:ss",
            "d MMM uuuu", "d MMM uuuu HH:mm",
        )
        for (p in bankPatterns) {
            val fmt = java.time.format.DateTimeFormatter.ofPattern(p, java.util.Locale.ENGLISH)
                .withResolverStyle(java.time.format.ResolverStyle.STRICT)
            try { return java.time.LocalDateTime.parse(trimmed, fmt).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() } catch (_: Exception) { }
            try { return java.time.LocalDate.parse(trimmed, fmt).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() } catch (_: Exception) { }
        }
        // JS fallback Date.parse: cover ISO instant/offset/local forms (see QUIRKS in commit).
        try { return Instant.parse(trimmed).toEpochMilli() } catch (_: Exception) { }
        try { return OffsetDateTime.parse(trimmed).toInstant().toEpochMilli() } catch (_: Exception) { }
        try { return ZonedDateTime.parse(trimmed).toInstant().toEpochMilli() } catch (_: Exception) { }
        try { return LocalDateTime.parse(trimmed).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() } catch (_: Exception) { }
        return null
    }

    fun parseTransactionsCsv(csvText: String): CsvImportResult {
        if (csvText.trim().isEmpty()) return CsvImportResult(emptyList(), emptyList())
        if (csvText.length > MAX_CSV_CHARS) {
            return CsvImportResult(emptyList(), listOf(CsvParseError(1, "CSV input exceeds maximum size limit of $MAX_CSV_CHARS characters.")))
        }
        val (matrix, rowLines, unclosedQuoteLine) = parseCsvMatrix(csvText)
        if (unclosedQuoteLine != null) {
            return CsvImportResult(emptyList(), listOf(CsvParseError(unclosedQuoteLine, "Unclosed quoted field in CSV.")))
        }
        if (matrix.size < 2) {
            return CsvImportResult(emptyList(), listOf(CsvParseError(1, "CSV must include a header row and at least one data row.")))
        }
        val headers = matrix[0].map { it.trim().lowercase() }
        fun col(names: List<String>) = headers.indexOfFirst { names.contains(it) }
        val merchantIdx = col(listOf("merchant", "payee", "title", "description"))
        val categoryIdx = col(listOf("category", "tag"))
        val paiseIdx = col(listOf("amount_paise", "paise"))
        val rupeesIdx = col(listOf("amount_inr", "amount", "rupees"))
        val dateIdx = col(listOf("date", "timestamp", "time"))
        val typeIdx = col(listOf("type", "direction"))
        val noteIdx = col(listOf("note", "notes", "memo"))
        val upiRefIdx = col(listOf("upi_ref", "upiref", "ref", "reference"))
        val paymentMethodIdx = col(listOf("payment_method", "paymentmethod", "method"))

        if (merchantIdx == -1 || (paiseIdx == -1 && rupeesIdx == -1)) {
            return CsvImportResult(emptyList(), listOf(CsvParseError(1, "Missing required columns: merchant and amount_inr (or amount_paise).")))
        }

        val rows = mutableListOf<ParsedCsvTransaction>()
        val errors = mutableListOf<CsvParseError>()
        for (r in 1 until matrix.size) {
            val cells = matrix[r]
            if (cells.size == 1 && cells[0].trim().isEmpty()) continue
            val line = rowLines.getOrElse(r) { r + 1 }
            fun cellAt(idx: Int): String = if (idx in cells.indices) cells[idx] else ""
            val merchant = stripFormulaPrefix(cellAt(merchantIdx).trim()).trim()
            if (merchant.isEmpty()) { errors.add(CsvParseError(line, "Missing merchant.")); continue }

            val usePaise = paiseIdx != -1 && (rupeesIdx == -1 || cellAt(paiseIdx).trim().isNotEmpty())
            val rawAmount = if (usePaise) cellAt(paiseIdx) else cellAt(rupeesIdx)
            val parsedAmount = parseAmountToPaise(rawAmount, usePaise)
            if (parsedAmount == null) {
                errors.add(CsvParseError(line, "Invalid amount \"${rawAmount.trim()}\".")); continue
            }
            val rawCategory = if (categoryIdx != -1) cellAt(categoryIdx) else ""
            val category = stripFormulaPrefix(rawCategory.trim()).trim().ifEmpty { "Other" }
            val rawNote = if (noteIdx != -1) cellAt(noteIdx).trim() else ""
            val note = if (rawNote.isNotEmpty()) stripFormulaPrefix(rawNote).trim().ifEmpty { null } else null
            val timestampMs = if (dateIdx != -1) parseTimestampMs(cellAt(dateIdx)) else null
            val typeVal = if (typeIdx != -1) cellAt(typeIdx).trim().lowercase() else ""
            val isIncome = if (parsedAmount.isNegative) false else typeVal == "income" || typeVal == "credit" || typeVal == "transfer"
            val rawUpiRef = if (upiRefIdx != -1) cellAt(upiRefIdx).trim() else ""
            val upiRef = if (rawUpiRef.isNotEmpty()) stripFormulaPrefix(rawUpiRef).trim().ifEmpty { null } else null
            val rawPaymentMethod = if (paymentMethodIdx != -1) cellAt(paymentMethodIdx).trim() else ""
            val paymentMethod = if (rawPaymentMethod.isNotEmpty()) stripFormulaPrefix(rawPaymentMethod).trim().ifEmpty { null } else null

            rows.add(ParsedCsvTransaction(parsedAmount.amountPaise, merchant, category, note, timestampMs, isIncome, upiRef, paymentMethod))
        }
        return CsvImportResult(rows, errors)
    }
}

object CsvFileImport {
    const val DEFAULT_CSV_FILE_LABEL = "Selected CSV"

    fun csvFileNameLabel(name: String?): String {
        if (name.isNullOrEmpty()) return DEFAULT_CSV_FILE_LABEL
        val base = name.trim().split(Regex("[\\\\/]")).lastOrNull()?.trim() ?: ""
        return base.ifEmpty { DEFAULT_CSV_FILE_LABEL }
    }

    fun splitCsvPhysicalLines(source: String): List<String> = splitPhysicalLines(source)

    private fun dominantEol(source: String): String {
        var crlf = 0; var i = 0
        while (i < source.length) {
            if (source[i] == '\r' && i + 1 < source.length && source[i + 1] == '\n') { crlf++; i += 2 } else i++
        }
        val lfOnly = source.count { it == '\n' } - crlf
        val crOnly = source.count { it == '\r' } - crlf
        if (crlf > 0 && crlf >= lfOnly && crlf >= crOnly) return "\r\n"
        if (lfOnly > 0 && lfOnly >= crOnly) return "\n"
        if (crOnly > 0) return "\r"
        return "\n"
    }

    fun rejectedRowFixText(source: String, errorLine: Int, replacementLine: String): String {
        val lines = splitPhysicalLines(source).toMutableList()
        if (errorLine < 1 || errorLine > lines.size) return source
        lines[errorLine - 1] = replacementLine
        return lines.joinToString(dominantEol(source))
    }

    fun applyRowFixAndReparse(source: String, errorLine: Int, replacementLine: String): RowFixReparse {
        val fixed = rejectedRowFixText(source, errorLine, replacementLine)
        return RowFixReparse(fixed, CsvImport.parseTransactionsCsv(fixed))
    }

    private fun parsedRowKey(row: ParsedCsvTransaction): List<Any?> = listOf(
        row.amountPaise, row.merchant, row.category, row.note ?: "",
        row.timestampMs ?: "", row.isIncome ?: false, row.upiRef ?: "", row.paymentMethod ?: "",
    )

    fun newlyValidRowsAfterFix(before: CsvImportResult, after: CsvImportResult): List<ParsedCsvTransaction> {
        val remaining = mutableMapOf<List<Any?>, Int>()
        for (row in before.rows) {
            val key = parsedRowKey(row); remaining[key] = (remaining[key] ?: 0) + 1
        }
        val newly = mutableListOf<ParsedCsvTransaction>()
        for (row in after.rows) {
            val key = parsedRowKey(row); val count = remaining[key] ?: 0
            if (count > 0) remaining[key] = count - 1 else newly.add(row)
        }
        return newly
    }
}
