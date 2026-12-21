package io.kharcha.data

import io.kharcha.logic.BillCadence
import io.kharcha.logic.NumberGrouping
import io.kharcha.logic.RuleAction
import io.kharcha.logic.RuleActionType
import io.kharcha.logic.RuleCondition
import io.kharcha.logic.RuleField
import io.kharcha.logic.RulePastTx
import io.kharcha.logic.SmartRule
import io.kharcha.logic.TrackedBill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1:1 port of `kharcha/src/utils/storeHelpers.test.mjs` (107 JS tests, all
 * 107 ported).
 * Lives in `data` because it covers both the data-layer sanitizers and the
 * logic-layer helpers they call.
 */
class StoreHelpersTest {

    // ---- shared helpers -----------------------------------------------------

    private val dayMs = 86_400_000L
    private val now = 1_700_000_000_000L

    private val base = BackupSettingsInput(
        monthlyLimitPaise = 500_000L,
        categoryLimitsPaise = emptyMap(),
        themeMode = ThemeMode.DARK,
        stealth = false,
        hapticsEnabled = true,
    )

    private fun goal(id: String, overrides: Map<String, Any?> = emptyMap()): Map<String, Any?> =
        linkedMapOf<String, Any?>(
            "id" to id,
            "name" to "Goal $id",
            "targetPaise" to 500_000L,
            "targetDateMs" to null,
            "createdAtMs" to 1_700_000_000_000L,
            "linkedTxIds" to emptyList<String>(),
            "active" to true,
        ).apply { putAll(overrides) }

    private fun goalRow(
        id: String,
        name: String = "Goal $id",
        targetPaise: Long = 500_000L,
        targetDateMs: Long? = null,
        createdAtMs: Long = 1_700_000_000_000L,
        linkedTxIds: List<String> = emptyList(),
        active: Boolean = true,
    ): GoalRow = GoalRow(id, name, targetPaise, targetDateMs, createdAtMs, linkedTxIds, active)

    private val challengeStart = 1_700_000_000_000L

    private fun challenge(id: String, overrides: Map<String, Any?> = emptyMap()): Map<String, Any?> =
        linkedMapOf<String, Any?>(
            "id" to id,
            "name" to "Challenge $id",
            "dailyLimitPaise" to 50_000L,
            "graceDaysAllowed" to 1L,
            "startMs" to challengeStart,
            "endMs" to challengeStart + 7 * dayMs - 1,
            "createdAtMs" to 1_700_000_000_000L,
            "active" to true,
        ).apply { putAll(overrides) }

    private fun challengeRow(
        id: String,
        name: String = "Challenge $id",
        dailyLimitPaise: Long = 50_000L,
        graceDaysAllowed: Long = 1L,
        startMs: Long = challengeStart,
        endMs: Long = challengeStart + 7 * dayMs - 1,
        createdAtMs: Long = 1_700_000_000_000L,
        active: Boolean = true,
    ): ChallengeRow = ChallengeRow(
        id, name, dailyLimitPaise, graceDaysAllowed, startMs, endMs, createdAtMs, active,
    )

    private fun budget(id: String, overrides: Map<String, Any?> = emptyMap()): Map<String, Any?> =
        linkedMapOf<String, Any?>(
            "id" to id,
            "category" to "Food",
            "kind" to "LIMIT",
            "basePaise" to 100_000L,
            "rolloverEnabled" to false,
            "cycleStartDay" to 1L,
            "createdAtMs" to 1_700_000_000_000L,
            "active" to true,
        ).apply { putAll(overrides) }

    private fun budgetRow(
        id: String,
        category: String = "Food",
        kind: BudgetKind = BudgetKind.LIMIT,
        basePaise: Long = 100_000L,
        rolloverEnabled: Boolean = false,
        cycleStartDay: Long = 1L,
        createdAtMs: Long = 1_700_000_000_000L,
        active: Boolean = true,
    ): BudgetRow = BudgetRow(
        id, category, kind, basePaise, rolloverEnabled, cycleStartDay, createdAtMs, active,
    )

    private fun account(key: String, overrides: Map<String, Any?> = emptyMap()): Map<String, Any?> {
        val sep = key.indexOf('|')
        return linkedMapOf<String, Any?>(
            "key" to key,
            "bankName" to if (sep >= 0) key.substring(0, sep) else key,
            "accountMask" to if (sep >= 0) key.substring(sep + 1) else "",
            "type" to "unknown",
            "inferred" to true,
            "creditLimitPaise" to null,
            "statementDay" to null,
            "createdAtMs" to 0L,
            "active" to true,
        ).apply { putAll(overrides) }
    }

    private fun accountRow(
        key: String,
        type: AccountType = AccountType.UNKNOWN,
        inferred: Boolean = true,
        creditLimitPaise: Long? = null,
        statementDay: Long? = null,
        createdAtMs: Long = 0L,
        active: Boolean = true,
    ): AccountRow {
        val sep = key.indexOf('|')
        return AccountRow(
            key = key,
            bankName = if (sep >= 0) key.substring(0, sep) else key,
            accountMask = if (sep >= 0) key.substring(sep + 1) else "",
            type = type,
            inferred = inferred,
            creditLimitPaise = creditLimitPaise,
            statementDay = statementDay,
            createdAtMs = createdAtMs,
            active = active,
        )
    }

    private fun ruleMap(id: String, overrides: Map<String, Any?> = emptyMap()): Map<String, Any?> =
        linkedMapOf<String, Any?>(
            "id" to id,
            "name" to "Rule $id",
            "enabled" to true,
            "priority" to 0L,
            "createdAtMs" to 1_700_000_000_000L,
            "conditions" to listOf(
                mapOf<String, Any?>("field" to "merchant", "op" to "contains", "value" to "zomato"),
            ),
            "actions" to listOf(mapOf<String, Any?>("type" to "setCategory", "value" to "Dining")),
            "usageCount" to 0L,
        ).apply { putAll(overrides) }

    private fun smartRule(
        id: String,
        name: String = "Rule $id",
        enabled: Boolean = true,
        priority: Long = 0L,
        system: Boolean? = null,
        createdAtMs: Long = 1_700_000_000_000L,
        conditions: List<RuleCondition> = listOf(
            RuleCondition(RuleField.MERCHANT, "contains", "zomato"),
        ),
        actions: List<RuleAction> = listOf(RuleAction(RuleActionType.SET_CATEGORY, "Dining")),
    ): SmartRule = SmartRule(
        id, name, enabled, priority, system, createdAtMs, conditions, actions,
    )

    private fun bill(overrides: Map<String, Any?> = emptyMap()): Map<String, Any?> =
        linkedMapOf<String, Any?>(
            "id" to "bill-1",
            "merchant" to "Rent",
            "amountPaise" to 1_200_000L,
            "cadence" to "Monthly",
            "nextDueMs" to now + 28 * dayMs,
            "lastPaidMs" to null,
            "paymentsMade" to 0L,
            "totalPayments" to null,
            "fundingAccountKey" to null,
            "active" to true,
            "note" to null,
        ).apply { putAll(overrides) }

    private fun billRow(
        anchorMs: Long? = null,
        nextDueMs: Long = now + 28 * dayMs,
    ): TrackedBill = TrackedBill(
        id = "bill-1",
        merchant = "Rent",
        amountPaise = 1_200_000L,
        cadence = BillCadence.MONTHLY,
        nextDueMs = nextDueMs,
        anchorMs = anchorMs,
        lastPaidMs = null,
        paymentsMade = 0L,
        totalPayments = null,
        fundingAccountKey = null,
        active = true,
        note = null,
    )

    private fun tx(
        id: Long? = 7L,
        amountPaise: Long? = null,
        evidenceSnippet: String? = null,
        outcomeKind: String? = null,
        confidence: Double? = null,
        reviewReason: String? = null,
        groupId: String? = null,
    ): TxOutcome = TxOutcome(
        merchant = "Zomato",
        id = id,
        amountPaise = amountPaise,
        evidenceSnippet = evidenceSnippet,
        outcomeKind = outcomeKind,
        confidence = confidence,
        reviewReason = reviewReason,
        groupId = groupId,
    )

    // ---- computeSmsDrainSinceMs --------------------------------------------

    @Test
    fun smsDrain_uses30dWindowForNullOrInvalidLastSync() {
        assertEquals(now - 30 * dayMs, computeSmsDrainSinceMs(null, now))
        assertEquals(now - 30 * dayMs, computeSmsDrainSinceMs(0L, now))
        assertEquals(now - 30 * dayMs, computeSmsDrainSinceMs(-100L, now))
        assertEquals(now - 30 * dayMs, computeSmsDrainSinceMs(Double.NaN, now))
    }

    @Test
    fun smsDrain_subtracts60sOverlapAndClampsTo30dFloor() {
        val recent = now - 5 * 60 * 1000
        assertEquals(recent - 60_000L, computeSmsDrainSinceMs(recent, now))
        val stale = now - 45 * dayMs
        assertEquals(now - 30 * dayMs, computeSmsDrainSinceMs(stale, now))
        val future = now + 10 * dayMs
        assertEquals(now - 30 * dayMs, computeSmsDrainSinceMs(future, now))
    }

    // ---- buildBackupPayload / extractBackupSettingsPatch core --------------

    @Test
    fun backupPayload_includesCoreFields() {
        val payload = buildBackupPayload(
            base.copy(
                categoryLimitsPaise = mapOf("Food" to 100_000L),
                themeMode = ThemeMode.LIGHT,
                stealth = true,
                hapticsEnabled = false,
            ),
        )
        assertEquals(1L, payload["version"])
        assertEquals(500_000L, payload["monthlyLimitPaise"])
        assertEquals(mapOf("Food" to 100_000L), payload["categoryLimitsPaise"])
        assertEquals("light", payload["themeMode"])
        assertEquals(true, payload["stealth"])
        assertEquals(false, payload["hapticsEnabled"])
        assertEquals(emptyList<TxOutcome>(), payload["transactions"])
        assertTrue(payload["exportedAt"] is String)
    }

    @Test
    fun extract_restoresOptionalSettingsWhenPresentElsePreservesCurrent() {
        val current = BackupSettingsInput(
            3_000_000L, mapOf("Travel" to 50_000L), ThemeMode.DARK, false, true,
        )
        val restored = extractBackupSettingsPatch(
            mapOf(
                "monthlyLimitPaise" to 1_200_000L,
                "categoryLimitsPaise" to linkedMapOf<String, Any?>("Food" to 80_000L, "Bad" to -10L, "Zero" to 0L),
                "themeMode" to "light",
                "stealth" to true,
                "hapticsEnabled" to false,
            ),
            current,
        )
        assertEquals(1_200_000L, restored.monthlyLimitPaise)
        assertEquals(mapOf("Food" to 80_000L), restored.categoryLimitsPaise)
        assertEquals(ThemeMode.LIGHT, restored.themeMode)
        assertEquals(true, restored.stealth)
        assertEquals(false, restored.hapticsEnabled)

        val fallback = extractBackupSettingsPatch(emptyMap(), current)
        assertEquals(
            BackupSettingsPatch(3_000_000L, mapOf("Travel" to 50_000L), ThemeMode.DARK, false, true),
            fallback,
        )
    }

    @Test
    fun categoryLimits_handlesNullArraysNaNInfinity() {
        assertNull(sanitizeCategoryLimits(null))
        assertNull(sanitizeCategoryLimits(emptyList<Any?>()))
        assertEquals(
            mapOf("Food" to 100_000L),
            sanitizeCategoryLimits(
                linkedMapOf<String, Any?>(
                    "Food" to 100_000L,
                    "BadNaN" to Double.NaN,
                    "BadInf" to Double.POSITIVE_INFINITY,
                    "BadNegInf" to Double.NEGATIVE_INFINITY,
                ),
            ),
        )
    }

    @Test
    fun homeBanner_trimsStringsNullForNonStrings() {
        assertEquals("2026-12", sanitizeHomeBannerDismissedForPeriod(" 2026-12 "))
        assertEquals("", sanitizeHomeBannerDismissedForPeriod(""))
        assertNull(sanitizeHomeBannerDismissedForPeriod(null)) // JS undefined
        assertNull(sanitizeHomeBannerDismissedForPeriod(202612))
        assertNull(sanitizeHomeBannerDismissedForPeriod(null))
    }

    @Test
    fun backupPayload_homeBannerOnlyWhenNonEmpty() {
        assertFalse(buildBackupPayload(base).containsKey("homeBannerDismissedForPeriod"))
        assertNull(buildBackupPayload(base.copy(homeBannerDismissedForPeriod = "")).get("homeBannerDismissedForPeriod"))
        assertEquals(
            "2026-12",
            buildBackupPayload(base.copy(homeBannerDismissedForPeriod = "2026-12")).get("homeBannerDismissedForPeriod"),
        )
    }

    @Test
    fun extract_homeBannerOnlyWhenPresentAndValid() {
        val current = base.copy(monthlyLimitPaise = 3_000_000L, homeBannerDismissedForPeriod = "2026-11")
        assertNull(extractBackupSettingsPatch(emptyMap(), current).homeBannerDismissedForPeriod)
        assertNull(extractBackupSettingsPatch(mapOf("homeBannerDismissedForPeriod" to 42), current).homeBannerDismissedForPeriod)
        assertEquals(
            "2026-12",
            extractBackupSettingsPatch(mapOf("homeBannerDismissedForPeriod" to "2026-12"), current)
                .homeBannerDismissedForPeriod,
        )
    }

