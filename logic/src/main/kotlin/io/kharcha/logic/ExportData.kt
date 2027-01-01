package io.kharcha.logic

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

enum class ExportRange(val wire: String) {
    THIS_MONTH("this-month"), LAST_3_MONTHS("last-3-months"), ALL("all"),
}

enum class ExportTxType(val wire: String) {
    EXPENSE("expense"), INCOME("income"), TRANSFER("transfer"),
}

data class ExportTxLike(
    val id: Long,
    val amountPaise: Long,
    val merchant: String?,
    val category: String?,
    val isIncome: Boolean,
    val timestampMs: Long,
    val bankName: String? = null,
    val accountMask: String? = null,
    val note: String? = null,
    val paymentMethod: String? = null,
    val upiRef: String? = null,
    val isDeleted: Boolean? = null,
    val needsReview: Boolean = false,
    val balancePaise: Long? = null,
    val sender: String? = null,
    val currency: String = "INR",
)

data class ExportRow(
    val id: Long,
    val dateIso: String,
    val merchant: String,
    val category: String,
    val type: ExportTxType,
    val amountRupees: String,
    val bankName: String,
    val accountMask: String,
    val note: String,
    val paymentMethod: String,
    val upiRef: String,
    val deleted: String,
    val needsReview: Boolean = false,
    val balancePaise: Long? = null,
    val sender: String = "",
    val currency: String = "INR",
)

data class ExportCsvResult(val csv: String, val rowCount: Int)
data class ExportJsonResult(val json: String, val rowCount: Int)

/**
 * Port of `exportData.ts` (Long API). JS non-finite/fractional timestamps
 * are unrepresentable; a null anchor means "now" (JS default Date.now()).
 * Out-of-JS-Date-range timestamps yield '' for dateIso (JS would format
 * Invalid Date fields as NaN — divergence documented, uncovered by tests).
 * JSON output is hand-written to match JS JSON.stringify(_, null, 2)
 * key order, indentation and string escaping (no JSON lib in :logic).
 */
object ExportData {
    const val EXPORT_CSV_HEADER =
        "id,date,merchant,category,type,amount_inr,bank_name,account_mask,note,deleted,payment_method,upi_ref,needs_review,balance_paise,sender,currency"

    private val zone: ZoneId get() = ZoneId.systemDefault()
    private const val MAX_DATE_MS = 8_640_000_000_000_000L

    private fun pad2(n: Int): String = n.toString().padStart(2, '0')

    /** Local YYYY-MM-DDTHH:mm:ss for a valid timestamp; '' outside JS Date range. */
    private fun toLocalIso(timestampMs: Long): String {
        if (timestampMs < -MAX_DATE_MS || timestampMs > MAX_DATE_MS) return ""
        val d = try {
            LocalDateTime.ofInstant(Instant.ofEpochMilli(timestampMs), zone)
        } catch (_: RuntimeException) {
            return ""
        }
        val year = d.year.toString().padStart(4, '0')
        return "$year-${pad2(d.monthValue)}-${pad2(d.dayOfMonth)}T${pad2(d.hour)}:${pad2(d.minute)}:${pad2(d.second)}"
    }

    private fun exportTypeOf(tx: ExportTxLike): ExportTxType {
        val category = JsCompat.trimJs(tx.category ?: "")
        if (category == "Transfer" || tx.paymentMethod == "TRANSFER") return ExportTxType.TRANSFER
        return if (tx.isIncome) ExportTxType.INCOME else ExportTxType.EXPENSE
    }

    /** Exact signed decimal rupees from paise: -1.05 / +2.50 / 0.00 (zero unsigned). */
    private fun formatAmountRupees(tx: ExportTxLike): String {
        val magnitude = Money.safeAbsPaise(tx.amountPaise)
        if (magnitude == 0L) return "0.00"
        val rupees = magnitude / 100L
        val paise = (magnitude % 100L).toInt()
        val positive = exportTypeOf(tx) == ExportTxType.INCOME || tx.isIncome
        return "${if (positive) "+" else "-"}$rupees.${pad2(paise)}"
    }

