package io.kharcha.logic

import java.util.Collections
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleEngineTest {
    private fun baseTx(
        amountPaise: Long = 50000L,
        isIncome: Boolean = false,
        merchant: String = "Zomato",
        category: String = "Food",
        bank: String? = "HDFC",
        mask: String? = "1234",
    ) = RuleTxLike(amountPaise, isIncome, merchant, category, bank, mask)

    private fun cond(
        field: RuleField = RuleField.MERCHANT,
        op: String = "contains",
        value: Any? = "zom",
        connector: RuleConnector? = null,
    ) = RuleCondition(field, op, value, connector)

    private fun baseRule(
        id: String = "r1",
        name: String = "Rule one",
        enabled: Boolean = true,
        priority: Long = 1L,
        system: Boolean? = null,
        createdAtMs: Long = 1000L,
        conditions: List<RuleCondition> = listOf(cond()),
        actions: List<RuleAction> = listOf(RuleAction(RuleActionType.SET_CATEGORY, "Dining")),
    ) = SmartRule(id, name, enabled, priority, system, createdAtMs, conditions, actions)

    private fun amtRule(op: String, value: Any?, id: String = "a") =
        baseRule(id = id, conditions = listOf(cond(RuleField.AMOUNT_PAISE, op, value)))

    private fun condMap(overrides: Map<String, Any?> = emptyMap()): LinkedHashMap<String, Any?> =
        linkedMapOf<String, Any?>(
            "field" to "merchant",
            "op" to "contains",
            "value" to "zom",
        ).apply {
            putAll(overrides)
        }

    private fun ruleMap(overrides: Map<String, Any?> = emptyMap()): LinkedHashMap<String, Any?> =
        linkedMapOf<String, Any?>(
            "id" to "r1",
            "name" to "Rule one",
            "enabled" to true,
            "priority" to 1,
            "createdAtMs" to 1000,
            "conditions" to listOf(condMap()),
            "actions" to listOf(mapOf("type" to "setCategory", "value" to "Dining")),
        ).apply {
            putAll(overrides)
        }

    // 1
    @Test
    fun `FIELD_SPECS covers all six fields with their ops and value kinds`() {
        assertEquals(
            listOf("amountPaise", "bank", "category", "isIncome", "mask", "merchant"),
            RuleEngine.FIELD_SPECS.keys.map { it.wire }.sorted(),
        )
        assertEquals(
            listOf("eq", "gt", "gte", "lt", "lte", "between"),
            RuleEngine.FIELD_SPECS.getValue(RuleField.AMOUNT_PAISE).ops,
        )
        assertEquals(RuleValueKind.PAISE, RuleEngine.FIELD_SPECS.getValue(RuleField.AMOUNT_PAISE).valueKind)
        assertEquals(listOf("eq"), RuleEngine.FIELD_SPECS.getValue(RuleField.IS_INCOME).ops)
        assertEquals(RuleValueKind.BOOLEAN, RuleEngine.FIELD_SPECS.getValue(RuleField.IS_INCOME).valueKind)
        assertEquals(listOf("contains", "eq", "startsWith"), RuleEngine.FIELD_SPECS.getValue(RuleField.MERCHANT).ops)
        assertEquals(listOf("eq", "contains"), RuleEngine.FIELD_SPECS.getValue(RuleField.CATEGORY).ops)
        assertEquals(listOf("eq", "contains"), RuleEngine.FIELD_SPECS.getValue(RuleField.BANK).ops)
        assertEquals(listOf("eq", "contains"), RuleEngine.FIELD_SPECS.getValue(RuleField.MASK).ops)
    }

    // 2
    @Test
    fun `normalizeRuleText trims and lowercases`() {
        assertEquals("zomato", RuleEngine.normalizeRuleText("  ZoMaTo "))
        assertEquals("hdfc", RuleEngine.normalizeRuleText("HDFC"))
    }

    // 3
    @Test
    fun `validateRule accepts a minimal valid rule and normalizes it`() {
        val res = RuleEngine.validateRule(
            ruleMap(
                mapOf(
                    "name" to "  My rule  ",
                    "conditions" to listOf(condMap(mapOf("value" to "  ZOM ", "connector" to "OR"))),
                    "actions" to listOf(mapOf("type" to "setCategory", "value" to "  Dining ")),
                ),
            ),
        )
        assertTrue(res is ValidateRuleResult.Ok)
        val ok = (res as ValidateRuleResult.Ok).rule
        assertEquals("My rule", ok.name)
        assertEquals("ZOM", ok.conditions[0].value)
        assertNull(ok.conditions[0].connector)
        assertEquals("Dining", ok.actions[0].value)
    }

    // 4 (JS undefined has no distinct Kotlin equivalent beyond null)
    @Test
    fun `validateRule rejects non-objects`() {
        for (bad in listOf<Any?>(null, 42, "x", emptyList<Any>())) {
            val res = RuleEngine.validateRule(bad)
            assertTrue(res is ValidateRuleResult.Err)
            assertTrue((res as ValidateRuleResult.Err).errors.isNotEmpty())
        }
    }

    // 5
    @Test
    fun `validateRule checks id name priority createdAtMs enabled and system`() {
        assertTrue(RuleEngine.validateRule(ruleMap(mapOf("id" to "  "))) is ValidateRuleResult.Err)
        assertTrue(RuleEngine.validateRule(ruleMap(mapOf("id" to 7))) is ValidateRuleResult.Err)
        assertTrue(RuleEngine.validateRule(ruleMap(mapOf("name" to ""))) is ValidateRuleResult.Err)
        assertTrue(RuleEngine.validateRule(ruleMap(mapOf("name" to "x".repeat(61)))) is ValidateRuleResult.Err)
        assertTrue(RuleEngine.validateRule(ruleMap(mapOf("name" to "x".repeat(60)))) is ValidateRuleResult.Ok)
        assertTrue(RuleEngine.validateRule(ruleMap(mapOf("priority" to 1.5))) is ValidateRuleResult.Err)
        assertTrue(RuleEngine.validateRule(ruleMap(mapOf("priority" to "1"))) is ValidateRuleResult.Err)
        assertTrue(RuleEngine.validateRule(ruleMap(mapOf("createdAtMs" to -1))) is ValidateRuleResult.Err)
        assertTrue(RuleEngine.validateRule(ruleMap(mapOf("createdAtMs" to 1.2))) is ValidateRuleResult.Err)
        val noEnabled = ruleMap().apply { remove("enabled") }
        assertTrue(RuleEngine.validateRule(noEnabled) is ValidateRuleResult.Err)
        assertTrue(RuleEngine.validateRule(ruleMap(mapOf("enabled" to "yes"))) is ValidateRuleResult.Err)
        assertTrue(RuleEngine.validateRule(ruleMap(mapOf("system" to "yes"))) is ValidateRuleResult.Err)
        assertTrue(RuleEngine.validateRule(ruleMap(mapOf("system" to true))) is ValidateRuleResult.Ok)
    }

    // 6
    @Test
    fun `validateRule enforces conditions 1 to 10 and actions 1 to 5`() {
        assertTrue(RuleEngine.validateRule(ruleMap(mapOf("conditions" to emptyList<Any>()))) is ValidateRuleResult.Err)
        assertTrue(
            RuleEngine.validateRule(ruleMap(mapOf("conditions" to List(11) { condMap() }))) is ValidateRuleResult.Err,
        )
        assertTrue(RuleEngine.validateRule(ruleMap(mapOf("conditions" to "x"))) is ValidateRuleResult.Err)
        assertTrue(RuleEngine.validateRule(ruleMap(mapOf("actions" to emptyList<Any>()))) is ValidateRuleResult.Err)
        assertTrue(
            RuleEngine.validateRule(
                ruleMap(mapOf("actions" to List(6) { mapOf("type" to "setCategory", "value" to "Food") })),
            ) is ValidateRuleResult.Err,
        )
    }

    // 7
    @Test
    fun `validateRule rejects unknown fields at rule condition and action level`() {
        assertTrue(RuleEngine.validateRule(ruleMap(mapOf("bogus" to 1))) is ValidateRuleResult.Err)
        assertTrue(
            RuleEngine.validateRule(
                ruleMap(mapOf("conditions" to listOf(condMap(mapOf("bogus" to 1))))),
            ) is ValidateRuleResult.Err,
        )
        assertTrue(
            RuleEngine.validateRule(
                ruleMap(mapOf("actions" to listOf(mapOf("type" to "setCategory", "value" to "Food", "bogus" to 1)))),
            ) is ValidateRuleResult.Err,
        )
    }

    // 8
    @Test
    fun `validateRule rejects unknown fields and ops outside the field spec`() {
        assertTrue(
            RuleEngine.validateRule(
                ruleMap(mapOf("conditions" to listOf(condMap(mapOf("field" to "note"))))),
            ) is ValidateRuleResult.Err,
        )
        assertTrue(
            RuleEngine.validateRule(
                ruleMap(mapOf("conditions" to listOf(condMap(mapOf("field" to "amountPaise", "op" to "contains", "value" to 5))))),
            ) is ValidateRuleResult.Err,
        )
        assertTrue(
            RuleEngine.validateRule(
                ruleMap(mapOf("conditions" to listOf(condMap(mapOf("op" to "regex"))))),
            ) is ValidateRuleResult.Err,
        )
    }

    // 9 (JS Object.create prototype-inherited field on condition object has no Kotlin Map equivalent)
    @Test
    fun `validateRule rejects prototype field names as condition fields`() {
        for (field in listOf("toString", "constructor", "__proto__", "hasOwnProperty")) {
            val res = RuleEngine.validateRule(
                ruleMap(mapOf("conditions" to listOf(condMap(mapOf("field" to field))))),
            )
            assertTrue("field $field must be rejected", res is ValidateRuleResult.Err)
        }
    }

    // 10
    @Test
    fun `validateRule paise values must be safe integers non-negative`() {
        fun amt(value: Any?, op: String = "eq") =
            ruleMap(mapOf("conditions" to listOf(mapOf("field" to "amountPaise", "op" to op, "value" to value))))

        assertTrue(RuleEngine.validateRule(amt(-1)) is ValidateRuleResult.Err)
        assertTrue(RuleEngine.validateRule(amt(1.5)) is ValidateRuleResult.Err)
        assertTrue(RuleEngine.validateRule(amt("100")) is ValidateRuleResult.Err)
        assertTrue(RuleEngine.validateRule(amt(9_007_199_254_740_992L)) is ValidateRuleResult.Err)
        assertTrue(RuleEngine.validateRule(amt(0)) is ValidateRuleResult.Ok)
    }

    // 11
    @Test
    fun `validateRule between must be min max pair with min lte max`() {
        fun between(value: Any?) =
            ruleMap(mapOf("conditions" to listOf(mapOf("field" to "amountPaise", "op" to "between", "value" to value))))

        assertTrue(RuleEngine.validateRule(between(listOf(100, 200))) is ValidateRuleResult.Ok)
        assertTrue(RuleEngine.validateRule(between(listOf(200, 100))) is ValidateRuleResult.Err)
        assertTrue(RuleEngine.validateRule(between(listOf(100))) is ValidateRuleResult.Err)
        assertTrue(RuleEngine.validateRule(between(listOf(100, 200, 300))) is ValidateRuleResult.Err)
        assertTrue(RuleEngine.validateRule(between(100)) is ValidateRuleResult.Err)
        assertTrue(RuleEngine.validateRule(between(listOf(-1, 200))) is ValidateRuleResult.Err)
    }

    // 12
    @Test
    fun `validateRule isIncome value must be boolean`() {
        fun inc(value: Any?) =
            ruleMap(mapOf("conditions" to listOf(mapOf("field" to "isIncome", "op" to "eq", "value" to value))))

        assertTrue(RuleEngine.validateRule(inc(true)) is ValidateRuleResult.Ok)
        assertTrue(RuleEngine.validateRule(inc(false)) is ValidateRuleResult.Ok)
        assertTrue(RuleEngine.validateRule(inc("true")) is ValidateRuleResult.Err)
        assertTrue(RuleEngine.validateRule(inc(1)) is ValidateRuleResult.Err)
    }

    // 13
    @Test
    fun `validateRule string values must be non-empty trimmed capped at 120`() {
        assertTrue(
            RuleEngine.validateRule(ruleMap(mapOf("conditions" to listOf(condMap(mapOf("value" to "   ")))))) is ValidateRuleResult.Err,
        )
        assertTrue(
            RuleEngine.validateRule(
                ruleMap(mapOf("conditions" to listOf(condMap(mapOf("value" to "x".repeat(121)))))),
            ) is ValidateRuleResult.Err,
        )
        assertTrue(
            RuleEngine.validateRule(
                ruleMap(mapOf("conditions" to listOf(condMap(mapOf("value" to "x".repeat(120)))))),
            ) is ValidateRuleResult.Ok,
        )
        assertTrue(
            RuleEngine.validateRule(ruleMap(mapOf("conditions" to listOf(condMap(mapOf("value" to 42)))))) is ValidateRuleResult.Err,
        )
    }

    // 14
    @Test
    fun `validateRule allows bank eq empty but rejects bank contains empty`() {
        val bankEq = ruleMap(mapOf("conditions" to listOf(mapOf("field" to "bank", "op" to "eq", "value" to ""))))
        val res = RuleEngine.validateRule(bankEq)
        assertTrue(res is ValidateRuleResult.Ok)
        assertEquals("", (res as ValidateRuleResult.Ok).rule.conditions[0].value)
        assertTrue(
            RuleEngine.validateRule(
                ruleMap(mapOf("conditions" to listOf(mapOf("field" to "bank", "op" to "contains", "value" to "")))),
            ) is ValidateRuleResult.Err,
        )
    }

    // 15
    @Test
    fun `validateRule rejects exact duplicate conditions`() {
        val dup = ruleMap(
            mapOf("conditions" to listOf(condMap(), condMap(mapOf("connector" to "AND")))),
        )
        val res = RuleEngine.validateRule(dup)
        assertTrue(res is ValidateRuleResult.Err)
        val errors = (res as ValidateRuleResult.Err).errors
        assertTrue(errors.joinToString("; "), errors.any { it.contains("duplicate") })
    }

    // 16
    @Test
    fun `validateRule allows same condition with different connectors`() {
        val ok = ruleMap(
            mapOf(
                "conditions" to listOf(
                    condMap(mapOf("value" to "a")),
                    condMap(mapOf("value" to "a", "connector" to "OR")),
                ),
            ),
        )
        assertTrue(RuleEngine.validateRule(ok) is ValidateRuleResult.Ok)
    }

    // 17
    @Test
    fun `validateRule rejects invalid connectors`() {
        assertTrue(
            RuleEngine.validateRule(ruleMap(mapOf("conditions" to listOf(condMap(mapOf("connector" to "XOR")))))) is ValidateRuleResult.Err,
        )
        assertTrue(
            RuleEngine.validateRule(ruleMap(mapOf("conditions" to listOf(condMap(mapOf("connector" to "and")))))) is ValidateRuleResult.Err,
        )
    }

    // 18
    @Test
    fun `validateRule action value rules`() {
        fun withAction(a: Map<String, Any?>) = ruleMap(mapOf("actions" to listOf(a)))

        assertTrue(RuleEngine.validateRule(withAction(mapOf("type" to "setCategory", "value" to ""))) is ValidateRuleResult.Err)
        assertTrue(
            RuleEngine.validateRule(withAction(mapOf("type" to "setCategory", "value" to "x".repeat(61)))) is ValidateRuleResult.Err,
        )
        assertTrue(RuleEngine.validateRule(withAction(mapOf("type" to "setCategory"))) is ValidateRuleResult.Err)
        assertTrue(RuleEngine.validateRule(withAction(mapOf("type" to "renameMerchant", "value" to "  "))) is ValidateRuleResult.Err)
        assertTrue(
            RuleEngine.validateRule(withAction(mapOf("type" to "renameMerchant", "value" to "x".repeat(61)))) is ValidateRuleResult.Err,
        )
        assertTrue(
            RuleEngine.validateRule(withAction(mapOf("type" to "renameMerchant", "value" to "New Name"))) is ValidateRuleResult.Ok,
        )
        assertTrue(RuleEngine.validateRule(withAction(mapOf("type" to "blockSave", "value" to "x"))) is ValidateRuleResult.Err)
        assertTrue(RuleEngine.validateRule(withAction(mapOf("type" to "blockSave", "value" to null))) is ValidateRuleResult.Err)
        assertTrue(RuleEngine.validateRule(withAction(mapOf("type" to "blockSave"))) is ValidateRuleResult.Ok)
        assertTrue(RuleEngine.validateRule(withAction(mapOf("type" to "deleteTx"))) is ValidateRuleResult.Err)
    }

    // 19
    @Test
    fun `validateRule accumulates errors and caps them at 20`() {
        val bad = linkedMapOf<String, Any?>(
            "id" to "",
            "name" to "",
            "enabled" to "no",
            "priority" to 1.5,
            "createdAtMs" to -5,
            "conditions" to List(10) { mapOf("field" to "nope", "op" to "eq", "value" to 1) },
            "actions" to listOf(mapOf("type" to "nope"), mapOf("type" to "setCategory", "value" to "")),
            "extra" to 1,
        )
        val res = RuleEngine.validateRule(bad)
        assertTrue(res is ValidateRuleResult.Err)
        val errors = (res as ValidateRuleResult.Err).errors
        assertTrue("expected accumulation, got ${errors.size}", errors.size >= 5)
        assertTrue(errors.size <= 20)
    }

    // 20 (JS deepFreeze replaced with Collections.unmodifiableMap/List)
    @Test
    fun `validateRule does not mutate a frozen input`() {
        val frozenConditions = Collections.unmodifiableList(listOf(Collections.unmodifiableMap(condMap())))
        val frozenActions = Collections.unmodifiableList(
            listOf(Collections.unmodifiableMap(mapOf("type" to "setCategory", "value" to "Dining"))),
        )
        val input = Collections.unmodifiableMap(
            ruleMap(
                mapOf(
                    "name" to "  Pad  ",
                    "conditions" to frozenConditions,
                    "actions" to frozenActions,
                ),
            ),
        )
        val res = RuleEngine.validateRule(input)
        assertTrue(res is ValidateRuleResult.Ok)
        val ok = (res as ValidateRuleResult.Ok).rule
        assertEquals("  Pad  ", input["name"])
        assertEquals("Pad", ok.name)
        assertNotSame(ok.conditions, input["conditions"])
    }

    // 21
    @Test
    fun `engine amount ops eq gt gte lt lte true and false edges`() {
        val t = baseTx(amountPaise = 500L)
        assertEquals("a", RuleEngine.applyRules(listOf(amtRule("eq", 500L)), t).matchedRuleId)
        assertNull(RuleEngine.applyRules(listOf(amtRule("eq", 501L)), t).matchedRuleId)
        assertEquals("a", RuleEngine.applyRules(listOf(amtRule("gt", 499L)), t).matchedRuleId)
        assertNull(RuleEngine.applyRules(listOf(amtRule("gt", 500L)), t).matchedRuleId)
        assertEquals("a", RuleEngine.applyRules(listOf(amtRule("gte", 500L)), t).matchedRuleId)
        assertNull(RuleEngine.applyRules(listOf(amtRule("gte", 501L)), t).matchedRuleId)
        assertEquals("a", RuleEngine.applyRules(listOf(amtRule("lt", 501L)), t).matchedRuleId)
        assertNull(RuleEngine.applyRules(listOf(amtRule("lt", 500L)), t).matchedRuleId)
        assertEquals("a", RuleEngine.applyRules(listOf(amtRule("lte", 500L)), t).matchedRuleId)
        assertNull(RuleEngine.applyRules(listOf(amtRule("lte", 499L)), t).matchedRuleId)
    }

    // 22
    @Test
    fun `engine between is inclusive on both bounds`() {
        val r = listOf(amtRule("between", listOf(100L, 200L)))
        assertEquals("a", RuleEngine.applyRules(r, baseTx(amountPaise = 100L)).matchedRuleId)
        assertEquals("a", RuleEngine.applyRules(r, baseTx(amountPaise = 200L)).matchedRuleId)
        assertNull(RuleEngine.applyRules(r, baseTx(amountPaise = 99L)).matchedRuleId)
        assertNull(RuleEngine.applyRules(r, baseTx(amountPaise = 201L)).matchedRuleId)
    }

    // 23
    @Test
    fun `engine isIncome eq`() {
        val r = listOf(baseRule(conditions = listOf(cond(RuleField.IS_INCOME, "eq", true))))
        assertEquals("r1", RuleEngine.applyRules(r, baseTx(isIncome = true)).matchedRuleId)
        assertNull(RuleEngine.applyRules(r, baseTx(isIncome = false)).matchedRuleId)
    }

    // 24
    @Test
    fun `engine merchant contains eq startsWith are case and space normalized`() {
        val t = baseTx(merchant = "  ZOMATO Ltd ")
        val contains = listOf(baseRule(conditions = listOf(cond(op = "contains", value = "zomato"))))
        assertEquals("r1", RuleEngine.applyRules(contains, t).matchedRuleId)
        val eq = listOf(baseRule(conditions = listOf(cond(op = "eq", value = " zomato ltd "))))
        assertEquals("r1", RuleEngine.applyRules(eq, t).matchedRuleId)
        val eqMiss = listOf(baseRule(conditions = listOf(cond(op = "eq", value = "zomato"))))
        assertNull(RuleEngine.applyRules(eqMiss, t).matchedRuleId)
        val starts = listOf(baseRule(conditions = listOf(cond(op = "startsWith", value = "ZOM"))))
        assertEquals("r1", RuleEngine.applyRules(starts, t).matchedRuleId)
        val startsMiss = listOf(baseRule(conditions = listOf(cond(op = "startsWith", value = "mato"))))
        assertNull(RuleEngine.applyRules(startsMiss, t).matchedRuleId)
    }

    // 25
    @Test
    fun `engine category eq contains normalized`() {
        val t = baseTx(category = "Food & Dining")
        val eq = listOf(baseRule(conditions = listOf(cond(RuleField.CATEGORY, "eq", "food & dining"))))
        assertEquals("r1", RuleEngine.applyRules(eq, t).matchedRuleId)
        val contains = listOf(baseRule(conditions = listOf(cond(RuleField.CATEGORY, "contains", "DINING"))))
        assertEquals("r1", RuleEngine.applyRules(contains, t).matchedRuleId)
        val miss = listOf(baseRule(conditions = listOf(cond(RuleField.CATEGORY, "contains", "travel"))))
        assertNull(RuleEngine.applyRules(miss, t).matchedRuleId)
    }

    // 26
    @Test
    fun `engine bank eq empty matches empty and missing bank not a real bank`() {
        val r = listOf(baseRule(conditions = listOf(cond(RuleField.BANK, "eq", ""))))
        assertEquals("r1", RuleEngine.applyRules(r, baseTx(bank = "")).matchedRuleId)
        assertEquals("r1", RuleEngine.applyRules(r, baseTx(bank = null)).matchedRuleId)
        assertNull(RuleEngine.applyRules(r, baseTx(bank = "HDFC")).matchedRuleId)
    }

    // 27
    @Test
    fun `engine bank mask contains and mask eq are raw case insensitive compares`() {
        val bank = listOf(baseRule(conditions = listOf(cond(RuleField.BANK, "contains", "hdf"))))
        assertEquals("r1", RuleEngine.applyRules(bank, baseTx(bank = "HDFC Bank")).matchedRuleId)
        val maskEq = listOf(baseRule(conditions = listOf(cond(RuleField.MASK, "eq", "1234"))))
        assertEquals("r1", RuleEngine.applyRules(maskEq, baseTx(mask = "1234")).matchedRuleId)
        assertNull(RuleEngine.applyRules(maskEq, baseTx(mask = "9999")).matchedRuleId)
        val maskContains = listOf(baseRule(conditions = listOf(cond(RuleField.MASK, "contains", "23"))))
        assertEquals("r1", RuleEngine.applyRules(maskContains, baseTx(mask = "1234")).matchedRuleId)
        assertNull(RuleEngine.applyRules(maskEq, baseTx(mask = null)).matchedRuleId)
    }

    // 28
    @Test
    fun `engine connectors fold strictly left to right no precedence`() {
        val r = listOf(
            baseRule(
                conditions = listOf(
                    cond(RuleField.AMOUNT_PAISE, "gt", 0L),
                    cond(RuleField.MERCHANT, "contains", "zzz", RuleConnector.OR),
                    cond(RuleField.IS_INCOME, "eq", true, RuleConnector.AND),
                ),
            ),
        )
        assertNull(RuleEngine.applyRules(r, baseTx(isIncome = false)).matchedRuleId)
        assertEquals("r1", RuleEngine.applyRules(r, baseTx(isIncome = true)).matchedRuleId)
    }

    // 29
    @Test
    fun `engine missing connector defaults to AND`() {
        val r = listOf(
            baseRule(
                conditions = listOf(
                    cond(RuleField.AMOUNT_PAISE, "gt", 0L),
                    cond(RuleField.MERCHANT, "contains", "zzz"),
                ),
            ),
        )
        assertNull(RuleEngine.applyRules(r, baseTx()).matchedRuleId)
    }

    // 30
    @Test
    fun `engine ignores the first condition connector`() {
        val r = listOf(
            baseRule(
                conditions = listOf(
                    cond(RuleField.MERCHANT, "contains", "zzz", RuleConnector.OR),
                    cond(RuleField.AMOUNT_PAISE, "gt", 0L, RuleConnector.AND),
                ),
            ),
        )
        assertNull(RuleEngine.applyRules(r, baseTx()).matchedRuleId)
    }

    // 31
    @Test
    fun `engine first match wins by priority ascending`() {
        val later = baseRule(id = "p2", priority = 2L, actions = listOf(RuleAction(RuleActionType.SET_CATEGORY, "Second")))
        val first = baseRule(id = "p1", priority = 1L, actions = listOf(RuleAction(RuleActionType.SET_CATEGORY, "First")))
        val res = RuleEngine.applyRules(listOf(later, first), baseTx())
        assertEquals("p1", res.matchedRuleId)
        assertEquals("First", res.category)
    }

    // 32
    @Test
    fun `engine priority tie newest createdAtMs wins`() {
        val older = baseRule(id = "old", priority = 1L, createdAtMs = 100L)
        val newer = baseRule(id = "new", priority = 1L, createdAtMs = 200L)
        assertEquals("new", RuleEngine.applyRules(listOf(older, newer), baseTx()).matchedRuleId)
        assertEquals("new", RuleEngine.applyRules(listOf(newer, older), baseTx()).matchedRuleId)
    }

    // 33
    @Test
    fun `engine priority and createdAt tie id ascending wins`() {
        val b = baseRule(id = "b-rule", priority = 1L, createdAtMs = 100L)
        val a = baseRule(id = "a-rule", priority = 1L, createdAtMs = 100L)
        assertEquals("a-rule", RuleEngine.applyRules(listOf(b, a), baseTx()).matchedRuleId)
    }

    // 34
    @Test
    fun `engine skips disabled rules`() {
        val disabled = baseRule(id = "off", priority = 1L, enabled = false)
        val enabled = baseRule(id = "on", priority = 2L)
        assertEquals("on", RuleEngine.applyRules(listOf(disabled, enabled), baseTx()).matchedRuleId)
        assertNull(RuleEngine.applyRules(listOf(disabled), baseTx()).matchedRuleId)
    }

    // 35
    @Test
    fun `engine skips invalid rules that validateRule rejects`() {
        val invalid = baseRule(
            id = "bad",
            priority = 1L,
            conditions = listOf(cond(RuleField.AMOUNT_PAISE, "between", listOf(500L, 100L))),
        )
        val valid = baseRule(id = "good", priority = 2L)
        assertTrue(RuleEngine.validateRule(invalid) is ValidateRuleResult.Err)
        assertEquals("good", RuleEngine.applyRules(listOf(invalid, valid), baseTx()).matchedRuleId)
    }

    // 36
    @Test
    fun `engine blockSave blocks pre-save nulls category merchant later rules not consulted`() {
        val blocker = baseRule(
            id = "blocker",
            priority = 1L,
            actions = listOf(
                RuleAction(RuleActionType.SET_CATEGORY, "Nope"),
                RuleAction(RuleActionType.RENAME_MERCHANT, "Nope"),
                RuleAction(RuleActionType.BLOCK_SAVE),
            ),
        )
        val later = baseRule(id = "later", priority = 2L)
        val res = RuleEngine.applyRules(listOf(blocker, later), baseTx())
        assertEquals(ApplyRulesResult("blocker", true, null, null), res)
    }

    // 37
    @Test
    fun `engine last setCategory and renameMerchant action wins within a rule`() {
        val r = listOf(
            baseRule(
                actions = listOf(
                    RuleAction(RuleActionType.SET_CATEGORY, "First"),
                    RuleAction(RuleActionType.RENAME_MERCHANT, "Alpha"),
                    RuleAction(RuleActionType.SET_CATEGORY, "Second"),
                    RuleAction(RuleActionType.RENAME_MERCHANT, "Beta"),
                ),
            ),
        )
        val res = RuleEngine.applyRules(r, baseTx())
        assertEquals("Second", res.category)
        assertEquals("Beta", res.merchant)
        assertFalse(res.blocked)
    }

    // 38
    @Test
    fun `engine matched rule without set actions yields nulls but reports match`() {
        val r = listOf(baseRule(actions = listOf(RuleAction(RuleActionType.RENAME_MERCHANT, "Renamed"))))
        val res = RuleEngine.applyRules(r, baseTx())
        assertEquals("r1", res.matchedRuleId)
        assertNull(res.category)
        assertEquals("Renamed", res.merchant)
    }

    // 39
    @Test
    fun `engine no match and empty rule list yield all nulls`() {
        assertEquals(ApplyRulesResult(null, false, null, null), RuleEngine.applyRules(emptyList(), baseTx()))
        val miss = listOf(baseRule(conditions = listOf(cond(value = "zzz"))))
        assertEquals(ApplyRulesResult(null, false, null, null), RuleEngine.applyRules(miss, baseTx()))
    }

    // 40 (JS deepFreeze replaced with Collections.unmodifiableList + data class value snapshot)
    @Test
    fun `engine never mutates frozen tx or frozen rules including sort order`() {
        val second = baseRule(id = "second", priority = 2L, createdAtMs = 5L)
        val first = baseRule(id = "first", priority = 1L, createdAtMs = 5L)
        val rules = Collections.unmodifiableList(listOf(second, first))
        val frozenTx = baseTx()
        val rulesBefore = rules.toList()
        val txBefore = frozenTx.copy()
        val res = RuleEngine.applyRules(rules, frozenTx)
        assertEquals("first", res.matchedRuleId)
        assertEquals(rulesBefore, rules)
        assertEquals("second", rules[0].id)
        assertEquals(txBefore, frozenTx)
    }

    // 41
    @Test
    fun `canDeleteRule is false only for system rules`() {
        assertFalse(RuleEngine.canDeleteRule(baseRule(system = true)))
        assertTrue(RuleEngine.canDeleteRule(baseRule(system = false)))
        assertTrue(RuleEngine.canDeleteRule(baseRule(system = null)))
    }

    // Batch 2 regression tests beyond the 41 JS test blocks
    @Test
    fun `validateRule rejects explicit null for system and connector in untyped map`() {
        assertTrue(RuleEngine.validateRule(ruleMap(mapOf("system" to null))) is ValidateRuleResult.Err)
        assertTrue(
            RuleEngine.validateRule(
                ruleMap(mapOf("conditions" to listOf(condMap(mapOf("connector" to null))))),
            ) is ValidateRuleResult.Err,
        )
        assertTrue(RuleEngine.validateRule(baseRule(system = null)) is ValidateRuleResult.Ok)
        assertTrue(RuleEngine.validateRule(baseRule(conditions = listOf(cond(connector = null)))) is ValidateRuleResult.Ok)
    }

    @Test
    fun `validateRule rejects enum instances in untyped map`() {
        assertTrue(
            RuleEngine.validateRule(
                ruleMap(mapOf("conditions" to listOf(condMap(mapOf("field" to RuleField.MERCHANT))))),
            ) is ValidateRuleResult.Err,
        )
        assertTrue(
            RuleEngine.validateRule(
                ruleMap(mapOf("conditions" to listOf(condMap(mapOf("connector" to RuleConnector.AND))))),
            ) is ValidateRuleResult.Err,
        )
        assertTrue(
            RuleEngine.validateRule(
                ruleMap(mapOf("actions" to listOf(mapOf("type" to RuleActionType.BLOCK_SAVE)))),
            ) is ValidateRuleResult.Err,
        )
    }

    @Test
    fun `normalizeRuleText and validateRule use JS whitespace trimming`() {
        assertEquals("zomato", RuleEngine.normalizeRuleText("\u00A0\uFEFFZoMaTo\u2028\u2003"))
        assertTrue(RuleEngine.validateRule(ruleMap(mapOf("id" to "\u00A0\uFEFF"))) is ValidateRuleResult.Err)
        assertTrue(RuleEngine.validateRule(ruleMap(mapOf("name" to "\u2003\u202F"))) is ValidateRuleResult.Err)
        assertTrue(
            RuleEngine.validateRule(
                ruleMap(mapOf("conditions" to listOf(condMap(mapOf("value" to "\u00A0\u3000"))))),
            ) is ValidateRuleResult.Err,
        )
        assertTrue(
            RuleEngine.validateRule(
                ruleMap(mapOf("actions" to listOf(mapOf("type" to "setCategory", "value" to "\uFEFF\u00A0")))),
            ) is ValidateRuleResult.Err,
        )
        val res = RuleEngine.validateRule(
            ruleMap(
                mapOf(
                    "id" to "\u00A0r1\uFEFF",
                    "name" to "\u2003My rule\u2028",
                    "conditions" to listOf(condMap(mapOf("value" to "\u00A0ZOM\u3000"))),
                    "actions" to listOf(mapOf("type" to "setCategory", "value" to "\u202FDining\uFEFF")),
                ),
            ),
        )
        assertTrue(res is ValidateRuleResult.Ok)
        val ok = (res as ValidateRuleResult.Ok).rule
        assertEquals("r1", ok.id)
        assertEquals("My rule", ok.name)
        assertEquals("ZOM", ok.conditions[0].value)
        assertEquals("Dining", ok.actions[0].value)
    }

    @Test
    fun `validateRule dupKey handles escaped control chars and lone surrogates`() {
        val dupControl = ruleMap(
            mapOf(
                "conditions" to listOf(
                    condMap(mapOf("value" to "a\nb\tc\u0007")),
                    condMap(mapOf("value" to "a\nb\tc\u0007", "connector" to "AND")),
                ),
            ),
        )
        assertTrue(RuleEngine.validateRule(dupControl) is ValidateRuleResult.Err)

        val distinctControl = ruleMap(
            mapOf(
                "conditions" to listOf(
                    condMap(mapOf("value" to "a\nb")),
                    condMap(mapOf("value" to "a\\nb")),
                    condMap(mapOf("value" to "a\rb")),
                    condMap(mapOf("value" to "a\bb")),
                    condMap(mapOf("value" to "a\u000Cb")),
                    condMap(mapOf("value" to "a\u0001b")),
                ),
            ),
        )
        assertTrue(RuleEngine.validateRule(distinctControl) is ValidateRuleResult.Ok)

        val dupLoneSurrogate = ruleMap(
            mapOf(
                "conditions" to listOf(
                    condMap(mapOf("value" to "x\uD800y")),
                    condMap(mapOf("value" to "x\uD800y", "connector" to "AND")),
                ),
            ),
        )
        assertTrue(RuleEngine.validateRule(dupLoneSurrogate) is ValidateRuleResult.Err)

        val distinctSurrogates = ruleMap(
            mapOf(
                "conditions" to listOf(
                    condMap(mapOf("value" to "x\uD800y")),
                    condMap(mapOf("value" to "x\\ud800y")),
                    condMap(mapOf("value" to "x\uDC00y")),
                    condMap(mapOf("value" to "x\uD83D\uDE00y")),
                ),
            ),
        )
        assertTrue(RuleEngine.validateRule(distinctSurrogates) is ValidateRuleResult.Ok)
    }

    @Test
    fun `validateRule accepts integral safe Doubles like JS numbers`() {
        val ok = RuleEngine.validateRule(
            ruleMap(
                mapOf(
                    "priority" to 1.0,
                    "createdAtMs" to 5.0,
                    "conditions" to listOf(mapOf("field" to "amountPaise", "op" to "eq", "value" to 100.0)),
                ),
            ),
        )
        assertTrue(ok is ValidateRuleResult.Ok)
        val rule = (ok as ValidateRuleResult.Ok).rule
        assertEquals(1L, rule.priority)
        assertEquals(5L, rule.createdAtMs)
        assertEquals(100L, rule.conditions[0].value)

        val between = RuleEngine.validateRule(
            ruleMap(
                mapOf(
                    "conditions" to listOf(
                        mapOf("field" to "amountPaise", "op" to "between", "value" to listOf(100.0, 200.0)),
                    ),
                ),
            ),
        )
        assertTrue(between is ValidateRuleResult.Ok)
        assertEquals(listOf(100L, 200L), (between as ValidateRuleResult.Ok).rule.conditions[0].value)

        // Non-integral, non-finite and unsafe Doubles stay rejected.
        for (bad in listOf<Any?>(
            1.5,
            Double.NaN,
            Double.POSITIVE_INFINITY,
            Double.NEGATIVE_INFINITY,
            9_007_199_254_740_992.0,
            -9_007_199_254_740_992.0,
        )) {
            assertTrue("priority $bad", RuleEngine.validateRule(ruleMap(mapOf("priority" to bad))) is ValidateRuleResult.Err)
        }

        // Matching reads Double values through the same coercion.
        assertEquals("a", RuleEngine.applyRules(listOf(amtRule("eq", 500.0)), baseTx(amountPaise = 500L)).matchedRuleId)
    }

    @Test
    fun `validateRule names an absent op as undefined and an explicit null as null`() {
        val absent = RuleEngine.validateRule(
            ruleMap(mapOf("conditions" to listOf(mapOf("field" to "merchant", "value" to "zom")))),
        )
        assertTrue(absent is ValidateRuleResult.Err)
        assertTrue((absent as ValidateRuleResult.Err).errors.any { it.contains("op 'undefined'") })

        val explicitNull = RuleEngine.validateRule(
            ruleMap(mapOf("conditions" to listOf(mapOf("field" to "merchant", "op" to null, "value" to "zom")))),
        )
        assertTrue(explicitNull is ValidateRuleResult.Err)
        assertTrue((explicitNull as ValidateRuleResult.Err).errors.any { it.contains("op 'null'") })
    }

    @Test
    fun `validateRule caps accumulated errors at 20 when more than 20 occur`() {
        val bad = linkedMapOf<String, Any?>(
            "id" to "",
            "name" to "",
            "enabled" to "no",
            "priority" to 1.5,
            "createdAtMs" to -5,
            "conditions" to List(10) { mapOf("field" to "nope", "op" to "eq", "value" to 1) },
            "actions" to listOf(mapOf("type" to "nope"), mapOf("type" to "setCategory", "value" to "")),
            "extra1" to 1,
            "extra2" to 2,
            "extra3" to 3,
            "extra4" to 4,
            "extra5" to 5,
        )
        val res = RuleEngine.validateRule(bad)
        assertTrue(res is ValidateRuleResult.Err)
        assertEquals(20, (res as ValidateRuleResult.Err).errors.size)
    }

    // ---- renameCategoryInRule (JS renameCustomCategory rules remap) ----

    @Test
    fun `renameCategoryInRule remaps category conditions and setCategory actions only`() {
        val rule = baseRule(
            conditions = listOf(
                cond(RuleField.CATEGORY, "eq", "Pets"),
                cond(RuleField.CATEGORY, "contains", "Pets", RuleConnector.OR),
                cond(RuleField.MERCHANT, "contains", "Pets", RuleConnector.AND),
            ),
            actions = listOf(
                RuleAction(RuleActionType.SET_CATEGORY, "Pets"),
                RuleAction(RuleActionType.RENAME_MERCHANT, "Pets"),
                RuleAction(RuleActionType.BLOCK_SAVE),
            ),
        )
        val next = RuleEngine.renameCategoryInRule(rule, "Pets", "Animals")
        assertEquals(listOf("Animals", "Animals", "Pets"), next.conditions.map { it.value })
        assertEquals(listOf("eq", "contains", "contains"), next.conditions.map { it.op })
        assertEquals(RuleConnector.OR, next.conditions[1].connector)
        assertEquals(RuleConnector.AND, next.conditions[2].connector)
        assertEquals(listOf("Animals", "Pets", null), next.actions.map { it.value })
        assertEquals(rule.id, next.id)
        assertEquals(rule.priority, next.priority)
        assertTrue(RuleEngine.validateRule(next) is ValidateRuleResult.Ok)
    }

    @Test
    fun `renameCategoryInRule leaves unrelated rules identical`() {
        val rule = baseRule(
            conditions = listOf(cond(RuleField.MERCHANT, "contains", "zomato")),
            actions = listOf(RuleAction(RuleActionType.SET_CATEGORY, "Dining")),
        )
        assertSame(rule, RuleEngine.renameCategoryInRule(rule, "Pets", "Animals"))
        assertSame(rule, RuleEngine.renameCategoryInRule(rule, "Pets", "Pets"))
    }

    @Test
    fun `renameCategoryInRule matches exactly case-sensitively after trimming`() {
        val lower = baseRule(
            conditions = listOf(cond(RuleField.CATEGORY, "eq", "pets")),
            actions = listOf(RuleAction(RuleActionType.SET_CATEGORY, "PETS")),
        )
        assertSame(lower, RuleEngine.renameCategoryInRule(lower, "Pets", "Animals"))

        val padded = baseRule(
            conditions = listOf(cond(RuleField.CATEGORY, "eq", "  Pets  ")),
            actions = listOf(RuleAction(RuleActionType.SET_CATEGORY, " Pets")),
        )
        val next = RuleEngine.renameCategoryInRule(padded, "Pets", "Animals")
        assertEquals("Animals", next.conditions[0].value)
        assertEquals("Animals", next.actions[0].value)
    }

    @Test
    fun `renameCategoryInRule keeps the original when the remap would not validate`() {
        val actionRule = baseRule(actions = listOf(RuleAction(RuleActionType.SET_CATEGORY, "Pets")))
        assertSame(actionRule, RuleEngine.renameCategoryInRule(actionRule, "Pets", "x".repeat(61)))

        val conditionRule = baseRule(conditions = listOf(cond(RuleField.CATEGORY, "eq", "Pets")))
        assertSame(conditionRule, RuleEngine.renameCategoryInRule(conditionRule, "Pets", "x".repeat(121)))
    }

    @Test
    fun `renameCategoryInRule ignores non-string condition values`() {
        val rule = baseRule(conditions = listOf(cond(RuleField.CATEGORY, "eq", null)))
        assertSame(rule, RuleEngine.renameCategoryInRule(rule, "Pets", "Animals"))
    }
}
