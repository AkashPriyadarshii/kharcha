package io.kharcha.nativeapp.screenshot

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.data.Reimbursement
import io.kharcha.data.ReimbursementDirection
import io.kharcha.nativeapp.ui.ReimbursementsScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Reimbursements visual contracts: a populated open ledger in both directions,
 * the honest empty state, stealth masking, and a worst-case mix of long names,
 * long notes, a settled record and a large amount. All data is fixed; the
 * screen takes records and reads no clock.
 * Record: gradlew.bat recordRoborazziDebug --tests "*ReimbursementsScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ReimbursementsScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    /** Two people, money in both directions, so nets and open rows both show. */
    private val openRecords = listOf(
        Reimbursement(
            id = "reimb-1",
            person = "Rahul",
            direction = ReimbursementDirection.OWED_TO_ME,
            amountPaise = 240_000L, // ₹2,400
            createdAtMs = 1_766_000_300_000L,
            note = "Dinner split at Toit",
        ),
        Reimbursement(
            id = "reimb-2",
            person = "Priya",
            direction = ReimbursementDirection.I_OWE,
            amountPaise = 125_000L, // ₹1,250
            createdAtMs = 1_766_000_200_000L,
            note = "Auto fare",
        ),
        Reimbursement(
            id = "reimb-3",
            person = "Rahul",
            direction = ReimbursementDirection.I_OWE,
            amountPaise = 85_050L, // ₹850.50
            createdAtMs = 1_766_000_100_000L,
            note = "Movie tickets",
        ),
        Reimbursement(
            id = "reimb-4",
            person = "Dad",
            direction = ReimbursementDirection.OWED_TO_ME,
            amountPaise = 1_800_000L, // ₹18,000
            createdAtMs = 1_765_999_900_000L,
            note = "Scooter service",
        ),
    )

    /** Near-cap person name and note, a settled record, and a big amount. */
    private val worstCaseRecords = listOf(
        Reimbursement(
            id = "reimb-10",
            person = "Lakshmi Narayanan Subramanian Iyer Krishnamurthy",
            direction = ReimbursementDirection.OWED_TO_ME,
            amountPaise = 8_500_000L, // ₹85,000
            createdAtMs = 1_766_000_400_000L,
            note = "Security deposit for the Koramangala flat, paid from my HDFC " +
                "account on her behalf while her NEFT transfer was stuck at the " +
                "branch; she will return it after the lease ends in March",
        ),
        Reimbursement(
            id = "reimb-11",
            person = "Mohammed Irfan",
            direction = ReimbursementDirection.I_OWE,
            amountPaise = 50_000_000L, // ₹5,00,000
            createdAtMs = 1_766_000_350_000L,
            note = "Wedding hall advance",
        ),
        Reimbursement(
            id = "reimb-12",
            person = "Ananya",
            direction = ReimbursementDirection.OWED_TO_ME,
            amountPaise = 3_499_900L, // ₹34,999
            createdAtMs = 1_766_000_250_000L,
            note = "Flight to Hyderabad",
            settledAtMs = 1_766_000_500_000L,
        ),
        Reimbursement(
            id = "reimb-13",
            person = "Chitti",
            direction = ReimbursementDirection.I_OWE,
            amountPaise = 90_000L, // ₹900
            createdAtMs = 1_766_000_150_000L,
            note = "Groceries",
        ),
    )

    @Test
    fun reimbursements_populated_dark() =
        composeRule.captureGolden("reimbursements-populated-dark", dark = true) {
            ReimbursementsScreen(
                records = openRecords,
                stealth = false,
                onBack = {},
                onSettle = { _ -> },
                onUndoSettle = { _ -> },
                onDelete = { _ -> },
                onAdd = { _, _, _, _ -> false },
            )
        }

    @Test
    fun reimbursements_empty_light() =
        composeRule.captureGolden("reimbursements-empty-light", dark = false) {
            ReimbursementsScreen(
                records = emptyList(),
                stealth = false,
                onBack = {},
                onSettle = { _ -> },
                onUndoSettle = { _ -> },
                onDelete = { _ -> },
                onAdd = { _, _, _, _ -> false },
            )
        }

    @Test
    fun reimbursements_stealth_dark() =
        composeRule.captureGolden("reimbursements-stealth-dark", dark = true) {
            ReimbursementsScreen(
                records = openRecords,
                stealth = true,
                onBack = {},
                onSettle = { _ -> },
                onUndoSettle = { _ -> },
                onDelete = { _ -> },
                onAdd = { _, _, _, _ -> false },
            )
        }

    @Test
    fun reimbursements_worst_case_light() =
        composeRule.captureGolden("reimbursements-worst-case-light", dark = false) {
            ReimbursementsScreen(
                records = worstCaseRecords,
                stealth = false,
                onBack = {},
                onSettle = { _ -> },
                onUndoSettle = { _ -> },
                onDelete = { _ -> },
                onAdd = { _, _, _, _ -> false },
            )
        }
}
