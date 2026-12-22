package io.kharcha.logic

data class BalanceDiscrepancy(
    val txId: Any? = null,
    val key: String,
    val expectedPaise: Long,
    val reportedPaise: Long,
    val deltaPaise: Long,
    val atMs: Long,
)

object BalanceDiscrepancies {
    const val DEFAULT_TOLERANCE_PAISE: Long = 100L

    private fun satSub(a: Long, b: Long): Long {
        val r = a - b
        // On overflow the true result takes a's sign, or b's opposite sign when a is 0
        // (0 - Long.MIN_VALUE is +2^63, which only fits saturated at Long.MAX_VALUE).
        return if (((a xor b) and (a xor r)) < 0) {
            if (a > 0 || (a == 0L && b < 0L)) Long.MAX_VALUE else Long.MIN_VALUE
        } else {
            r
        }
    }

    fun findBalanceDiscrepancies(
        txs: List<BalanceTxLike>,
        tolerancePaise: Long = DEFAULT_TOLERANCE_PAISE,
    ): List<BalanceDiscrepancy> {
        val tolerance = maxOf(0L, tolerancePaise)
        val rows = txs.mapIndexed { index, tx -> tx to index }
            .sortedWith(compareBy<Pair<BalanceTxLike, Int>> { it.first.timestampMs }.thenBy { it.second })

        val out = mutableListOf<BalanceDiscrepancy>()
        rows.forEachIndexed { pos, (reporter, _) ->
            val reported = reporter.balancePaise ?: return@forEachIndexed
            if (reporter.isDeleted == true) return@forEachIndexed
            if (reporter.category == "Transfer") return@forEachIndexed
            val key = AccountBalance.accountKeyOf(reporter) ?: return@forEachIndexed

            var anchorPos = -1
            var anchorBalance = 0L
            for (i in pos - 1 downTo 0) {
                val cand = rows[i].first
                if (cand.isDeleted == true || cand.balancePaise == null) continue
                if (AccountBalance.accountKeyOf(cand) != key) continue
                anchorPos = i
                anchorBalance = cand.balancePaise
                break
            }
            if (anchorPos < 0) return@forEachIndexed

            var expected = anchorBalance
            for (i in anchorPos + 1 until pos) {
                val cand = rows[i].first
                if (AccountBalance.accountKeyOf(cand) != key) continue
                val effect = AccountBalance.signedEffectPaise(cand)
                // A crafted ledger can overflow the running anchor; skipping the
                // row keeps `expected` a real balance instead of a wrapped one.
                expected = try {
                    Math.addExact(expected, effect)
                } catch (_: ArithmeticException) {
                    continue
                }
            }
            val delta = satSub(reported, expected)
            // MIN-safe: abs(Long.MIN_VALUE) is still negative and would pass the tolerance.
            if (delta in -tolerance..tolerance) return@forEachIndexed
            out.add(BalanceDiscrepancy(reporter.id, key, expected, reported, delta, reporter.timestampMs))
        }
        return out.mapIndexed { i, d -> d to i }
            .sortedWith(compareByDescending<Pair<BalanceDiscrepancy, Int>> { it.first.atMs }.thenByDescending { it.second })
            .map { it.first }
    }
}
