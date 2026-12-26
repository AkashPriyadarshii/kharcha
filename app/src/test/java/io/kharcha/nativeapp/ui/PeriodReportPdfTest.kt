package io.kharcha.nativeapp.ui

import io.kharcha.logic.PeriodKind
import io.kharcha.logic.PeriodReviewEntry
import io.kharcha.logic.PeriodReviewResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class PeriodReportPdfTest {

    private val utc: ZoneOffset = ZoneOffset.UTC

    private fun ms(date: String): Long =
        LocalDate.parse(date).atStartOfDay(utc).toInstant().toEpochMilli()

    private fun tx(
        timestampMs: Long,
        merchant: String,
        amountPaise: Long,
        category: String = "Food",
        income: Boolean = false,
        deleted: Boolean = false,
        method: String? = null,
    ): ReportTransaction = ReportTransaction(
        timestampMs = timestampMs,
        merchant = merchant,
        category = category,
        isIncome = income,
        amountPaise = amountPaise,
        paymentMethod = method,
        isDeleted = deleted,
    )

    private fun review(
        startMs: Long,
        endMs: Long,
        spentPaise: Long = 0L,
        incomePaise: Long = 0L,
        count: Int = 0,
        entries: List<PeriodReviewEntry> = emptyList(),
        spentDeltaPct: Long? = null,
    ): PeriodReviewResult = PeriodReviewResult(
        startMs = startMs,
        endMs = endMs,
        prevStartMs = startMs,
        prevEndMs = startMs,
        spentPaise = spentPaise,
        incomePaise = incomePaise,
        count = count,
        entries = entries,
        spentDeltaPct = spentDeltaPct,
    )

    @Test
    fun fileNameUsesThePeriodSlug() {
        assertEquals(
            "kharcha-report-2026-12.pdf",
            periodReportFileName(PeriodKind.MONTH, ms("2026-12-01"), utc),
        )
        assertEquals(
            "kharcha-report-2026.pdf",
            periodReportFileName(PeriodKind.YEAR, ms("2026-01-01"), utc),
        )
        // Mon 5 Jan 2026 is ISO week 2 (week 1 starts 29 Dec 2025).
        assertEquals(
            "kharcha-report-2026-W02.pdf",
            periodReportFileName(PeriodKind.WEEK, ms("2026-01-05"), utc),
        )
    }

    @Test
    fun rowsKeepOnlyThePeriodAndSkipDeletedTransfersAndNonPositiveAmounts() {
        val start = ms("2026-12-01")
        val end = ms("2027-01-01")
        val rows = listOf(
            tx(start, "A", 100),
            tx(end - 1, "B", 100),
            tx(end, "C", 100),
            tx(start - 1, "D", 100),
            tx(start, "E", 100, deleted = true),
            tx(start, "F", 100, category = "Transfer"),
            tx(start, "G", 100, method = "TRANSFER"),
            tx(start, "H", 0),
            tx(start, "I", -5),
            tx(start, "J", 200, income = true),
        )

        assertEquals(
            listOf("A", "J", "B"),
            reportRowsForPeriod(rows, start, end).map { it.merchant },
        )
    }

    @Test
    fun topMerchantsSumSpendOnlySortAndTruncate() {
        val rows = listOf(
            tx(1, "Swiggy", 300),
            tx(2, "Swiggy ", 200),
            tx(3, "Amazon", 400),
            tx(4, "Pay", 1_000, income = true),
            tx(5, "", 50),
        )

        val merchants = reportTopMerchants(rows, totalSpentPaise = 950, max = 2)

        assertEquals(listOf("Swiggy", "Amazon"), merchants.map { it.merchant })
        assertEquals(500L, merchants[0].spentPaise)
        assertEquals(53L, merchants[0].sharePct)
        assertEquals(42L, merchants[1].sharePct)
    }

    @Test
    fun categoryLinesDropZeroSpendAndSortByAmount() {
        val entries = listOf(
            PeriodReviewEntry("Food", 300, 10),
            PeriodReviewEntry("Transport", 100, -5),
            PeriodReviewEntry("Old", 0, -20),
        )

        val lines = reportCategoryLines(entries, totalSpentPaise = 400)

        assertEquals(listOf("Food", "Transport"), lines.map { it.category })
        assertEquals(listOf(75L, 25L), lines.map { it.sharePct })
    }

    @Test
    fun sharePercentRoundsLikeJsMathRound() {
        assertEquals(33L, sharePercent(1, 3))
        assertEquals(67L, sharePercent(2, 3))
        assertEquals(50L, sharePercent(1, 2))
        assertEquals(0L, sharePercent(10, 0))
    }

    @Test
    fun transactionLinesSortAndFallBackForBlankMerchants() {
        val rows = listOf(
            tx(ms("2026-01-06"), "B", 200),
            tx(ms("2026-01-05"), "", 100),
        )

        val lines = reportTransactionLines(rows, utc)

        assertEquals(listOf("5 Jan", "6 Jan"), lines.map { it.dateLabel })
        assertEquals("Unknown", lines[0].merchant)
        assertEquals("B", lines[1].merchant)
    }

    @Test
    fun stealthMasksEveryMoneyFigureInTheReport() {
        val start = ms("2026-12-01")
        val end = ms("2027-01-01")
        val result = review(
            startMs = start,
            endMs = end,
            spentPaise = 500,
            incomePaise = 1_000,
            count = 3,
            entries = listOf(PeriodReviewEntry("Food", 500, 100)),
            spentDeltaPct = 10,
        )
        val report = buildPeriodReport(
            review = result,
            rows = listOf(tx(start + 1_000, "Swiggy", 500)),
            period = PeriodKind.MONTH,
            generatedAtMs = ms("2026-12-22"),
            stealth = true,
            zoneId = utc,
        )

        assertEquals("December 2026", report.periodLabel)
        assertEquals("kharcha-report-2026-12.pdf", report.fileName)
        assertEquals(PERIOD_REPORT_STEALTH_MASK, report.summary.spentLabel)
        assertEquals(PERIOD_REPORT_STEALTH_MASK, report.summary.incomeLabel)
        assertTrue(reportLines(report).none { it.right.contains("₹") })
    }

    @Test
    fun sectionsAppearInTheRequiredOrder() {
        val start = ms("2026-12-01")
        val end = ms("2027-01-01")
        val report = buildPeriodReport(
            review = review(
                startMs = start,
                endMs = end,
                spentPaise = 500,
                count = 2,
                entries = listOf(PeriodReviewEntry("Food", 300, 0)),
            ),
            rows = listOf(tx(start + 1_000, "Swiggy", 300), tx(start + 2_000, "Uber", 200)),
            period = PeriodKind.MONTH,
            generatedAtMs = ms("2026-12-22"),
            zoneId = utc,
        )

        val lines = reportLines(report)
        val summary = lines.indexOfFirst { it.left == "Summary" }
        val categories = lines.indexOfFirst { it.left == "By category" }
        val merchants = lines.indexOfFirst { it.left == "Top merchants" }
        val transactions = lines.indexOfFirst { it.left.startsWith("Transactions (") }

        assertEquals("Kharcha", lines.first().left)
        assertTrue(summary >= 0 && summary < categories)
        assertTrue(categories < merchants)
        assertTrue(merchants < transactions)
    }

    @Test
    fun emptyPeriodRendersAClearEmptyStateOnOnePage() {
        val start = ms("2026-12-01")
        val end = ms("2027-01-01")
        val report = buildPeriodReport(
            review = review(start, end),
            rows = emptyList(),
            period = PeriodKind.MONTH,
            generatedAtMs = ms("2026-12-22"),
            zoneId = utc,
        )

        val lines = reportLines(report)

        assertTrue(report.empty)
        assertTrue(lines.any { it.left == "No transactions in this period." })
        assertFalse(lines.any { it.left == "By category" })
        assertEquals(1, paginateReport(lines).size)
    }

    @Test
    fun longRowsWrapAndKeepTheAmountOnTheFirstLine() {
        val line = ReportLine(
            left = "${"A".repeat(30)} ${"B".repeat(30)} ${"C".repeat(30)}",
            right = "₹900",
            style = ReportLineStyle.ROW,
        )

        val wrapped = wrapReportLine(line, maxLeftChars = 40)

        assertTrue(wrapped.size > 1)
        assertTrue(wrapped.all { it.left.length <= 40 })
        assertEquals("₹900", wrapped.first().right)
        assertTrue(wrapped.drop(1).all { it.right.isEmpty() })
        assertEquals(line.left, wrapped.joinToString(" ") { it.left })

        val section = ReportLine("A section header that is long", style = ReportLineStyle.SECTION)
        assertEquals(listOf(section), wrapReportLine(section, maxLeftChars = 5))
    }

    @Test
    fun paginationKeepsEveryLineOnceAndRespectsPageHeights() {
        val lines = List(200) { index ->
            ReportLine("row $index", "right $index", ReportLineStyle.ROW)
        }
        val spec = PdfPageSpec()

        val pages = paginateReport(lines, spec)

        assertTrue(pages.size > 1)
        assertEquals(lines, pages.flatten())
        pages.forEachIndexed { index, page ->
            val capacity =
                if (index == 0) spec.firstPageContentHeight else spec.continuationContentHeight
            assertTrue(page.sumOf { it.height.toDouble() } <= capacity.toDouble())
        }
        assertEquals(listOf(emptyList<ReportLine>()), paginateReport(emptyList()))
    }

    @Test
    fun footerCountsPagesFromOne() {
        assertEquals("Page 1 of 3", pageFooterLabel(0, 3))
        assertEquals("Page 3 of 3", pageFooterLabel(2, 3))
    }
}
