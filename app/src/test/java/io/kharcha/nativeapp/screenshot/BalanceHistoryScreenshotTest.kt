package io.kharcha.nativeapp.screenshot

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.engine.StoredTransaction
import io.kharcha.nativeapp.ui.BalanceHistory
import io.kharcha.nativeapp.ui.BalanceHistoryScreen
import io.kharcha.nativeapp.ui.BalanceHistoryUiState
import io.kharcha.nativeapp.ui.BalanceRange
import io.kharcha.nativeapp.ui.balanceHistoryOf
import io.kharcha.nativeapp.ui.toBalanceHistoryTx
import java.time.ZoneOffset
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Balance history visual contracts: populated running balance, honest empty
 * range, error state and a long-range worst case. Timestamps are fixed and the
 * day window is anchored to a constant instant in UTC, so goldens never depend
 * on the wall clock or the machine's time zone.
 * Record: gradlew.bat recordRoborazziDebug --tests "*BalanceHistoryScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class BalanceHistoryScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun uiStateFor(range: BalanceRange, txs: List<StoredTransaction>) = BalanceHistoryUiState(
        isLoading = false,
        txs = txs.map { it.toBalanceHistoryTx() },
        range = range,
    )

    private fun historyFor(range: BalanceRange, txs: List<StoredTransaction>): BalanceHistory =
        balanceHistoryOf(txs.map { it.toBalanceHistoryTx() }, range.days, NOW_MS, ZoneOffset.UTC)

    private val recent = listOf(
        sampleTx(1, 8_500_000L, "Salary", "Income", income = true, ts = NOW_MS - 6 * DAY_MS),
        sampleTx(2, 3_200_000L, "Rent", "Housing", ts = NOW_MS - 4 * DAY_MS),
        sampleTx(3, 64_800L, "Swiggy", "Food", ts = NOW_MS - 3 * DAY_MS),
        sampleTx(4, 129_900L, "Amazon", "Shopping", bank = "ICICI", ts = NOW_MS - 2 * DAY_MS),
        sampleTx(5, 31_500L, "Metro Card", "Transport", review = true, ts = NOW_MS - DAY_MS),
    )

    @Test
    fun balance_history_populated_dark() =
        composeRule.captureGolden("balance-history-populated-dark", dark = true) {
            BalanceHistoryScreen(
                uiState = uiStateFor(BalanceRange.DAYS_30, recent),
                history = historyFor(BalanceRange.DAYS_30, recent),
                onSelectRange = {},
                onBack = {},
            )
        }

    @Test
    fun balance_history_empty_light() =
        composeRule.captureGolden("balance-history-empty-light", dark = false) {
            BalanceHistoryScreen(
                uiState = uiStateFor(BalanceRange.DAYS_90, emptyList()),
                history = historyFor(BalanceRange.DAYS_90, emptyList()),
                onSelectRange = {},
                onBack = {},
            )
        }

    @Test
    fun balance_history_error_dark() =
        composeRule.captureGolden("balance-history-error-dark", dark = true) {
            BalanceHistoryScreen(
                uiState = BalanceHistoryUiState(
                    isLoading = false,
                    error = "Couldn't load balance history.",
                ),
                history = historyFor(BalanceRange.DAYS_30, emptyList()),
                onSelectRange = {},
                onBack = {},
            )
        }

    @Test
    fun balance_history_worst_case_light() =
        composeRule.captureGolden("balance-history-worst-case-light", dark = false) {
            val worstCase = listOf(
                sampleTx(9, 24_500_000L, "Rent", "Housing", ts = NOW_MS - 300 * DAY_MS),
                sampleTx(10, 8_500_000L, "Salary", "Income", income = true, ts = NOW_MS - 120 * DAY_MS),
            )
            BalanceHistoryScreen(
                uiState = uiStateFor(BalanceRange.DAYS_365, worstCase),
                history = historyFor(BalanceRange.DAYS_365, worstCase),
                onSelectRange = {},
                onBack = {},
            )
        }
}

private const val NOW_MS = 1_766_000_000_000L
private const val DAY_MS = 86_400_000L