    // ---- sanitizeGoals -----------------------------------------------------

    @Test
    fun goals_trimsRoundsDedupesLinkedIdsKeepsActiveFalse() {
        assertEquals(
            listOf(
                goalRow(
                    id = "goal-1",
                    name = "Bike",
                    targetDateMs = 1_700_000_000_001L,
                    createdAtMs = 1_700_000_000_123L,
                    linkedTxIds = listOf("t1", "t2"),
                    active = false,
                ),
            ),
            sanitizeGoals(
                listOf(
                    mapOf<String, Any?>(
                        "id" to " goal-1 ",
                        "name" to " Bike ",
                        "targetPaise" to 500_000L,
                        "targetDateMs" to 1_700_000_000_000.6,
                        "createdAtMs" to 1_700_000_000_123.4,
                        "linkedTxIds" to listOf("t1", " t1 ", "t2", 42, "", "t2"),
                        "active" to false,
                    ),
                ),
            ),
        )
    }

    @Test
    fun goals_defaultsAndBadOptionalFields() {
        assertEquals(
            listOf(goalRow("g1", "Trip", 100L, null, 0L, emptyList(), true)),
            sanitizeGoals(listOf(mapOf<String, Any?>("id" to "g1", "name" to "Trip", "targetPaise" to 100L))),
        )
        for (bad in listOf<Any?>("tomorrow", Double.NaN, Double.POSITIVE_INFINITY, emptyMap<String, Any?>())) {
            assertNull(sanitizeGoals(listOf(goal("g", mapOf("targetDateMs" to bad))))[0].targetDateMs)
        }
        assertEquals(0L, sanitizeGoals(listOf(goal("g", mapOf("createdAtMs" to "x"))))[0].createdAtMs)
        assertEquals(true, sanitizeGoals(listOf(goal("g", mapOf("active" to "yes"))))[0].active)
    }

    @Test
    fun goals_dropInvalidRowsAndNonArraysDupIds() {
        assertEquals(emptyList<GoalRow>(), sanitizeGoals(null))
        assertEquals(emptyList<GoalRow>(), sanitizeGoals("goals"))
        assertEquals(emptyList<GoalRow>(), sanitizeGoals(emptyMap<String, Any?>()))
        val out = sanitizeGoals(
            listOf(
                null,
                "x",
                goal(""),
                goal("x".repeat(81)),
                goal("g-empty-name", mapOf("name" to "   ")),
                goal("g-long-name", mapOf("name" to "a".repeat(61))),
                goal("g-zero", mapOf("targetPaise" to 0L)),
                goal("g-neg", mapOf("targetPaise" to -100L)),
                goal("g-float", mapOf("targetPaise" to 100.5)),
                goal("g-str", mapOf("targetPaise" to "100")),
                goal("dup", mapOf("name" to "First")),
                goal("dup", mapOf("name" to "Second")),
                goal("ok"),
            ),
        )
        assertEquals(listOf("dup", "ok"), out.map { it.id })
        assertEquals("First", out[0].name)
    }

    @Test
    fun goals_capsAt50And500LinkedIdsPerGoal() {
        val many = (0 until 60).map { goal("g$it") }
        val capped = sanitizeGoals(many)
        assertEquals(50, capped.size)
        assertEquals("g49", capped[49].id)

        val linked = (0 until 505).map { "t$it" }
        assertEquals(500, sanitizeGoals(listOf(goal("g", mapOf("linkedTxIds" to linked))))[0].linkedTxIds.size)
    }

    @Test
    fun goals_txIdLinkedToEarlierGoalStrippedFromLaterGoals() {
        val out = sanitizeGoals(
            listOf(
                goal("g1", mapOf("linkedTxIds" to listOf("t1", "t2"))),
                goal("g2", mapOf("linkedTxIds" to listOf("t2", "t3"))),
                goal("g3", mapOf("linkedTxIds" to listOf("t1", "t3"))),
            ),
        )
        assertEquals(listOf("t1", "t2"), out[0].linkedTxIds)
        assertEquals(listOf("t3"), out[1].linkedTxIds)
        assertEquals(emptyList<String>(), out[2].linkedTxIds)
    }

    @Test
    fun backupPayload_goalsOnlyWhenSanitizedNonEmpty() {
        assertFalse(buildBackupPayload(base).containsKey("goals"))
        assertFalse(buildBackupPayload(base.copy(goals = emptyList<Any?>())).containsKey("goals"))
        assertFalse(buildBackupPayload(base.copy(goals = listOf(goal("g", mapOf("targetPaise" to 0L))))).containsKey("goals"))
        val payload = buildBackupPayload(
            base.copy(
                goals = listOf(goal(" g1 ", mapOf("name" to " Bike ", "linkedTxIds" to listOf("t1", "t1"), "active" to "yes"))),
            ),
        )
        assertEquals(
            listOf(goalRow("g1", "Bike", linkedTxIds = listOf("t1"), active = true)),
            payload["goals"],
        )
    }

    @Test
    fun extract_goalsOnlyWhenNonEmptySanitizedResult() {
        val current = base.copy(monthlyLimitPaise = 3_000_000L, goals = listOf(goal("cur")))
        assertNull(extractBackupSettingsPatch(emptyMap(), current).goals)
        assertNull(extractBackupSettingsPatch(mapOf("goals" to "nope"), current).goals)
        assertNull(extractBackupSettingsPatch(mapOf("goals" to emptyList<Any?>()), current).goals)
        assertNull(extractBackupSettingsPatch(mapOf("goals" to listOf(goal("g", mapOf("targetPaise" to 0L)))), current).goals)
        assertEquals(
            listOf(goalRow("g1", "Bike")),
            extractBackupSettingsPatch(mapOf("goals" to listOf(goal(" g1 ", mapOf("name" to " Bike ")))), current).goals,
        )
    }

    // ---- sanitizeChallenges ------------------------------------------------

    @Test
    fun challenges_trimsRoundsKeepsActiveFalse() {
        assertEquals(
            listOf(
                challengeRow(
                    id = "challenge-1",
                    name = "No-spend week",
                    graceDaysAllowed = 0,
                    startMs = challengeStart + 1,
                    endMs = challengeStart + 7 * dayMs - 1,
                    createdAtMs = 1_700_000_000_123L,
                    active = false,
                ),
            ),
            sanitizeChallenges(
                listOf(
                    challenge(
                        " challenge-1 ",
                        mapOf(
                            "name" to " No-spend week ",
                            "graceDaysAllowed" to 0L,
                            "startMs" to challengeStart + 0.6,
                            "endMs" to challengeStart + 7 * dayMs - 1 + 0.4,
                            "createdAtMs" to 1_700_000_000_123.4,
                            "active" to false,
                        ),
                    ),
                ),
            ),
        )
    }

    @Test
    fun challenges_defaultsAndGraceClamp() {
        assertEquals(0L, sanitizeChallenges(listOf(challenge("c1", mapOf("graceDaysAllowed" to 0L))))[0].graceDaysAllowed)
        assertEquals(7L, sanitizeChallenges(listOf(challenge("c1", mapOf("graceDaysAllowed" to 30L))))[0].graceDaysAllowed)
        assertEquals(0L, sanitizeChallenges(listOf(challenge("c1", mapOf("createdAtMs" to "x"))))[0].createdAtMs)
        assertEquals(0L, sanitizeChallenges(listOf(challenge("c1", mapOf("createdAtMs" to Double.NaN))))[0].createdAtMs)
        assertEquals(true, sanitizeChallenges(listOf(challenge("c1", mapOf("active" to "yes"))))[0].active)
        assertEquals(1, sanitizeChallenges(listOf(challenge("c1", mapOf("endMs" to challengeStart)))).size)
    }

    @Test
    fun challenges_graceClampedToWindowDays() {
        val threeDay = challenge("c3", mapOf("graceDaysAllowed" to 5L, "endMs" to challengeStart + 2 * dayMs))
        assertEquals(3L, sanitizeChallenges(listOf(threeDay))[0].graceDaysAllowed)
        val ninetyDay = challenge("c90", mapOf("graceDaysAllowed" to 5L, "endMs" to challengeStart + 89 * dayMs))
        assertEquals(5L, sanitizeChallenges(listOf(ninetyDay))[0].graceDaysAllowed)
        val instant = challenge("c1d", mapOf("graceDaysAllowed" to 5L, "endMs" to challengeStart))
        assertEquals(1L, sanitizeChallenges(listOf(instant))[0].graceDaysAllowed)
        val exact = challenge("cx", mapOf("graceDaysAllowed" to 3L, "endMs" to challengeStart + 2 * dayMs))
        assertEquals(3L, sanitizeChallenges(listOf(exact))[0].graceDaysAllowed)
        assertEquals(emptyList<ChallengeRow>(), sanitizeChallenges(listOf(challenge("cbad", mapOf("graceDaysAllowed" to 31L)))))
    }

    @Test
    fun challenges_dropInvalidRowsAndNonArraysDupIds() {
        assertEquals(emptyList<ChallengeRow>(), sanitizeChallenges(null))
        assertEquals(emptyList<ChallengeRow>(), sanitizeChallenges("challenges"))
        assertEquals(emptyList<ChallengeRow>(), sanitizeChallenges(emptyMap<String, Any?>()))
        val out = sanitizeChallenges(
            listOf(
                null,
                "x",
                challenge(""),
                challenge("x".repeat(81)),
                challenge("c-empty-name", mapOf("name" to "   ")),
                challenge("c-long-name", mapOf("name" to "a".repeat(61))),
                challenge("c-zero-limit", mapOf("dailyLimitPaise" to 0L)),
                challenge("c-neg-limit", mapOf("dailyLimitPaise" to -100L)),
                challenge("c-float-limit", mapOf("dailyLimitPaise" to 100.5)),
                challenge("c-str-limit", mapOf("dailyLimitPaise" to "100")),
                challenge("c-neg-grace", mapOf("graceDaysAllowed" to -1L)),
                challenge("c-big-grace", mapOf("graceDaysAllowed" to 31L)),
                challenge("c-float-grace", mapOf("graceDaysAllowed" to 1.5)),
                challenge("c-str-grace", mapOf("graceDaysAllowed" to "1")),
                challenge("c-nan-start", mapOf("startMs" to Double.NaN)),
                challenge("c-inf-end", mapOf("endMs" to Double.POSITIVE_INFINITY)),
                challenge("c-str-start", mapOf("startMs" to "now")),
                challenge("c-reversed", mapOf("endMs" to challengeStart - 1)),
                challenge("c-too-long", mapOf("endMs" to challengeStart + 366 * dayMs + 1)),
                challenge("dup", mapOf("name" to "First")),
                challenge("dup", mapOf("name" to "Second")),
                challenge("ok"),
            ),
        )
        assertEquals(listOf("dup", "ok"), out.map { it.id })
        assertEquals("First", out[0].name)
    }

    @Test
    fun challenges_exact366dWindowKeptAndCap20() {
        assertEquals(1, sanitizeChallenges(listOf(challenge("c1", mapOf("endMs" to challengeStart + 366 * dayMs)))).size)
        val many = (0 until 25).map { challenge("c$it") }
        val capped = sanitizeChallenges(many)
        assertEquals(20, capped.size)
        assertEquals("c19", capped[19].id)
    }

    @Test
    fun backupPayload_challengesOnlyWhenNonEmpty() {
        assertFalse(buildBackupPayload(base).containsKey("challenges"))
        assertFalse(buildBackupPayload(base.copy(challenges = emptyList<Any?>())).containsKey("challenges"))
        assertFalse(
            buildBackupPayload(base.copy(challenges = listOf(challenge("c", mapOf("dailyLimitPaise" to 0L)))))
                .containsKey("challenges"),
        )
        val payload = buildBackupPayload(
            base.copy(challenges = listOf(challenge(" c1 ", mapOf("name" to " Low spend ", "active" to "yes")))),
        )
        assertEquals(listOf(challengeRow("c1", "Low spend")), payload["challenges"])
    }

    @Test
    fun extract_challengesOnlyWhenNonEmpty() {
        val current = base.copy(monthlyLimitPaise = 3_000_000L, challenges = listOf(challenge("cur")))
        assertNull(extractBackupSettingsPatch(emptyMap(), current).challenges)
        assertNull(extractBackupSettingsPatch(mapOf("challenges" to "nope"), current).challenges)
        assertNull(extractBackupSettingsPatch(mapOf("challenges" to emptyList<Any?>()), current).challenges)
        assertNull(
            extractBackupSettingsPatch(mapOf("challenges" to listOf(challenge("c", mapOf("graceDaysAllowed" to 31L)))), current)
                .challenges,
        )
        assertEquals(
            listOf(challengeRow("c1", "Low spend")),
            extractBackupSettingsPatch(mapOf("challenges" to listOf(challenge(" c1 ", mapOf("name" to " Low spend ")))), current)
                .challenges,
        )
    }

    // ---- sanitizeBudgets / effectiveBudgets / write-through ----------------

