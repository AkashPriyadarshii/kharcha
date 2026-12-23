package io.kharcha.nativeapp.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.data.GoalRow
import io.kharcha.nativeapp.ui.GoalDetailScreen
import io.kharcha.nativeapp.ui.PlanTx
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Goal detail visual contracts: in-progress with history, funded, overdue empty
 * worst case, pending future-dated link. Frozen clock and fixed rows in - the
 * screen takes nowMs as a parameter, so no wall-clock reads and no loading state.
 * Record: gradlew.bat recordRoborazziDebug --tests "*GoalDetailScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class GoalDetailScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    // Goa trip: ₹82,500 saved of ₹1,50,000 across three linked expenses.
    private val goaGoal = GoalRow(
        id = "goal-goa",
        name = "Goa trip",
        targetPaise = 15_000_000L,
        targetDateMs = GOAL_NOW_MS + 45 * GOAL_DAY_MS,
        createdAtMs = GOAL_NOW_MS - 120 * GOAL_DAY_MS,
        linkedTxIds = listOf("tx-mf", "tx-gold", "tx-fd"),
        active = true,
    )

    private val goaTxs = mapOf(
        "tx-mf" to goalTx(1, 4_500_000L, "Mutual Fund SIP", "Investment"),
        "tx-gold" to goalTx(2, 2_500_000L, "Kalyan Jewellers", "Shopping"),
        "tx-fd" to goalTx(3, 1_250_000L, "SBI Fixed Deposit", "Savings"),
    )

    // Funded: contributions land exactly on the ₹1,00,000 target, no target date.
    private val emergencyGoal = GoalRow(
        id = "goal-emergency",
        name = "Emergency fund",
        targetPaise = 10_000_000L,
        targetDateMs = null,
        createdAtMs = GOAL_NOW_MS - 300 * GOAL_DAY_MS,
        linkedTxIds = listOf("tx-index", "tx-ppf"),
        active = true,
    )

    private val emergencyTxs = mapOf(
        "tx-index" to goalTx(4, 6_000_000L, "Nifty index fund", "Investment"),
        "tx-ppf" to goalTx(5, 4_000_000L, "PPF deposit", "Savings"),
    )

    // Worst case: inactive, target date passed, every linked id is gone.
    private val weddingGoal = GoalRow(
        id = "goal-wedding",
        name = "Sister's wedding reception fund",
        targetPaise = 25_000_000L,
        targetDateMs = GOAL_NOW_MS - 10 * GOAL_DAY_MS,
        createdAtMs = GOAL_NOW_MS - 400 * GOAL_DAY_MS,
        linkedTxIds = listOf("tx-gone"),
        active = false,
    )

    // Laptop: one counted link plus a future-dated link that stays pending.
    private val laptopGoal = GoalRow(
        id = "goal-laptop",
        name = "New laptop",
        targetPaise = 12_000_000L,
        targetDateMs = GOAL_NOW_MS + 20 * GOAL_DAY_MS,
        createdAtMs = GOAL_NOW_MS - 40 * GOAL_DAY_MS,
        linkedTxIds = listOf("tx-laptop-paid", "tx-laptop-future"),
        active = true,
    )

    private val laptopTxs = mapOf(
        "tx-laptop-paid" to goalTx(6, 5_500_000L, "Croma", "Shopping"),
        "tx-laptop-future" to goalTx(
            7,
            3_000_000L,
            "Croma exchange",
            "Shopping",
            ts = GOAL_NOW_MS + 5 * GOAL_DAY_MS,
        ),
    )

    @Test
    fun goal_in_progress_dark() =
        composeRule.captureGolden("goal-in-progress-dark", dark = true) {
            GoalFrame(goal = goaGoal, txById = goaTxs)
        }

    @Test
    fun goal_funded_light() =
        composeRule.captureGolden("goal-funded-light", dark = false) {
            GoalFrame(goal = emergencyGoal, txById = emergencyTxs)
        }

    @Test
    fun goal_overdue_empty_worst_case_dark() =
        composeRule.captureGolden("goal-overdue-empty-dark", dark = true) {
            GoalFrame(goal = weddingGoal, txById = emptyMap())
        }

    @Test
    fun goal_pending_contribution_light() =
        composeRule.captureGolden("goal-pending-contribution-light", dark = false) {
            GoalFrame(goal = laptopGoal, txById = laptopTxs)
        }

    @Composable
    private fun GoalFrame(goal: GoalRow, txById: Map<String, PlanTx>) {
        GoalDetailScreen(
            goal = goal,
            txById = txById,
            nowMs = GOAL_NOW_MS,
            stealth = false,
            onBack = {},
        )
    }
}

private const val GOAL_DAY_MS: Long = 86_400_000L

/** Frozen clock; every date below is an exact whole-day offset from it. */
private const val GOAL_NOW_MS: Long = 1_768_000_000_000L

/** Repository row mapped to Plan's math adapter, seeded through the shared fixture. */
private fun goalTx(
    id: Long,
    paise: Long,
    merchant: String,
    category: String,
    income: Boolean = false,
    ts: Long = GOAL_NOW_MS - id * GOAL_DAY_MS,
): PlanTx {
    val tx = sampleTx(id, paise, merchant, category, income = income, ts = ts)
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
