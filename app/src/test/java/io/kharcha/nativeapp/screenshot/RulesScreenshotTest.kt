package io.kharcha.nativeapp.screenshot

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.logic.RuleAction
import io.kharcha.logic.RuleActionType
import io.kharcha.logic.RuleCondition
import io.kharcha.logic.RuleConnector
import io.kharcha.logic.RuleField
import io.kharcha.logic.SmartRule
import io.kharcha.nativeapp.ui.RulesScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Rules visual contracts: populated list (on/off/system), template-only empty state,
 * and the worst case (long name, armed delete, many conditions).
 * Record: gradlew.bat recordRoborazziDebug --tests "*RulesScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class RulesScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun rule(
        id: String,
        name: String,
        enabled: Boolean = true,
        priority: Long = 1L,
        system: Boolean? = null,
        conditions: List<RuleCondition> = emptyList(),
        actions: List<RuleAction> = emptyList(),
    ) = SmartRule(
        id = id,
        name = name,
        enabled = enabled,
        priority = priority,
        system = system,
        createdAtMs = 1_766_000_000_000L,
        conditions = conditions,
        actions = actions,
    )

    private val rules = listOf(
        rule(
            id = "r1",
            name = "Food from Swiggy",
            priority = 3L,
            conditions = listOf(RuleCondition(RuleField.MERCHANT, "contains", "Swiggy")),
            actions = listOf(RuleAction(RuleActionType.SET_CATEGORY, "Food")),
        ),
        rule(
            id = "r2",
            name = "Big spends",
            enabled = false,
            priority = 2L,
            conditions = listOf(
                RuleCondition(RuleField.AMOUNT_PAISE, "between", listOf(100_000L, 500_000L)),
            ),
            actions = listOf(RuleAction(RuleActionType.SET_CATEGORY, "Shopping")),
        ),
        rule(
            id = "r3",
            name = "Salary credit",
            priority = 1L,
            conditions = listOf(RuleCondition(RuleField.IS_INCOME, "eq", true)),
            actions = listOf(RuleAction(RuleActionType.SET_CATEGORY, "Income")),
        ),
        rule(
            id = "r4",
            name = "Block spam",
            priority = 0L,
            system = true,
            conditions = listOf(
                RuleCondition(RuleField.MERCHANT, "startsWith", "SPAM"),
                RuleCondition(RuleField.BANK, "eq", "", connector = RuleConnector.OR),
            ),
            actions = listOf(RuleAction(RuleActionType.BLOCK_SAVE)),
        ),
    )

    private val usage = mapOf("r1" to 42L, "r2" to 0L, "r3" to 1L)

    private val worstCase = listOf(
        rule(
            id = "r-long",
            name = "Categorise every UPI payment from the corner shop",
            priority = 9L,
            conditions = listOf(
                RuleCondition(RuleField.MERCHANT, "contains", "Corner Shop"),
                RuleCondition(RuleField.CATEGORY, "eq", "Groceries", connector = RuleConnector.AND),
                RuleCondition(RuleField.BANK, "eq", "HDFC", connector = RuleConnector.OR),
                RuleCondition(RuleField.MASK, "eq", "1234", connector = RuleConnector.AND),
                RuleCondition(RuleField.AMOUNT_PAISE, "gte", 5_000L, connector = RuleConnector.AND),
                RuleCondition(RuleField.AMOUNT_PAISE, "lte", 900_000L, connector = RuleConnector.AND),
            ),
            actions = listOf(
                RuleAction(RuleActionType.SET_CATEGORY, "Groceries"),
                RuleAction(RuleActionType.RENAME_MERCHANT, "Corner Shop"),
            ),
        ),
        rule(
            id = "r-empty",
            name = "Draft rule",
            enabled = false,
            priority = 5L,
        ),
    )

    @Test
    fun rules_populated_dark() = composeRule.captureGolden("rules-populated-dark", dark = true) {
        RulesScreen(
            rules = rules,
            usage = usage,
            confirmDeleteId = null,
            onBack = {},
            onAdd = {},
            onTemplate = {},
            onOpen = {},
            onToggle = { _, _ -> },
            onArmDelete = {},
            onDelete = {},
        )
    }

    @Test
    fun rules_empty_light() = composeRule.captureGolden("rules-empty-light", dark = false) {
        RulesScreen(
            rules = emptyList(),
            usage = emptyMap(),
            confirmDeleteId = null,
            onBack = {},
            onAdd = {},
            onTemplate = {},
            onOpen = {},
            onToggle = { _, _ -> },
            onArmDelete = {},
            onDelete = {},
        )
    }

    @Test
    fun rules_worst_case_armed_dark() =
        composeRule.captureGolden("rules-worst-case-armed-dark", dark = true) {
            RulesScreen(
                rules = worstCase,
                usage = mapOf("r-long" to 1_234L, "r-empty" to 0L),
                confirmDeleteId = "r-long",
                onBack = {},
                onAdd = {},
                onTemplate = {},
                onOpen = {},
                onToggle = { _, _ -> },
                onArmDelete = {},
                onDelete = {},
            )
        }
}
