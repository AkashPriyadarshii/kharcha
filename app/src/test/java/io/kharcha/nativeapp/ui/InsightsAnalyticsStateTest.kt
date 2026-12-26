package io.kharcha.nativeapp.ui

import io.kharcha.logic.CategoryBreakdown
import io.kharcha.logic.CategoryBreakdownRow
import io.kharcha.logic.Money
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InsightsAnalyticsStateTest {

    private val zone: ZoneId = ZoneId.of("Asia/Kolkata")

    private fun ms(year: Int, month: Int, day: Int, hour: Int = 10): Long =
        LocalDate.of(year, month, day).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun row(
        category: String,
        spend: Long,
        share: Long = 0,
        count: Int = 1,
        uncategorized: Boolean = false,
    ) = CategoryBreakdownRow(
        category = category,
        spendPaise = spend,
        sharePctFloored = share,
        txCount = count,
        isUncategorized = uncategorized,
    )

    private fun tx(
        id: Long,
        amount: Long,
        timestampMs: Long,
        category: String = "Food",
        merchant: String = "Shop",
        isIncome: Boolean = false,
        paymentMethod: String? = null,
        isDeleted: Boolean = false,
    ) = InsightsTx(
        id = id,
        merchant = merchant,
        category = category,
        amountPaise = amount,
        isIncome = isIncome,
        paymentMethod = paymentMethod,
        isDeleted = isDeleted,
        timestampMs = timestampMs,
    )

    @Test
    fun periodOptionsMirrorJsOrderAndDays() {
        assertEquals(
            listOf("Week", "Month", "Year"),
            InsightsPeriod.entries.map { it.label },
        )
        assertEquals(listOf(7, 30, 365), InsightsPeriod.entries.map { it.days })
    }

    @Test
    fun trailingWindowHasNoUpperBoundLikeJs() {
        val now = ms(2026, 12, 21)
        val window = trailingInsightsWindow(now, 30)
        assertEquals(now - 30L * 86_400_000L, window.startMs)
        assertEquals(Long.MAX_VALUE, window.endExclusiveMs)
    }

    @Test
    fun monthWindowStartsAtLocalMonthStartAndEndsAtNowPlusOne() {
        val now = ms(2026, 12, 21, hour = 15)
        val window = monthToDateInsightsWindow(now, zone)
        assertEquals(ms(2026, 12, 1, hour = 0), window.startMs)
        assertEquals(now + 1, window.endExclusiveMs)
    }

    @Test
    fun monthWindowIsCalendarBasedAcrossZones() {
        val now = LocalDate.of(2026, 3, 5).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val newYork = ZoneId.of("America/New_York")
        assertEquals(
            LocalDate.of(2026, 3, 1).atStartOfDay(newYork).toInstant().toEpochMilli(),
            monthToDateInsightsWindow(now, newYork).startMs,
        )
    }

    @Test
    fun labelsMirrorJsFormats() {
        val now = ms(2026, 12, 21)
        assertEquals("December 2026", insightsMonthLabel(now, zone))
        assertEquals("10 Nov – 10 Dec 2026", insightsWindowRange(ms(2026, 11, 10), ms(2026, 12, 10), zone))
        assertEquals(
            "28 Dec 2025 – 5 Jan 2026",
            insightsWindowRange(ms(2025, 12, 28), ms(2026, 1, 5), zone),
        )
        assertEquals(
            "Last 30 days · 21 Nov – 21 Dec 2026",
            insightsTrailingLabel(InsightsPeriod.MONTH, now, zone),
        )
    }

    @Test
    fun detailDateUsesDmyDefault() {
        assertEquals("05/01/2026", insightsDetailDate(ms(2026, 1, 5), zone))
    }

    @Test
    fun flooredShareNeverRoundsUp() {
        assertEquals(33L, flooredSharePct(1, 3))
        assertEquals(66L, flooredSharePct(2, 3))
        assertEquals(50L, flooredSharePct(5, 10))
        assertEquals(0L, flooredSharePct(1, 200))
        assertEquals(0L, flooredSharePct(10, 0))
        assertEquals(0L, flooredSharePct(-10, 100))
    }

    @Test
    fun roundedShareMatchesJsMathRound() {
        assertEquals(17L, roundedSharePct(1, 6))
        assertEquals(13L, roundedSharePct(1, 8))
        assertEquals(0L, roundedSharePct(1, 0))
    }

    @Test
    fun sharePctLabelNeverRoundsNonzeroSpendToZero() {
        assertEquals("<1%", insightsSharePctLabel(0L, 8_900L))
        assertEquals("0%", insightsSharePctLabel(0L, 0L))
        assertEquals("1%", insightsSharePctLabel(1L, 12_000L))
        assertEquals("100%", insightsSharePctLabel(100L, 50_000L))
    }

    @Test
    fun categoryLabelFlagsTheUncategorisedBucket() {
        assertEquals("Uncategorised", insightsCategoryLabel("Other"))
        assertEquals("Uncategorised", insightsCategoryLabel("  "))
        assertEquals("Uncategorised", insightsCategoryLabel("Food", isUncategorized = true))
        assertEquals("Food", insightsCategoryLabel(" Food "))
    }

    @Test
    fun donutFoldsBeyondTopFourIntoOther() {
        val rows = listOf(
            row("A", 500), row("B", 400), row("C", 300), row("D", 200), row("E", 100),
        )
        val display = donutDisplayRows(rows)
        assertEquals(5, display.size)
        assertEquals(listOf("A", "B", "C", "D", "Other"), display.map { it.category })
        assertEquals(100L, display.last().spendPaise)
    }

    @Test
    fun donutKeepsTheJsDuplicateOtherQuirk() {
        // JS appends the folded Other row even when a real Other row is in the top 4.
        val rows = listOf(
            row("Other", 500), row("B", 400), row("C", 300), row("D", 200), row("E", 100),
        )
        val display = donutDisplayRows(rows)
        assertEquals(5, display.size)
        assertEquals(2, display.count { it.category == "Other" })
    }

    @Test
    fun donutShortListPassesThrough() {
        val rows = listOf(row("A", 500), row("B", 400))
        assertEquals(rows, donutDisplayRows(rows))
    }

    @Test
    fun donutColorsAreStableAcrossRowOrder() {
        val palette = listOf("#22C58B", "#60A5FA", "#FBBF24", "#FB7185")
        val rows = listOf(row("Food", 500), row("Transport", 400), row("Pets", 300))
        val forward = buildInsightsDonut(rows, 1200, palette)
        val reversed = buildInsightsDonut(rows.reversed(), 1200, palette)
        val colors = forward.rows.associate { it.category to it.color }
        assertEquals(colors, reversed.rows.associate { it.category to it.color })
        assertEquals(500L, forward.rows.first().amountPaise)
        assertEquals(42L, forward.rows.first().pct) // Math.round(41.66)
    }

    @Test
    fun whereItWentFoldsRemainderWithRecomputedFlooredShare() {
        val rows = listOf(
            row("A", 1000), row("B", 900), row("C", 800), row("D", 700), row("E", 600),
            row("F", 500), row("G", 400), row("H", 300),
        )
        val where = buildWhereItWent(CategoryBreakdown(rows, 5200))
        assertEquals(7, where.rows.size)
        assertEquals(listOf("A", "B", "C", "D", "E", "F"), where.rows.take(6).map { it.key })
        val aggregate = where.rows.last()
        assertEquals(INSIGHTS_AGGREGATE_KEY, aggregate.key)
        assertTrue(aggregate.isAggregate)
        assertEquals(700L, aggregate.spendPaise)
        assertEquals(13L, aggregate.sharePct) // floor(700 * 100 / 5200)
        assertEquals(listOf("G", "H"), aggregate.categories)
    }

    @Test
    fun whereItWentReservesUncategorisedRowPastTopSix() {
        val rows = listOf(
            row("A", 1000), row("B", 900), row("C", 800), row("D", 700), row("E", 600),
            row("F", 500), row("G", 400), row("Other", 300, uncategorized = true),
        )
        val where = buildWhereItWent(CategoryBreakdown(rows, 5200))
        assertEquals(8, where.rows.size)
        val uncategorised = where.rows[6]
        assertEquals("Uncategorised", uncategorised.label)
        assertEquals(listOf("Other"), uncategorised.categories)
        val aggregate = where.rows[7]
        assertEquals(400L, aggregate.spendPaise) // Other is never double-counted
        assertEquals(listOf("G"), aggregate.categories)
    }

    @Test
    fun whereItWentCapsShareAt100() {
        val where = buildWhereItWent(CategoryBreakdown(listOf(row("A", 100, share = 150)), 100))
        assertEquals(100L, where.rows.single().sharePct)
    }

    @Test
    fun whereItWentIsEmptyWithoutSpend() {
        val where = buildWhereItWent(CategoryBreakdown(emptyList(), 0))
        assertTrue(where.rows.isEmpty())
        assertEquals(0L, where.totalPaise)
    }

    @Test
    fun categoryDetailSortsNewestFirstAndSums() {
        val map = mapOf(
            "Food" to listOf(
                InsightsDetailTx(1, "A", "Food", 100, 1_000),
                InsightsDetailTx(2, "B", "Food", 200, 3_000),
                InsightsDetailTx(2, "C", "Food", 50, 3_000),
            ),
        )
        val detail = buildCategoryDetail("Food", listOf("Food"), map, periodTotalPaise = 1_000)
        assertEquals(listOf(2L, 2L, 1L), detail.rows.map { it.id })
        assertEquals(350L, detail.totalPaise)
        assertEquals(3, detail.totalCount)
        assertEquals(35L, detail.sharePctFloored)
        assertFalse(detail.hasMore)
    }

    @Test
    fun categoryDetailCapsRowsAndFlagsMore() {
        val rows = (1..5).map { InsightsDetailTx(it.toLong(), "M$it", "Food", 100, it.toLong() * 10) }
        val detail = buildCategoryDetail("Food", listOf("Food"), mapOf("Food" to rows), 500, maxRows = 2)
        assertEquals(2, detail.rows.size)
        assertEquals(5, detail.totalCount)
        assertTrue(detail.hasMore)
        assertEquals(500L, detail.totalPaise)
        assertEquals(100L, detail.sharePctFloored)
    }

    @Test
    fun breakdownReusesSharedCountingRules() {
        val window = monthToDateInsightsWindow(ms(2026, 12, 21), zone)
        val txs = listOf(
            tx(1, 100, ms(2026, 12, 2)),
            tx(2, 200, ms(2026, 12, 3)),
            tx(3, 300, ms(2026, 12, 4), category = "Transport"),
            tx(4, 500, ms(2026, 12, 4), category = "Transfer"),
            tx(5, 700, ms(2026, 12, 5), isIncome = true),
            tx(6, 100, ms(2026, 12, 6), isDeleted = true),
            tx(7, 100, ms(2026, 11, 30)),
            tx(8, 100, ms(2027, 1, 2)),
        )
        val breakdown = insightsBreakdown(txs, window)
        assertEquals(600L, breakdown.totalPaise)
        assertEquals(listOf("Food", "Transport"), breakdown.rows.map { it.category })

        val map = insightsDetailMap(txs, window)
        assertEquals(setOf("Food", "Transport"), map.keys)
        assertEquals(listOf(1L, 2L), map.getValue("Food").map { it.id })
        assertEquals(listOf(3L), map.getValue("Transport").map { it.id })
        assertEquals(
            breakdown.rows.associate { it.category to it.txCount },
            map.mapValues { it.value.size },
        )
    }

    @Test
    fun detailRowLabelPrefersMerchantAndFlagsUncategorised() {
        assertEquals("Cafe", insightsDetailPrimaryLabel(" Cafe ", "Food"))
        assertEquals("Food", insightsDetailPrimaryLabel("  ", "Food"))
        assertEquals("Uncategorised", insightsDetailPrimaryLabel("", "Other"))
    }

    @Test
    fun stealthMasksEveryMoneyFigure() {
        assertEquals(INSIGHTS_STEALTH_MASK, formatInsightsMoney(12_345, stealth = true))
        assertEquals(Money.formatPaise(12_345), formatInsightsMoney(12_345, stealth = false))
        assertEquals("hidden amount", formatInsightsAmountLabel(12_345, stealth = true))
        assertEquals(Money.formatPaise(12_345), formatInsightsAmountLabel(12_345, stealth = false))
    }

    // ---- Group-by / top merchants / trend ----

    private fun monthWindow(): InsightsWindow = monthToDateInsightsWindow(ms(2026, 12, 21), zone)

    @Test
    fun groupByCategoryReusesBreakdownBuckets() {
        val txs = listOf(
            tx(1, 100, ms(2026, 12, 2), category = "Food"),
            tx(2, 300, ms(2026, 12, 3), category = "Transport"),
            tx(3, 50, ms(2026, 12, 4), category = ""),
            tx(4, 999, ms(2026, 12, 5), isIncome = true),
            tx(5, 999, ms(2026, 12, 6), category = "Transfer"),
        )
        val grouped = buildGroupedSpend(txs, monthWindow(), InsightsGroupBy.CATEGORY)
        assertEquals(450L, grouped.totalPaise)
        assertEquals(listOf("Transport", "Food", "Uncategorised"), grouped.rows.map { it.label })
        assertEquals(listOf(66L, 22L, 11L), grouped.rows.map { it.sharePctFloored })
        assertEquals(InsightsGroupBy.CATEGORY, grouped.groupBy)
    }

    @Test
    fun groupByMerchantRanksBySpendTrimsAndLabelsUnknown() {
        val txs = listOf(
            tx(1, 200, ms(2026, 12, 2), merchant = " Cafe "),
            tx(2, 100, ms(2026, 12, 3), merchant = "Cafe"),
            tx(3, 500, ms(2026, 12, 4), merchant = "Shop"),
            tx(4, 50, ms(2026, 12, 5), merchant = "  "),
        )
        val grouped = buildGroupedSpend(txs, monthWindow(), InsightsGroupBy.MERCHANT)
        assertEquals(850L, grouped.totalPaise)
        assertEquals(listOf("Shop", "Cafe", INSIGHTS_UNKNOWN_MERCHANT), grouped.rows.map { it.label })
        assertEquals(listOf(58L, 35L, 5L), grouped.rows.map { it.sharePctFloored })
        assertEquals(2, grouped.rows[1].txCount)
    }

    @Test
    fun groupByDayBucketsByLocalDate() {
        val txs = listOf(
            tx(1, 100, ms(2026, 12, 2), merchant = "A"),
            tx(2, 50, ms(2026, 12, 2, hour = 18), merchant = "B"),
            tx(3, 25, ms(2026, 12, 3), merchant = "C"),
        )
        val grouped = buildGroupedSpend(txs, monthWindow(), InsightsGroupBy.DAY)
        assertEquals(listOf("2026-12-02", "2026-12-03"), grouped.rows.map { it.key })
        assertEquals(listOf("2 Dec", "3 Dec"), grouped.rows.map { it.label })
        assertEquals(listOf(150L, 25L), grouped.rows.map { it.spendPaise })
        assertEquals(listOf(85L, 14L), grouped.rows.map { it.sharePctFloored })
    }

    @Test
    fun groupingCapFoldsRemainderIntoEverythingElse() {
        val txs = listOf(
            tx(1, 50, ms(2026, 12, 2), merchant = "A"),
            tx(2, 40, ms(2026, 12, 3), merchant = "B"),
            tx(3, 30, ms(2026, 12, 4), merchant = "C"),
            tx(4, 20, ms(2026, 12, 5), merchant = "D"),
            tx(5, 10, ms(2026, 12, 6), merchant = "E"),
        )
        val grouped = buildGroupedSpend(txs, monthWindow(), InsightsGroupBy.MERCHANT, topCount = 3)
        assertEquals(4, grouped.rows.size)
        assertEquals(listOf("A", "B", "C"), grouped.rows.take(3).map { it.label })
        val aggregate = grouped.rows.last()
        assertTrue(aggregate.isAggregate)
        assertEquals(INSIGHTS_GROUP_AGGREGATE_KEY, aggregate.key)
        assertEquals("Everything else", aggregate.label)
        assertEquals(30L, aggregate.spendPaise)
        assertEquals(20L, aggregate.sharePctFloored) // floor(30 * 100 / 150)
        assertEquals(2, aggregate.txCount)
    }

    @Test
    fun groupingExcludesRowsTheBreakdownRejects() {
        val window = monthWindow()
        val txs = listOf(
            tx(1, 100, ms(2026, 12, 2)),
            tx(2, 100, ms(2026, 11, 30)), // before month
            tx(3, 100, ms(2026, 12, 3), isDeleted = true),
            tx(4, 100, ms(2026, 12, 4), paymentMethod = "TRANSFER"),
            tx(5, 100, ms(2026, 12, 5), isIncome = true),
        )
        val grouped = buildGroupedSpend(txs, window, InsightsGroupBy.MERCHANT)
        assertEquals(100L, grouped.totalPaise)
        assertEquals(1, grouped.rows.single().txCount)
    }

    @Test
    fun topMerchantsTakesCapWithoutAggregateRow() {
        val txs = (1..6).map { index ->
            tx(index.toLong(), index * 100L, ms(2026, 12, index), merchant = "M$index")
        }
        val top = buildTopMerchants(txs, monthWindow())
        assertEquals(INSIGHTS_MERCHANT_TOP_COUNT, top.size)
        assertEquals(listOf("M6", "M5", "M4", "M3", "M2"), top.map { it.label })
        assertTrue(top.none { it.isAggregate })
    }

    @Test
    fun trendBucketsDailySpendAndFillsZeroDays() {
        val from = ms(2026, 12, 1, hour = 0)
        val to = ms(2026, 12, 4, hour = 0)
        val txs = listOf(
            tx(1, 100, ms(2026, 12, 1)),
            tx(2, 50, ms(2026, 12, 3)),
        )
        val trend = buildSpendTrend(txs, from, to, zone)
        assertEquals(3, trend.size)
        assertEquals(listOf("1 Dec", "2 Dec", "3 Dec"), trend.map { it.label })
        assertEquals(listOf(100L, 0L, 50L), trend.map { it.spendPaise })
        assertEquals(from, trend.first().dayStartMs)
    }

    @Test
    fun trendExcludesUncountedRows() {
        val from = ms(2026, 12, 1, hour = 0)
        val to = ms(2026, 12, 2, hour = 0)
        val txs = listOf(
            tx(1, 100, ms(2026, 12, 1)),
            tx(2, 100, ms(2026, 12, 1), isIncome = true),
            tx(3, 100, ms(2026, 12, 1), category = "Transfer"),
            tx(4, 100, ms(2026, 12, 1), isDeleted = true),
            tx(5, 100, ms(2026, 11, 30, hour = 23)), // before window
        )
        val trend = buildSpendTrend(txs, from, to, zone)
        assertEquals(listOf(100L), trend.map { it.spendPaise })
    }

    @Test
    fun trendIsEmptyForInvalidRange() {
        val txs = listOf(tx(1, 100, ms(2026, 12, 1)))
        assertTrue(buildSpendTrend(txs, ms(2026, 12, 2), ms(2026, 12, 1), zone).isEmpty())
        assertTrue(buildSpendTrend(txs, ms(2026, 12, 1), ms(2026, 12, 1), zone).isEmpty())
    }

    @Test
    fun trendStaysSparseBeyondTheDayCap() {
        // ~17 months > MAX_TREND_DAYS: only days with spend survive.
        val from = ms(2024, 1, 1, hour = 0)
        val to = ms(2025, 6, 1, hour = 0)
        val txs = listOf(tx(1, 100, ms(2024, 6, 1)))
        val trend = buildSpendTrend(txs, from, to, zone)
        assertEquals(1, trend.size)
        assertEquals(100L, trend.single().spendPaise)
    }

    // ---- Long-boundary saturation (PORTING_RULES §4c) ----

    @Test
    fun donutFoldSaturatesSpendInsteadOfWrapping() {
        val rows = listOf(
            row("A", 1), row("B", 1), row("C", 1), row("D", 1),
            row("E", Long.MAX_VALUE), row("F", 1),
        )
        assertEquals(Long.MAX_VALUE, donutDisplayRows(rows).last().spendPaise)
    }

    @Test
    fun donutFoldSaturatesCountAtIntMax() {
        val rows = listOf(
            row("A", 1), row("B", 1), row("C", 1), row("D", 1),
            row("E", 1, count = Int.MAX_VALUE), row("F", 1, count = 1),
        )
        assertEquals(Int.MAX_VALUE, donutDisplayRows(rows).last().txCount)
    }

    @Test
    fun whereItWentAggregateSaturatesInsteadOfWrapping() {
        val rows = (1..6).map { row("T$it", 1) } + listOf(
            row("E", Long.MAX_VALUE), row("F", 1),
        )
        val where = buildWhereItWent(CategoryBreakdown(rows, Long.MAX_VALUE))
        val aggregate = where.rows.last()
        assertTrue(aggregate.isAggregate)
        assertEquals(Long.MAX_VALUE, aggregate.spendPaise)
    }

    @Test
    fun categoryDetailTotalSaturatesInsteadOfWrapping() {
        val map = mapOf(
            "Food" to listOf(
                InsightsDetailTx(1, "A", "Food", Long.MAX_VALUE, 2_000),
                InsightsDetailTx(2, "B", "Food", 1, 1_000),
            ),
        )
        val detail = buildCategoryDetail("Food", listOf("Food"), map, periodTotalPaise = Long.MAX_VALUE)
        assertEquals(Long.MAX_VALUE, detail.totalPaise)
    }

    @Test
    fun groupedSpendAccumulatorsSaturateInsteadOfWrapping() {
        // MAX_SAFE is the largest amount Breakdown accepts; 1025 of them overflow Long.
        val amount = 9_007_199_254_740_991L
        val txs = (1..1025).map { index -> tx(index.toLong(), amount, ms(2026, 12, 2), merchant = "Shop") }
        val grouped = buildGroupedSpend(txs, monthWindow(), InsightsGroupBy.MERCHANT)
        assertEquals(Long.MAX_VALUE, grouped.totalPaise)
        assertEquals(Long.MAX_VALUE, grouped.rows.single().spendPaise)
    }

    @Test
    fun trendDayBucketSaturatesInsteadOfWrapping() {
        val amount = 9_007_199_254_740_991L
        val from = ms(2026, 12, 1, hour = 0)
        val to = ms(2026, 12, 2, hour = 0)
        val txs = (1..1025).map { index -> tx(index.toLong(), amount, ms(2026, 12, 1)) }
        val trend = buildSpendTrend(txs, from, to, zone)
        assertEquals(Long.MAX_VALUE, trend.single().spendPaise)
    }
}
