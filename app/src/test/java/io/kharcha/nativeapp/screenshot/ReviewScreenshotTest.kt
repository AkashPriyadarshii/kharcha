package io.kharcha.nativeapp.screenshot

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.data.CorrectionEventCounters
import io.kharcha.logic.ReviewInboxItem
import io.kharcha.logic.ReviewInboxSource
import io.kharcha.nativeapp.ui.ReviewScreen
import io.kharcha.nativeapp.ui.ReviewUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Review inbox visual contracts: an item under review, honest empty inbox, load
 * error, busy save, action failure, and stealth masking.
 *
 * Clock-dependent rows are deliberately not captured: [ReviewScreen] computes
 * `nowMs` from System.currentTimeMillis() with no injectable clock, so balance
 * mismatch rows, unrecognized message rows and balance-gap cards (all of which
 * print relative time) would produce drifting goldens. NeedsReview rows backed
 * by a live transaction, the empty state and the error state are clock-free.
 *
 * Record: gradlew.bat recordRoborazziDebug --tests "*ReviewScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ReviewScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val swiggy =
        sampleTx(1, 34_900L, "Swiggy", "Food", review = true, ts = 1_766_000_200_000L)
    private val amazon =
        sampleTx(2, 129_900L, "Amazon", "Shopping", bank = "ICICI", review = true, ts = 1_766_000_100_000L)

    private fun reviewItem(
        txId: Long,
        title: String,
        category: String,
        paise: Long,
        ts: Long,
    ) = ReviewInboxItem(
        id = "review:$txId",
        source = ReviewInboxSource.REVIEW,
        refId = txId.toString(),
        txId = txId,
        timestampMs = ts,
        title = title,
        category = category,
        sender = "HDFCBK",
        amountPaise = paise,
        isIncome = false,
        confidence = 0.62,
        reviewReason = "uncorroborated",
    )

    @Test
    fun review_itemUnderReview_dark() = composeRule.captureGolden("review-item-dark", dark = true) {
        ReviewScreen(
            uiState = ReviewUiState(
                isLoading = false,
                mergedItems = listOf(reviewItem(1, "Swiggy", "Food", 34_900L, 1_766_000_200_000L)),
                txById = mapOf(1L to swiggy),
                hasTransactions = true,
                actionsAvailable = true,
            ),
            onBack = {},
            nowMs = 1_766_000_100_000L,
        )
    }

    @Test
    fun review_emptyInbox_light() = composeRule.captureGolden("review-empty-light", dark = false) {
        ReviewScreen(
            uiState = ReviewUiState(isLoading = false, hasTransactions = true),
            onBack = {},
            nowMs = 1_766_000_100_000L,
        )
    }

    @Test
    fun review_loadError_dark() = composeRule.captureGolden("review-error-dark", dark = true) {
        ReviewScreen(
            uiState = ReviewUiState(isLoading = false, error = "Couldn’t load your inbox."),
            onBack = {},
            nowMs = 1_766_000_100_000L,
        )
    }

    @Test
    fun review_busySave_dark() = composeRule.captureGolden("review-busy-dark", dark = true) {
        ReviewScreen(
            uiState = ReviewUiState(
                isLoading = false,
                mergedItems = listOf(
                    reviewItem(1, "Swiggy", "Food", 34_900L, 1_766_000_200_000L),
                    reviewItem(2, "Amazon", "Shopping", 129_900L, 1_766_000_100_000L),
                ),
                txById = mapOf(1L to swiggy, 2L to amazon),
                hasTransactions = true,
                actionsAvailable = true,
                busyId = 1L,
                counters = CorrectionEventCounters(approveAsIs = 18, fixFields = 6, editNeverReviewed = 3),
            ),
            onBack = {},
            nowMs = 1_766_000_100_000L,
        )
    }

    @Test
    fun review_actionError_light() = composeRule.captureGolden("review-action-error-light", dark = false) {
        ReviewScreen(
            uiState = ReviewUiState(
                isLoading = false,
                mergedItems = listOf(reviewItem(1, "Swiggy", "Food", 34_900L, 1_766_000_200_000L)),
                txById = mapOf(1L to swiggy),
                hasTransactions = true,
                actionsAvailable = true,
                actionError = "Couldn’t save that change. The item may have changed — pull Refresh to check.",
            ),
            onBack = {},
            nowMs = 1_766_000_100_000L,
        )
    }

    @Test
    fun review_stealth_dark() = composeRule.captureGolden("review-stealth-dark", dark = true) {
        ReviewScreen(
            uiState = ReviewUiState(
                isLoading = false,
                mergedItems = listOf(reviewItem(1, "Swiggy", "Food", 34_900L, 1_766_000_200_000L)),
                txById = mapOf(1L to swiggy),
                hasTransactions = true,
                actionsAvailable = true,
                stealth = true,
            ),
            onBack = {},
            nowMs = 1_766_000_100_000L,
        )
    }
}
