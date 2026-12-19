package io.kharcha.logic

import java.math.BigInteger

enum class SavingsBand(val wire: String) { GOOD("good"), NEGATIVE("negative") }

data class SavingsRate(val savedPaise: Long, val ratePct: Long?, val band: SavingsBand?)

/** Port of `savingsRate.ts` with the Long-paise API (wave precedent). */
object SavingsRates {
    fun computeSavingsRate(incomePaise: Long, spentPaise: Long, elapsedDays: Long): SavingsRate {
        val savedPaise = incomePaise - spentPaise
        if (incomePaise <= 0L || elapsedDays < 7L) return SavingsRate(savedPaise, null, null)
        // round-half-away-from-zero of saved*100/income, integer math (BigInteger:
        // |saved|*100 can overflow Long at MAX_SAFE boundaries, JS used doubles there).
        val numerator = BigInteger.valueOf(savedPaise).abs().multiply(BigInteger.valueOf(100L))
        val income = BigInteger.valueOf(incomePaise)
        val rounded = numerator.multiply(BigInteger.valueOf(2L)).add(income)
            .divide(income.multiply(BigInteger.valueOf(2L))).toLong()
        val ratePct = if (savedPaise < 0L) -rounded else rounded
        val band = when {
            ratePct >= 20L -> SavingsBand.GOOD
            ratePct < 0L -> SavingsBand.NEGATIVE
            else -> null
        }
        return SavingsRate(savedPaise, ratePct, band)
    }
}
