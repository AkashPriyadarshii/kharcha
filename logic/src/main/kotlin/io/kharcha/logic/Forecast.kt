package io.kharcha.logic

import java.math.BigInteger
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Port of kharcha `ForecastTxLike` (`src/utils/forecast.ts`). */
data class ForecastTxLike(
    val amountPaise: Long,
    val isIncome: Boolean,
    val category: String,
    val timestampMs: Long,
    val isDeleted: Boolean = false,
    val paymentMethod: String? = null,
)

/** Port of kharcha `MonthForecast`. */
data class MonthForecast(
    val spentPaise: Long,
    val projectedPaise: Long?,
    val usualPaise: Long?,
    val overUsualPaise: Long?,
    val dailyToStayAtUsualPaise: Long?,
    val elapsedDays: Int,
    val daysInMonth: Int,
    val daysLeftInclToday: Int,
)

/**
 * Month-end spend forecast vs the user's own usual month.
 *
 * Parity notes vs the JS oracle:
 *  - Calendar months are LOCAL ([ZoneId.systemDefault]), never fixed-ms windows.
 *    `new Date(y, m, d)` is reproduced by [jsLocalDateMs]: month/day
 *    normalization, the JS year 0..99 -> 1900+year quirk, and DST gap/overlap
 *    resolution via `atStartOfDay` (overlaps and gaps resolve identically to
 *    `new Date`; verified against the oracle, e.g. America/Sao_Paulo
 *    2019-02-17 00:00 overlap -> both give the -03:00 occurrence).
 *  - `new Date(ms)` is Invalid outside +/-8.64e15 ms: JS yields NaN calendar
 *    fields and a null projection. The typed [MonthForecast] represents the
 *    NaN Int fields as 0 (unrepresentable; listed in ForecastTest).
 *  - Paise sums, `spent * daysInMonth`, half-up division and the `Math.floor`
 *    daily division use exact BigInteger math. The oracle is IEEE-754 double
 *    math, so it can diverge once intermediates (`spent * daysInMonth`,
 *    `2n + d`) exceed 2^53 (documented divergence, unreachable for real paise
 *    data). Outputs convert with [toLongSaturated]: a result outside the Long
 *    range (e.g. summing many large-but-positive rows) clamps instead of
 *    wrapping to a negative paise value. JS keeps the full double there; the
 *    typed API cannot represent it.
 *  - Rounding: `roundHalfUpDiv` = floor((2n + d) / 2d) (NOT banker's rounding);
 *    `dailyToStayAtUsual` uses floor, not round.
 *  - No string normalization: category/paymentMethod are compared raw.
 */
object Forecast {
    private const val MAX_JS_DATE_MS = 8_640_000_000_000_000L

    private val TWO = BigInteger.valueOf(2L)
    private val THREE = BigInteger.valueOf(3L)
    private val LONG_MAX = BigInteger.valueOf(Long.MAX_VALUE)
    private val LONG_MIN = BigInteger.valueOf(Long.MIN_VALUE)

    /** Long projection that clamps instead of keeping only the low 64 bits. */
    private fun BigInteger.toLongSaturated(): Long = when {
        this > LONG_MAX -> Long.MAX_VALUE
        this < LONG_MIN -> Long.MIN_VALUE
        else -> toLong()
    }

    private val zone: ZoneId get() = ZoneId.systemDefault()

    private fun isCounted(tx: ForecastTxLike, nowMs: Long): Boolean =
        !tx.isIncome &&
            !tx.isDeleted &&
            tx.category != "Transfer" &&
            tx.paymentMethod != "TRANSFER" &&
            tx.timestampMs <= nowMs &&
            tx.amountPaise > 0L

    /** Local date for JS `new Date(ms)`, or null where JS is Invalid Date. */
    private fun localDate(ms: Long): LocalDate? {
        if (ms < -MAX_JS_DATE_MS || ms > MAX_JS_DATE_MS) return null
        return try {
            Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        } catch (_: RuntimeException) {
            null
        }
    }

    /** JS `new Date(year, monthIndex, day).getTime()`; null for Invalid Date. */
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

