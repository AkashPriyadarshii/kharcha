package io.kharcha.logic

import java.math.BigInteger
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

enum class ChallengeDayKind(val wire: String) {
    CLEAN("clean"), SPENT("spent"), GRACE("grace"), FUTURE("future"), TODAY_OPEN("today-open"),
}

data class ChallengeDay(val dateKey: String, val kind: ChallengeDayKind)

data class ClassifiedChallengeDays(
    val days: List<ChallengeDay>,
    val cleanDays: Long,
    val graceUsed: Long,
    val failed: Boolean,
    val longestCleanStreak: Long,
)

data class ClassifyChallengeDaysInput(
    val startMs: Long,
    val endMs: Long,
    val dailySpendPaise: Map<String, Long>?,
    val dailyLimitPaise: Long,
    val graceDaysAllowed: Long,
    val nowMs: Long,
)

/**
 * Port of `challenges.ts` (Long API; JS Map/record both collapse to Map).
 * Fractional/NaN/Infinity inputs unrepresentable (see test ledger); the
 * safe-integer and JS Date-range guards are kept. The day cursor is
 * reconstructed from the calendar date each step (JS DST fix), never by
 * retaining a time-of-day or adding fixed 24h.
 */
object Challenges {
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private const val MAX_DATE_MS = 8_640_000_000_000_000L

    private fun isValidDateMs(ms: Long): Boolean {
        if (ms < -MAX_DATE_MS || ms > MAX_DATE_MS) return false
        return try {
            LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), zone)
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun isSafe(v: Long): Boolean = v in -JsCompat.MAX_SAFE_LONG..JsCompat.MAX_SAFE_LONG

    private fun localDate(ms: Long): LocalDate =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), zone).toLocalDate()

    private fun dateKeyOf(date: LocalDate): String =
        "%04d-%02d-%02d".format(java.util.Locale.ROOT, date.year, date.monthValue, date.dayOfMonth)

    fun classifyChallengeDays(input: ClassifyChallengeDaysInput?): ClassifiedChallengeDays? {
        if (input == null) return null
        val startMs = input.startMs
        val endMs = input.endMs
        val nowMs = input.nowMs
        if (!isValidDateMs(startMs) || !isValidDateMs(endMs) || !isValidDateMs(nowMs)) return null
        if (endMs < startMs) return null
        if (!isSafe(input.dailyLimitPaise) || input.dailyLimitPaise <= 0L) return null
        if (!isSafe(input.graceDaysAllowed) || input.graceDaysAllowed < 0L) return null
        val spendSource = input.dailySpendPaise ?: return null

        val startDate = localDate(startMs)
        val endDate = localDate(endMs)
        // Total calendar days via epoch days (DST-free), inclusive both ends.
        val totalDays = endDate.toEpochDay() - startDate.toEpochDay() + 1L
        if (input.graceDaysAllowed > totalDays) return null

        val todayDate = localDate(nowMs)

        val days = mutableListOf<ChallengeDay>()
        var cleanDays = 0L
        var graceUsed = 0L
        var failed = false
        var longestCleanStreak = 0L
        var currentCleanStreak = 0L

        var cursor: LocalDate = startDate
        while (!cursor.isAfter(endDate)) {
            val dateKey = dateKeyOf(cursor)
            val kind: ChallengeDayKind
            when {
                cursor.isAfter(todayDate) -> kind = ChallengeDayKind.FUTURE
                cursor == todayDate -> kind = ChallengeDayKind.TODAY_OPEN
                else -> {
                    val spendPaise = spendSource[dateKey]
                    if (spendSource.containsKey(dateKey)) {
                        if (spendPaise == null || !isSafe(spendPaise) || spendPaise < 0L) return null
                    }
                    val spend = spendPaise ?: 0L
                    kind = when {
                        spend <= input.dailyLimitPaise -> ChallengeDayKind.CLEAN
                        graceUsed < input.graceDaysAllowed -> {
                            graceUsed += 1L
                            ChallengeDayKind.GRACE
                        }
                        else -> {
                            failed = true
                            ChallengeDayKind.SPENT
                        }
                    }
                }
            }
            days.add(ChallengeDay(dateKey, kind))
            if (kind == ChallengeDayKind.CLEAN) {
                cleanDays += 1L
                currentCleanStreak += 1L
                if (currentCleanStreak > longestCleanStreak) longestCleanStreak = currentCleanStreak
            } else {
                currentCleanStreak = 0L
            }
            cursor = cursor.plusDays(1L)
        }

        return ClassifiedChallengeDays(days, cleanDays, graceUsed, failed, longestCleanStreak)
    }

    fun challengeProgressPct(classified: ClassifiedChallengeDays?, totalDays: Long): Long? {
        if (classified == null) return null
        val cleanDays = classified.cleanDays
        if (cleanDays < 0L) return null
        if (!isSafe(totalDays) || totalDays <= 0L) return null
        if (cleanDays > totalDays) return null
        return BigInteger.valueOf(cleanDays).multiply(BigInteger.valueOf(100L))
            .divide(BigInteger.valueOf(totalDays)).toLong()
    }
}
