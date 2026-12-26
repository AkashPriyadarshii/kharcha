package io.kharcha.logic

data class BalanceGap(
    val key: String,
    val fromMs: Long,
    val toMs: Long,
    val deltaPaise: Long,
    val anchorCount: Int,
)

object BalanceGaps {
    const val MAX_GAP_DELTA_PAISE: Long = 50_000L
    const val MIN_GAP_TOLERANCE_PAISE: Long = 100L
    const val MAX_GAP_TOLERANCE_PAISE: Long = 500L

    fun gapTolerancePaise(balancePaise: Long?): Long {
        if (balancePaise == null || balancePaise <= 0L) return MIN_GAP_TOLERANCE_PAISE
        val scaled = balancePaise / 1000L
        return minOf(MAX_GAP_TOLERANCE_PAISE, maxOf(MIN_GAP_TOLERANCE_PAISE, scaled))
    }

    fun balanceGapDismissalKey(gap: BalanceGap?): String? {
        if (gap == null || gap.key.isEmpty()) return null
        return "balance-gap:${gap.key}:${gap.fromMs}:${gap.deltaPaise}"
    }

    fun findBalanceGaps(
        discrepancies: List<BalanceDiscrepancy?>,
        balancePaiseByKey: Map<String, Long>? = null,
        minAnchors: Int? = null,
    ): List<BalanceGap> {
        val min = if (minAnchors != null && minAnchors >= 1) minAnchors else 2
        val byKey = LinkedHashMap<String, MutableList<Pair<Long, Long>>>()
        for (row in discrepancies) {
            if (row == null || row.key.isEmpty()) continue
            byKey.getOrPut(row.key) { mutableListOf() }.add(row.atMs to row.deltaPaise)
        }
        val gaps = mutableListOf<BalanceGap>()
        for ((key, rows) in byKey) {
            rows.sortBy { it.first }
            val tolerance = gapTolerancePaise(balancePaiseByKey?.get(key))
            var runStart = 0
            for (i in 1..rows.size) {
                val continues = i < rows.size && rows[i].second == rows[runStart].second
                if (!continues) {
                    val count = i - runStart
                    val delta = rows[runStart].second
                    // MIN-safe: abs(Long.MIN_VALUE) is still negative, so compare ranges.
                    val overTolerance = delta > tolerance || delta < -tolerance
                    val inGapRange = delta >= -MAX_GAP_DELTA_PAISE && delta <= MAX_GAP_DELTA_PAISE
                    if (count >= min && overTolerance && inGapRange) {
                        gaps.add(BalanceGap(key, rows[runStart].first, rows[i - 1].first, delta, count))
                    }
                    runStart = i
                }
            }
        }
        gaps.sortWith(
            compareByDescending<BalanceGap> { it.toMs }
                .thenBy { it.key }
                .thenBy { it.deltaPaise },
        )
        return gaps
    }
}
