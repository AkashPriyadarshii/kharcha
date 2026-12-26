package io.kharcha.nativeapp.ui

import io.kharcha.data.BudgetKind
import io.kharcha.data.BudgetRow
import io.kharcha.data.ConsciencePrefs
import io.kharcha.data.insightDismissalKey
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InsightsCardsStateTest {

    private val zone: ZoneId = ZoneId.of("Asia/Kolkata")

    private fun ms(year: Int, month: Int, day: Int, hour: Int = 10): Long =
        LocalDate.of(year, month, day).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun tx(
        id: Long,
        amountPaise: Long,
        timestampMs: Long,
        category: String = "Food",
        merchant: String = "Shop",
        isIncome: Boolean = false,
        isDeleted: Boolean = false,
        paymentMethod: String? = null,
        balancePaise: Long? = null,
        bankName: String? = null,
        accountMask: String? = null,
    ) = InsightsCardTx(
        id = id,
        merchant = merchant,
        category = category,
        amountPaise = amountPaise,
        isIncome = isIncome,
        paymentMethod = paymentMethod,
        isDeleted = isDeleted,
        timestampMs = timestampMs,
        bankName = bankName,
        accountMask = accountMask,
        balancePaise = balancePaise,
    )

    private fun budget(category: String, basePaise: Long, id: String = category) = BudgetRow(
        id = id,
        category = category,
        kind = BudgetKind.LIMIT,
        basePaise = basePaise,
        rolloverEnabled = false,
        cycleStartDay = 1L,
        createdAtMs = 0L,
        active = true,
    )

    // ---- Month outlook ----

    @Test
    fun monthOutlookIsInvisibleWithoutAnyFigure() {
        val card = buildMonthOutlook(emptyList(), ms(2026, 12, 21), "December 2026", stealth = false, zoneId = zone)
        assertFalse(card.visible)
        assertEquals("Month outlook · December 2026", card.title)
    }

    @Test
    fun monthOutlookMasksEveryProjectionFigure() {
        val now = ms(2026, 12, 15)
        val txs = (1..10).map { day -> tx(day.toLong(), 10_000, ms(2026, 12, day)) }
        val card = buildMonthOutlook(txs, now, "December 2026", stealth = true, zoneId = zone)
        assertTrue(card.visible)
        assertEquals(INSIGHTS_STEALTH_MASK, card.projection?.value)
        assertEquals("at this month's pace", card.projection?.detail)
    }

    @Test
    fun savingsBandUsesThePortedThresholds() {
        val now = ms(2026, 12, 15)
        val good = buildMonthOutlook(
            listOf(
                tx(1, 100_000, ms(2026, 12, 2), category = "Salary", isIncome = true),
                tx(2, 40_000, ms(2026, 12, 3)),
            ),
            now,
            "December 2026",
            stealth = false,
            zoneId = zone,
        )
        assertEquals("60% saved", good.savings?.value)
        assertEquals("Above 20% — nice", good.savings?.detail)

        val negative = buildMonthOutlook(
            listOf(
                tx(1, 10_000, ms(2026, 12, 2), category = "Salary", isIncome = true),
                tx(2, 30_000, ms(2026, 12, 3)),
            ),
            now,
            "December 2026",
            stealth = false,
            zoneId = zone,
        )
        assertEquals("-200% · over income", negative.savings?.value)
        assertEquals("Spent more than income this month", negative.savings?.detail)
    }

    @Test
    fun monthOutlookRunwayNeedsUsualAndLiquidBalance() {
        val now = ms(2026, 12, 15)
        val txs = listOf(
            tx(1, 50_000, ms(2026, 12, 2), balancePaise = 500_000, bankName = "HDFC", accountMask = "1234"),
        )
        val card = buildMonthOutlook(txs, now, "December 2026", stealth = false, zoneId = zone)
        // No usual-month baseline yet -> runway hidden even with a balance.
        assertNull(card.runway)
    }

    // ---- Consistency ----

    @Test
    fun consistencyEmptyWindowIsFreshSlate() {
        val card = buildConsistencyCard(emptyList(), ms(2026, 12, 21))
        assertEquals(0L, card.scorePct)
        assertEquals("Fresh slate", card.label)
        assertEquals(0L, card.activeDays)
        assertEquals(14L, card.windowDays)
        assertEquals("0 of 14 days logged", card.daySummary)
        assertEquals(0f, card.fraction, 0.0001f)
    }

    @Test
    fun consistencyCountsDistinctDaysAndRounds() {
        val now = ms(2026, 12, 21)
        val txs = listOf(
            tx(1, 100, ms(2026, 12, 21, hour = 9)),
            tx(2, 100, ms(2026, 12, 21, hour = 11)),
            tx(3, 100, ms(2026, 12, 20)),
        )
        val card = buildConsistencyCard(txs, now)
        assertEquals(2L, card.activeDays)
        assertEquals(14L, card.windowDays)
        assertEquals(14L, card.scorePct) // round(2/14*100)
        assertTrue(card.fraction in 0f..1f)
    }

    // ---- Category budgets ----

    @Test
    fun categoryBudgetsEmptyInputsListEveryBuiltinAsUnbudgeted() {
        val card = buildCategoryBudgetsCard(emptyList(), emptyMap(), emptyList(), ms(2026, 12, 21), zone)
        assertTrue(card.rows.isEmpty())
        assertEquals(io.kharcha.logic.Money.CATEGORIES, card.unbudgetedCategories)
    }

    @Test
    fun categoryBudgetsReadLegacyLimitsAndThresholds() {
        val now = ms(2026, 12, 15)
        val txs = listOf(tx(1, 800, ms(2026, 12, 3)))
        val card = buildCategoryBudgetsCard(emptyList(), mapOf("Food" to 1_000L), txs, now, zone)
        val row = card.rows.single()
        assertEquals("Food", row.category)
        assertEquals(800L, row.spendPaise)
        assertEquals(1_000L, row.limitPaise)
        assertEquals(80L, row.pct)
        assertEquals(80L, row.barPct)
        // 80% spent before 80% of the window elapsed -> warn, not over.
        assertEquals(io.kharcha.logic.BudgetTrafficStatus.WARN, row.status)
        assertFalse("Food" in card.unbudgetedCategories)
    }

    @Test
    fun categoryBudgetsSortByPctThenCategory() {
        val now = ms(2026, 12, 15)
        val txs = listOf(
            tx(1, 500, ms(2026, 12, 3), category = "Food"),
            tx(2, 900, ms(2026, 12, 3), category = "Transport"),
        )
        val card = buildCategoryBudgetsCard(
            budgets = emptyList(),
            categoryLimitsPaise = linkedMapOf("Food" to 1_000L, "Transport" to 1_000L),
            txs = txs,
            nowMs = now,
            zoneId = zone,
        )
        assertEquals(listOf("Transport", "Food"), card.rows.map { it.category })
        assertEquals(listOf(90L, 50L), card.rows.map { it.pct })
    }

    @Test
    fun categoryBudgetsOverLimitReadsOver() {
        val now = ms(2026, 12, 15)
        val txs = listOf(tx(1, 1_100, ms(2026, 12, 3)))
        val card = buildCategoryBudgetsCard(listOf(budget("Food", 1_000)), emptyMap(), txs, now, zone)
        assertEquals(io.kharcha.logic.BudgetTrafficStatus.OVER, card.rows.single().status)
        assertEquals(110L, card.rows.single().pct)
    }

    @Test
    fun categoryBudgetLegendMasksAmountsButKeepsPaceDays() {
        val row = CategoryBudgetCardRow(
            category = "Food",
            spendPaise = 1_200,
            limitPaise = 2_000,
            pct = 60,
            barPct = 60,
            status = io.kharcha.logic.BudgetTrafficStatus.OK,
            daysOverPace = 2,
        )
        assertEquals("•••• / •••• (60%) · 2d over pace", categoryBudgetLegend(row, stealth = true))
        val plain = categoryBudgetLegend(row, stealth = false)
        assertTrue(plain.contains("(60%)"))
        assertTrue(plain.endsWith("2d over pace"))
    }

    private fun alertRow(
        category: String,
        spendPaise: Long,
        limitPaise: Long,
        pct: Long,
        status: io.kharcha.logic.BudgetTrafficStatus,
    ) = CategoryBudgetCardRow(
        category = category,
        spendPaise = spendPaise,
        limitPaise = limitPaise,
        pct = pct,
        barPct = minOf(100L, pct),
        status = status,
        daysOverPace = 0,
    )

    @Test
    fun budgetAlertsListOnlyWarnAndOverRowsWithWords() {
        val card = CategoryBudgetsCard(
            rows = listOf(
                alertRow("Shopping", 129_900, 100_000, 129, io.kharcha.logic.BudgetTrafficStatus.OVER),
                alertRow("Food", 85_000, 100_000, 85, io.kharcha.logic.BudgetTrafficStatus.WARN),
                alertRow("Transport", 20_000, 100_000, 20, io.kharcha.logic.BudgetTrafficStatus.OK),
            ),
            unbudgetedCategories = emptyList(),
        )
        val strips = buildBudgetAlertStrips(card, stealth = false)
        assertEquals(listOf("Shopping", "Food"), strips.map { it.category })
        assertEquals("Over budget", strips[0].verdict)
        assertEquals("₹299 over limit", strips[0].detail)
        assertEquals("Near limit", strips[1].verdict)
        assertEquals("85% used · ₹150 left", strips[1].detail)
    }

    @Test
    fun budgetAlertsMaskMoneyButKeepPercentInStealth() {
        val card = CategoryBudgetsCard(
            rows = listOf(
                alertRow("Shopping", 129_900, 100_000, 129, io.kharcha.logic.BudgetTrafficStatus.OVER),
                alertRow("Food", 85_000, 100_000, 85, io.kharcha.logic.BudgetTrafficStatus.WARN),
            ),
            unbudgetedCategories = emptyList(),
        )
        val strips = buildBudgetAlertStrips(card, stealth = true)
        assertEquals(listOf("129% of limit", "85% of limit"), strips.map { it.detail })
        assertTrue(strips.none { it.detail.contains("₹") || it.detail.contains("over limit") })
    }

    @Test
    fun budgetAlertsRespectRowCap() {
        val card = CategoryBudgetsCard(
            rows = listOf(
                alertRow("Shopping", 129_900, 100_000, 129, io.kharcha.logic.BudgetTrafficStatus.OVER),
                alertRow("Food", 85_000, 100_000, 85, io.kharcha.logic.BudgetTrafficStatus.WARN),
                alertRow("Bills", 82_000, 100_000, 82, io.kharcha.logic.BudgetTrafficStatus.WARN),
                alertRow("Travel", 81_000, 100_000, 81, io.kharcha.logic.BudgetTrafficStatus.WARN),
            ),
            unbudgetedCategories = emptyList(),
        )
        assertEquals(3, buildBudgetAlertStrips(card, stealth = false).size)
        assertTrue(buildBudgetAlertStrips(card, stealth = false, limit = 0).isEmpty())
    }

    // ---- Worth noting ----

    private fun largeTxInputs(dismissals: Map<String, Long>, stealth: Boolean = false) = listOf(
        tx(1, 100, ms(2026, 12, 2)),
        tx(2, 100, ms(2026, 12, 3)),
        tx(3, 100, ms(2026, 12, 4)),
        tx(4, 100, ms(2026, 12, 5)),
        tx(5, 1_000, ms(2026, 12, 6)),
    ).let { txs ->
        WorthNotingInputs(
            consciencePrefs = ConsciencePrefs(burst = false, lateNight = false, weeklySpike = false),
            dismissals = dismissals,
            stealth = stealth,
        )
    }

    @Test
    fun worthNotingReportsLargeTransactionAndMasks() {
        val txs = listOf(
            tx(1, 100, ms(2026, 12, 2)),
            tx(2, 100, ms(2026, 12, 3)),
            tx(3, 100, ms(2026, 12, 4)),
            tx(4, 100, ms(2026, 12, 5)),
            tx(5, 1_000, ms(2026, 12, 6)),
        )
        val rows = buildWorthNotingRows(txs, ms(2026, 12, 15), largeTxInputs(emptyMap(), stealth = true), zone)
        assertEquals(1, rows.size)
        assertEquals("large-tx:5:10", rows.single().dismissKey)
        assertEquals("Unusually large •••• at Shop", rows.single().label)
    }

    @Test
    fun worthNotingFiltersDismissedRows() {
        val dismissals = mapOf(insightDismissalKey("large-tx", "5", 10.0) to ms(2026, 12, 7))
        val txs = listOf(
            tx(1, 100, ms(2026, 12, 2)),
            tx(2, 100, ms(2026, 12, 3)),
            tx(3, 100, ms(2026, 12, 4)),
            tx(4, 100, ms(2026, 12, 5)),
            tx(5, 1_000, ms(2026, 12, 6)),
        )
        val rows = buildWorthNotingRows(txs, ms(2026, 12, 15), largeTxInputs(dismissals), zone)
        assertTrue(rows.isEmpty())
    }

    @Test
    fun worthNotingBurstIsDismissedByItsWindowKey() {
        val start = ms(2026, 12, 10, hour = 12)
        val txs = (0..3).map { i -> tx((i + 1).toLong(), 100, start + i * 600_000L) }
        val inputs = WorthNotingInputs(
            consciencePrefs = ConsciencePrefs(burst = true, lateNight = false, weeklySpike = false),
        )
        val rows = buildWorthNotingRows(txs, ms(2026, 12, 11), inputs, zone)
        assertTrue(rows.any { it.dismissKey.startsWith("burst:") })

        val dismissed = inputs.copy(
            dismissals = mapOf(insightDismissalKey("burst", start.toString(), 0.0) to start),
        )
        val afterDismiss = buildWorthNotingRows(txs, ms(2026, 12, 11), dismissed, zone)
        assertFalse(afterDismiss.any { it.dismissKey.startsWith("burst:") })
    }

    @Test
    fun templateLabelUsesThePortedMoneyFormat() {
        assertEquals("Food ₹5,000", categoryBudgetTemplateLabel("Food", 500_000))
    }

    // ---- Share + budget-edit actions ----

    @Test
    fun shareCardPeriodMapsTheTrailingWindowToACalendarPeriod() {
        assertEquals(ShareCardPeriod.WEEK, shareCardPeriodFor(InsightsPeriod.WEEK))
        assertEquals(ShareCardPeriod.MONTH, shareCardPeriodFor(InsightsPeriod.MONTH))
        assertEquals(ShareCardPeriod.YEAR, shareCardPeriodFor(InsightsPeriod.YEAR))
    }

    @Test
    fun budgetKindLabelsMatchTheEditorChips() {
        assertEquals("Limit", budgetKindLabel(BudgetKind.LIMIT))
        assertEquals("Expected", budgetKindLabel(BudgetKind.EXPECTED))
        assertEquals("Target", budgetKindLabel(BudgetKind.TARGET))
    }

    @Test
    fun budgetDraftSeedsFromTheExistingRow() {
        val existing = budget("Food", 250_000, id = "b1").copy(
            kind = BudgetKind.EXPECTED,
            cycleStartDay = 11L,
            rolloverEnabled = true,
        )
        val draft = budgetEditDraft("Food", existing)
        assertEquals("Food", draft.category)
        assertEquals(BudgetKind.EXPECTED, draft.kind)
        assertEquals("2500", draft.amountText)
        assertEquals("11", draft.cycleStartDayText)
        assertTrue(draft.rolloverEnabled)
    }

    @Test
    fun budgetDraftForANewCategoryStartsAsLimit() {
        val draft = budgetEditDraft("Transport", null)
        assertEquals(BudgetKind.LIMIT, draft.kind)
        assertEquals("", draft.amountText)
        assertEquals("1", draft.cycleStartDayText)
        assertFalse(draft.rolloverEnabled)
    }

    @Test
    fun budgetDraftFallsBackToTheShownLimitForLegacyRows() {
        assertEquals("1234.50", budgetEditDraft("Food", null, fallbackPaise = 123_450).amountText)
    }

    @Test
    fun budgetDraftRejectsAnInvalidAmount() {
        val draft = BudgetEditDraft("Food", BudgetKind.LIMIT, "abc", "1", false)
        assertNull(budgetDraftToRow(draft, null, 1_000L, newId = "new"))
        assertNull(budgetDraftToRow(draft.copy(amountText = "0"), null, 1_000L, newId = "new"))
    }

    @Test
    fun budgetDraftClampsCycleDayAndDropsRolloverOutsideLimit() {
        val draft = BudgetEditDraft("Food", BudgetKind.TARGET, "500", "99", true)
        val row = budgetDraftToRow(draft, null, 1_000L, newId = "new")!!
        assertEquals(1L, row.cycleStartDay)
        assertFalse(row.rolloverEnabled)
        val limit = budgetDraftToRow(draft.copy(kind = BudgetKind.LIMIT), null, 1_000L, newId = "new")!!
        assertTrue(limit.rolloverEnabled)
    }

    @Test
    fun budgetDraftReusesTheExistingIdentity() {
        val existing = budget("Food", 1_000, id = "keep-me").copy(createdAtMs = 42L, active = false)
        val draft = BudgetEditDraft("Food", BudgetKind.LIMIT, "1500", "21", false)
        val row = budgetDraftToRow(draft, existing, 9_999L, newId = "ignored")!!
        assertEquals("keep-me", row.id)
        assertEquals(42L, row.createdAtMs)
        assertFalse(row.active)
        assertEquals(150_000L, row.basePaise)
        assertEquals(21L, row.cycleStartDay)
    }

    // ---- Donut scrub ----

    private fun donutRow(category: String, amountPaise: Long, pct: Long = 0L) =
        InsightsDonutRow(category = category, amountPaise = amountPaise, pct = pct, color = "#888888")

    @Test
    fun donutSliceIndexMapsAnglesToTheDrawnSweeps() {
        val rows = listOf(donutRow("Food", 50), donutRow("Transport", 30), donutRow("Other", 20))
        assertEquals(0, donutSliceIndex(0.0, rows, 100))
        assertEquals(0, donutSliceIndex(179.9, rows, 100))
        assertEquals(1, donutSliceIndex(180.0, rows, 100))
        assertEquals(1, donutSliceIndex(287.9, rows, 100))
        assertEquals(2, donutSliceIndex(288.0, rows, 100))
        assertEquals(2, donutSliceIndex(359.9, rows, 100))
        assertEquals(0, donutSliceIndex(360.0, rows, 100))
        assertEquals(1, donutSliceIndex(-90.0, rows, 100)) // normalised to 270
    }

    @Test
    fun donutSliceIndexSkipsEmptySlicesAndDegenerateInput() {
        assertEquals(-1, donutSliceIndex(0.0, emptyList(), 100))
        assertEquals(-1, donutSliceIndex(0.0, listOf(donutRow("Food", 0)), 0))
        val rows = listOf(donutRow("Empty", 0), donutRow("Food", 100))
        assertEquals(1, donutSliceIndex(10.0, rows, 100))
    }

    @Test
    fun donutAngleStartsAtTwelveAndTurnsClockwise() {
        assertEquals(0.0, donutAngleDegrees(0f, -10f, 0f, 0f), 0.0001)
        assertEquals(90.0, donutAngleDegrees(10f, 0f, 0f, 0f), 0.0001)
        assertEquals(180.0, donutAngleDegrees(0f, 10f, 0f, 0f), 0.0001)
        assertEquals(270.0, donutAngleDegrees(-10f, 0f, 0f, 0f), 0.0001)
    }

    @Test
    fun donutScrubLabelKeepsPercentWhenMasked() {
        val row = donutRow("Food", 12_340, pct = 42)
        assertEquals("Food · ₹123.40 · 42%", donutScrubLabel(row, stealth = false))
        assertEquals("Food · •••• · 42%", donutScrubLabel(row, stealth = true))
    }
}
