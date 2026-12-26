package io.kharcha.logic

import java.time.LocalDate
import java.time.ZoneId

data class PreviewExistingTx(
    val id: Any,
    val amountPaise: Long,
    val isIncome: Boolean,
    val category: String,
    val paymentMethod: String? = null,
    val merchant: String,
    val note: String? = null,
    val upiRef: String? = null,
    val timestampMs: Long,
    val isDeleted: Boolean? = null,
)

data class DraftTx(
    val merchant: String,
    val amountPaise: Long,
    val isIncome: Boolean,
    val category: String,
    val bankName: String?,
    val accountMask: String?,
    val timestampMs: Long,
    val note: String?,
)

enum class StatementVerdict(val wire: String) {
    NEW("new"),
    DUPLICATE_HASH("duplicate-hash"),
    DUPLICATE_REFERENCE("duplicate-reference"),
    DUPLICATE_AMOUNT_DATE("duplicate-amount-date"),
    REJECTED("rejected"),
}

data class StatementPreviewEntry(
    val rowIndex: Int,
    val dateMs: Long?,
    val draft: DraftTx?,
    val verdict: StatementVerdict,
    val reason: String?,
)

data class StatementPreviewResult(
    val entries: List<StatementPreviewEntry>,
    val counts: Map<String, Int>,
    val newCount: Int,
    val duplicateCount: Int,
    val rejectedCount: Int,
)

data class StatementPreviewOpts(val bankName: String?, val accountMask: String?, val nowMs: Long)

/**
 * Port of `statementPreview.ts`. Slash dates are always DMY; two-digit
 * years map to 2000+YY; only real calendar dates parse (round-trip check).
 * Kotlin Regex `\s`/`\d` are ASCII-only vs JS Unicode classes — statement
 * cells are ASCII in practice (documented quirk).
 */
object StatementPreview {
    private val zone: ZoneId get() = ZoneId.systemDefault()

    private val months = mapOf(
        "jan" to 0, "feb" to 1, "mar" to 2, "apr" to 3, "may" to 4, "jun" to 5,
        "jul" to 6, "aug" to 7, "sep" to 8, "oct" to 9, "nov" to 10, "dec" to 11,
    )

    private fun fullYear(yearToken: String): Int? {
        if (yearToken.length == 2) return 2000 + yearToken.toInt()
        val year = yearToken.toIntOrNull() ?: return null
        return if (year >= 1000) year else null
    }

    /** Local day-start ms when (year, monthIdx0, day) is a real calendar date. */
    private fun dayStartMsOrNull(year: Int, monthIdx0: Int, day: Int): Long? {
        if (monthIdx0 < 0 || monthIdx0 > 11 || day < 1 || day > 31) return null
        val date = try {
            LocalDate.of(year, monthIdx0 + 1, day)
        } catch (_: RuntimeException) {
            return null
        }
        if (date.year != year || date.monthValue - 1 != monthIdx0 || date.dayOfMonth != day) return null
        return date.atStartOfDay(zone).toInstant().toEpochMilli()
    }

    fun parseStatementDateMs(dateRaw: String): Long? {
        val s = JsCompat.trimJs(dateRaw)
        if (s.isEmpty()) return null

        Regex("^(\\d{4})[/.\\-](\\d{1,2})[/.\\-](\\d{1,2})$").find(s)?.let { m ->
            val year = fullYear(m.groupValues[1]) ?: return null
            // JS tries YMD first; an invalid calendar result is null, not DMY fallthrough.
            return dayStartMsOrNull(year, m.groupValues[2].toInt() - 1, m.groupValues[3].toInt())
        }

        Regex("^(\\d{1,2})[/.\\-](\\d{1,2})[/.\\-](\\d{2}|\\d{4})$").find(s)?.let { m ->
            val year = fullYear(m.groupValues[3]) ?: return null
            return dayStartMsOrNull(year, m.groupValues[2].toInt() - 1, m.groupValues[1].toInt())
        }

        Regex("^(\\d{1,2})[\\s\\-]+([A-Za-z]+)[\\s\\-]+(\\d{2}|\\d{4})$").find(s)?.let { m ->
            val monthToken = m.groupValues[2].lowercase(java.util.Locale.ROOT).take(3)
            val monthIdx = months[monthToken] ?: return null
            val year = fullYear(m.groupValues[3]) ?: return null
            return dayStartMsOrNull(year, monthIdx, m.groupValues[1].toInt())
        }

        return null
    }

