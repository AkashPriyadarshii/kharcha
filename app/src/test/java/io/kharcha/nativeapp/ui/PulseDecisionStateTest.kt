package io.kharcha.nativeapp.ui

import io.kharcha.engine.StoredCardBill
import io.kharcha.logic.AccountIdentityInput
import io.kharcha.logic.AccountKey
import io.kharcha.logic.BillCadence
import io.kharcha.logic.TrackedBill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class PulseDecisionStateTest {

    private val zone: ZoneId = ZoneId.of("Asia/Kolkata")
    private val today: LocalDate = LocalDate.of(2026, 6, 1)
    private val nowMs: Long = at(today, 10, 0)

    private fun at(date: LocalDate, hour: Int, minute: Int = 0): Long =
        date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun account(
        key: String = "hdfc|1234",
        balancePaise: Long? = 1_000_000L,
    ) = AccountListRow(
        key = key,
        label = "HDFC",
        mask = "1234",
        balancePaise = balancePaise,
        txCount = 1,
        lastSeenMs = nowMs,
        isCard = false,
    )

    private fun bill(
        id: String,
        merchant: String,
        amountPaise: Long,
        dueMs: Long,
        fundingAccountKey: String? = null,
        active: Boolean = true,
    ) = TrackedBill(
        id = id,
        merchant = merchant,
        amountPaise = amountPaise,
        cadence = BillCadence.MONTHLY,
        nextDueMs = dueMs,
        paymentsMade = 0L,
        fundingAccountKey = fundingAccountKey,
        active = active,
    )

    private fun cardBill(
        id: Long,
        bankName: String?,
        accountMask: String?,
        totalDuePaise: Long?,
        dueMs: Long?,
    ) = StoredCardBill(
        id = id,
        sender = "VM-BANK",
        bankName = bankName,
        accountMask = accountMask,
        totalDuePaise = totalDuePaise,
        minDuePaise = null,
        dueMs = dueMs,
        receivedMs = nowMs,
    )

    @Test
    fun includesDay14BillAfterMidnight() {
        val day14Morning = at(today.plusDays(14), 9, 30)
        val summary = buildCommittedMoneySummary(
            accounts = listOf(account(balancePaise = 500_000L)),
            bills = listOf(bill("b1", "Internet", 100_000L, day14Morning)),
            cardBills = emptyList(),
            nowMs = nowMs,
            zoneId = zone,
        )

        assertEquals(1, summary.commitments.size)
        assertEquals("Internet", summary.commitments.single().label)
        assertEquals(100_000L, summary.committedTotalPaise)
        assertEquals(400_000L, summary.freePaise)
        assertEquals("next 14 days", summary.horizonLabel)
        assertEquals(CommittedMoneyStatus.OK, summary.status)
    }

    @Test
    fun keepsBothDistinctBillsSharingAccountAmountAndDay() {
        val key = AccountKey.accountKeyFor(AccountIdentityInput("HDFC", "1234"))
        val dueMorning = at(today.plusDays(3), 8, 0)
        val dueEvening = at(today.plusDays(3), 18, 0)
        val summary = buildCommittedMoneySummary(
            accounts = listOf(account(balancePaise = 500_000L)),
            bills = listOf(
                bill("b1", "Rent A", 100_000L, dueMorning, fundingAccountKey = key),
                bill("b2", "Rent B", 100_000L, dueEvening, fundingAccountKey = key),
            ),
            cardBills = emptyList(),
            nowMs = nowMs,
            zoneId = zone,
        )

        assertEquals(2, summary.commitments.size)
        assertEquals(2, summary.billCount)
        assertEquals(200_000L, summary.committedTotalPaise)
        assertEquals(300_000L, summary.freePaise)
        assertEquals(listOf("Rent A", "Rent B"), summary.commitments.map { it.label })
    }

    @Test
    fun dedupsCardStatementAgainstMatchingTrackedBill() {
        val key = AccountKey.accountKeyFor(AccountIdentityInput("HDFC", "1234"))
        val dueMorning = at(today.plusDays(5), 9, 0)
        val dueEvening = at(today.plusDays(5), 20, 0)
        val summary = buildCommittedMoneySummary(
            accounts = listOf(account(balancePaise = 500_000L)),
            bills = listOf(
                bill("b1", "HDFC Card", 250_000L, dueMorning, fundingAccountKey = key),
            ),
            cardBills = listOf(
                cardBill(id = 10L, bankName = "HDFC", accountMask = "1234", totalDuePaise = 250_000L, dueMs = dueEvening),
            ),
            nowMs = nowMs,
            zoneId = zone,
        )

        assertEquals(1, summary.commitments.size)
        assertEquals(1, summary.billCount)
        assertEquals(0, summary.cardCount)
        assertEquals(250_000L, summary.committedTotalPaise)
        assertEquals(250_000L, summary.freePaise)
    }

    @Test
    fun clampsExtremeHorizonDaysSafely() {
        val farBill = bill("far", "Annual", 10_000L, at(today.plusDays(10), 12, 0))
        val tinySummary = buildCommittedMoneySummary(
            accounts = listOf(account(balancePaise = 100_000L)),
            bills = listOf(farBill),
            cardBills = emptyList(),
            nowMs = nowMs,
            zoneId = zone,
            horizonDays = 0L,
        )
        assertEquals(0, tinySummary.commitments.size)
        assertEquals("next 1 days", tinySummary.horizonLabel)

        val hugeSummary = buildCommittedMoneySummary(
            accounts = listOf(account(balancePaise = 100_000L)),
            bills = listOf(farBill),
            cardBills = emptyList(),
            nowMs = nowMs,
            zoneId = zone,
            horizonDays = Long.MAX_VALUE,
        )
        assertEquals(1, hugeSummary.commitments.size)
        assertEquals(10_000L, hugeSummary.committedTotalPaise)
        assertTrue(hugeSummary.horizonLabel.startsWith("until "))
    }

    @Test
    fun returnsNoDataWhenNoAccountsHaveBalance() {
        val emptySummary = buildCommittedMoneySummary(
            accounts = emptyList(),
            bills = emptyList(),
            cardBills = emptyList(),
            nowMs = nowMs,
            zoneId = zone,
        )
        assertEquals(CommittedMoneyStatus.NO_DATA, emptySummary.status)
        assertNull(emptySummary.freePaise)
        assertEquals("No account balance yet", committedMoneySubline(emptySummary))

        val unknownOnlySummary = buildCommittedMoneySummary(
            accounts = listOf(account(balancePaise = null)),
            bills = emptyList(),
            cardBills = emptyList(),
            nowMs = nowMs,
            zoneId = zone,
        )
        assertEquals(CommittedMoneyStatus.NO_DATA, unknownOnlySummary.status)
        assertNull(unknownOnlySummary.freePaise)
        assertTrue(unknownOnlySummary.isEstimate)
        assertEquals(1, unknownOnlySummary.unknownBalanceCount)
    }
}
