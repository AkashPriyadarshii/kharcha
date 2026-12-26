package io.kharcha.nativeapp.screenshot

import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.data.CorrectionEventCounters
import io.kharcha.nativeapp.ui.ProfileScreen
import io.kharcha.nativeapp.ui.ProfileUiState
import io.kharcha.nativeapp.ui.icons.AccountChip
import io.kharcha.nativeapp.ui.icons.AccountKind
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Profile hub visual contracts: populated hub, honest minimal state, worst-case content.
 * Record: gradlew.bat recordRoborazziDebug --tests "*ProfileScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ProfileScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun ComposeContentTestRule.captureProfile(
        name: String,
        dark: Boolean,
        state: ProfileUiState,
    ) = captureGolden(name, dark) {
        ProfileScreen(
            uiState = state,
            onDarkThemeChange = {},
            onAccentChange = {},
            onAmoledChange = {},
            onDynamicColorChange = {},
            onProfileGlyphChange = {},
            onStealthChange = {},
            onAppLockChange = {},
            onAppLockTimeoutChange = {},
            onOpenReview = {},
            onOpenUnrecognized = {},
            onOpenCaptureStatus = {},
            onOpenSmsCheckup = {},
            onOpenRules = {},
            onOpenCategories = {},
            onOpenLearnedCategories = {},
            onOpenPlan = {},
            onOpenAchievements = {},
            onOpenCalendar = {},
            onOpenReviews = {},
            onOpenShareCard = {},
            onOpenAccounts = {},
            onOpenNetWorth = {},
            onOpenImportStatement = {},
            onOpenBackup = {},
            onBack = {},
        )
    }

    @Test
    fun profile_populated_dark() = composeRule.captureProfile(
        name = "profile-populated-dark",
        dark = true,
        state = ProfileUiState(
            isLoading = false,
            listenerBound = true,
            transactionCount = 1_284,
            needsReviewCount = 7,
            unrecognizedCount = 3,
            counters = CorrectionEventCounters(approveAsIs = 42, fixFields = 11, editNeverReviewed = 4),
            themePersisted = true,
            darkResolved = true,
            accounts = listOf(
                AccountChip(kind = AccountKind.BANK, label = "HDFC", mask = "1234"),
                AccountChip(kind = AccountKind.CARD, label = "ICICI Amazon Pay", mask = "8842"),
                AccountChip(kind = AccountKind.LOAN, label = "SBI Home Loan"),
            ),
        ),
    )

    @Test
    fun profile_empty_light() = composeRule.captureProfile(
        name = "profile-empty-light",
        dark = false,
        state = ProfileUiState(isLoading = false),
    )

    @Test
    fun profile_worst_case_dark() = composeRule.captureProfile(
        name = "profile-worst-case-dark",
        dark = true,
        state = ProfileUiState(
            isLoading = false,
            listenerBound = false,
            transactionCount = 128_456,
            needsReviewCount = 2_431,
            unrecognizedCount = 200,
            counters = CorrectionEventCounters(
                approveAsIs = 9_876,
                fixFields = 1_234,
                editNeverReviewed = 567,
            ),
            themePersisted = true,
            darkResolved = true,
            amoled = true,
            dynamicColor = true,
            profileGlyph = "♥",
            stealth = true,
            appLockEnabled = true,
            appLockTimeoutMs = 300_000L,
            accounts = listOf(
                AccountChip(kind = AccountKind.BANK, label = "HDFC Bank", mask = "1234"),
                AccountChip(kind = AccountKind.CARD, label = "ICICI Amazon Pay Credit Card", mask = "8842"),
                AccountChip(kind = AccountKind.BANK, label = "State Bank of India", mask = "0042"),
                AccountChip(kind = AccountKind.LOAN, label = "SBI Home Loan", mask = "7781"),
                AccountChip(kind = AccountKind.CARD, label = "Axis Magnus", mask = "5521"),
                AccountChip(kind = AccountKind.BANK, label = "Kotak 811", mask = "9910"),
            ),
            error = "Couldn't load profile counts.",
        ),
    )
}