    @Test
    fun budgets_trimsRoundsKeepsActiveFalseDefaultsCycle() {
        assertEquals(
            listOf(budgetRow("budget-1", createdAtMs = 1_700_000_000_123L, active = false, cycleStartDay = 11)),
            sanitizeBudgets(
                listOf(budget(" budget-1 ", mapOf("category" to " Food ", "cycleStartDay" to 11L, "createdAtMs" to 1_700_000_000_123.4, "active" to false))),
            ),
        )
        for (bad in listOf<Any?>(0L, 29L, 1.5, "x", null, null)) {
            assertEquals(1L, sanitizeBudgets(listOf(budget("b", mapOf("cycleStartDay" to bad))))[0].cycleStartDay)
        }
        assertEquals(0L, sanitizeBudgets(listOf(budget("b", mapOf("createdAtMs" to "x"))))[0].createdAtMs)
        assertEquals(0L, sanitizeBudgets(listOf(budget("b", mapOf("createdAtMs" to Double.NaN))))[0].createdAtMs)
        assertEquals(true, sanitizeBudgets(listOf(budget("b", mapOf("active" to "yes"))))[0].active)
        assertEquals(false, sanitizeBudgets(listOf(budget("b", mapOf("rolloverEnabled" to "yes"))))[0].rolloverEnabled)
        assertEquals(false, sanitizeBudgets(listOf(budget("b", mapOf("kind" to "EXPECTED", "rolloverEnabled" to true))))[0].rolloverEnabled)
        assertEquals(false, sanitizeBudgets(listOf(budget("b", mapOf("kind" to "TARGET", "rolloverEnabled" to true))))[0].rolloverEnabled)
        assertEquals(true, sanitizeBudgets(listOf(budget("b", mapOf("kind" to "LIMIT", "rolloverEnabled" to true))))[0].rolloverEnabled)
    }

    @Test
    fun budgets_dropInvalidRowsNonArraysDupIdsFirstWins() {
        assertEquals(emptyList<BudgetRow>(), sanitizeBudgets(null))
        assertEquals(emptyList<BudgetRow>(), sanitizeBudgets("budgets"))
        assertEquals(emptyList<BudgetRow>(), sanitizeBudgets(emptyMap<String, Any?>()))
        val out = sanitizeBudgets(
            listOf(
                null,
                "x",
                budget(""),
                budget("x".repeat(81)),
                budget("b-empty-cat", mapOf("category" to "   ")),
                budget("b-long-cat", mapOf("category" to "a".repeat(61))),
                budget("b-bad-kind", mapOf("kind" to "CAP")),
                budget("b-lower-kind", mapOf("kind" to "limit")),
                budget("b-zero", mapOf("basePaise" to 0L)),
                budget("b-neg", mapOf("basePaise" to -100L)),
                budget("b-float", mapOf("basePaise" to 100.5)),
                budget("b-str", mapOf("basePaise" to "100")),
                budget("dup", mapOf("category" to "Food")),
                budget("dup", mapOf("category" to "Travel")),
                budget("ok", mapOf("category" to "Travel")),
            ),
        )
        assertEquals(listOf("dup", "ok"), out.map { it.id })
        assertEquals("Food", out[0].category)
    }

    @Test
    fun budgets_oneRowPerCategoryLatestCreatedAtWinsTieLater() {
        val out = sanitizeBudgets(
            listOf(
                budget("old", mapOf("category" to "Food", "basePaise" to 111L, "createdAtMs" to 100L)),
                budget("new", mapOf("category" to "Food", "basePaise" to 222L, "createdAtMs" to 200L)),
                budget("stale", mapOf("category" to "Food", "basePaise" to 333L, "createdAtMs" to 150L)),
                budget("tie-a", mapOf("category" to "Travel", "basePaise" to 444L, "createdAtMs" to 300L)),
                budget("tie-b", mapOf("category" to "Travel", "basePaise" to 555L, "createdAtMs" to 300L)),
            ),
        )
        assertEquals(listOf("new", "tie-b"), out.map { it.id })
        assertEquals(222L, out[0].basePaise)
        assertEquals(555L, out[1].basePaise)
    }

    @Test
    fun budgets_capsAt60AfterCategoryDedupe() {
        val many = (0 until 65).map { budget("b$it", mapOf("category" to "Cat$it")) }
        val capped = sanitizeBudgets(many)
        assertEquals(60, capped.size)
        assertEquals("Cat59", capped[59].category)

        val withDup = (0 until 60).map { budget("c$it", mapOf("category" to "Cat$it")) } +
            budget("late", mapOf("category" to "Cat0", "createdAtMs" to 9_999_999_999_999L))
        val deduped = sanitizeBudgets(withDup)
        assertEquals(60, deduped.size)
        assertEquals("late", deduped[0].id)
    }

    @Test
    fun effectiveBudgets_realRowsWinElseLegacyLimits() {
        val rows = listOf(budgetRow("b1", kind = BudgetKind.EXPECTED))
        assertEquals(rows, effectiveBudgets(rows, mapOf<String, Any?>("Food" to 999L)))

        assertEquals(
            listOf(
                budgetRow("legacy-Food", category = "Food", createdAtMs = 0L),
                budgetRow("legacy-Travel", category = "Travel", basePaise = 50_000L, createdAtMs = 0L),
            ),
            effectiveBudgets(
                emptyList(),
                linkedMapOf<String, Any?>("Food" to 100_000L, "Travel" to 50_000L),
            ),
        )
        assertEquals(emptyList<BudgetRow>(), effectiveBudgets(emptyList(), emptyMap()))
        assertEquals(
            listOf("Float" to 100L),
            effectiveBudgets(
                emptyList(),
                linkedMapOf<String, Any?>(
                    "Zero" to 0L, "Neg" to -5L, "Nan" to Double.NaN, "Str" to "100",
                    "" to 500L, "  " to 500L, "Float" to 100.4,
                ),
            ).map { it.category to it.basePaise },
        )
    }

    @Test
    fun budgetWriteThrough_writesLimitClearsOnlyOwnValue() {
        val limitRow = budgetRow("b1", category = "Food", kind = BudgetKind.LIMIT, basePaise = 100_000L, active = true)
        assertEquals(mapOf("Food" to 100_000L), applyBudgetWriteThrough(emptyMap(), null, limitRow))
        assertEquals(
            mapOf("Food" to 100_000L),
            applyBudgetWriteThrough(mapOf("Food" to 50_000L), limitRow.copy(basePaise = 50_000L), limitRow),
        )
        assertEquals(emptyMap<String, Long>(), applyBudgetWriteThrough(mapOf("Food" to 100_000L), limitRow, null))
        assertEquals(mapOf("Food" to 77_000L), applyBudgetWriteThrough(mapOf("Food" to 77_000L), limitRow, null))
        val expectedRow = limitRow.copy(kind = BudgetKind.EXPECTED)
        assertEquals(emptyMap<String, Long>(), applyBudgetWriteThrough(mapOf("Food" to 100_000L), limitRow, expectedRow))
        assertEquals(
            emptyMap<String, Long>(),
            applyBudgetWriteThrough(mapOf("Food" to 100_000L), limitRow, limitRow.copy(active = false)),
        )
        assertEquals(
            emptyMap<String, Long>(),
            applyBudgetWriteThrough(emptyMap(), limitRow, limitRow.copy(active = false)),
        )
        assertEquals(emptyMap<String, Long>(), applyBudgetWriteThrough(emptyMap(), null, expectedRow))
        assertEquals(mapOf("Food" to 77_000L), applyBudgetWriteThrough(mapOf("Food" to 77_000L), expectedRow, null))
        val moved = limitRow.copy(category = "Travel", basePaise = 60_000L)
        assertEquals(mapOf("Travel" to 60_000L), applyBudgetWriteThrough(mapOf("Food" to 100_000L), limitRow, moved))
        assertEquals(
            mapOf("Food" to 77_000L, "Travel" to 60_000L),
            applyBudgetWriteThrough(mapOf("Food" to 77_000L), limitRow, moved),
        )
        val input = mapOf("Food" to 100_000L)
        applyBudgetWriteThrough(input, limitRow, null)
        assertEquals(mapOf("Food" to 100_000L), input)
    }

    @Test
    fun backupPayload_budgetsOnlyWhenNonEmpty() {
        assertFalse(buildBackupPayload(base).containsKey("budgets"))
        assertFalse(buildBackupPayload(base.copy(budgets = emptyList<Any?>())).containsKey("budgets"))
        assertFalse(buildBackupPayload(base.copy(budgets = listOf(budget("b", mapOf("basePaise" to 0L))))).containsKey("budgets"))
        val payload = buildBackupPayload(
            base.copy(budgets = listOf(budget(" b1 ", mapOf("category" to " Food ", "kind" to "EXPECTED", "rolloverEnabled" to true, "active" to "yes")))),
        )
        assertEquals(listOf(budgetRow("b1", kind = BudgetKind.EXPECTED, rolloverEnabled = false)), payload["budgets"])
    }

    @Test
    fun extract_budgetsOnlyWhenNonEmpty() {
        val current = base.copy(monthlyLimitPaise = 3_000_000L, budgets = listOf(budget("cur")))
        assertNull(extractBackupSettingsPatch(emptyMap(), current).budgets)
        assertNull(extractBackupSettingsPatch(mapOf("budgets" to "nope"), current).budgets)
        assertNull(extractBackupSettingsPatch(mapOf("budgets" to emptyList<Any?>()), current).budgets)
        assertNull(extractBackupSettingsPatch(mapOf("budgets" to listOf(budget("b", mapOf("basePaise" to 0L)))), current).budgets)
        assertEquals(
            listOf(budgetRow("b1")),
            extractBackupSettingsPatch(mapOf("budgets" to listOf(budget(" b1 ", mapOf("category" to " Food ")))), current).budgets,
        )
    }

    // ---- sanitizeAccounts / backfill --------------------------------------

    @Test
    fun accounts_keyWinsEnumDefaultsInferredRoundTrip() {
        assertEquals(
            listOf(
                AccountRow("hdfc|1234", "hdfc", "1234", AccountType.UNKNOWN, false, null, null, 1_700_000_000_123L, true),
                accountRow("icici|5678", type = AccountType.CARD, creditLimitPaise = 250_000L, statementDay = 28L, active = false),
            ),
            sanitizeAccounts(
                listOf(
                    mapOf<String, Any?>(
                        "key" to "hdfc|1234",
                        "bankName" to "WRONG NAME",
                        "accountMask" to "9999",
                        "type" to "savings-plus",
                        "creditLimitPaise" to 0L,
                        "statementDay" to 29L,
                        "createdAtMs" to 1_700_000_000_123.4,
                    ),
                    account("icici|5678", mapOf("type" to "card", "creditLimitPaise" to 250_000L, "statementDay" to 28L, "active" to false)),
                ),
            ),
        )
        for (bad in listOf<Any?>(-5L, 1.5, "100", Double.NaN, null, null)) {
            assertNull(sanitizeAccounts(listOf(account("axis|42", mapOf("creditLimitPaise" to bad))))[0].creditLimitPaise)
        }
        for (bad in listOf<Any?>(0L, 29L, 1.5, "5", null, null)) {
            assertNull(sanitizeAccounts(listOf(account("axis|42", mapOf("statementDay" to bad))))[0].statementDay)
        }
        assertEquals(1L, sanitizeAccounts(listOf(account("axis|42", mapOf("statementDay" to 1L))))[0].statementDay)
        for (bad in listOf<Any?>("x", Double.NaN, -100L, null, null)) {
            assertEquals(0L, sanitizeAccounts(listOf(account("axis|42", mapOf("createdAtMs" to bad))))[0].createdAtMs)
        }
        assertEquals(true, sanitizeAccounts(listOf(account("axis|42", mapOf("active" to "yes"))))[0].active)
        assertEquals(false, sanitizeAccounts(listOf(account("axis|42", mapOf("inferred" to "yes"))))[0].inferred)
    }

    @Test
    fun accounts_dropNonCanonicalMalformedNonArraysDupFirstCap100() {
        assertEquals(emptyList<AccountRow>(), sanitizeAccounts(null))
        assertEquals(emptyList<AccountRow>(), sanitizeAccounts("accounts"))
        assertEquals(emptyList<AccountRow>(), sanitizeAccounts(emptyMap<String, Any?>()))
        val out = sanitizeAccounts(
            listOf(
                null,
                "x",
                account(""),
                account("|"),
                account("no-separator"),
                account("HDFC|1234"),
                account("hdfc bank|12345"),
                account("hdfc|12a4"),
                account("hdfc|1234", mapOf("type" to "bank", "inferred" to false)),
                account("hdfc|1234", mapOf("type" to "card")),
                account("|9876"),
                account("kotak|"),
            ),
        )
        assertEquals(listOf("hdfc|1234", "|9876", "kotak|"), out.map { it.key })
        assertEquals(AccountType.BANK, out[0].type)

        val many = (0 until 105).map { account("bank$it|${it.toString().padStart(4, '0')}") }
        val capped = sanitizeAccounts(many)
        assertEquals(100, capped.size)
        assertEquals("bank99|0099", capped[99].key)
    }

    @Test
    fun accounts_escapedBankKeysRoundTripWithDecodedSegments() {
        val key = AccountKeyHelper.accountKeyFor("a|b % bank", "acct 0042")
        val out = sanitizeAccounts(listOf(account(key, mapOf("bankName" to "ignored", "accountMask" to "0000"))))
        assertEquals(1, out.size)
        assertEquals(key, out[0].key)
        assertEquals("a|b % bank", out[0].bankName)
        assertEquals("0042", out[0].accountMask)
    }

