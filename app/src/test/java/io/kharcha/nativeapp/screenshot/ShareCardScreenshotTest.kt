package io.kharcha.nativeapp.screenshot

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.nativeapp.ui.ShareCardPeriod
import io.kharcha.nativeapp.ui.ShareCardScreen
import io.kharcha.nativeapp.ui.ShareCardTx
import io.kharcha.nativeapp.ui.ShareCardUiState
import io.kharcha.nativeapp.ui.buildShareCard
import java.time.ZoneId
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Share-card visual contracts: populated preview, honest empty state, load error,
 * and a worst-case card (long category name, lakh-scale totals, Year period).
 * Record: gradlew.bat recordRoborazziDebug --tests "*ShareCardScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ShareCardScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    /**
     * Fixed anchor (mid-December 2025) and a fixed zone: [buildShareCard] takes
     * both as parameters, so period and range labels never depend on the machine.
     */
    private val anchorMs = 1_766_000_000_000L
    private val ist = ZoneId.of("Asia/Kolkata")

    private fun tx(
        paise: Long,
        category: String,
        minutesAgo: Long,
        income: Boolean = false,
    ) = ShareCardTx(
        amountPaise = paise,
        isIncome = income,
        category = category,
        timestampMs = anchorMs - minutesAgo * 60_000L,
    )

    private val monthRows = listOf(
        tx(34_900L, "Food", minutesAgo = 30),
        tx(129_900L, "Shopping", minutesAgo = 90),
        tx(4_500_000L, "Income", minutesAgo = 150, income = true),
        tx(8_900L, "Transport", minutesAgo = 240),
        tx(249_000L, "Food", minutesAgo = 300),
        tx(75_000L, "Bills", minutesAgo = 360),
    )

    private fun modelOrThrow(
        txs: List<ShareCardTx>,
        period: ShareCardPeriod,
        stealth: Boolean = false,
    ) = requireNotNull(
        buildShareCard(txs, period, anchorMs = anchorMs, stealth = stealth, zoneId = ist),
    ) { "fixture must be share-eligible" }

    @Test
    fun share_card_populated_dark() =
        composeRule.captureGolden("share-card-populated-dark", dark = true) {
            ShareCardScreen(
                uiState = ShareCardUiState(
                    isLoading = false,
                    period = ShareCardPeriod.MONTH,
                    model = modelOrThrow(monthRows, ShareCardPeriod.MONTH),
                ),
                onBack = {},
            )
        }

    @Test
    fun share_card_empty_light() =
        composeRule.captureGolden("share-card-empty-light", dark = false) {
            ShareCardScreen(
                uiState = ShareCardUiState(isLoading = false, model = null),
                onBack = {},
            )
        }

    @Test
    fun share_card_error_dark() =
        composeRule.captureGolden("share-card-error-dark", dark = true) {
            ShareCardScreen(
                uiState = ShareCardUiState(
                    isLoading = false,
                    loadError = "Couldn't load your transactions.",
                ),
                onBack = {},
            )
        }

    @Test
    fun share_card_worst_case_light() =
        composeRule.captureGolden("share-card-worst-case-light", dark = false) {
            val worstCase = listOf(
                tx(187_654_300L, "Food & Dining Out With Friends And Family On Weekends And Public Holidays", minutesAgo = 10),
                tx(98_765_400L, "Shopping", minutesAgo = 20),
                tx(360_000_000L, "Income", minutesAgo = 30, income = true),
                tx(72_000_000L, "Rent", minutesAgo = 40),
                tx(34_567_800L, "Transport", minutesAgo = 50),
                tx(12_345_600L, "Bills", minutesAgo = 60),
            )
            ShareCardScreen(
                uiState = ShareCardUiState(
                    isLoading = false,
                    period = ShareCardPeriod.YEAR,
                    model = modelOrThrow(worstCase, ShareCardPeriod.YEAR),
                ),
                onBack = {},
            )
        }
}
