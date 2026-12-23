package io.kharcha.nativeapp.screenshot

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.data.AccountType
import io.kharcha.nativeapp.ui.AccountListRow
import io.kharcha.nativeapp.ui.NetWorthScreen
import io.kharcha.nativeapp.ui.NetWorthUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Net-worth visual contracts: populated balances, honest empty state, an
 * overdrawn worst case (negative net worth + unclassified money) and a load
 * error. Fixed data only - no clock, no repo.
 * Record: gradlew.bat recordRoborazziDebug --tests "*NetWorthScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class NetWorthScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val healthyRows = listOf(
        AccountListRow(
            key = "hdfc|4521",
            label = "Hdfc",
            mask = "4521",
            balancePaise = 24_585_075L, // ₹2,45,850.75
            txCount = 42,
            lastSeenMs = 1_766_000_200_000L,
            isCard = false,
            type = AccountType.BANK,
            stored = true,
        ),
        AccountListRow(
            key = "icici|8830",
            label = "Icici",
            mask = "8830",
            balancePaise = -7_845_000L, // -₹78,450.00 owed on the card
            txCount = 17,
            lastSeenMs = 1_766_000_100_000L,
            isCard = true,
            type = AccountType.CARD,
            stored = true,
        ),
        AccountListRow(
            key = "paytm|9907",
            label = "Paytm",
            mask = "9907",
            balancePaise = 423_050L, // ₹4,230.50
            txCount = 8,
            lastSeenMs = 1_765_999_900_000L,
            isCard = false,
            type = AccountType.WALLET,
        ),
    )

    private val overdrawnRows = listOf(
        AccountListRow(
            key = "hdfc|4521",
            label = "Hdfc",
            mask = "4521",
            balancePaise = 845_000L, // ₹8,450.00
            txCount = 42,
            lastSeenMs = 1_766_000_200_000L,
            isCard = false,
            type = AccountType.BANK,
            stored = true,
        ),
        AccountListRow(
            key = "icici|8830",
            label = "Icici",
            mask = "8830",
            balancePaise = -14_230_000L, // -₹1,42,300.00 owed on the card
            txCount = 17,
            lastSeenMs = 1_766_000_100_000L,
            isCard = true,
            type = AccountType.CARD,
            stored = true,
        ),
        AccountListRow(
            key = "sbi|1102",
            label = "Sbi",
            mask = "1102",
            balancePaise = -35_000_000L, // -₹3,50,000.00 owed on the loan
            txCount = 1,
            lastSeenMs = 1_766_000_050_000L,
            isCard = false,
            type = AccountType.LOAN,
            stored = true,
        ),
        AccountListRow(
            key = "axis|3310",
            label = "Axis",
            mask = "3310",
            balancePaise = null, // no captured balance -> partial, never guessed
            txCount = 0,
            lastSeenMs = 1_765_999_800_000L,
            isCard = false,
            type = AccountType.BANK,
            stored = true,
        ),
    )

    @Test
    fun net_worth_populated_dark() = composeRule.captureGolden("net-worth-populated-dark", dark = true) {
        NetWorthScreen(
            uiState = NetWorthUiState(isLoading = false, accounts = healthyRows),
            onOpenAccounts = {},
            onBack = {},
        )
    }

    @Test
    fun net_worth_empty_light() = composeRule.captureGolden("net-worth-empty-light", dark = false) {
        NetWorthScreen(
            uiState = NetWorthUiState(isLoading = false),
            onOpenAccounts = {},
            onBack = {},
        )
    }

    @Test
    fun net_worth_overdrawn_dark() = composeRule.captureGolden("net-worth-overdrawn-dark", dark = true) {
        NetWorthScreen(
            uiState = NetWorthUiState(isLoading = false, accounts = overdrawnRows),
            onOpenAccounts = {},
            onBack = {},
        )
    }

    @Test
    fun net_worth_error_light() = composeRule.captureGolden("net-worth-error-light", dark = false) {
        NetWorthScreen(
            uiState = NetWorthUiState(isLoading = false, error = "Couldn't load net worth."),
            onOpenAccounts = {},
            onBack = {},
        )
    }

    // Loading is deliberately not captured: the skeleton shimmer is an infinite
    // animation, so the recorded frame (alpha) is not deterministic.
}
