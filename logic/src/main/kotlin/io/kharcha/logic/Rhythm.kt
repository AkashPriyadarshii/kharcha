package io.kharcha.logic

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class RhythmTx(
    val timestampMs: Long,
    val amountPaise: Long,
    val isIncome: Boolean,
)

data class RhythmCell(
    val dateKey: String,
    val totalPaise: Long,
    val intensity: Double,
)

enum class RhythmTrend { UP, DOWN, STABLE }

data class SpendingRhythm(
    val cells: List<RhythmCell>,
    val last7Paise: Long,
    val prior7Paise: Long,
    val deltaPct: Long,
    val trend: RhythmTrend,
)

/**
 * Port of src/utils/rhythm.ts (mechanical parity first).
 *
 * Parity notes vs the JS oracle:
 *  - Date keys are LOCAL calendar days ([ZoneId.systemDefault]), exactly
 *    `new Date(ms).getFullYear()/getMonth()/getDate()` with 2-digit month/day.
 *  - JS Date range: outside +/-8.64e15 ms `new Date(ms)` is Invalid Date, so
 *    `toDateKey` yields "NaN-NaN-NaN" (String(NaN).padStart(2, '0') is "NaN").
 *    Such keys can still accumulate transaction totals; they only reach a cell
 *    when the cell date itself is invalid.
 *  - Cell dates come from `new Date(year, month, day - i)`: month/day may
 *    overflow and normalize, and the JS year 0..99 -> 1900+year constructor
 *    quirk is reproduced. When `nowMs` is outside the JS Date range every
 *    field is NaN, so every cell key is "NaN-NaN-NaN".
 *  - `Number.isFinite(timestampMs/days)` cannot trigger: all are Long
 *    (NaN/Infinity unrepresentable). `Math.floor(days)` is the identity for
 *    Long, so fractional days are the only lost input class.
 *  - `nowMs` is nullable: null stands for JS `!Number.isFinite(nowMs)` (NaN,
 *    Infinity, undefined) and falls back to the current clock, exactly like
 *    `Number.isFinite(nowMs) ? nowMs : Date.now()`.
 *  - `Math.round` is [java.lang.Math.round] (floor(x + 0.5), same as JS except
 *    negative zero); Kotlin `round()` (ties-to-even) is not used.
 *  - deltaPct does double subtraction/division like JS, so Long subtraction
 *    overflow is impossible; prior7Paise == 0 yields 100 (recent spend) or 0.
 *  - Paise sums use Long (exact past 2^53 where JS doubles round; documented
 *    divergence, unreachable for real paise data). A sum past the Long range
 *    saturates at [Long.MAX_VALUE]/[Long.MIN_VALUE] via [saturatingAdd]
 *    instead of wrapping to the opposite sign (JS doubles never wrap).
 *  - slices: last7 = slice(-7), prior7 = slice(-14, -7) = dropLast(7).takeLast(7).
 */
object Rhythm {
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

    /** JS `toDateKey(ms)`; Invalid Date stringifies to "NaN-NaN-NaN". */
    private fun toDateKey(ms: Long): String {
        val d = localDateOrNull(ms) ?: return "NaN-NaN-NaN"
        val m = d.monthValue.toString().padStart(2, '0')
        val day = d.dayOfMonth.toString().padStart(2, '0')
        return "${d.year}-$m-$day"
    }

    /**
     * Key for JS `new Date(year, monthIndex, day)` (day is 1-based and may
     * overflow any range), including the 0..99 year quirk and Invalid Date.
     */
    private fun jsLocalDateKey(year: Int, monthIndex: Int, day: Long): String {
        val y = if (year in 0..99) year + 1900 else year
        val date = try {
            LocalDate.of(y, 1, 1).plusMonths(monthIndex.toLong()).plusDays(day - 1)
        } catch (_: RuntimeException) {
            return "NaN-NaN-NaN"
        }
        val ms = try {
            date.atStartOfDay(zone).toInstant().toEpochMilli()
        } catch (_: RuntimeException) {
            return "NaN-NaN-NaN"
        }
        return toDateKey(ms)
    }

