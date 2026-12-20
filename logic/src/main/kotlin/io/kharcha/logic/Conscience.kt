package io.kharcha.logic

import java.math.BigInteger
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

/**
 * Port of `src/utils/conscience.ts` (Long API).
 *
 * Counted rows mirror forecast/insightFacts: expense only, category != Transfer
 * AND paymentMethod != TRANSFER, not deleted, amountPaise a positive safe
 * integer, timestampMs <= nowMs.
 *
 * JS parity notes (traps):
 *  - JS `number` arithmetic that can leave the safe-integer range is kept as
 *    double math where the oracle relies on it: burst window limits and the
 *    lookback edge compare `toDouble()` values exactly like JS; paise sums and
 *    week sums use [addPaise] and return null past [JsCompat.MAX_SAFE_LONG]
 *    (never a wrap).
 *  - `new Date(ms)` is Invalid outside +/-8.64e15 ms: local hour / local date
 *    helpers return null there (JS getHours() is NaN, getDay() NaN), exactly
 *    like [PeriodReviews] and [InsightFacts].
 *  - `new Date(y, m, d)` local-midnight construction is reproduced by
 *    [jsLocalDateMs] including month/day normalization, the year 0..99 ->
 *    1900+year quirk, and DST gap/overlap handling via `atStartOfDay`.
 *  - Weeks are LOCAL calendar weeks (Monday start, [ZoneId.systemDefault]).
 *  - `Array.prototype.sort` is stable (ES2019); Kotlin `sortedBy` is stable.
 *  - Cross-multiplied weekly guards use BigInteger (MAX_SAFE boundaries exact);
 *    `pctOver` reuses [Stats.roundHalfUpDiv] (exact integer half-up, matching
 *    InsightFacts). The oracle evaluates `excessPaise * 100` in double, so once
 *    that product passes 2^53 (excessPaise > ~9.0e13) its rounding can shift the
 *    result by 1; below that boundary exact and oracle agree.
 *  - `merchant.toLowerCase()` -> `lowercase(Locale.ROOT)`.
 *
 * Unrepresentable JS inputs (fractional/NaN/Infinity numbers, null array
 * entries) are listed in ConscienceTest's ledger.
 */
data class ConscienceTxLike(
    val amountPaise: Long,
    val isIncome: Boolean,
    val category: String,
    val paymentMethod: String? = null,
    val merchant: String? = null,
    val isDeleted: Boolean = false,
    val timestampMs: Long,
)

data class SpendingBurst(
    val count: Int,
    val windowStartMs: Long,
    val windowEndMs: Long,
    val totalPaise: Long,
)

data class LateNightSpend(
    val count: Int,
    val totalPaise: Long,
    val latestMs: Long,
)

data class WeeklySpike(
    val currentWeekPaise: Long,
    val usualWeekPaise: Long,
    val excessPaise: Long,
    val pctOver: Long,
)

data class SpendingBurstOptions(val minCount: Long, val windowMs: Long)

data class LateNightOptions(
    val startHour: Int? = null,
    val endHour: Int? = null,
    val lookbackMs: Long? = null,
)

object Conscience {
    val LATE_NIGHT_EXEMPT_WORDS: List<String> = listOf("renewal", "subscription", "recharge")

    private const val DAY_MS = 86_400_000L
    private const val MAX_JS_DATE_MS = 8_640_000_000_000_000L

    private val TWO = BigInteger.valueOf(2L)
    private val THREE = BigInteger.valueOf(3L)
    private val TWENTY = BigInteger.valueOf(20L)
    private val MAX_SAFE_BIG = BigInteger.valueOf(JsCompat.MAX_SAFE_LONG)

    private val zone: ZoneId get() = ZoneId.systemDefault()

    private fun isCounted(tx: ConscienceTxLike, nowMs: Long): Boolean =
        !tx.isIncome &&
            !tx.isDeleted &&
            tx.category != "Transfer" &&
            tx.paymentMethod != "TRANSFER" &&
            tx.timestampMs <= nowMs &&
            tx.amountPaise in 1L..JsCompat.MAX_SAFE_LONG

    /** Adds into a running total; null when the sum leaves the safe-integer range. */
    private fun addPaise(total: Long, amount: Long): Long? {
        val sum = total + amount
        return if (sum in 0L..JsCompat.MAX_SAFE_LONG) sum else null
    }

