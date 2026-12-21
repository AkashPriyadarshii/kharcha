package io.kharcha.nativeapp.ui

import io.kharcha.data.BudgetKind
import io.kharcha.data.BudgetRow
import io.kharcha.data.ChallengeRow
import io.kharcha.data.GoalRow
import io.kharcha.logic.BillCadence
import io.kharcha.logic.Money
import io.kharcha.logic.TrackedBill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class PlanScreenStateTest {

    private val zone: ZoneId = ZoneId.systemDefault()

    private fun localMs(y: Int, m: Int, d: Int, hour: Int = 12, minute: Int = 0): Long =
        LocalDate.of(y, m, d).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun bill(
        id: String = "b1",
        merchant: String = "Electricity",
        amountPaise: Long = 50_000L,
        cadence: BillCadence = BillCadence.MONTHLY,
        nextDueMs: Long = localMs(2026, 3, 20, 9),
        anchorMs: Long? = null,
        paymentsMade: Long = 0,
        totalPayments: Long? = null,
        active: Boolean = true,
    ) = TrackedBill(
        id = id,
        merchant = merchant,
        amountPaise = amountPaise,
        cadence = cadence,
        nextDueMs = nextDueMs,
        anchorMs = anchorMs,
        paymentsMade = paymentsMade,
        totalPayments = totalPayments,
        active = active,
    )

    private fun goal(
        id: String = "g1",
        name: String = "Trip",
        targetPaise: Long = 100_000L,
        targetDateMs: Long? = null,
        createdAtMs: Long = 0L,
        linkedTxIds: List<String> = listOf("t1"),
        active: Boolean = true,
    ) = GoalRow(id, name, targetPaise, targetDateMs, createdAtMs, linkedTxIds, active)

    private fun challenge(
        id: String = "c1",
        name: String = "No coffee",
        dailyLimitPaise: Long = 10_000L,
        graceDaysAllowed: Long = 0L,
        startMs: Long,
        endMs: Long,
        createdAtMs: Long = 0L,
        active: Boolean = true,
    ) = ChallengeRow(id, name, dailyLimitPaise, graceDaysAllowed, startMs, endMs, createdAtMs, active)

    private fun budget(
        id: String = "bud1",
        category: String = "Food",
        kind: BudgetKind = BudgetKind.LIMIT,
        basePaise: Long = 100_000L,
        rolloverEnabled: Boolean = false,
        cycleStartDay: Long = 1L,
        createdAtMs: Long = 0L,
        active: Boolean = true,
    ) = BudgetRow(id, category, kind, basePaise, rolloverEnabled, cycleStartDay, createdAtMs, active)

    private fun tx(
        id: String = "t1",
        amountPaise: Long,
        isIncome: Boolean = false,
        category: String = "Food",
        paymentMethod: String? = null,
        timestampMs: Long,
        isDeleted: Boolean = false,
    ) = PlanTx(id, amountPaise, isIncome, category, paymentMethod, timestampMs, isDeleted)

    // ---- Dates ----

    @Test
    fun startOfDay_isIdempotentAndCoversTheWholeDay() {
        val start = localMs(2026, 3, 15, 0)
        assertEquals(start, startOfDayMs(start))
        assertEquals(start, startOfDayMs(localMs(2026, 3, 15, 12)))
        assertEquals(start, startOfDayMs(localMs(2026, 3, 15, 23) + 59 * 60_000 + 59_000 + 999))
    }

    @Test
    fun dayDiff_roundsCalendarDays() {
        val today = startOfDayMs(localMs(2026, 3, 15, 12))
        assertEquals(0L, dayDiffFromToday(localMs(2026, 3, 15, 23), today))
        assertEquals(1L, dayDiffFromToday(localMs(2026, 3, 16, 1), today))
        assertEquals(-1L, dayDiffFromToday(localMs(2026, 3, 14, 23), today))
    }

    @Test
    fun dueLabel_bucketsLikeTheOracle() {
        val today = startOfDayMs(localMs(2026, 3, 15, 12))
        assertEquals("Overdue 3d", dueLabel(bill(nextDueMs = localMs(2026, 3, 12, 9)), today))
        assertEquals("Due today", dueLabel(bill(nextDueMs = localMs(2026, 3, 15, 9)), today))
        assertEquals("Due in 7d", dueLabel(bill(nextDueMs = localMs(2026, 3, 22, 9)), today))
        assertEquals("25 Mar", dueLabel(bill(nextDueMs = localMs(2026, 3, 25, 9)), today))
        assertEquals("5 Jan 2027", dueLabel(bill(nextDueMs = localMs(2027, 1, 5, 9)), today))
    }

    @Test
    fun dateKeyOfLocal_padsLocalFields() {
        assertEquals("2026-03-05", dateKeyOfLocal(localMs(2026, 3, 5)))
        assertEquals("2025-11-30", dateKeyOfLocal(localMs(2025, 11, 30)))
    }

    @Test
    fun formatDateKey_normalizesAndGuardsLikeJs() {
        val now = localMs(2026, 3, 15)
        assertEquals("5 Mar", formatDateKey("2026-03-05", now))
        assertEquals("5 Mar 2025", formatDateKey("2025-03-05", now))
        // JS Date month/day overflow normalizes: new Date(2025, 12, 40).
        assertEquals("9 Feb", formatDateKey("2025-13-40", now))
        assertEquals("nope", formatDateKey("nope", now))
        assertEquals("2026-ab-05", formatDateKey("2026-ab-05", now))
        assertEquals("", formatDateKey("", now))
    }

    @Test
    fun nextMidnight_isTheNextLocalDayStart() {
        assertEquals(localMs(2026, 3, 16, 0), nextMidnightMs(localMs(2026, 3, 15, 23, 59)))
        assertEquals(localMs(2026, 4, 1, 0), nextMidnightMs(localMs(2026, 3, 31, 8)))
    }

    @Test
    fun parseDateKey_roundTripsAndRejectsInvalid() {
        assertEquals(localMs(2026, 3, 5, 0), parseDateKeyToMs("2026-03-05"))
        assertNull(parseDateKeyToMs("2026-02-30"))
        assertNull(parseDateKeyToMs("not-a-date"))
        assertNull(parseDateKeyToMs("2026-03"))
    }

    @Test
    fun initialOf_trimsAndFallsBack() {
        assertEquals("E", initialOf("  electricity"))
        assertEquals("?", initialOf("   "))
        assertEquals("?", initialOf(""))
    }

    // ---- Money ----

    @Test
    fun moneyMasking_hidesOnlyWhenStealth() {
        assertEquals("₹1,000", planMoney(100_000L, stealth = false))
        assertEquals("•••••", planMoney(100_000L, stealth = true))
    }

    @Test
    fun rupeesText_roundTripsPaise() {
        assertEquals("", planRupeesText(null))
        assertEquals("", planRupeesText(0L))
        assertEquals("1000", planRupeesText(100_000L))
        assertEquals("1250.50", planRupeesText(125_050L))
        assertEquals("0.05", planRupeesText(5L))
    }

    @Test
    fun parseRupees_rejectsInvalidAndRoundsHalfUp() {
        assertEquals(100_000L, parseRupeesToPaise("1000"))
        assertEquals(100_050L, parseRupeesToPaise("1000.5"))
        assertEquals(1_235L, parseRupeesToPaise("12.345"))
        assertNull(parseRupeesToPaise(""))
        assertNull(parseRupeesToPaise("0"))
        assertNull(parseRupeesToPaise("abc"))
        // The input sanitizer keeps digits and the first dot only: "1.2.3" -> "1.23".
        assertEquals(123L, parseRupeesToPaise("1.2.3"))
    }

    // ---- Daily spend ----

    @Test
    fun buildDailySpend_emptyInputs() {
        assertTrue(buildDailySpendPaise(emptyList(), 0L, Long.MAX_VALUE).isEmpty())
    }

    @Test
    fun buildDailySpend_filtersAndSumsCountedSpend() {
        val day = localMs(2026, 3, 10, 10)
        val start = startOfDayMs(day)
        val end = start + PLAN_DAY_MS - 1
        val txs = listOf(
            tx(id = "a", amountPaise = 100L, timestampMs = day),
            tx(id = "b", amountPaise = 50L, timestampMs = day + 1_000),
            tx(id = "income", amountPaise = 1_000L, isIncome = true, timestampMs = day),
            tx(id = "deleted", amountPaise = 1_000L, isDeleted = true, timestampMs = day),
            tx(id = "transfer-cat", amountPaise = 1_000L, category = "Transfer", timestampMs = day),
            tx(id = "transfer-pm", amountPaise = 1_000L, paymentMethod = "TRANSFER", timestampMs = day),
            tx(id = "zero", amountPaise = 0L, timestampMs = day),
            tx(id = "outside", amountPaise = 1_000L, timestampMs = end + 1),
        )
        assertEquals(mapOf(dateKeyOfLocal(day) to 150L), buildDailySpendPaise(txs, start, end))
    }

    // ---- Groups and sorting ----

    @Test
    fun billGroups_emptyIsEmpty() {
        val groups = billGroups(emptyList(), localMs(2026, 3, 15))
        assertEquals(0, groups.activeCount)
        assertTrue(groups.overdue.isEmpty())
        assertEquals(startOfDayMs(localMs(2026, 3, 15)), groups.todayStartMs)
    }

    @Test
    fun billGroups_bucketsSortedAndSkipsInactive() {
        val now = localMs(2026, 3, 15)
        val bills = listOf(
            bill(id = "later", nextDueMs = localMs(2026, 3, 30)),
            bill(id = "over-2", nextDueMs = localMs(2026, 3, 5)),
            bill(id = "over-1", nextDueMs = localMs(2026, 3, 10)),
            bill(id = "today", nextDueMs = localMs(2026, 3, 15)),
            bill(id = "soon", nextDueMs = localMs(2026, 3, 18)),
            bill(id = "inactive", nextDueMs = localMs(2026, 3, 1), active = false),
        )
        val groups = billGroups(bills, now)
        assertEquals(listOf("over-2", "over-1"), groups.overdue.map { it.id })
        assertEquals(listOf("today", "soon"), groups.dueSoon.map { it.id })
        assertEquals(listOf("later"), groups.later.map { it.id })
        assertEquals(5, groups.activeCount)
    }

    @Test
    fun sortedGoals_newestFirstAndStableOnTies() {
        val goals = listOf(goal(id = "old", createdAtMs = 1), goal(id = "new", createdAtMs = 3), goal(id = "mid", createdAtMs = 2))
        assertEquals(listOf("new", "mid", "old"), sortedGoals(goals).map { it.id })
        val tie = listOf(goal(id = "first", createdAtMs = 5), goal(id = "second", createdAtMs = 5))
        assertEquals(listOf("first", "second"), sortedGoals(tie).map { it.id })
    }

    @Test
    fun sortedChallenges_startDescThenCreatedDesc() {
        val rows = listOf(
            challenge(id = "a", startMs = 10, endMs = 20, createdAtMs = 1),
            challenge(id = "b", startMs = 30, endMs = 40, createdAtMs = 1),
            challenge(id = "c", startMs = 30, endMs = 40, createdAtMs = 2),
        )
        assertEquals(listOf("c", "b", "a"), sortedChallenges(rows).map { it.id })
    }

    @Test
    fun budgetGroups_emptyAndLegacyLimits() {
        assertEquals(0, budgetGroups(emptyList(), emptyMap()).total)
        val legacy = budgetGroups(emptyList(), mapOf("Food" to 100_000L))
        assertEquals(1, legacy.total)
        assertEquals(listOf("legacy-Food"), legacy.limits.map { it.id })
    }

    @Test
    fun budgetGroups_splitsKindsAndSkipsInactive() {
        val rows = listOf(
            budget(id = "l", kind = BudgetKind.LIMIT),
            budget(id = "e", kind = BudgetKind.EXPECTED, category = "Travel"),
            budget(id = "t", kind = BudgetKind.TARGET, category = "Gadget"),
            budget(id = "off", kind = BudgetKind.LIMIT, category = "Off", active = false),
        )
        val groups = budgetGroups(rows, emptyMap())
        assertEquals(listOf("l"), groups.limits.map { it.id })
        assertEquals(listOf("e"), groups.expected.map { it.id })
        assertEquals(listOf("t"), groups.target.map { it.id })
        assertEquals(3, groups.total)
    }

    // ---- Bill schedule port ----

    @Test
    fun advanceOneCadence_weeklyIsFixedSevenDays() {
        val anchor = localMs(2026, 3, 20, 9)
        assertEquals(anchor + 7 * PLAN_DAY_MS, advanceOneCadenceStep(anchor, BillCadence.WEEKLY))
    }

    @Test
    fun advanceOneCadence_monthlyAndYearlyClampDay() {
        assertEquals(
            localMs(2026, 2, 28, 9),
            advanceOneCadenceStep(localMs(2026, 1, 31, 9), BillCadence.MONTHLY),
        )
        assertEquals(
            localMs(2027, 1, 31, 9),
            advanceOneCadenceStep(localMs(2026, 12, 31, 9), BillCadence.MONTHLY),
        )
        assertEquals(
            localMs(2025, 2, 28, 9),
            advanceOneCadenceStep(localMs(2024, 2, 29, 9), BillCadence.YEARLY),
        )
    }

    @Test
    fun markBillPaid_advancesOneCycle() {
        val due = localMs(2026, 3, 20, 9)
        val paid = localMs(2026, 3, 20, 12)
        val updated = markBillPaidUpdate(bill(nextDueMs = due), paid)
        assertNotNull(updated)
        assertEquals(1L, updated!!.paymentsMade)
        assertEquals(paid, updated.lastPaidMs)
        assertEquals("2026-04-20", dateKeyOfLocal(updated.nextDueMs))
        assertTrue(updated.active)
    }

    @Test
    fun markBillPaid_earlyPaymentStillAdvancesFromDue() {
        val updated = markBillPaidUpdate(
            bill(nextDueMs = localMs(2026, 3, 20, 9)),
            localMs(2026, 3, 1, 9),
        )!!
        assertEquals("2026-04-20", dateKeyOfLocal(updated.nextDueMs))
    }

    @Test
    fun markBillPaid_latePaymentRollsToFirstFutureOccurrence() {
        val updated = markBillPaidUpdate(
            bill(nextDueMs = localMs(2026, 3, 20, 9)),
            localMs(2026, 5, 1, 9),
        )!!
        assertEquals("2026-05-20", dateKeyOfLocal(updated.nextDueMs))
    }

    @Test
    fun markBillPaid_finalInstallmentDeactivates() {
        val updated = markBillPaidUpdate(
            bill(nextDueMs = localMs(2026, 3, 20, 9), paymentsMade = 1L, totalPayments = 2L),
            localMs(2026, 3, 20, 12),
        )!!
        assertEquals(2L, updated.paymentsMade)
        assertFalse(updated.active)
    }

    @Test
    fun markBillPaid_rejectsInvalidInputs() {
        assertNull(markBillPaidUpdate(bill(), 0L))
        assertNull(markBillPaidUpdate(bill(), -5L))
        assertNull(markBillPaidUpdate(bill(active = false), localMs(2026, 3, 20)))
        assertNull(
            markBillPaidUpdate(bill(paymentsMade = 2L, totalPayments = 2L), localMs(2026, 3, 20)),
        )
    }

    @Test
    fun skipOccurrence_advancesWithoutPaymentBookkeeping() {
        val updated = skipBillOccurrenceUpdate(bill(nextDueMs = localMs(2026, 3, 20, 9)))!!
        assertEquals("2026-04-20", dateKeyOfLocal(updated.nextDueMs))
        assertEquals(0L, updated.paymentsMade)
        assertNull(updated.lastPaidMs)
        assertNull(skipBillOccurrenceUpdate(bill(active = false)))
        assertNull(skipBillOccurrenceUpdate(bill(paymentsMade = 1L, totalPayments = 1L)))
    }

    @Test
    fun paidDateOptions_offersPastDatesNewestFirstWithTodayWinning() {
        val now = localMs(2026, 3, 15, 12)
        val dueYesterday = paidDateOptions(bill(nextDueMs = localMs(2026, 3, 14, 9)), now)
        assertEquals(listOf(PaidDateKind.TODAY, PaidDateKind.YESTERDAY), dueYesterday.map { it.kind })
        assertEquals(startOfDayMs(now), dueYesterday[0].ms)

        val dueOld = paidDateOptions(bill(nextDueMs = localMs(2026, 3, 10, 9)), now)
        assertEquals(listOf(PaidDateKind.TODAY, PaidDateKind.YESTERDAY, PaidDateKind.DUE), dueOld.map { it.kind })

        val dueFuture = paidDateOptions(bill(nextDueMs = localMs(2026, 3, 20, 9)), now)
        assertEquals(listOf(PaidDateKind.TODAY, PaidDateKind.YESTERDAY), dueFuture.map { it.kind })
    }

    // ---- Row views ----

    @Test
    fun goalView_progressPctAndRemaining() {
        val now = localMs(2026, 3, 15)
        val view = goalView(
            goal(targetPaise = 100_000L, linkedTxIds = listOf("t1")),
            txById = mapOf("t1" to tx(id = "t1", amountPaise = 40_000L, timestampMs = now - 1_000)),
            nowMs = now,
            stealth = false,
        )
        assertEquals(40_000L, view.savedPaise)
        assertEquals(60_000L, view.remainingPaise)
        assertEquals(40L, view.pctFloored)
        assertFalse(view.funded)
        assertEquals("40% · ₹600 left", view.subText)
        assertEquals("₹600 remaining", view.remainingLabel)
        assertNull(view.paceText)
    }

    @Test
    fun goalView_fundedAndStealth() {
        val now = localMs(2026, 3, 15)
        val funded = goalView(
            goal(targetPaise = 100_000L, linkedTxIds = listOf("t1")),
            txById = mapOf("t1" to tx(id = "t1", amountPaise = 100_000L, timestampMs = now - 1_000)),
            nowMs = now,
            stealth = false,
        )
        assertTrue(funded.funded)
        assertEquals("Funded", funded.subText)
        assertEquals("Funded", funded.remainingLabel)

        val hidden = goalView(goal(), emptyMap(), now, stealth = true)
        assertEquals("0% · ••••• left", hidden.subText)
        assertEquals("remaining amount hidden", hidden.remainingLabel)
    }

    @Test
    fun goalView_countsOnlyLiveLinkedNonTransferExpenses() {
        val now = localMs(2026, 3, 15)
        val txs = mapOf(
            "income" to tx(id = "income", amountPaise = 10_000L, isIncome = true, timestampMs = now - 1),
            "deleted" to tx(id = "deleted", amountPaise = 10_000L, isDeleted = true, timestampMs = now - 1),
            "transfer" to tx(id = "transfer", amountPaise = 10_000L, category = "Transfer", timestampMs = now - 1),
            "future" to tx(id = "future", amountPaise = 10_000L, timestampMs = now + 1),
            "ok" to tx(id = "ok", amountPaise = 5_000L, timestampMs = now - 1),
        )
        val view = goalView(
            goal(linkedTxIds = listOf("income", "deleted", "transfer", "future", "ok", "missing")),
            txs,
            now,
            stealth = false,
        )
        assertEquals(5_000L, view.savedPaise)
    }

    @Test
    fun goalView_monthlyPaceWhenTargetDateInFuture() {
        val now = localMs(2026, 3, 15)
        val targetDate = now + 60 * PLAN_DAY_MS
        val view = goalView(
            goal(targetPaise = 100_000L, targetDateMs = targetDate, linkedTxIds = emptyList()),
            emptyMap(),
            now,
            stealth = false,
        )
        assertEquals("₹500/mo by ${shortDateLabel(targetDate)}", view.paceText)
    }

    @Test
    fun challengeView_cleanStatusAndPct() {
        val now = localMs(2026, 3, 15)
        val view = challengeView(
            challenge(startMs = now - 5 * PLAN_DAY_MS, endMs = now + 5 * PLAN_DAY_MS),
            emptyList(),
            now,
            stealth = false,
        )
        assertEquals("5 clean days · 0 grace used", view.statusText)
        assertEquals(45L, view.pct) // 5 of 11 days
        assertEquals("Longest streak 5 days", view.streakText)
        assertFalse(view.failed)
        assertEquals("daily limit ₹100 per day", view.limitLabel)
    }

    @Test
    fun challengeView_failureNamesFirstSpentDay() {
        val now = localMs(2026, 3, 15)
        val spentMs = now - PLAN_DAY_MS
        val view = challengeView(
            challenge(startMs = now - 5 * PLAN_DAY_MS, endMs = now + 5 * PLAN_DAY_MS),
            listOf(tx(amountPaise = 20_000L, timestampMs = spentMs)),
            now,
            stealth = false,
        )
        assertTrue(view.failed)
        assertEquals("Failed on ${formatDateKey(dateKeyOfLocal(spentMs), now)}", view.statusText)
        assertEquals(36L, view.pct) // 4 clean of 11
    }

    @Test
    fun challengeView_unavailableAndStealth() {
        val now = localMs(2026, 3, 15)
        val unavailable = challengeView(
            challenge(startMs = now, endMs = now - 1),
            emptyList(),
            now,
            stealth = true,
        )
        assertEquals("Status unavailable", unavailable.statusText)
        assertEquals(0L, unavailable.pct)
        assertEquals("daily limit hidden", unavailable.limitLabel)
        assertNull(unavailable.streakText)
    }

    @Test
    fun budgetView_spendPctAndStatuses() {
        val now = localMs(2026, 3, 15)
        val under = budgetView(
            budget(),
            listOf(tx(amountPaise = 30_000L, timestampMs = localMs(2026, 3, 5))),
            now,
            stealth = false,
        )
        assertEquals("Limit", under.kindLabel)
        assertEquals("₹300 of ₹1,000", under.subText)
        assertEquals(30L, under.pctFloored)
        assertNull(under.statusText)

        val near = budgetView(
            budget(),
            listOf(tx(amountPaise = 85_000L, timestampMs = localMs(2026, 3, 5))),
            now,
            stealth = false,
        )
        assertEquals("Near limit", near.statusText)

        val over = budgetView(
            budget(),
            listOf(tx(amountPaise = 120_000L, timestampMs = localMs(2026, 3, 5))),
            now,
            stealth = false,
        )
        assertEquals("Over limit", over.statusText)
        assertEquals(100L, over.barPct)
    }

    @Test
    fun budgetView_expectedNeverWarns() {
        val now = localMs(2026, 3, 15)
        val view = budgetView(
            budget(kind = BudgetKind.EXPECTED),
            listOf(tx(amountPaise = 120_000L, timestampMs = localMs(2026, 3, 5))),
            now,
            stealth = false,
        )
        assertNull(view.statusText)
        assertEquals("120% of ₹1,000", view.subText)
    }

    @Test
    fun budgetView_rolloverCarryFromPreviousWindow() {
        val now = localMs(2026, 3, 15)
        val view = budgetView(
            budget(rolloverEnabled = true, createdAtMs = localMs(2026, 2, 1)),
            listOf(
                tx(amountPaise = 20_000L, timestampMs = localMs(2026, 2, 10)),
                tx(amountPaise = 30_000L, timestampMs = localMs(2026, 3, 5)),
            ),
            now,
            stealth = false,
        )
        assertEquals("₹300 of ₹1,800 · +₹800 carried", view.subText)
    }

    @Test
    fun budgetView_stealthHidesAmounts() {
        val now = localMs(2026, 3, 15)
        val view = budgetView(
            budget(),
            listOf(tx(amountPaise = 30_000L, timestampMs = localMs(2026, 3, 5))),
            now,
            stealth = true,
        )
        assertEquals("••••• of •••••", view.subText)
        assertEquals("•••••", view.amountText)
    }

    @Test
    fun budgetView_invalidRowFallsBackToBase() {
        val now = localMs(2026, 3, 15)
        val view = budgetView(
            budget(basePaise = 50_000L, cycleStartDay = 0L),
            emptyList(),
            now,
            stealth = false,
        )
        assertEquals(Money.formatPaise(50_000L), view.amountText)
        assertEquals(0L, view.pctFloored)
    }

    @Test
    fun planRowId_isPrefixedAndUnique() {
        val a = planRowId("bill", 1_000L)
        val b = planRowId("bill", 1_000L)
        assertTrue(a.startsWith("bill-1000-"))
        assertFalse(a == b)
    }
}
