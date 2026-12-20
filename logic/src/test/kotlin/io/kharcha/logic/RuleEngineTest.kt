package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleEngineTest {
    private fun baseRule(
        id: String = "r1",
        name: String = "Coffee",
        enabled: Boolean = true,
        priority: Long = 10L,
        system: Boolean? = null,
        createdAtMs: Long = 1000L,
        conditions: List<RuleCondition> = listOf(RuleCondition(RuleField.MERCHANT, "contains", "starbucks")),
        actions: List<RuleAction> = listOf(RuleAction(RuleActionType.SET_CATEGORY, "Food")),
    ) = SmartRule(id, name, enabled, priority, system, createdAtMs, conditions, actions)

    private fun baseTx(
        amountPaise: Long = 50000L,
        isIncome: Boolean = false,
        merchant: String = "Starbucks India",
        category: String = "Other",
        bank: String? = "HDFC",
        mask: String? = "1234",
    ) = RuleTxLike(amountPaise, isIncome, merchant, category, bank, mask)

    @Test
    fun `validateRule accepts valid rule and trims strings`() {
        val res = RuleEngine.validateRule(
            baseRule(
                id = "  r1  ",
                name = "  Coffee  ",
                conditions = listOf(RuleCondition(RuleField.MERCHANT, "contains", "  Starbucks  ", RuleConnector.OR)),
                actions = listOf(RuleAction(RuleActionType.SET_CATEGORY, "  Food  ")),
            ),
        )
        assertTrue(res is ValidateRuleResult.Ok)
        val rule = (res as ValidateRuleResult.Ok).rule
        assertEquals("r1", rule.id)
        assertEquals("Coffee", rule.name)
        assertEquals("Starbucks", rule.conditions[0].value)
        assertNull(rule.conditions[0].connector)
        assertEquals("Food", rule.actions[0].value)
    }

    @Test
    fun `validateRule rejects invalid map inputs`() {
        assertTrue(RuleEngine.validateRule("junk") is ValidateRuleResult.Err)
        assertTrue(
            RuleEngine.validateRule(
                mapOf(
                    "id" to "r1",
                    "name" to "Bad",
                    "enabled" to true,
                    "priority" to 1,
                    "createdAtMs" to 0,
                    "extra" to true,
                    "conditions" to listOf(mapOf("field" to "merchant", "op" to "eq", "value" to "x")),
                    "actions" to listOf(mapOf("type" to "blockSave")),
                ),
            ) is ValidateRuleResult.Err,
        )
    }

    @Test
    fun `validateRule bank eq empty string exception and duplicate check`() {
        val ok = RuleEngine.validateRule(
            baseRule(conditions = listOf(RuleCondition(RuleField.BANK, "eq", "   "))),
        )
        assertTrue(ok is ValidateRuleResult.Ok)
        assertEquals("", (ok as ValidateRuleResult.Ok).rule.conditions[0].value)

        val dup = RuleEngine.validateRule(
            baseRule(
                conditions = listOf(
                    RuleCondition(RuleField.MERCHANT, "eq", "Swiggy"),
                    RuleCondition(RuleField.MERCHANT, "eq", "Swiggy", RuleConnector.AND),
                ),
            ),
        )
        assertTrue(dup is ValidateRuleResult.Err)
    }

    @Test
    fun `validateRule between min gt max and blockSave with value rejected`() {
        val badBetween = RuleEngine.validateRule(
            baseRule(conditions = listOf(RuleCondition(RuleField.AMOUNT_PAISE, "between", listOf(200L, 100L)))),
        )
        assertTrue(badBetween is ValidateRuleResult.Err)

        val badBlock = RuleEngine.validateRule(
            baseRule(actions = listOf(RuleAction(RuleActionType.BLOCK_SAVE, "nope"))),
        )
        assertTrue(badBlock is ValidateRuleResult.Err)
    }

    @Test
    fun `applyRules orders by priority asc then createdAtMs desc then id asc`() {
        val rOld = baseRule(id = "a", priority = 10L, createdAtMs = 100L, actions = listOf(RuleAction(RuleActionType.SET_CATEGORY, "Old")))
        val rNew = baseRule(id = "z", priority = 10L, createdAtMs = 200L, actions = listOf(RuleAction(RuleActionType.SET_CATEGORY, "New")))
        val rHigh = baseRule(id = "m", priority = 1L, createdAtMs = 50L, actions = listOf(RuleAction(RuleActionType.SET_CATEGORY, "High")))

        assertEquals("m", RuleEngine.applyRules(listOf(rOld, rNew, rHigh), baseTx()).matchedRuleId)
        assertEquals("z", RuleEngine.applyRules(listOf(rOld, rNew), baseTx()).matchedRuleId)
    }

    @Test
    fun `applyRules supports AND OR connectors and last action wins`() {
        val r = baseRule(
            conditions = listOf(
                RuleCondition(RuleField.MERCHANT, "eq", "nomatch"),
                RuleCondition(RuleField.AMOUNT_PAISE, "between", listOf(1000L, 60000L), RuleConnector.OR),
            ),
            actions = listOf(
                RuleAction(RuleActionType.SET_CATEGORY, "First"),
                RuleAction(RuleActionType.SET_CATEGORY, "Second"),
                RuleAction(RuleActionType.RENAME_MERCHANT, "Starbucks"),
            ),
        )
        val res = RuleEngine.applyRules(listOf(r), baseTx())
        assertEquals(ApplyRulesResult("r1", false, "Second", "Starbucks"), res)
    }

    @Test
    fun `applyRules blockSave returns blocked with null category and merchant`() {
        val r = baseRule(
            actions = listOf(
                RuleAction(RuleActionType.SET_CATEGORY, "Food"),
                RuleAction(RuleActionType.BLOCK_SAVE),
            ),
        )
        val res = RuleEngine.applyRules(listOf(r), baseTx())
        assertEquals(ApplyRulesResult("r1", true, null, null), res)
    }

    @Test
    fun `canDeleteRule respects system flag`() {
        assertTrue(RuleEngine.canDeleteRule(baseRule(system = null)))
        assertTrue(RuleEngine.canDeleteRule(baseRule(system = false)))
        assertFalse(RuleEngine.canDeleteRule(baseRule(system = true)))
    }
}