    @Test
    fun backfill_addsMissingInferredRowsExistingUntouched() {
        val existing = listOf(
            account("hdfc|1234", mapOf("type" to "card", "inferred" to false, "creditLimitPaise" to 500_000L, "createdAtMs" to 42L)),
        )
        val out = backfillAccountsFromHints(
            existing,
            listOf(
                mapOf<String, Any?>("key" to "hdfc|1234", "bank" to "hdfc", "mask" to "1234"),
                mapOf<String, Any?>("key" to "icici|5678", "bank" to "icici", "mask" to "5678"),
                mapOf<String, Any?>("key" to "icici|5678", "bank" to "icici", "mask" to "5678"),
            ),
        )
        assertEquals(
            listOf(
                accountRow("hdfc|1234", type = AccountType.CARD, inferred = false, creditLimitPaise = 500_000L, createdAtMs = 42L),
                accountRow("icici|5678"),
            ),
            out,
        )
        assertEquals(1, existing.size)
    }

    @Test
    fun backfill_inactiveBlocksReAddIdempotentBadHintsSkipped() {
        val existing = listOf(account("axis|42", mapOf("active" to false, "type" to "wallet", "inferred" to false)))
        val hints = listOf(
            mapOf<String, Any?>("key" to "axis|42", "bank" to "axis", "mask" to "42"),
            mapOf<String, Any?>("key" to "HDFC|1234", "bank" to "HDFC", "mask" to "1234"),
            mapOf<String, Any?>("key" to "bogus", "bank" to "x", "mask" to "1"),
            mapOf<String, Any?>("key" to "|", "bank" to "", "mask" to ""),
            mapOf<String, Any?>("key" to "sbi|7777", "bank" to "WRONG", "mask" to "0000"),
        )
        val once = backfillAccountsFromHints(existing, hints)
        assertEquals(listOf(listOf<Any?>("axis|42", false), listOf<Any?>("sbi|7777", true)), once.map { listOf(it.key, it.active) })
        assertEquals("sbi", once[1].bankName)
        assertEquals("7777", once[1].accountMask)
        assertEquals(once, backfillAccountsFromHints(once, hints))
        assertEquals(emptyList<AccountRow>(), backfillAccountsFromHints(emptyList<Any?>(), emptyList<Any?>()))
    }

    @Test
    fun backfill_totalCappedAt100() {
        val existing = (0 until 99).map { account("bank$it|${it.toString().padStart(4, '0')}") }
        val out = backfillAccountsFromHints(
            existing,
            listOf(
                mapOf<String, Any?>("key" to "newa|1111", "bank" to "newa", "mask" to "1111"),
                mapOf<String, Any?>("key" to "newb|2222", "bank" to "newb", "mask" to "2222"),
            ),
        )
        assertEquals(100, out.size)
        assertEquals("newa|1111", out[99].key)
    }

    @Test
    fun backupPayload_accountsOnlyWhenNonEmpty() {
        assertFalse(buildBackupPayload(base).containsKey("accounts"))
        assertFalse(buildBackupPayload(base.copy(accounts = emptyList<Any?>())).containsKey("accounts"))
        assertFalse(buildBackupPayload(base.copy(accounts = listOf(account("HDFC|1234")))).containsKey("accounts"))
        val payload = buildBackupPayload(
            base.copy(accounts = listOf(account("hdfc|1234", mapOf("type" to "bogus", "bankName" to "WRONG")))),
        )
        assertEquals(listOf(accountRow("hdfc|1234")), payload["accounts"])
    }

    @Test
    fun extract_accountsOnlyWhenNonEmpty() {
        val current = base.copy(monthlyLimitPaise = 3_000_000L, accounts = listOf(account("cur|1111")))
        assertNull(extractBackupSettingsPatch(emptyMap(), current).accounts)
        assertNull(extractBackupSettingsPatch(mapOf("accounts" to "nope"), current).accounts)
        assertNull(extractBackupSettingsPatch(mapOf("accounts" to emptyList<Any?>()), current).accounts)
        assertNull(extractBackupSettingsPatch(mapOf("accounts" to listOf(account("HDFC|1234"))), current).accounts)
        assertEquals(
            listOf(accountRow("hdfc|1234", type = AccountType.LOAN, inferred = false)),
            extractBackupSettingsPatch(
                mapOf("accounts" to listOf(account("hdfc|1234", mapOf("type" to "loan", "inferred" to false)))),
                current,
            ).accounts,
        )
    }

    @Test
    fun nextFallbackIdBase_monotonicAboveMaxAndNow() {
        assertEquals(now, nextFallbackIdBase(emptyList(), now))
        assertEquals(now, nextFallbackIdBase(listOf(IdTx(10L), IdTx(500L)), now))
        assertEquals(now + 6, nextFallbackIdBase(listOf(IdTx(now), IdTx(now + 5)), now))
    }

    // ---- conscience prefs --------------------------------------------------

    // JS also feeds undefined/null/42/'prefs'/true/[]/['burst']; only the null
    // case is representable in the Map?-typed API (all others yield the same
    // defaults), so null is asserted here.
    @Test
    fun conscience_nonObjectShapesFallBackToDefaults() {
        val defaults = ConsciencePrefs(burst = true, lateNight = true, weeklySpike = false)
        assertEquals(defaults, sanitizeConsciencePrefs(null as Map<String, Any?>?))
        assertEquals(defaults, sanitizeConsciencePrefs(emptyMap()))

        val first = sanitizeConsciencePrefs(null as Map<String, Any?>?)
        val mutated = first.copy(burst = false, weeklySpike = true)
        assertEquals(false, mutated.burst)
        assertEquals(defaults, sanitizeConsciencePrefs(null as Map<String, Any?>?))
    }

    @Test
    fun conscience_perFieldBooleanOrDefault() {
        assertEquals(ConsciencePrefs(false, true, false), sanitizeConsciencePrefs(mapOf<String, Any?>("burst" to false)))
        assertEquals(ConsciencePrefs(true, true, true), sanitizeConsciencePrefs(mapOf<String, Any?>("weeklySpike" to true)))
        assertEquals(
            ConsciencePrefs(true, false, false),
            sanitizeConsciencePrefs(mapOf<String, Any?>("burst" to "yes", "lateNight" to false, "weeklySpike" to 1, "extra" to true)),
        )
        assertEquals(
            ConsciencePrefs(true, true, false),
            sanitizeConsciencePrefs(mapOf<String, Any?>("burst" to null, "lateNight" to null, "weeklySpike" to mapOf<String, Any?>())),
        )
    }

    // ---- insight dismissals ------------------------------------------------

    @Test
    fun insightDismissals_keepValidEntriesDropRest() {
        assertEquals(emptyMap<String, Long>(), sanitizeInsightDismissals(null))
        assertEquals(emptyMap<String, Long>(), sanitizeInsightDismissals(null)) // JS undefined
        assertEquals(emptyMap<String, Long>(), sanitizeInsightDismissals("dismissals"))
        assertEquals(emptyMap<String, Long>(), sanitizeInsightDismissals(emptyList<Any?>()))
        assertEquals(emptyMap<String, Long>(), sanitizeInsightDismissals(42))

        val atMaxKey = "k".repeat(120)
        assertEquals(
            mapOf(
                "spike:Food:50" to 1_700_000_000_000L,
                "bills-due:bill-1:0" to 0L,
                "a b:1" to 5L,
                atMaxKey to 7L,
                // JS rejects only C0 + DEL for dismissal keys; C1 (U+0085,
                // U+009F) survives, unlike tx outcome fields.
                "c1\u0085key:1" to 6L,
                "c1\u009fkey:1" to 8L,
            ),
            sanitizeInsightDismissals(
                linkedMapOf<String, Any?>(
                    "spike:Food:50" to 1_700_000_000_000L,
                    "bills-due:bill-1:0" to 0L,
                    "a b:1" to 5L,
                    atMaxKey to 7L,
                    "c1\u0085key:1" to 6L,
                    "c1\u009fkey:1" to 8L,
                    "" to 100L,
                    "k".repeat(121) to 100L,
                    "bad\nkey:1" to 100L,
                    "bad\tkey:1" to 100L,
                    "bad\u007fkey:1" to 100L,
                    "neg:1" to -1L,
                    "nan:1" to Double.NaN,
                    "inf:1" to Double.POSITIVE_INFINITY,
                    "float:1" to 1.5,
                    "str:1" to "100",
                    "null:1" to null,
                    "unsafe:1" to 9_007_199_254_740_992L,
                ),
            ),
        )
    }

    @Test
    fun insightDismissals_caps200NewestKeptTiesKeyAscending() {
        val many = (0..204).associate { "k$it" to it.toLong() * 1000L }
        val capped = sanitizeInsightDismissals(many)
        assertEquals(200, capped.size)
        assertNull(capped["k0"])
        assertNull(capped["k4"])
        assertEquals(5000L, capped["k5"])
        assertEquals(204_000L, capped["k204"])

        val tied = (0..200).associate { "k${it.toString().padStart(3, '0')}" to 100L }
        val tiedOut = sanitizeInsightDismissals(tied)
        assertEquals(200, tiedOut.size)
        assertEquals(100L, tiedOut["k000"])
        assertEquals(100L, tiedOut["k199"])
        assertNull(tiedOut["k200"])
    }

    @Test
    fun dismissalKey_templateAndSeverityClamp() {
        assertEquals("spike:Food:50", insightDismissalKey("spike", "Food", 50.0))
        assertEquals("bills-due:bill-1:0", insightDismissalKey("bills-due", "bill-1", 0.0))
        assertEquals("card-use:hdfc|1234:85", insightDismissalKey("card-use", "hdfc|1234", 85.0))
        assertEquals("large-tx:merchant:3", insightDismissalKey("large-tx", "merchant", 3.0))
        assertEquals("weekly-spike:week:120", insightDismissalKey("weekly-spike", "week", 120.0))
        assertEquals("spike:Food:0", insightDismissalKey("spike", "Food", -5.0))
        assertEquals("spike:Food:49", insightDismissalKey("spike", "Food", 49.9))
        assertEquals("spike:Food:0", insightDismissalKey("spike", "Food", Double.NaN))
        assertEquals("spike:Food:0", insightDismissalKey("spike", "Food", Double.POSITIVE_INFINITY))
    }

    @Test
    fun dismissalKey_higherSeverityIsDifferentKey() {
        val warned = insightDismissalKey("spike", "Food", 50.0)
        assertNotEquals(warned, insightDismissalKey("spike", "Food", 80.0))
        assertNotEquals(warned, insightDismissalKey("card-use", "Food", 50.0))
        assertNotEquals(warned, insightDismissalKey("spike", "Travel", 50.0))

        val dismissals = mapOf(warned to 1_700_000_000_000L)
        assertEquals(true, isInsightDismissed(dismissals, warned))
        assertEquals(false, isInsightDismissed(dismissals, insightDismissalKey("spike", "Food", 80.0)))
    }

    @Test
    fun isInsightDismissed_onlyPresentValidEntryTolerant() {
        assertEquals(true, isInsightDismissed(mapOf("spike:Food:50" to 100L), "spike:Food:50"))
        assertEquals(true, isInsightDismissed(mapOf("spike:Food:50" to 0L), "spike:Food:50"))
        assertEquals(false, isInsightDismissed(emptyMap<String, Long>(), "spike:Food:50"))
        assertEquals(false, isInsightDismissed(mapOf("spike:Food:50" to -1L), "spike:Food:50"))
        assertEquals(false, isInsightDismissed(mapOf("spike:Food:50" to "100"), "spike:Food:50"))
        assertEquals(false, isInsightDismissed(null, "spike:Food:50"))
        assertEquals(false, isInsightDismissed(null, "spike:Food:50")) // JS undefined
        assertEquals(false, isInsightDismissed("nope", "spike:Food:50"))
        assertEquals(false, isInsightDismissed(mapOf("spike:Food:50" to 100L), ""))
        assertEquals(false, isInsightDismissed(mapOf("spike:Food:50" to 100L), 42))
    }

    @Test
    fun backupPayload_conscienceOnlyWhenDifferentFromDefaults() {
        assertFalse(buildBackupPayload(base).containsKey("consciencePrefs"))
        assertFalse(
            buildBackupPayload(base.copy(consciencePrefs = mapOf<String, Any?>("burst" to true, "lateNight" to true, "weeklySpike" to false)))
                .containsKey("consciencePrefs"),
        )
        assertFalse(buildBackupPayload(base.copy(consciencePrefs = mapOf<String, Any?>("burst" to "yes"))).containsKey("consciencePrefs"))
        assertEquals(
            ConsciencePrefs(false, true, false),
            buildBackupPayload(base.copy(consciencePrefs = mapOf<String, Any?>("burst" to false)))["consciencePrefs"],
        )
        assertEquals(
            ConsciencePrefs(false, true, true),
            buildBackupPayload(
                base.copy(consciencePrefs = mapOf<String, Any?>("burst" to false, "lateNight" to "x", "weeklySpike" to true, "extra" to 1)),
            )["consciencePrefs"],
        )
    }

    @Test
    fun backupPayload_dismissalsOnlyWhenNonEmpty() {
        assertFalse(buildBackupPayload(base).containsKey("insightDismissals"))
        assertFalse(buildBackupPayload(base.copy(insightDismissals = emptyMap<String, Any?>())).containsKey("insightDismissals"))
        assertFalse(
            buildBackupPayload(base.copy(insightDismissals = mapOf<String, Any?>("bad\nkey:1" to 100L, "neg:1" to -1L)))
                .containsKey("insightDismissals"),
        )
        assertEquals(
            mapOf("spike:Food:50" to 123L),
            buildBackupPayload(
                base.copy(insightDismissals = mapOf<String, Any?>("spike:Food:50" to 123L, "bad\nkey:1" to 100L, "float:1" to 1.5)),
            )["insightDismissals"],
        )
    }

