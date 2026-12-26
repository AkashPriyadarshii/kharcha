package io.kharcha.logic

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

data class AchievementTxLike(
    val amountPaise: Long,
    val isIncome: Boolean,
    val category: String,
    val paymentMethod: String? = null,
    val isDeleted: Boolean? = null,
    val timestampMs: Long,
)

data class AchievementUnlock(val id: String, val unlockedAtMs: Long)

/**
 * Port of `achievements.ts` (Long API). JS NaN amount/timestamp rows are
 * unrepresentable (excluded); the JS Date-range guard (±8.64e15 ms) is kept.
 * Local calendar semantics via ZoneId.systemDefault(), as in wave-1/2 ports.
 */
object Achievements {
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private const val MAX_DATE_MS = 8_640_000_000_000_000L
    private const val DAY_MS = 86_400_000L

    private fun localDateTimeOrNull(ms: Long): LocalDateTime? {
        if (ms < -MAX_DATE_MS || ms > MAX_DATE_MS) return null
        return try {
            LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), zone)
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun startOfDayMs(date: LocalDate): Long =
        date.atStartOfDay(zone).toInstant().toEpochMilli()

    private fun isCounted(tx: AchievementTxLike, nowMs: Long): Boolean =
        tx.isDeleted != true &&
            tx.category != "Transfer" &&
            tx.paymentMethod != "TRANSFER" &&
            tx.amountPaise > 0L &&
            localDateTimeOrNull(tx.timestampMs) != null &&
            tx.timestampMs <= nowMs

    private data class DistinctDay(val startMs: Long, val dayNumber: Long)

    private fun distinctDays(sortedCounted: List<AchievementTxLike>): List<DistinctDay> {
        val byKey = LinkedHashMap<String, DistinctDay>()
        for (tx in sortedCounted) {
            val d = localDateTimeOrNull(tx.timestampMs) ?: continue
            val date = d.toLocalDate()
            val key = "%04d-%02d-%02d".format(java.util.Locale.ROOT, date.year, date.monthValue, date.dayOfMonth)
            if (!byKey.containsKey(key)) {
                byKey[key] = DistinctDay(
                    startOfDayMs(date),
                    Math.floorDiv(
                        LocalDate.of(date.year, date.monthValue, date.dayOfMonth).toEpochDay() * DAY_MS,
                        DAY_MS,
                    ),
                )
            }
        }
        return byKey.values.toList()
    }

    private data class MonthBucket(var incomePaise: Long = 0L, var spendPaise: Long = 0L)

    fun detectAchievements(txs: List<AchievementTxLike>, nowMs: Long): List<AchievementUnlock> {
        val now = localDateTimeOrNull(nowMs) ?: return emptyList()
        val counted = txs.filter { isCounted(it, nowMs) }
        if (counted.isEmpty()) return emptyList()
        val sorted = counted.sortedBy { it.timestampMs }

        val unlocks = mutableListOf<AchievementUnlock>()
        unlocks.add(AchievementUnlock("first-transaction", sorted[0].timestampMs))

        val days = distinctDays(sorted)

        var run = 0
        var prevDayNumber = 0L
        for (day in days) {
            run = if (run > 0 && day.dayNumber == prevDayNumber + 1L) run + 1 else 1
            prevDayNumber = day.dayNumber
            if (run >= 7) {
                unlocks.add(AchievementUnlock("week-of-logging", day.startMs))
                break
            }
        }

        if (days.size >= 20) {
            unlocks.add(AchievementUnlock("month-of-logging", days[19].startMs))
        }

        if (sorted.size >= 100) {
            unlocks.add(AchievementUnlock("first-hundred-transactions", sorted[99].timestampMs))
        }

        val nowAbsMonth = now.year * 12 + (now.monthValue - 1)
        val buckets = HashMap<Int, MonthBucket>()
        val bucketKeys = HashMap<Int, Pair<Int, Int>>() // absMonth -> (year, month0)
        for (tx in sorted) {
            val d = localDateTimeOrNull(tx.timestampMs) ?: continue
            val year = d.year
            val month0 = d.monthValue - 1
            val absMonth = year * 12 + month0
            if (absMonth >= nowAbsMonth) continue
            val bucket = buckets.getOrPut(absMonth) {
                bucketKeys[absMonth] = year to month0
                MonthBucket()
            }
            if (tx.isIncome) bucket.incomePaise += tx.amountPaise else bucket.spendPaise += tx.amountPaise
        }
        for (absMonth in buckets.keys.sorted()) {
            val bucket = buckets[absMonth] ?: continue
            if (bucket.incomePaise <= 0L || bucket.spendPaise <= 0L) continue
            val (year, month0) = bucketKeys[absMonth] ?: continue
            val daysInMonth = LocalDate.of(year, month0 + 1, 1).lengthOfMonth().toLong()
            val rate = SavingsRates.computeSavingsRate(bucket.incomePaise, bucket.spendPaise, daysInMonth)
            if (rate.ratePct != null && rate.ratePct >= 20L) {
                unlocks.add(
                    AchievementUnlock(
                        "big-saver-month",
                        startOfDayMs(LocalDate.of(year, month0 + 1, 1).plusMonths(1)),
                    ),
                )
                break
            }
        }

        unlocks.sortWith(compareBy<AchievementUnlock> { it.unlockedAtMs }.thenBy { it.id })
        return unlocks
    }
}
