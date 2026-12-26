package io.kharcha.logic

/**
 * Port of `src/utils/budgetRollover.ts` (Long-paise API).
 *
 * Rollover carry oracle: one single-step carry from the immediately previous
 * period, clamped to +-that period's base, plus the effective limit derived
 * from it. Single-step by construction: carry never accumulates over periods.
 * LIMIT semantics: an invalid base is null, never a fabricated 0.
 *
 * JS dynamic input is modelled with nullable fields: `undefined`/missing maps
 * to Kotlin `null`, and `null` is the only "missing previous period"/now/txs
 * value. Fractional / NaN / infinity numbers are unrepresentable in `Long`
 * (the JS tests that use them are listed as exclusions in the test file).
 * Sums that leave the JS safe-integer range are rejected exactly like the
 * oracle's `Number.isSafeInteger` checks.
 */
data class RolloverPrev(
    val basePaise: Long? = null,
    val spentPaise: Long? = null,
)

data class EffectiveBudgetTxLike(
    val amountPaise: Long,
    val isIncome: Boolean,
    val category: String,
    val paymentMethod: String? = null,
    val isDeleted: Boolean? = null,
    val timestampMs: Long,
)

data class EffectiveBudgetRowLike(
    val category: String,
    val basePaise: Long,
    val rolloverEnabled: Boolean?,
    val cycleStartDay: Int,
    val createdAtMs: Long?,
)

/** Bucketed window sums; a null field is a poisoned bucket, exactly like a poisoned scan. */
data class PrecomputedWindowSpend(
    val currentPaise: Long? = null,
    val previousPaise: Long? = null,
)

data class EffectiveBudget(
    val effectiveLimitPaise: Long,
    val spentPaise: Long,
    val carryPaise: Long,
    val windowStartMs: Long,
    val prevWindowStartMs: Long?,
    val elapsedMs: Long,
    val windowMs: Long,
)

object BudgetRollover {
    private fun isSafeInt(v: Long): Boolean = v in -JsCompat.MAX_SAFE_LONG..JsCompat.MAX_SAFE_LONG

    /**
     * Carry from prev into the next period: clamp(base - spent, -base, +base).
     * Missing prev carries 0. Present prev with invalid fields -> null:
     * base must be a safe integer > 0 and spent a safe integer >= 0.
     */
    fun rolloverCarryPaise(prev: RolloverPrev?): Long? {
        if (prev == null) return 0L
        val basePaise = prev.basePaise ?: return null
        val spentPaise = prev.spentPaise ?: return null
        if (!isSafeInt(basePaise) || !isSafeInt(spentPaise)) return null
        if (basePaise <= 0L || spentPaise < 0L) return null
        // Both operands are within [0, MAX_SAFE], so the difference is exact in Long.
        val diff = basePaise - spentPaise
        return when {
            diff < -basePaise -> -basePaise
            diff > basePaise -> basePaise
            else -> diff
        }
    }

    /**
     * Effective limit for a period: base + carry, floored at 0. base must be a
     * safe integer > 0 and carry a safe integer, otherwise null. A sum above
     * MAX_SAFE_INTEGER -> null (no exact answer); a sum below 0 floors to 0.
     */
    fun effectiveLimitPaise(basePaise: Long, carryPaise: Long?): Long? {
        if (!isSafeInt(basePaise) || carryPaise == null || !isSafeInt(carryPaise)) return null
        if (basePaise <= 0L) return null
        // Both operands are within +-MAX_SAFE, so the sum cannot overflow Long.
        val sum = basePaise + carryPaise
        if (sum > JsCompat.MAX_SAFE_LONG) return null
        if (sum < 0L) return 0L
        return sum
    }

