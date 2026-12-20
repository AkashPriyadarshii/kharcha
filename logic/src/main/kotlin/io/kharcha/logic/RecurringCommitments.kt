package io.kharcha.logic

import java.math.BigInteger
import java.time.Instant
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

data class RecurringLike(
    val merchant: String,
    val amountPaise: Long,
    val cadence: String,
    val nextExpectedMs: Long,
)

data class RecurringOccurrence(
    val merchant: String,
    val amountPaise: Long,
    val dueMs: Long,
)

data class RecurringCommitments(
    val monthlyEquivalentPaise: Long,
    val dueThisMonthPaise: Long,
    val occurrences: List<RecurringOccurrence>,
    val nextDueMs: Long?,
)

data class PriceChangeTxLike(
    val merchant: String,
    val amountPaise: Long,
    val isIncome: Boolean,
    val timestampMs: Long,
    val isDeleted: Boolean? = null,
)

data class PriceChange(
    val merchant: String,
    val previousPaise: Long,
    val latestPaise: Long,
    val latestMs: Long,
)

private const val DAY_MS = 86_400_000L
private const val MIN_JS_DATE_MS = -8_640_000_000_000_000L
private const val MAX_JS_DATE_MS = 8_640_000_000_000_000L
private val ZONE: ZoneId get() = ZoneId.systemDefault()
private val BIG_TWO = BigInteger.valueOf(2L)
private val BIG_FIVE = BigInteger.valueOf(5L)
private val BIG_TWELVE = BigInteger.valueOf(12L)
private val BIG_HUNDRED = BigInteger.valueOf(100L)

/** JS `Math.floor(a / b)` for BigInteger (Kotlin `/` truncates toward zero). */
private fun floorDiv(a: BigInteger, b: BigInteger): BigInteger {
    val (q, r) = a.divideAndRemainder(b)
    return if (r.signum() != 0 && (r.signum() xor b.signum()) < 0) q.subtract(BigInteger.ONE) else q
}

/** JS `Math.floor((2 * n + d) / (2 * d))` from stats.ts, overflow-free. */
private fun roundHalfUpDiv(numerator: BigInteger, denominator: BigInteger): BigInteger {
    if (denominator.signum() == 0) return BigInteger.ZERO
    return floorDiv(numerator.multiply(BIG_TWO).add(denominator), denominator.multiply(BIG_TWO))
}

/**
 * Kotlin-only representational guard: a JS number can exceed Long's range, so an
 * exact BigInteger that does not fit saturates instead of wrapping to a
 * sign-flipped value. Whenever the oracle's number fits in Long (always up to
 * 2^53), the result is exact and identical.
 */
private fun toLongClamped(v: BigInteger): Long = when {
    v > BigInteger.valueOf(Long.MAX_VALUE) -> Long.MAX_VALUE
    v < BigInteger.valueOf(Long.MIN_VALUE) -> Long.MIN_VALUE
    else -> v.toLong()
}

// JS: new Date(nowMs); d.setHours(0, 0, 0, 0) -- local midnight.
private fun startOfToday(nowMs: Long): Long =
    Instant.ofEpochMilli(nowMs).atZone(ZONE).toLocalDate()
        .atStartOfDay(ZONE).toInstant().toEpochMilli()

// JS: new Date(d.getFullYear(), d.getMonth() + 1, 1).getTime() - 1.
private fun monthEndMs(nowMs: Long): Long {
    val date = Instant.ofEpochMilli(nowMs).atZone(ZONE).toLocalDate()
    val firstNextMonth = date.withDayOfMonth(1).plusMonths(1)
    return firstNextMonth.atStartOfDay(ZONE).toInstant().toEpochMilli() - 1
}

/**
 * Advance `anchorMs` by [steps] cadence steps from the ORIGINAL anchor date.
 * Returns null where the JS oracle produces an Invalid Date (NaN): the
 * Monthly/Yearly branches construct Date objects; the Weekly branch is plain
 * arithmetic and never becomes NaN.
 */
private fun advance(anchorMs: Long, cadence: String, steps: Int): Long? {
    if (cadence == "Weekly") {
        val delta = steps.toLong() * 7L * DAY_MS
        // JS double arithmetic never wraps; saturate instead of overflowing.
        return if (anchorMs > Long.MAX_VALUE - delta) Long.MAX_VALUE else anchorMs + delta
    }
    if (anchorMs !in MIN_JS_DATE_MS..MAX_JS_DATE_MS) return null
    val anchor = try {
        LocalDateTime.ofInstant(Instant.ofEpochMilli(anchorMs), ZONE)
    } catch (e: RuntimeException) {
        return null
    }
    if (cadence == "Yearly") {
        val year = anchor.year + steps
        return try {
            val ym = YearMonth.of(year, anchor.monthValue)
            val day = minOf(anchor.dayOfMonth, ym.lengthOfMonth())
            LocalDateTime.of(year, ym.monthValue, day, anchor.hour, anchor.minute, anchor.second, anchor.nano)
                .atZone(ZONE).toInstant().toEpochMilli()
        } catch (e: RuntimeException) {
            null
        }
    }
    // Monthly (and any unknown cadence treated as monthly), clamped day-of-month.
    return try {
        val targetMonth = YearMonth.from(anchor).plusMonths(steps.toLong())
        val day = minOf(anchor.dayOfMonth, targetMonth.lengthOfMonth())
        LocalDateTime.of(
            targetMonth.year, targetMonth.monthValue, day,
            anchor.hour, anchor.minute, anchor.second, anchor.nano,
        ).atZone(ZONE).toInstant().toEpochMilli()
    } catch (e: RuntimeException) {
        null
    }
}

