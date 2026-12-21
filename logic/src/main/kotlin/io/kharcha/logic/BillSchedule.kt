package io.kharcha.logic

import java.time.Instant
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId

enum class BillCadence(val wire: String) {
    WEEKLY("Weekly"), MONTHLY("Monthly"), YEARLY("Yearly");
    companion object {
        fun fromWire(s: String?): BillCadence? = entries.firstOrNull { it.wire == s }
    }
}

data class TrackedBill(
    val id: String,
    val merchant: String,
    val amountPaise: Long,
    val cadence: BillCadence,
    val nextDueMs: Long,
    val anchorMs: Long? = null,
    val lastPaidMs: Long? = null,
    val paymentsMade: Long,
    val totalPayments: Long? = null,
    val fundingAccountKey: String? = null,
    val active: Boolean,
    val note: String? = null,
)

object BillSchedule {
    const val DAY_MS: Long = 86_400_000L
    private const val MAX_STEPS = 400
    private const val MAX_OCCURRENCES = 64
    private val zone: ZoneId get() = ZoneId.systemDefault()

    fun recurrenceAnchorMs(bill: TrackedBill): Long {
        val anchor = bill.anchorMs
        return if (anchor != null && anchor > 0L) anchor else bill.nextDueMs
    }

    fun reconciledAnchorMs(
        bill: TrackedBill,
        patchNextDueMs: Long? = null,
        patchCadence: BillCadence? = null,
    ): Long? {
        val dueChanged = patchNextDueMs != null && patchNextDueMs != bill.nextDueMs
        val cadenceChanged = patchCadence != null && patchCadence != bill.cadence
        if (!dueChanged && !cadenceChanged) return bill.anchorMs
        return patchNextDueMs ?: bill.nextDueMs
    }

    private fun unpaidFromMs(bill: TrackedBill, fromMs: Long): Long =
        maxOf(fromMs, bill.nextDueMs)

    private fun occurrenceAtStep(bill: TrackedBill, steps: Long): Long {
        val anchorMs = recurrenceAnchorMs(bill)
        if (bill.cadence == BillCadence.WEEKLY) {
            // Overflow/out-of-range -> sentinel the window checks exclude (JS: Invalid Date is skipped).
            return try {
                Math.addExact(anchorMs, Math.multiplyExact(steps, 7 * DAY_MS))
            } catch (e: RuntimeException) {
                Long.MIN_VALUE
            }
        }
        val anchor = try {
            LocalDateTime.ofInstant(Instant.ofEpochMilli(anchorMs), zone)
        } catch (e: RuntimeException) {
            return Long.MIN_VALUE
        }
        return try {
        if (bill.cadence == BillCadence.YEARLY) {
            val year = anchor.year + steps.toInt()
            val ym = YearMonth.of(year, anchor.monthValue)
            val day = minOf(anchor.dayOfMonth, ym.lengthOfMonth())
            LocalDateTime.of(year, ym.monthValue, day, anchor.hour, anchor.minute, anchor.second, anchor.nano)
                .atZone(zone).toInstant().toEpochMilli()
        } else {
            val ym = YearMonth.from(anchor).plusMonths(steps)
            val day = minOf(anchor.dayOfMonth, ym.lengthOfMonth())
            LocalDateTime.of(ym.year, ym.monthValue, day, anchor.hour, anchor.minute, anchor.second, anchor.nano)
                .atZone(zone).toInstant().toEpochMilli()
        }
        } catch (e: RuntimeException) { Long.MIN_VALUE }
    }

    private fun hasValidAnchor(bill: TrackedBill): Boolean = recurrenceAnchorMs(bill) > 0L

    /** Extreme-ms guard (JS Invalid Date class): anchor must convert to a real date. */
    private fun hasConvertibleAnchor(bill: TrackedBill): Boolean {
        val ms = recurrenceAnchorMs(bill)
        if (ms < -8_640_000_000_000_000L || ms > 8_640_000_000_000_000L) return false // JS Date range
        return try {
            LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), zone); true
        } catch (e: RuntimeException) { false }
    }

    fun isBillEnded(bill: TrackedBill): Boolean =
        bill.totalPayments != null && bill.paymentsMade >= bill.totalPayments

    private fun startingStep(bill: TrackedBill, fromMs: Long): Long {
        val anchorMs = recurrenceAnchorMs(bill)
        if (anchorMs >= fromMs) return 0L
        val anchor = LocalDateTime.ofInstant(Instant.ofEpochMilli(anchorMs), zone)
        val target = LocalDateTime.ofInstant(Instant.ofEpochMilli(fromMs), zone)
        var step: Long = when (bill.cadence) {
            BillCadence.WEEKLY -> ceilDiv(fromMs - anchorMs, 7 * DAY_MS)
            BillCadence.YEARLY -> (target.year - anchor.year - 1).toLong()
            BillCadence.MONTHLY ->
                ((target.year - anchor.year) * 12 + (target.monthValue - anchor.monthValue) - 1).toLong()
        }
        step = maxOf(0L, step)
        var guard = 0
        while (step > 0 && occurrenceAtStep(bill, step - 1) >= fromMs) { step -= 1; if (++guard > 1_000_000) break }
        guard = 0
        while (occurrenceAtStep(bill, step) < fromMs) { step += 1; if (++guard > 1_000_000) break }
        return step
    }

    private fun ceilDiv(a: Long, b: Long): Long =
        if (a >= 0) (a + b - 1) / b else a / b

    private fun finalStepExclusive(bill: TrackedBill): Long {
        val total = bill.totalPayments ?: return Long.MAX_VALUE
        val remaining = total - bill.paymentsMade
        if (remaining <= 0) return 0L
        return startingStep(bill, bill.nextDueMs) + remaining
    }

    fun nextDueAfter(bill: TrackedBill, fromMs: Long): Long? {
        if (!hasValidAnchor(bill) || !hasConvertibleAnchor(bill) || isBillEnded(bill)) return null
        try { LocalDateTime.ofInstant(Instant.ofEpochMilli(fromMs), zone) } catch (e: RuntimeException) { return null }
        val from = unpaidFromMs(bill, fromMs)
        val first = startingStep(bill, from)
        val finalStep = finalStepExclusive(bill)
        var steps = first
        while (steps <= first + MAX_STEPS && steps < finalStep) {
            val dueMs = occurrenceAtStep(bill, steps)
            if (dueMs >= from) return dueMs
            steps += 1
        }
        return null
    }

    fun occurrencesBetween(bill: TrackedBill, startMs: Long, endMs: Long): List<Long> {
        if (!hasValidAnchor(bill) || !hasConvertibleAnchor(bill) || isBillEnded(bill) || endMs < startMs) return emptyList()
        try {
            LocalDateTime.ofInstant(Instant.ofEpochMilli(startMs), zone)
            LocalDateTime.ofInstant(Instant.ofEpochMilli(endMs), zone)
        } catch (e: RuntimeException) { return emptyList() }
        val from = unpaidFromMs(bill, startMs)
        val first = startingStep(bill, from)
        val finalStep = finalStepExclusive(bill)
        val out = mutableListOf<Long>()
        var steps = first
        while (steps <= first + MAX_STEPS && steps < finalStep && out.size < MAX_OCCURRENCES) {
            val dueMs = occurrenceAtStep(bill, steps)
            if (dueMs > endMs) break
            if (dueMs >= from) out.add(dueMs)
            steps += 1
        }
        return out
    }
}
