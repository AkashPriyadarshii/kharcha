package io.kharcha.nativeapp.screenshot

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import io.kharcha.logic.RuleActionType
import io.kharcha.logic.RuleConnector
import io.kharcha.logic.RuleField
import io.kharcha.nativeapp.theme.KharchaTheme
import io.kharcha.nativeapp.ui.ActionDraft
import io.kharcha.nativeapp.ui.ConditionDraft
import io.kharcha.nativeapp.ui.RuleDraft
import io.kharcha.nativeapp.ui.RuleEditScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Rule editor visual contracts: a populated existing rule, the untouched new-rule
 * starter, the 10-condition/5-action worst case, and the post-submit error state.
 * Fixed drafts only - [RuleEditScreen] never reads the clock while rendering.
 * Record: gradlew.bat recordRoborazziDebug --tests "*RuleEditScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class RuleEditScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val populatedDraft = RuleDraft(
        id = "rule-1",
        name = "Food from Swiggy",
        priorityText = "10",
        enabled = true,
        conditions = listOf(
            ConditionDraft(field = RuleField.MERCHANT, op = "contains", valueText = "Swiggy"),
            ConditionDraft(
                field = RuleField.AMOUNT_PAISE,
                op = "between",
                connector = RuleConnector.AND,
                valueText = "10000",
                secondValueText = "50000",
            ),
            ConditionDraft(
                field = RuleField.IS_INCOME,
                op = "eq",
                connector = RuleConnector.OR,
                booleanValue = false,
            ),
        ),
        actions = listOf(
            ActionDraft(type = RuleActionType.SET_CATEGORY, valueText = "Food"),
            ActionDraft(type = RuleActionType.RENAME_MERCHANT, valueText = "Swiggy"),
        ),
        createdAtMs = 1_766_000_000_000L,
    )

    private val worstCaseDraft = RuleDraft(
        id = "rule-long",
        name = "Categorise every UPI payment from the corner shop near the office",
        priorityText = "9007199254740991",
        enabled = true,
        conditions = listOf(
            ConditionDraft(field = RuleField.MERCHANT, op = "contains", valueText = "Corner Shop"),
            ConditionDraft(
                field = RuleField.CATEGORY,
                op = "eq",
                connector = RuleConnector.AND,
                valueText = "Groceries",
            ),
            ConditionDraft(field = RuleField.BANK, op = "eq", connector = RuleConnector.OR, valueText = "HDFC"),
            ConditionDraft(field = RuleField.MASK, op = "eq", connector = RuleConnector.AND, valueText = "1234"),
            ConditionDraft(
                field = RuleField.AMOUNT_PAISE,
                op = "between",
                connector = RuleConnector.OR,
                valueText = "10000",
                secondValueText = "900000",
            ),
            ConditionDraft(field = RuleField.IS_INCOME, op = "eq", connector = RuleConnector.AND, booleanValue = true),
            ConditionDraft(field = RuleField.MERCHANT, op = "startsWith", connector = RuleConnector.AND, valueText = "UPI"),
            ConditionDraft(field = RuleField.CATEGORY, op = "contains", connector = RuleConnector.OR, valueText = "Food"),
            ConditionDraft(field = RuleField.BANK, op = "contains", connector = RuleConnector.AND, valueText = "ICICI"),
            ConditionDraft(field = RuleField.MASK, op = "contains", connector = RuleConnector.AND, valueText = "5678"),
        ),
        actions = listOf(
            ActionDraft(type = RuleActionType.SET_CATEGORY, valueText = "Groceries"),
            ActionDraft(type = RuleActionType.RENAME_MERCHANT, valueText = "Corner Shop"),
            ActionDraft(type = RuleActionType.BLOCK_SAVE),
            ActionDraft(type = RuleActionType.SET_CATEGORY, valueText = "Food"),
            ActionDraft(type = RuleActionType.RENAME_MERCHANT, valueText = "Swiggy"),
        ),
        createdAtMs = 1_766_000_000_000L,
    )

    /** Name, priority, one condition and one action are all invalid on purpose. */
    private val invalidDraft = RuleDraft(
        id = "rule-bad",
        name = "",
        priorityText = "high",
        conditions = listOf(
            ConditionDraft(field = RuleField.MERCHANT, op = "contains", valueText = ""),
            ConditionDraft(
                field = RuleField.AMOUNT_PAISE,
                op = "between",
                connector = RuleConnector.AND,
                valueText = "500",
                secondValueText = "100",
            ),
        ),
        actions = listOf(ActionDraft(type = RuleActionType.SET_CATEGORY, valueText = "")),
    )

    @Test
    fun rule_edit_populated_dark() = composeRule.captureGolden("rule-edit-populated-dark", dark = true) {
        RuleEditScreen(draft = populatedDraft, onDraftChange = {}, onBack = {}, onSave = {})
    }

    @Test
    fun rule_edit_new_light() = composeRule.captureGolden("rule-edit-new-light", dark = false) {
        RuleEditScreen(draft = RuleDraft(), onDraftChange = {}, onBack = {}, onSave = {})
    }

    @Test
    fun rule_edit_worst_case_dark() = composeRule.captureGolden("rule-edit-worst-case-dark", dark = true) {
        RuleEditScreen(draft = worstCaseDraft, onDraftChange = {}, onBack = {}, onSave = {})
    }

    /**
     * Field errors only render after the editor's internal `submitted` flag flips,
     * so this one golden taps "Save rule" before capturing instead of using
     * [captureGolden]'s capture-immediately helper.
     */
    @Test
    fun rule_edit_validation_errors_dark() {
        composeRule.setContent {
            KharchaTheme(darkTheme = true) {
                Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                    RuleEditScreen(draft = invalidDraft, onDraftChange = {}, onBack = {}, onSave = {})
                }
            }
        }
        composeRule.onNodeWithText("Save rule").performScrollTo().performClick()
        composeRule.onRoot().captureRoboImage("src/test/screenshots/rule-edit-validation-errors-dark.png")
    }
}
