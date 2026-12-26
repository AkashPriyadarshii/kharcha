package io.kharcha.logic

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Port of `src/utils/paydayProjection.ts` (Long API).
 *
 * Payday-lite month-end projection: pure and derived only. Every paise
 * subtracted or added is traceable to one dated schedule occurrence or one
 * explicit income event inside this month; when the derived balance is
 * unknown the projection is null rather than a guessed figure.
 *
 * JS parity notes (traps):
 *  - `Number.isSafeInteger` checks are kept: every accumulator and boundary is
 *    compared against [JsCompat.MAX_SAFE_LONG]; unsafe arithmetic returns null
 *    (never a wrap). Products/sums use Math.*Exact first so Long overflow is
 *    also null, matching JS's unsafe check.
 *  - `new Date(nowMs)` is Invalid outside +/-8.64e15 ms; the month window is
 *    therefore null there (JS getFullYear() is NaN -> Invalid Date -> null).
 *  - The month window is LOCAL time: [nowMs, firstOfNextMonth) via
 *    [ZoneId.systemDefault], with `atStartOfDay` reproducing JS's local-midnight
 *    `new Date(y, m + 1, 1)` (DST gap normalization, years 0..99 -> 1900+y).
 *  - Occurrences are strictly after nowMs and strictly before the first of
 *    next month, delegated to [BillSchedule.occurrencesBetween].
 *  - `positiveZero` is the identity on Long (-0 is not representable).
 *
 * Unrepresentable JS inputs (fractional/NaN/Infinity numbers, string numbers,
 * non-enum cadence strings) are listed in PaydayProjectionTest's ledger.
 */
/**
 * JS-shaped commitment input at the data-mapping boundary.
 * `totalPayments == null` means open-ended (JS null); JS `undefined` is
 * conflated with null here (see PaydayProjectionTest's ledger).
 */
data class PaydayCommitmentLike(
    val amountPaise: Long?,
    val cadence: BillCadence?,
    val nextDueMs: Long?,
    val lastPaidMs: Long? = null,
    val paymentsMade: Long?,
    val totalPayments: Long? = null,
)

data class PaydayIncomeEvent(
    val amountPaise: Long?,
    val atMs: Long?,
)

data class PaydayProjection(
    val projectedPaise: Long,
    val duesPaise: Long,
    val incomePaise: Long,
    val partial: Boolean,
    val occurrenceCount: Long,
)

private const val MIN_JS_DATE_MS = -8_640_000_000_000_000L
private const val MAX_JS_DATE_MS = 8_640_000_000_000_000L

private fun isSafeInteger(value: Long?): Boolean =
    value != null && value >= -JsCompat.MAX_SAFE_LONG && value <= JsCompat.MAX_SAFE_LONG

private fun isSafePositivePaise(value: Long?): Boolean =
    value != null && value > 0L && value <= JsCompat.MAX_SAFE_LONG

/** Normalise -0 to +0 so callers never display a negative zero (-0 is not a Long). */
private fun positiveZero(value: Long): Long = if (value == 0L) 0L else value

/**
 * JS `new Date(y, nowMonth + 1, 1).getTime()` for `new Date(nowMs)`, or null when
 * that Date is Invalid / outside the +/-8.64e15 ms range.
 */
private fun jsNextMonthStartMs(nowMs: Long): Long? {
    if (nowMs < MIN_JS_DATE_MS || nowMs > MAX_JS_DATE_MS) return null // Invalid Date
    return try {
        val zone = ZoneId.systemDefault()
        val now = Instant.ofEpochMilli(nowMs).atZone(zone)
        // JS `new Date(y, ...)` maps years 0..99 to 1900+y; getFullYear() does not.
        val year = if (now.year in 0..99) now.year + 1900 else now.year
        val next = LocalDate.of(year, now.monthValue, 1).plusMonths(1).atStartOfDay(zone)
        val ms = next.toInstant().toEpochMilli()
        if (ms < MIN_JS_DATE_MS || ms > MAX_JS_DATE_MS) null else ms
    } catch (_: RuntimeException) {
        null
    }
}

