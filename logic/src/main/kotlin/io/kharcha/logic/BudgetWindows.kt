package io.kharcha.logic

import java.math.BigInteger
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

data class BudgetWindow(val startMs: Long, val endMsExclusive: Long)
data class BudgetUsage(val pctFloored: Long, val isOver: Boolean, val warn: Boolean)

/**
 * Port of `budgetWindows.ts` (Long API): local-time cycle window and
 * floored-%/over/warn reading, BigInteger-exact at MAX_SAFE boundaries.
 * JS fractional/NaN/Infinity inputs are unrepresentable; the safe-integer
 * range check is kept for Longs above MAX_SAFE_INTEGER.
 */
object BudgetWindows {
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private const val MAX_DATE_MS = 8_640_000_000_000_000L

    private fun isSafe(v: Long): Boolean = v in -JsCompat.MAX_SAFE_LONG..JsCompat.MAX_SAFE_LONG

    private fun localDateTimeOrNull(ms: Long): LocalDateTime? {
        if (ms < -MAX_DATE_MS || ms > MAX_DATE_MS) return null
        return try {
            LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), zone)
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun startOfDayMs(date: LocalDate): Long? = try {
        date.atStartOfDay(zone).toInstant().toEpochMilli()
    } catch (_: RuntimeException) {
        null
    }

    fun budgetWindowFor(nowMs: Long, cycleStartDay: Int): BudgetWindow? {
        if (!isSafe(nowMs)) return null
        if (cycleStartDay < 1 || cycleStartDay > 28) return null
        val now = localDateTimeOrNull(nowMs) ?: return null
        val beforeCycleDay = now.dayOfMonth < cycleStartDay
        val startDate = LocalDate.of(now.year, now.monthValue, 1)
            .plusMonths(if (beforeCycleDay) -1L else 0L)
            .withDayOfMonth(cycleStartDay)
        val startMs = startOfDayMs(startDate) ?: return null
        val endMs = startOfDayMs(startDate.plusMonths(1)) ?: return null
        if (startMs < -MAX_DATE_MS || startMs > MAX_DATE_MS || endMs < -MAX_DATE_MS || endMs > MAX_DATE_MS) return null
        return BudgetWindow(startMs, endMs)
    }

    fun budgetUsage(spentPaise: Long, limitPaise: Long, elapsedMs: Long, windowMs: Long): BudgetUsage? {
        if (!isSafe(spentPaise) || !isSafe(limitPaise) || !isSafe(elapsedMs) || !isSafe(windowMs)) return null
        if (limitPaise < 0L || spentPaise < 0L || windowMs <= 0L) return null
        if (limitPaise == 0L) {
            return if (spentPaise > 0L) BudgetUsage(100L, true, false) else BudgetUsage(0L, false, false)
        }
        val clampedElapsed = elapsedMs.coerceIn(0L, windowMs)
        val spent = BigInteger.valueOf(spentPaise)
        val limit = BigInteger.valueOf(limitPaise)
        val pctFloored = spent.multiply(BigInteger.valueOf(100L)).divide(limit).toLong()
        val isOver = spent > limit
        val warn = spent.multiply(BigInteger.valueOf(100L)) >= BigInteger.valueOf(80L).multiply(limit) &&
            BigInteger.valueOf(clampedElapsed).multiply(BigInteger.valueOf(100L)) <
            BigInteger.valueOf(80L).multiply(BigInteger.valueOf(windowMs))
        return BudgetUsage(pctFloored, isOver, warn)
    }
}
