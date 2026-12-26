package io.kharcha.nativeapp.widget

import io.kharcha.logic.BillCadence
import io.kharcha.logic.TrackedBill
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure helpers behind the budget-ring and next-bills widgets. */
class WidgetVariantsTest {

    private val ist = ZoneId.of("Asia/Kolkata")
    private val dayMs = 86_400_000L

    // 2024-01-01T00:00+05:30 == 2023-12-31T18:30Z
    private val istMidnight = 1_704_047_400_000L
    private val now = istMidnight + 3_600_000L // 01:00 IST, Jan 1

    private fun bill(
        id: String = "b1",
        merchant: String = "Rent",
        amountPaise: Long = 50_000L,
        dueMs: Long = now + dayMs,
        active: Boolean = true,
        paymentsMade: Long = 0L,
        totalPayments: Long? = null,
    ) = TrackedBill(
        id = id,
        merchant = merchant,
        amountPaise = amountPaise,
        cadence = BillCadence.MONTHLY,
        nextDueMs = dueMs,
        paymentsMade = paymentsMade,
        totalPayments = totalPayments,
        active = active,
    )

    // ---- Budget ring ----

    @Test
    fun ringPercentTextClampsAndMasks() {
        assertEquals("0%", ringPercentText(0, stealth = false))
        assertEquals("50%", ringPercentText(50, stealth = false))
        assertEquals("100%", ringPercentText(100, stealth = false))
        assertEquals("100%", ringPercentText(120, stealth = false))
        assertEquals("0%", ringPercentText(-5, stealth = false))
        assertEquals(MASKED_AMOUNT, ringPercentText(50, stealth = true))
    }

    @Test
    fun budgetRingCaptionCoversEmptyStealthAndNormal() {
        assertEquals("No budget set", budgetRingCaption(WidgetBudgetSlice(0, 0), stealth = false))
        assertEquals("No budget set", budgetRingCaption(WidgetBudgetSlice(5_000, 0), stealth = true))
        assertEquals(
            "Budget hidden",
            budgetRingCaption(WidgetBudgetSlice(50_000, 100_000), stealth = true),
        )
        assertEquals(
            "₹500 of ₹1,000",
            budgetRingCaption(WidgetBudgetSlice(50_000, 100_000), stealth = false),
        )
    }

    // ---- Due labels ----

    @Test
    fun billDueLabelUsesCalendarDays() {
        assertEquals("Today", billDueLabel(now, now, ist))
        assertEquals("Today", billDueLabel(istMidnight + dayMs - 1, now, ist))
        assertEquals("Tomorrow", billDueLabel(now + dayMs, now, ist))
        assertEquals("in 3 days", billDueLabel(now + 3 * dayMs, now, ist))
        assertEquals("in 6 days", billDueLabel(now + 6 * dayMs, now, ist))
        assertEquals("8 Jan", billDueLabel(now + 7 * dayMs, now, ist))
        assertEquals("Overdue", billDueLabel(now - dayMs, now, ist))
    }

    // ---- Next bills ----

    @Test
    fun nextBillsFiltersDedupesSortsAndCaps() {
        val bills = listOf(
            bill(id = "later", dueMs = now + 3 * dayMs),
            bill(id = "soon", dueMs = now + dayMs),
            bill(id = "late", dueMs = now - dayMs),
            bill(id = "inactive", dueMs = now, active = false),
            bill(id = "ended", dueMs = now, paymentsMade = 2, totalPayments = 2),
            bill(id = "noDue", dueMs = 0),
            bill(id = "soon", dueMs = now + 2 * dayMs), // duplicate id: first wins
        )
        val rows = nextBills(bills, now, zoneId = ist)
        assertEquals(listOf("late", "soon", "later"), rows.map { it.id })
        assertEquals(listOf("Overdue", "Tomorrow", "in 3 days"), rows.map { it.dueLabel })
        assertEquals(now - dayMs, rows.first().dueMs)
    }

    @Test
    fun nextBillsRespectsLimitAndEmpty() {
        val bills = listOf(
            bill(id = "a", dueMs = now + dayMs),
            bill(id = "b", dueMs = now + 2 * dayMs),
            bill(id = "c", dueMs = now + 3 * dayMs),
        )
        assertEquals(emptyList<WidgetBill>(), nextBills(emptyList(), now, zoneId = ist))
        assertEquals(emptyList<WidgetBill>(), nextBills(bills, now, limit = 0, zoneId = ist))
        assertEquals(emptyList<WidgetBill>(), nextBills(bills, now, limit = -1, zoneId = ist))
        assertEquals(listOf("a", "b"), nextBills(bills, now, limit = 2, zoneId = ist).map { it.id })
        assertEquals(3, nextBills(bills, now, zoneId = ist).size)
    }

    @Test
    fun nextBillsBreaksDueTiesByIdAndNamesBlankMerchant() {
        val rows = nextBills(
            listOf(
                bill(id = "b", merchant = "  ", dueMs = now),
                bill(id = "a", merchant = "Power", dueMs = now),
            ),
            now,
            zoneId = ist,
        )
        assertEquals(listOf("a", "b"), rows.map { it.id })
        assertEquals("Bill", rows.last().merchant)
        assertTrue(rows.all { it.dueLabel == "Today" })
    }
}
