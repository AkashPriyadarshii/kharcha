package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 1:1 port of src/utils/rhythm.test.mjs (6 JS tests, 6 ported, 0 excluded).
 *
 * Test names keep the JS wording with characters that JVM method names reject
 * spelled out: `: ` -> ` - `, `[0, 1]` -> `0 to 1`, `<`/`>` -> words, `%` ->
 * `pct`, `===` dropped.
 *
 * Helper parity:
 *  - `new Date(2026, 5, 30, 12, 0, 0).getTime()` is local noon, so
 *    `LocalDateTime.of(2026, 6, 30, 12, 0)` in the system zone is equivalent.
 *  - Timestamp arithmetic (`nowMs - N * DAY_MS`) is kept identical to the JS
 *    tests, so local-date bucketing behaves the same in the same timezone.
 *
 * Held-out characterization tests (`characterization - ...`, NOT in the JS
 * suite) pin branches the 6 JS tests never reach: the JS Date constructor
 * 0..99 -> 1900+ year quirk, out-of-range nowMs/timestamps ("NaN-NaN-NaN"),
 * days = 0, and the slice(-14, -7) window when days < 14. Expected values were
 * recorded from the JS oracle (`node` on src/utils/rhythm.ts), not invented.
 *
 * Unrepresentable JS-only inputs (no JS test covers them): NaN/Infinity
 * timestampMs, amountPaise or days; fractional days (Long maps JS safe-int
 * numbers, Math.floor is then the identity). `nowMs` is nullable: null models
 * JS non-finite nowMs and falls back to the clock. Documented divergences are
 * listed in Rhythm.kt's KDoc.
 */
class RhythmTest {
    private val dayMs = 24L * 60 * 60 * 1000

