package io.kharcha.nativeapp.screenshot

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.data.BudgetKind
import io.kharcha.data.BudgetRow
import io.kharcha.nativeapp.ui.BudgetHistoryScreen
import io.kharcha.nativeapp.ui.PlanTx
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Budget history visual contracts: mixed cycle list, honest empty state,
 * over-limit worst case and stealth masking.
 * Record: gradlew.bat recordRoborazziDebug --tests "*BudgetHistoryScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class BudgetHistoryScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    // 15 Dec 2026 12:00 UTC: mid-cycle, so cycle membership is stable in any local zone.
    private val nowMs = 1_797_336_000_000L

    // 1 Aug 2026 00:00 UTC.
    private val populatedCreatedMs = 1_785_542_400_000L

    // 1 Oct 2026 00:00 UTC.
    private val worstCaseCreatedMs = 1_790_812_800_000L

    private val foodBudget = BudgetRow(
        id = "budget-food",
        category = "Food",
        kind = BudgetKind.LIMIT,
        basePaise = 800_000L, // ₹8,000
        rolloverEnabled = true,
        cycleStartDay = 1L,
        createdAtMs = populatedCreatedMs,
        active = true,
    )

    private val travelBudget = BudgetRow(
        id = "budget-travel",
        category = "Travel",
        kind = BudgetKind.LIMIT,
        basePaise = 500_000L, // ₹5,000
        rolloverEnabled = true,
        cycleStartDay = 1L,
        createdAtMs = worstCaseCreatedMs,
        active = true,
    )

    private val transportBudget = BudgetRow(
        id = "budget-transport",
        category = "Transport",
        kind = BudgetKind.TARGET,
        basePaise = 300_000L, // ₹3,000
        rolloverEnabled = false,
        cycleStartDay = 1L,
        createdAtMs = populatedCreatedMs,
        active = true,
    )

    // Food spending across five months; entries are timestamps at 12:00 UTC.
    private val foodTx = listOf(
        PlanTx(
            id = "food-dec-swiggy",
            amountPaise = 34_900L, // ₹349
            isIncome = false,
            category = "Food",
            merchant = "Swiggy",
            paymentMethod = "UPI",
            timestampMs = 1_796_472_000_000L, // 5 Dec 2026
        ),
        PlanTx(
            id = "food-dec-zomato",
            amountPaise = 49_900L, // ₹499
            isIncome = false,
            category = "Food",
            merchant = "Zomato",
            paymentMethod = "UPI",
            timestampMs = 1_796_731_200_000L, // 8 Dec 2026
        ),
        PlanTx(
            id = "food-dec-deleted",
            amountPaise = 999_000L, // ₹9,990 - deleted, must never be counted
            isIncome = false,
            category = "Food",
            merchant = "Swiggy",
            paymentMethod = "UPI",
            timestampMs = 1_796_904_000_000L, // 10 Dec 2026
            isDeleted = true,
        ),
        PlanTx(
            id = "transport-dec",
            amountPaise = 120_000L, // ₹1,200 - other category, must never be counted
            isIncome = false,
            category = "Transport",
            merchant = "Metro Card",
            paymentMethod = "UPI",
            timestampMs = 1_796_990_400_000L, // 11 Dec 2026
        ),
        PlanTx(
            id = "food-dec-bigbasket",
            amountPaise = 215_000L, // ₹2,150
            isIncome = false,
            category = "Food",
            merchant = "BigBasket",
            paymentMethod = "UPI",
            timestampMs = 1_797_076_800_000L, // 12 Dec 2026
        ),
        PlanTx(
            id = "food-nov",
            amountPaise = 239_200L, // ₹2,392
            isIncome = false,
            category = "Food",
            merchant = "BigBasket",
            paymentMethod = "UPI",
            timestampMs = 1_794_312_000_000L, // 10 Nov 2026
        ),
        PlanTx(
            id = "food-oct",
            amountPaise = 95_000L, // ₹950
            isIncome = false,
            category = "Food",
            merchant = "Swiggy",
            paymentMethod = "UPI",
            timestampMs = 1_791_806_400_000L, // 12 Oct 2026
        ),
        PlanTx(
            id = "food-sep",
            amountPaise = 120_000L, // ₹1,200
            isIncome = false,
            category = "Food",
            merchant = "Zomato",
            paymentMethod = "UPI",
            timestampMs = 1_789_214_400_000L, // 12 Sep 2026
        ),
        PlanTx(
            id = "food-aug",
            amountPaise = 240_000L, // ₹2,400
            isIncome = false,
            category = "Food",
            merchant = "BigBasket",
            paymentMethod = "UPI",
            timestampMs = 1_786_363_200_000L, // 10 Aug 2026
        ),
    )

    // Over-spending in two past cycles drives the carry negative, so the current
    // cycle is over limit with the bar clamped at 100%.
    private val travelTx = listOf(
        PlanTx(
            id = "travel-oct",
            amountPaise = 600_000L, // ₹6,000
            isIncome = false,
            category = "Travel",
            merchant = "MakeMyTrip",
            paymentMethod = "UPI",
            timestampMs = 1_791_806_400_000L, // 12 Oct 2026
        ),
        PlanTx(
            id = "travel-nov",
            amountPaise = 500_000L, // ₹5,000
            isIncome = false,
            category = "Travel",
            merchant = "IRCTC",
            paymentMethod = "UPI",
            timestampMs = 1_794_312_000_000L, // 10 Nov 2026
        ),
        PlanTx(
            id = "travel-dec",
            amountPaise = 975_000L, // ₹9,750
            isIncome = false,
            category = "Travel",
            merchant = "IndiGo",
            paymentMethod = "UPI",
            timestampMs = 1_797_076_800_000L, // 12 Dec 2026
        ),
    )

    @Test
    fun budget_history_populated_dark() =
        composeRule.captureGolden("budget-history-populated-dark", dark = true) {
            BudgetHistoryScreen(
                budget = foodBudget,
                transactions = foodTx,
                nowMs = nowMs,
            )
        }

    @Test
    fun budget_history_empty_light() =
        composeRule.captureGolden("budget-history-empty-light", dark = false) {
            // Day 31 is rejected by the window helper, so the history is honestly empty.
            BudgetHistoryScreen(
                budget = transportBudget,
                cycleDay = 31L,
                nowMs = nowMs,
            )
        }

    @Test
    fun budget_history_over_limit_dark() =
        composeRule.captureGolden("budget-history-over-limit-dark", dark = true) {
            BudgetHistoryScreen(
                budget = travelBudget,
                transactions = travelTx,
                nowMs = nowMs,
                cycleCount = 3,
            )
        }

    @Test
    fun budget_history_stealth_light() =
        composeRule.captureGolden("budget-history-stealth-light", dark = false) {
            BudgetHistoryScreen(
                budget = foodBudget,
                transactions = foodTx,
                nowMs = nowMs,
                stealth = true,
            )
        }
}
