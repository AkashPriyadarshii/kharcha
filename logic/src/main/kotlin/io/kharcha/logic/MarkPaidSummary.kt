package io.kharcha.logic

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Port of `src/utils/markPaidSummary.ts`.
 *
 * Pure summary behind the mark-paid sheet: reports the due state, a charge the
 * claim matcher already settled on, and the dates a payment may honestly be
 * recorded on. It never creates a transaction.
 */

data class MinimalTx(
    val id: Any? = null,
    val merchant: String,
    val amountPaise: Long,
    val isIncome: Boolean,
    val category: String,
    val timestampMs: Long,
    val isDeleted: Boolean? = null,
)

enum class PaidDateKind(val wire: String) { TODAY("today"), YESTERDAY("yesterday"), DUE("due") }

data class PaidDateOption(val kind: PaidDateKind, val ms: Long)

enum class MarkPaidClaimKind(val wire: String) { EXACT("exact"), PRICE_CHANGE("price-change") }

data class MarkPaidClaim(
    val kind: MarkPaidClaimKind,
    val amountPaise: Long,
    val expectedPaise: Long? = null,
    val txTimestampMs: Long,
)

enum class DueLabelKind(val wire: String) {
    OVERDUE("overdue"), TODAY("today"), SOON("soon"), LATER("later"),
}

data class MarkPaidSummary(
    val dueMs: Long,
    val dueLabelKind: DueLabelKind,
    val claim: MarkPaidClaim?,
    val completesBill: Boolean,
    val paidDateOptions: List<PaidDateOption>,
)

object MarkPaidSummaries {
    private const val DAY_MS: Long = 86_400_000L

    /** JS Date range: |ms| <= 8.64e15 (outside it `new Date(ms)` is Invalid Date -> NaN). */
    private const val MAX_DATE_MS: Long = 8_640_000_000_000_000L

    private val zone: ZoneId get() = ZoneId.systemDefault()

    /** JS `new Date(ms); setHours(0,0,0,0); getTime()`; null models NaN (invalid date). */
    private fun startOfDayMs(ms: Long): Long? {
        if (ms < -MAX_DATE_MS || ms > MAX_DATE_MS) return null
        return try {
            LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), zone)
                .toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        } catch (e: RuntimeException) {
            null
        }
    }

    /** JS `setDate(getDate() - 1)` then start of day. */
    private fun dayBeforeStartMs(todayStartMs: Long): Long? {
        val previous = try {
            LocalDateTime.ofInstant(Instant.ofEpochMilli(todayStartMs), zone)
                .toLocalDate().minusDays(1)
        } catch (e: RuntimeException) {
            return null
        }
        return startOfDayMs(previous.atStartOfDay(zone).toInstant().toEpochMilli())
    }

    private fun isSafePositiveInt(v: Long): Boolean = v > 0L && v <= JsCompat.MAX_SAFE_LONG
    private fun isSafePositiveInt(v: Int): Boolean = v > 0 // every Int is a JS safe integer
    private fun isSafePositiveInt(v: Long?): Boolean = v != null && isSafePositiveInt(v)

    /** Map the matcher verdict for this bill onto summary amounts, guarded. */
    private fun mapClaim(bill: TrackedBill, txs: List<MinimalTx>, nowMs: Long): MarkPaidClaim? {
        if (BillSchedule.isBillEnded(bill) || !isSafePositiveInt(bill.amountPaise)) return null
        val normalized = txs.map { t ->
            BillClaimTxLike(
                id = t.id?.let { JsCompat.jsStringValue(it) },
                merchant = t.merchant,
                amountPaise = t.amountPaise,
                isIncome = t.isIncome,
                category = t.category,
                timestampMs = t.timestampMs,
                isDeleted = t.isDeleted,
            )
        }
        val raw = BillClaims.claimChargesForBills(listOf(bill), normalized, nowMs)[bill.id] ?: return null
        if (!isSafePositiveInt(raw.amountPaise)) return null
        if (raw.kind == BillClaimKind.PRICE_CHANGE && !isSafePositiveInt(raw.expectedPaise)) return null
        val matched = txs.firstOrNull { t ->
            t.id != null && JsCompat.jsStringValue(t.id) == raw.txId
        }
        val txTimestampMs = matched?.timestampMs ?: raw.dueMs
        return if (raw.kind == BillClaimKind.PRICE_CHANGE) {
            MarkPaidClaim(MarkPaidClaimKind.PRICE_CHANGE, raw.amountPaise, raw.expectedPaise, txTimestampMs)
        } else {
            MarkPaidClaim(MarkPaidClaimKind.EXACT, raw.amountPaise, null, txTimestampMs)
        }
    }

    fun buildMarkPaidSummary(bill: TrackedBill, txs: List<MinimalTx>, nowMs: Long): MarkPaidSummary {
        // TrackedBill.nextDueMs is a Long, so JS `Number.isFinite(...) ? ... : 0` always keeps it.
        val dueMs = bill.nextDueMs
        val totalPayments = bill.totalPayments
        val completesBill = totalPayments != null &&
            isSafePositiveInt(totalPayments) &&
            bill.paymentsMade >= 0 &&
            bill.paymentsMade.toLong() + 1L >= totalPayments.toLong()

        if (nowMs <= 0L) {
            return MarkPaidSummary(dueMs, DueLabelKind.LATER, null, completesBill, emptyList())
        }

        val todayStartMs = startOfDayMs(nowMs)
        val yesterdayStartMs = todayStartMs?.let { dayBeforeStartMs(it) }
        val dueStartMs = if (dueMs > 0L) startOfDayMs(dueMs) else todayStartMs
        // JS Math.round (half toward +Infinity) on the same long pair; null models NaN.
        val dayDiff: Long? = if (todayStartMs != null && dueStartMs != null) {
            java.lang.Math.round((dueStartMs - todayStartMs).toDouble() / DAY_MS.toDouble())
        } else {
            null
        }
        val dueLabelKind = when {
            dayDiff == null -> DueLabelKind.LATER // every JS comparison with NaN is false
            dayDiff < 0L -> DueLabelKind.OVERDUE
            dayDiff == 0L -> DueLabelKind.TODAY
            dayDiff <= 7L -> DueLabelKind.SOON
            else -> DueLabelKind.LATER
        }

        val byMs = LinkedHashMap<Long, PaidDateKind>() // insertion order, like a JS Map
        fun offer(ms: Long?, kind: PaidDateKind) {
            // A null ms is JS NaN (date out of range): the Long API has no NaN key.
            if (ms == null) return
            if (ms > nowMs || byMs.containsKey(ms)) return
            byMs[ms] = kind
        }
        // Today wins a collision with the due date; yesterday wins over due too.
        offer(todayStartMs, PaidDateKind.TODAY)
        offer(yesterdayStartMs, PaidDateKind.YESTERDAY)
        if (dueMs > 0L && dueMs <= nowMs) offer(dueStartMs, PaidDateKind.DUE)
        val paidDateOptions = byMs.entries
            .map { PaidDateOption(it.value, it.key) }
            .sortedWith(compareByDescending { it.ms })

        return MarkPaidSummary(
            dueMs = dueMs,
            dueLabelKind = dueLabelKind,
            claim = mapClaim(bill, txs, nowMs),
            completesBill = completesBill,
            paidDateOptions = paidDateOptions,
        )
    }
}