    @Test
    fun extract_conscienceOnlyWhenPrefsObjectPresent() {
        val current = base.copy(
            monthlyLimitPaise = 3_000_000L,
            consciencePrefs = ConsciencePrefs(false, false, true),
        )
        assertNull(extractBackupSettingsPatch(emptyMap(), current).consciencePrefs)
        assertNull(extractBackupSettingsPatch(mapOf("consciencePrefs" to "nope"), current).consciencePrefs)
        assertNull(extractBackupSettingsPatch(mapOf("consciencePrefs" to 42), current).consciencePrefs)
        assertNull(extractBackupSettingsPatch(mapOf("consciencePrefs" to null), current).consciencePrefs)
        assertNull(extractBackupSettingsPatch(mapOf("consciencePrefs" to emptyList<Any?>()), current).consciencePrefs)
        assertEquals(
            ConsciencePrefs(true, true, false),
            extractBackupSettingsPatch(mapOf("consciencePrefs" to mapOf<String, Any?>("weeklySpike" to false)), current).consciencePrefs,
        )
        assertEquals(
            ConsciencePrefs(false, true, false),
            extractBackupSettingsPatch(mapOf("consciencePrefs" to mapOf<String, Any?>("burst" to false, "lateNight" to 1)), current).consciencePrefs,
        )
        assertEquals(
            ConsciencePrefs(true, true, false),
            extractBackupSettingsPatch(mapOf("consciencePrefs" to emptyMap<String, Any?>()), current).consciencePrefs,
        )
    }

    @Test
    fun extract_dismissalsOnlyWhenNonEmpty() {
        val current = base.copy(monthlyLimitPaise = 3_000_000L, insightDismissals = mapOf("old:1" to 1L))
        assertNull(extractBackupSettingsPatch(emptyMap(), current).insightDismissals)
        assertNull(extractBackupSettingsPatch(mapOf("insightDismissals" to "nope"), current).insightDismissals)
        assertNull(extractBackupSettingsPatch(mapOf("insightDismissals" to emptyList<Any?>()), current).insightDismissals)
        assertNull(extractBackupSettingsPatch(mapOf("insightDismissals" to emptyMap<String, Any?>()), current).insightDismissals)
        assertNull(
            extractBackupSettingsPatch(mapOf("insightDismissals" to mapOf<String, Any?>("bad\nkey:1" to 100L, "neg:1" to -1L)), current)
                .insightDismissals,
        )
        assertEquals(
            mapOf("spike:Food:50" to 123L, "card:hdfc|1234:85" to 0L),
            extractBackupSettingsPatch(
                mapOf("insightDismissals" to mapOf<String, Any?>("spike:Food:50" to 123L, "float:1" to 1.5, "card:hdfc|1234:85" to 0L)),
                current,
            ).insightDismissals,
        )
    }

    @Test
    fun backupRoundTrip_prefsAndDismissals() {
        val payload = buildBackupPayload(
            base.copy(
                consciencePrefs = mapOf<String, Any?>("burst" to false, "lateNight" to true, "weeklySpike" to true),
                insightDismissals = mapOf<String, Any?>(
                    "spike:Food:50" to 1_700_000_000_000L,
                    "card-use:hdfc|1234:85" to 42L,
                ),
            ),
        )
        val current = base.copy(
            monthlyLimitPaise = 3_000_000L,
            consciencePrefs = ConsciencePrefs(true, false, false),
            insightDismissals = mapOf("old:1" to 1L),
        )
        val restored = extractBackupSettingsPatch(payload, current)
        assertEquals(ConsciencePrefs(false, true, true), restored.consciencePrefs)
        assertEquals(
            mapOf("spike:Food:50" to 1_700_000_000_000L, "card-use:hdfc|1234:85" to 42L),
            restored.insightDismissals,
        )

        val defaultsPayload = buildBackupPayload(
            base.copy(
                consciencePrefs = mapOf<String, Any?>("burst" to true, "lateNight" to true, "weeklySpike" to false),
                insightDismissals = emptyMap<String, Any?>(),
            ),
        )
        val preserved = extractBackupSettingsPatch(defaultsPayload, current)
        assertNull(preserved.consciencePrefs)
        assertNull(preserved.insightDismissals)
    }

    // ---- sanitizeRules -----------------------------------------------------

    @Test
    fun rules_validRowsRoundTripSystemPreserved() {
        assertEquals(
            listOf(
                StoredRule(
                    smartRule(
                        id = "r1",
                        name = "Zomato food",
                        system = true,
                        conditions = listOf(RuleCondition(RuleField.MERCHANT, "contains", "zom")),
                        actions = listOf(RuleAction(RuleActionType.SET_CATEGORY, "Dining")),
                    ),
                    7L,
                ),
                StoredRule(smartRule("r2", system = false), 0L),
                StoredRule(smartRule("r3"), 0L),
            ),
            sanitizeRules(
                listOf(
                    ruleMap(
                        " r1 ",
                        mapOf(
                            "name" to "  Zomato food  ",
                            "system" to true,
                            "usageCount" to 7L,
                            "conditions" to listOf(
                                mapOf<String, Any?>("field" to "merchant", "op" to "contains", "value" to " zom ", "connector" to "OR"),
                            ),
                            "actions" to listOf(mapOf<String, Any?>("type" to "setCategory", "value" to " Dining ")),
                        ),
                    ),
                    ruleMap("r2", mapOf("system" to false, "usageCount" to 0L)),
                    ruleMap("r3"),
                ),
            ),
        )
        assertNull(sanitizeRules(listOf(ruleMap("r3")))[0].rule.system)
    }

    @Test
    fun rules_nonArraysAndInvalidRowsDropSilently() {
        assertEquals(emptyList<StoredRule>(), sanitizeRules(null))
        assertEquals(emptyList<StoredRule>(), sanitizeRules(null)) // JS undefined
        assertEquals(emptyList<StoredRule>(), sanitizeRules("rules"))
        assertEquals(emptyList<StoredRule>(), sanitizeRules(emptyMap<String, Any?>()))
        val out = sanitizeRules(
            listOf(
                null,
                "x",
                emptyList<Any?>(),
                ruleMap(""),
                ruleMap("bad-op", mapOf("conditions" to listOf(mapOf<String, Any?>("field" to "merchant", "op" to "between", "value" to 1)))),
                ruleMap("empty-conds", mapOf("conditions" to emptyList<Any?>())),
                ruleMap("empty-actions", mapOf("actions" to emptyList<Any?>())),
                ruleMap("long-name", mapOf("name" to "a".repeat(61))),
                ruleMap("bad-system", mapOf("system" to "yes")),
                ruleMap("no-enabled", mapOf("enabled" to null)),
                ruleMap("unknown-key", mapOf("bogus" to 1)),
                ruleMap("ok"),
            ),
        )
        assertEquals(listOf("ok"), out.map { it.rule.id })
        assertEquals(3L, sanitizeRules(listOf(ruleMap("u", mapOf("usageCount" to 3L))))[0].usageCount)
        assertEquals(
            listOf("dup"),
            sanitizeRules(listOf(ruleMap("dup", mapOf("conditions" to emptyList<Any?>())), ruleMap("dup"))).map { it.rule.id },
        )
    }

    @Test
    fun rules_dupIdsFirstValidWinsTrimmed() {
        val out = sanitizeRules(
            listOf(
                ruleMap("dup", mapOf("name" to "First")),
                ruleMap(" dup ", mapOf("name" to "Second")),
                ruleMap("other"),
            ),
        )
        assertEquals(listOf("dup", "other"), out.map { it.rule.id })
        assertEquals("First", out[0].rule.name)
    }

    @Test
    fun rules_capsUserAt90ReservedSystemSlotsInvalidNoSlots() {
        val many = (0 until 105).map { ruleMap("r$it") }
        val capped = sanitizeRules(many)
        assertEquals(90, capped.size)
        assertEquals("r89", capped[89].rule.id)

        val withInvalidFirst = (0 until 5).map { ruleMap("bad$it", mapOf("conditions" to emptyList<Any?>())) } +
            (0 until 100).map { ruleMap("v$it") }
        val kept = sanitizeRules(withInvalidFirst)
        assertEquals(90, kept.size)
        assertEquals("v0", kept[0].rule.id)
        assertEquals("v89", kept[89].rule.id)
    }

    @Test
    fun rules_systemRowsAfter100UsersSurviveReservedSlots() {
        val users = (0 until 100).map { ruleMap("r$it") }
        val systems = (0 until 10).map { ruleMap("system-builtin-b${it + 1}", mapOf("system" to true, "enabled" to (it != 0))) }
        val capped = sanitizeRules(users + systems)
        assertEquals(100, capped.size)
        assertEquals(systems.map { it["id"] }, capped.drop(90).map { it.rule.id })
        assertEquals(false, capped[90].rule.enabled)
        assertEquals("r89", capped[89].rule.id)
    }

    @Test
    fun rules_nonTemplateSystemRowsDoNotConsumeTemplateSlots() {
        val user = ruleMap("user-first")
        val bogus = (0 until 100).map { ruleMap("bogus$it", mapOf("system" to true)) }
        val capped = sanitizeRules(listOf(user) + bogus)
        assertEquals(90, capped.size)
        assertEquals("user-first", capped[0].rule.id)
        assertFalse(capped.any { it.rule.id == "bogus99" })
    }

    @Test
    fun rules_recognizedTemplateIdsKeepReservedSlotsAfterUserCap() {
        val users = (0 until 95).map { ruleMap("u$it") }
        val template = ruleMap("system-builtin-b1", mapOf("system" to true, "enabled" to false))
        val capped = sanitizeRules(users + template)
        assertEquals(91, capped.size)
        assertEquals("system-builtin-b1", capped.last().rule.id)
        assertEquals(false, capped.last().rule.enabled)
    }

    private data class TestPastTx(
        val id: Long = 1L,
        override val amountPaise: Long = 50000L,
        override val isIncome: Boolean = false,
        override val merchant: String = "Zomato",
        override val category: String = "Other",
        override val bankName: String? = "HDFC",
        override val accountMask: String? = "1234",
        override val isDeleted: Boolean? = false,
        override val userEdited: Boolean? = null,
        val paymentMethod: String? = null,
    ) : RulePastTx<TestPastTx> {
        override fun withRuleFields(category: String, merchant: String): TestPastTx =
            copy(category = category, merchant = merchant)
    }

    private fun twoPassRule(
        id: String = "tp1",
        system: Boolean? = null,
        conditions: List<RuleCondition> = listOf(RuleCondition(RuleField.MERCHANT, "contains", "zomato")),
        actions: List<RuleAction> = listOf(RuleAction(RuleActionType.SET_CATEGORY, "Food")),
    ): SmartRule = SmartRule(id, "TP", true, 1L, system, 1000L, conditions, actions)

    @Test
    fun applyRulesToPastTwoPass_userRuleSeesSystemEnrichedRow() {
        val system = twoPassRule(id = "system-builtin-b5", system = true)
        val user = twoPassRule(
            id = "user-rename",
            conditions = listOf(RuleCondition(RuleField.CATEGORY, "eq", "Food")),
            actions = listOf(RuleAction(RuleActionType.RENAME_MERCHANT, "Zomato Ltd")),
        )
        val t = TestPastTx(category = "Food")
        val out = applyRulesToPastTwoPass(listOf(system, user), listOf(t))
        assertEquals("Zomato Ltd", out.txs[0].merchant)
        assertEquals(1, out.changedCount)
    }

    @Test
    fun applyRulesToPastTwoPass_userRuleBlockInPass2RestoresOriginal() {
        val system = twoPassRule(id = "system-builtin-b5", system = true)
        val blocker = twoPassRule(id = "blocker", actions = listOf(RuleAction(RuleActionType.BLOCK_SAVE)))
        val t = TestPastTx()
        val out = applyRulesToPastTwoPass(listOf(system, blocker), listOf(t))
        assertSame(t, out.txs[0])
        assertEquals(0, out.changedCount)
        assertTrue(out.blockedCount >= 1)
    }

    @Test
    fun applyRulesToPastTwoPass_systemRuleBlockInPass1RestoresOriginal() {
        val systemBlock = twoPassRule(
            id = "system-block",
            system = true,
            actions = listOf(RuleAction(RuleActionType.BLOCK_SAVE)),
        )
        val user = twoPassRule(
            id = "user-rename",
            actions = listOf(RuleAction(RuleActionType.RENAME_MERCHANT, "Zomato Ltd")),
        )
        val t = TestPastTx()
        val out = applyRulesToPastTwoPass(listOf(systemBlock, user), listOf(t))
        assertSame(t, out.txs[0])
        assertEquals(0, out.changedCount)
        assertTrue(out.blockedCount >= 1)
    }

