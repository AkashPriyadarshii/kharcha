package io.kharcha.nativeapp.screenshot

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.logic.PeriodKind
import io.kharcha.logic.PeriodReviewEntry
import io.kharcha.logic.PeriodReviewResult
import io.kharcha.nativeapp.ui.ReviewsScreen
import io.kharcha.nativeapp.ui.ReviewsUiState
import java.util.TimeZone
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Reviews visual contracts: populated month review, honest empty state, load error and a
 * worst-case previous-year review (lakh-scale totals, no category changes, inline error,
 * next arrow enabled).
 * Fixed data only: every window boundary is a literal epoch millisecond and the JVM
 * default zone is pinned so the date labels record identically everywhere.
 * Record: gradlew.bat recordRoborazziDebug --tests "*ReviewsScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ReviewsScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var originalZone: TimeZone

    // December 2026 in IST (UTC+5:30): the populated month window.
    private val monthStartMs = 1_796_063_400_000L // 1 Dec 2026 00:00
    private val monthEndMs = 1_798_741_800_000L // 1 Jan 2027 00:00
    private val monthPrevStartMs = 1_793_471_400_000L // 1 Nov 2026 00:00

    // Calendar year 2025 in IST: the worst-case previous-year window.
    private val yearStartMs = 1_735_669_800_000L // 1 Jan 2025 00:00
    private val yearEndMs = 1_767_205_800_000L // 1 Jan 2026 00:00
    private val yearPrevStartMs = 1_704_047_400_000L // 1 Jan 2024 00:00

    private val monthReview = PeriodReviewResult(
        startMs = monthStartMs,
        endMs = monthEndMs,
        prevStartMs = monthPrevStartMs,
        prevEndMs = monthStartMs,
        spentPaise = 24_86_420L, // Rs 24,864.20
        incomePaise = 45_00_000L, // Rs 45,000.00
        count = 14,
        entries = listOf(
            PeriodReviewEntry(category = "Shopping", spentPaise = 3_45_000L, deltaPaise = 1_21_500L),
            PeriodReviewEntry(category = "Food", spentPaise = 2_18_900L, deltaPaise = 64_200L),
            PeriodReviewEntry(category = "Transport", spentPaise = 78_450L, deltaPaise = -22_300L),
            PeriodReviewEntry(category = "Bills", spentPaise = 1_24_500L, deltaPaise = 18_000L),
            PeriodReviewEntry(category = "Healthcare", spentPaise = 75_500L, deltaPaise = -5_100L),
            // Sixth entry proves the five-row cap.
            PeriodReviewEntry(category = "Entertainment", spentPaise = 19_900L, deltaPaise = 0L),
        ),
        spentDeltaPct = 23L,
    )

    private val worstCaseReview = PeriodReviewResult(
        startMs = yearStartMs,
        endMs = yearEndMs,
        prevStartMs = yearPrevStartMs,
        prevEndMs = yearStartMs,
        spentPaise = 2_34_56_789L, // Rs 2,34,567.89
        incomePaise = 1_20_00_000L, // Rs 1,20,000.00
        count = 87,
        entries = emptyList(),
        spentDeltaPct = -41L,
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
    fun `reviews-populated-dark`() = composeRule.captureGolden("reviews-populated-dark", dark = true) {
        ReviewsScreen(
            uiState = ReviewsUiState(
                isLoading = false,
                period = PeriodKind.MONTH,
                review = monthReview,
            ),
            onBack = {},
        )
    }

    @Test
    fun `reviews-empty-light`() = composeRule.captureGolden("reviews-empty-light", dark = false) {
        ReviewsScreen(
            uiState = ReviewsUiState(isLoading = false),
            onBack = {},
        )
    }

    @Test
    fun `reviews-error-dark`() = composeRule.captureGolden("reviews-error-dark", dark = true) {
        ReviewsScreen(
            uiState = ReviewsUiState(
                isLoading = false,
                error = "Couldn't load your transactions.",
            ),
            onBack = {},
        )
    }

    @Test
    fun `reviews-worst-case-dark`() =
        composeRule.captureGolden("reviews-worst-case-dark", dark = true) {
            ReviewsScreen(
                uiState = ReviewsUiState(
                    isLoading = false,
                    period = PeriodKind.YEAR,
                    offset = -1,
                    review = worstCaseReview,
                    error = "Couldn't refresh. Showing the last loaded review.",
                ),
                onBack = {},
            )
        }
}
