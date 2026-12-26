package io.kharcha.nativeapp.screenshot

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.logic.CategoryEntry
import io.kharcha.logic.FilterableTransaction
import io.kharcha.nativeapp.ui.UnsortedWalkScreen
import io.kharcha.nativeapp.ui.UnsortedWalkUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Unsorted walk visual contracts: mid-walk card (dark), all caught up (light),
 * load error (dark), worst-case long merchant with a failed action (light).
 * Rows are [sampleTx] values mapped to [FilterableTransaction] the same way the
 * screen's private `toWalkFilterable` does. No clock is read: the date label is
 * derived from fixed `timestampMs`. No loading state is captured (the skeleton
 * shimmer is nondeterministic).
 * Record: gradlew.bat recordRoborazziDebug --tests "*UnsortedWalkScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class UnsortedWalkScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val categories = listOf(
        CategoryEntry("food", "Food", null, true, false, 0L),
        CategoryEntry("groceries", "Groceries", null, true, false, 1L),
        CategoryEntry("transport", "Transport", null, true, false, 2L),
        CategoryEntry("bills", "Bills", null, true, false, 3L),
        CategoryEntry("shopping", "Shopping", null, true, false, 4L),
        CategoryEntry("other", "Other", null, true, false, 5L),
    )

    private val queue = listOf(
        walkTx(1, 248_050L, "BigBasket", "Groceries", ts = 1_766_000_200_000L),
        walkTx(2, 89_900L, "Indian Oil Petrol Pump", "Transport", review = true, ts = 1_766_000_100_000L),
        walkTx(3, 499_900L, "Reliance Digital", "Shopping", bank = "ICICI", ts = 1_766_000_050_000L),
    )

    private val worstCaseQueue = listOf(
        walkTx(
            9,
            12_450_050L,
            "Sri Lakshmi Narasimha Provisions & General Stores",
            "Other",
            review = true,
            ts = 1_766_000_300_000L,
        ),
    )

    @Test
    fun `unsorted-mid-walk-dark`() = composeRule.captureGolden("unsorted-mid-walk-dark", dark = true) {
        UnsortedWalkScreen(
            uiState = UnsortedWalkUiState(isLoading = false, queue = queue, doneIds = setOf(1L)),
            categoryEntries = categories,
            onBack = {},
        )
    }

    @Test
    fun `unsorted-done-light`() = composeRule.captureGolden("unsorted-done-light", dark = false) {
        UnsortedWalkScreen(
            uiState = UnsortedWalkUiState(isLoading = false, queue = queue, doneIds = setOf(1L, 2L, 3L)),
            categoryEntries = categories,
            onBack = {},
        )
    }

    @Test
    fun `unsorted-load-error-dark`() = composeRule.captureGolden("unsorted-load-error-dark", dark = true) {
        UnsortedWalkScreen(
            uiState = UnsortedWalkUiState(isLoading = false, loadError = "Couldn't load unsorted expenses."),
            categoryEntries = categories,
            onBack = {},
        )
    }

    @Test
    fun `unsorted-worst-case-long-merchant-light`() =
        composeRule.captureGolden("unsorted-worst-case-long-merchant-light", dark = false) {
            UnsortedWalkScreen(
                uiState = UnsortedWalkUiState(
                    isLoading = false,
                    queue = worstCaseQueue,
                    actionError = "Failed to save category",
                ),
                categoryEntries = categories,
                onBack = {},
            )
        }

    /** [sampleTx] as the walk's row type - same field mapping as the screen's `toWalkFilterable`. */
    private fun walkTx(
        id: Long,
        paise: Long,
        merchant: String,
        category: String,
        review: Boolean = false,
        bank: String = "HDFC",
        ts: Long = 1_766_000_000_000L,
    ): FilterableTransaction {
        val stored = sampleTx(
            id = id,
            paise = paise,
            merchant = merchant,
            category = category,
            review = review,
            bank = bank,
            ts = ts,
        )
        return FilterableTransaction(
            id = stored.id,
            merchant = stored.merchant,
            category = stored.category,
            amountPaise = stored.amountPaise,
            isIncome = stored.isIncome,
            paymentMethod = stored.paymentMethod,
            needsReview = stored.needsReview,
            isDeleted = stored.isDeleted,
            timestampMs = stored.timestampMs,
            note = stored.note,
            upiRef = stored.upiRef,
        )
    }
}
