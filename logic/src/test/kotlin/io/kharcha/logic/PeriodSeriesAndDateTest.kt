package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class PeriodSeriesAndDateTest {
    private fun d(y: Int, m0: Int, day: Int): Long =
        LocalDateTime.of(y, m0 + 1, day, 12, 0, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun exp(ms: Long, paise: Long) = PeriodSeriesTx(paise, false, "Food", timestampMs = ms)
    private fun inc(ms: Long, paise: Long) = PeriodSeriesTx(paise, true, "Income", timestampMs = ms)
    private fun entry(complete: Boolean, counted: Int) = PeriodSeriesEntry("2026-01", "Jan 26", 0, 0, counted, complete)

    @Test fun seriesEmptyAndInvalid() {
        assertEquals(emptyList<Any>(), PeriodSeries.buildMonthlySeries(emptyList(), d(2026, 2, 15), 6))
        val txs = listOf(exp(d(2026, 2, 2), 1000))
        for (bad in listOf(0, -1, 25)) assertEquals(emptyList<Any>(), PeriodSeries.buildMonthlySeries(txs, d(2026, 2, 15), bad))
        // JS NaN/Infinity nowMs -> [] is unrepresentable with Long nowMs (see QUIRKS); valid call returns 1 entry.
        assertEquals(1, PeriodSeries.buildMonthlySeries(txs, d(2026, 2, 15), 6).size)
    }

    @Test fun seriesSingleCurrent() {
        assertEquals(listOf(PeriodSeriesEntry("2026-03", "Mar 26", 15000, 0, 1, false)),
            PeriodSeries.buildMonthlySeries(listOf(exp(d(2026, 2, 2), 15000)), d(2026, 2, 15), 6))
    }

    @Test fun seriesTrimAndGaps() {
        val now = d(2026, 2, 15)
        assertEquals(listOf(
            PeriodSeriesEntry("2026-01", "Jan 26", 1000, 0, 1, true),
            PeriodSeriesEntry("2026-02", "Feb 26", 0, 0, 0, true),
            PeriodSeriesEntry("2026-03", "Mar 26", 2000, 0, 1, false),
        ), PeriodSeries.buildMonthlySeries(listOf(exp(d(2026, 0, 5), 1000), exp(d(2026, 2, 2), 2000)), now, 6))
        val trailing = PeriodSeries.buildMonthlySeries(listOf(exp(d(2026, 0, 5), 1000)), now, 6)
        assertEquals(3, trailing.size); assertEquals(PeriodSeriesEntry("2026-03", "Mar 26", 0, 0, 0, false), trailing[2])
        assertEquals(emptyList<Any>(), PeriodSeries.buildMonthlySeries(listOf(exp(d(2026, 0, 5), 1000)), now, 2))
        assertEquals(listOf(PeriodSeriesEntry("2026-03", "Mar 26", 2000, 0, 1, false)),
            PeriodSeries.buildMonthlySeries(listOf(exp(d(2026, 1, 5), 1000), exp(d(2026, 2, 2), 2000)), now, 1))
    }

    @Test fun seriesExclusions() {
        val now = d(2026, 2, 15)
        val validExp = exp(d(2026, 2, 2), 1000); val validInc = inc(d(2026, 2, 3), 5000)
        val excluded = listOf(
            exp(d(2026, 2, 2), 111).copy(isDeleted = true),
            exp(d(2026, 2, 2), 222).copy(category = "Transfer"),
            exp(d(2026, 2, 2), 333).copy(paymentMethod = "TRANSFER"),
            exp(d(2026, 2, 20), 444), exp(d(2026, 3, 1), 555),
            inc(d(2026, 2, 2), 111).copy(isDeleted = true),
            inc(d(2026, 2, 2), 222).copy(category = "Transfer"),
            inc(d(2026, 2, 2), 333).copy(paymentMethod = "TRANSFER"),
            inc(d(2026, 2, 20), 444),
            exp(d(2026, 2, 2), 0), exp(d(2026, 2, 2), -500), inc(d(2026, 2, 2), 0),
        )
        assertEquals(listOf(PeriodSeriesEntry("2026-03", "Mar 26", 1000, 5000, 2, false)),
            PeriodSeries.buildMonthlySeries(listOf(validExp, validInc) + excluded, now, 3))
        assertEquals(emptyList<Any>(), PeriodSeries.buildMonthlySeries(excluded, now, 3))
    }

    @Test fun seriesIncomeAndYearBoundary() {
        val now = d(2026, 2, 15)
        assertEquals(listOf(
            PeriodSeriesEntry("2026-01", "Jan 26", 0, 9000, 1, true),
            PeriodSeriesEntry("2026-02", "Feb 26", 1000, 0, 1, true),
            PeriodSeriesEntry("2026-03", "Mar 26", 2000, 7000, 2, false),
        ), PeriodSeries.buildMonthlySeries(listOf(inc(d(2026, 0, 5), 9000), exp(d(2026, 1, 5), 1000), inc(d(2026, 2, 2), 7000), exp(d(2026, 2, 3), 2000)), now, 6))
        assertEquals(listOf(
            PeriodSeriesEntry("2025-12", "Dec 25", 1000, 0, 1, true),
            PeriodSeriesEntry("2026-01", "Jan 26", 2000, 0, 1, false),
        ), PeriodSeries.buildMonthlySeries(listOf(exp(d(2025, 11, 5), 1000), exp(d(2026, 0, 2), 2000)), d(2026, 0, 15), 4))
    }

    @Test fun chartable() {
        assertFalse(PeriodSeries.isChartableSeries(emptyList()))
        assertFalse(PeriodSeries.isChartableSeries(listOf(entry(false, 5))))
        assertTrue(PeriodSeries.isChartableSeries(listOf(entry(true, 1), entry(true, 2))))
        assertFalse(PeriodSeries.isChartableSeries(listOf(entry(true, 1), entry(true, 0), entry(false, 0))))
        assertFalse(PeriodSeries.isChartableSeries(listOf(entry(true, 0), entry(true, 0))))
        assertFalse(PeriodSeries.isChartableSeries(listOf(entry(true, 1), entry(false, 3))))
        val now = d(2026, 2, 15)
        assertTrue(PeriodSeries.isChartableSeries(PeriodSeries.buildMonthlySeries(listOf(exp(d(2026, 0, 5), 1000), exp(d(2026, 1, 5), 1000)), now, 6)))
        assertFalse(PeriodSeries.isChartableSeries(PeriodSeries.buildMonthlySeries(listOf(exp(d(2026, 1, 5), 1000), exp(d(2026, 2, 2), 1000)), now, 6)))
    }

    @Test fun delta() {
        assertEquals(50L, PeriodSeries.seriesDeltaPct(15000, 10000))
        assertEquals(-50L, PeriodSeries.seriesDeltaPct(5000, 10000))
        assertEquals(0L, PeriodSeries.seriesDeltaPct(10000, 10000))
        assertEquals(2L, PeriodSeries.seriesDeltaPct(203, 200))
        assertEquals(-2L, PeriodSeries.seriesDeltaPct(197, 200))
        assertEquals(-50L, PeriodSeries.seriesDeltaPct(101, 200))
        assertEquals(-1L, PeriodSeries.seriesDeltaPct(199, 200))
        assertEquals(0L, PeriodSeries.seriesDeltaPct(399, 400))
        assertNull(PeriodSeries.seriesDeltaPct(1000, 0)); assertNull(PeriodSeries.seriesDeltaPct(1000, -500))
    }

    @Test fun dateFormats() {
        fun ms(y: Int, mo: Int, da: Int, h: Int = 12, mi: Int = 30, s: Int = 0) =
            LocalDateTime.of(y, mo, da, h, mi, s).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals("05/01/2026", DateFormat.formatDateDefault(ms(2026, 1, 5), "DMY"))
        assertEquals("01/05/2026", DateFormat.formatDateDefault(ms(2026, 1, 5), "MDY"))
        assertEquals("2026-01-05", DateFormat.formatDateDefault(ms(2026, 1, 5), "ISO"))
        assertEquals("09/11/2026", DateFormat.formatDateDefault(ms(2026, 11, 9, 8), "DMY"))
        assertEquals("2026-01-01", DateFormat.formatDateDefault(ms(2026, 1, 1, 0, 0), "ISO"))
        assertEquals("31/12/2026", DateFormat.formatDateDefault(ms(2026, 12, 31, 23, 59, 59), "DMY"))
        assertEquals("29/02/2024", DateFormat.formatDateDefault(ms(2024, 2, 29), "DMY"))
        assertEquals("", DateFormat.formatDateDefault(Double.NaN, "DMY"))
        assertEquals("", DateFormat.formatDateDefault(Double.POSITIVE_INFINITY, "ISO"))
        assertEquals("", DateFormat.formatDateDefault(Double.NEGATIVE_INFINITY, "MDY"))
        assertEquals("", DateFormat.formatDateDefault(1e20, "DMY"))
        assertEquals("05/01/2026", DateFormat.formatDateDefault(ms(2026, 1, 5), "XYZ"))
        assertEquals("05/01/2026", DateFormat.formatDateDefault(ms(2026, 1, 5), null))
    }

    @Test fun submissionDeduper() {
        val deduper = SubmissionDeduper(5000)
        assertTrue(deduper.shouldAllow("tx:100:Food", 1000)); assertFalse(deduper.shouldAllow("tx:100:Food", 1500))
        assertFalse(deduper.shouldAllow("tx:100:Food", 5999)); assertTrue(deduper.shouldAllow("tx:100:Food", 6000))
        val d2 = SubmissionDeduper(5000)
        assertTrue(d2.shouldAllow("tx:100:Food", 1000)); assertTrue(d2.shouldAllow("tx:200:Food", 1001))
        val d3 = SubmissionDeduper(5000)
        assertTrue(d3.shouldAllow("tx:100:Food", 1000)); assertFalse(d3.shouldAllow("tx:100:Food", 1200))
        d3.release("tx:100:Food"); assertTrue(d3.shouldAllow("tx:100:Food", 1300))
        val d4 = SubmissionDeduper(5000)
        assertTrue(d4.shouldAllow("tx:100:Food", 1000)); assertTrue(d4.shouldAllow("tx:200:Food", 2000)); assertEquals(2, d4.size())
        assertTrue(d4.shouldAllow("tx:300:Food", 6000)); assertEquals(2, d4.size())
    }
}