    private fun floorDiv(a: BigInteger, b: BigInteger): BigInteger {
        val (q, r) = a.divideAndRemainder(b)
        return if (r.signum() != 0 && (r.signum() xor b.signum()) < 0) q.subtract(BigInteger.ONE) else q
    }

    /** JS `Math.floor((2n + d) / (2d))` for non-negative integers, exact. */
    private fun roundHalfUpDiv(numerator: BigInteger, denominator: BigInteger): BigInteger {
        if (denominator.signum() == 0) return BigInteger.ZERO
        return floorDiv(numerator.multiply(TWO).add(denominator), denominator.multiply(TWO))
    }

    private fun monthSpendPaise(
        txs: List<ForecastTxLike>,
        year: Int,
        month: Int,
        nowMs: Long,
    ): BigInteger? {
        val start = jsLocalDateMs(year, month, 1) ?: return null
        val end = jsLocalDateMs(year, month + 1, 1) ?: return null
        var sum = BigInteger.ZERO
        var rows = 0
        for (tx in txs) {
            if (!isCounted(tx, nowMs)) continue
            if (tx.timestampMs in start until end) {
                sum = sum.add(BigInteger.valueOf(tx.amountPaise))
                rows += 1
            }
        }
        return if (rows > 0) sum else null
    }

    fun computeMonthForecast(txs: List<ForecastTxLike>, nowMs: Long): MonthForecast {
        val now = localDate(nowMs)
        if (now == null) {
            // JS Invalid Date -> NaN year/month/date. The typed API can only
            // express the non-NaN parts: empty spend, no projections, 0 fields.
            return MonthForecast(0L, null, null, null, null, 0, 0, 0)
        }
        val year = now.year
        val month = now.monthValue - 1 // JS month index
        // new Date(year, month + 1, 0).getDate()
        val daysInMonth = jsLocalDateMs(year, month + 1, 0)?.let { localDate(it)?.dayOfMonth } ?: 0
        val elapsedDays = now.dayOfMonth
        val daysLeftInclToday = daysInMonth - elapsedDays + 1

        val currentMonthSpendPaise = monthSpendPaise(txs, year, month, nowMs)
        val spentPaise = currentMonthSpendPaise ?: BigInteger.ZERO
        // Zero counted rows this month -> null (never a fabricated 0 projection).
        val projectedPaise =
            if (elapsedDays >= 7 && currentMonthSpendPaise != null) {
                roundHalfUpDiv(spentPaise.multiply(BigInteger.valueOf(daysInMonth.toLong())), BigInteger.valueOf(elapsedDays.toLong()))
            } else {
                null
            }

        val prior = ArrayList<BigInteger?>(3)
        for (back in 1..3) {
            val dMs = jsLocalDateMs(year, month - back, 1)
            val d = if (dMs == null) null else localDate(dMs)
            prior.add(if (d == null) null else monthSpendPaise(txs, d.year, d.monthValue - 1, nowMs))
        }
        val usualPaise =
            if (prior.all { it != null }) {
                roundHalfUpDiv(prior.fold(BigInteger.ZERO) { acc, v -> acc.add(v!!) }, THREE)
            } else {
                null
            }

        val overUsualPaise =
            if (projectedPaise != null && usualPaise != null && projectedPaise > usualPaise) {
                projectedPaise.subtract(usualPaise)
            } else {
                null
            }
        val dailyToStayAtUsualPaise =
            if (projectedPaise != null &&
                usualPaise != null &&
                projectedPaise > usualPaise &&
                spentPaise < usualPaise &&
                daysLeftInclToday > 0
            ) {
                floorDiv(usualPaise.subtract(spentPaise), BigInteger.valueOf(daysLeftInclToday.toLong()))
            } else {
                null
            }

        return MonthForecast(
            spentPaise = spentPaise.toLongSaturated(),
            projectedPaise = projectedPaise?.toLongSaturated(),
            usualPaise = usualPaise?.toLongSaturated(),
            overUsualPaise = overUsualPaise?.toLongSaturated(),
            dailyToStayAtUsualPaise = dailyToStayAtUsualPaise?.toLongSaturated(),
            elapsedDays = elapsedDays,
            daysInMonth = daysInMonth,
            daysLeftInclToday = daysLeftInclToday,
        )
    }
}
