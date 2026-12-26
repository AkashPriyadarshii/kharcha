package io.kharcha.nativeapp.ui

import io.kharcha.logic.RuleActionType
import io.kharcha.logic.RuleConnector
import io.kharcha.logic.RuleField
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleEditorStateTest {

    private fun validDraft(): RuleDraft = RuleDraft(
        name = "Swiggy",
        priorityText = "100",
        conditions = listOf(
            ConditionDraft(field = RuleField.MERCHANT, op = "contains", valueText = "swiggy"),
        ),
        actions = listOf(ActionDraft(type = RuleActionType.SET_CATEGORY, valueText = "Food")),
    )

    @Test
    fun blankDraftIsInvalidAndMapsToFieldErrors() {
        val errors = validateDraft(RuleDraft())
        assertTrue(errors.any { it.startsWith("name ") })
        val mapped = mapFieldErrors(errors)
        assertEquals("Give this rule a name.", mapped.name)
        assertNotNull(mapped.actionByIndex[0])
    }

    @Test
    fun validDraftProducesNormalizedRule() {
        val draft = validDraft().copy(name = "  Swiggy  ")
        assertTrue(validateDraft(draft).isEmpty())
        val rule = validateDraftRule(draft)
        assertNotNull(rule)
        assertEquals("Swiggy", rule!!.name)
        assertEquals(100L, rule.priority)
        assertEquals("swiggy", rule.conditions.single().value)
    }

    @Test
    fun invalidAmountMapsToConditionRow() {
        val draft = validDraft().copy(
            conditions = listOf(
                ConditionDraft(field = RuleField.AMOUNT_PAISE, op = "gt", valueText = "abc"),
            ),
        )
        assertEquals("Enter a valid amount.", mapFieldErrors(validateDraft(draft)).conditionByIndex[0])
    }

    @Test
    fun duplicateConditionMapsToSecondRow() {
        val first = ConditionDraft(field = RuleField.MERCHANT, op = "contains", valueText = "swiggy")
        val draft = validDraft().copy(
            conditions = listOf(first, first.copy(connector = RuleConnector.AND)),
        )
        assertEquals(
            "This duplicates an earlier condition.",
            mapFieldErrors(validateDraft(draft)).conditionByIndex[1],
        )
    }

    @Test
    fun invalidPriorityMapsToPriorityField() {
        val mapped = mapFieldErrors(validateDraft(validDraft().copy(priorityText = "12x")))
        assertEquals("Enter a whole number for priority.", mapped.priority)
    }

    @Test
    fun blockSaveActionDropsStaleValue() {
        val cleared = validDraft().copy(actions = listOf(ActionDraft(RuleActionType.BLOCK_SAVE, "stale")))
            .setActionType(0, RuleActionType.BLOCK_SAVE)
        assertEquals("", cleared.actions.single().valueText)
        val rule = validateDraftRule(cleared)
        assertNotNull(rule)
        assertEquals(RuleActionType.BLOCK_SAVE, rule!!.actions.single().type)
        assertNull(rule.actions.single().value)
    }

    @Test
    fun fieldChangeResetsOperatorAndValues() {
        val draft = RuleDraft(
            conditions = listOf(
                ConditionDraft(
                    field = RuleField.AMOUNT_PAISE,
                    op = "between",
                    valueText = "1",
                    secondValueText = "2",
                ),
            ),
        )
        val next = draft.setConditionField(0, RuleField.IS_INCOME)
        assertEquals("eq", next.conditions.single().op)
        assertEquals("", next.conditions.single().valueText)
        assertEquals("", next.conditions.single().secondValueText)
    }

    @Test
    fun removeFirstConditionRenormalizesConnectors() {
        val draft = validDraft().copy(
            conditions = listOf(
                ConditionDraft(field = RuleField.MERCHANT, op = "contains", valueText = "a"),
                ConditionDraft(field = RuleField.MERCHANT, op = "contains", valueText = "b", connector = RuleConnector.OR),
                ConditionDraft(field = RuleField.MERCHANT, op = "contains", valueText = "c", connector = RuleConnector.AND),
            ),
        )
        val next = draft.removeCondition(0)
        assertNull(next.conditions[0].connector)
        assertEquals(RuleConnector.AND, next.conditions[1].connector)
    }

    @Test
    fun betweenMinGreaterThanMaxMapsToConditionRow() {
        val draft = validDraft().copy(
            conditions = listOf(
                ConditionDraft(
                    field = RuleField.AMOUNT_PAISE,
                    op = "between",
                    valueText = "200",
                    secondValueText = "100",
                ),
            ),
        )
        assertEquals(
            "Min must be less than or equal to max.",
            mapFieldErrors(validateDraft(draft)).conditionByIndex[0],
        )
    }

    @Test
    fun emptyConditionsAndActionsMapToCountErrors() {
        val draft = validDraft().copy(conditions = emptyList(), actions = emptyList())
        val mapped = mapFieldErrors(validateDraft(draft))
        assertEquals("A rule needs between 1 and 10 conditions.", mapped.conditionsCount)
        assertEquals("A rule needs between 1 and 5 actions.", mapped.actionsCount)
    }

    @Test
    fun newRuleIdAvoidsCollisions() {
        val base = newRuleId(emptySet(), 1000L, "ab")
        assertEquals("rule-1000-ab", base)
        assertEquals("rule-1000-ab-1", newRuleId(setOf(base), 1000L, "ab"))
    }

    @Test
    fun draftFromRuleRoundTrips() {
        val rule = validateDraftRule(validDraft())!!
        assertEquals(rule, validateDraftRule(draftFromRule(rule)))
    }

    @Test
    fun sortRulesForDisplayUsesEngineOrder() {
        val rule = validateDraftRule(validDraft())!!
        val a = rule.copy(id = "a", priority = 5, createdAtMs = 1)
        val b = rule.copy(id = "b", priority = 5, createdAtMs = 2)
        val c = rule.copy(id = "c", priority = 1, createdAtMs = 0)
        assertEquals(listOf("c", "b", "a"), sortRulesForDisplay(listOf(a, b, c)).map { it.id })
    }
}
