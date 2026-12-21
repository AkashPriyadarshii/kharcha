package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class BillRemindersTest {
    private fun at9(y: Int, m: Int, day: Int): Long =
        LocalDateTime.of(y, m, day, 9, 0, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun at(y: Int, m: Int, day: Int, h: Int = 12): Long =
        LocalDateTime.of(y, m, day, h, 0, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private val due = at(2026, 2, 10) // JS new Date(2026,1,10) = Feb; at() here takes 1-based month

    private fun trackedBill(
        id: String = "b1", merchant: String = "Netflix", amountPaise: Long = 64900L,
        cadence: BillCadence = BillCadence.MONTHLY, nextDueMs: Long = due,
        paymentsMade: Long = 0L, totalPayments: Long? = null, active: Boolean = true,
    ) = TrackedBill(
        id, merchant, amountPaise, cadence, nextDueMs,
        lastPaidMs = null, paymentsMade = paymentsMade, totalPayments = totalPayments,
        fundingAccountKey = null, active = active, note = null,
    )

    private fun cardBill(
        id: Long? = 7L, sender: String? = "HDFCBK", bankName: String? = "HDFC", accountMask: String? = "1234",
        totalDuePaise: Long? = 100000L, minDuePaise: Long? = 5000L,
        dueMs: Long? = at(2026, 2, 12), receivedMs: Long? = at(2026, 1, 20),
    ) = CardBillRow(id, sender, bankName, accountMask, totalDuePaise, minDuePaise, dueMs, receivedMs)

    private fun tx(
        id: Any? = "t1", merchant: String = "Netflix", amountPaise: Long = 64900L,
        isIncome: Boolean = false, category: String = "Bills", timestampMs: Long = due,
        bankName: String? = null, accountMask: String? = null,
    ) = BillReminderTxLike(id, merchant, amountPaise, isIncome, category, timestampMs, bankName = bankName, accountMask = accountMask)

    private fun cardPayment(
        amountPaise: Long = 100000L, merchant: String = "Card payment", timestampMs: Long = at(2026, 1, 25),
    ) = tx(
        id = "pay1", merchant = merchant, amountPaise = amountPaise, isIncome = true,
        category = "Transfer", timestampMs = timestampMs, bankName = "HDFC", accountMask = "1234",
    )

    private val nowEarly = at(2026, 1, 28, 8)

    @Test fun emptyAndInvalidInputsProduceNoIntents() {
        // JS NaN/Infinity nowMs rows excluded: unrepresentable in Long? API.
        assertEquals(emptyList<BillReminderIntent>(), BillReminders.buildBillReminderIntents(BillReminderInput(nowMs = nowEarly)))
        assertEquals(
            emptyList<BillReminderIntent>(),
            BillReminders.buildBillReminderIntents(
                BillReminderInput(nowMs = nowEarly, trackedBills = emptyList(), cardBills = emptyList(), transactions = emptyList()),
            ),
        )
        assertEquals(emptyList<BillReminderIntent>(), BillReminders.buildBillReminderIntents(BillReminderInput()))
        assertEquals(emptyList<BillReminderIntent>(), BillReminders.buildBillReminderIntents(null))
    }

    @Test fun dueWindowsLeadFiresAtNineAm() {
        val out = BillReminders.buildBillReminderIntents(
            BillReminderInput(nowMs = nowEarly, trackedBills = listOf(trackedBill())),
        )
        assertEquals(3, out.size)
        assertEquals(listOf(3, 1, 0), out.map { it.leadDays })
        assertEquals(listOf(at9(2026, 2, 7), at9(2026, 2, 9), at9(2026, 2, 10)), out.map { it.fireAtMs })
        for (intent in out) {
            assertEquals(BillReminderKind.BILL, intent.kind)
            assertEquals("b1", intent.billKey)
            assertEquals("Netflix", intent.merchant)
            assertEquals(64900L, intent.amountPaise)
            assertEquals(due, intent.dueMs)
            assertEquals("2026-02-10", intent.dueDateKey)
            assertEquals(false, intent.overdue)
            assertEquals(0L, intent.daysOverdue)
            assertTrue(intent.fireAtMs > nowEarly)
        }
        assertTrue(out[0].title.contains("3 days"))
        assertTrue(out[1].title.contains("tomorrow"))
        assertTrue(out[2].title.contains("today"))
        assertTrue(out[0].body.contains("Netflix"))
        assertTrue(out[0].body.contains("2026-02-10"))
        assertTrue(out[0].body.contains("₹"))
    }

    @Test fun pastLeadFiresSkipped() {
        val mid = BillReminders.buildBillReminderIntents(
            BillReminderInput(nowMs = at(2026, 2, 8, 10), trackedBills = listOf(trackedBill())),
        )
        assertEquals(listOf(1, 0), mid.map { it.leadDays })

        val late = BillReminders.buildBillReminderIntents(
            BillReminderInput(nowMs = at(2026, 2, 10, 10), trackedBills = listOf(trackedBill())),
        )
        assertTrue(late.none { it.dueDateKey == "2026-02-10" })

        val morning = BillReminders.buildBillReminderIntents(
            BillReminderInput(nowMs = at(2026, 2, 10, 8), trackedBills = listOf(trackedBill())),
        )
        assertEquals(listOf(0), morning.filter { it.dueDateKey == "2026-02-10" }.map { it.leadDays })
    }

    @Test fun horizonBoundsUpcoming() {
        val far = trackedBill(id = "far", nextDueMs = at(2026, 3, 20))
        val near = trackedBill(id = "near")
        val def = BillReminders.buildBillReminderIntents(
            BillReminderInput(nowMs = nowEarly, trackedBills = listOf(far, near)),
        )
        assertTrue(def.all { it.billKey == "near" })
        val wide = BillReminders.buildBillReminderIntents(
            BillReminderInput(nowMs = nowEarly, trackedBills = listOf(far), horizonDays = 60.0),
        )
        assertTrue(wide.size >= 3)
        assertTrue(wide.all { it.dueDateKey == "2026-03-20" })
    }

    @Test fun monthlyJan31ClampsFeb28() {
        val b = trackedBill(nextDueMs = at(2026, 1, 31))
        val out = BillReminders.buildBillReminderIntents(
            BillReminderInput(nowMs = at(2026, 2, 1, 8), trackedBills = listOf(b)),
        )
        val feb = out.filter { it.dueDateKey == "2026-02-28" }
        assertTrue(feb.isNotEmpty())
        assertEquals(at(2026, 2, 28), feb[0].dueMs)
        assertEquals("2026-01-31", out.find { it.overdue }?.dueDateKey)
    }

    @Test fun paidSuppressionTrackedExact() {
        val now = at(2026, 2, 8, 8)
        val paid = BillReminders.buildBillReminderIntents(
            BillReminderInput(nowMs = now, trackedBills = listOf(trackedBill()), transactions = listOf(tx())),
        )
        assertTrue(paid.none { it.dueDateKey == "2026-02-10" })
    }

    @Test fun paidSuppressionTrackedRepricedAndIncome() {
        val now = at(2026, 2, 8, 8)
        val repriced = BillReminders.buildBillReminderIntents(
            BillReminderInput(
                nowMs = now, trackedBills = listOf(trackedBill()),
                transactions = listOf(tx(id = "t2", amountPaise = 79900)),
            ),
        )
        assertTrue(repriced.none { it.dueDateKey == "2026-02-10" })

        val income = BillReminders.buildBillReminderIntents(
            BillReminderInput(
                nowMs = now, trackedBills = listOf(trackedBill()),
                transactions = listOf(tx(id = "t3", isIncome = true)),
            ),
        )
        assertTrue(income.any { it.dueDateKey == "2026-02-10" })
    }

    @Test fun cardDueWindowsAmountsMinDue() {
        val out = BillReminders.buildBillReminderIntents(
            BillReminderInput(nowMs = nowEarly, cardBills = listOf(cardBill())),
        )
        assertEquals(3, out.size)
        assertEquals(listOf(3, 1, 0), out.map { it.leadDays })
        assertEquals(listOf(at9(2026, 2, 9), at9(2026, 2, 11), at9(2026, 2, 12)), out.map { it.fireAtMs })
        for (intent in out) {
            assertEquals(BillReminderKind.CARD_DUE, intent.kind)
            assertEquals("HDFC", intent.merchant)
            assertEquals(100000L, intent.amountPaise)
            assertEquals(100000L, intent.totalDuePaise)
            assertEquals(5000L, intent.minDuePaise)
            assertEquals("2026-02-12", intent.dueDateKey)
        }
        assertTrue(out[0].body.contains("1234"))
        assertTrue(out[0].body.contains("₹50"))
    }

    @Test fun paidSuppressionCard() {
        val full = BillReminders.buildBillReminderIntents(
            BillReminderInput(nowMs = nowEarly, cardBills = listOf(cardBill()), transactions = listOf(cardPayment())),
        )
        assertEquals(emptyList<BillReminderIntent>(), full)

        val partial = BillReminders.buildBillReminderIntents(
            BillReminderInput(
                nowMs = nowEarly, cardBills = listOf(cardBill()),
                transactions = listOf(cardPayment(amountPaise = 40000)),
            ),
        )
        assertEquals(3, partial.size)
        assertEquals(40000L, partial[0].paidSincePaise)

        val refund = BillReminders.buildBillReminderIntents(
            BillReminderInput(
                nowMs = nowEarly, cardBills = listOf(cardBill()),
                transactions = listOf(cardPayment(merchant = "Refund reversal")),
            ),
        )
        assertEquals(3, refund.size)
        assertEquals(0L, refund[0].paidSincePaise)
    }

    @Test fun duplicateCollapse() {
        val b = trackedBill()
        val once = BillReminders.buildBillReminderIntents(
            BillReminderInput(nowMs = nowEarly, trackedBills = listOf(b)),
        )
        val twice = BillReminders.buildBillReminderIntents(
            BillReminderInput(nowMs = nowEarly, trackedBills = listOf(b, b.copy())),
        )
        assertEquals(once, twice)

        val cOnce = BillReminders.buildBillReminderIntents(
            BillReminderInput(nowMs = nowEarly, cardBills = listOf(cardBill())),
        )
        val cTwice = BillReminders.buildBillReminderIntents(
            BillReminderInput(nowMs = nowEarly, cardBills = listOf(cardBill(), cardBill(id = 8))),
        )
        assertEquals(cOnce, cTwice)
    }

    @Test fun overdueTrackedBill() {
        val b = trackedBill(nextDueMs = at(2026, 2, 5))
        val now = at(2026, 2, 10, 8)
        val out = BillReminders.buildBillReminderIntents(BillReminderInput(nowMs = now, trackedBills = listOf(b)))
        val overdue = out.filter { it.overdue }
        assertEquals(1, overdue.size)
        assertEquals("2026-02-05", overdue[0].dueDateKey)
        assertEquals(5L, overdue[0].daysOverdue)
        assertNull(overdue[0].leadDays)
        assertEquals(at9(2026, 2, 10), overdue[0].fireAtMs)
        assertTrue(overdue[0].title.contains("overdue", ignoreCase = true))
        assertTrue(overdue[0].body.contains("2026-02-05"))
        assertTrue(overdue[0].body.contains("5 days overdue"))

        val later = BillReminders.buildBillReminderIntents(
            BillReminderInput(nowMs = at(2026, 2, 10, 10), trackedBills = listOf(b)),
        ).filter { it.overdue }
        assertEquals(1, later.size)
        assertEquals(at9(2026, 2, 11), later[0].fireAtMs)
        assertEquals(overdue[0].id, later[0].id)

        val paidOverdue = BillReminders.buildBillReminderIntents(
            BillReminderInput(
                nowMs = at(2026, 2, 8, 8), trackedBills = listOf(b),
                transactions = listOf(tx(timestampMs = at(2026, 2, 5))),
            ),
        )
        assertTrue(paidOverdue.none { it.overdue })
    }

    @Test fun overdueCardBill() {
        val c = cardBill(dueMs = at(2026, 2, 5), receivedMs = at(2026, 1, 15))
        val out = BillReminders.buildBillReminderIntents(
            BillReminderInput(nowMs = at(2026, 2, 10, 8), cardBills = listOf(c)),
        )
        assertEquals(1, out.count { it.overdue })
        assertEquals(5L, out.find { it.overdue }?.daysOverdue)

        val paid = BillReminders.buildBillReminderIntents(
            BillReminderInput(
                nowMs = at(2026, 2, 10, 8), cardBills = listOf(c),
                transactions = listOf(cardPayment(timestampMs = at(2026, 2, 2))),
            ),
        )
        assertEquals(emptyList<BillReminderIntent>(), paid)
    }

    @Test fun impossibleSchedulesSkipped() {
        // JS 'Daily' cadence and NaN nextDueMs rows excluded: unrepresentable in typed API.
        val bads = listOf(
            trackedBill(id = "x1", active = false),
            trackedBill(id = "x2", totalPayments = 2L, paymentsMade = 2L),
            trackedBill(id = "x3", amountPaise = 0),
            trackedBill(id = "x4", amountPaise = -5),
            trackedBill(id = "x5", merchant = "   "),
            trackedBill(id = "", merchant = "Ok"),
        )
        assertEquals(
            emptyList<BillReminderIntent>(),
            BillReminders.buildBillReminderIntents(BillReminderInput(nowMs = nowEarly, trackedBills = bads)),
        )

        val badCards = listOf(
            cardBill(id = 21, dueMs = null),
            cardBill(id = 23, totalDuePaise = -1, minDuePaise = 999999999999999999L, dueMs = at(2026, 2, 12)),
        )
        val cardOut = BillReminders.buildBillReminderIntents(
            BillReminderInput(nowMs = nowEarly, cardBills = badCards),
        )
        assertEquals(3, cardOut.size)
        assertNull(cardOut[0].amountPaise)
        assertNull(cardOut[0].minDuePaise)
    }

    @Test fun sortingDeterministic() {
        val out = BillReminders.buildBillReminderIntents(
            BillReminderInput(
                nowMs = nowEarly,
                trackedBills = listOf(
                    trackedBill(id = "zeta", merchant = "Zeta", nextDueMs = at(2026, 2, 10)),
                    trackedBill(id = "alpha", merchant = "Alpha", nextDueMs = at(2026, 2, 10)),
                    trackedBill(id = "mid", merchant = "Mid", nextDueMs = at(2026, 2, 9)),
                ),
                cardBills = listOf(cardBill()),
            ),
        )
        val fires = out.map { it.fireAtMs }
        assertEquals(fires.sorted(), fires)
        val atFire = out.filter { it.fireAtMs == at9(2026, 2, 7) }.map { it.billKey }
        assertEquals(listOf("alpha", "zeta"), atFire)
        val reversed = BillReminders.buildBillReminderIntents(
            BillReminderInput(
                nowMs = nowEarly,
                trackedBills = listOf(
                    trackedBill(id = "mid", merchant = "Mid", nextDueMs = at(2026, 2, 9)),
                    trackedBill(id = "alpha", merchant = "Alpha", nextDueMs = at(2026, 2, 10)),
                    trackedBill(id = "zeta", merchant = "Zeta", nextDueMs = at(2026, 2, 10)),
                ),
                cardBills = listOf(cardBill()),
            ),
        )
        assertEquals(out, reversed)
    }

    @Test fun idStabilityGoldenPin() {
        val input = BillReminderInput(nowMs = nowEarly, trackedBills = listOf(trackedBill()), cardBills = listOf(cardBill()))
        val a = BillReminders.buildBillReminderIntents(input)
        val b = BillReminders.buildBillReminderIntents(input)
        assertEquals(a.map { it.id }, b.map { it.id })
        for (intent in a) assertTrue(Regex("^br-[0-9a-f]{8}$").matches(intent.id))
        assertEquals(a.size, a.map { it.id }.toSet().size)
        val billIds = a.filter { it.kind == BillReminderKind.BILL }.map { it.id }
        assertEquals(billIds.size, billIds.toSet().size)
        assertEquals("br-1a0da984", a.find { it.kind == BillReminderKind.BILL && it.leadDays == 3 }?.id)
    }
}
