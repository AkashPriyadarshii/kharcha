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
                expected += AccountBalance.signedEffectPaise(cand)
            }
            val delta = reported - expected
            if (kotlin.math.abs(delta) <= tolerance) return@forEachIndexed
            out.add(BalanceDiscrepancy(reporter.id, key, expected, reported, delta, reporter.timestampMs))
        }
        return out.mapIndexed { i, d -> d to i }
            .sortedWith(compareByDescending<Pair<BalanceDiscrepancy, Int>> { it.first.atMs }.thenByDescending { it.second })
            .map { it.first }
    }
}