    fun txToExportRow(tx: ExportTxLike): ExportRow = ExportRow(
        id = tx.id,
        dateIso = toLocalIso(tx.timestampMs),
        merchant = tx.merchant ?: "",
        category = tx.category ?: "",
        type = exportTypeOf(tx),
        amountRupees = formatAmountRupees(tx),
        bankName = tx.bankName ?: "",
        accountMask = tx.accountMask ?: "",
        note = tx.note ?: "",
        paymentMethod = tx.paymentMethod ?: "",
        upiRef = tx.upiRef ?: "",
        deleted = if (tx.isDeleted == true) "yes" else "no",
        needsReview = tx.needsReview,
        balancePaise = tx.balancePaise,
        sender = tx.sender ?: "",
        currency = tx.currency.ifBlank { "INR" },
    )

    fun filterExportRange(
        txs: List<ExportTxLike>,
        range: ExportRange,
        nowMs: Long? = null,
    ): List<ExportTxLike> {
        val anchor = nowMs ?: System.currentTimeMillis()
        val d = try {
            if (anchor < -MAX_DATE_MS || anchor > MAX_DATE_MS) {
                LocalDateTime.ofInstant(Instant.ofEpochMilli(System.currentTimeMillis()), zone)
            } else {
                LocalDateTime.ofInstant(Instant.ofEpochMilli(anchor), zone)
            }
        } catch (_: RuntimeException) {
            LocalDateTime.ofInstant(Instant.ofEpochMilli(System.currentTimeMillis()), zone)
        }
        val monthStart = d.toLocalDate().withDayOfMonth(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val nextMonthStart = d.toLocalDate().withDayOfMonth(1).plusMonths(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val fromMs: Long = when (range) {
            ExportRange.THIS_MONTH -> monthStart
            ExportRange.LAST_3_MONTHS ->
                d.toLocalDate().withDayOfMonth(1).minusMonths(2).atStartOfDay(zone).toInstant().toEpochMilli()
            ExportRange.ALL -> Long.MIN_VALUE
        }
        val toMs: Long = nextMonthStart

        return txs
            .filter { tx ->
                tx.isDeleted != true &&
                    (range == ExportRange.ALL || (tx.timestampMs >= fromMs && tx.timestampMs < toMs))
            }
            .sortedWith(compareBy<ExportTxLike> { it.timestampMs }.thenBy { it.id })
    }

    private fun escapeCsvCell(value: String): String =
        if (value.any { it == ',' || it == '"' || it == '\r' || it == '\n' }) {
            "\"${value.replace("\"", "\"\"")}\""
        } else {
            value
        }

    private fun guardFormulaCell(value: String): String {
        if (value.startsWith("\t") || value.startsWith("\r") ||
            JsCompat.trimJs(value).startsWith("=") || JsCompat.trimJs(value).startsWith("+") ||
            JsCompat.trimJs(value).startsWith("-") || JsCompat.trimJs(value).startsWith("@")
        ) {
            return "'$value"
        }
        return value
    }

    private fun csvLine(row: ExportRow): String = listOf(
        escapeCsvCell(row.id.toString()),
        escapeCsvCell(row.dateIso),
        escapeCsvCell(guardFormulaCell(row.merchant)),
        escapeCsvCell(guardFormulaCell(row.category)),
        escapeCsvCell(row.type.wire),
        escapeCsvCell(row.amountRupees),
        escapeCsvCell(guardFormulaCell(row.bankName)),
        escapeCsvCell(guardFormulaCell(row.accountMask)),
        escapeCsvCell(guardFormulaCell(row.note)),
        escapeCsvCell(row.deleted),
        escapeCsvCell(guardFormulaCell(row.paymentMethod)),
        escapeCsvCell(guardFormulaCell(row.upiRef)),
        escapeCsvCell(if (row.needsReview) "yes" else "no"),
        escapeCsvCell(row.balancePaise?.toString() ?: ""),
        escapeCsvCell(guardFormulaCell(row.sender)),
        escapeCsvCell(guardFormulaCell(row.currency)),
    ).joinToString(",")

