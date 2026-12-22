package io.kharcha.logic

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.floor

data class PeriodReviewTx(
    val amountPaise: Long,
    val isIncome: Boolean,
    val category: String,
    val timestampMs: Long,
    val isDeleted: Boolean? = null,
    val paymentMethod: String? = null,
)

enum class PeriodKind { WEEK, MONTH, YEAR }

data class PeriodReviewEntry(val category: String, val spentPaise: Long, val deltaPaise: Long)
data class PeriodReviewResult(
    val startMs: Long,
    val endMs: Long,
    val prevStartMs: Long,
    val prevEndMs: Long,
    val spentPaise: Long,
    val incomePaise: Long,
    val count: Int,
    val entries: List<PeriodReviewEntry>,
    val spentDeltaPct: Long?,
)

object PeriodReviews {
    private val zone: ZoneId get() = ZoneId.systemDefault()

    // Sums here can exceed Long on crafted rows; saturate like LedgerDays.
    private fun satAdd(a: Long, b: Long): Long {
        val r = a + b
        return if (((a xor r) and (b xor r)) < 0) { if (a > 0) Long.MAX_VALUE else Long.MIN_VALUE } else r
    }

    private fun satSub(a: Long, b: Long): Long {
        val r = a - b
        return if (((a xor b) and (a xor r)) < 0) { if (a > 0) Long.MAX_VALUE else Long.MIN_VALUE } else r
    }

    private fun localDateTime(ms: Long): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), zone)
    private fun startOfDayMs(date: LocalDate): Long = date.atStartOfDay(zone).toInstant().toEpochMilli()

    private fun windowFor(period: PeriodKind, anchorMs: Long): Pair<Long, Long> {
        val d = localDateTime(anchorMs)
        return when (period) {
            PeriodKind.YEAR -> {
                val start = LocalDate.of(d.year, 1, 1)
                startOfDayMs(start) to startOfDayMs(start.plusYears(1))
            }
            PeriodKind.MONTH -> {
                val start = LocalDate.of(d.year, d.monthValue, 1)
                startOfDayMs(start) to startOfDayMs(start.plusMonths(1))
            }
            else -> {
                // Monday 00:00 local containing anchor (DayOfWeek: Mon=1..Sun=7)
                val date = d.toLocalDate()
                val mondayOffset = date.dayOfWeek.value - 1
                val start = date.minusDays(mondayOffset.toLong())
                startOfDayMs(start) to startOfDayMs(start.plusDays(7))
            }
        }
    }

    private fun previousWindow(period: PeriodKind, startMs: Long): Pair<Long, Long> {
        val d = localDateTime(startMs)
        val date = d.toLocalDate()
        val prevStart = when (period) {
            PeriodKind.YEAR -> date.minusYears(1)
            PeriodKind.MONTH -> date.minusMonths(1)
            PeriodKind.WEEK -> date.minusDays(7)
        }
        return startOfDayMs(prevStart) to startMs
    }

    fun computePeriodReview(
        txs: List<PeriodReviewTx>,
        period: PeriodKind,
        anchorMs: Long,
    ): PeriodReviewResult {
        // Extreme anchor (JS Invalid Date range ±8.64e15 ms — narrower than
        // java.time.Instant): empty window, zero totals (F6).
        if (anchorMs < -8_640_000_000_000_000L || anchorMs > 8_640_000_000_000_000L) {
            return PeriodReviewResult(0L, 0L, 0L, 0L, 0L, 0L, 0, emptyList(), null)
        }
        val (startMs, endMs) = try { windowFor(period, anchorMs) } catch (e: RuntimeException) {
            return PeriodReviewResult(0L, 0L, 0L, 0L, 0L, 0L, 0, emptyList(), null)
        }
        val (prevStartMs, prevEndMs) = try { previousWindow(period, startMs) } catch (e: RuntimeException) {
            return PeriodReviewResult(0L, 0L, 0L, 0L, 0L, 0L, 0, emptyList(), null)
        }

        var spentPaise = 0L
        var prevSpentPaise = 0L
        var incomePaise = 0L
        var count = 0
        val currentByCategory = LinkedHashMap<String, Long>()
        val previousByCategory = LinkedHashMap<String, Long>()

        for (t in txs) {
            if (t.isDeleted == true || t.category == "Transfer" || t.paymentMethod == "TRANSFER") continue
            if (t.amountPaise <= 0L) continue
            val inCurrent = t.timestampMs >= startMs && t.timestampMs < endMs
            val inPrevious = t.timestampMs >= prevStartMs && t.timestampMs < prevEndMs
            if (!inCurrent && !inPrevious) continue
            if (t.isIncome) {
                if (inCurrent) {
                    incomePaise = satAdd(incomePaise, t.amountPaise)
                    count += 1
                }
                continue
            }
            if (inCurrent) {
                spentPaise = satAdd(spentPaise, t.amountPaise)
                count += 1
                currentByCategory[t.category] = satAdd(currentByCategory[t.category] ?: 0L, t.amountPaise)
            } else {
                prevSpentPaise = satAdd(prevSpentPaise, t.amountPaise)
                previousByCategory[t.category] = satAdd(previousByCategory[t.category] ?: 0L, t.amountPaise)
            }
        }

        val categories = LinkedHashSet<String>().apply {
            addAll(currentByCategory.keys)
            addAll(previousByCategory.keys)
        }
        val entries = categories.map { category ->
            val spent = currentByCategory[category] ?: 0L
            val previous = previousByCategory[category] ?: 0L
            PeriodReviewEntry(category, spent, satSub(spent, previous))
        }.sortedWith { a, b ->
            val byAbs = kotlin.math.abs(b.deltaPaise).compareTo(kotlin.math.abs(a.deltaPaise))
            if (byAbs != 0) byAbs else JsCompat.localeCompare(a.category, b.category)
        }

        // JS Math.round(x): floor(x + 0.5) — ties go toward +infinity.
        val spentDeltaPct: Long? = if (prevSpentPaise > 0L) {
            val pct = satSub(spentPaise, prevSpentPaise).toDouble() / prevSpentPaise.toDouble() * 100.0
            floor(pct + 0.5).toLong()
        } else null

        return PeriodReviewResult(
            startMs, endMs, prevStartMs, prevEndMs,
            spentPaise, incomePaise, count, entries, spentDeltaPct,
        )
    }
}