    /**
     * Densest burst of counted spend: the window anchored at some counted
     * transaction t that maximizes the counted rows in [t, t + windowMs]
     * (BOTH ends inclusive). Ties keep the earliest anchored window.
     */
    fun detectSpendingBurst(
        txs: List<ConscienceTxLike>,
        nowMs: Long,
        options: SpendingBurstOptions,
    ): SpendingBurst? {
        val minCount = options.minCount
        val windowMs = options.windowMs
        if (minCount < 2L) return null
        if (windowMs <= 0L) return null

        val rows = txs.filter { isCounted(it, nowMs) }.sortedBy { it.timestampMs }
        if (rows.size.toLong() < minCount) return null

        var bestLeft = -1
        var bestRight = -1 // exclusive
        var bestCount = 0
        var right = 0
        for (left in rows.indices) {
            if (right < left) right = left
            val anchor = rows[left].timestampMs
            val limit = anchor.toDouble() + windowMs.toDouble()
            while (right < rows.size && rows[right].timestampMs.toDouble() <= limit) {
                right += 1
            }
            val count = right - left
            if (count > bestCount) {
                bestCount = count
                bestLeft = left
                bestRight = right
            }
        }
        if (bestLeft < 0 || bestCount.toLong() < minCount) return null

        var totalPaise = 0L
        for (i in bestLeft until bestRight) {
            val next = addPaise(totalPaise, rows[i].amountPaise) ?: return null
            totalPaise = next
        }
        val windowStartMs = rows[bestLeft].timestampMs
        // JS windowEndMs = windowStartMs + windowMs as a double. The Long API
        // is exact for the app's JS-date domain (+/-8.64e15); a double sum past
        // Long.MAX saturates in toLong (documented, unreachable in practice).
        val windowEndMs = (windowStartMs.toDouble() + windowMs.toDouble()).toLong()
        return SpendingBurst(
            count = bestCount,
            windowStartMs = windowStartMs,
            windowEndMs = windowEndMs,
            totalPaise = totalPaise,
        )
    }

    private fun isNightHour(hour: Int, startHour: Int, endHour: Int): Boolean {
        if (startHour < endHour) return hour >= startHour && hour < endHour
        if (startHour > endHour) return hour >= startHour || hour < endHour
        return false // equal bounds: empty range, never fires
    }

    private fun isRenewalExempt(tx: ConscienceTxLike): Boolean {
        val merchant = tx.merchant ?: return false
        val lower = merchant.lowercase(Locale.ROOT)
        return LATE_NIGHT_EXEMPT_WORDS.any { lower.contains(it) }
    }