    private fun localMs(year: Int, month1: Int, day: Int, hour: Int = 12): Long =
        LocalDateTime.of(year, month1, day, hour, 0, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun nowMs(): Long = localMs(2026, 6, 30)

    private fun tx(timestampMs: Long, amountPaise: Long, isIncome: Boolean = false) =
        RhythmTx(timestampMs = timestampMs, amountPaise = amountPaise, isIncome = isIncome)

    @Test
    fun `computeSpendingRhythm - returns 30 cells, excludes income, and computes trend`() {
        val now = nowMs()
        val txs = listOf(
            // Last 7 days: 2000 paise
            tx(now - 1 * dayMs, 1000),
            tx(now - 2 * dayMs, 1000),
            tx(now - 1 * dayMs, 5000, isIncome = true), // ignored
            // Prior 7 days (days 8..14 ago): 1000 paise
            tx(now - 8 * dayMs, 1000),
        )

        val res = Rhythm.computeSpendingRhythm(txs, 30L, now)
        assertEquals(30, res.cells.size)
        assertEquals(2000L, res.last7Paise)
        assertEquals(1000L, res.prior7Paise)
        assertEquals(100L, res.deltaPct)
        assertEquals(RhythmTrend.UP, res.trend)
        assertTrue(res.cells.all { it.intensity >= 0.0 && it.intensity <= 1.0 })
    }

    @Test
    fun `computeSpendingRhythm - stable trend when abs(deltaPct) is less than 10`() {
        val now = nowMs()
        val txs = listOf(
            tx(now - 1 * dayMs, 1050),
            tx(now - 8 * dayMs, 1000),
        )
        val res = Rhythm.computeSpendingRhythm(txs, 30L, now)
        assertEquals(5L, res.deltaPct)
        assertEquals(RhythmTrend.STABLE, res.trend)
    }

    @Test
    fun `computeSpendingRhythm - down trend when spending drops 10 pct or more`() {
        val now = nowMs()
        val txs = listOf(
            tx(now - 1 * dayMs, 500),
            tx(now - 8 * dayMs, 1000),
        )
        val res = Rhythm.computeSpendingRhythm(txs, 30L, now)
        assertEquals(-50L, res.deltaPct)
        assertEquals(RhythmTrend.DOWN, res.trend)
    }

    @Test
    fun `intensityToLevel - maps 0 to 1 intensity to discrete 0 to 4 levels`() {
        assertEquals(0, Rhythm.intensityToLevel(0.0))
        assertEquals(0, Rhythm.intensityToLevel(-0.2))
        assertEquals(1, Rhythm.intensityToLevel(0.01))
        assertEquals(1, Rhythm.intensityToLevel(0.25))
        assertEquals(2, Rhythm.intensityToLevel(0.26))
        assertEquals(2, Rhythm.intensityToLevel(0.5))
        assertEquals(3, Rhythm.intensityToLevel(0.51))
        assertEquals(3, Rhythm.intensityToLevel(0.75))
        assertEquals(4, Rhythm.intensityToLevel(0.76))
        assertEquals(4, Rhythm.intensityToLevel(1.0))
        assertEquals(4, Rhythm.intensityToLevel(1.5))
        assertEquals(0, Rhythm.intensityToLevel(Double.NaN))
        assertEquals(0, Rhythm.intensityToLevel(Double.POSITIVE_INFINITY))
        assertEquals(0, Rhythm.intensityToLevel(Double.NEGATIVE_INFINITY))
    }

    @Test
    fun `computeSpendingRhythm - empty or zero-amount transactions yield stable 0 pct delta and zero intensities`() {
        val now = nowMs()
        val res = Rhythm.computeSpendingRhythm(
            listOf(tx(now, 0)),
            14L,
            now,
        )
        assertEquals(14, res.cells.size)
        assertEquals(0L, res.last7Paise)
        assertEquals(0L, res.prior7Paise)
        assertEquals(0L, res.deltaPct)
        assertEquals(RhythmTrend.STABLE, res.trend)
        assertTrue(res.cells.all { it.intensity == 0.0 && it.totalPaise == 0L })
    }

    @Test
    fun `computeSpendingRhythm - prior7Paise 0 with recent spend yields deltaPct 100 and up trend`() {
        val now = nowMs()
        val res = Rhythm.computeSpendingRhythm(
            listOf(tx(now - 1 * dayMs, 750)),
            14L,
            now,
        )
        assertEquals(750L, res.last7Paise)
        assertEquals(0L, res.prior7Paise)
        assertEquals(100L, res.deltaPct)
        assertEquals(RhythmTrend.UP, res.trend)
    }

    // Held-out characterization, expected values recorded from the JS oracle.

    @Test
    fun `characterization - nowMs in year 50 yields 1950 cell keys`() {
        val res = Rhythm.computeSpendingRhythm(emptyList(), 30L, localMs(50, 6, 30))
        assertEquals(30, res.cells.size)
        assertEquals(
            (1..30).map { "1950-06-${it.toString().padStart(2, '0')}" },
            res.cells.map { it.dateKey },
        )
        assertEquals(0L, res.last7Paise)
        assertEquals(0L, res.prior7Paise)
        assertEquals(0L, res.deltaPct)
        assertEquals(RhythmTrend.STABLE, res.trend)
    }

    @Test
    fun `characterization - nowMs past JS Date range yields NaN keys`() {
        val res = Rhythm.computeSpendingRhythm(
            listOf(tx(9_000_000_000_000_000L, 500)),
            30L,
            8_640_000_000_000_001L,
        )
        assertEquals(30, res.cells.size)
        assertTrue(res.cells.all { it.dateKey == "NaN-NaN-NaN" })
        assertTrue(res.cells.all { it.totalPaise == 500L })
        assertTrue(res.cells.all { it.intensity == 1.0 })
        assertEquals(3500L, res.last7Paise)
        assertEquals(3500L, res.prior7Paise)
        assertEquals(0L, res.deltaPct)
        assertEquals(RhythmTrend.STABLE, res.trend)
    }

    @Test
    fun `characterization - tx timestamp past JS Date range is ignored`() {
        val now = nowMs()
        val res = Rhythm.computeSpendingRhythm(
            listOf(tx(8_640_000_000_000_001L, 500), tx(now - 1 * dayMs, 100)),
            30L,
            now,
        )
        assertEquals(30, res.cells.size)
        assertEquals(100L, res.cells[28].totalPaise)
        assertEquals(100L, res.cells.sumOf { it.totalPaise })
        assertEquals(100L, res.last7Paise)
        assertEquals(0L, res.prior7Paise)
        assertEquals(100L, res.deltaPct)
        assertEquals(RhythmTrend.UP, res.trend)
    }

    @Test
    fun `characterization - days 0 yields empty cells`() {
        val now = nowMs()
        val res = Rhythm.computeSpendingRhythm(listOf(tx(now - 1 * dayMs, 1000)), 0L, now)
        assertTrue(res.cells.isEmpty())
        assertEquals(0L, res.last7Paise)
        assertEquals(0L, res.prior7Paise)
        assertEquals(0L, res.deltaPct)
        assertEquals(RhythmTrend.STABLE, res.trend)
    }

    @Test
    fun `characterization - days 3 has empty prior7`() {
        val now = nowMs()
        val empty = Rhythm.computeSpendingRhythm(emptyList(), 3L, now)
        assertEquals(listOf("2026-06-28", "2026-06-29", "2026-06-30"), empty.cells.map { it.dateKey })
        assertEquals(listOf(0L, 0L, 0L), empty.cells.map { it.totalPaise })
        assertEquals(0L, empty.last7Paise)
        assertEquals(0L, empty.prior7Paise)
        assertEquals(0L, empty.deltaPct)
        assertEquals(RhythmTrend.STABLE, empty.trend)

        val res = Rhythm.computeSpendingRhythm(
            listOf(tx(now - 1 * dayMs, 1000), tx(now - 2 * dayMs, 250)),
            3L,
            now,
        )
        assertEquals(listOf(250L, 1000L, 0L), res.cells.map { it.totalPaise })
        assertEquals(listOf(0.25, 1.0, 0.0), res.cells.map { it.intensity })
        assertEquals(1250L, res.last7Paise)
        assertEquals(0L, res.prior7Paise)
        assertEquals(100L, res.deltaPct)
        assertEquals(RhythmTrend.UP, res.trend)
    }

    @Test
    fun `characterization - days 10 prior7 is first 3 cells`() {
        val now = nowMs()
        val res = Rhythm.computeSpendingRhythm(
            listOf(
                tx(now - 9 * dayMs, 300),
                tx(now - 8 * dayMs, 200),
                tx(now - 5 * dayMs, 700),
                tx(now - 1 * dayMs, 100),
            ),
            10L,
            now,
        )
        assertEquals(10, res.cells.size)
        assertEquals(
            (21..30).map { "2026-06-$it" },
            res.cells.map { it.dateKey },
        )
        assertEquals(listOf(300L, 200L, 0L, 0L, 700L, 0L, 0L, 0L, 100L, 0L), res.cells.map { it.totalPaise })
        assertEquals(500L, res.cells.take(3).sumOf { it.totalPaise })
        assertEquals(800L, res.last7Paise)
        assertEquals(500L, res.prior7Paise)
        assertEquals(60L, res.deltaPct)
        assertEquals(RhythmTrend.UP, res.trend)
    }

    @Test
    fun `nowMs null falls back to the current clock like JS non-finite nowMs`() {
        val res = Rhythm.computeSpendingRhythm(emptyList(), 30L, null)
        assertEquals(30, res.cells.size)
        assertEquals(0L, res.last7Paise)
        assertEquals(0L, res.prior7Paise)
        assertEquals(0L, res.deltaPct)
        assertEquals(RhythmTrend.STABLE, res.trend)
    }

    @Test
    fun `characterization - paise sums saturate at Long MAX instead of wrapping`() {
        val now = nowMs()
        val res = Rhythm.computeSpendingRhythm(
            listOf(
                tx(now, Long.MAX_VALUE),
                tx(now, Long.MAX_VALUE),
                tx(now - 1 * dayMs, Long.MAX_VALUE),
            ),
            30L,
            now,
        )
        assertEquals(Long.MAX_VALUE, res.cells.last().totalPaise)
        assertEquals(Long.MAX_VALUE, res.cells[res.cells.size - 2].totalPaise)
        // last7 sums three saturated days -> clamps at MAX, never flips sign.
        assertEquals(Long.MAX_VALUE, res.last7Paise)
        assertEquals(0L, res.prior7Paise)
        assertEquals(100L, res.deltaPct)
        assertEquals(RhythmTrend.UP, res.trend)
    }
}
