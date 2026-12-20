package io.kharcha.logic

import java.util.Calendar
import kotlin.math.floor

data class PulseBudgetMetrics(
    val remaining: Long,
    val pct: Int,
    val daysLeft: Int,
    val pacePct: Double,
    /** Whole days past even-pace spend (negative = under pace). 0 without a budget. */
    val daysOver: Int,
    val dailySafe: Long,
    val spentTodayPaise: Long,
    val todayRemainingPaise: Long,
    val tomorrowDailySafePaise: Long,
)

fun computePulseBudgetMetrics(
    spendPaise: Long,
    monthlyLimitPaise: Long,
    nowMs: Long,
    spentTodayPaise: Long = 0L,
): PulseBudgetMetrics {
    val remaining = monthlyLimitPaise - spendPaise
    val pct = if (monthlyLimitPaise > 0L) {
        minOf(100, maxOf(0, floor((spendPaise.toDouble() / monthlyLimitPaise.toDouble()) * 100.0 + 0.5).toInt()))
    } else if (spendPaise > 0L) {
        100
    } else {
        0
    }

    val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
    val dayOfMonth = cal.get(Calendar.DAY_OF_MONTH)
    val daysInMonth = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
    val daysLeft = maxOf(1, daysInMonth - dayOfMonth + 1)
    val pacePct = minOf(100.0, maxOf(0.0, (dayOfMonth.toDouble() / daysInMonth.toDouble()) * 100.0))
    // Even-pace position: spend as "days of budget" minus days elapsed so far.
    // Truncated toward zero, so a fraction of a day over the line doesn't read as a full day.
    val daysOver = if (monthlyLimitPaise > 0L) {
        ((spendPaise.toDouble() * daysInMonth.toDouble()) / monthlyLimitPaise.toDouble() - dayOfMonth.toDouble()).toInt()
    } else {
        0
    }
    val dailySafe = maxOf(0L, Math.floorDiv(remaining, daysLeft.toLong()))

    val safeSpentToday = maxOf(0L, spentTodayPaise)
    val dailyAllowance = maxOf(0L, Math.floorDiv(remaining + safeSpentToday, daysLeft.toLong()))
    val todayRemainingPaise = dailyAllowance - safeSpentToday
    val tomorrowDailySafePaise = if (daysLeft > 1) {
        maxOf(0L, Math.floorDiv(remaining, (daysLeft - 1).toLong()))
    } else {
        0L
    }

    return PulseBudgetMetrics(
        remaining = remaining,
        pct = pct,
        daysLeft = daysLeft,
        pacePct = pacePct,
        daysOver = daysOver,
        dailySafe = dailySafe,
        spentTodayPaise = safeSpentToday,
        todayRemainingPaise = todayRemainingPaise,
        tomorrowDailySafePaise = tomorrowDailySafePaise,
    )
}
