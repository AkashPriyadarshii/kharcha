package io.kharcha.logic

import java.math.BigInteger

data class StatementHeaderMapping(
    val dateCol: Int,
    val descriptionCol: Int,
    val debitCol: Int?,
    val creditCol: Int?,
    val balanceCol: Int?,
    val signedAmountCol: Int?,
)

data class StatementRow(
    val rowIndex: Int,
    val dateRaw: String,
    val description: String,
    val debitPaise: Long?,
    val creditPaise: Long?,
    val signedPaise: Long?,
    val balancePaise: Long?,
)

data class StatementRejectedRow(val rowIndex: Int, val reason: String)

data class ParseStatementResult(
    val rows: List<StatementRow>,
    val rejected: List<StatementRejectedRow>,
    val header: StatementHeaderMapping?,
    val totalDataRows: Int,
    val truncated: Boolean,
)

/**
 * Port of `statementTable.ts`: RFC-4180-ish CSV state machine, header
 * mapping, and amount-cell parsing delegating ≤2-decimal cells to
 * [Money.parseRupeesToPaise]. JS `.trim()` maps to [JsCompat.trimJs].
 */
object StatementTable {
    const val MAX_CSV_ROWS = 20000

    private val CURRENCY_PREFIX = Regex("(₹|rs\\.?|inr)\\s*", RegexOption.IGNORE_CASE)

    private enum class FieldState { START, IN_FIELD, IN_QUOTES, AFTER_QUOTE }

    private data class CsvInternal(val rows: List<List<String>>, val truncated: Boolean)

