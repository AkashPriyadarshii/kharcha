package io.kharcha.nativeapp.screenshot

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import io.kharcha.engine.StoredTransaction
import io.kharcha.nativeapp.theme.KharchaTheme
import io.kharcha.nativeapp.ui.PulseScreen
import io.kharcha.nativeapp.ui.PulseUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/**
 * Pulse (home) visual contracts: healthy month, over-limit month, honest empty state.
 * Record: gradlew.bat recordRoborazziDebug --tests "*PulseScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class PulseScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val recent = listOf(
        tx(1, 34_900L, "Swiggy", "Food"),
        tx(2, 129_900L, "Amazon", "Shopping"),
        tx(3, 4_500_000L, "Salary", "Income", income = true),
        tx(4, 8_900L, "Metro Card", "Transport", review = true),
    )

    @Test
    fun pulse_happy_dark() = capture(
        name = "pulse-happy-dark",
        dark = true,
        state = PulseUiState(
            isLoading = false,
            transactionCount = 132,
            needsReviewCount = 3,
            listenerBound = true,
            monthlyLimitPaise = 5_000_000L,
            monthSpendPaise = 2_310_000L,
            remainingPaise = 2_690_000L,
            spentPct = 46,
            daysLeft = 9,
            daysOver = 2,
            dailySafePaise = 298_888L,
            inflowPaise = 4_500_000L,
            recentTransactions = recent,
            unsortedCount = 2,
        ),
    )

    @Test
    fun pulse_overlimit_dark() = capture(
        name = "pulse-overlimit-dark",
        dark = true,
        state = PulseUiState(
            isLoading = false,
            transactionCount = 132,
            needsReviewCount = 0,
            listenerBound = true,
            monthlyLimitPaise = 2_000_000L,
            monthSpendPaise = 2_340_000L,
            remainingPaise = -340_000L,
            spentPct = 100,
            daysLeft = 5,
            daysOver = 12,
            dailySafePaise = 0L,
            inflowPaise = 500_000L,
            recentTransactions = recent.take(2),
        ),
    )

    @Test
    fun pulse_empty_light() = capture(
        name = "pulse-empty-light",
        dark = false,
        state = PulseUiState(isLoading = false),
    )

    private fun capture(name: String, dark: Boolean, state: PulseUiState) {
        composeRule.setContent {
            KharchaTheme(darkTheme = dark) {
                Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                    PulseScreen(
                        uiState = state,
                        onOpenProfile = {},
                        onOpenReview = {},
                        now = LocalDate.of(2026, 12, 24),
                    )
                }
            }
        }
        composeRule.onRoot().captureRoboImage("src/test/screenshots/$name.png")
    }

    private fun tx(
        id: Long,
        paise: Long,
        merchant: String,
        category: String,
        income: Boolean = false,
        review: Boolean = false,
    ) = StoredTransaction(
        id = id,
        amountPaise = paise,
        merchant = merchant,
        category = category,
        isIncome = income,
        upiRef = null,
        balancePaise = null,
        accountMask = "1234",
        bankName = "HDFC",
        needsReview = review,
        paymentMethod = "UPI",
        note = null,
        sender = "HDFCBK",
        timestampMs = 1_766_000_000_000L,
        contentHash = "hash-$id",
        isDeleted = false,
    )
}
