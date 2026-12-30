package io.kharcha.nativeapp.screenshot

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.data.BudgetKind
import io.kharcha.data.BudgetRow
import io.kharcha.logic.CategoryColors
import io.kharcha.logic.PeriodSeriesEntry
import io.kharcha.nativeapp.ui.icons.CategoryRingPalette
import io.kharcha.nativeapp.ui.InsightsAnalytics
import io.kharcha.nativeapp.ui.InsightsCardTx
import io.kharcha.nativeapp.ui.InsightsDetailTx
import io.kharcha.nativeapp.ui.InsightsDonut
import io.kharcha.nativeapp.ui.InsightsDonutRow
import io.kharcha.nativeapp.ui.InsightsGroupBy
import io.kharcha.nativeapp.ui.InsightsGroupRow
import io.kharcha.nativeapp.ui.InsightsGrouped
import io.kharcha.nativeapp.ui.InsightsPeriod
import io.kharcha.nativeapp.ui.InsightsScreen
import io.kharcha.nativeapp.ui.InsightsTrendPoint
import io.kharcha.nativeapp.ui.InsightsUiState
import io.kharcha.nativeapp.ui.InsightsWhereItWent
import io.kharcha.nativeapp.ui.InsightsWhereRow
import java.util.TimeZone
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Insights visual contracts: populated dashboard, honest empty state, load error and a
 * worst-case year view (long merchant names, lakh-scale totals, eight-month history).
 * Fixed data only: the screen's clock is injected as [nowMs], never read from the wall
 * clock, and the JVM default zone is pinned so derived date labels record identically
 * everywhere.
 * Record: gradlew.bat recordRoborazziDebug --tests "*InsightsScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class InsightsScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var originalZone: TimeZone

    /** 24 Dec 2026, 10:00 IST - the fixed anchor every derived card reads. */
    private val nowMs = 1_798_086_600_000L

    private val cardTxs = listOf(
        InsightsCardTx(
            id = 1, merchant = "Swiggy", category = "Food", amountPaise = 34_900L,
            isIncome = false, paymentMethod = "UPI", isDeleted = false,
            timestampMs = 1_797_984_000_000L, bankName = "HDFC", accountMask = "1234",
            balancePaise = 1_842_075L,
        ),
        InsightsCardTx(
            id = 2, merchant = "Amazon", category = "Shopping", amountPaise = 129_900L,
            isIncome = false, paymentMethod = "UPI", isDeleted = false,
            timestampMs = 1_797_724_800_000L, bankName = "ICICI", accountMask = "8830",
            balancePaise = 4_231_500L,
        ),
        InsightsCardTx(
            id = 3, merchant = "Salary", category = "Income", amountPaise = 4_500_000L,
            isIncome = true, paymentMethod = "NEFT", isDeleted = false,
            timestampMs = 1_796_169_600_000L, bankName = "HDFC", accountMask = "1234",
            balancePaise = 9_245_800L,
        ),
        InsightsCardTx(
            id = 4, merchant = "Metro Card", category = "Transport", amountPaise = 8_900L,
            isIncome = false, paymentMethod = "UPI", isDeleted = false,
            timestampMs = 1_797_292_800_000L, bankName = "HDFC", accountMask = "1234",
            balancePaise = 1_806_275L,
        ),
        InsightsCardTx(
            id = 5, merchant = "Zomato", category = "Food", amountPaise = 24_900L,
            isIncome = false, paymentMethod = "UPI", isDeleted = false,
            timestampMs = 1_797_892_800_000L, bankName = "HDFC", accountMask = "1234",
            balancePaise = 1_817_175L,
        ),
        InsightsCardTx(
            id = 6, merchant = "BigBasket", category = "Food", amountPaise = 184_500L,
            isIncome = false, paymentMethod = "UPI", isDeleted = false,
            timestampMs = 1_796_428_800_000L, bankName = "HDFC", accountMask = "1234",
            balancePaise = 1_842_075L,
        ),
        InsightsCardTx(
            id = 7, merchant = "Uber", category = "Transport", amountPaise = 17_600L,
            isIncome = false, paymentMethod = "UPI", isDeleted = false,
            timestampMs = 1_796_169_600_000L, bankName = "HDFC", accountMask = "1234",
            balancePaise = 1_824_475L,
        ),
        InsightsCardTx(
            id = 8, merchant = "BESCOM", category = "Bills", amountPaise = 124_500L,
            isIncome = false, paymentMethod = "UPI", isDeleted = false,
            timestampMs = 1_796_860_800_000L, bankName = "HDFC", accountMask = "1234",
            balancePaise = 1_717_575L,
        ),
    )

    private val series = listOf(
        PeriodSeriesEntry(
            key = "2026-10", label = "Oct", spendPaise = 412_000L, incomePaise = 4_500_000L,
            countedRows = 26, complete = true,
        ),
        PeriodSeriesEntry(
            key = "2026-11", label = "Nov", spendPaise = 472_000L, incomePaise = 4_500_000L,
            countedRows = 31, complete = true,
        ),
        PeriodSeriesEntry(
            key = "2026-12", label = "Dec", spendPaise = 525_200L, incomePaise = 4_500_000L,
            countedRows = 8, complete = false,
        ),
    )

    private val donutRows = listOf(
        InsightsDonutRow(category = "Food", amountPaise = 244_300L, pct = 47L, color = CategoryColors.getCategoryColor("Food", CategoryRingPalette)),
        InsightsDonutRow(category = "Shopping", amountPaise = 129_900L, pct = 25L, color = CategoryColors.getCategoryColor("Shopping", CategoryRingPalette)),
        InsightsDonutRow(category = "Bills", amountPaise = 124_500L, pct = 24L, color = CategoryColors.getCategoryColor("Bills", CategoryRingPalette)),
        InsightsDonutRow(category = "Transport", amountPaise = 26_500L, pct = 5L, color = CategoryColors.getCategoryColor("Transport", CategoryRingPalette)),
    )

    private val whereRows = listOf(
        InsightsWhereRow(
            key = "Food", label = "Food", spendPaise = 244_300L, sharePct = 46L,
            txCount = 3, categories = listOf("Food"),
        ),
        InsightsWhereRow(
            key = "Shopping", label = "Shopping", spendPaise = 129_900L, sharePct = 24L,
            txCount = 1, categories = listOf("Shopping"),
        ),
        InsightsWhereRow(
            key = "Bills", label = "Bills", spendPaise = 124_500L, sharePct = 23L,
            txCount = 1, categories = listOf("Bills"),
        ),
        InsightsWhereRow(
            key = "Transport", label = "Transport", spendPaise = 26_500L, sharePct = 5L,
            txCount = 2, categories = listOf("Transport"),
        ),
    )

    private val grouped = InsightsGrouped(
        groupBy = InsightsGroupBy.CATEGORY,
        rows = listOf(
            InsightsGroupRow(
                key = "Food", label = "Food", spendPaise = 244_300L,
                sharePctFloored = 46L, txCount = 3,
            ),
            InsightsGroupRow(
                key = "Shopping", label = "Shopping", spendPaise = 129_900L,
                sharePctFloored = 24L, txCount = 1,
            ),
            InsightsGroupRow(
                key = "Bills", label = "Bills", spendPaise = 124_500L,
                sharePctFloored = 23L, txCount = 1,
            ),
            InsightsGroupRow(
                key = "Transport", label = "Transport", spendPaise = 26_500L,
                sharePctFloored = 5L, txCount = 2,
            ),
        ),
        totalPaise = 525_200L,
    )

    private val topMerchants = listOf(
        InsightsGroupRow(
            key = "bigbasket", label = "BigBasket", spendPaise = 184_500L,
            sharePctFloored = 35L, txCount = 1,
        ),
        InsightsGroupRow(
            key = "amazon", label = "Amazon", spendPaise = 129_900L,
            sharePctFloored = 25L, txCount = 1,
        ),
        InsightsGroupRow(
            key = "swiggy", label = "Swiggy", spendPaise = 59_800L,
            sharePctFloored = 11L, txCount = 2,
        ),
        InsightsGroupRow(
            key = "zomato", label = "Zomato", spendPaise = 24_900L,
            sharePctFloored = 5L, txCount = 1,
        ),
    )

    private val trend = listOf(
        InsightsTrendPoint(dayStartMs = 1_797_568_200_000L, label = "18 Dec", spendPaise = 12_000L),
        InsightsTrendPoint(dayStartMs = 1_797_654_600_000L, label = "19 Dec", spendPaise = 0L),
        InsightsTrendPoint(dayStartMs = 1_797_741_000_000L, label = "20 Dec", spendPaise = 129_900L),
        InsightsTrendPoint(dayStartMs = 1_797_827_400_000L, label = "21 Dec", spendPaise = 34_900L),
        InsightsTrendPoint(dayStartMs = 1_797_913_800_000L, label = "22 Dec", spendPaise = 0L),
        InsightsTrendPoint(dayStartMs = 1_798_000_200_000L, label = "23 Dec", spendPaise = 24_900L),
        InsightsTrendPoint(dayStartMs = 1_798_086_600_000L, label = "24 Dec", spendPaise = 8_900L),
    )

    private val populatedAnalytics = InsightsAnalytics(
        period = InsightsPeriod.MONTH,
        monthLabel = "December 2026",
        windowLabel = "Last 30 days · 25 Nov – 24 Dec 2026",
        trailingLabel = "Trailing Month · last 30 days",
        donut = InsightsDonut(rows = donutRows, grandTotalPaise = 525_200L),
        whereItWent = InsightsWhereItWent(rows = whereRows, totalPaise = 525_200L),
        txsByCategory = mapOf(
            "Food" to listOf(
                InsightsDetailTx(
                    id = 1, merchant = "Swiggy", category = "Food",
                    amountPaise = 34_900L, timestampMs = 1_797_984_000_000L,
                ),
                InsightsDetailTx(
                    id = 5, merchant = "Zomato", category = "Food",
                    amountPaise = 24_900L, timestampMs = 1_797_892_800_000L,
                ),
            ),
            "Shopping" to listOf(
                InsightsDetailTx(
                    id = 2, merchant = "Amazon", category = "Shopping",
                    amountPaise = 129_900L, timestampMs = 1_797_724_800_000L,
                ),
            ),
        ),
        groupings = mapOf(InsightsGroupBy.CATEGORY to grouped),
        topMerchants = topMerchants,
        trend = trend,
    )

    private val emptyAnalytics = InsightsAnalytics(
        monthLabel = "December 2026",
        windowLabel = "Last 30 days · 25 Nov – 24 Dec 2026",
        trailingLabel = "Trailing Month · last 30 days",
    )

    private val worstCaseCardTxs = listOf(
        InsightsCardTx(
            id = 101, merchant = "Sri Venkateshwara Super Speciality Hospital",
            category = "Healthcare", amountPaise = 2_34_56_700L, isIncome = false,
            paymentMethod = "CARD", isDeleted = false, timestampMs = 1_797_724_800_000L,
            bankName = "ICICI", accountMask = "8830", balancePaise = -845_000L,
        ),
        InsightsCardTx(
            id = 102, merchant = "Bengaluru Metropolitan Transport Corporation",
            category = "Transport", amountPaise = 8_900L, isIncome = false,
            paymentMethod = "CARD", isDeleted = false, timestampMs = 1_797_292_800_000L,
            bankName = "ICICI", accountMask = "8830", balancePaise = -853_900L,
        ),
        InsightsCardTx(
            id = 103, merchant = "Wedding Gift From Sharma Family", category = "Income",
            amountPaise = 2_500_000L, isIncome = true, paymentMethod = "NEFT",
            isDeleted = false, timestampMs = 1_797_984_000_000L, bankName = "ICICI",
            accountMask = "8830", balancePaise = 1_646_100L,
        ),
        InsightsCardTx(
            id = 104, merchant = "MakeMyTrip", category = "Travel", amountPaise = 456_000L,
            isIncome = false, paymentMethod = "CARD", isDeleted = false,
            timestampMs = 1_796_860_800_000L, bankName = "ICICI", accountMask = "8830",
            balancePaise = -1_301_000L,
        ),
    )

    private val worstCaseAnalytics = InsightsAnalytics(
        period = InsightsPeriod.YEAR,
        monthLabel = "December 2026",
        windowLabel = "Last 365 days · 25 Dec 2025 – 24 Dec 2026",
        trailingLabel = "Trailing Year · last 365 days",
        donut = InsightsDonut(
            rows = listOf(
                InsightsDonutRow(
                    category = "Healthcare", amountPaise = 23_456_700L, pct = 98L,
                    color = CategoryColors.getCategoryColor("Healthcare", CategoryRingPalette),
                ),
                InsightsDonutRow(
                    category = "Travel", amountPaise = 456_000L, pct = 2L,
                    color = CategoryColors.getCategoryColor("Travel", CategoryRingPalette),
                ),
                InsightsDonutRow(
                    category = "Transport", amountPaise = 8_900L, pct = 0L,
                    color = CategoryColors.getCategoryColor("Transport", CategoryRingPalette),
                ),
            ),
            grandTotalPaise = 23_921_600L,
        ),
        whereItWent = InsightsWhereItWent(
            rows = listOf(
                InsightsWhereRow(
                    key = "Healthcare", label = "Healthcare", spendPaise = 23_456_700L,
                    sharePct = 98L, txCount = 1, categories = listOf("Healthcare"),
                ),
                InsightsWhereRow(
                    key = "Travel", label = "Travel", spendPaise = 456_000L,
                    sharePct = 2L, txCount = 1, categories = listOf("Travel"),
                ),
                InsightsWhereRow(
                    key = "Transport", label = "Transport", spendPaise = 8_900L,
                    sharePct = 0L, txCount = 1, categories = listOf("Transport"),
                ),
            ),
            totalPaise = 23_921_600L,
        ),
        groupings = mapOf(
            InsightsGroupBy.CATEGORY to InsightsGrouped(
                groupBy = InsightsGroupBy.CATEGORY,
                rows = listOf(
                    InsightsGroupRow(
                        key = "Healthcare",
                        label = "Healthcare & Pharmacy Refunds",
                        spendPaise = 23_456_700L, sharePctFloored = 98L, txCount = 1,
                    ),
                    InsightsGroupRow(
                        key = "Travel", label = "Travel & Stay", spendPaise = 456_000L,
                        sharePctFloored = 2L, txCount = 1,
                    ),
                ),
                totalPaise = 23_921_600L,
            ),
        ),
        topMerchants = listOf(
            InsightsGroupRow(
                key = "hospital", label = "Sri Venkateshwara Super Speciality Hospital",
                spendPaise = 23_456_700L, sharePctFloored = 98L, txCount = 1,
            ),
        ),
        trend = trend,
    )

    private val worstCaseSeries = listOf(
        PeriodSeriesEntry("2026-05", "May", 388_000L, 4_500_000L, 24, true),
        PeriodSeriesEntry("2026-06", "Jun", 901_200L, 4_500_000L, 30, true),
        PeriodSeriesEntry("2026-07", "Jul", 0L, 4_500_000L, 0, true),
        PeriodSeriesEntry("2026-08", "Aug", 644_800L, 4_500_000L, 27, true),
        PeriodSeriesEntry("2026-09", "Sep", 512_400L, 4_500_000L, 29, true),
        PeriodSeriesEntry("2026-10", "Oct", 412_000L, 4_500_000L, 26, true),
        PeriodSeriesEntry("2026-11", "Nov", 472_000L, 4_500_000L, 31, true),
        PeriodSeriesEntry("2026-12", "Dec", 525_200L, 4_500_000L, 8, false),
    )

    @Before
    fun pinTimeZone() {
        originalZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))
    }

    @After
    fun restoreTimeZone() {
        TimeZone.setDefault(originalZone)
    }

    @Test
    fun insights_populated_dark() = composeRule.captureGolden("insights-populated-dark", dark = true) {
        InsightsScreen(
            uiState = InsightsUiState(
                isLoading = false,
                series = series,
                spendDeltaPct = 11L,
                analytics = populatedAnalytics,
                cardTxs = cardTxs,
            ),
            nowMs = nowMs,
        )
    }

    @Test
    fun insights_empty_light() = composeRule.captureGolden("insights-empty-light", dark = false) {
        InsightsScreen(
            uiState = InsightsUiState(isLoading = false, analytics = emptyAnalytics),
            nowMs = nowMs,
        )
    }

    @Test
    fun insights_error_dark() = composeRule.captureGolden("insights-error-dark", dark = true) {
        InsightsScreen(
            uiState = InsightsUiState(isLoading = false, error = "Couldn't load insights."),
            nowMs = nowMs,
        )
    }

    @Test
    fun insights_budget_alerts_dark() = composeRule.captureGolden("insights-budget-alerts-dark", dark = true) {
        InsightsScreen(
            uiState = InsightsUiState(
                isLoading = false,
                series = series,
                spendDeltaPct = 11L,
                analytics = populatedAnalytics,
                cardTxs = cardTxs,
            ),
            nowMs = nowMs,
            budgets = listOf(
                BudgetRow(
                    id = "food", category = "Food", kind = BudgetKind.LIMIT,
                    basePaise = 250_000L, rolloverEnabled = false, cycleStartDay = 1L,
                    createdAtMs = 0L, active = true,
                ),
                BudgetRow(
                    id = "shopping", category = "Shopping", kind = BudgetKind.LIMIT,
                    basePaise = 100_000L, rolloverEnabled = false, cycleStartDay = 1L,
                    createdAtMs = 0L, active = true,
                ),
            ),
        )
    }

    @Test
    fun insights_worst_case_dark() = composeRule.captureGolden("insights-worst-case-dark", dark = true) {
        InsightsScreen(
            uiState = InsightsUiState(
                isLoading = false,
                series = worstCaseSeries,
                spendDeltaPct = -27L,
                analytics = worstCaseAnalytics,
                cardTxs = worstCaseCardTxs,
            ),
            nowMs = nowMs,
        )
    }
}
