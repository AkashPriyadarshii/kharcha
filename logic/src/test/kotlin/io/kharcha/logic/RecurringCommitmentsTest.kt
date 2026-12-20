package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

class RecurringCommitmentsTest {
    // JS d(y, m0, day) = new Date(y, m0, day, 12, 0, 0).getTime(); m is 0-based to match verbatim.
    private fun d(y: Int, m: Int, day: Int): Long =
        LocalDateTime.of(y, m + 1, day, 12, 0, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun dayOfMonth(ms: Long): Int =
        Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).dayOfMonth

    private fun sub(
        merchant: String,
        amountPaise: Long,
        cadence: String,
        nextExpectedMs: Long,
    ) = RecurringLike(merchant, amountPaise, cadence, nextExpectedMs)

    private fun tx(merchant: String, paise: Long, ms: Long) =
        PriceChangeTxLike(merchant = merchant, amountPaise = paise, isIncome = false, timestampMs = ms)

    @Test
    fun monthlyEquivalentWeeklyTimes52Div12YearlyDiv12OneRoundingAtTotal() {
        val subs = listOf(
            sub("W", 1200, "Weekly", d(2026, 3, 20)),
            sub("M", 3000, "Monthly", d(2026, 3, 20)),
            sub("Y", 12000, "Yearly", d(2026, 3, 20)),
        )
        val c = computeRecurringCommitments(subs, d(2026, 3, 15))
        // twelfths = 1200*52 + 3000*12 + 12000 = 62400+36000+12000=110400; /12 = 9200
        assertEquals(9200L, c.monthlyEquivalentPaise)
    }

    @Test
    fun dueThisMonthExpandsWeeklyCadenceAndClampsMonthly31stAnchor() {
        val subs = listOf(
            sub("W", 1000, "Weekly", d(2026, 0, 7)), // overdue anchor rolls forward
            sub("M31", 5000, "Monthly", d(2026, 0, 31)),
        )
        // "today" = Feb 10 2026: weekly occurrences Feb 11,18,25 (anchor Jan 7 Wed -> Feb 11 Wed).
        val c = computeRecurringCommitments(subs, d(2026, 1, 10))
        val weekly = c.occurrences.filter { it.merchant == "W" }
        assertEquals(listOf(d(2026, 1, 11), d(2026, 1, 18), d(2026, 1, 25)), weekly.map { it.dueMs })
        assertEquals(3000L, weekly.sumOf { it.amountPaise })
        // Jan 31 monthly anchor clamps to Feb 28 in Feb -- must appear exactly once in Feb window.
        val m31 = c.occurrences.filter { it.merchant == "M31" }
        assertEquals(1, m31.size)
        assertEquals(28, dayOfMonth(m31[0].dueMs))
        assertEquals(8000L, c.dueThisMonthPaise) // 3 weekly (1000) + 1 monthly (5000)
    }

    @Test
    fun phantomDuesWeeklyAnchor2023_12_04RollForwardPast60StepCapEmitsNothing() {
        val c = computeRecurringCommitments(
            listOf(sub("OldWeekly", 1000, "Weekly", d(2023, 11, 4))),
            d(2026, 11, 9),
        )
        assertEquals(0L, c.dueThisMonthPaise)
        assertEquals(0, c.occurrences.filter { it.merchant == "OldWeekly" }.size)
        assertNull(c.nextDueMs)
    }

    @Test
    fun phantomDuesMonthlyAnchorFrom2016RollForwardPast60StepCapEmitsNothing() {
        val c = computeRecurringCommitments(
            listOf(sub("OldMonthly", 5000, "Monthly", d(2016, 0, 15))),
            d(2026, 11, 9),
        )
        assertEquals(0L, c.dueThisMonthPaise)
        assertEquals(0, c.occurrences.filter { it.merchant == "OldMonthly" }.size)
        assertNull(c.nextDueMs)
    }

    @Test
    fun priceChangeOver5PctDriftInsideBandFlagsTinyDriftAndWildJumpsDoNot() {
        val txs = listOf(
            tx("Netflix", 64900, d(2026, 0, 10)), tx("Netflix", 79900, d(2026, 1, 10)), // +23% -> flag
            tx("Gym", 100000, d(2026, 0, 10)), tx("Gym", 102000, d(2026, 1, 10)), // +2% -> no
            tx("OldPlan", 10000, d(2026, 0, 10)), tx("OldPlan", 50000, d(2026, 1, 10)), // 5x -> no (implausible)
            tx("Other", 100, d(2026, 0, 10)), tx("Other", 10000, d(2026, 1, 10)), // not a sub -> ignored
        )
        val flags = detectPriceChanges(txs, listOf("Netflix", "Gym", "OldPlan"))
        assertEquals(1, flags.size)
        assertEquals("Netflix", flags[0].merchant)
        assertEquals(64900L, flags[0].previousPaise)
        assertEquals(79900L, flags[0].latestPaise)
    }

    @Test
    fun priceChangeFutureDatedChargeIgnoredWhenNowMsGivenAtOrBeforeNowMsStillFlags() {
        val now = d(2026, 2, 1)
        val txs = listOf(
            tx("Netflix", 10000, d(2026, 0, 10)),
            tx("Netflix", 10000, d(2026, 1, 10)),
            tx("Netflix", 12000, d(2026, 3, 10)), // future vs NOW: must not become "latest"
        )
        assertEquals(emptyList<PriceChange>(), detectPriceChanges(txs, listOf("Netflix"), now))
        // A charge dated at-or-before nowMs still triggers the alert.
        val past = txs.subList(0, 2) + tx("Netflix", 12000, now)
        val flags = detectPriceChanges(past, listOf("Netflix"), now)
        assertEquals(1, flags.size)
        assertEquals(10000L, flags[0].previousPaise)
        assertEquals(12000L, flags[0].latestPaise)
    }

    @Test
    fun emptySubsGiveZerosNeverNaN() {
        val c = computeRecurringCommitments(emptyList(), d(2026, 3, 15))
        assertEquals(0L, c.monthlyEquivalentPaise)
        assertEquals(0L, c.dueThisMonthPaise)
        assertNull(c.nextDueMs)
    }
}