    private fun parseCsvTextInternal(text: String): CsvInternal {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        var field = StringBuilder()
        var state = FieldState.START
        var rowDirty = false

        fun endField() {
            row.add(field.toString())
            field = StringBuilder()
            state = FieldState.START
        }
        fun endRow() {
            endField()
            rows.add(row)
            row = mutableListOf()
            rowDirty = false
        }

        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (state == FieldState.IN_QUOTES) {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        field.append('"')
                        i += 1
                    } else {
                        state = FieldState.AFTER_QUOTE
                    }
                } else {
                    field.append(ch)
                }
                i += 1
                continue
            }
            if (ch == '\r' || ch == '\n') {
                endRow()
                if (ch == '\r' && i + 1 < text.length && text[i + 1] == '\n') i += 1
                i += 1
                if (rows.size >= MAX_CSV_ROWS) return CsvInternal(rows, i < text.length)
                continue
            }
            if (ch == ',') {
                rowDirty = true
                endField()
                i += 1
                continue
            }
            if (state == FieldState.START && ch == '"') {
                rowDirty = true
                state = FieldState.IN_QUOTES
                i += 1
                continue
            }
            rowDirty = true
            field.append(ch)
            if (state == FieldState.START || state == FieldState.AFTER_QUOTE) state = FieldState.IN_FIELD
            i += 1
        }

        if (rowDirty || row.isNotEmpty() || field.isNotEmpty() || state != FieldState.START) {
            if (rows.size < MAX_CSV_ROWS) endRow()
        }
        return CsvInternal(rows, false)
    }

    fun parseCsvText(text: String): List<List<String>> = parseCsvTextInternal(text).rows

    private val dateHeaders = setOf("date", "txndate", "transactiondate", "valuedate")
    private val descriptionHeaders = setOf("description", "narration", "particulars", "details", "remarks")
    private val debitHeaders = setOf("debit", "withdrawal", "withdrawals", "dr", "debitamount")
    private val creditHeaders = setOf("credit", "deposit", "deposits", "cr", "creditamount")
    private val balanceHeaders = setOf("balance", "closingbalance", "availablebalance")
    private val signedAmountHeaders = setOf("amount")

    private fun normalizeHeader(header: String): String =
        JsCompat.trimJs(header).lowercase(java.util.Locale.ROOT).replace(Regex("[^a-z0-9]"), "")

    fun mapStatementHeaders(headerRow: List<String>): StatementHeaderMapping? {
        var dateCol = -1
        var descriptionCol = -1
        var debitCol: Int? = null
        var creditCol: Int? = null
        var balanceCol: Int? = null
        var amountCandidate: Int? = null

        for (idx in headerRow.indices) {
            val h = normalizeHeader(headerRow[idx])
            if (h.isEmpty()) continue
            if (dateCol < 0 && h in dateHeaders) dateCol = idx
            else if (descriptionCol < 0 && h in descriptionHeaders) descriptionCol = idx
            else if (debitCol == null && h in debitHeaders) debitCol = idx
            else if (creditCol == null && h in creditHeaders) creditCol = idx
            else if (balanceCol == null && h in balanceHeaders) balanceCol = idx
            else if (amountCandidate == null && h in signedAmountHeaders) amountCandidate = idx
        }

        val signedAmountCol = if (debitCol == null && creditCol == null) amountCandidate else null
        if (dateCol < 0 || descriptionCol < 0) return null
        if (debitCol == null && creditCol == null && signedAmountCol == null) return null
        return StatementHeaderMapping(dateCol, descriptionCol, debitCol, creditCol, balanceCol, signedAmountCol)
    }

    private enum class Suffix { CR, DR }

    private data class AmountToken(val magnitudePaise: Long, val suffix: Suffix?, val negative: Boolean)

    private sealed interface AmountParse {
        data object Empty : AmountParse
        data object Bad : AmountParse
        data class Ok(val token: AmountToken) : AmountParse
    }

    private fun parseAmountToken(raw: String): AmountParse {
        var s = JsCompat.trimJs(raw)
        if (s.isEmpty()) return AmountParse.Empty

        var paren = false
        if (s.length >= 2 && s.startsWith("(") && s.endsWith(")")) {
            paren = true
            s = JsCompat.trimJs(s.substring(1, s.length - 1))
            if (s.isEmpty()) return AmountParse.Bad
        }

        var suffix: Suffix? = null
        val suffixMatchCi = Regex("(?i)(cr|dr)\\.?$").find(s)
        if (suffixMatchCi != null) {
            suffix = if (suffixMatchCi.groupValues[1].lowercase(java.util.Locale.ROOT) == "cr") Suffix.CR else Suffix.DR
            s = JsCompat.trimJs(s.substring(0, suffixMatchCi.range.first))
        }

        var sawSign = false
        var negativeSign = false
        var explicitPlus = false
        // Linear scan over the prefix instead of repeated substring copies: a
        // long run of currency prefixes was quadratic on untrusted cells.
        var pos = 0
        var changed = true
        while (changed) {
            changed = false
            if (pos < s.length && (s[pos] == '-' || s[pos] == '+')) {
                if (sawSign) return AmountParse.Bad
                sawSign = true
                negativeSign = s[pos] == '-'
                explicitPlus = !negativeSign
                pos++
                // JS trim after stripping the sign.
                while (pos < s.length && JsCompat.isJsWhitespace(s[pos])) pos++
                changed = true
                continue
            }
            val currency = CURRENCY_PREFIX.matchAt(s, pos)
            if (currency != null) {
                pos = currency.range.last + 1
                changed = true
            }
        }
        s = s.substring(pos)

        s = s.replace(Regex("[\\s,]"), "")
        if (!Regex("^\\d+(?:\\.\\d+)?$").matches(s)) return AmountParse.Bad

        val dotIdx = s.indexOf('.')
        val fracPart = if (dotIdx == -1) "" else s.substring(dotIdx + 1)
        val magnitudePaise: Long
        if (fracPart.length <= 2) {
            magnitudePaise = Money.parseRupeesToPaise(s) ?: return AmountParse.Bad
        } else {
            val intPart = if (dotIdx == -1) s else s.substring(0, dotIdx)
            // 17+ significant digits is already > maxSafe; skip the huge parse.
            val intDigits = intPart.trimStart('0').ifEmpty { "0" }
            if (intDigits.length > 16) return AmountParse.Bad
            val hundredths = BigInteger(fracPart.substring(0, 2).padEnd(2, '0'))
            val carry = if (fracPart[2] >= '5') BigInteger.ONE else BigInteger.ZERO
            val total = BigInteger(intDigits).multiply(BigInteger.valueOf(100L)).add(hundredths).add(carry)
            if (total > BigInteger.valueOf(JsCompat.MAX_SAFE_LONG)) return AmountParse.Bad
            magnitudePaise = total.toLong()
        }

        if (suffix == Suffix.CR && (negativeSign || paren)) return AmountParse.Bad
        if (suffix == Suffix.DR && explicitPlus) return AmountParse.Bad
        return AmountParse.Ok(AmountToken(magnitudePaise, suffix, negativeSign || paren))
    }

    private fun signedValue(token: AmountToken): Long {
        if (token.magnitudePaise == 0L) return 0L
        return when (token.suffix) {
            Suffix.DR -> -token.magnitudePaise
            Suffix.CR -> token.magnitudePaise
            null -> if (token.negative) -token.magnitudePaise else token.magnitudePaise
        }
    }

    fun parseStatementCsv(text: String): ParseStatementResult {
        val internal = parseCsvTextInternal(text)
        val table = internal.rows
        val truncated = internal.truncated
        if (table.isEmpty()) return ParseStatementResult(emptyList(), emptyList(), null, 0, truncated)

        val header = mapStatementHeaders(table[0])
            ?: return ParseStatementResult(emptyList(), emptyList(), null, 0, truncated)

        val rows = mutableListOf<StatementRow>()
        val rejected = mutableListOf<StatementRejectedRow>()
        var totalDataRows = 0

        fun cell(row: List<String>, col: Int?): String = if (col == null) "" else row.getOrElse(col) { "" }

        for (r in 1 until table.size) {
            val rawRow = table[r]
            if (rawRow.all { JsCompat.trimJs(it).isEmpty() }) continue
            val rowIndex = totalDataRows
            totalDataRows += 1

            val dateRaw = JsCompat.trimJs(cell(rawRow, header.dateCol))
            if (dateRaw.isEmpty()) {
                rejected.add(StatementRejectedRow(rowIndex, "bad-date"))
                continue
            }
            val description = JsCompat.trimJs(cell(rawRow, header.descriptionCol))
            if (description.isEmpty()) {
                rejected.add(StatementRejectedRow(rowIndex, "no-description"))
                continue
            }

            var badAmount = false
            var debitPaise: Long? = null
            var creditPaise: Long? = null
            var signedPaise: Long? = null
            var balancePaise: Long? = null

            if (header.debitCol != null) {
                when (val parsed = parseAmountToken(cell(rawRow, header.debitCol))) {
                    is AmountParse.Bad -> badAmount = true
                    is AmountParse.Ok -> if (parsed.token.suffix == Suffix.CR) badAmount = true else debitPaise = parsed.token.magnitudePaise
                    AmountParse.Empty -> Unit
                }
            }
            if (!badAmount && header.creditCol != null) {
                when (val parsed = parseAmountToken(cell(rawRow, header.creditCol))) {
                    is AmountParse.Bad -> badAmount = true
                    is AmountParse.Ok -> if (parsed.token.suffix == Suffix.DR) badAmount = true else creditPaise = parsed.token.magnitudePaise
                    AmountParse.Empty -> Unit
                }
            }
            if (!badAmount && header.signedAmountCol != null) {
                when (val parsed = parseAmountToken(cell(rawRow, header.signedAmountCol))) {
                    is AmountParse.Bad -> badAmount = true
                    is AmountParse.Ok -> signedPaise = signedValue(parsed.token)
                    AmountParse.Empty -> Unit
                }
            }
            if (!badAmount && header.balanceCol != null) {
                when (val parsed = parseAmountToken(cell(rawRow, header.balanceCol))) {
                    is AmountParse.Bad -> badAmount = true
                    is AmountParse.Ok -> balancePaise = signedValue(parsed.token)
                    AmountParse.Empty -> Unit
                }
            }

            if (badAmount || (debitPaise == null && creditPaise == null && signedPaise == null)) {
                rejected.add(StatementRejectedRow(rowIndex, "bad-amount"))
                continue
            }

            if (header.debitCol != null || header.creditCol != null) {
                if (debitPaise != null && creditPaise != null) signedPaise = creditPaise - debitPaise
                else if (creditPaise != null) signedPaise = creditPaise
                else if (debitPaise != null) signedPaise = if (debitPaise == 0L) 0L else -debitPaise
            }

            rows.add(StatementRow(rowIndex, dateRaw, description, debitPaise, creditPaise, signedPaise, balancePaise))
        }

        return ParseStatementResult(rows, rejected, header, totalDataRows, truncated)
    }
}