fun computeRecurringCommitments(subs: List<RecurringLike>, nowMs: Long): RecurringCommitments {
    val todayStart = startOfToday(nowMs)
    val end = monthEndMs(nowMs)

    var totalTwelfths = BigInteger.ZERO
    val occurrences = mutableListOf<RecurringOccurrence>()
    var nextDueMs: Long? = null

    for (sub in subs) {
        val amount = maxOf(0L, sub.amountPaise)
        val amountBig = BigInteger.valueOf(amount)
        totalTwelfths = totalTwelfths.add(
            when (sub.cadence) {
                "Weekly" -> amountBig.multiply(BigInteger.valueOf(52L))
                "Yearly" -> amountBig
                else -> amountBig.multiply(BIG_TWELVE)
            },
        )

        if (sub.nextExpectedMs <= 0L) continue
        // Roll the anchor forward to the first occurrence >= today (max ~60 steps).
        var steps = 0
        var due: Long? = sub.nextExpectedMs
        while (due != null && due < todayStart && steps < 60) {
            steps += 1
            due = advance(sub.nextExpectedMs, sub.cadence, steps)
        }
        // Cap exhausted while still in the past: never emit phantom past dues.
        if (due == null || due < todayStart) continue
        var guard = 0
        while (guard < 40) {
            val dueNow = due ?: break
            if (dueNow > end) break
            occurrences.add(RecurringOccurrence(sub.merchant, amount, dueNow))
            val currentNext = nextDueMs
            if (currentNext == null || dueNow < currentNext) nextDueMs = dueNow
            guard += 1
            due = advance(sub.nextExpectedMs, sub.cadence, steps + guard)
        }
    }

    // Array.sort is stable; sortWith (TimSort) is stable too, so equal dues keep insertion order.
    occurrences.sortWith(compareBy { it.dueMs })
    var dueThisMonth = BigInteger.ZERO
    for (o in occurrences) dueThisMonth = dueThisMonth.add(BigInteger.valueOf(o.amountPaise))

    return RecurringCommitments(
        monthlyEquivalentPaise = if (subs.isEmpty()) 0L else toLongClamped(roundHalfUpDiv(totalTwelfths, BIG_TWELVE)),
        dueThisMonthPaise = toLongClamped(dueThisMonth),
        occurrences = occurrences,
        nextDueMs = nextDueMs,
    )
}

/**
 * Flag recurring merchants whose latest charge drifted from the previous one:
 * beyond 5% of the larger amount, but inside a plausible 0.5x-2x band
 * (outside the band reads as a different purchase, not a price change).
 */
fun detectPriceChanges(
    txs: List<PriceChangeTxLike>,
    subMerchants: List<String>,
    nowMs: Long? = null,
): List<PriceChange> {
    if (subMerchants.isEmpty()) return emptyList()
    // A supplied cutoff excludes future-dated rows before grouping so they
    // cannot become the "latest" charge. Rows at or before nowMs keep prior behaviour.
    val cutoff: Long? = nowMs
    val wanted = subMerchants.mapTo(mutableSetOf()) { JsCompat.trimJs(it).lowercase(Locale.ROOT) }
    val byMerchant = LinkedHashMap<String, MutableList<PriceChangeTxLike>>()
    for (tx in txs) {
        if (tx.isIncome || tx.isDeleted == true || tx.amountPaise <= 0L) continue
        if (cutoff != null && tx.timestampMs > cutoff) continue
        val key = JsCompat.trimJs(tx.merchant).lowercase(Locale.ROOT)
        if (key !in wanted) continue
        byMerchant.getOrPut(key) { mutableListOf() }.add(tx)
    }

    val flags = mutableListOf<PriceChange>()
    // Map iteration order = first-appearance order, exactly like JS Map.
    for (list in byMerchant.values) {
        if (list.size < 2) continue
        val sorted = list.sortedWith(compareByDescending { it.timestampMs })
        val latest = sorted[0]
        val previous = sorted[1]
        val hi = maxOf(latest.amountPaise, previous.amountPaise)
        val lo = minOf(latest.amountPaise, previous.amountPaise)
        if (hi == 0L) continue
        val hiBig = BigInteger.valueOf(hi)
        val loBig = BigInteger.valueOf(lo)
        val beyondTolerance = hiBig.subtract(loBig).multiply(BIG_HUNDRED) > hiBig.multiply(BIG_FIVE)
        val latestBig = BigInteger.valueOf(latest.amountPaise)
        val previousBig = BigInteger.valueOf(previous.amountPaise)
        val inPlausibleBand =
            latestBig.multiply(BIG_TWO) >= previousBig && previousBig.multiply(BIG_TWO) >= latestBig
        if (beyondTolerance && inPlausibleBand) {
            flags.add(
                PriceChange(
                    merchant = latest.merchant,
                    previousPaise = previous.amountPaise,
                    latestPaise = latest.amountPaise,
                    latestMs = latest.timestampMs,
                ),
            )
        }
    }
    return flags
}
