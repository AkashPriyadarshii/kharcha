package io.kharcha.nativeapp.screenshot

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.data.Loan
import io.kharcha.nativeapp.ui.LoanActions
import io.kharcha.nativeapp.ui.LoansScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Loans visual contracts: populated list, honest empty state, stealth masking,
 * and a worst-case mix of archived, fully paid and long-text loans.
 * Record: gradlew.bat recordRoborazziDebug --tests "*LoansScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class LoansScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    // Fixed clock: the screen's due-date math is injectable, so no wall clock leaks in.
    private val nowMs = 1_766_000_000_000L

    private val noopActions = LoanActions(
        save = { _ -> },
        delete = { _ -> },
        markPaid = { _ -> },
        undoPaid = { _ -> },
        setArchived = { _, _ -> },
    )

    private val activeLoans = listOf(
        Loan(
            id = "loan-home",
            name = "Home loan",
            lender = "SBI",
            principalPaise = 450_000_000L, // ₹45,00,000
            annualRateBp = 865,
            tenureMonths = 240,
            startMs = 1_609_459_200_000L,
            emiPaise = 3_940_000L, // ₹39,400
            createdAtMs = 1_609_459_200_000L,
            paidMonths = 36,
        ),
        Loan(
            id = "loan-car",
            name = "Car loan",
            lender = "HDFC Bank",
            principalPaise = 85_000_000L, // ₹8,50,000
            annualRateBp = 925,
            tenureMonths = 60,
            startMs = 1_672_531_200_000L,
            emiPaise = 1_775_000L, // ₹17,750
            createdAtMs = 1_672_531_200_000L,
            paidMonths = 12,
        ),
        Loan(
            id = "loan-personal",
            name = "Personal loan",
            lender = "ICICI Bank",
            principalPaise = 20_000_000L, // ₹2,00,000
            annualRateBp = 1_250,
            tenureMonths = 24,
            startMs = 1_704_067_200_000L,
            emiPaise = 946_100L, // ₹9,461
            createdAtMs = 1_704_067_200_000L,
            paidMonths = 6,
        ),
    )

    private val worstCaseLoans = listOf(
        Loan(
            id = "loan-education",
            name = "Education loan for daughter's engineering degree",
            lender = "State Bank of India, Andheri East branch",
            principalPaise = 1_500_000_000L, // ₹1,50,00,000
            annualRateBp = 1_200,
            tenureMonths = 360,
            startMs = 1_609_459_200_000L,
            emiPaise = 1_543_000L, // ₹15,430
            createdAtMs = 1_766_000_000_000L,
            paidMonths = 0,
        ),
        Loan(
            id = "loan-two-wheeler",
            name = "Two-wheeler loan",
            lender = "Bajaj Finance",
            principalPaise = 9_000_000L, // ₹90,000
            annualRateBp = 1_450,
            tenureMonths = 24,
            startMs = 1_640_995_200_000L,
            emiPaise = 437_000L, // ₹4,370
            createdAtMs = 1_640_995_200_000L,
            paidMonths = 24, // fully paid
        ),
        Loan(
            id = "loan-gold",
            name = "Gold loan",
            lender = "Muthoot Finance",
            principalPaise = 25_000_000L, // ₹2,50,000
            annualRateBp = 1_100,
            tenureMonths = 12,
            startMs = 1_672_531_200_000L,
            emiPaise = 2_211_000L, // ₹22,110
            createdAtMs = 1_600_000_000_000L,
            paidMonths = 12,
            archived = true,
        ),
    )

    @Test
    fun loans_populated_dark() = composeRule.captureGolden("loans-populated-dark", dark = true) {
        LoansScreen(
            loans = activeLoans,
            stealth = false,
            actions = noopActions,
            onBack = {},
            nowMs = nowMs,
        )
    }

    @Test
    fun loans_empty_light() = composeRule.captureGolden("loans-empty-light", dark = false) {
        LoansScreen(
            loans = emptyList(),
            stealth = false,
            actions = noopActions,
            onBack = {},
            nowMs = nowMs,
        )
    }

    @Test
    fun loans_stealth_dark() = composeRule.captureGolden("loans-stealth-dark", dark = true) {
        LoansScreen(
            loans = activeLoans,
            stealth = true,
            actions = noopActions,
            onBack = {},
            nowMs = nowMs,
        )
    }

    @Test
    fun loans_worst_case_light() = composeRule.captureGolden("loans-worst-case-light", dark = false) {
        LoansScreen(
            loans = worstCaseLoans,
            stealth = false,
            actions = noopActions,
            onBack = {},
            nowMs = nowMs,
        )
    }
}