    @Test
    fun applyRulesToPastTwoPass_transferPreservationBetweenPasses() {
        val system = twoPassRule(id = "system-builtin-b5", system = true)
        val blocker = twoPassRule(
            id = "block-transfer",
            conditions = listOf(RuleCondition(RuleField.CATEGORY, "eq", "Transfer")),
            actions = listOf(RuleAction(RuleActionType.BLOCK_SAVE)),
        )
        val original = TestPastTx(category = "Transfer")
        val blocked = applyRulesToPastTwoPass(listOf(system, blocker), listOf(original))
        assertSame(original, blocked.txs[0])
        assertEquals(0, blocked.changedCount)
        assertTrue(blocked.blockedCount >= 1)

        val rename = twoPassRule(
            id = "rename-transfer",
            conditions = listOf(RuleCondition(RuleField.CATEGORY, "eq", "Transfer")),
            actions = listOf(RuleAction(RuleActionType.RENAME_MERCHANT, "Zomato Ltd")),
        )
        val renamed = applyRulesToPastTwoPass(listOf(system, rename), listOf(original))
        assertEquals("Zomato Ltd", renamed.txs[0].merchant)
        assertEquals("Transfer", renamed.txs[0].category)
        assertEquals(1, renamed.changedCount)

        val unchanged = applyRulesToPastTwoPass(listOf(system), listOf(original))
        assertSame(original, unchanged.txs[0])
        assertEquals(0, unchanged.changedCount)

        // paymentMethod branch (JS: paymentMethod?.trim().toUpperCase() === 'TRANSFER');
        // RulePastTx has no paymentMethod, so the caller supplies it.
        val byPaymentMethod = TestPastTx(category = "Other", paymentMethod = " transfer ")
        val preserved = applyRulesToPastTwoPass(listOf(system), listOf(byPaymentMethod)) { it.paymentMethod }
        assertEquals("Transfer", preserved.txs[0].category)
        assertEquals(1, preserved.changedCount)
    }

    @Test
    fun rules_usageCountSafeIntNonNegativeElse0RowKept() {
        assertEquals(42L, sanitizeRules(listOf(ruleMap("r", mapOf("usageCount" to 42L))))[0].usageCount)
        assertEquals(0L, sanitizeRules(listOf(ruleMap("r", mapOf("usageCount" to 0L))))[0].usageCount)
        for (bad in listOf<Any?>(
            -1L, 1.5, "3", Double.NaN, Double.POSITIVE_INFINITY, null, null, emptyMap<String, Any?>(), 9_007_199_254_740_992L,
        )) {
            val out = sanitizeRules(listOf(ruleMap("r", mapOf("usageCount" to bad))))
            assertEquals(1, out.size)
            assertEquals(0L, out[0].usageCount)
        }
    }

    @Test
    fun backupPayload_rulesOnlyWhenNonEmpty() {
        assertFalse(buildBackupPayload(base).containsKey("rules"))
        assertFalse(buildBackupPayload(base.copy(rules = emptyList<Any?>())).containsKey("rules"))
        assertFalse(buildBackupPayload(base.copy(rules = listOf(ruleMap("bad", mapOf("conditions" to emptyList<Any?>()))))).containsKey("rules"))
        val payload = buildBackupPayload(
            base.copy(rules = listOf(ruleMap(" r1 ", mapOf("name" to " Zomato food ", "system" to true, "usageCount" to 2L)))),
        )
        assertEquals(
            listOf(StoredRule(smartRule("r1", name = "Zomato food", system = true), 2L)),
            payload["rules"],
        )
    }

    @Test
    fun extract_rulesOnlyWhenNonEmpty() {
        val current = base.copy(monthlyLimitPaise = 3_000_000L, rules = listOf(ruleMap("cur")))
        assertNull(extractBackupSettingsPatch(emptyMap(), current).rules)
        assertNull(extractBackupSettingsPatch(mapOf("rules" to "nope"), current).rules)
        assertNull(extractBackupSettingsPatch(mapOf("rules" to emptyList<Any?>()), current).rules)
        assertNull(extractBackupSettingsPatch(mapOf("rules" to listOf(ruleMap("bad", mapOf("conditions" to emptyList<Any?>())))), current).rules)
        assertEquals(
            listOf(StoredRule(smartRule("r1", name = "Zomato food"), 5L)),
            extractBackupSettingsPatch(
                mapOf("rules" to listOf(ruleMap(" r1 ", mapOf("name" to " Zomato food ", "usageCount" to 5L)))),
                current,
            ).rules,
        )
    }

    @Test
    fun backupRoundTrip_rules() {
        val payload = buildBackupPayload(
            base.copy(
                rules = listOf(
                    ruleMap("r1", mapOf("system" to true, "usageCount" to 9L)),
                    ruleMap("r2", mapOf("enabled" to false, "actions" to listOf(mapOf<String, Any?>("type" to "blockSave")))),
                ),
            ),
        )
        val current = base.copy(monthlyLimitPaise = 3_000_000L, rules = listOf(ruleMap("cur")))
        assertEquals(payload["rules"], extractBackupSettingsPatch(payload, current).rules)

        val ruleLess = buildBackupPayload(base)
        assertNull(extractBackupSettingsPatch(ruleLess, current).rules)
    }

    // ---- home layout -------------------------------------------------------

    private val homeCanonical = listOf(
        "hero", "safeToSpend", "reviewBanner", "shortcuts",
        "budgets", "bankAccounts", "recent", "activity",
    )

    @Test
    fun homeConstants_canonicalLockedLabels() {
        assertEquals(homeCanonical, HOME_SECTION_IDS)
        assertEquals(listOf("hero", "recent"), HOME_LOCKED_SECTION_IDS)
        for (id in homeCanonical) {
            assertTrue(HOME_SECTION_LABELS[id] is String)
            assertTrue(HOME_SECTION_LABELS.getValue(id).isNotEmpty())
        }
    }

    @Test
    fun homeLayout_nonArrayInputsFallBackToCanonical() {
        for ((orderRaw, hiddenRaw) in listOf<Pair<Any?, Any?>>(
            null to null,
            null to "hidden",
            "hero" to 42,
            emptyMap<String, Any?>() to emptyMap<String, Any?>(),
        )) {
            assertEquals(HomeLayout(homeCanonical, emptyList()), sanitizeHomeLayout(orderRaw, hiddenRaw))
        }
        assertEquals(HomeLayout(homeCanonical, emptyList()), sanitizeHomeLayout(emptyList<Any?>(), emptyList<Any?>()))
    }

    @Test
    fun homeLayout_unknownDuplicateNonStringDropTrimmed() {
        val out = sanitizeHomeLayout(
            listOf("shortcuts", "bogus", "shortcuts", 42, null, "budgets", " hero ", "HERO"),
            listOf("budgets", "bogus", "budgets", 42, " bankAccounts "),
        )
        assertEquals(
            listOf("hero", "shortcuts", "budgets", "safeToSpend", "reviewBanner", "bankAccounts", "recent", "activity"),
            out.order,
        )
        assertEquals(listOf("budgets", "bankAccounts"), out.hidden)
    }

    @Test
    fun homeLayout_missingKnownIdsAppendCanonical() {
        assertEquals(
            listOf("hero", "activity", "budgets", "safeToSpend", "reviewBanner", "shortcuts", "bankAccounts", "recent"),
            sanitizeHomeLayout(listOf("activity", "budgets"), emptyList<Any?>()).order,
        )
    }

    @Test
    fun homeLayout_heroPinnedFirstFromReversed() {
        assertEquals(
            listOf("hero", "activity", "recent", "bankAccounts", "budgets", "shortcuts", "reviewBanner", "safeToSpend"),
            sanitizeHomeLayout(homeCanonical.reversed(), emptyList<Any?>()).order,
        )
    }

    @Test
    fun homeLayout_lockedRemovedFromHiddenCaps() {
        val out = sanitizeHomeLayout(homeCanonical, listOf("hero", "recent", "budgets", "hero"))
        assertEquals(listOf("budgets"), out.hidden)
        assertEquals(homeCanonical.size, sanitizeHomeLayout(homeCanonical + homeCanonical, emptyList<Any?>()).order.size)
        assertTrue(sanitizeHomeLayout(emptyList<Any?>(), homeCanonical).hidden.size <= homeCanonical.size - 2)
    }

    @Test
    fun homeLayout_resultsAreFreshCopies() {
        val first = sanitizeHomeLayout(null, null)
        @Suppress("UNCHECKED_CAST")
        (first.order as MutableList<String>).add("bogus")
        @Suppress("UNCHECKED_CAST")
        (first.order as MutableList<String>)[0] = "bogus"
        @Suppress("UNCHECKED_CAST")
        (first.hidden as MutableList<String>).add("budgets")
        assertEquals(homeCanonical, HOME_SECTION_IDS)
        assertEquals(HomeLayout(homeCanonical, emptyList()), sanitizeHomeLayout(null, null))
    }

    @Test
    fun backupPayload_homeLayoutOnlyWhenNonDefaultPair() {
        assertFalse(buildBackupPayload(base).containsKey("homeSectionOrder"))
        assertFalse(buildBackupPayload(base).containsKey("homeHiddenSections"))
        val defaults = buildBackupPayload(base.copy(homeSectionOrder = homeCanonical, homeHiddenSections = emptyList<Any?>()))
        assertFalse(defaults.containsKey("homeSectionOrder"))
        assertFalse(defaults.containsKey("homeHiddenSections"))
        val corrupt = buildBackupPayload(base.copy(homeSectionOrder = listOf("bogus"), homeHiddenSections = listOf("hero", "recent")))
        assertFalse(corrupt.containsKey("homeSectionOrder"))
        assertFalse(corrupt.containsKey("homeHiddenSections"))

        val reordered = buildBackupPayload(base.copy(homeSectionOrder = listOf("budgets", "hero", "bogus"), homeHiddenSections = emptyList<Any?>()))
        assertEquals(
            listOf("hero", "budgets", "safeToSpend", "reviewBanner", "shortcuts", "bankAccounts", "recent", "activity"),
            reordered["homeSectionOrder"],
        )
        assertEquals(emptyList<String>(), reordered["homeHiddenSections"])

        val hiddenOnly = buildBackupPayload(base.copy(homeSectionOrder = homeCanonical, homeHiddenSections = listOf("activity", "hero", "bogus")))
        assertEquals(homeCanonical, hiddenOnly["homeSectionOrder"])
        assertEquals(listOf("activity"), hiddenOnly["homeHiddenSections"])
    }

    @Test
    fun extract_homeLayoutOnlyWhenBackupFieldPresent() {
        val current = base.copy(
            monthlyLimitPaise = 3_000_000L,
            homeSectionOrder = listOf("hero", "budgets", "safeToSpend", "reviewBanner", "shortcuts", "bankAccounts", "recent", "activity"),
            homeHiddenSections = listOf("budgets"),
        )
        assertNull(extractBackupSettingsPatch(emptyMap(), current).homeSectionOrder)
        assertNull(extractBackupSettingsPatch(emptyMap(), current).homeHiddenSections)
        assertNull(extractBackupSettingsPatch(mapOf("homeSectionOrder" to "nope", "homeHiddenSections" to 42), current).homeSectionOrder)
        val orderOnly = extractBackupSettingsPatch(mapOf("homeSectionOrder" to listOf("recent", "hero")), current)
        assertEquals(
            listOf("hero", "recent", "safeToSpend", "reviewBanner", "shortcuts", "budgets", "bankAccounts", "activity"),
            orderOnly.homeSectionOrder,
        )
        assertEquals(emptyList<String>(), orderOnly.homeHiddenSections)
        val hiddenOnly = extractBackupSettingsPatch(mapOf("homeHiddenSections" to listOf("hero", "activity")), current)
        assertEquals(homeCanonical, hiddenOnly.homeSectionOrder)
        assertEquals(listOf("activity"), hiddenOnly.homeHiddenSections)
    }

    @Test
    fun backupRoundTrip_homeLayout() {
        val payload = buildBackupPayload(
            base.copy(homeSectionOrder = listOf("activity", "hero", "shortcuts"), homeHiddenSections = listOf("budgets", "recent")),
        )
        val current = base.copy(
            monthlyLimitPaise = 3_000_000L,
            homeSectionOrder = homeCanonical,
            homeHiddenSections = emptyList<Any?>(),
        )
        val restored = extractBackupSettingsPatch(payload, current)
        assertEquals(payload["homeSectionOrder"], restored.homeSectionOrder)
        assertEquals(payload["homeHiddenSections"], restored.homeHiddenSections)

        val defaultsPayload = buildBackupPayload(base.copy(homeSectionOrder = homeCanonical, homeHiddenSections = emptyList<Any?>()))
        val preserved = extractBackupSettingsPatch(defaultsPayload, current)
        assertNull(preserved.homeSectionOrder)
        assertNull(preserved.homeHiddenSections)
    }

    // ---- number / date format ---------------------------------------------

    @Test
    fun numberAndDateFormat_exactEnumsElseNull() {
        assertEquals(NumberGrouping.IN, sanitizeNumberFormat("in"))
        assertEquals(NumberGrouping.INTL, sanitizeNumberFormat("intl"))
        assertNull(sanitizeNumberFormat("IN"))
        assertNull(sanitizeNumberFormat("en-IN"))
        assertNull(sanitizeNumberFormat(""))
        assertNull(sanitizeNumberFormat(null)) // JS undefined
        assertNull(sanitizeNumberFormat(null))
        assertNull(sanitizeNumberFormat(42))
        assertEquals(DateFormatPref.DMY, sanitizeDateFormat("DMY"))
        assertEquals(DateFormatPref.MDY, sanitizeDateFormat("MDY"))
        assertEquals(DateFormatPref.ISO, sanitizeDateFormat("ISO"))
        assertNull(sanitizeDateFormat("dmy"))
        assertNull(sanitizeDateFormat("YMD"))
        assertNull(sanitizeDateFormat(null)) // JS undefined
        assertNull(sanitizeDateFormat(null))
        assertNull(sanitizeDateFormat(0))
    }

