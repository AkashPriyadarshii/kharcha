package io.kharcha.nativeapp.screenshot

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.data.AccountType
import io.kharcha.nativeapp.ui.AccountListRow
import io.kharcha.nativeapp.ui.AccountsScreen
import io.kharcha.nativeapp.ui.AccountsUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Accounts visual contracts: populated balance list, honest empty state,
 * load error and first-load skeletons. Fixed data only - no clock, no repo.
 * Record: gradlew.bat recordRoborazziDebug --tests "*AccountsScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class AccountsScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val rows = listOf(
        AccountListRow(
            key = "hdfc|4521",
            label = "HDFC",
            mask = "4521",
            balancePaise = 18_425_075L, // ₹1,84,250.75
            txCount = 42,
            lastSeenMs = 1_766_000_200_000L,
            isCard = false,
            type = AccountType.BANK,
            stored = true,
        ),
        AccountListRow(
            key = "icici|8830",
            label = "ICICI",
            mask = "8830",
            balancePaise = -2_341_000L, // -₹23,410.00
            txCount = 17,
            lastSeenMs = 1_766_000_100_000L,
            isCard = true,
            type = AccountType.CARD,
            stored = true,
        ),
        AccountListRow(
            key = "sbi|1102",
            label = "SBI",
            mask = "1102",
            balancePaise = -45_000_000L, // -₹4,50,000.00
            txCount = 1,
            lastSeenMs = 1_766_000_050_000L,
            isCard = false,
            type = AccountType.LOAN,
            stored = true,
        ),
        AccountListRow(
            key = "paytm|9907",
            label = "Paytm",
            mask = "9907",
            balancePaise = 235_050L, // ₹2,350.50
            txCount = 8,
            lastSeenMs = 1_765_999_900_000L,
            isCard = false,
            type = AccountType.WALLET,
        ),
        AccountListRow(
            key = "axis|3310",
            label = "Axis",
            mask = "3310",
            balancePaise = null,
            txCount = 0,
            lastSeenMs = 1_765_999_800_000L,
            isCard = false,
            active = false,
        ),
    )

    @Test
    fun accounts_populated_dark() = composeRule.captureGolden("accounts-populated-dark", dark = true) {
        AccountsScreen(
            uiState = AccountsUiState(isLoading = false, rows = rows),
            onOpenAccount = {},
            onAddAccount = {},
            onBack = {},
            onMergeAccounts = {},
        )
    }

    @Test
    fun accounts_empty_light() = composeRule.captureGolden("accounts-empty-light", dark = false) {
        AccountsScreen(
            uiState = AccountsUiState(isLoading = false),
            onOpenAccount = {},
            onAddAccount = {},
            onBack = {},
        )
    }

    @Test
    fun accounts_error_dark() = composeRule.captureGolden("accounts-error-dark", dark = true) {
        AccountsScreen(
            uiState = AccountsUiState(isLoading = false, error = "Couldn't load accounts."),
            onOpenAccount = {},
            onAddAccount = {},
            onBack = {},
        )
    }

    // Loading is deliberately not captured: the skeleton shimmer is an infinite
    // animation, so the recorded frame (alpha) is not deterministic. Loading
    // coverage lives in the state tests instead.
}