    fun buildExportCsv(
        txs: List<ExportTxLike>,
        range: ExportRange,
        nowMs: Long? = null,
    ): ExportCsvResult {
        val rows = filterExportRange(txs, range, nowMs).map { txToExportRow(it) }
        return ExportCsvResult(
            csv = (listOf(EXPORT_CSV_HEADER) + rows.map { csvLine(it) }).joinToString("\n"),
            rowCount = rows.size,
        )
    }

    fun buildExportJson(
        txs: List<ExportTxLike>,
        range: ExportRange,
        nowMs: Long? = null,
    ): ExportJsonResult {
        val exportedAtMs = nowMs ?: System.currentTimeMillis()
        val rows = filterExportRange(txs, range, exportedAtMs).map { txToExportRow(it) }
        return ExportJsonResult(json = buildJsonPayload(exportedAtMs, range, rows), rowCount = rows.size)
    }

    // ---- JS JSON.stringify(payload, null, 2) replica for this fixed shape ----

    private fun buildJsonPayload(exportedAtMs: Long, range: ExportRange, rows: List<ExportRow>): String {
        val sb = StringBuilder()
        sb.append("{\n")
        sb.append("  \"exportedAtMs\": ").append(exportedAtMs).append(",\n")
        sb.append("  \"range\": ").append(jsonString(range.wire)).append(",\n")
        if (rows.isEmpty()) {
            sb.append("  \"transactions\": []\n")
        } else {
            sb.append("  \"transactions\": [\n")
            rows.forEachIndexed { idx, row ->
                appendJsonRow(sb, row)
                if (idx < rows.size - 1) sb.append(",")
                sb.append("\n")
            }
            sb.append("  ]\n")
        }
        sb.append("}")
        return sb.toString()
    }

    private fun appendJsonRow(sb: StringBuilder, row: ExportRow) {
        val fields: List<Pair<String, String>> = listOf(
            "id" to row.id.toString(),
            "dateIso" to jsonString(row.dateIso),
            "merchant" to jsonString(row.merchant),
            "category" to jsonString(row.category),
            "type" to jsonString(row.type.wire),
            "amountRupees" to jsonString(row.amountRupees),
            "bankName" to jsonString(row.bankName),
            "accountMask" to jsonString(row.accountMask),
            "note" to jsonString(row.note),
            "paymentMethod" to jsonString(row.paymentMethod),
            "upiRef" to jsonString(row.upiRef),
            "deleted" to jsonString(row.deleted),
            "needsReview" to row.needsReview.toString(),
            "balancePaise" to (row.balancePaise?.toString() ?: "null"),
            "sender" to jsonString(row.sender),
            "currency" to jsonString(row.currency),
        )
        sb.append("    {\n")
        fields.forEachIndexed { idx, (key, value) ->
            sb.append("      ").append(jsonString(key)).append(": ").append(value)
            if (idx < fields.size - 1) sb.append(",")
            sb.append("\n")
        }
        sb.append("    }")
    }

    /** JS JSON.stringify string escaping (incl. lone-surrogate \uXXXX). */
    private fun jsonString(s: String): String {
        val sb = StringBuilder()
        sb.append('"')
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c == '\b' -> sb.append("\\b")
                c == '\u000C' -> sb.append("\\f")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c < ' ' -> sb.append("\\u%04x".format(c.code))
                c.isHighSurrogate() -> {
                    val next = if (i + 1 < s.length) s[i + 1] else null
                    if (next != null && next.isLowSurrogate()) {
                        sb.append(c).append(next)
                        i += 1
                    } else {
                        sb.append("\\u%04x".format(c.code))
                    }
                }
                c.isLowSurrogate() -> sb.append("\\u%04x".format(c.code))
                else -> sb.append(c)
            }
            i += 1
        }
        sb.append('"')
        return sb.toString()
    }
}
