package io.kharcha.nativeapp.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.logic.BillCadence
import io.kharcha.logic.TrackedBill
import io.kharcha.nativeapp.ui.PlanActions
import io.kharcha.nativeapp.ui.PlanData
import io.kharcha.nativeapp.ui.PlanScreen
import io.kharcha.nativeapp.ui.PlanTx
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Plan visual contracts: populated bill groups, honest empty state, overdue worst
 * case, stealth masking. Frozen clock and fixed rows in - no wall-clock reads, no
 * loading state (the screen takes nowMs as a parameter, so captures are stable).
 * Record: gradlew.bat recordRoborazziDebug --tests "*PlanScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class PlanScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val noopActions = PlanActions(
        saveBill = {},
        deleteBill = {},
        markBillPaid = { _, _ -> },
        skipBill = {},
        saveGoal = {},
        deleteGoal = {},
        saveChallenge = {},
        deleteChallenge = {},
        saveBudget = {},
        deleteBudget = {},
    )

    private val txRows = listOf(
        planTx(1, 34_900L, "Swiggy", "Food"),
        planTx(2, 4_500_000L, "Salary", "Income", income = true),
        planTx(3, 249_000L, "Zomato", "Food"),
    )

    private val upcomingBills = listOf(
        bill("b-rent", "House Rent", 1_850_000L, dueInDays = 0),
        bill("b-electricity", "BESCOM Electricity", 234_000L, dueInDays = 2),
        bill("b-broadband", "Airtel Broadband", 99_900L, dueInDays = 5),
        bill("b-netflix", "Netflix", 64_900L, dueInDays = 18),
        bill("b-lic", "LIC Premium", 312_000L, dueInDays = 26, cadence = BillCadence.YEARLY),
    )

    private val overdueBills = listOf(
        bill("b-rent", "House Rent", 1_850_000L, dueInDays = -6),
        bill("b-cc", "ICICI Credit Card", 2_345_000L, dueInDays = -14),
        bill(
            "b-milk",
            "Koramangala Milk Subscription",
            126_000L,
            dueInDays = -3,
            cadence = BillCadence.WEEKLY,
        ),
        bill("b-water", "BWSSB Water Bill", 48_000L, dueInDays = 0),
        bill("b-health", "Star Health Insurance", 4_780_000L, dueInDays = 3, cadence = BillCadence.YEARLY),
        bill("b-gym", "Old Gym Membership", 150_000L, dueInDays = 4, active = false),
    )

    @Test
    fun plan_bills_populated_dark() = composeRule.captureGolden("plan-bills-populated-dark", dark = true) {
        PlanFrame(data = PlanData(trackedBills = upcomingBills))
    }

    @Test
    fun plan_bills_empty_light() = composeRule.captureGolden("plan-bills-empty-light", dark = false) {
        PlanFrame(data = PlanData())
    }

    @Test
    fun plan_bills_overdue_worst_case_dark() =
        composeRule.captureGolden("plan-bills-overdue-dark", dark = true) {
            PlanFrame(data = PlanData(trackedBills = overdueBills))
        }

    @Test
    fun plan_bills_stealth_dark() = composeRule.captureGolden("plan-bills-stealth-dark", dark = true) {
        PlanFrame(data = PlanData(trackedBills = upcomingBills), stealth = true)
    }

    @Composable
    private fun PlanFrame(data: PlanData, stealth: Boolean = false) {
        PlanScreen(
            data = data,
            categoryLimitsPaise = emptyMap(),
            transactions = txRows,
            nowMs = NOW_MS,
            stealth = stealth,
            actions = noopActions,
            onBack = {},
        )
    }
}

private const val DAY_MS: Long = 86_400_000L

/** Frozen clock; every due date below is an exact whole-day offset from it. */
private const val NOW_MS: Long = 1_768_000_000_000L

private fun bill(
    id: String,
    merchant: String,
    paise: Long,
    dueInDays: Long,
    cadence: BillCadence = BillCadence.MONTHLY,
    active: Boolean = true,
) = TrackedBill(
    id = id,
    merchant = merchant,
    amountPaise = paise,
    cadence = cadence,
    nextDueMs = NOW_MS + dueInDays * DAY_MS,
    paymentsMade = 0L,
    active = active,
)

/** Repository row mapped to Plan's math adapter, seeded through the shared fixture. */
private fun planTx(
    id: Long,
    paise: Long,
    merchant: String,
    category: String,
    income: Boolean = false,
): PlanTx {
    val tx = sampleTx(id, paise, merchant, category, income = income, ts = NOW_MS - id * DAY_MS)
    return PlanTx(
        id = tx.id.toString(),
        amountPaise = tx.amountPaise,
        isIncome = tx.isIncome,
        category = tx.category,
        merchant = tx.merchant,
        paymentMethod = tx.paymentMethod,
        timestampMs = tx.timestampMs,
        isDeleted = tx.isDeleted,
    )
}