fun projectMonthEndBalance(
    derivedTotalPaise: Long?,
    commitments: List<PaydayCommitmentLike?>?,
    nowMs: Long?,
    incomeEvents: List<PaydayIncomeEvent?>? = emptyList(),
): PaydayProjection? {
    // No balance truth, no projection: null or non-safe-integer totals -> null.
    if (!isSafeInteger(derivedTotalPaise)) return null
    val derived = derivedTotalPaise!!

    // An invalid "now" cannot define a trustworthy window, so -> null.
    if (!isSafeInteger(nowMs)) return null
    val now = nowMs!!

    // The collections themselves must be arrays; a non-array shape is unknown
    // input (null), not an empty list pretending nothing is due.
    if (commitments == null) return null
    if (incomeEvents == null) return null

    // Month window [nowMs, firstOfNextMonth(nowMs)) in local time.
    val nextMonthStartMs = jsNextMonthStartMs(now) ?: return null
    if (nextMonthStartMs <= now) return null

    var partial = false
    var duesPaise = 0L
    var occurrenceCount = 0L

    for (commitment in commitments) {
        // Invalid commitment -> skip it and flag partial; valid siblings still count.
        if (commitment == null) {
            partial = true
            continue
        }
        val cadence = commitment.cadence
        val anchor = commitment.nextDueMs
        val amount = commitment.amountPaise
        val paymentsMade = commitment.paymentsMade
        val totalPayments = commitment.totalPayments

        // The schedule anchor must be finite and positive (the positive bound is
        // what the schedule engine accepts as an anchor).
        val anchorValid = anchor != null && anchor > 0L
        // Payment counts drive the ended check: sane integers; total may be null.
        val countsValid = paymentsMade != null && paymentsMade >= 0 &&
            (totalPayments == null || totalPayments >= 0)
        if (!isSafePositivePaise(amount) || cadence == null || !anchorValid || !countsValid) {
            partial = true
            continue
        }

        // Adapter: full tracked-bill shape. lastPaidMs never affects the
        // schedule; an unusable value is normalised to null upstream.
        val amountValue = amount!!
        val cadenceValue = cadence!!
        val anchorValue = anchor!!
        val bill = TrackedBill(
            id = "",
            merchant = "",
            amountPaise = amountValue,
            cadence = cadenceValue,
            nextDueMs = anchorValue,
            lastPaidMs = commitment.lastPaidMs,
            paymentsMade = paymentsMade!!,
            totalPayments = totalPayments?.toLong(),
            fundingAccountKey = null,
            active = true,
            note = null,
        )

        // Ended commitments contribute zero and are not partial.
        if (BillSchedule.isBillEnded(bill)) continue

        // Occurrences strictly after nowMs and before the first of next month.
        val occurrences = BillSchedule.occurrencesBetween(bill, now + 1, nextMonthStartMs - 1)
            .filter { it > now && it < nextMonthStartMs }
        if (occurrences.isEmpty()) continue

        // dues = amount x counted occurrences, safe-integer checked at every step.
        val duesForCommitment = try {
            Math.multiplyExact(amountValue, occurrences.size.toLong())
        } catch (_: ArithmeticException) {
            return null
        }
        if (!isSafeInteger(duesForCommitment)) return null
        duesPaise = try {
            Math.addExact(duesPaise, duesForCommitment)
        } catch (_: ArithmeticException) {
            return null
        }
        if (!isSafeInteger(duesPaise)) return null
        occurrenceCount = try {
            Math.addExact(occurrenceCount, occurrences.size.toLong())
        } catch (_: ArithmeticException) {
            return null
        }
        if (!isSafeInteger(occurrenceCount)) return null
    }

    var incomePaise = 0L
    for (event in incomeEvents) {
        // Invalid income event -> skip it and flag partial.
        if (event == null) {
            partial = true
            continue
        }
        val amount = event.amountPaise
        if (!isSafePositivePaise(amount)) {
            partial = true
            continue
        }
        val atMs = event.atMs
        if (atMs == null) {
            partial = true
            continue
        }
        // Valid out-of-window events are simply not counted (no partial flag).
        if (atMs > now && atMs < nextMonthStartMs) {
            incomePaise = try {
                Math.addExact(incomePaise, amount!!)
            } catch (_: ArithmeticException) {
                return null
            }
            if (!isSafeInteger(incomePaise)) return null
        }
    }

    // projected = derived - dues + income, safe-integer checked at each step.
    // No clamping: month-end can be negative.
    val afterDues = try {
        Math.subtractExact(derived, duesPaise)
    } catch (_: ArithmeticException) {
        return null
    }
    if (!isSafeInteger(afterDues)) return null
    val projectedPaise = try {
        Math.addExact(afterDues, incomePaise)
    } catch (_: ArithmeticException) {
        return null
    }
    if (!isSafeInteger(projectedPaise)) return null

    return PaydayProjection(
        projectedPaise = positiveZero(projectedPaise),
        duesPaise = positiveZero(duesPaise),
        incomePaise = positiveZero(incomePaise),
        partial = partial,
        occurrenceCount = occurrenceCount,
    )
}
