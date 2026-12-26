package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BalanceGapsTest {
    private fun d(key: String = "HDFC-1234", deltaPaise: Long = -10000L, atMs: Long = 1000L) =
        BalanceDiscrepancy(null, key, 100000L, 90000L, deltaPaise, atMs)

    @Test fun gapTolerance() {
        assertEquals(100L, BalanceDiscrepancies.DEFAULT_TOLERANCE_PAISE)
        assertEquals(100L, BalanceGaps.gapTolerancePaise(null))
        assertEquals(100L, BalanceGaps.gapTolerancePaise(0L))
        assertEquals(100L, BalanceGaps.gapTolerancePaise(-5000L))
        assertEquals(100L, BalanceGaps.gapTolerancePaise(100_000L))
        assertEquals(250L, BalanceGaps.gapTolerancePaise(250_000L))
        assertEquals(500L, BalanceGaps.gapTolerancePaise(500_000L))
        assertEquals(500L, BalanceGaps.gapTolerancePaise(50_000_000L))
    }

    @Test fun persistentRunCollapses() {
        val gaps = BalanceGaps.findBalanceGaps(listOf(
            d(atMs = 3000L), d(atMs = 1000L), d(atMs = 2000L),
            d(key = "ICICI-9999", deltaPaise = -5000L, atMs = 1500L),
        ))
        assertEquals(1, gaps.size)
        assertEquals("HDFC-1234", gaps[0].key)
        assertEquals(-10000L, gaps[0].deltaPaise)
        assertEquals(1000L, gaps[0].fromMs)
        assertEquals(3000L, gaps[0].toMs)
        assertEquals(3, gaps[0].anchorCount)
    }

    @Test fun changedDeltaBreaksRun() {
        val gaps = BalanceGaps.findBalanceGaps(listOf(
            d(atMs = 1000L, deltaPaise = -10000L),
            d(atMs = 2000L, deltaPaise = -10000L),
            d(atMs = 3000L, deltaPaise = -4000L),
            d(atMs = 4000L, deltaPaise = -4000L),
        ))
        assertEquals(
            listOf(-4000L to (3000L to 4000L), -10000L to (1000L to 2000L)),
            gaps.map { it.deltaPaise to (it.fromMs to it.toMs) },
        )
    }

    @Test fun toleranceAndCapMakeNoCard() {
        assertTrue(BalanceGaps.findBalanceGaps(
            listOf(d(deltaPaise = -200L, atMs = 1L), d(deltaPaise = -200L, atMs = 2L)),
            balancePaiseByKey = mapOf("HDFC-1234" to 250_000L),
        ).isEmpty())
        assertEquals(50_000L, BalanceGaps.MAX_GAP_DELTA_PAISE)
        assertTrue(BalanceGaps.findBalanceGaps(
            listOf(d(deltaPaise = -60000L, atMs = 1L), d(deltaPaise = -60000L, atMs = 2L)),
        ).isEmpty())
    }

    @Test fun malformedSkippedAndInputNotMutated() {
        // JS NaN-delta row excluded: unrepresentable in Long API.
        val rows = listOf(
            null,
            BalanceDiscrepancy(null, "", 0L, 0L, -1000L, 1L),
            d(key = "K", deltaPaise = -1000L, atMs = 1L),
            d(key = "K", deltaPaise = -1000L, atMs = 2L),
        )
        val gaps = BalanceGaps.findBalanceGaps(rows)
        assertEquals(1, gaps.size)
        assertEquals(2, gaps[0].anchorCount)
        assertEquals(4, rows.size)
    }

    @Test fun dismissalKey() {
        val gap = BalanceGaps.findBalanceGaps(listOf(d(atMs = 1000L), d(atMs = 2000L)))[0]
        assertEquals("balance-gap:HDFC-1234:1000:-10000", BalanceGaps.balanceGapDismissalKey(gap))
        assertNull(BalanceGaps.balanceGapDismissalKey(null))
        assertNull(BalanceGaps.balanceGapDismissalKey(BalanceGap("", 1L, 2L, -1000L, 2)))
    }
    @Test fun extremeDeltasAreNotGaps() {
        // abs(Long.MIN_VALUE) is still negative: the range check must reject it.
        assertTrue(BalanceGaps.findBalanceGaps(listOf(d(deltaPaise = Long.MIN_VALUE), d(deltaPaise = Long.MIN_VALUE))).isEmpty())
        assertTrue(BalanceGaps.findBalanceGaps(listOf(d(deltaPaise = BalanceGaps.MAX_GAP_DELTA_PAISE + 1), d(deltaPaise = BalanceGaps.MAX_GAP_DELTA_PAISE + 1))).isEmpty())
        assertEquals(1, BalanceGaps.findBalanceGaps(listOf(d(deltaPaise = BalanceGaps.MAX_GAP_DELTA_PAISE), d(deltaPaise = BalanceGaps.MAX_GAP_DELTA_PAISE))).size)
    }
}
