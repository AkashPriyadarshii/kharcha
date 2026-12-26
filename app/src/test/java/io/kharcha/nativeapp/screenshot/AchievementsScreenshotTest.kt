package io.kharcha.nativeapp.screenshot

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.nativeapp.ui.ACHIEVEMENT_CATALOGUE
import io.kharcha.nativeapp.ui.AchievementRow
import io.kharcha.nativeapp.ui.AchievementsScreen
import io.kharcha.nativeapp.ui.AchievementsUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Achievements visual contracts: mixed unlocked/locked rows, the honest empty
 * state, a worst case with every badge unlocked, and the error empty state.
 * All rows are fixed data built from the real catalogue; the screen reads no
 * clock (the ViewModel's nowMsProvider is not exercised here), and the
 * celebration overlay is deliberately excluded because its confetti is random.
 * Record: gradlew.bat recordRoborazziDebug --tests "*AchievementsScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class AchievementsScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    /**
     * One fully specified row for the catalogue entry [id]: title and blurb come
     * from the real catalogue, the unlock flag follows [unlockedAtMs], and the
     * status line is fixed text (never formatted from the clock or zone).
     */
    private fun catalogRow(
        id: String,
        unlockedAtMs: Long? = null,
        statusLine: String,
    ): AchievementRow {
        val entry = ACHIEVEMENT_CATALOGUE.first { it.id == id }
        return AchievementRow(
            id = entry.id,
            title = entry.title,
            blurb = entry.blurb,
            unlocked = unlockedAtMs != null,
            unlockedAtMs = unlockedAtMs,
            statusLine = statusLine,
        )
    }

    /** Typical history: three badges earned, two still showing progress hints. */
    private val mixedRows = listOf(
        catalogRow("first-transaction", unlockedAtMs = 1_763_596_800_000L, statusLine = "Unlocked 20 Nov 2025"),
        catalogRow("week-of-logging", unlockedAtMs = 1_764_547_200_000L, statusLine = "Unlocked 1 Dec 2025"),
        catalogRow("month-of-logging", statusLine = "12 of 20 days"),
        catalogRow("first-hundred-transactions", statusLine = "37 of 100 transactions"),
        catalogRow("big-saver-month", unlockedAtMs = 1_765_756_800_000L, statusLine = "Unlocked 15 Dec 2025"),
    )

    /** Worst case: every badge unlocked, so the summary reads 5 of 5. */
    private val allUnlockedRows = listOf(
        catalogRow("first-transaction", unlockedAtMs = 1_763_596_800_000L, statusLine = "Unlocked 20 Nov 2025"),
        catalogRow("week-of-logging", unlockedAtMs = 1_764_547_200_000L, statusLine = "Unlocked 1 Dec 2025"),
        catalogRow("month-of-logging", unlockedAtMs = 1_765_324_800_000L, statusLine = "Unlocked 10 Dec 2025"),
        catalogRow("first-hundred-transactions", unlockedAtMs = 1_765_756_800_000L, statusLine = "Unlocked 15 Dec 2025"),
        catalogRow("big-saver-month", unlockedAtMs = 1_766_188_800_000L, statusLine = "Unlocked 20 Dec 2025"),
    )

    @Test
    fun achievements_mixed_dark() = composeRule.captureGolden("achievements-mixed-dark", dark = true) {
        AchievementsScreen(
            uiState = AchievementsUiState(isLoading = false, rows = mixedRows),
            onBack = {},
        )
    }

    @Test
    fun achievements_empty_light() = composeRule.captureGolden("achievements-empty-light", dark = false) {
        AchievementsScreen(
            uiState = AchievementsUiState(isLoading = false, rows = emptyList()),
            onBack = {},
        )
    }

    @Test
    fun achievements_all_unlocked_dark() =
        composeRule.captureGolden("achievements-all-unlocked-dark", dark = true) {
            AchievementsScreen(
                uiState = AchievementsUiState(isLoading = false, rows = allUnlockedRows),
                onBack = {},
            )
        }

    @Test
    fun achievements_error_dark() = composeRule.captureGolden("achievements-error-dark", dark = true) {
        AchievementsScreen(
            uiState = AchievementsUiState(
                isLoading = false,
                rows = emptyList(),
                error = "Couldn't load achievements.",
            ),
            onBack = {},
            onRetry = {},
        )
    }
}
