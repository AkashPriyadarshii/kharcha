package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleApplyPastTest {
    private fun cond(
        field: RuleField = RuleField.MERCHANT,
        op: String = "contains",
        value: Any? = "zom",
        connector: RuleConnector? = null,
    ) = RuleCondition(field, op, value, connector)

    private fun rule(
        id: String = "r1",
        name: String = "Rule one",
        enabled: Boolean = true,
        priority: Long = 1L,
        system: Boolean? = null,
        createdAtMs: Long = 1000L,
        conditions: List<RuleCondition> = listOf(cond()),
        actions: List<RuleAction> = listOf(RuleAction(RuleActionType.SET_CATEGORY, "Dining")),
    ) = SmartRule(id, name, enabled, priority, system, createdAtMs, conditions, actions)

    private fun okRule(
        id: String,
        name: String = "Rule one",
        enabled: Boolean = true,
        priority: Long = 1L,
        system: Boolean? = null,
        createdAtMs: Long = 1000L,
        conditions: List<RuleCondition> = listOf(cond()),
        actions: List<RuleAction> = listOf(RuleAction(RuleActionType.SET_CATEGORY, "Dining")),
    ) = rule(id, name, enabled, priority, system, createdAtMs, conditions, actions)

    /** Past-transaction shape the store carries: bankName/accountMask, not bank/mask. */
    private data class PastTx(
        val id: String = "t0",
        override val amountPaise: Long = 50000L,
        override val isIncome: Boolean = false,
        override val merchant: String = "Zomato",
        override val category: String = "Food",
        override val bankName: String? = "HDFC",
        override val accountMask: String? = "1234",
        override val isDeleted: Boolean? = false,
        override val userEdited: Boolean? = null,
        val note: String? = null,
    ) : RulePastTx<PastTx> {
        override fun withRuleFields(category: String, merchant: String): PastTx =
            copy(category = category, merchant = merchant)
    }

    private fun pastTx(
        id: String = "t0",
        amountPaise: Long = 50000L,
        isIncome: Boolean = false,
        merchant: String = "Zomato",
        category: String = "Food",
        bankName: String? = "HDFC",
        accountMask: String? = "1234",
        isDeleted: Boolean? = false,
        userEdited: Boolean? = null,
        note: String? = null,
    ) = PastTx(id, amountPaise, isIncome, merchant, category, bankName, accountMask, isDeleted, userEdited, note)

    private fun likeTx(t: PastTx) = RuleTxLike(
        amountPaise = t.amountPaise,
        isIncome = t.isIncome,
        merchant = t.merchant,
        category = t.category,
        bank = t.bankName ?: "",
        mask = t.accountMask ?: "",
    )

    /** Raw JS-shaped rule object (preserves key order and allows extra keys like usageCount). */
    private fun ruleMapOf(rule: SmartRule): LinkedHashMap<String, Any?> =
        linkedMapOf<String, Any?>(
            "id" to rule.id,
            "name" to rule.name,
            "enabled" to rule.enabled,
            "priority" to rule.priority,
            "createdAtMs" to rule.createdAtMs,
            "conditions" to rule.conditions.map { c ->
                linkedMapOf<String, Any?>(
                    "field" to c.field.wire,
                    "op" to c.op,
                    "value" to c.value,
                ).apply {
                    if (c.connector != null) put("connector", c.connector.wire)
                }
            },
            "actions" to rule.actions.map { a ->
                linkedMapOf<String, Any?>(
                    "type" to a.type.wire,
                ).apply {
                    if (a.value != null) put("value", a.value)
                }
            },
        ).apply {
            if (rule.system != null) put("system", rule.system)
        }

    private fun jsonOf(value: Any?): String = RuleJson.stringify(value)

    // 1
    @Test
    fun `apply-to-past category override matches live applyRules parity`() {
        val rules = listOf(rule())
        val t = pastTx()
        val live = RuleEngine.applyRules(rules, likeTx(t))
        val out = RuleApplyPast.applyRulesToPast(rules, listOf(t))
        assertEquals(live.category, out.txs[0].category)
        assertEquals("Dining", out.txs[0].category)
        assertEquals("Zomato", out.txs[0].merchant)
        assertEquals(1, out.changedCount)
        assertEquals(0, out.blockedCount)
        assertEquals(listOf(RulePerRuleCount("r1", 1, 1)), out.perRule)
    }

    // 2
    @Test
    fun `apply-to-past renameMerchant parity, other fields preserved on the copy`() {
        val rules = listOf(rule(actions = listOf(RuleAction(RuleActionType.RENAME_MERCHANT, "Zomato Ltd"))))
        val t = pastTx(note = "keep me")
        val live = RuleEngine.applyRules(rules, likeTx(t))
        val out = RuleApplyPast.applyRulesToPast(rules, listOf(t))
        assertEquals(live.merchant, out.txs[0].merchant)
        assertEquals("Food", out.txs[0].category)
        assertEquals("HDFC", out.txs[0].bankName)
        assertEquals("1234", out.txs[0].accountMask)
        assertEquals("keep me", out.txs[0].note)
        assertEquals("t0", out.txs[0].id)
        assertNotSame(out.txs[0], t)
        assertEquals("Zomato", t.merchant)
    }

    // 3
    @Test
    fun `apply-to-past combined setCategory + renameMerchant in one rule`() {
        val rules = listOf(
            rule(
                actions = listOf(
                    RuleAction(RuleActionType.SET_CATEGORY, "Dining Out"),
                    RuleAction(RuleActionType.RENAME_MERCHANT, "Zomato India"),
                ),
            ),
        )
        val out = RuleApplyPast.applyRulesToPast(rules, listOf(pastTx()))
        assertEquals("Dining Out", out.txs[0].category)
        assertEquals("Zomato India", out.txs[0].merchant)
        assertEquals(1, out.changedCount)
    }

    // 4
    @Test
    fun `apply-to-past first match wins by engine order (priority asc)`() {
        val rules = listOf(
            rule(id = "second", priority = 2L, actions = listOf(RuleAction(RuleActionType.SET_CATEGORY, "Second"))),
            rule(id = "first", priority = 1L, actions = listOf(RuleAction(RuleActionType.SET_CATEGORY, "First"))),
        )
        val out = RuleApplyPast.applyRulesToPast(rules, listOf(pastTx()))
        assertEquals("First", out.txs[0].category)
        assertEquals(listOf(RulePerRuleCount("first", 1, 1)), out.perRule)
    }

    // 5
    @Test
    fun `apply-to-past blockSave counts blocked but never deletes or rewrites the row`() {
        val rules = listOf(
            rule(
                id = "blocker",
                priority = 1L,
                actions = listOf(
                    RuleAction(RuleActionType.SET_CATEGORY, "Nope"),
                    RuleAction(RuleActionType.BLOCK_SAVE),
                ),
            ),
            rule(id = "later", priority = 2L),
        )
        val t1 = pastTx(id = "t1")
        val t2 = pastTx(id = "t2", merchant = "zomato again")
        val out = RuleApplyPast.applyRulesToPast(rules, listOf(t1, t2))
        assertEquals(2, out.txs.size)
        assertSame(t1, out.txs[0])
        assertSame(t2, out.txs[1])
        assertEquals(2, out.blockedCount)
        assertEquals(0, out.changedCount)
        assertEquals(listOf(RulePerRuleCount("blocker", 2, 0)), out.perRule)
    }

    // 6
    @Test
    fun `apply-to-past deleted rows are skipped entirely (same ref, never counted, never resurrected)`() {
        val rules = listOf(
            rule(id = "changer", priority = 1L),
            rule(
                id = "blocker",
                priority = 2L,
                conditions = listOf(cond(value = "zom")),
                actions = listOf(RuleAction(RuleActionType.BLOCK_SAVE)),
            ),
        )
        val dead = pastTx(id = "dead", isDeleted = true)
        val live = pastTx(id = "live")
        val out = RuleApplyPast.applyRulesToPast(rules, listOf(dead, live))
        assertSame(dead, out.txs[0])
        assertEquals(true, out.txs[0].isDeleted)
        assertEquals("Food", out.txs[0].category)
        assertEquals(1, out.changedCount)
        assertEquals(0, out.blockedCount)
        assertEquals(listOf(RulePerRuleCount("changer", 1, 1)), out.perRule)
    }

    // 7
    @Test
    fun `apply-to-past userEdited rows are skipped entirely (never overwritten by rules)`() {
        val rules = listOf(rule(id = "changer", priority = 1L))
        val manual = pastTx(id = "manual", userEdited = true)
        val auto = pastTx(id = "auto")
        val out = RuleApplyPast.applyRulesToPast(rules, listOf(manual, auto))
        assertSame(manual, out.txs[0])
        assertEquals("Food", out.txs[0].category)
        assertEquals("Dining", out.txs[1].category)
        assertEquals(1, out.changedCount)
        assertEquals(listOf(RulePerRuleCount("changer", 1, 1)), out.perRule)
    }

    // 8
    @Test
    fun `apply-to-past deletedStack-shaped rows (no isDeleted flag) transform, its userEdited rows skip`() {
        // The store's deletedStack holds the original live objects (isDeleted
        // untouched), so the apply path passes that array separately and the
        // transform must reach those rows; userEdited deleted rows still skip.
        val rules = listOf(rule(id = "changer", priority = 1L))
        val dead = pastTx(id = "dead", note = "keep me", isDeleted = null)
        val deadManual = pastTx(id = "dead-manual", userEdited = true, isDeleted = null)
        val out = RuleApplyPast.applyRulesToPast(rules, listOf(dead, deadManual))
        assertEquals("Dining", out.txs[0].category)
        assertEquals("keep me", out.txs[0].note)
        assertNotSame(out.txs[0], dead)
        assertSame(deadManual, out.txs[1])
        assertEquals(1, out.changedCount)
    }

    // 9
    @Test
    fun `apply-to-past no-match rows keep identity, result array is always new`() {
        val rules = listOf(rule(conditions = listOf(cond(value = "zzz"))))
        val t = pastTx()
        val input = listOf(t)
        val out = RuleApplyPast.applyRulesToPast(rules, input)
        assertNotSame(out.txs, input)
        assertSame(t, out.txs[0])
        assertEquals(0, out.changedCount)
        assertEquals(emptyList<RulePerRuleCount>(), out.perRule)
    }

    // 10
    @Test
    fun `apply-to-past match whose outcome equals current values counts matched, not changed`() {
        val rules = listOf(
            rule(
                actions = listOf(
                    RuleAction(RuleActionType.SET_CATEGORY, "Food"),
                    RuleAction(RuleActionType.RENAME_MERCHANT, "Zomato"),
                ),
            ),
        )
        val t = pastTx()
        val out = RuleApplyPast.applyRulesToPast(rules, listOf(t))
        assertSame(t, out.txs[0])
        assertEquals(0, out.changedCount)
        assertEquals(listOf(RulePerRuleCount("r1", 1, 0)), out.perRule)
    }

    // 11
    @Test
    fun `apply-to-past bank-mask mapping bankName fallback and accountMask fallback`() {
        val noBankRule = rule(
            id = "nobank",
            priority = 1L,
            conditions = listOf(cond(field = RuleField.BANK, op = "eq", value = "")),
            actions = listOf(RuleAction(RuleActionType.SET_CATEGORY, "NoBank")),
        )
        val hdfcRule = rule(
            id = "hdfc",
            priority = 2L,
            conditions = listOf(cond(field = RuleField.BANK, op = "eq", value = "hdfc")),
            actions = listOf(RuleAction(RuleActionType.SET_CATEGORY, "HdfcCat")),
        )
        val maskRule = rule(
            id = "mask1234",
            priority = 3L,
            conditions = listOf(cond(field = RuleField.MASK, op = "eq", value = "1234")),
            actions = listOf(RuleAction(RuleActionType.SET_CATEGORY, "MaskCat")),
        )
        val rules = listOf(maskRule, hdfcRule, noBankRule)
        val noBank = pastTx(id = "a", bankName = null, accountMask = null)
        val withBank = pastTx(id = "b", bankName = "HDFC", accountMask = "1234")
        val out = RuleApplyPast.applyRulesToPast(rules, listOf(noBank, withBank))
        assertEquals("NoBank", out.txs[0].category)
        assertEquals("HdfcCat", out.txs[1].category)
        assertEquals(
            listOf(
                RulePerRuleCount("nobank", 1, 1),
                RulePerRuleCount("hdfc", 1, 1),
            ),
            out.perRule,
        )
    }

    // 12
    @Test
    fun `apply-to-past perRule counts exact and ordered priority asc, createdAtMs desc, id asc`() {
        fun mk(id: String, priority: Long, createdAtMs: Long, needle: String) = rule(
            id = id,
            priority = priority,
            createdAtMs = createdAtMs,
            conditions = listOf(cond(value = needle)),
            actions = listOf(RuleAction(RuleActionType.SET_CATEGORY, "Cat-$id")),
        )
        val rules = listOf(
            mk("b-id", 1L, 100L, "beta"),
            mk("a-id", 1L, 100L, "alpha"),
            mk("new-rule", 1L, 200L, "gamma"),
            mk("p0-rule", 0L, 50L, "delta"),
        )
        // Encounter order is the reverse of engine order on purpose.
        val txs = listOf(
            pastTx(id = "1", merchant = "beta store"),
            pastTx(id = "2", merchant = "alpha store"),
            pastTx(id = "3", merchant = "gamma store"),
            pastTx(id = "4", merchant = "delta store"),
            pastTx(id = "5", merchant = "beta again"),
        )
        val out = RuleApplyPast.applyRulesToPast(rules, txs)
        assertEquals(
            listOf(
                RulePerRuleCount("p0-rule", 1, 1),
                RulePerRuleCount("new-rule", 1, 1),
                RulePerRuleCount("a-id", 1, 1),
                RulePerRuleCount("b-id", 2, 2),
            ),
            out.perRule,
        )
        assertEquals(5, out.changedCount)
    }

    // 13
    @Test
    fun `apply-to-past invalid and disabled rules are skipped by the engine, valid fallback fires`() {
        val invalid = rule(
            id = "bad",
            priority = 1L,
            conditions = listOf(cond(field = RuleField.AMOUNT_PAISE, op = "between", value = listOf(500L, 100L))),
        )
        val disabled = rule(id = "off", priority = 1L, enabled = false)
        val valid = rule(id = "good", priority = 2L, actions = listOf(RuleAction(RuleActionType.SET_CATEGORY, "Good")))
        assertTrue(RuleEngine.validateRule(invalid) is ValidateRuleResult.Err)
        val out = RuleApplyPast.applyRulesToPast(listOf(invalid, disabled, valid), listOf(pastTx()))
        assertEquals("Good", out.txs[0].category)
        assertEquals(listOf(RulePerRuleCount("good", 1, 1)), out.perRule)
    }

    // 14 (deepFreeze has no Kotlin equivalent: inputs are immutable by construction,
    // so this checks snapshot equality rather than runtime freeze enforcement)
    @Test
    fun `apply-to-past leaves rules and txs unchanged (snapshot equality)`() {
        val rules = listOf(
            rule(id = "second", priority = 2L, actions = listOf(RuleAction(RuleActionType.SET_CATEGORY, "Second"))),
            rule(id = "first", priority = 1L, actions = listOf(RuleAction(RuleActionType.SET_CATEGORY, "First"))),
        )
        val t = pastTx()
        val input = listOf(t)
        val before = listOf(rules, input)
        val out = RuleApplyPast.applyRulesToPast(rules, input)
        assertEquals("First", out.txs[0].category)
        assertNotSame(out.txs[0], t)
        assertEquals(before, listOf(rules, input))
        assertEquals("second", rules[0].id)
    }

    // 15
    @Test
    fun `apply-to-past empty rules and empty history yield zero counts and a fresh array`() {
        val t = pastTx()
        val out = RuleApplyPast.applyRulesToPast(emptyList(), listOf(t))
        assertSame(t, out.txs[0])
        assertEquals(0, out.changedCount)
        assertEquals(0, out.blockedCount)
        assertEquals(emptyList<RulePerRuleCount>(), out.perRule)
        val empty = RuleApplyPast.applyRulesToPast(listOf(rule()), emptyList())
        assertEquals(emptyList<PastTx>(), empty.txs)
        assertEquals(0, empty.changedCount)
    }

    // ---- RuleJson (Kotlin-only helper; no JS counterpart) ----

    @Test
    fun `RuleJson parse keeps integral exponent numbers as Long`() {
        assertEquals(100L, RuleJson.parse("1e2"))
    }

    @Test
    fun `RuleJson parse keeps fractional numbers as Double and validateRule rejects them`() {
        assertEquals(1.5, RuleJson.parse("1.5"))
        assertTrue(RuleEngine.validateRule(RuleJson.parse("1.5")) is ValidateRuleResult.Err)
        val row = ruleMapOf(okRule("r")).apply { put("priority", RuleJson.parse("1.5")) }
        assertTrue(RuleEngine.validateRule(row) is ValidateRuleResult.Err)
    }

    @Test
    fun `RuleJson parse enforces the JS safe-integer bound`() {
        assertEquals(JsCompat.MAX_SAFE_LONG, RuleJson.parse("9007199254740991"))
        val above = RuleJson.parse("9007199254740992")
        assertTrue(above is Double)
        assertTrue(
            RuleEngine.validateRule(
                ruleMapOf(okRule("r")).apply { put("priority", JsCompat.MAX_SAFE_LONG) },
            ) is ValidateRuleResult.Ok,
        )
        assertTrue(
            RuleEngine.validateRule(
                ruleMapOf(okRule("r")).apply { put("priority", above) },
            ) is ValidateRuleResult.Err,
        )
    }

    @Test
    fun `RuleJson stringify round-trips quotes, backslashes, controls and surrogates`() {
        val s = "\"\\\n\u0000😀\ud800"
        val text = RuleJson.stringify(s)
        assertEquals(s, RuleJson.parse(text))
        assertTrue(text.contains("\\u0000"))
        assertTrue(text.contains("\\ud800"))
        assertTrue(text.contains("😀"))
    }

    // ---- parseRulesImport ----

    // 16
    @Test
    fun `parseRulesImport accepts a bare array root`() {
        val res = RuleApplyPast.parseRulesImport(
            jsonOf(listOf(ruleMapOf(okRule("a")), ruleMapOf(okRule("b")))),
        )
        assertEquals(listOf("a", "b"), res.rules.map { it.id })
        assertEquals(0, res.skipped)
        assertEquals(emptyList<String>(), res.errors)
    }

    // 17
    @Test
    fun `parseRulesImport accepts an object root with a rules array`() {
        val text = jsonOf(
            linkedMapOf<String, Any?>(
                "app" to "kharcha-rules",
                "version" to 1L,
                "rules" to listOf(ruleMapOf(okRule("x"))),
            ),
        )
        val res = RuleApplyPast.parseRulesImport(text)
        assertEquals(listOf("x"), res.rules.map { it.id })
        assertEquals(0, res.skipped)
        assertEquals(emptyList<String>(), res.errors)
    }

    // 18
    @Test
    fun `parseRulesImport not-json input yields the not-json error and no skips`() {
        assertEquals(
            ParseRulesImportResult(emptyList(), 0, listOf("not-json")),
            RuleApplyPast.parseRulesImport("this is not json"),
        )
        assertEquals(
            ParseRulesImportResult(emptyList(), 0, listOf("not-json")),
            RuleApplyPast.parseRulesImport(""),
        )
    }

    // 19
    @Test
    fun `parseRulesImport valid JSON with the wrong root shape is invalid-root`() {
        for (text in listOf("42", "\"hi\"", "null", "{\"foo\":1}", "{\"rules\":42}", "{\"rules\":null}")) {
            assertEquals(
                text,
                ParseRulesImportResult(emptyList(), 0, listOf("invalid-root")),
                RuleApplyPast.parseRulesImport(text),
            )
        }
    }

    // 20
    @Test
    fun `parseRulesImport mixed valid-invalid rows are skipped and counted, never partial-validated`() {
        val bad = rule(
            id = "bad",
            conditions = listOf(cond(field = RuleField.AMOUNT_PAISE, op = "between", value = listOf(500L, 100L))),
        )
        val rows = listOf(ruleMapOf(okRule("keep-1")), null, 42L, ruleMapOf(bad), ruleMapOf(okRule("keep-2")))
        val res = RuleApplyPast.parseRulesImport(jsonOf(rows))
        assertEquals(listOf("keep-1", "keep-2"), res.rules.map { it.id })
        assertEquals(3, res.skipped)
        assertEquals(3, res.errors.size)
        assertTrue(res.errors[0].startsWith("row 1: "))
        assertTrue(res.errors[1].startsWith("row 2: "))
        assertTrue(res.errors[2].startsWith("row 3: "))
        for (r in res.rules) assertTrue(RuleEngine.validateRule(r) is ValidateRuleResult.Ok)
    }

    // 21
    @Test
    fun `parseRulesImport duplicate id within file is first-wins, rest skipped as duplicate-id`() {
        val rows = listOf(
            ruleMapOf(okRule("dup", name = "First")),
            ruleMapOf(okRule("dup", name = "Second")),
            ruleMapOf(okRule("other")),
        )
        val res = RuleApplyPast.parseRulesImport(jsonOf(rows))
        assertEquals(listOf("dup", "other"), res.rules.map { it.id })
        assertEquals("First", res.rules[0].name)
        assertEquals(1, res.skipped)
        assertEquals(listOf("row 1: duplicate-id"), res.errors)
    }

    // 22
    @Test
    fun `parseRulesImport caps accepted rules at 100, rest skipped and counted`() {
        val rows = List(105) { ruleMapOf(okRule("r-$it")) }
        val res = RuleApplyPast.parseRulesImport(jsonOf(rows))
        assertEquals(100, res.rules.size)
        assertEquals("r-0", res.rules[0].id)
        assertEquals("r-99", res.rules[99].id)
        assertEquals(5, res.skipped)
    }

    // 23
    @Test
    fun `parseRulesImport errors are capped at 20 while skipped keeps counting`() {
        val rows = List(30) { null }
        val res = RuleApplyPast.parseRulesImport(jsonOf(rows))
        assertEquals(0, res.rules.size)
        assertEquals(30, res.skipped)
        assertEquals(20, res.errors.size)
        assertTrue(res.errors[0].startsWith("row 0: "))
        assertTrue(res.errors[19].startsWith("row 19: "))
    }

    // 24
    @Test
    fun `parseRulesImport accepted rules are the validateRule-normalized forms (ids kept as-is)`() {
        val res = RuleApplyPast.parseRulesImport(
            jsonOf(listOf(ruleMapOf(okRule("  spaced  ", name = "  Padded  ")))),
        )
        assertEquals(1, res.rules.size)
        assertEquals("spaced", res.rules[0].id)
        assertEquals("Padded", res.rules[0].name)
    }

    // ---- serializeRulesExport ----

    // 25
    @Test
    fun `serializeRulesExport envelope, pretty 2-space, system flag exported when present`() {
        val text = RuleApplyPast.serializeRulesExport(listOf(okRule("sys", system = true), okRule("plain")))
        assertTrue(text.startsWith("{\n  \"app\": \"kharcha-rules\""))
        val parsed = RuleJson.parse(text) as Map<*, *>
        assertEquals("kharcha-rules", parsed["app"])
        assertEquals(1L, parsed["version"])
        val rules = parsed["rules"] as List<*>
        assertEquals(true, (rules[0] as Map<*, *>)["system"])
        assertFalse((rules[1] as Map<*, *>).containsKey("system"))
    }

    // 26
    @Test
    fun `serializeRulesExport usageCount (store-only) is stripped`() {
        val stored = ruleMapOf(okRule("stored")).apply { put("usageCount", 7L) }
        val text = RuleApplyPast.serializeRulesExport(listOf(stored))
        val parsed = RuleJson.parse(text) as Map<*, *>
        val rules = parsed["rules"] as List<*>
        assertEquals(1, rules.size)
        val first = rules[0] as Map<*, *>
        assertFalse(first.containsKey("usageCount"))
        assertTrue(RuleEngine.validateRule(first) is ValidateRuleResult.Ok)
    }

    // 27
    @Test
    fun `serializeRulesExport invalid rules are omitted so the export re-imports cleanly`() {
        val bad = rule(
            id = "bad",
            conditions = listOf(cond(field = RuleField.AMOUNT_PAISE, op = "between", value = listOf(500L, 100L))),
        )
        val parsed = RuleJson.parse(RuleApplyPast.serializeRulesExport(listOf(okRule("good"), bad))) as Map<*, *>
        val rules = parsed["rules"] as List<*>
        assertEquals(listOf("good"), rules.map { (it as Map<*, *>)["id"] })
    }

    // 28
    @Test
    fun `export round-trip parse(serialize(rules)) equals the validate-ok set`() {
        val rules: List<Any?> = listOf(
            okRule(
                "one",
                system = true,
                actions = listOf(
                    RuleAction(RuleActionType.SET_CATEGORY, "Dining"),
                    RuleAction(RuleActionType.RENAME_MERCHANT, "Zomato"),
                ),
            ),
            okRule(
                "two",
                priority = 5L,
                createdAtMs = 42L,
                conditions = listOf(cond(field = RuleField.AMOUNT_PAISE, op = "between", value = listOf(100L, 200L))),
                actions = listOf(RuleAction(RuleActionType.BLOCK_SAVE)),
            ),
            ruleMapOf(okRule("three")).apply { put("usageCount", 3L) },
        )
        val res = RuleApplyPast.parseRulesImport(RuleApplyPast.serializeRulesExport(rules))
        assertEquals(0, res.skipped)
        assertEquals(emptyList<String>(), res.errors)
        val expected = rules.mapNotNull { r ->
            val rest = if (r is Map<*, *> && r.containsKey("usageCount")) {
                r.filterKeys { it != "usageCount" }
            } else {
                r
            }
            val v = RuleEngine.validateRule(rest)
            if (v is ValidateRuleResult.Ok) v.rule else null
        }
        assertEquals(expected, res.rules)
    }
}