    private fun countedSpendPaise(
        txs: List<EffectiveBudgetTxLike>,
        categoryTrimmed: String,
        startMs: Long,
        endMs: Long,
        inclusiveEnd: Boolean,
    ): Long? {
        var sum = 0L
        for (tx in txs) {
            if (tx.isIncome || tx.isDeleted == true) continue
            val txCategory = JsCompat.trimJs(tx.category)
            if (txCategory == "Transfer" || tx.paymentMethod == "TRANSFER") continue
            if (txCategory != categoryTrimmed) continue
            // Long is always finite; JS's !Number.isFinite(amountPaise) has no analogue.
            if (tx.amountPaise <= 0L) continue
            if (tx.timestampMs < startMs) continue
            if (if (inclusiveEnd) tx.timestampMs > endMs else tx.timestampMs >= endMs) continue
            val next = try {
                Math.addExact(sum, tx.amountPaise)
            } catch (_: ArithmeticException) {
                return null
            }
            // Integer-paise oracle: a sum outside the safe range has no exact answer.
            if (next > JsCompat.MAX_SAFE_LONG) return null
            sum = next
        }
        return sum
    }

    /**
     * Current-window effective budget for one row: counted spend in
     * [windowStartMs, nowMs], single-step rollover carry from the immediately
     * previous window when eligible, and the effective limit (floored at 0).
     * `precomputed` replaces the scans with already-bucketed sums under the
     * same rollover gate; a null field is a poisoned bucket. Invalid
     * row/now/txs, a non-safe spend sum, or an overflowing carry/effective ->
     * null.
     */
    fun computeEffectiveBudget(
        row: EffectiveBudgetRowLike?,
        txs: List<EffectiveBudgetTxLike>?,
        nowMs: Long?,
        precomputed: PrecomputedWindowSpend? = null,
    ): EffectiveBudget? {
        if (row == null) return null
        val category = JsCompat.trimJs(row.category)
        if (category.isEmpty()) return null
        if (!isSafeInt(row.basePaise) || row.basePaise <= 0L) return null
        val rolloverEnabled = row.rolloverEnabled ?: return null
        val createdAtMs = row.createdAtMs ?: return null
        if (!isSafeInt(createdAtMs)) return null
        if (txs == null) return null
        if (nowMs == null) return null

        val window = BudgetWindows.budgetWindowFor(nowMs, row.cycleStartDay) ?: return null
        val windowMs = window.endMsExclusive - window.startMs
        if (!isSafeInt(windowMs) || windowMs <= 0L) return null

        val spentPaise = if (precomputed != null) {
            precomputed.currentPaise
        } else {
            countedSpendPaise(txs, category, window.startMs, nowMs, true)
        }
        if (spentPaise == null || !isSafeInt(spentPaise) || spentPaise < 0L) return null

        var carryPaise = 0L
        var prevWindowStartMs: Long? = null
        if (rolloverEnabled && createdAtMs < window.startMs) {
            val prevWindow = BudgetWindows.budgetWindowFor(window.startMs - 1, row.cycleStartDay)
            if (prevWindow != null) {
                val prevSpentPaise = if (precomputed != null) {
                    precomputed.previousPaise
                } else {
                    countedSpendPaise(txs, category, prevWindow.startMs, window.startMs, false)
                }
                if (prevSpentPaise == null) return null
                val carry = rolloverCarryPaise(RolloverPrev(row.basePaise, prevSpentPaise)) ?: return null
                carryPaise = carry
                prevWindowStartMs = prevWindow.startMs
            }
        }

        val effectivePaise = effectiveLimitPaise(row.basePaise, carryPaise) ?: return null

        val elapsedMs = minOf(windowMs, maxOf(0L, nowMs - window.startMs))
        return EffectiveBudget(
            effectiveLimitPaise = effectivePaise,
            spentPaise = spentPaise,
            carryPaise = carryPaise,
            windowStartMs = window.startMs,
            prevWindowStartMs = prevWindowStartMs,
            elapsedMs = elapsedMs,
            windowMs = windowMs,
        )
    }
}
