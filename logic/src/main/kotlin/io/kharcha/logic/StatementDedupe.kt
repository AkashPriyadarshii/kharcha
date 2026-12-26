package io.kharcha.logic

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.floor

enum class StatementDuplicateVerdict(val wire: String) {
    DUPLICATE_HASH("duplicate-hash"),
    DUPLICATE_REFERENCE("duplicate-reference"),
    DUPLICATE_AMOUNT_DATE("duplicate-amount-date"),
}

data class StatementMatchDraft(
    val dateMs: Long,
    val amountPaise: Long,
    val isIncome: Boolean,
    val merchant: String,
    val reference: String?,
)

data class StatementMatchExisting(
    val amountPaise: Long,
    val isIncome: Boolean,
    val merchant: String,
    val note: String? = null,
    val upiRef: String? = null,
    val timestampMs: Long,
    val isDeleted: Boolean? = null,
)

/**
 * Port of `statementDedupe.ts`: tiered claim matching (reference > hash >
 * amount+date), claim-once across all tiers. JS NaN-date rows are
 * unrepresentable in the Long API; out-of-JS-Date-range instants are
 * treated as ineligible/unusable (JS would bucket them to NaN days).
 */
object StatementDedupe {
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private const val MAX_DATE_MS = 8_640_000_000_000_000L
    private const val DAY_MS = 86_400_000L

    fun localDayStartMs(ms: Long): Long {
        if (ms < -MAX_DATE_MS || ms > MAX_DATE_MS) return Long.MIN_VALUE
        val d = try {
            LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), zone)
        } catch (_: RuntimeException) {
            return Long.MIN_VALUE
        }
        return d.toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
    }

    private fun normalizeMerchant(merchant: String): String =
        JsCompat.collapseWhitespace(JsCompat.trimJs(merchant.lowercase(java.util.Locale.ROOT)))

    fun statementHashKey(dateMs: Long, amountPaise: Long, merchant: String): String =
        "$dateMs|$amountPaise|${normalizeMerchant(merchant)}"

    private fun directionKey(isIncome: Boolean): String = if (isIncome) "in" else "out"

    private data class IndexedExisting(
        val tx: StatementMatchExisting,
        val index: Int,
        val dayStartMs: Long,
        val hashKey: String,
        val amountDateKey: String,
        val noteAndMerchantLower: String,
    )

    private fun isEligible(tx: StatementMatchExisting): Boolean =
        tx.isDeleted != true && tx.timestampMs in -MAX_DATE_MS..MAX_DATE_MS

    private fun isUsableDraft(draft: StatementMatchDraft): Boolean =
        draft.dateMs in -MAX_DATE_MS..MAX_DATE_MS && draft.amountPaise > 0L

    fun matchStatementRows(
        drafts: List<StatementMatchDraft>,
        existingTxs: List<StatementMatchExisting>,
    ): Map<Int, StatementDuplicateVerdict> {
        val result = LinkedHashMap<Int, StatementDuplicateVerdict>()
        val claimedExisting = HashSet<Int>()

        val indexed = mutableListOf<IndexedExisting>()
        for (i in existingTxs.indices) {
            val tx = existingTxs[i]
            if (!isEligible(tx)) continue
            val dayStart = localDayStartMs(tx.timestampMs)
            indexed.add(
                IndexedExisting(
                    tx, i, dayStart,
                    "${statementHashKey(dayStart, tx.amountPaise, tx.merchant)}|${directionKey(tx.isIncome)}",
                    "$dayStart|${tx.amountPaise}|${directionKey(tx.isIncome)}",
                    "${tx.note ?: ""}\n${tx.merchant}".lowercase(java.util.Locale.ROOT),
                ),
            )
        }

        val draftDayStart: List<Long?> = drafts.map { if (it.dateMs in -MAX_DATE_MS..MAX_DATE_MS) localDayStartMs(it.dateMs) else null }

        // Tier 1 — reference within ±3 local days, same amount + direction.
        for (i in drafts.indices) {
            if (result.containsKey(i)) continue
            val draft = drafts[i]
            if (!isUsableDraft(draft)) continue
            val reference = draft.reference ?: continue
            if (reference.isEmpty()) continue
            val needle = reference.lowercase(java.util.Locale.ROOT)
            val draftDay = draftDayStart[i] ?: continue
            for (entry in indexed) {
                if (claimedExisting.contains(entry.index)) continue
                if (entry.tx.amountPaise != draft.amountPaise) continue
                if (entry.tx.isIncome != draft.isIncome) continue
                // JS Math.round(|diff| / DAY_MS) half-up == floor(x + 0.5).
                val dayDiff = floor(abs(entry.dayStartMs - draftDay).toDouble() / DAY_MS.toDouble() + 0.5).toLong()
                if (dayDiff > 3L) continue
                val structuredRef = entry.tx.upiRef?.let { JsCompat.trimJs(it).lowercase(java.util.Locale.ROOT) } ?: ""
                if (structuredRef != needle && !entry.noteAndMerchantLower.contains(needle)) continue
                claimedExisting.add(entry.index)
                result[i] = StatementDuplicateVerdict.DUPLICATE_REFERENCE
                break
            }
        }

        // Tier 2 — hash. Queue per composite key, first-fit in input order.
        val hashQueues = HashMap<String, MutableList<IndexedExisting>>()
        for (entry in indexed) {
            if (claimedExisting.contains(entry.index)) continue
            hashQueues.getOrPut(entry.hashKey) { mutableListOf() }.add(entry)
        }
        for (i in drafts.indices) {
            if (result.containsKey(i)) continue
            val draft = drafts[i]
            if (!isUsableDraft(draft)) continue
            val draftDay = draftDayStart[i] ?: continue
            val key = "${statementHashKey(draftDay, draft.amountPaise, draft.merchant)}|${directionKey(draft.isIncome)}"
            val queue = hashQueues[key]
            if (queue.isNullOrEmpty()) continue
            val entry = queue.removeAt(0)
            claimedExisting.add(entry.index)
            result[i] = StatementDuplicateVerdict.DUPLICATE_HASH
        }

        // Tier 3 — amount + date (same local day), any merchant.
        val amountDateQueues = HashMap<String, MutableList<IndexedExisting>>()
        for (entry in indexed) {
            if (claimedExisting.contains(entry.index)) continue
            amountDateQueues.getOrPut(entry.amountDateKey) { mutableListOf() }.add(entry)
        }
        for (i in drafts.indices) {
            if (result.containsKey(i)) continue
            val draft = drafts[i]
            if (!isUsableDraft(draft)) continue
            val draftDay = draftDayStart[i] ?: continue
            val key = "$draftDay|${draft.amountPaise}|${directionKey(draft.isIncome)}"
            val queue = amountDateQueues[key]
            if (queue.isNullOrEmpty()) continue
            val entry = queue.removeAt(0)
            claimedExisting.add(entry.index)
            result[i] = StatementDuplicateVerdict.DUPLICATE_AMOUNT_DATE
        }

        return result
    }
}
