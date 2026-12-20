package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 1:1 port of src/utils/consistency.test.mjs (4 JS tests, 4 ported, 0 excluded).
 *
 * Helper parity: JS `new Date(year, month - 1, day, hour, minute, 0, 0)` is a
 * local timestamp; [LocalDateTime] in the system zone is the same instant in
 * the same timezone. The JS tests never cross a DST transition.
 *
 * Test names keep the JS wording with characters JVM method names reject
 * spelled out: `: ` -> ` - `, `/` -> ` or `.
 */
class ConsistencyTest {
    private val zone: ZoneId = ZoneId.systemDefault()

    private fun localTimestamp(year: Int, month: Int, day: Int, hour: Int = 12, minute: Int = 0): Long =
        LocalDateTime.of(year, month, day, hour, minute, 0).atZone(zone).toInstant().toEpochMilli()

    private fun tx(timestampMs: Long) = ConsistencyTx(timestampMs)

    @Test
    fun `computeConsistencyScore - 0 transactions returns Fresh slate`() {
        val nowMs = localTimestamp(2026, 12, 5, 18, 0)
        val res = Consistency.computeConsistencyScore(emptyList(), 14.0, nowMs)
        assertEquals(ConsistencyResult(0L, 14L, 0L, "Fresh slate"), res)
    }

    @Test
    fun `computeConsistencyScore - multiple transactions on the same day count once`() {
        val nowMs = localTimestamp(2026, 12, 5, 20, 0)
        val txs = listOf(
            tx(localTimestamp(2026, 12, 5, 8, 15)),
            tx(localTimestamp(2026, 12, 5, 13, 30)),
            tx(localTimestamp(2026, 12, 5, 19, 45)),
        )
        val res = Consistency.computeConsistencyScore(txs, 14.0, nowMs)
        assertEquals(ConsistencyResult(1L, 14L, 7L, "Warming up"), res)
    }

    @Test
    fun `computeConsistencyScore - distinct days within window and ignores out-of-window days`() {
        val nowMs = localTimestamp(2026, 12, 14, 15, 0)
        // 14-day window ending 2026-12-14 covers 2026-12-01 through 2026-12-14 inclusive.
        val txs = listOf(
            tx(localTimestamp(2026, 11, 30, 23, 59)), // outside window (15 days ago)
            tx(localTimestamp(2026, 12, 1, 9, 0)),   // day 1
            tx(localTimestamp(2026, 12, 2, 10, 0)),  // day 2
            tx(localTimestamp(2026, 12, 4, 11, 0)),  // day 3
            tx(localTimestamp(2026, 12, 6, 12, 0)),  // day 4
            tx(localTimestamp(2026, 12, 8, 13, 0)),  // day 5
            tx(localTimestamp(2026, 12, 10, 14, 0)), // day 6
        )
        val building = Consistency.computeConsistencyScore(txs, 14.0, nowMs)
        assertEquals(ConsistencyResult(6L, 14L, 43L, "Building momentum"), building)

        val steadyTxs = txs + listOf(
            tx(localTimestamp(2026, 12, 11, 9, 0)),  // day 7
            tx(localTimestamp(2026, 12, 12, 9, 0)),  // day 8
            tx(localTimestamp(2026, 12, 13, 9, 0)),  // day 9
            tx(localTimestamp(2026, 12, 14, 9, 0)),  // day 10
            tx(localTimestamp(2026, 12, 3, 9, 0)),   // day 11
        )
        val steady = Consistency.computeConsistencyScore(steadyTxs, 14.0, nowMs)
        assertEquals(ConsistencyResult(11L, 14L, 79L, "Steady rhythm"), steady)
    }

    @Test
    fun `computeConsistencyScore - handles NaN or Infinity windowDays safely`() {
        val nowMs = localTimestamp(2026, 12, 14, 15, 0)
        val txs = listOf(tx(nowMs))
        assertEquals(
            ConsistencyResult(0L, 0L, 0L, "Fresh slate"),
            Consistency.computeConsistencyScore(txs, Double.NaN, nowMs),
        )
        assertEquals(
            ConsistencyResult(0L, 0L, 0L, "Fresh slate"),
            Consistency.computeConsistencyScore(txs, Double.POSITIVE_INFINITY, nowMs),
        )
    }
}
