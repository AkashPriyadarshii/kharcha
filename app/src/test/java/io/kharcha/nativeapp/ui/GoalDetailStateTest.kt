package io.kharcha.nativeapp.ui

import io.kharcha.data.GoalRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class GoalDetailStateTest {

    private val zone: ZoneId = ZoneId.systemDefault()

    private fun localMs(y: Int, m: Int, d: Int, hour: Int = 12): Long =
        LocalDate.of(y, m, d).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private val now: Long = localMs(2026, 3, 20)

    private fun goal(
        id: String = "g1",
        targetPaise: Long = 10_000L,
        linkedTxIds: List<String> = listOf("t1", "t2"),
        targetDateMs: Long? = null,
        active: Boolean = true,
    ) = GoalRow(
        id = id,
        name = "Trip",
        targetPaise = targetPaise,
        targetDateMs = targetDateMs,
        createdAtMs = 0L,
        linkedTxIds = linkedTxIds,
        active = active,
    )

    private fun tx(
        id: String,
        amountPaise: Long = 2_000L,
        isIncome: Boolean = false,
        category: String = "Food",
        merchant: String = "",
        paymentMethod: String? = null,
        timestampMs: Long = localMs(2026, 3, 1),
        isDeleted: Boolean = false,
    ) = PlanTx(
        id = id,
        amountPaise = amountPaise,
        isIncome = isIncome,
        category = category,
        merchant = merchant,
        paymentMethod = paymentMethod,
        timestampMs = timestampMs,
        isDeleted = isDeleted,
    )

    @Test
    fun goalContributions_countsOnlyLiveLinkedExpenses() {
        val txs = listOf(
            tx("t1", merchant = "Cafe"),
            tx("t2", isIncome = true),
            tx("t3", category = "Transfer"),
            tx("t4", paymentMethod = "TRANSFER"),
            tx("t5", isDeleted = true),
            tx("t6", amountPaise = 0L),
        ).associateBy { it.id }
        val result = goalContributions(
            goal(linkedTxIds = listOf("t1", "t2", "t3", "t4", "t5", "t6", "missing")),
            txs,
            now,
        )
        assertEquals(listOf("t1"), result.map { it.txId })
        assertEquals("Cafe", result.single().label)
    }

    @Test
    fun goalContributions_dedupesAndFallsBackToCategoryLabel() {
        val txs = mapOf("t1" to tx("t1", category = "Travel", merchant = "  "))
        val result = goalContributions(goal(linkedTxIds = listOf("t1", "t1")), txs, now)
        assertEquals(1, result.size)
        assertEquals("Travel", result.single().label)
        assertTrue(result.single().counted)
    }

    @Test
    fun goalContributions_marksFutureLinksPending() {
        val txs = mapOf("t1" to tx("t1", timestampMs = now + PLAN_DAY_MS))
        val result = goalContributions(goal(linkedTxIds = listOf("t1")), txs, now)
        assertEquals(1, result.size)
        assertFalse(result.single().counted)
    }

    @Test
    fun goalContributionHistory_sortsNewestFirst() {
        val txs = listOf(
            tx("t1", timestampMs = localMs(2026, 3, 1)),
            tx("t2", timestampMs = localMs(2026, 3, 5)),
            tx("t3", timestampMs = localMs(2026, 3, 3)),
        ).associateBy { it.id }
        val history = goalContributionHistory(goal(linkedTxIds = listOf("t1", "t2", "t3")), txs, now)
        assertEquals(listOf("t2", "t3", "t1"), history.map { it.txId })
    }

    @Test
    fun goalContributionHistory_breaksTimestampTiesOnTxId() {
        val same = localMs(2026, 3, 4)
        val txs = mapOf(
            "b" to tx("b", timestampMs = same),
            "a" to tx("a", timestampMs = same),
        )
        val history = goalContributionHistory(goal(linkedTxIds = listOf("b", "a")), txs, now)
        assertEquals(listOf("a", "b"), history.map { it.txId })
    }

    @Test
    fun goalDetailSummary_matchesSharedProgressMath() {
        val txs = listOf(
            tx("t1", amountPaise = 2_000L, timestampMs = localMs(2026, 3, 1)),
            tx("t2", amountPaise = 3_000L, timestampMs = localMs(2026, 3, 2)),
        ).associateBy { it.id }
        val summary = goalDetailSummary(goal(targetPaise = 10_000L), txs, now)
        assertEquals(5_000L, summary.savedPaise)
        assertEquals(10_000L, summary.targetPaise)
        assertEquals(5_000L, summary.remainingPaise)
        assertEquals(50L, summary.pctFloored)
        assertFalse(summary.funded)
        assertEquals(2, summary.contributionCount)
    }

    @Test
    fun goalDetailSummary_capsAtTargetWhenOverfunded() {
        val txs = listOf(
            tx("t1", amountPaise = 8_000L),
            tx("t2", amountPaise = 5_000L),
        ).associateBy { it.id }
        val summary = goalDetailSummary(goal(targetPaise = 10_000L), txs, now)
        assertEquals(10_000L, summary.savedPaise)
        assertEquals(0L, summary.remainingPaise)
        assertEquals(100L, summary.pctFloored)
        assertTrue(summary.funded)
    }

    @Test
    fun goalDetailSummary_ignoresFutureLinksUntilTheyCount() {
        val txs = mapOf("t1" to tx("t1", timestampMs = now + PLAN_DAY_MS))
        val summary = goalDetailSummary(goal(linkedTxIds = listOf("t1")), txs, now)
        assertEquals(0L, summary.savedPaise)
        assertEquals(10_000L, summary.remainingPaise)
        assertEquals(0L, summary.pctFloored)
        assertEquals(0, summary.contributionCount)
    }

    @Test
    fun goalWithoutContribution_removesOnlyThatLink() {
        val base = goal(linkedTxIds = listOf("t1", "t2"))
        val updated = goalWithoutContribution(base, "t1")
        assertEquals(listOf("t2"), updated?.linkedTxIds)
        assertEquals(base.name, updated?.name)
        assertEquals(base.targetPaise, updated?.targetPaise)
        assertEquals(base.active, updated?.active)
    }

    @Test
    fun goalWithoutContribution_returnsNullWhenNotLinked() {
        assertNull(goalWithoutContribution(goal(linkedTxIds = listOf("t1")), "t9"))
    }

    @Test
    fun goalDeadlineLabel_coversNullPastTodayAndFuture() {
        assertNull(goalDeadlineLabel(null, now))
        assertEquals(
            "Target date passed · ${shortDateLabel(now - 3 * PLAN_DAY_MS)}",
            goalDeadlineLabel(now - 3 * PLAN_DAY_MS, now),
        )
        assertEquals("Target date · today", goalDeadlineLabel(now + 2 * 60 * 60 * 1_000L, now))
        assertEquals(
            "Target date · ${shortDateLabel(now + 5 * PLAN_DAY_MS)} · 5 days left",
            goalDeadlineLabel(now + 5 * PLAN_DAY_MS, now),
        )
        assertEquals(
            "Target date · ${shortDateLabel(now + PLAN_DAY_MS)} · 1 day left",
            goalDeadlineLabel(now + PLAN_DAY_MS, now),
        )
    }
}
