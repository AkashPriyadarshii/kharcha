package io.kharcha.nativeapp.screenshot

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.nativeapp.ui.LedgerScreen
import io.kharcha.nativeapp.ui.LedgerUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Ledger visual contracts: populated day-grouped list, honest empty state, error banner.
 * Record: gradlew.bat recordRoborazziDebug --tests "*LedgerScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class LedgerScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val rows = listOf(
        sampleTx(1, 34_900L, "Swiggy", "Food", ts = 1_766_000_200_000L),
        sampleTx(2, 129_900L, "Amazon", "Shopping", bank = "ICICI", ts = 1_766_000_100_000L),
        sampleTx(3, 4_500_000L, "Salary", "Income", income = true, ts = 1_766_000_050_000L),
        sampleTx(4, 8_900L, "Metro Card", "Transport", review = true, ts = 1_765_999_900_000L),
        sampleTx(5, 249_000L, "Zomato", "Food", ts = 1_765_999_800_000L),
    )

    @Test
    fun ledger_populated_dark() = composeRule.captureGolden("ledger-populated-dark", dark = true) {
        LedgerScreen(uiState = LedgerUiState(isLoading = false, transactions = rows))
    }

    @Test
    fun ledger_empty_light() = composeRule.captureGolden("ledger-empty-light", dark = false) {
        LedgerScreen(uiState = LedgerUiState(isLoading = false))
    }

    @Test
    fun ledger_error_dark() = composeRule.captureGolden("ledger-error-dark", dark = true) {
        LedgerScreen(
            uiState = LedgerUiState(
                isLoading = false,
                transactions = rows.take(2),
                error = "Couldn't load transactions.",
            ),
        )
    }
}
