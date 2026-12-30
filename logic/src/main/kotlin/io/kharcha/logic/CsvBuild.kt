package io.kharcha.logic

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Row shape consumed by [CsvBuild.buildTransactionsCsv] (JS `KharchaTransaction` subset). */
data class CsvExportRow(
    val id: Long,
    val timestampMs: Long,
    val merchant: String,
    val category: String,
    val isIncome: Boolean,
    val amountPaise: Long,
    val paymentMethod: String? = null,
    val upiRef: String? = null,
    val note: String? = null,
)

/** Port of `kharcha/src/utils/csv.ts` (export direction). */
object CsvBuild {

    private val formulaPrefixRe = Regex("^[\\s\\t\\r\\n]*[=+\\-@]|^[\\t\\r\\n]")
    private val needsQuoteRe = Regex("[\"\n\r,]")

    fun escapeCsvCell(value: String?, alwaysQuote: Boolean = false): String {
        val raw = value ?: ""
        val safe = if (formulaPrefixRe.containsMatchIn(raw)) "'$raw" else raw
        if (alwaysQuote || needsQuoteRe.containsMatchIn(safe)) {
            return "\"" + safe.replace("\"", "\"\"") + "\""
        }
        return safe
    }

    // JS Date.toISOString(): always SSS millis + Z.
    private val isoFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            .withZone(ZoneOffset.UTC)

    fun buildTransactionsCsv(transactions: List<CsvExportRow>): String {
        val header = "id,date,merchant,category,type,amount_inr,payment_method,upi_ref,note"
        val rows = transactions.map { t ->
            val date = isoFormatter.format(Instant.ofEpochMilli(t.timestampMs))
            val merchant = escapeCsvCell(t.merchant, true)
            val category = escapeCsvCell(t.category, true)
            val type = if (t.isIncome) "income" else "debit"
            val amount = formatRupees2dp(t.amountPaise)
            val method = escapeCsvCell(t.paymentMethod)
            val ref = escapeCsvCell(t.upiRef)
            val note = escapeCsvCell(t.note, true)
            listOf(escapeCsvCell(t.id.toString()), date, merchant, category, type, amount, method, ref, note)
                .joinToString(",")
        }
        return (listOf(header) + rows).joinToString("\n")
    }

    /** JS `(paise / 100).toFixed(2)` via integer math (sign-safe). */
    private fun formatRupees2dp(paise: Long): String {
        val sign = if (paise < 0) "-" else ""
        val abs = Money.safeAbsPaise(paise)
        return "$sign${abs / 100}.${(abs % 100).toString().padStart(2, '0')}"
    }
}
