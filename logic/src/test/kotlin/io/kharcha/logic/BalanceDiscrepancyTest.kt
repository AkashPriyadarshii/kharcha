package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BalanceDiscrepancyTest {
    private fun t(
        id: Any? = null, timestampMs: Long = 1000L, balancePaise: Long? = null,
        amountPaise: Long? = 1000L, isIncome: Boolean? = false, category: String? = "Food",
        bankName: String? = "Bank A", accountMask: String? = "1234", isDeleted: Boolean? = null,
   ) = BalanceTxLike(id, amountPaise, isIncome, category, timestampMs, isDeleted, bankName, accountMask, balancePaise, null)

    @Test fun flagsMismatch() {
        val out = BalanceDiscrepancies.findBalanceDiscrepancies(listOf(
            t(id = "a1", timestampMs = 1000L, balancePaise = 10000L, amountPaise = 0L),
            t(id = "a2", timestampMs = 2000L, amountPaise = 3000L),
            t(id = "a3", timestampMs = 3000L, amountPaise = 2000L, balancePaise = 4000L),
       ))
        assertEquals(1, out.size)
        assertEquals(BalanceDiscrepancy("a3", "bank a|1234", 7000L, 4000L, -3000L, 3000L), out[0])
    }

    @Test fun exactMatchNotFlagged() {
        val out = BalanceDiscrepancies.findBalanceDiscrepancies(listOf(
            t(timestampMs = 1000L, balancePaise = 10000L, amountPaise = 0L),
            t(timestampMs = 2000L, amountPaise = 3000L, isIncome = true),
            t(timestampMs = 3000L, amountPaise = 2000L, balancePaise = 13000L),
       ))
        assertTrue(out.isEmpty())
    }

    @Test fun toleranceBoundary() {
        fun mk(reported: Long) = listOf(
            t(timestampMs = 1000L, balancePaise = 10000L, amountPaise = 0L),
            t(timestampMs = 2000L, amountPaise = 1000L, balancePaise = reported),
       )
        assertTrue(BalanceDiscrepancies.findBalanceDiscrepancies(mk(10100L)).isEmpty())
        assertTrue(BalanceDiscrepancies.findBalanceDiscrepancies(mk(9900L)).isEmpty())
        assertEquals(101L, BalanceDiscrepancies.findBalanceDiscrepancies(mk(10101L))[0].deltaPaise)
        assertEquals(-101L, BalanceDiscrepancies.findBalanceDiscrepancies(mk(9899L))[0].deltaPaise)
    }

    @Test fun missingSmsThenLaterBalanceFlagsTheGap() {
        // Owner scenario: balance 100021 parsed after an expense, then some
        // SMS/notifications never arrive, days later an expense reports 81289.
        val out = BalanceDiscrepancies.findBalanceDiscrepancies(listOf(
            t(id = "a1", timestampMs = 1000L, balancePaise = 100021L, amountPaise = 0L),
            // the missing messages would sit here; nothing is recorded
            t(id = "a9", timestampMs = 9000L, amountPaise = 2000L, balancePaise = 81289L),
        ))
        assertEquals(1, out.size)
        assertEquals("a9", out[0].txId)
        assertEquals(100_021L, out[0].expectedPaise)
        assertEquals(81_289L, out[0].reportedPaise)
        assertEquals(-18_732L, out[0].deltaPaise)
    }

    @Test fun customTolerance() {
        val txs = listOf(
            t(timestampMs = 1000L, balancePaise = 10000L, amountPaise = 0L),
            t(timestampMs = 2000L, amountPaise = 1000L, balancePaise = 9500L),
       )
        assertTrue(BalanceDiscrepancies.findBalanceDiscrepancies(txs, 500L).isEmpty())
        assertEquals(1, BalanceDiscrepancies.findBalanceDiscrepancies(txs, 499L).size)
    }

    @Test fun noPreviousAnchor() {
        assertTrue(BalanceDiscrepancies.findBalanceDiscrepancies(listOf(
            t(timestampMs = 1000L, balancePaise = 10000L, amountPaise = 0L),
       )).isEmpty())
    }

    @Test fun transferReporterSkippedWindowExcluded() {
        val out = BalanceDiscrepancies.findBalanceDiscrepancies(listOf(
            t(timestampMs = 1000L, balancePaise = 10000L, amountPaise = 0L),
            t(timestampMs = 1500L, amountPaise = 8000L, category = "Transfer"),
            t(timestampMs = 1600L, amountPaise = 8000L, isIncome = true, isDeleted = true),
            t(timestampMs = 1700L, amountPaise = 0L, isIncome = true),
            t(timestampMs = 1800L, amountPaise = -3000L),
            t(timestampMs = 2000L, amountPaise = 100L, category = "Transfer", balancePaise = 1L),
            t(id = "r1", timestampMs = 3000L, amountPaise = 100L, balancePaise = 5000L),
       ))
        assertEquals(1, out.size)
        assertEquals("r1", out[0].txId)
        assertEquals(1L, out[0].expectedPaise)
        assertEquals(4999L, out[0].deltaPaise)
    }

    @Test fun deletedReporterAndAnchorIgnored() {
        val out = BalanceDiscrepancies.findBalanceDiscrepancies(listOf(
            t(timestampMs = 1000L, balancePaise = 10000L, amountPaise = 0L),
            t(timestampMs = 1500L, balancePaise = 99999L, amountPaise = 0L, isDeleted = true),
            t(timestampMs = 2000L, amountPaise = 1000L, balancePaise = 1L, isDeleted = true),
            t(id = "r1", timestampMs = 3000L, amountPaise = 100L, balancePaise = 8900L),
       ))
        assertEquals(1, out.size)
        assertEquals(10000L, out[0].expectedPaise)
        assertEquals(-1100L, out[0].deltaPaise)
    }

    @Test fun multipleAccountsIsolated() {
        val out = BalanceDiscrepancies.findBalanceDiscrepancies(listOf(
            t(timestampMs = 1000L, balancePaise = 10000L, amountPaise = 0L),
            t(timestampMs = 1000L, bankName = "Bank B", accountMask = "5678", balancePaise = 20000L, amountPaise = 0L),
            t(timestampMs = 2000L, bankName = "Bank B", accountMask = "5678", amountPaise = 5000L, isIncome = true),
            t(id = "b1", timestampMs = 3000L, bankName = "Bank B", accountMask = "5678", amountPaise = 100L, balancePaise = 25000L),
            t(id = "a1", timestampMs = 3000L, amountPaise = 100L, balancePaise = 10000L),
       ))
        assertTrue(out.isEmpty())
    }

    @Test fun unsortedIdentical() {
        val ordered = listOf(
            t(id = "a1", timestampMs = 1000L, balancePaise = 10000L, amountPaise = 0L),
            t(id = "a2", timestampMs = 2000L, amountPaise = 3000L),
            t(id = "a3", timestampMs = 3000L, amountPaise = 2000L, balancePaise = 4000L),
       )
        val shuffled = listOf(ordered[2], ordered[0], ordered[1])
        assertEquals(
            BalanceDiscrepancies.findBalanceDiscrepancies(ordered),
            BalanceDiscrepancies.findBalanceDiscrepancies(shuffled),
       )
        assertEquals(1, BalanceDiscrepancies.findBalanceDiscrepancies(shuffled).size)
    }

    @Test fun tieTimestampsDeterministic() {
        val out = BalanceDiscrepancies.findBalanceDiscrepancies(listOf(
            t(timestampMs = 1000L, balancePaise = 90000L, amountPaise = 0L),
            t(timestampMs = 1000L, balancePaise = 8000L, amountPaise = 0L),
            t(id = "r1", timestampMs = 3000L, amountPaise = 100L, balancePaise = 8000L),
       ))
        assertEquals(1, out.size)
        assertEquals(90000L, out[0].expectedPaise)
        assertEquals(8000L, out[0].reportedPaise)
        assertEquals(-82000L, out[0].deltaPaise)
        assertEquals(1000L, out[0].atMs)
        assertFalse(out.any { it.txId == "r1" })

        val out2 = BalanceDiscrepancies.findBalanceDiscrepancies(listOf(
            t(timestampMs = 1000L, balancePaise = 10000L, amountPaise = 0L),
            t(id = "s1", timestampMs = 2000L, balancePaise = 12345L, amountPaise = 0L),
            t(id = "r1", timestampMs = 2000L, amountPaise = 100L, balancePaise = 10000L),
       ))
        assertEquals(listOf("r1", "s1"), out2.map { it.txId })
        assertEquals(10000L, out2.first { it.txId == "s1" }.expectedPaise)
        assertEquals(12345L, out2.first { it.txId == "r1" }.expectedPaise)
        assertEquals(-2345L, out2.first { it.txId == "r1" }.deltaPaise)

        val out3 = BalanceDiscrepancies.findBalanceDiscrepancies(listOf(
            t(timestampMs = 1000L, balancePaise = 10000L, amountPaise = 0L),
            t(id = "e1", timestampMs = 2000L, amountPaise = 1000L),
            t(id = "r1", timestampMs = 2000L, amountPaise = 100L, balancePaise = 9000L),
       ))
        assertTrue(out3.isEmpty())
    }

    @Test fun txIdOmittedWhenNoId() {
        val out = BalanceDiscrepancies.findBalanceDiscrepancies(listOf(
            t(timestampMs = 1000L, balancePaise = 10000L, amountPaise = 0L),
            t(timestampMs = 2000L, amountPaise = 1000L, balancePaise = 1000L),
       ))
        assertEquals(1, out.size)
        assertEquals(null, out[0].txId)
    }

    @Test fun sortedAtMsDescending() {
        val out = BalanceDiscrepancies.findBalanceDiscrepancies(listOf(
            t(timestampMs = 1000L, balancePaise = 10000L, amountPaise = 0L),
            t(id = "r1", timestampMs = 2000L, amountPaise = 100L, balancePaise = 9000L),
            t(id = "r2", timestampMs = 3000L, amountPaise = 100L, balancePaise = 1000L),
            t(id = "r3", timestampMs = 4000L, amountPaise = 100L, balancePaise = 0L),
       ))
        assertEquals(listOf("r3", "r2", "r1"), out.map { it.txId })
        assertEquals(listOf(4000L, 3000L, 2000L), out.map { it.atMs })
    }

    @Test fun reporterOwnEffectExcluded() {
        val out = BalanceDiscrepancies.findBalanceDiscrepancies(listOf(
            t(timestampMs = 1000L, balancePaise = 10000L, amountPaise = 0L),
            t(id = "r1", timestampMs = 2000L, amountPaise = 5000L, balancePaise = 10000L),
       ))
        assertTrue(out.isEmpty())
    }

    @Test fun emptyInput() {
        assertTrue(BalanceDiscrepancies.findBalanceDiscrepancies(emptyList()).isEmpty())
    }

    @Test fun sameMsSnapshotsFlag() {
        val out = BalanceDiscrepancies.findBalanceDiscrepancies(listOf(
            t(id = "s1", timestampMs = 2000L, balancePaise = 50000L, amountPaise = 0L),
            t(id = "s2", timestampMs = 2000L, balancePaise = 30000L, amountPaise = 0L),
       ))
        assertEquals(1, out.size)
        assertEquals(BalanceDiscrepancy("s2", "bank a|1234", 50000L, 30000L, -20000L, 2000L), out[0])
    }

    @Test fun satSubReportsPositiveOverflowWhenZeroMinusLongMin() {
        // 0 - Long.MIN_VALUE is +2^63: it must saturate to Long.MAX_VALUE, not stay negative.
        val out = BalanceDiscrepancies.findBalanceDiscrepancies(listOf(
            t(id = "anchor", timestampMs = 1000L, balancePaise = Long.MIN_VALUE, amountPaise = 0L),
            t(id = "reporter", timestampMs = 2000L, balancePaise = 0L, amountPaise = 0L),
        ))
        assertEquals(1, out.size)
        assertEquals(Long.MIN_VALUE, out[0].expectedPaise)
        assertEquals(0L, out[0].reportedPaise)
        assertEquals(Long.MAX_VALUE, out[0].deltaPaise)
    }

    @Test fun overflowInTheRunningAnchorIsSkippedNotWrapped() {
        val out = BalanceDiscrepancies.findBalanceDiscrepancies(listOf(
            t(id = "anchor", timestampMs = 1000L, balancePaise = Long.MAX_VALUE, amountPaise = 0L),
            t(id = "big", timestampMs = 2000L, balancePaise = null, amountPaise = Long.MAX_VALUE, isIncome = true),
            t(id = "reporter", timestampMs = 3000L, balancePaise = Long.MAX_VALUE, amountPaise = 0L),
        ))
        assertTrue(out.isEmpty())
    }
}
