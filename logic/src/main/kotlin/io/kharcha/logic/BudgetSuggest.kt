package io.kharcha.logic

import java.math.BigInteger

/**
 * Port of `budgetSuggest.ts` (Long API): two-stage half-up rounding in
 * BigInteger, invalid entries (< 0 or > MAX_SAFE_INTEGER) filtered out.
 * JS fractional/NaN/string entries are unrepresentable — see test ledger.
 */
object BudgetSuggest {
    private val maxSafe = BigInteger.valueOf(JsCompat.MAX_SAFE_LONG)

    fun suggestBudgetPaise(priorMonthlySpendPaise: List<Long>): Long? {
        val valid = priorMonthlySpendPaise.filter { it in 0..JsCompat.MAX_SAFE_LONG }
        if (valid.size < 2) return null
        var sum = BigInteger.ZERO
        for (v in valid) sum = sum.add(BigInteger.valueOf(v))
        if (sum.signum() == 0) return null
        val count = BigInteger.valueOf(valid.size.toLong())
        val two = BigInteger.valueOf(2L)
        // Stage 1: mean half-up == floor((2*sum + count) / (2*count)).
        val mean = sum.multiply(two).add(count).divide(count.multiply(two))
        // Stage 2: nearest 1000 paise half-up.
        val result = mean.add(BigInteger.valueOf(500L)).divide(BigInteger.valueOf(1000L))
            .multiply(BigInteger.valueOf(1000L))
        if (result.signum() == 0) return null
        if (result > maxSafe) return null
        return result.toLong()
    }
}
