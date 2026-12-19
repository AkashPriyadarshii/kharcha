package io.kharcha.logic

import java.math.BigInteger

data class GoalContributionView(val txId: String?, val amountPaise: Long?, val timestampMs: Long?)
data class GoalInput(val targetPaise: Long, val contributions: List<GoalContributionView?>?)
data class GoalProgress(val savedPaise: Long, val remainingPaise: Long, val pctFloored: Long, val capped: Boolean)
data class GoalMonthlyPaceInput(val savedPaise: Long?, val targetPaise: Long?, val monthsLeft: Long?)

/**
 * Port of `goalProgress.ts` (Long API). Fractional/NaN/Infinity amounts,
 * timestamps and targets are unrepresentable and excluded (see tests);
 * the MAX_SAFE_INTEGER range checks are kept for representable Longs.
 */
object GoalProgresses {
    private fun isSafe(v: Long?): Boolean = v != null && v in -JsCompat.MAX_SAFE_LONG..JsCompat.MAX_SAFE_LONG

    fun computeGoalProgress(goal: GoalInput?, nowMs: Long): GoalProgress? {
        if (goal == null) return null
        if (!isSafe(goal.targetPaise) || goal.targetPaise <= 0L) return null
        if (!isSafe(nowMs)) return null
        val contributions = goal.contributions ?: return null

        val target = goal.targetPaise
        val seen = HashSet<String>()
        var counted = 0L // invariant: 0 <= counted <= target
        var capped = false

        for (entry in contributions) {
            if (entry == null) continue
            val txId = entry.txId
            if (txId.isNullOrEmpty()) continue
            if (!seen.add(txId)) continue
            val amount = entry.amountPaise
            if (!isSafe(amount) || amount!! <= 0L) continue
            val ts = entry.timestampMs
            if (!isSafe(ts) || ts!! > nowMs) continue
            if (capped) continue
            if (amount > target - counted) {
                capped = true
            } else {
                counted += amount
            }
        }

        val savedPaise = if (capped) target else counted
        val pctFloored = BigInteger.valueOf(savedPaise).multiply(BigInteger.valueOf(100L))
            .divide(BigInteger.valueOf(target)).toLong()
        return GoalProgress(savedPaise, target - savedPaise, pctFloored, capped)
    }

    fun goalMonthlyPace(input: GoalMonthlyPaceInput?): Long? {
        if (input == null) return null
        val target = input.targetPaise
        val saved = input.savedPaise
        val months = input.monthsLeft
        if (!isSafe(target) || target!! <= 0L) return null
        if (!isSafe(saved) || saved!! < 0L) return null
        if (!isSafe(months) || months!! < 1L) return null
        val remaining = target - saved
        if (remaining <= 0L) return 0L
        val rem = BigInteger.valueOf(remaining)
        val m = BigInteger.valueOf(months)
        return rem.add(m).subtract(BigInteger.ONE).divide(m).toLong()
    }
}