    @Test
    fun backupPayload_formatsOnlyWhenNonDefault() {
        assertFalse(buildBackupPayload(base).containsKey("numberFormat"))
        assertFalse(buildBackupPayload(base).containsKey("dateFormat"))
        assertFalse(buildBackupPayload(base.copy(numberFormat = "in")).containsKey("numberFormat"))
        assertFalse(buildBackupPayload(base.copy(dateFormat = "DMY")).containsKey("dateFormat"))
        assertFalse(buildBackupPayload(base.copy(numberFormat = "bogus")).containsKey("numberFormat"))
        assertFalse(buildBackupPayload(base.copy(dateFormat = "bogus")).containsKey("dateFormat"))
        val payload = buildBackupPayload(base.copy(numberFormat = "intl", dateFormat = "ISO"))
        assertEquals("intl", payload["numberFormat"])
        assertEquals("ISO", payload["dateFormat"])
        val mdy = buildBackupPayload(base.copy(dateFormat = "MDY"))
        assertEquals("MDY", mdy["dateFormat"])
        assertFalse(mdy.containsKey("numberFormat"))
    }

    @Test
    fun extract_formatsOnlyWhenPresentAndValid() {
        val current = base.copy(
            monthlyLimitPaise = 3_000_000L,
            numberFormat = NumberGrouping.INTL,
            dateFormat = DateFormatPref.MDY,
        )
        assertNull(extractBackupSettingsPatch(emptyMap(), current).numberFormat)
        assertNull(extractBackupSettingsPatch(emptyMap(), current).dateFormat)
        assertNull(extractBackupSettingsPatch(mapOf("numberFormat" to "bogus"), current).numberFormat)
        assertNull(extractBackupSettingsPatch(mapOf("dateFormat" to "bogus"), current).dateFormat)
        assertNull(extractBackupSettingsPatch(mapOf("numberFormat" to 42), current).numberFormat)
        assertNull(extractBackupSettingsPatch(mapOf("dateFormat" to null), current).dateFormat)
        val restored = extractBackupSettingsPatch(mapOf("numberFormat" to "in", "dateFormat" to "ISO"), current)
        assertEquals(NumberGrouping.IN, restored.numberFormat)
        assertEquals(DateFormatPref.ISO, restored.dateFormat)
    }

    @Test
    fun backupRoundTrip_formats() {
        val current = base.copy(
            monthlyLimitPaise = 3_000_000L,
            numberFormat = NumberGrouping.IN,
            dateFormat = DateFormatPref.DMY,
        )
        val payload = buildBackupPayload(base.copy(numberFormat = "intl", dateFormat = "MDY"))
        val restored = extractBackupSettingsPatch(payload, current)
        assertEquals(NumberGrouping.INTL, restored.numberFormat)
        assertEquals(DateFormatPref.MDY, restored.dateFormat)
        val defaultsPayload = buildBackupPayload(base)
        val preserved = extractBackupSettingsPatch(defaultsPayload, current)
        assertNull(preserved.numberFormat)
        assertNull(preserved.dateFormat)
    }

    // ---- tracked bills -----------------------------------------------------

    @Test
    fun trackedBills_validAnchorPreservedRounded() {
        val anchor = 1_700_000_000_000L
        val out = sanitizeTrackedBills(listOf(bill(mapOf("anchorMs" to anchor + 0.4))))
        assertEquals(1, out.size)
        assertEquals(anchor, out[0].anchorMs)
        assertEquals(anchor + 28 * dayMs, out[0].nextDueMs)
    }

    @Test
    fun trackedBills_presentButInvalidAnchorOmitted() {
        // TrackedBill.anchorMs is a nullable field, so JS `'anchorMs' in row`
        // (key absence) cannot be distinguished from null here; null is the
        // closest representable assertion for an omitted anchor.
        for (bad in listOf<Any?>(null, 0L, -5L, Double.NaN, Double.POSITIVE_INFINITY, "1700000000000", true)) {
            val out = sanitizeTrackedBills(listOf(bill(mapOf("anchorMs" to bad))))
            assertEquals(1, out.size)
            assertNull("anchorMs=$bad must omit", out[0].anchorMs)
        }
    }

    @Test
    fun trackedBills_paymentCountersAboveIntRangeAccepted() {
        // Counters are Long: values past Int.MAX_VALUE are valid JS safe
        // integers and must no longer be rejected at the sanitizer boundary.
        val big = Int.MAX_VALUE.toLong() + 5
        val out = sanitizeTrackedBills(
            listOf(bill(mapOf("paymentsMade" to big, "totalPayments" to big + 1))),
        )
        assertEquals(1, out.size)
        assertEquals(big, out[0].paymentsMade)
        assertEquals(big + 1, out[0].totalPayments)
        assertEquals(true, out[0].active)
    }

    @Test
    fun trackedBills_absentAnchorMigratesOnceFromNextDue() {
        val legacyNext = now + 28 * dayMs
        val first = sanitizeTrackedBills(listOf(bill()))
        assertEquals(legacyNext, first[0].anchorMs)
        val second = sanitizeTrackedBills(
            listOf(bill(mapOf("nextDueMs" to legacyNext + 30 * dayMs, "anchorMs" to first[0].anchorMs))),
        )
        assertEquals(legacyNext, second[0].anchorMs)
        assertEquals(legacyNext + 30 * dayMs, second[0].nextDueMs)
    }

    @Test
    fun backupRoundTrip_billAnchor() {
        val anchor = 1_700_000_000_000L
        val payload = buildBackupPayload(base.copy(trackedBills = listOf(bill(mapOf("anchorMs" to anchor)))))
        assertEquals(listOf(billRow(anchorMs = anchor)), payload["trackedBills"])
        val current = base.copy(monthlyLimitPaise = 3_000_000L, trackedBills = emptyList<Any?>())
        assertEquals(listOf(billRow(anchorMs = anchor)), extractBackupSettingsPatch(payload, current).trackedBills)
    }

    // ---- DB v7 outcome fields ---------------------------------------------

    @Test
    fun evidenceSnippet_cleanOneLinerTrimmedNullForNonStrings() {
        assertEquals("Rs 125 debited to Zomato", sanitizeEvidenceSnippet("Rs 125 debited to Zomato"))
        assertEquals("padded snippet", sanitizeEvidenceSnippet("  padded snippet  "))
        assertNull(sanitizeEvidenceSnippet(""))
        assertNull(sanitizeEvidenceSnippet("   "))
        assertNull(sanitizeEvidenceSnippet(null))
        assertNull(sanitizeEvidenceSnippet(null)) // JS undefined
        assertNull(sanitizeEvidenceSnippet(42))
        assertNull(sanitizeEvidenceSnippet(emptyMap<String, Any?>()))
    }

    @Test
    fun evidenceSnippet_controlCharDropsToNull() {
        assertNull(sanitizeEvidenceSnippet("line one\nline two"))
        assertNull(sanitizeEvidenceSnippet("tab\there"))
        assertNull(sanitizeEvidenceSnippet("bell\u0007ring"))
        assertNull(sanitizeEvidenceSnippet("del\u007fchar"))
    }

    @Test
    fun evidenceSnippet_overlongTruncates120CodepointsEmojiSafe() {
        val out = sanitizeEvidenceSnippet("a".repeat(119) + "\uD83D\uDE00" + "b".repeat(10))!!
        assertEquals(120, out.codePointCount(0, out.length))
        assertTrue(out.endsWith("\uD83D\uDE00"))
        assertEquals("x".repeat(120), sanitizeEvidenceSnippet("x".repeat(121)))
        assertEquals("x".repeat(120), sanitizeEvidenceSnippet("x".repeat(120)))
    }

    @Test
    fun outcomeKind_closedWhitelistExact() {
        for (kind in listOf("debit", "credit", "card_bill", "upcoming", "financial_unparsed", "non_financial")) {
            assertEquals(kind, sanitizeOutcomeKind(kind))
        }
        for (bad in listOf<Any?>("DEBIT", "transfer", "foo", "", null, null, 1, emptyMap<String, Any?>())) {
            assertNull(sanitizeOutcomeKind(bad))
        }
    }

    @Test
    fun txConfidence_finite0To1ElseNull() {
        assertEquals(0.0, sanitizeTxConfidence(0)!!, 0.0)
        assertEquals(0.85, sanitizeTxConfidence(0.85)!!, 0.0)
        assertEquals(1.0, sanitizeTxConfidence(1)!!, 0.0)
        for (bad in listOf<Any?>(-0.1, 1.1, Double.NaN, Double.POSITIVE_INFINITY, "0.5", null, null)) {
            assertNull(sanitizeTxConfidence(bad))
        }
    }

    @Test
    fun reviewReasonAndGroupId_cleanCodesKeptGarbageNull() {
        assertEquals("uncorroborated", sanitizeReviewReason("uncorroborated"))
        assertNull(sanitizeReviewReason("bad\ncode"))
        assertNull(sanitizeReviewReason("  "))
        assertNull(sanitizeReviewReason(7))
        assertEquals("trip-goa", sanitizeTxGroupId("trip-goa"))
        assertNull(sanitizeTxGroupId(null))
    }

    @Test
    fun withSanitizedOutcomeFields_sanitizesOutcomePreservesRestAbsentToNull() {
        val clean = withSanitizedOutcomeFields(
            tx(evidenceSnippet = "ok snippet", outcomeKind = "debit", confidence = 0.9, reviewReason = "uncorroborated", groupId = null),
        )!!
        assertEquals("ok snippet", clean.evidenceSnippet)
        assertEquals("debit", clean.outcomeKind)
        assertEquals(0.9, clean.confidence!!, 0.0)
        assertEquals("Zomato", clean.merchant)
        // JS passes reviewReason: 3 (number); typed API can only hold a string,
        // so a control-char string exercises the same null outcome.
        val dirty = withSanitizedOutcomeFields(
            tx(evidenceSnippet = "bad\nsnippet", outcomeKind = "bogus", confidence = 9.0, reviewReason = "bad\ncode", groupId = ""),
        )!!
        assertNull(dirty.evidenceSnippet)
        assertNull(dirty.outcomeKind)
        assertNull(dirty.confidence)
        assertNull(dirty.reviewReason)
        assertNull(dirty.groupId)
        val bare = withSanitizedOutcomeFields(tx())!!
        assertNull(bare.evidenceSnippet)
        assertNull(bare.outcomeKind)
        assertNull(bare.confidence)
    }

    @Test
    fun backupRoundTrip_outcomeFieldsGarbageDegradesRowKept() {
        // JS also round-trips through JSON.parse(JSON.stringify(...)) and passes
        // confidence: 'high' (a string); the typed Double? can only carry null,
        // and there is no JSON dependency in these modules, so the field
        // assertions are checked directly on the built list.
        val payload = buildBackupPayload(
            base,
            transactions = listOf(
                tx(id = 7, amountPaise = 12_500L, evidenceSnippet = "Rs 125 debited", outcomeKind = "debit", confidence = 0.75),
                tx(id = 8, evidenceSnippet = "evil\n".repeat(50), outcomeKind = "nope", confidence = null),
                tx(id = 9),
            ),
            sanitizeTransaction = { withSanitizedOutcomeFields(it)!! },
        )
        @Suppress("UNCHECKED_CAST")
        val rows = payload["transactions"] as List<TxOutcome>
        assertEquals(3, rows.size)
        assertEquals("Rs 125 debited", rows[0].evidenceSnippet)
        assertEquals("debit", rows[0].outcomeKind)
        assertEquals(0.75, rows[0].confidence!!, 0.0)
        // Non-outcome fields survive the payload builder (JS spreads the row).
        assertEquals(12_500L, rows[0].amountPaise)
        assertEquals(7L, rows[0].id)
        assertNull(rows[1].evidenceSnippet)
        assertNull(rows[1].outcomeKind)
        assertNull(rows[1].confidence)
        assertNull(rows[2].evidenceSnippet)
        assertEquals("Zomato", rows[2].merchant)
    }

