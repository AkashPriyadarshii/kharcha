package io.kharcha.nativeapp.ui

import io.kharcha.logic.PeriodKind
import io.kharcha.logic.PeriodReviewEntry
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewsScreenStateTest {

    // Explicit zone: anchor shifting and labels are local-calendar math.
    private val zone: ZoneId = ZoneId.of("Asia/Kolkata")

    private fun local(year: Int, month: Int, day: Int, hour: Int = 12): Long =
        LocalDateTime.of(year, month, day, hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun localAt(ms: Long): LocalDateTime =
        Instant.ofEpochMilli(ms).atZone(zone).toLocalDateTime()

    // ---- shiftedAnchor ----

    @Test
    fun monthShiftPinsDay15AtNoonAndCrossesYearBoundary() {
        val base = local(2025, 12, 31, hour = 23)
        val previous = localAt(reviewShiftedAnchor(PeriodKind.MONTH, base, -1, zone))
        assertEquals(2025, previous.year)
        assertEquals(11, previous.monthValue)
        assertEquals(15, previous.dayOfMonth)
        assertEquals(12, previous.hour)

        val next = localAt(reviewShiftedAnchor(PeriodKind.MONTH, base, 1, zone))
        assertEquals(2026, next.year)
        assertEquals(1, next.monthValue)
        assertEquals(15, next.dayOfMonth)
        assertEquals(12, next.hour)
    }

    @Test
    fun yearShiftClampsLeapDayTo28AndCrossesYearBoundary() {
        val fromLeapDay = localAt(reviewShiftedAnchor(PeriodKind.YEAR, local(2024, 2, 29), 1, zone))
        assertEquals(2025, fromLeapDay.year)
        assertEquals(2, fromLeapDay.monthValue)
        assertEquals(28, fromLeapDay.dayOfMonth)
        assertEquals(12, fromLeapDay.hour)

        val previous = localAt(reviewShiftedAnchor(PeriodKind.YEAR, local(2025, 12, 31), -1, zone))
        assertEquals(2024, previous.year)
        assertEquals(12, previous.monthValue)
        assertEquals(28, previous.dayOfMonth)
    }

    @Test
    fun weekShiftMovesSevenDaysAtNoonAcrossYearBoundary() {
        val base = local(2025, 12, 31, hour = 8)
        val previous = localAt(reviewShiftedAnchor(PeriodKind.WEEK, base, -1, zone))
        assertEquals(2025, previous.year)
        assertEquals(12, previous.monthValue)
        assertEquals(24, previous.dayOfMonth)
        assertEquals(12, previous.hour)

        val next = localAt(reviewShiftedAnchor(PeriodKind.WEEK, base, 1, zone))
        assertEquals(2026, next.year)
        assertEquals(1, next.monthValue)
        assertEquals(7, next.dayOfMonth)
        assertEquals(12, next.hour)
    }

    @Test
    fun zeroOffsetNormalizesToThePeriodAnchorShape() {
        val base = local(2026, 6, 10, hour = 3)
        assertEquals(15, localAt(reviewShiftedAnchor(PeriodKind.MONTH, base, 0, zone)).dayOfMonth)
        assertEquals(10, localAt(reviewShiftedAnchor(PeriodKind.YEAR, base, 0, zone)).dayOfMonth)
        val week = localAt(reviewShiftedAnchor(PeriodKind.WEEK, base, 0, zone))
        assertEquals(10, week.dayOfMonth)
        assertEquals(12, week.hour)
    }

    @Test
    fun shiftedAnchorRepeatsJsTwoDigitYearMapping() {
        // JS `new Date(50, 5, 10, 12)` is 1950, not year 50.
        val mapped = localAt(reviewShiftedAnchor(PeriodKind.MONTH, local(50, 6, 10), 0, zone))
        assertEquals(1950, mapped.year)
    }

    // ---- periodLabel ----

    @Test
    fun periodLabelsMatchTheJsFormats() {
        val jan1 = LocalDateTime.of(2026, 1, 1, 0, 0).atZone(zone).toInstant().toEpochMilli()
        val feb1 = LocalDateTime.of(2026, 2, 1, 0, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals("January 2026", reviewPeriodLabel(PeriodKind.MONTH, jan1, feb1, zone))
        assertEquals("2026", reviewPeriodLabel(PeriodKind.YEAR, jan1, feb1, zone))

        // Week Mon 29 Dec 2025 .. Mon 5 Jan 2026: label carries the END year.
        val weekStart = LocalDateTime.of(2025, 12, 29, 0, 0).atZone(zone).toInstant().toEpochMilli()
        val weekEnd = LocalDateTime.of(2026, 1, 5, 0, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals("29 Dec – 4 Jan 2026", reviewPeriodLabel(PeriodKind.WEEK, weekStart, weekEnd, zone))
    }

    // ---- previousLabel ----

    @Test
    fun previousLabelsFollowThePeriodKind() {
        val dec2025 = local(2025, 12, 1, hour = 0)
        val nov2025 = local(2025, 11, 1, hour = 0)
        assertEquals("last week", reviewPreviousLabel(PeriodKind.WEEK, dec2025, nov2025, zone))
        assertEquals("November", reviewPreviousLabel(PeriodKind.MONTH, dec2025, nov2025, zone))
        assertEquals("2025", reviewPreviousLabel(PeriodKind.YEAR, dec2025, nov2025, zone))

        // Month label grows the year only when the previous month is in another year.
        val jan2026 = local(2026, 1, 1, hour = 0)
        assertEquals("December 2025", reviewPreviousLabel(PeriodKind.MONTH, jan2026, dec2025, zone))
    }

    // ---- delta text / tone ----

    @Test
    fun deltaTextCoversEveryBranch() {
        val start = local(2025, 12, 1, hour = 0)
        val prevStart = local(2025, 11, 1, hour = 0)
        assertEquals(
            "No previous period to compare against",
            reviewDeltaText(null, PeriodKind.MONTH, start, prevStart, zone),
        )
        assertEquals("Same spending as November", reviewDeltaText(0L, PeriodKind.MONTH, start, prevStart, zone))
        assertEquals("12% more than November", reviewDeltaText(12L, PeriodKind.MONTH, start, prevStart, zone))
        assertEquals("7% less than November", reviewDeltaText(-7L, PeriodKind.MONTH, start, prevStart, zone))
        assertEquals("last week", reviewPreviousLabel(PeriodKind.WEEK, start, prevStart, zone))
    }

    @Test
    fun deltaToneIsOverspendOnlyWhenSpendingRose() {
        assertEquals(ReviewDeltaTone.ACCENT, reviewDeltaTone(null))
        assertEquals(ReviewDeltaTone.ACCENT, reviewDeltaTone(0L))
        assertEquals(ReviewDeltaTone.OVER, reviewDeltaTone(1L))
        assertEquals(ReviewDeltaTone.ACCENT, reviewDeltaTone(-1L))
    }

    // ---- amount labels ----

    @Test
    fun amountLabelsMaskUnderStealthAndSignPositiveDeltas() {
        assertEquals("₹100", reviewAmountLabel(10_000))
        assertEquals(REVIEW_STEALTH_MASK, reviewAmountLabel(10_000, stealth = true))
        assertEquals("+₹25", reviewSignedAmountLabel(2_500))
        assertEquals("-₹15", reviewSignedAmountLabel(-1_500))
        assertEquals("₹0", reviewSignedAmountLabel(0))
        assertEquals(REVIEW_STEALTH_MASK, reviewSignedAmountLabel(2_500, stealth = true))
        assertEquals("Spent ₹100", reviewSpentAccessibilityLabel(10_000))
        assertEquals("Spent hidden", reviewSpentAccessibilityLabel(10_000, stealth = true))
    }

    // ---- entry row mapping ----

    @Test
    fun entryRowsMapTopFiveWithSignedLabelsAndTones() {
        val entries = listOf(
            PeriodReviewEntry("Food", 10_000, 2_500),
            PeriodReviewEntry("Transport", 5_000, -1_500),
            PeriodReviewEntry("Bills", 3_000, 0),
            PeriodReviewEntry("Shopping", 2_000, 500),
            PeriodReviewEntry("Health", 1_000, -200),
            PeriodReviewEntry("Other", 500, 100),
        )
        val rows = reviewEntryRows(entries)
        assertEquals(REVIEW_MAX_ENTRY_ROWS, rows.size)
        assertEquals("Food", rows[0].category)
        assertEquals("₹100", rows[0].spentLabel)
        assertEquals("+₹25", rows[0].deltaLabel)
        assertEquals("F", rows[0].tileLetter)
        assertEquals(0, rows[0].tileColorIndex)
        assertEquals(ReviewDeltaTone.OVER, rows[0].tone)

        assertEquals("-₹15", rows[1].deltaLabel)
        assertEquals(1, rows[1].tileColorIndex)
        assertEquals(ReviewDeltaTone.ACCENT, rows[1].tone)

        assertEquals("—", rows[2].deltaLabel)
        assertEquals(ReviewDeltaTone.NEUTRAL, rows[2].tone)
    }

    @Test
    fun entryRowsEmptyInputStaysEmpty() {
        assertTrue(reviewEntryRows(emptyList()).isEmpty())
    }

    @Test
    fun entryRowsMaskUnderStealthAndFallBackToQuestionMarkTile() {
        val rows = reviewEntryRows(listOf(PeriodReviewEntry("", 10_000, -500)), stealth = true)
        assertEquals(1, rows.size)
        assertEquals(REVIEW_STEALTH_MASK, rows[0].spentLabel)
        assertEquals(REVIEW_STEALTH_MASK, rows[0].deltaLabel)
        assertEquals("?", rows[0].tileLetter)
    }
}