    /** Local wall-clock time, or null where JS `new Date(ms)` is Invalid. */
    private fun localDateTime(ms: Long): LocalDateTime? {
        if (ms < -MAX_JS_DATE_MS || ms > MAX_JS_DATE_MS) return null
        return try {
            LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), zone)
        } catch (_: RuntimeException) {
            null
        }
    }

    /**
     * Counted spend in the local night range over the last lookbackMs,
     * excluding renewal-exception rows. Defaults: 23:00-05:00, 24h lookback
     * in (nowMs - lookbackMs, nowMs].
     */
    fun detectLateNightSpend(
        txs: List<ConscienceTxLike>,
        nowMs: Long,
        options: LateNightOptions? = null,
    ): LateNightSpend? {
        val startHour = options?.startHour ?: 23
        val endHour = options?.endHour ?: 5
        val lookbackMs = options?.lookbackMs ?: DAY_MS
        if (startHour !in 0..23) return null
        if (endHour !in 0..23) return null
        if (lookbackMs <= 0L) return null

        val windowStart = nowMs.toDouble() - lookbackMs.toDouble()
        var count = 0
        var totalPaise = 0L
        var latestMs: Long? = null
        for (tx in txs) {
            if (!isCounted(tx, nowMs)) continue
            if (tx.timestampMs.toDouble() <= windowStart) continue
            if (isRenewalExempt(tx)) continue
            val hour = localDateTime(tx.timestampMs)?.hour ?: continue
            if (!isNightHour(hour, startHour, endHour)) continue
            val next = addPaise(totalPaise, tx.amountPaise) ?: return null
            totalPaise = next
            count += 1
            val previous = latestMs
            if (previous == null || tx.timestampMs > previous) latestMs = tx.timestampMs
        }
        if (count == 0) return null
        return LateNightSpend(count = count, totalPaise = totalPaise, latestMs = latestMs!!)
    }

    /** JS `new Date(year, monthIndex, day)` local-midnight ms; null for Invalid Date. */
    private fun jsLocalDateMs(year: Int, monthIndex: Int, day: Int): Long? {
        val y = if (year in 0..99) year + 1900 else year // JS Date constructor quirk
        return try {
            // Month/day overflow normalizes exactly like the JS constructor.
            val date = LocalDate.of(y, 1, 1).plusMonths(monthIndex.toLong()).plusDays((day - 1).toLong())
            val ms = date.atStartOfDay(zone).toInstant().toEpochMilli()
            if (ms < -MAX_JS_DATE_MS || ms > MAX_JS_DATE_MS) null else ms
        } catch (_: RuntimeException) {
            null
        }
    }

    /** Local Monday 00:00 of the week containing ms; null where JS is Invalid Date. */
    private fun mondayStartMs(ms: Long): Long? {
        val d = localDateTime(ms) ?: return null
        val backToMonday = d.dayOfWeek.value - 1 // Mon=0 .. Sun=6 == JS (getDay()+6)%7
        return jsLocalDateMs(d.year, d.monthValue - 1, d.dayOfMonth - backToMonday)
    }

    /** Start ms of the week weeksBack before the week starting at weekStartMs. */
    private fun weekStartBackMs(weekStartMs: Long, weeksBack: Int): Long? {
        val d = localDateTime(weekStartMs) ?: return null
        return jsLocalDateMs(d.year, d.monthValue - 1, d.dayOfMonth - 7 * weeksBack)
    }

    /**
     * Current-week spend vs usual week spend, LOCAL Monday-start weeks.
     * usual = floor-mean of the up-to-4 prior complete weeks with counted
     * spend (needs >= 2). Fires at current >= 1.5x usual with material excess
     * (20*excess >= usual); suppressed when the previous complete week is
     * already at 1.5x usual (level shift).
     */
    fun detectWeeklySpike(txs: List<ConscienceTxLike>, nowMs: Long): WeeklySpike? {
        val currentStart = mondayStartMs(nowMs)
        val bounds = ArrayList<Long?>(5)
        for (back in 0..4) {
            bounds.add(if (currentStart == null) null else weekStartBackMs(currentStart, back))
        }
        // bounds[0] = current week start, bounds[1..4] = prior week starts.
        // Week k (1..4) spans [bounds[k], bounds[k-1]).
        val weekSpend = LongArray(5) // index 0 = current, 1..4 = prior complete
        val weekRows = IntArray(5)
        for (tx in txs) {
            if (!isCounted(tx, nowMs)) continue
            var bucket = -1
            val b0 = bounds[0]
            if (b0 != null && tx.timestampMs >= b0) {
                bucket = 0
            } else {
                for (k in 1..4) {
                    val bk = bounds[k]
                    val before = bounds[k - 1]
                    if (bk != null && before != null && tx.timestampMs >= bk && tx.timestampMs < before) {
                        bucket = k
                        break
                    }
                }
            }
            if (bucket < 0) continue
            val next = addPaise(weekSpend[bucket], tx.amountPaise) ?: return null
            weekSpend[bucket] = next
            weekRows[bucket] += 1
        }

        val baselines = ArrayList<Long>()
        for (k in 1..4) {
            if (weekRows[k] > 0) baselines.add(weekSpend[k])
        }
        if (baselines.size < 2) return null

        var sum = BigInteger.ZERO
        for (spend in baselines) sum = sum.add(BigInteger.valueOf(spend))
        val usualBig = sum.divide(BigInteger.valueOf(baselines.size.toLong()))
        if (usualBig > MAX_SAFE_BIG || usualBig.signum() <= 0) return null
        val usualWeekPaise = usualBig.toLong()

        val currentWeekPaise = weekSpend[0]
        val usual = usualBig
        val current = BigInteger.valueOf(currentWeekPaise)
        if (TWO.multiply(current) < THREE.multiply(usual)) return null // current < 1.5x usual
        val excessWeek = current.subtract(usual)
        if (excessWeek.signum() <= 0) return null
        if (TWENTY.multiply(excessWeek) < usual) return null // excess < 5% of usual

        // Level-shift suppression: previous complete week already at the bar.
        val prevWeekPaise = weekSpend[1]
        if (TWO.multiply(BigInteger.valueOf(prevWeekPaise)) >= THREE.multiply(usual)) return null

        val excessPaise = currentWeekPaise - usualWeekPaise
        return WeeklySpike(
            currentWeekPaise = currentWeekPaise,
            usualWeekPaise = usualWeekPaise,
            excessPaise = excessPaise,
            // excessPaise <= MAX_SAFE, so *100 fits Long; exact integer half-up.
            pctOver = Stats.roundHalfUpDiv(excessPaise * 100L, usualWeekPaise),
        )
    }
}