    private val labelledReference = Regex("(?i)(?:utr|upi|ref(?:erence)?(?:\\s*no\\.?)?)\\s*[:#\\-]?\\s*([A-Za-z0-9]{8,})")
    private val standaloneReference = Regex("(?:^|[^A-Za-z0-9])([A-Za-z0-9]{12,})(?![A-Za-z0-9])")

    fun extractStatementReference(description: String): String? {
        labelledReference.find(description)?.let { return it.groupValues[1] }
        standaloneReference.find(description)?.let { return it.groupValues[1] }
        return null
    }

    private const val MAX_MERCHANT_CHARS = 80

    fun buildStatementPreview(
        parsed: ParseStatementResult,
        existingTxs: List<PreviewExistingTx>,
        opts: StatementPreviewOpts,
    ): StatementPreviewResult {
        val entries = mutableListOf<StatementPreviewEntry>()
        val candidateEntryIndexes = mutableListOf<Int>()
        val matchDrafts = mutableListOf<StatementMatchDraft>()

        for (row in parsed.rows) {
            val dateMs = parseStatementDateMs(row.dateRaw)
            if (dateMs == null) {
                entries.add(StatementPreviewEntry(row.rowIndex, null, null, StatementVerdict.REJECTED, "bad-date-format"))
                continue
            }

            var signed: Long? = row.signedPaise
            if (signed == null && (row.debitPaise != null || row.creditPaise != null)) {
                signed = (row.creditPaise ?: 0L) - (row.debitPaise ?: 0L)
            }
            if (signed == null) {
                entries.add(StatementPreviewEntry(row.rowIndex, dateMs, null, StatementVerdict.REJECTED, "no-amount"))
                continue
            }
            if (signed == 0L) {
                entries.add(StatementPreviewEntry(row.rowIndex, dateMs, null, StatementVerdict.REJECTED, "zero-amount"))
                continue
            }

            val reference = extractStatementReference(row.description)
            val draftTx = DraftTx(
                merchant = JsCompat.trimJs(row.description).take(MAX_MERCHANT_CHARS),
                amountPaise = kotlin.math.abs(signed),
                isIncome = signed > 0L,
                category = "Other",
                bankName = opts.bankName,
                accountMask = opts.accountMask,
                timestampMs = dateMs,
                note = reference,
            )

            candidateEntryIndexes.add(entries.size)
            matchDrafts.add(
                StatementMatchDraft(
                    dateMs = dateMs,
                    amountPaise = draftTx.amountPaise,
                    isIncome = draftTx.isIncome,
                    merchant = draftTx.merchant,
                    reference = reference,
                ),
            )
            entries.add(StatementPreviewEntry(row.rowIndex, dateMs, draftTx, StatementVerdict.NEW, null))
        }

        val matches = StatementDedupe.matchStatementRows(
            matchDrafts,
            existingTxs.map {
                StatementMatchExisting(it.amountPaise, it.isIncome, it.merchant, it.note, it.upiRef, it.timestampMs, it.isDeleted)
            },
        )
        for ((draftIndex, verdict) in matches) {
            val entryIndex = candidateEntryIndexes[draftIndex]
            val entry = entries[entryIndex]
            entries[entryIndex] = entry.copy(verdict = verdictFromDuplicate(verdict))
        }

        val counts = linkedMapOf(
            "new" to 0, "duplicate-hash" to 0, "duplicate-reference" to 0,
            "duplicate-amount-date" to 0, "rejected" to 0,
        )
        for (entry in entries) {
            counts[entry.verdict.wire] = (counts[entry.verdict.wire] ?: 0) + 1
        }

        return StatementPreviewResult(
            entries = entries.toList(),
            counts = counts,
            newCount = counts["new"] ?: 0,
            duplicateCount = (counts["duplicate-hash"] ?: 0) + (counts["duplicate-reference"] ?: 0) +
                (counts["duplicate-amount-date"] ?: 0),
            rejectedCount = counts["rejected"] ?: 0,
        )
    }

    private fun verdictFromDuplicate(v: StatementDuplicateVerdict): StatementVerdict = when (v) {
        StatementDuplicateVerdict.DUPLICATE_HASH -> StatementVerdict.DUPLICATE_HASH
        StatementDuplicateVerdict.DUPLICATE_REFERENCE -> StatementVerdict.DUPLICATE_REFERENCE
        StatementDuplicateVerdict.DUPLICATE_AMOUNT_DATE -> StatementVerdict.DUPLICATE_AMOUNT_DATE
    }
}
