package io.kharcha.nativeapp.screenshot

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.logic.CategoryEntry
import io.kharcha.nativeapp.ui.CategoriesScreen
import io.kharcha.nativeapp.ui.CategoryRenameFeedback
import io.kharcha.nativeapp.ui.categorySections
import io.kharcha.nativeapp.ui.mergeCategoryRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Categories visual contracts: populated registry, honest empty custom section,
 * worst-case registry (hidden rows, limits, parent link, error feedback) and a
 * saved-limit confirmation.
 * Record: gradlew.bat recordRoborazziDebug --tests "*CategoriesScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class CategoriesScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val custom = listOf(
        CategoryEntry("pets", "Pets", null, system = false, hidden = false, sortOrder = 100),
        CategoryEntry("food-delivery", "Food delivery", "food", system = false, hidden = false, sortOrder = 101),
        CategoryEntry("rent", "Rent", null, system = false, hidden = false, sortOrder = 102),
        CategoryEntry("kids-school", "Kids school", null, system = false, hidden = false, sortOrder = 103),
    )

    private val limits = mapOf(
        "food" to 500_000L, // Rs 5,000
        "groceries" to 800_000L, // Rs 8,000
        "transport" to 250_000L, // Rs 2,500
        "pets" to 300_000L, // Rs 3,000
        "rent" to 1_800_000L, // Rs 18,000
    )

    private val counts = mapOf(
        "food" to 14,
        "groceries" to 9,
        "transport" to 22,
        "bills" to 4,
        "shopping" to 6,
        "food delivery" to 11,
        "pets" to 2,
        "rent" to 1,
    )

    private fun sections(hiddenIds: Set<String> = emptySet()) = categorySections(
        entries = mergeCategoryRegistry(custom, hiddenIds = hiddenIds),
        limitsPaise = limits,
        counts = counts,
    )

    @Test
    fun categories_populated_dark() = composeRule.captureGolden("categories-populated-dark", dark = true) {
        CategoriesScreen(
            sections = sections(),
            onBack = {},
            onCreate = {},
            onRename = {},
            onToggleHidden = {},
        )
    }

    @Test
    fun categories_empty_light() = composeRule.captureGolden("categories-empty-light", dark = false) {
        CategoriesScreen(
            sections = categorySections(entries = mergeCategoryRegistry(emptyList())),
            onBack = {},
            onCreate = {},
            onRename = {},
            onToggleHidden = {},
        )
    }

    @Test
    fun categories_worst_case_dark() = composeRule.captureGolden("categories-worst-case-dark", dark = true) {
        CategoriesScreen(
            sections = sections(hiddenIds = setOf("subscriptions", "pets")),
            status = CategoryRenameFeedback(
                message = "Renamed 12 transactions, but 2 budgets could not be saved.",
                isError = true,
            ),
            onBack = {},
            onCreate = {},
            onRename = {},
            onToggleHidden = {},
        )
    }

    @Test
    fun categories_limit_saved_light() = composeRule.captureGolden("categories-limit-saved-light", dark = false) {
        CategoriesScreen(
            sections = sections(),
            status = CategoryRenameFeedback(message = "Updated limit for Food.", isError = false),
            onBack = {},
            onCreate = {},
            onRename = {},
            onToggleHidden = {},
        )
    }
}
