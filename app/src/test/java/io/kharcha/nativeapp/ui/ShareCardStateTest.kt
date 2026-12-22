package io.kharcha.nativeapp.ui

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareCardStateTest {

    // Explicit zone: window boundaries are calendar math, never UTC offsets.
    private val zone: ZoneId = ZoneId.of("Asia/Kolkata")

    private fun ms(year: Int, month: Int, day: Int, hour: Int = 12): Long =
        LocalDate.of(year, month, day).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun startOfDay(year: Int, month: Int, day: Int): Long =
        LocalDate.of(year, month, day).atStartOfDay(zone).toInstant().toEpochMilli()

    private fun tx(
        amountPaise: Long,
        timestampMs: Long,
        category: String = "Food",
        isIncome: Boolean = false,
        isDeleted: Boolean = false,
        paymentMethod: String? = null,
    ) = ShareCardTx(
        amountPaise = amountPaise,
        isIncome = isIncome,
        category = category,
        timestampMs = timestampMs,
        isDeleted = isDeleted,
        paymentMethod = paymentMethod,
    )

    private fun sampleTxs(): List<ShareCardTx> = listOf(
        tx(10_000, ms(2026, 1, 3), category = "Food"),
        tx(5_000, ms(2026, 1, 4), category = "Food"),
        tx(2_500, ms(2026, 1, 5), category = "Transport"),
    )

    @Test
    fun periodParamParsesAndFallsBackToMonth() {
        assertEquals(ShareCardPeriod.WEEK, ShareCardPeriod.parse("week"))
        assertEquals(ShareCardPeriod.YEAR, ShareCardPeriod.parse("year"))
        assertEquals(ShareCardPeriod.MONTH, ShareCardPeriod.parse("month"))
        assertEquals(ShareCardPeriod.MONTH, ShareCardPeriod.parse(null))
        assertEquals(ShareCardPeriod.MONTH, ShareCardPeriod.parse("quarter"))
    }

    @Test
    fun weekWindowStartsOnMonday() {
        val anchor = ms(2026, 1, 7, hour = 15) // Wednesday
        val window = shareCardWindow(ShareCardPeriod.WEEK, anchor, zone)
        assertEquals(startOfDay(2026, 1, 5), window.startMs)
        assertEquals(startOfDay(2026, 1, 12), window.endMs)
    }

    @Test
    fun weekWindowFromSundayPointsBackSixDays() {
        val anchor = ms(2026, 1, 11) // Sunday
        val window = shareCardWindow(ShareCardPeriod.WEEK, anchor, zone)
        assertEquals(startOfDay(2026, 1, 5), window.startMs)
    }

    @Test
    fun weekWindowUsesCalendarDaysAcrossDst() {
        val newYork = ZoneId.of("America/New_York")
        // US DST starts 2026-03-08: this week is 167 hours, not 168.
        val anchor = LocalDate.of(2026, 3, 5).atTime(12, 0).atZone(newYork).toInstant().toEpochMilli()
        val window = shareCardWindow(ShareCardPeriod.WEEK, anchor, newYork)
        assertEquals(
            LocalDate.of(2026, 3, 2).atStartOfDay(newYork).toInstant().toEpochMilli(),
            window.startMs,
        )
        assertEquals(
            LocalDate.of(2026, 3, 9).atStartOfDay(newYork).toInstant().toEpochMilli(),
            window.endMs,
        )
        assertNotEquals(7L * 86_400_000L, window.endMs - window.startMs)
    }

    @Test
    fun monthWindowIsFirstToFirst() {
        val window = shareCardWindow(ShareCardPeriod.MONTH, ms(2026, 1, 21), zone)
        assertEquals(startOfDay(2026, 1, 1), window.startMs)
        assertEquals(startOfDay(2026, 2, 1), window.endMs)
    }

    @Test
    fun yearWindowIsJanuaryToJanuary() {
        val window = shareCardWindow(ShareCardPeriod.YEAR, ms(2026, 12, 31), zone)
        assertEquals(startOfDay(2026, 1, 1), window.startMs)
        assertEquals(startOfDay(2027, 1, 1), window.endMs)
    }

    @Test
    fun windowIsHalfOpenAtEnd() {
        val anchor = ms(2026, 1, 15)
        val window = shareCardWindow(ShareCardPeriod.MONTH, anchor, zone)
        val atEnd = listOf(
            tx(100, window.startMs),
            tx(100, window.startMs),
            tx(100, window.endMs),
        )
        assertNull(buildShareCard(atEnd, ShareCardPeriod.MONTH, anchor, zoneId = zone))

        val atLastMillis = atEnd.dropLast(1) + tx(100, window.endMs - 1)
        assertNotNull(buildShareCard(atLastMillis, ShareCardPeriod.MONTH, anchor, zoneId = zone))
    }

    @Test
    fun emptyAndThinPeriodsAreHidden() {
        val anchor = ms(2026, 1, 15)
        assertNull(buildShareCard(emptyList(), ShareCardPeriod.MONTH, anchor, zoneId = zone))
        assertNull(
            buildShareCard(
                listOf(tx(100, ms(2026, 1, 3)), tx(200, ms(2026, 1, 4))),
                ShareCardPeriod.MONTH,
                anchor,
                zoneId = zone,
            ),
        )
        assertNotNull(buildShareCard(sampleTxs(), ShareCardPeriod.MONTH, anchor, zoneId = zone))
    }

    @Test
    fun incomeOnlyPeriodIsHidden() {
        val anchor = ms(2026, 1, 15)
        val txs = listOf(
            tx(100, ms(2026, 1, 3), isIncome = true),
            tx(200, ms(2026, 1, 4), isIncome = true),
            tx(300, ms(2026, 1, 5), isIncome = true),
        )
        assertNull(buildShareCard(txs, ShareCardPeriod.MONTH, anchor, zoneId = zone))
    }

    @Test
    fun transferRowsDoNotCount() {
        val anchor = ms(2026, 1, 15)
        val day = ms(2026, 1, 5)
        val txs = listOf(
            tx(100, day, category = "Transfer"),
            tx(100, day, category = "Food", paymentMethod = "TRANSFER"),
            tx(100, day, category = "Food"),
            tx(100, day, category = "Food"),
        )
        assertNull(buildShareCard(txs, ShareCardPeriod.MONTH, anchor, zoneId = zone))
        assertNotNull(
            buildShareCard(txs + tx(100, day, category = "Food"), ShareCardPeriod.MONTH, anchor, zoneId = zone),
        )
    }

    @Test
    fun deletedAndOutOfPeriodRowsDoNotCount() {
        val anchor = ms(2026, 1, 15)
        val txs = listOf(
            tx(100, ms(2026, 1, 3), isDeleted = true),
            tx(100, ms(2026, 1, 4), isDeleted = true),
            tx(100, ms(2026, 2, 3)), // next month
            tx(100, ms(2026, 1, 5)),
            tx(100, ms(2026, 1, 6)),
        )
        assertNull(buildShareCard(txs, ShareCardPeriod.MONTH, anchor, zoneId = zone))
    }

    @Test
    fun summaryTextMatchesTheJsLineShape() {
        val model = buildShareCard(
            sampleTxs(),
            ShareCardPeriod.MONTH,
            ms(2026, 1, 15),
            zoneId = zone,
        )!!
        assertEquals("January 2026", model.periodLabel)
        assertEquals("1 Jan 2026 – 31 Jan 2026", model.rangeLabel)
        val expected = """
            Kharcha · January 2026
            1 Jan 2026 – 31 Jan 2026
            Spent: ₹175 across 3 payments
            Income recorded: ₹0
            Transactions: 3

            Top categories:
            1. Food — ₹150 (85%)
            2. Transport — ₹25 (14%)

            Amounts are visible because stealth mode is off. Enable stealth mode to hide shared amounts.
            Only period totals and category totals are shared. No merchant names, notes, payment IDs, account details, or transaction history.
        """.trimIndent()
        assertEquals(expected, model.shareText)
    }

    @Test
    fun weekPeriodLabelAndRangeMatchTheJs() {
        val weekTxs = listOf(
            tx(10_000, ms(2026, 1, 5)),
            tx(5_000, ms(2026, 1, 6)),
            tx(2_500, ms(2026, 1, 7)),
        )
        val model = buildShareCard(
            weekTxs,
            ShareCardPeriod.WEEK,
            ms(2026, 1, 7),
            zoneId = zone,
        )!!
        assertEquals("Week of 5 Jan 2026", model.periodLabel)
        assertEquals("5 Jan 2026 – 11 Jan 2026", model.rangeLabel)
    }

    @Test
    fun yearPeriodLabelAndRangeMatchTheJs() {
        val yearTxs = listOf(
            tx(1_000, ms(2026, 1, 1)),
            tx(2_000, ms(2026, 6, 15)),
            tx(3_000, ms(2026, 12, 31)),
        )
        val model = buildShareCard(
            yearTxs,
            ShareCardPeriod.YEAR,
            ms(2026, 6, 15),
            zoneId = zone,
        )!!
        assertEquals("2026", model.periodLabel)
        assertEquals("1 Jan 2026 – 31 Dec 2026", model.rangeLabel)
    }

    @Test
    fun periodOptionsMatchTheJsShareStudioSet() {
        // The JS share studio (app/share-card.tsx PERIODS) has exactly one card
        // kind with three period options, in this order. There is no second kind
        // to port; this pins the full option surface.
        assertEquals(listOf("week", "month", "year"), ShareCardPeriod.entries.map { it.key })
        assertEquals(listOf("Week", "Month", "Year"), ShareCardPeriod.entries.map { it.label })
    }

    @Test
    fun realAmountsUseIndianDigitGrouping() {
        val anchor = ms(2026, 1, 15)
        val txs = listOf(
            tx(100_000, ms(2026, 1, 3)),
            tx(20_000, ms(2026, 1, 4)),
            tx(3_450, ms(2026, 1, 5)),
        )
        val model = buildShareCard(txs, ShareCardPeriod.MONTH, anchor, zoneId = zone)!!
        assertEquals("₹1,234.50", formatShareMoney(model.spentPaise, stealth = false))
        assertTrue(model.shareText.contains("Spent: ₹1,234.50 across 3 payments"))
    }

    @Test
    fun stealthMasksEveryMoneyFigureInModelAndText() {
        val model = buildShareCard(
            sampleTxs(),
            ShareCardPeriod.MONTH,
            ms(2026, 1, 15),
            stealth = true,
            zoneId = zone,
        )!!
        assertEquals(SHARE_CARD_STEALTH_MASK, formatShareMoney(model.spentPaise, stealth = true))
        assertEquals(SHARE_CARD_HIDDEN_AMOUNTS_NOTE, model.amountsNote)
        assertTrue(model.shareText.contains("Spent: •••• across 3 payments"))
        assertTrue(model.shareText.contains("Income recorded: ••••"))
        assertTrue(model.shareText.contains("1. Food — •••• (85%)"))
        assertFalse(model.shareText.contains("₹"))
        assertFalse(model.shareText.contains("150"))
    }

    @Test
    fun topCategoriesSortBySpendThenNameAndCapAtFour() {
        val anchor = ms(2026, 1, 15)
        val day = ms(2026, 1, 5)
        val txs = listOf(
            tx(100, day, category = "Alpha"),
            tx(300, day, category = "Beta"),
            tx(100, day, category = "Charlie"),
            tx(50, day, category = "Delta"),
            tx(50, day, category = "Echo"),
        )
        val model = buildShareCard(txs, ShareCardPeriod.MONTH, anchor, zoneId = zone)!!
        assertEquals(
            listOf("Beta", "Alpha", "Charlie", "Delta"),
            model.topCategories.map { it.category },
        )
    }

    @Test
    fun categorySharePercentIsFloored() {
        val anchor = ms(2026, 1, 15)
        val day = ms(2026, 1, 5)
        val txs = listOf(
            tx(101, day, category = "Food"),
            tx(100, day, category = "Transport"),
            tx(100, day, category = "Bills"),
        )
        val model = buildShareCard(txs, ShareCardPeriod.MONTH, anchor, zoneId = zone)!!
        // 101 of 301 is 33.55% -> 33, never rounded up.
        assertEquals(33L, model.topCategories.first { it.category == "Food" }.sharePctFloored)
    }

    @Test
    fun blankCategoryFoldsIntoOtherAndLongNamesCapAtSixty() {
        assertEquals("Other", cleanShareCategory("   "))
        assertEquals("Food Delivery", cleanShareCategory("  Food   Delivery "))
        assertEquals(60, cleanShareCategory("x".repeat(80)).length)
    }

    @Test
    fun shareEligibilityNeedsThreeSpendsAndPositiveTotal() {
        assertFalse(shareEligible(spentTxCount = 2, spentPaise = 100))
        assertFalse(shareEligible(spentTxCount = 3, spentPaise = 0))
        assertTrue(shareEligible(spentTxCount = 3, spentPaise = 1))
    }

    @Test
    fun footnoteAndEmptyCopySwitchWithStealth() {
        assertEquals(SHARE_CARD_REAL_AMOUNTS_FOOTNOTE, shareCardFootnote(stealth = false))
        assertEquals(SHARE_CARD_HIDDEN_AMOUNTS_FOOTNOTE, shareCardFootnote(stealth = true))
        assertEquals(SHARE_CARD_REAL_AMOUNTS_EMPTY_COPY, shareCardEmptyCopy(stealth = false))
        assertEquals(SHARE_CARD_HIDDEN_AMOUNTS_EMPTY_COPY, shareCardEmptyCopy(stealth = true))
        assertTrue(shareCardEmptyCopy(stealth = true).contains(SHARE_CARD_HIDDEN_AMOUNTS_COPY))
    }

    @Test
    fun pngFileNameIsPrefixTimestampAndExtension() {
        assertEquals("share-card-1700000000123.png", shareCardPngFileName(1_700_000_000_123))
        assertTrue(isShareCardPngName(shareCardPngFileName(1)))
        assertFalse(isShareCardPngName("share-card-abc.png"))
        assertFalse(isShareCardPngName("share-card--1.png"))
        assertFalse(isShareCardPngName("share-card-1.jpg"))
        assertFalse(isShareCardPngName("unrelated-1.png"))
    }

    @Test
    fun mimeTypeIsPngOnlyForOurCaptures() {
        assertEquals(SHARE_CARD_PNG_MIME, shareCardMimeType(shareCardPngFileName(42)))
        assertEquals("text/plain", shareCardMimeType("notes.txt"))
        assertEquals("text/plain", shareCardMimeType(null))
    }

    @Test
    fun stalePngsKeepNewestAndIgnoreForeignFiles() {
        val files = listOf(
            ShareCardPngFile("share-card-1.png", lastModifiedMs = 100),
            ShareCardPngFile("share-card-2.png", lastModifiedMs = 200),
            ShareCardPngFile("share-card-3.png", lastModifiedMs = 300),
            ShareCardPngFile("share-card-4.png", lastModifiedMs = 400),
            ShareCardPngFile("keep-me.txt", lastModifiedMs = 1),
        )
        assertEquals(
            listOf("share-card-2.png", "share-card-1.png"),
            shareCardStalePngs(files, keep = 2),
        )
        assertEquals(
            listOf("share-card-4.png", "share-card-3.png", "share-card-2.png", "share-card-1.png"),
            shareCardStalePngs(files, keep = 0),
        )
    }

    @Test
    fun stalePngsDeleteNothingUnderTheLimit() {
        val files = listOf(
            ShareCardPngFile("share-card-1.png", lastModifiedMs = 100),
            ShareCardPngFile("share-card-2.png", lastModifiedMs = 200),
        )
        assertTrue(shareCardStalePngs(files, keep = SHARE_CARD_PNG_KEEP).isEmpty())
        assertTrue(shareCardStalePngs(emptyList()).isEmpty())
    }

    @Test
    fun stalePngsTieBreakOnNameDescending() {
        val files = listOf(
            ShareCardPngFile("share-card-1.png", lastModifiedMs = 100),
            ShareCardPngFile("share-card-2.png", lastModifiedMs = 100),
        )
        assertEquals(listOf("share-card-1.png"), shareCardStalePngs(files, keep = 1))
    }
}