    @Test
    fun cardBills_canonicalKeptBadDroppedMinGtTotalNulledAliasesDropped() {
        val out = sanitizeCardBills(
            listOf(
                mapOf<String, Any?>(
                    "id" to 1L, "sender" to "AD-HDFCBK-S", "bankName" to "HDFC", "accountMask" to "1234",
                    "totalDuePaise" to 500_000L, "minDuePaise" to 25_000L, "dueMs" to 1_700_100_000_123.6,
                    "receivedMs" to 1_700_000_000_000L, "issuer" to "HDFC", "totalPaise" to 500_000L,
                    "mask" to "1234", "createdMs" to 1_700_000_000_000L,
                ),
                mapOf<String, Any?>("id" to 2L, "sender" to "X", "bankName" to null, "accountMask" to null, "totalDuePaise" to 1000L, "minDuePaise" to 5000L, "dueMs" to null, "receivedMs" to 5L),
                mapOf<String, Any?>("id" to "bad", "sender" to "X", "receivedMs" to 5L),
                mapOf<String, Any?>("id" to 3L, "sender" to "", "receivedMs" to 5L),
                mapOf<String, Any?>("id" to 4L, "sender" to "X", "receivedMs" to Double.NaN),
                mapOf<String, Any?>("id" to 5L, "sender" to "Y", "bankName" to 42, "accountMask" to "5678", "totalDuePaise" to -1L, "minDuePaise" to 10.5, "dueMs" to "soon", "receivedMs" to 9L),
                "junk",
                null,
            ),
        )
        assertEquals(3, out.size)
        assertEquals(
            CardBillRow(1L, "AD-HDFCBK-S", "HDFC", "1234", 500_000L, 25_000L, 1_700_100_000_124L, 1_700_000_000_000L),
            out[0],
        )
        assertNull(out[1].minDuePaise)
        assertNull(out[2].bankName)
        assertNull(out[2].totalDuePaise)
        assertNull(out[2].minDuePaise)
        assertNull(out[2].dueMs)
        // CardBillRow has no alias fields (issuer/totalPaise/mask/createdMs) by
        // construction, so the JS `'issuer' in out[0] === false` check is
        // structural in Kotlin rather than an assertion.
        assertEquals(emptyList<CardBillRow>(), sanitizeCardBills(null))
        assertEquals(emptyList<CardBillRow>(), sanitizeCardBills("nope"))
    }

    // ---- scheduled backup interval / due ----------------------------------

    @Test
    fun backupInterval_zeroOffFractionalRoundsCap720() {
        assertEquals(720L, BACKUP_INTERVAL_MAX_HOURS)
        assertEquals(0L, sanitizeBackupIntervalHours(0))
        assertEquals(0L, sanitizeBackupIntervalHours(0.4))
        assertEquals(1L, sanitizeBackupIntervalHours(0.5))
        assertEquals(1L, sanitizeBackupIntervalHours(1.4))
        assertEquals(2L, sanitizeBackupIntervalHours(1.5))
        assertEquals(24L, sanitizeBackupIntervalHours(23.6))
        assertEquals(168L, sanitizeBackupIntervalHours(168))
        assertEquals(720L, sanitizeBackupIntervalHours(720))
        assertEquals(720L, sanitizeBackupIntervalHours(721))
        assertEquals(720L, sanitizeBackupIntervalHours(9999))
    }

    @Test
    fun backupInterval_negativesTo0InvalidToNull() {
        assertEquals(0L, sanitizeBackupIntervalHours(-1))
        assertEquals(0L, sanitizeBackupIntervalHours(-720))
        assertEquals(0L, sanitizeBackupIntervalHours(-0.4))
        for (bad in listOf<Any?>(
            Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY,
            "24", "0", null, null, true, emptyMap<String, Any?>(), emptyList<Any?>(),
        )) {
            assertNull(sanitizeBackupIntervalHours(bad))
        }
    }

    @Test
    fun scheduledDue_intervalZeroOrInvalidNeverDue() {
        for (off in listOf<Any?>(0, 0.4, -5, null, null, Double.NaN, Double.POSITIVE_INFINITY, "24")) {
            assertEquals(false, isScheduledBackupDue(null, off, now))
            assertEquals(false, isScheduledBackupDue(now - 10_000 * 3_600_000L, off, now))
        }
    }

    @Test
    fun scheduledDue_neverBackedUpDueOnceScheduled() {
        for (never in listOf<Any?>(null, null, 0, -1, Double.NaN, Double.POSITIVE_INFINITY, "2026-01-01")) {
            assertEquals(true, isScheduledBackupDue(never, 24, now))
        }
        assertEquals(true, isScheduledBackupDue(null, 1.5, now))
    }

    @Test
    fun scheduledDue_exactEqualityDueOneMsBeforeNot() {
        val last = 1_700_000_000_000L
        val intervalMs = 24 * 3_600_000L
        assertEquals(false, isScheduledBackupDue(last, 24, last + intervalMs - 1))
        assertEquals(true, isScheduledBackupDue(last, 24, last + intervalMs))
        assertEquals(true, isScheduledBackupDue(last, 24, last + intervalMs + 1))
        assertEquals(false, isScheduledBackupDue(last, 1.5, last + 3_600_000L))
        assertEquals(true, isScheduledBackupDue(last, 1.5, last + 2 * 3_600_000L))
    }

    @Test
    fun scheduledDue_futureLastBackupNotDue() {
        assertEquals(false, isScheduledBackupDue(now + 3_600_000L, 1, now))
        assertEquals(false, isScheduledBackupDue(now + 24 * 3_600_000L, 24, now))
        assertEquals(false, isScheduledBackupDue(now - 1_000L, 24, now))
    }

    // ---- correction counters ---------------------------------------------

    // Non-object JS shapes (42, 'x', [], true) are not representable in the
    // Map?-typed API; all collapse to the null case (defaults).
    @Test
    fun correctionCounters_absentOrCorruptDefaultsFieldsIndependent() {
        val d = CorrectionEventCounters(0L, 0L, 0L)
        assertEquals(d, DEFAULT_CORRECTION_EVENT_COUNTERS)
        assertEquals(d, sanitizeCorrectionEventCounters(null as Map<String, Any?>?))
        assertEquals(CorrectionEventCounters(3L, 2L, 1L), sanitizeCorrectionEventCounters(mapOf<String, Any?>("approveAsIs" to 3, "fixFields" to 2, "editNeverReviewed" to 1)))
        assertEquals(
            CorrectionEventCounters(5L, 0L, 0L),
            sanitizeCorrectionEventCounters(mapOf<String, Any?>("approveAsIs" to 5, "fixFields" to -1, "editNeverReviewed" to "9")),
        )
        assertEquals(
            CorrectionEventCounters(0L, 0L, 0L),
            sanitizeCorrectionEventCounters(
                mapOf<String, Any?>("approveAsIs" to 1.5, "fixFields" to Double.NaN, "editNeverReviewed" to 9_007_199_254_740_992L),
            ),
        )
        val a = sanitizeCorrectionEventCounters(null as Map<String, Any?>?).copy(approveAsIs = 99)
        assertEquals(99L, a.approveAsIs)
        assertEquals(0L, DEFAULT_CORRECTION_EVENT_COUNTERS.approveAsIs)
    }

    @Test
    fun classifyCorrectionEvent_allFourOutcomes() {
        assertEquals(CorrectionEventKind.APPROVE_AS_IS, classifyCorrectionEvent(true, false))
        assertEquals(CorrectionEventKind.FIX_FIELDS, classifyCorrectionEvent(true, true))
        assertEquals(CorrectionEventKind.EDIT_NEVER_REVIEWED, classifyCorrectionEvent(false, true))
        assertNull(classifyCorrectionEvent(false, false))
    }

    @Test
    fun correctionFixRate_fixShareOfReviewedNullAtZero() {
        assertEquals(CorrectionFixRate(null, 0L), correctionFixRate(CorrectionEventCounters(0L, 0L, 0L)))
        val rate = correctionFixRate(CorrectionEventCounters(7L, 3L, 99L))
        assertEquals(0.3, rate.rate!!, 1e-12)
        assertEquals(10L, rate.reviewedEvents)
        val full = correctionFixRate(CorrectionEventCounters(0L, 4L, 0L))
        assertEquals(1.0, full.rate!!, 1e-12)
        assertEquals(4L, full.reviewedEvents)
        // JS null maps to the all-zero counters (same sanitized base).
        assertEquals(CorrectionFixRate(null, 0L), correctionFixRate(DEFAULT_CORRECTION_EVENT_COUNTERS))
        // JS Number.NaN is unrepresentable in Long fields; -1 and 2^53 still
        // exercise the sanitizer-to-zero path.
        assertEquals(CorrectionFixRate(null, 0L), correctionFixRate(CorrectionEventCounters(-1L, 0L, 9_007_199_254_740_992L)))
    }

    @Test
    fun applyCorrectionEvent_incrementsOneNeverMutates() {
        val start = CorrectionEventCounters(1L, 2L, 3L)
        assertEquals(CorrectionEventCounters(2L, 2L, 3L), applyCorrectionEvent(start, CorrectionEventKind.APPROVE_AS_IS))
        assertEquals(CorrectionEventCounters(1L, 3L, 3L), applyCorrectionEvent(start, CorrectionEventKind.FIX_FIELDS))
        assertEquals(CorrectionEventCounters(1L, 2L, 4L), applyCorrectionEvent(start, CorrectionEventKind.EDIT_NEVER_REVIEWED))
        assertEquals(CorrectionEventCounters(1L, 2L, 3L), applyCorrectionEvent(start, null))
        assertEquals(CorrectionEventCounters(1L, 2L, 3L), start)
        // JS applyCorrectionEvent(null, 'fixFields') sanitizes to defaults first.
        assertEquals(
            CorrectionEventCounters(0L, 1L, 0L),
            applyCorrectionEvent(DEFAULT_CORRECTION_EVENT_COUNTERS, CorrectionEventKind.FIX_FIELDS),
        )
    }

    // ---- bill reminder opt-in / fired keys -------------------------------

    @Test
    fun billRemindersOptIn_onlyRealBooleans() {
        assertEquals(true, sanitizeBillRemindersOptIn(true))
        assertEquals(false, sanitizeBillRemindersOptIn(false))
        for (bad in listOf<Any?>("true", "false", 1, 0, null, null, emptyMap<String, Any?>(), emptyList<Any?>(), Double.NaN)) {
            assertNull(sanitizeBillRemindersOptIn(bad))
        }
    }

    @Test
    fun overdueKey_validPartsElseNull() {
        assertEquals("b1|2026-02-10", billReminderOverdueKey("b1", "2026-02-10"))
        assertEquals("cardacct:hdfc-bank-1234|2026-02-12", billReminderOverdueKey("cardacct:hdfc-bank-1234", "2026-02-12"))
        assertEquals("a|b|2026-02-10", billReminderOverdueKey("a|b", "2026-02-10"))
        assertNull(billReminderOverdueKey("", "2026-02-10"))
        assertNull(billReminderOverdueKey("   ", "2026-02-10"))
        assertNull(billReminderOverdueKey(null, "2026-02-10"))
        assertNull(billReminderOverdueKey("b1", "2026-2-10"))
        assertNull(billReminderOverdueKey("b1", "2026-02-10\n")) // Java `$` would wrongly accept
        assertNull(billReminderOverdueKey("b1", "10/02/2026"))
        assertNull(billReminderOverdueKey("b1", "2026-13-01"))
        assertNull(billReminderOverdueKey("b1", "2026-02-32"))
        assertNull(billReminderOverdueKey("b1", ""))
        assertNull(billReminderOverdueKey("b1", null))
        assertNull(billReminderOverdueKey("b1\nx", "2026-02-10"))
        // Java `$` matches before a trailing line terminator; JS `$` does not.
        assertNull(billReminderOverdueKey("b1", "2026-02-10\n"))
        assertNull(billReminderOverdueKey("b1", "2026-02-10\r"))
    }

    @Test
    fun overdueFiredKeys_validVerbatimDedupedNewestKeptAtCap() {
        assertEquals(emptyList<String>(), sanitizeBillReminderOverdueFiredKeys(null))
        assertEquals(emptyList<String>(), sanitizeBillReminderOverdueFiredKeys("b1|2026-02-10"))
        assertEquals(emptyList<String>(), sanitizeBillReminderOverdueFiredKeys(emptyMap<String, Any?>()))
        val out = sanitizeBillReminderOverdueFiredKeys(
            listOf<Any?>(
                "b1|2026-02-10",
                "b1|2026-02-10",
                "cardacct:x|2026-03-01",
                "a|b|2026-02-10",
                "|2026-02-10",
                "b2|not-a-date",
                "b2|2026-13-40",
                "",
                42,
                null,
                "b3|2026-02-10\n",
            ),
        )
        assertEquals(listOf("b1|2026-02-10", "cardacct:x|2026-03-01", "a|b|2026-02-10"), out)
        val many = (0 until BILL_REMINDER_OVERDUE_FIRED_KEYS_MAX + 100)
            .map { billReminderOverdueKey("bill-$it", "2026-02-10") }
        val capped = sanitizeBillReminderOverdueFiredKeys(many)
        assertEquals(BILL_REMINDER_OVERDUE_FIRED_KEYS_MAX, capped.size)
        assertEquals("bill-100|2026-02-10", capped[0])
        assertEquals("bill-599|2026-02-10", capped[capped.size - 1])
    }

    @Test
    fun withOverdueFiredKeys_mergesWithoutMutatingExisting() {
        val existing = listOf("b1|2026-02-10")
        assertEquals(
            listOf("b1|2026-02-10", "b2|2026-02-11"),
            withBillReminderOverdueFiredKeys(existing, listOf("b2|2026-02-11", "b1|2026-02-10", "junk")),
        )
        assertEquals(listOf("b1|2026-02-10"), withBillReminderOverdueFiredKeys(existing, emptyList<Any?>()))
        assertEquals(listOf("b9|2026-01-01"), withBillReminderOverdueFiredKeys(null, listOf("b9|2026-01-01")))
        assertEquals(listOf("b1|2026-02-10"), existing)
    }
}

// JS test buildBackupPayload/... use `accountKeyFor` from accountKey.ts.
private object AccountKeyHelper {
    fun accountKeyFor(bank: String, mask: String): String =
        io.kharcha.logic.AccountKey.accountKeyFor(io.kharcha.logic.AccountIdentityInput(bank, mask))!!
}
