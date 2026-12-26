package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class BillDueDotsTest {
    // JS d(y, m0, day) uses 0-based months; here m is 0-based to match verbatim.
    private fun d(y: Int, m: Int, day: Int): Long =
        LocalDateTime.of(y, m + 1, day, 12, 0, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun bill(
        id: String = "b1", cadence: BillCadence = BillCadence.MONTHLY,
        nextDueMs: Long = d(2026, 0, 31), paymentsMade: Long = 0L,
        totalPayments: Long? = null, active: Boolean = true,
    ) = TrackedBill(
        id, "Rent", 100000L, cadence, nextDueMs,
        lastPaidMs = null, paymentsMade = paymentsMade, totalPayments = totalPayments,
        fundingAccountKey = null, active = active, note = null,
    )

    private fun sorted(set: Set<String>): List<String> = set.sorted()

    @Test fun dateKeyLocalComponents() {
        assertEquals("2026-01-05", BillDueDots.dateKeyLocal(d(2026, 0, 5)))
        assertEquals("2026-12-31", BillDueDots.dateKeyLocal(d(2026, 11, 31)))
        assertEquals("2026-02-28", BillDueDots.dateKeyLocal(d(2026, 1, 28)))
    }

    @Test fun monthlyJan31DotsFeb28Clamped() {
        val b = bill()
        assertEquals(listOf("2026-02-28"), sorted(BillDueDots.dueDateKeysForMonth(listOf(b), 2026, 1)))
        assertEquals(listOf("2026-01-31"), sorted(BillDueDots.dueDateKeysForMonth(listOf(b), 2026, 0)))
        assertEquals(listOf("2026-03-31"), sorted(BillDueDots.dueDateKeysForMonth(listOf(b), 2026, 2)))
        val feb = BillDueDots.dueDateKeysForMonth(listOf(b), 2026, 1)
        assertFalse(feb.contains("2026-02-31"))
        assertFalse(feb.contains("2026-03-03"))
    }

    @Test fun weeklyDotsEachWeek() {
        val b = bill(cadence = BillCadence.WEEKLY, nextDueMs = d(2026, 0, 5))
        assertEquals(
            listOf("2026-02-02", "2026-02-09", "2026-02-16", "2026-02-23"),
            sorted(BillDueDots.dueDateKeysForMonth(listOf(b), 2026, 1)),
        )
        assertEquals(
            listOf("2026-01-05", "2026-01-12", "2026-01-19", "2026-01-26"),
            sorted(BillDueDots.dueDateKeysForMonth(listOf(b), 2026, 0)),
        )
    }

    @Test fun inactiveAndEndedNeverDot() {
        assertEquals(0, BillDueDots.dueDateKeysForMonth(listOf(bill(active = false)), 2026, 0).size)
        assertEquals(0, BillDueDots.dueDateKeysForMonth(listOf(bill(totalPayments = 2L, paymentsMade = 2L)), 2026, 0).size)
        assertEquals(0, BillDueDots.dueDateKeysForMonth(listOf(bill(totalPayments = 2L, paymentsMade = 3L)), 2026, 0).size)
        val mixed = BillDueDots.dueDateKeysForMonth(
            listOf(bill(id = "off", active = false), bill(id = "on", nextDueMs = d(2026, 0, 15))),
            2026, 0,
        )
        assertEquals(listOf("2026-01-15"), sorted(mixed))
    }

    @Test fun otherMonthExcluded() {
        val b = bill(nextDueMs = d(2026, 2, 15))
        assertEquals(0, BillDueDots.dueDateKeysForMonth(listOf(b), 2026, 1).size)
        assertEquals(listOf("2026-03-15"), sorted(BillDueDots.dueDateKeysForMonth(listOf(b), 2026, 2)))
    }

    @Test fun twoBillsSameDayOneKey() {
        val a = bill(id = "a", nextDueMs = d(2026, 3, 10))
        val b = bill(id = "b", nextDueMs = d(2026, 3, 10))
        val keys = BillDueDots.dueDateKeysForMonth(listOf(a, b), 2026, 3)
        assertEquals(1, keys.size)
        assertTrue(keys.contains("2026-04-10"))
    }

    @Test fun emptyBillsEmptySet() {
        assertEquals(0, BillDueDots.dueDateKeysForMonth(emptyList(), 2026, 1).size)
    }

    @Test fun invalidMonthEmptySet() {
        // JS fractional/NaN month rows excluded: unrepresentable in Int API.
        val b = bill()
        for (m in listOf(-1, 12)) {
            assertEquals(0, BillDueDots.dueDateKeysForMonth(listOf(b), 2026, m).size)
        }
    }

    @Test fun atMostFirst200Bills() {
        val fillers = (0 until 200).map { bill(id = "f$it", active = false, nextDueMs = d(2026, 0, 15)) }
        val beyond = bill(id = "beyond", nextDueMs = d(2026, 0, 20))
        assertEquals(0, BillDueDots.dueDateKeysForMonth(fillers + beyond, 2026, 0).size)
        val within = bill(id = "within", nextDueMs = d(2026, 0, 20))
        assertEquals(listOf("2026-01-20"), sorted(BillDueDots.dueDateKeysForMonth(listOf(within) + fillers, 2026, 0)))
    }
}
