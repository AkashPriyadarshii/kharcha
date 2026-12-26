package io.kharcha.nativeapp.screenshot

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.logic.SplitLogic
import io.kharcha.nativeapp.ui.RecentExpense
import io.kharcha.nativeapp.ui.SettlementLine
import io.kharcha.nativeapp.ui.SplitActions
import io.kharcha.nativeapp.ui.SplitMode
import io.kharcha.nativeapp.ui.SplitParticipant
import io.kharcha.nativeapp.ui.SplitScreen
import io.kharcha.nativeapp.ui.SplitScreenState
import io.kharcha.nativeapp.ui.SplitUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Split visual contracts: populated bill split, honest empty state, normal
 * settlement list, and the blocked settlement with UPI/log errors.
 * Record: gradlew.bat recordRoborazziDebug --tests "*SplitScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class SplitScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val noopActions = SplitActions(
        onModeChange = {},
        onBillChange = {},
        onPeopleChange = {},
        onPeopleStep = {},
        onPresetPeople = {},
        onUseRecent = {},
        onNameChange = { _, _ -> },
        onBalanceChange = { _, _ -> },
        onToggleSign = {},
        onAddParticipant = {},
        onRemoveParticipant = {},
        onResetParticipants = {},
        onVpaChange = { _, _ -> },
        onPayViaUpi = { _, _ -> },
        onLogSettlement = {},
    )

    @Test
    fun split_bill_populated_dark() = composeRule.captureGolden("split-bill-populated-dark", dark = true) {
        SplitScreen(
            uiState = SplitUiState(
                mode = SplitMode.SPLIT,
                billRupees = "1200.00",
                peopleInput = "3",
                participants = listOf(
                    SplitParticipant(id = "p-1", name = "Asha"),
                    SplitParticipant(id = "p-2", name = "Ravi"),
                    SplitParticipant(id = "p-3", name = "Meera"),
                ),
                splitParts = listOf(40_000L, 40_000L, 40_000L),
                recentExpenses = listOf(
                    RecentExpense(id = 9L, merchant = "Swiggy", amountPaise = 120_000L),
                    RecentExpense(id = 10L, merchant = "BigBasket", amountPaise = 87_450L),
                ),
            ),
            actions = noopActions,
        )
    }

    @Test
    fun split_empty_light() = composeRule.captureGolden("split-empty-light", dark = false) {
        SplitScreen(uiState = SplitUiState(mode = SplitMode.SPLIT), actions = noopActions)
    }

    @Test
    fun split_settle_populated_dark() = composeRule.captureGolden("split-settle-populated-dark", dark = true) {
        SplitScreen(
            uiState = SplitUiState(
                mode = SplitMode.SETTLE,
                participants = listOf(
                    SplitParticipant(id = "p-1", name = "Asha", netRupees = "-600"),
                    SplitParticipant(id = "p-2", name = "Ravi", netRupees = "350"),
                    SplitParticipant(id = "p-3", name = "Meera", netRupees = "250"),
                ),
                prepared = SplitLogic.PreparedBalances(
                    parsed = listOf(
                        SplitLogic.PreparedBalance(id = "p-1", name = "Asha", netBalancePaise = -60_000L),
                        SplitLogic.PreparedBalance(id = "p-2", name = "Ravi", netBalancePaise = 35_000L),
                        SplitLogic.PreparedBalance(id = "p-3", name = "Meera", netBalancePaise = 25_000L),
                    ),
                    sumPaise = 0L,
                    hasNonZero = true,
                    hasInvalid = false,
                    invalidLabels = emptyList(),
                ),
                settlements = listOf(
                    SettlementLine(
                        debtorId = "p-1",
                        debtorName = "Asha",
                        creditorId = "p-2",
                        creditorName = "Ravi",
                        amountPaise = 35_000L,
                    ),
                    SettlementLine(
                        debtorId = "p-1",
                        debtorName = "Asha",
                        creditorId = "p-3",
                        creditorName = "Meera",
                        amountPaise = 25_000L,
                    ),
                ),
                payeeVpaByCreditorId = mapOf(
                    "p-2" to "ravi@okhdfcbank",
                    "p-3" to "meera@okicici",
                ),
            ),
            actions = noopActions,
        )
    }

    @Test
    fun split_settle_blocked_dark() = composeRule.captureGolden("split-settle-blocked-dark", dark = true) {
        SplitScreen(
            uiState = SplitUiState(
                mode = SplitMode.SETTLE,
                participants = listOf(
                    SplitParticipant(id = "p-1", name = "Asha", netRupees = "-600"),
                    SplitParticipant(id = "p-2", name = "Ravi", netRupees = "700"),
                    SplitParticipant(id = "p-3", name = "", netRupees = "12x"),
                ),
                prepared = SplitLogic.PreparedBalances(
                    parsed = listOf(
                        SplitLogic.PreparedBalance(id = "p-1", name = "Asha", netBalancePaise = -60_000L),
                        SplitLogic.PreparedBalance(id = "p-2", name = "Ravi", netBalancePaise = 70_000L),
                        SplitLogic.PreparedBalance(id = "p-3", name = "Person 3", netBalancePaise = 0L),
                    ),
                    sumPaise = 10_000L,
                    hasNonZero = true,
                    hasInvalid = true,
                    invalidLabels = listOf("Person 3"),
                ),
                settlements = listOf(
                    SettlementLine(
                        debtorId = "p-1",
                        debtorName = "Asha",
                        creditorId = "p-2",
                        creditorName = "Ravi",
                        amountPaise = 35_000L,
                    ),
                    SettlementLine(
                        debtorId = "p-1",
                        debtorName = "Asha",
                        creditorId = "p-3",
                        creditorName = "Person 3",
                        amountPaise = 25_000L,
                    ),
                ),
                sumBlocked = true,
                payeeVpaByCreditorId = mapOf("p-2" to "ravi@okhdfcbank"),
                upiError = SplitScreenState.INVALID_VPA_MESSAGE,
                logError = "Couldn't log the settlement. Try again.",
                loggedKeys = setOf("p-1->p-2:35000"),
                loggingKeys = setOf("p-1->p-3:25000"),
            ),
            actions = noopActions,
        )
    }
}