    fun computeSpendingRhythm(
        transactions: List<RhythmTx>,
        days: Long = 30L,
        nowMs: Long? = null,
    ): SpendingRhythm {
        val totalsByDay = HashMap<String, Long>()
        for (tx in transactions) {
            if (tx.isIncome || tx.amountPaise <= 0L) continue
            val key = toDateKey(tx.timestampMs)
            totalsByDay[key] = saturatingAdd(totalsByDay[key] ?: 0L, tx.amountPaise)
        }

        val safeDays = if (days > 0L) days else 0L
        // JS: Number.isFinite(nowMs) ? nowMs : Date.now(); null models the
        // non-finite/absent case (Long itself cannot hold NaN/Infinity).
        val nowDate = localDateOrNull(nowMs ?: System.currentTimeMillis())

        val rawKeys = ArrayList<String>()
        val rawTotals = ArrayList<Long>()
        var maxPaise = 0L
        if (safeDays > 0L) {
            for (i in safeDays - 1 downTo 0L) {
                val key = if (nowDate == null) {
                    "NaN-NaN-NaN"
                } else {
                    jsLocalDateKey(nowDate.year, nowDate.monthValue - 1, nowDate.dayOfMonth.toLong() - i)
                }
                val totalPaise = totalsByDay[key] ?: 0L
                if (totalPaise > maxPaise) maxPaise = totalPaise
                rawKeys.add(key)
                rawTotals.add(totalPaise)
            }
        }

        val cells = rawKeys.indices.map { i ->
            RhythmCell(
                dateKey = rawKeys[i],
                totalPaise = rawTotals[i],
                intensity = if (maxPaise > 0L) rawTotals[i].toDouble() / maxPaise.toDouble() else 0.0,
            )
        }

        val last7Paise = cells.takeLast(7).fold(0L) { acc, c -> saturatingAdd(acc, c.totalPaise) }
        val prior7Paise = cells.dropLast(7).takeLast(7).fold(0L) { acc, c -> saturatingAdd(acc, c.totalPaise) }

        val deltaPct = if (prior7Paise == 0L) {
            if (last7Paise > 0L) 100L else 0L
        } else {
            java.lang.Math.round(
                ((last7Paise.toDouble() - prior7Paise.toDouble()) / prior7Paise.toDouble()) * 100.0,
            )
        }

        val trend = if (kotlin.math.abs(deltaPct) < 10L) {
            RhythmTrend.STABLE
        } else if (deltaPct > 0L) {
            RhythmTrend.UP
        } else {
            RhythmTrend.DOWN
        }

        return SpendingRhythm(cells, last7Paise, prior7Paise, deltaPct, trend)
    }

    /** Maps a normalized [0, 1] intensity to a discrete 0..4 heatmap level. */
    fun intensityToLevel(intensity: Double): Int {
        if (!intensity.isFinite() || intensity <= 0.0) return 0
        val scaled = kotlin.math.ceil(intensity * 4.0)
        return when {
            scaled <= 1.0 -> 1
            scaled == 2.0 -> 2
            scaled == 3.0 -> 3
            else -> 4
        }
    }
}

/**
 * Adds two paise values, clamping to [Long.MAX_VALUE]/[Long.MIN_VALUE] on
 * overflow instead of wrapping. JS sums are doubles that never wrap; a Long
 * sum past 2^63 would flip sign, so saturation is the closest mapping.
 */
private fun saturatingAdd(a: Long, b: Long): Long {
    val sum = a + b
    // Overflow iff both operands share a sign opposite to the result's.
    return if (((a xor sum) and (b xor sum)) < 0L) {
        if (a < 0L) Long.MIN_VALUE else Long.MAX_VALUE
    } else {
        sum
    }
}
