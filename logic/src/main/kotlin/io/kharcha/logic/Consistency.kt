package io.kharcha.logic

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.floor

data class ConsistencyTx(val timestampMs: Long)

data class ConsistencyResult(
    val activeDays: Long,
    val windowDays: Long,
    val scorePct: Long,
    val label: String,
)

/**
 * Port of src/utils/consistency.ts (mechanical parity first).
 *
 * Parity notes vs the JS oracle:
 *  - Date keys are LOCAL calendar days ([ZoneId.systemDefault]), exactly
 *    `new Date(ms).getFullYear()/getMonth()/getDate()` with 2-digit month/day.
 *    Invalid Date stringifies to "NaN-NaN-NaN" (String(NaN).padStart(2, '0')).
 *  - JS Date range: outside +/-8.64e15 ms `new Date(ms)` is Invalid Date. Such
 *    a transaction key can still match a window key when `nowMs` is also
 *    invalid (both are "NaN-NaN-NaN").
 *  - Window days come from `new Date(year, monthIndex, day - i)`: month/day may
 *    overflow and normalize, the JS year 0..99 -> 1900+year constructor quirk is
 *    reproduced, and local midnight resolves through the zone's DST rules.
 *    Once a window date is outside the JS Date range every later i is Invalid
 *    too, so the set stops growing and the loop breaks (a multi-billion
 *    `windowDays` would otherwise spin like the JS loop).
 *  - `windowDays` stays Double so NaN/Infinity/fractional inputs are
 *    representable (JS floors it). `nowMs` is Long, so
 *    `!Number.isFinite(nowMs)` cannot trigger. Window counts beyond
 *    Long.MAX_VALUE saturate; JS would loop practically forever there
 *    (documented divergence).
 *  - `Math.round` is [java.lang.Math.round] (floor(x + 0.5), same as JS for
 *    x >= 0); Kotlin `round()` (ties-to-even) is not used.
 *  - `tx.timestampMs` is Long: JS `!Number.isFinite(timestampMs)` cannot
 *    trigger. Transactions are bucketed by local day, duplicates count once.
 *  - Division by zero is guarded twice (`safeWindowDays <= 0` returns early),
 *    and activeDays never exceeds the window key set, so scorePct is 0..100.
 */
object Consistency {
    private const val MAX_JS_DATE_MS = 8_640_000_000_000_000L

    private val zone: ZoneId get() = ZoneId.systemDefault()

    /** Local date for JS `new Date(ms)`, or null where JS is Invalid Date. */
    private fun localDateOrNull(ms: Long): LocalDate? {
        if (ms < -MAX_JS_DATE_MS || ms > MAX_JS_DATE_MS) return null
        return try {
            Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        } catch (_: RuntimeException) {
            null
        }
    }

    /** JS `toLocalDateKey(d)`; Invalid Date is "NaN-NaN-NaN". */
    private fun dateKey(date: LocalDate?): String {
        if (date == null) return "NaN-NaN-NaN"
        val month = date.monthValue.toString().padStart(2, '0')
        val day = date.dayOfMonth.toString().padStart(2, '0')
        return "${date.year}-$month-$day"
    }

    /**
     * Key for JS `new Date(year, monthIndex, day - offset)`, including the
     * 0..99 year constructor quirk and Invalid Date.
     */
    private fun windowDayKey(nowDate: LocalDate, offset: Long): String {
        val year = if (nowDate.year in 0..99) nowDate.year + 1900 else nowDate.year
        val date = try {
            LocalDate.of(year, 1, 1)
                .plusMonths((nowDate.monthValue - 1).toLong())
                .plusDays(nowDate.dayOfMonth.toLong() - 1L - offset)
        } catch (_: RuntimeException) {
            return "NaN-NaN-NaN"
        }
        val ms = try {
            date.atStartOfDay(zone).toInstant().toEpochMilli()
        } catch (_: RuntimeException) {
            return "NaN-NaN-NaN"
        }
        if (ms < -MAX_JS_DATE_MS || ms > MAX_JS_DATE_MS) return "NaN-NaN-NaN"
        return dateKey(date)
    }

    private fun encouragingLabel(scorePct: Long): String = when {
        scorePct >= 75L -> "Steady rhythm"
        scorePct >= 40L -> "Building momentum"
        scorePct > 0L -> "Warming up"
        else -> "Fresh slate"
    }

    fun computeConsistencyScore(
        transactions: List<ConsistencyTx>,
        windowDays: Double = 14.0,
        nowMs: Long = System.currentTimeMillis(),
    ): ConsistencyResult {
        if (!windowDays.isFinite() || windowDays <= 0.0) {
            // nowMs is a Long, so JS `!Number.isFinite(nowMs)` cannot trigger:
            // this branch always has an invalid window and returns 0.
            return ConsistencyResult(0L, 0L, 0L, "Fresh slate")
        }
        val safeWindowDays = floor(windowDays)
        if (safeWindowDays <= 0.0) {
            return ConsistencyResult(0L, 0L, 0L, "Fresh slate")
        }
        val windowCount = safeWindowDays.toLong()

        val nowDate = localDateOrNull(nowMs)
        val windowKeys = HashSet<String>()
        if (nowDate == null) {
            // Every new Date(NaN, NaN, NaN) is Invalid: the set holds one key.
            windowKeys.add("NaN-NaN-NaN")
        } else {
            var i = 0L
            while (i < windowCount) {
                val key = windowDayKey(nowDate, i)
                windowKeys.add(key)
                if (key == "NaN-NaN-NaN") break
                i++
            }
        }

        val activeDayKeys = HashSet<String>()
        for (tx in transactions) {
            // timestampMs is Long: JS !Number.isFinite(tx.timestampMs) cannot trigger.
            val key = dateKey(localDateOrNull(tx.timestampMs))
            if (key in windowKeys) activeDayKeys.add(key)
        }

        val activeDays = activeDayKeys.size.toLong()
        val scorePct = java.lang.Math.round((activeDays.toDouble() / windowCount.toDouble()) * 100.0)
        return ConsistencyResult(activeDays, windowCount, scorePct, encouragingLabel(scorePct))
    }
}
