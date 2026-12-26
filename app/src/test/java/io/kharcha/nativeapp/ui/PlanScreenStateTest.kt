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
        lastPaidMs: Long? = null,
        paymentsMade: Long = 0,
        totalPayments: Long? = null,
        fundingAccountKey: String? = null,
        active: Boolean = true,
        note: String? = null,
    ) = TrackedBill(
        id = id,
        merchant = merchant,
        amountPaise = amountPaise,
        cadence = cadence,
        nextDueMs = nextDueMs,
        anchorMs = anchorMs,
        lastPaidMs = lastPaidMs,
        paymentsMade = paymentsMade,
        totalPayments = totalPayments,
        fundingAccountKey = fundingAccountKey,
        active = active,
        note = note,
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
        merchant: String = "",
        paymentMethod: String? = null,
        timestampMs: Long,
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

    // ---- Goal linking ----

    @Test
    fun goalLinkCandidates_filterCountedExpensesAndSortNewestFirst() {
        val now = localMs(2026, 3, 15, 12)
        val txs = listOf(
            tx(id = "old", amountPaise = 100L, timestampMs = now - 2 * PLAN_DAY_MS),
            tx(id = "new", amountPaise = 100L, timestampMs = now - 1_000),
            tx(id = "now", amountPaise = 100L, timestampMs = now),
            tx(id = "future", amountPaise = 100L, timestampMs = now + 1),
            tx(id = "income", amountPaise = 100L, isIncome = true, timestampMs = now),
            tx(id = "deleted", amountPaise = 100L, isDeleted = true, timestampMs = now),
            tx(id = "transfer-cat", amountPaise = 100L, category = "Transfer", timestampMs = now),
            tx(id = "transfer-pm", amountPaise = 100L, paymentMethod = "TRANSFER", timestampMs = now),
            tx(id = "zero", amountPaise = 0L, timestampMs = now),
            tx(id = "negative", amountPaise = -5L, timestampMs = now),
        )
        assertEquals(listOf("now", "new", "old"), goalLinkCandidates(txs, now).map { it.id })
    }

    @Test
    fun claimedGoalByTxId_skipsCurrentGoalAndKeepsFirstClaimant() {
        val goals = listOf(
            goal(id = "current", name = "Trip", linkedTxIds = listOf("t1", "t2")),
            goal(id = "other1", name = "Bike", linkedTxIds = listOf("t2", "t3")),
            goal(id = "other2", name = "Laptop", linkedTxIds = listOf("t3", "t4")),
        )
        val claimed = claimedGoalByTxId(goals, "current")
        assertEquals(mapOf("t2" to "Bike", "t3" to "Bike", "t4" to "Laptop"), claimed)
        assertFalse(claimed.containsKey("t1"))
    }

    @Test
    fun seedGoalLinkDraft_keepsOnlyCandidateLinkedIds() {
        val goal = goal(linkedTxIds = listOf("t1", "gone", "t2"))
        val candidates = listOf(
            tx(id = "t1", amountPaise = 1L, timestampMs = 1L),
            tx(id = "t2", amountPaise = 1L, timestampMs = 1L),
        )
        assertEquals(setOf("t1", "t2"), seedGoalLinkDraft(goal, candidates))
    }

    @Test
    fun toggleGoalLink_flipsAndRefusesClaimedTransactions() {
        val claimed = mapOf("claimed" to "Bike")
        val one = toggleGoalLink(emptySet(), "t1", claimed)
        assertEquals(setOf("t1"), one)
        assertEquals(emptySet<String>(), toggleGoalLink(one, "t1", claimed))
        assertEquals(one, toggleGoalLink(one, "claimed", claimed))
    }

    @Test
    fun goalLinkRows_marksCheckedClaimedAndFiltersByMerchant() {
        val candidates = listOf(
            tx(id = "t1", amountPaise = 1L, merchant = "Cafe Coffee", timestampMs = 1L),
            tx(id = "t2", amountPaise = 1L, merchant = "Swiggy", timestampMs = 1L),
        )
        val draft = setOf("t1")
        val claimed = mapOf("t2" to "Bike")
        val rows = goalLinkRows(candidates, draft, claimed)
        assertTrue(rows[0].checked)
        assertTrue(rows[0].enabled)
        assertFalse(rows[1].checked)
        assertEquals("Bike", rows[1].claimedByGoalName)
        assertFalse(rows[1].enabled)
        assertEquals(listOf("t2"), goalLinkRows(candidates, draft, claimed, "  swig ").map { it.tx.id })
        assertEquals(listOf("t1"), goalLinkRows(candidates, draft, claimed, "COFFEE").map { it.tx.id })
    }

    @Test
    fun planGoalLinkSave_addsRemovesAndKeepsInvisibleLinks() {
        val goal = goal(linkedTxIds = listOf("keep", "gone", "remove"))
        val candidates = listOf(
            tx(id = "remove", amountPaise = 1L, timestampMs = 1L),
            tx(id = "add", amountPaise = 1L, timestampMs = 1L),
        )
        val result = planGoalLinkSave(goal, draft = setOf("add"), candidates = candidates)
        val save = (result as GoalLinkSaveResult.Success).save
        assertEquals(listOf("keep", "gone", "add"), save.updated.linkedTxIds)
        assertEquals(listOf("remove"), save.removals)
        assertEquals(listOf("add"), save.additions)
    }

    @Test
    fun planGoalLinkSave_dedupesLinkedIds() {
        val goal = goal(linkedTxIds = listOf("t1", "t1"))
        val result = planGoalLinkSave(goal, setOf("t1"), emptyList())
        val save = (result as GoalLinkSaveResult.Success).save
        assertEquals(listOf("t1"), save.updated.linkedTxIds)
        assertTrue(save.removals.isEmpty())
        assertTrue(save.additions.isEmpty())
    }

    @Test
    fun planGoalLinkSave_rejectsMissingGoal() {
        val result = planGoalLinkSave(null, emptySet(), emptyList())
        assertTrue(result is GoalLinkSaveResult.Error)
        assertTrue((result as GoalLinkSaveResult.Error).message.contains("no longer exists"))
    }

    @Test
    fun planGoalLinkSave_capsAtFiveHundredLinks() {
        val linked = (1..500).map { "t$it" }
        val goal = goal(linkedTxIds = linked)
        val candidates = (1..501).map { tx(id = "t$it", amountPaise = 1L, timestampMs = 1L) }
        val full = planGoalLinkSave(goal, (1..501).map { "t$it" }.toSet(), candidates)
        assertTrue(full is GoalLinkSaveResult.Error)
        assertTrue((full as GoalLinkSaveResult.Error).message.contains("limit"))
        // Replacing a contribution at the cap is allowed: one removal funds one addition.
        val replace = planGoalLinkSave(goal, (2..501).map { "t$it" }.toSet(), candidates)
        assertTrue(replace is GoalLinkSaveResult.Success)
    }

    @Test
    fun planGoalLinkSave_blocksNewLinksForInactiveGoalButAllowsRemoval() {
        val goal = goal(linkedTxIds = emptyList(), active = false)
        val candidates = listOf(tx(id = "t1", amountPaise = 1L, timestampMs = 1L))
        val add = planGoalLinkSave(goal, setOf("t1"), candidates)
        assertTrue(add is GoalLinkSaveResult.Error)
        assertTrue((add as GoalLinkSaveResult.Error).message.contains("inactive"))

        val unlink = planGoalLinkSave(
            goal.copy(linkedTxIds = listOf("t1")),
            emptySet(),
            candidates,
        )
        assertTrue(unlink is GoalLinkSaveResult.Success)
    }

    @Test
    fun planGoalLinkSave_rejectsTickedTransactionClaimedByAnotherGoal() {
        val goal = goal(linkedTxIds = emptyList())
        val candidates = listOf(tx(id = "t1", amountPaise = 1L, timestampMs = 1L))
        val result = planGoalLinkSave(goal, setOf("t1"), candidates, mapOf("t1" to "Bike"))
        assertTrue(result is GoalLinkSaveResult.Error)
        val message = (result as GoalLinkSaveResult.Error).message
        assertTrue(message.contains("another goal"))
    }

    @Test
    fun goalLinkPreview_usesDraftAsLinkedIds() {
        val now = localMs(2026, 3, 15)
        val goal = goal(targetPaise = 100_000L, linkedTxIds = listOf("t1"))
        val txById = mapOf(
            "t1" to tx(id = "t1", amountPaise = 40_000L, timestampMs = now - 1),
            "t2" to tx(id = "t2", amountPaise = 60_000L, timestampMs = now - 1),
        )
        val preview = goalLinkPreview(goal, setOf("t1", "t2"), txById, now, stealth = false)
        assertEquals(100_000L, preview.savedPaise)
        assertTrue(preview.funded)
    }

    @Test
    fun planRowId_isPrefixedAndUnique() {
        val a = planRowId("bill", 1_000L)
        val b = planRowId("bill", 1_000L)
        assertTrue(a.startsWith("bill-1000-"))
        assertFalse(a == b)
    }

    // ---- Bill editor form ----

    @Test
    fun seedBillForm_existingBillFillsEveryField() {
        val due = localMs(2026, 3, 20, 9)
        val form = seedBillForm(
            bill(
                nextDueMs = due,
                totalPayments = 12L,
                fundingAccountKey = "acct-1",
                note = "split with roommate",
            ),
            nowMs = localMs(2026, 3, 1),
        )
        assertEquals("Electricity", form.merchant)
        assertEquals("500", form.amountText)
        assertEquals(BillCadence.MONTHLY, form.cadence)
        assertEquals(formatBillDueText(due), form.dueText)
        assertEquals("12", form.totalPaymentsText)
        assertEquals("split with roommate", form.note)
        assertEquals("acct-1", form.fundingAccountKeyText)
    }

    @Test
    fun seedBillForm_newBillIsBlankWithTodayAndMonthly() {
        val now = localMs(2026, 3, 15, 9)
        val form = seedBillForm(null, now)
        assertEquals("", form.merchant)
        assertEquals("", form.amountText)
        assertEquals(BillCadence.MONTHLY, form.cadence)
        assertEquals(formatBillDueText(firstBillDueMs(BillCadence.MONTHLY, now)), form.dueText)
        assertEquals("", form.totalPaymentsText)
        assertEquals("", form.note)
        assertEquals("", form.fundingAccountKeyText)
    }

    @Test
    fun parseBillDueText_roundTripsTheSeedInstant() {
        val due = localMs(2026, 3, 20, 9, 30)
        assertEquals(due, parseBillDueText(formatBillDueText(due), due))
        assertNull(parseBillDueText("30-02-2026", due))
        assertNull(parseBillDueText("nope", due))
    }

    @Test
    fun parseBillTotalPayments_blankIsValidAndPositiveIntsParse() {
        assertEquals(BillTotalPaymentsField(null, true), parseBillTotalPayments(""))
        assertEquals(BillTotalPaymentsField(null, true), parseBillTotalPayments("   "))
        assertEquals(BillTotalPaymentsField(3L, true), parseBillTotalPayments(" 3 "))
        assertEquals(BillTotalPaymentsField(999_999L, true), parseBillTotalPayments("999999"))
    }

    @Test
    fun parseBillTotalPayments_rejectsZeroNonNumericFractionsAndUnsafe() {
        assertFalse(parseBillTotalPayments("0").valid)
        assertFalse(parseBillTotalPayments("abc").valid)
        assertFalse(parseBillTotalPayments("1.5").valid)
        assertFalse(parseBillTotalPayments("-2").valid)
        assertFalse(parseBillTotalPayments("9007199254740992").valid) // 2^53, past safe integer
        // The 6-digit cap is only the input field's maxLength, not validation.
        assertTrue(parseBillTotalPayments("1234567").valid)
    }

    @Test
    fun sanitizeBillNote_trimsCapsAndClearsBlank() {
        assertNull(sanitizeBillNote("   "))
        assertEquals("hello", sanitizeBillNote("  hello  "))
        assertEquals(BILL_NOTE_MAX_LENGTH, sanitizeBillNote("x".repeat(250))!!.length)
    }

    @Test
    fun sanitizeBillFundingKey_trimsCapsAndClearsBlank() {
        assertNull(sanitizeBillFundingKey("   "))
        assertEquals("acct-1", sanitizeBillFundingKey(" acct-1 "))
        assertEquals(BILL_FUNDING_ACCOUNT_MAX_LENGTH, sanitizeBillFundingKey("k".repeat(150))!!.length)
        assertNull(billFundingKeyError("k".repeat(120)))
        assertNotNull(billFundingKeyError("k".repeat(121)))
    }

    @Test
    fun billFundingLabel_rendersFriendlyTextOrFallsBack() {
        // Bank + mask from the canonical key.
        assertEquals("HDFC ····1234", billFundingLabel("hdfc|1234"))
        // Bank only.
        assertEquals("HDFC", billFundingLabel("hdfc|"))
        // Mask only.
        assertEquals("····1234", billFundingLabel("|1234"))
        // Unparseable key falls back to the raw key.
        assertEquals("legacy-acct", billFundingLabel(" legacy-acct "))
        // Empty key renders nothing.
        assertEquals("", billFundingLabel("   "))
        // Explicit stored-row fields win over the key's parsed parts.
        assertEquals("SBI ····9999", billFundingLabel("hdfc|1234", bankName = "SBI", accountMask = "9999"))
    }

    @Test
    fun billFundingOptions_listsStoredKeysAndKeepsUnknownCurrent() {
        assertEquals(
            listOf("hdfc|1234", "sbi|5678"),
            billFundingOptions(listOf("hdfc|1234", "sbi|5678"), current = null),
        )
        // Deduped, blanks dropped, store order kept.
        assertEquals(
            listOf("hdfc|1234", "sbi|5678"),
            billFundingOptions(listOf(" hdfc|1234 ", "", "sbi|5678", "hdfc|1234"), current = "  "),
        )
        // A current key the store no longer knows is appended, never dropped.
        assertEquals(
            listOf("hdfc|1234", "legacy-acct"),
            billFundingOptions(listOf("hdfc|1234"), current = " legacy-acct "),
        )
        // Already present: no duplicate.
        assertEquals(
            listOf("hdfc|1234"),
            billFundingOptions(listOf("hdfc|1234"), current = "hdfc|1234"),
        )
    }

    @Test
    fun billLastPaidLabel_isReadOnlyDisplay() {
        assertEquals("Never", billLastPaidLabel(null))
        val paid = localMs(2026, 3, 5, 12)
        assertEquals(shortDateLabel(paid), billLastPaidLabel(paid))
    }

    @Test
    fun applyBillForm_seededFormRoundTripsWithoutResettingHiddenFields() {
        val base = bill(
            nextDueMs = localMs(2026, 3, 20, 9),
            anchorMs = localMs(2026, 1, 20, 9),
            lastPaidMs = localMs(2026, 3, 1, 8),
            paymentsMade = 2L,
            totalPayments = 12L,
            fundingAccountKey = "acct-1",
            note = "rent share",
        )
        assertEquals(base, applyBillForm(base, seedBillForm(base, localMs(2026, 3, 1)), localMs(2026, 3, 1)))
    }

    @Test
    fun applyBillForm_blankOptionalFieldsClearToNull() {
        val base = bill(
            lastPaidMs = localMs(2026, 3, 1, 8),
            paymentsMade = 2L,
            totalPayments = 12L,
            fundingAccountKey = "acct-1",
            note = "rent share",
        )
        val form = seedBillForm(base, localMs(2026, 3, 1)).copy(
            totalPaymentsText = "",
            note = "  ",
            fundingAccountKeyText = "",
        )
        val updated = applyBillForm(base, form, localMs(2026, 3, 1))!!
        assertNull(updated.totalPayments)
        assertNull(updated.note)
        assertNull(updated.fundingAccountKey)
        assertEquals(base.lastPaidMs, updated.lastPaidMs)
        assertEquals(2L, updated.paymentsMade)
        assertTrue(updated.active)
    }

    @Test
    fun applyBillForm_dueChangeReanchorsButUntouchedDueKeepsAnchor() {
        val base = bill(
            nextDueMs = localMs(2026, 3, 20, 9),
            anchorMs = localMs(2026, 1, 20, 9),
        )
        val seeded = seedBillForm(base, localMs(2026, 3, 1))
        assertEquals(base.anchorMs, applyBillForm(base, seeded, localMs(2026, 3, 1))!!.anchorMs)
        val moved = seeded.copy(dueText = formatBillDueText(localMs(2026, 4, 25, 9)))
        val updated = applyBillForm(base, moved, localMs(2026, 3, 1))!!
        assertEquals(localMs(2026, 4, 25, 9), updated.nextDueMs)
        assertEquals(updated.nextDueMs, updated.anchorMs)
    }

    @Test
    fun applyBillForm_newBillUsesAddTrackedBillDefaults() {
        val now = localMs(2026, 3, 15, 9)
        val form = BillFormState(
            merchant = "  Water bill ",
            amountText = "250.50",
            cadence = BillCadence.WEEKLY,
            dueText = formatBillDueText(localMs(2026, 3, 18, 9)),
            totalPaymentsText = "4",
            note = " quarterly ",
            fundingAccountKeyText = " acct-2 ",
        )
        val created = applyBillForm(null, form, now)!!
        assertTrue(created.id.startsWith("bill-$now-"))
        assertEquals("Water bill", created.merchant)
        assertEquals(25_050L, created.amountPaise)
        assertEquals(BillCadence.WEEKLY, created.cadence)
        assertEquals(created.nextDueMs, created.anchorMs)
        assertNull(created.lastPaidMs)
        assertEquals(0L, created.paymentsMade)
        assertEquals(4L, created.totalPayments)
        assertEquals("acct-2", created.fundingAccountKey)
        assertEquals("quarterly", created.note)
        assertTrue(created.active)
    }

    @Test
    fun applyBillForm_rejectsEveryInvalidField() {
        val now = localMs(2026, 3, 15, 9)
        val valid = BillFormState(
            merchant = "Electricity",
            amountText = "500",
            dueText = formatBillDueText(now),
        )
        assertNull(applyBillForm(null, valid.copy(merchant = "  "), now))
        assertNull(applyBillForm(null, valid.copy(merchant = "m".repeat(61)), now))
        assertNull(applyBillForm(null, valid.copy(amountText = "0"), now))
        assertNull(applyBillForm(null, valid.copy(amountText = "abc"), now))
        assertNull(applyBillForm(null, valid.copy(dueText = "30-02-2026"), now))
        assertNull(applyBillForm(null, valid.copy(totalPaymentsText = "0"), now))
        assertNull(applyBillForm(null, valid.copy(fundingAccountKeyText = "k".repeat(121)), now))
        assertNotNull(applyBillForm(null, valid, now))
    }
}
