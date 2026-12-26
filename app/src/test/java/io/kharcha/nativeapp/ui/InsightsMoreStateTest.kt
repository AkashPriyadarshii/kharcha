package io.kharcha.nativeapp.ui

import io.kharcha.logic.BillCadence
import io.kharcha.logic.BalanceTxLike
import io.kharcha.logic.CardBillRow
import io.kharcha.logic.PriceChangeTxLike
import io.kharcha.logic.RhythmTx
import io.kharcha.logic.TrackedBill
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InsightsMoreStateTest {

    private val zone: ZoneId = ZoneId.systemDefault()

    private fun ms(year: Int, month: Int, day: Int, hour: Int = 10): Long =
        LocalDate.of(year, month, day).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun dateKey(ms: Long): String {
        val date = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        return "%04d-%02d-%02d".format(date.year, date.monthValue, date.dayOfMonth)
    }

    private fun sub(
        merchant: String = "Netflix",
        amountPaise: Long = 10_000L,
        cadence: BillCadence = BillCadence.MONTHLY,
        occurrences: Long = 3L,
        lastTimestampMs: Long = ms(2026, 11, 1),
        nextExpectedMs: Long = ms(2026, 12, 20),
    ) = InsightsRecurring(
        merchant = merchant,
        amountPaise = amountPaise,
        cadence = cadence,
        occurrences = occurrences,
        lastTimestampMs = lastTimestampMs,
        nextExpectedMs = nextExpectedMs,
    )

    private fun bill(
        id: String = "bill-1",
        merchant: String = "Netflix",
        amountPaise: Long = 10_000L,
        cadence: BillCadence = BillCadence.MONTHLY,
        nextDueMs: Long = ms(2026, 12, 20),
        active: Boolean = true,
    ) = TrackedBill(
        id = id,
        merchant = merchant,
        amountPaise = amountPaise,
        cadence = cadence,
        nextDueMs = nextDueMs,
        anchorMs = nextDueMs,
        lastPaidMs = null,
        paymentsMade = 0L,
        totalPayments = null,
        fundingAccountKey = null,
        active = active,
        note = null,
    )

    // ---- Recurring dismissals ----

    @Test
    fun dismissalsDecodeEmptyInputs() {
        assertEquals(emptySet<String>(), decodeRecurringDismissals(null))
        assertEquals(emptySet<String>(), decodeRecurringDismissals(""))
        assertEquals(emptySet<String>(), decodeRecurringDismissals("\u001F\u001F"))
    }

    @Test
    fun dismissalsRoundTrip() {
        val keys = setOf("Netflix-Monthly", "Spotify-5000-Weekly", "A B-Yeary")
        assertEquals(keys, decodeRecurringDismissals(encodeRecurringDismissals(keys)))
    }

    @Test
    fun visibleRecurringHidesBothKeyFormats() {
        val netflix = sub()
        val spotify = sub(merchant = "Spotify", amountPaise = 5_000L)
        val hidden = filterVisibleRecurring(
            listOf(netflix, spotify),
            setOf("Netflix-Monthly", "Spotify-5000-Monthly"),
        )
        assertTrue(hidden.isEmpty())
        assertEquals(
            listOf(netflix, spotify),
            filterVisibleRecurring(listOf(netflix, spotify), emptySet()),
        )
    }

    // ---- Payday ----

    @Test
    fun paydayObligationsDedupesMatchingSubscription() {
        val obligations = paydayObligations(
            listOf(sub(merchant = "Netflix  Ltd")),
            listOf(bill(merchant = "netflix ltd")),
        )
        assertEquals(1, obligations.bills.size)
        assertEquals("bill-1", obligations.bills.single().id)
        assertEquals(1, obligations.commitments.size)
    }

    @Test
    fun paydayObligationsKeepsDistinctAmounts() {
        val obligations = paydayObligations(
            listOf(sub(merchant = "Netflix", amountPaise = 20_000L)),
            listOf(bill(merchant = "Netflix", amountPaise = 10_000L)),
        )
        assertEquals(2, obligations.bills.size)
        assertEquals(2, obligations.commitments.size)
    }

    @Test
    fun paydayDerivedTotalNeedsAnAccountSnapshot() {
        val now = ms(2026, 12, 10)
        assertNull(paydayDerivedTotal(emptyList(), now))
        assertNull(
            paydayDerivedTotal(
                listOf(BalanceTxLike(timestampMs = now, bankName = "HDFC", accountMask = "1234")),
                now,
            ),
        )
        val withSnapshot = paydayDerivedTotal(
            listOf(
                BalanceTxLike(
                    timestampMs = now - 1_000L,
                    bankName = "HDFC",
                    accountMask = "1234",
                    balancePaise = 50_000L,
                ),
            ),
            now,
        )
        assertEquals(50_000L, withSnapshot)
    }

    @Test
    fun paydayCardIsNullWithoutProjectionOrTimeline() {
        val now = ms(2026, 12, 10)
        assertNull(
            buildPaydayCard(
                derivedTotalPaise = null,
                obligations = PaydayObligations(emptyList(), emptyList()),
                cardBills = emptyList(),
                nowMs = now,
                stealth = false,
            ),
        )
    }

    @Test
    fun paydayCardProjectsWithoutBills() {
        val now = ms(2026, 12, 10)
        val card = buildPaydayCard(
            derivedTotalPaise = 100_000L,
            obligations = PaydayObligations(emptyList(), emptyList()),
            cardBills = emptyList(),
            nowMs = now,
            stealth = false,
        )
        assertNotNull(card)
        assertEquals("Month-end projection", card!!.title)
        assertEquals("₹1,000", card.projectedLabel)
        assertEquals("No bills due before month-end", card.subline)
        assertTrue(card.rows.isEmpty())
    }

    @Test
    fun paydayCardMasksAmountsWhenStealth() {
        val now = ms(2026, 12, 10)
        val card = buildPaydayCard(
            derivedTotalPaise = 100_000L,
            obligations = PaydayObligations(emptyList(), emptyList()),
            cardBills = emptyList(),
            nowMs = now,
            stealth = true,
        )
        assertEquals(INSIGHTS_STEALTH_MASK, card!!.projectedLabel)
    }

    @Test
    fun paydayCardSubtractsDatedBills() {
        val now = ms(2026, 12, 10)
        val obligations = paydayObligations(emptyList(), listOf(bill(nextDueMs = ms(2026, 12, 20))))
        val card = buildPaydayCard(
            derivedTotalPaise = 100_000L,
            obligations = obligations,
            cardBills = emptyList(),
            nowMs = now,
            stealth = false,
        )
        assertNotNull(card)
        assertTrue(card!!.subline!!.startsWith("after ₹100 bills due (1 payment)"))
        assertTrue(card.rows.isNotEmpty())
        assertTrue(card.rows.first().label == "Netflix")
    }

    @Test
    fun paydayTimelineOrdersByDateAndOverflows() {
        val now = ms(2026, 12, 10)
        val bills = (1..8).map { i ->
            bill(id = "bill-$i", merchant = "Shop $i", nextDueMs = now + i * 86_400_000L)
        }
        val card = buildPaydayCard(
            derivedTotalPaise = null,
            obligations = paydayObligations(emptyList(), bills),
            cardBills = emptyList(),
            nowMs = now,
            stealth = false,
        )
        assertNotNull(card)
        assertEquals(PAYDAY_TIMELINE_PREVIEW_COUNT, card!!.rows.size)
        assertTrue(card.overflow > 0)
        card.rows.zipWithNext().forEach { (a, b) -> assertTrue(a.dateMs <= b.dateMs) }
    }

    @Test
    fun paydayCardBillsJoinTheTimeline() {
        val now = ms(2026, 12, 10)
        val card = buildPaydayCard(
            derivedTotalPaise = null,
            obligations = PaydayObligations(emptyList(), emptyList()),
            cardBills = listOf(
                CardBillRow(
                    id = 1L,
                    sender = "HDFC",
                    bankName = "HDFC Bank",
                    accountMask = "1234",
                    totalDuePaise = 25_000L,
                    minDuePaise = 2_000L,
                    dueMs = now + 5 * 86_400_000L,
                    receivedMs = now - 86_400_000L,
                ),
            ),
            nowMs = now,
            stealth = false,
        )
        assertNotNull(card)
        assertEquals("Upcoming bills & statements", card!!.title)
        assertNull(card.projectedLabel)
        assertEquals(1, card.rows.size)
        assertEquals("HDFC Bank ••1234", card.rows.single().label)
        assertEquals("₹250 due", card.rows.single().amountLabel)
    }

    // ---- Heatmap ----

    @Test
    fun heatmapEmptySpendStillHasThirtyCells() {
        val now = ms(2026, 12, 10)
        val card = buildHeatmapCard(emptyList<RhythmTx>(), now)
        assertEquals(7, card.rows.size)
        assertTrue(card.weekCount in 5..6)
        card.rows.forEach { row ->
            assertEquals(card.weekCount, row.cells.size)
            assertTrue(row.cells.all { it == null || it.level == 0 })
        }
        assertEquals("• stable 7d vs prior 7d", card.trendLabel)
    }

    @Test
    fun heatmapMapsIntensityThresholds() {
        val now = ms(2026, 12, 10)
        val yesterday = now - 86_400_000L
        val card = buildHeatmapCard(
            listOf(
                RhythmTx(timestampMs = yesterday, amountPaise = 1_000L, isIncome = false),
                RhythmTx(timestampMs = now, amountPaise = 500L, isIncome = false),
            ),
            now,
        )
        val days = card.rows.flatMap { it.cells }.filterNotNull().associateBy { it.dateKey }
        assertEquals(4, days.getValue(dateKey(yesterday)).level)
        assertEquals(2, days.getValue(dateKey(now)).level)
    }

    @Test
    fun heatmapPlacesDayInItsWeekdayRow() {
        val now = ms(2026, 12, 10)
        val card = buildHeatmapCard(
            listOf(RhythmTx(timestampMs = now, amountPaise = 1_000L, isIncome = false)),
            now,
        )
        val weekdayIndex = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().dayOfWeek.value - 1
        val row = card.rows[weekdayIndex]
        assertTrue(row.cells.filterNotNull().any { it.dateKey == dateKey(now) })
        card.rows.filterIndexed { index, _ -> index != weekdayIndex }.forEach { other ->
            assertTrue(other.cells.filterNotNull().none { it.dateKey == dateKey(now) })
        }
    }

    // ---- Recurring section ----

    @Test
    fun recurringSectionEmptyState() {
        val section = buildRecurringSection(emptyList(), ms(2026, 12, 10), emptyList(), emptySet(), stealth = false)
        assertEquals("0 active", section.countLabel)
        assertTrue(section.rows.isEmpty())
    }

    @Test
    fun recurringSectionBuildsHeaderAndRows() {
        val section = buildRecurringSection(
            subs = listOf(sub()),
            nowMs = ms(2026, 12, 10),
            txs = emptyList(),
            dismissedKeys = emptySet(),
            stealth = false,
        )
        assertTrue(section.countLabel.startsWith("1 active · "))
        assertTrue(section.countLabel.endsWith("/mo"))
        val row = section.rows.single()
        assertEquals("Netflix", row.merchant)
        assertEquals("Netflix-Monthly", row.dismissKey)
        assertTrue(row.detail.startsWith("Monthly · 3 charges · Next "))
        assertEquals("₹100", row.amountLabel)
        assertNull(row.priceChangeLabel)
    }

    @Test
    fun recurringSectionMasksAmounts() {
        val section = buildRecurringSection(
            subs = listOf(sub()),
            nowMs = ms(2026, 12, 10),
            txs = emptyList(),
            dismissedKeys = emptySet(),
            stealth = true,
        )
        assertEquals(INSIGHTS_STEALTH_MASK, section.rows.single().amountLabel)
        assertTrue(section.countLabel.contains(INSIGHTS_STEALTH_MASK))
    }

    @Test
    fun recurringSectionFlagsPriceChanges() {
        val now = ms(2026, 12, 10)
        val txs = listOf(
            PriceChangeTxLike("Netflix", 10_000L, false, now - 2 * 86_400_000L),
            PriceChangeTxLike("Netflix", 12_000L, false, now - 86_400_000L),
        )
        val section = buildRecurringSection(listOf(sub()), now, txs, emptySet(), stealth = false)
        val label = section.rows.single().priceChangeLabel
        assertNotNull(label)
        assertTrue(label!!.startsWith("Recent charges changed "))

        val masked = buildRecurringSection(listOf(sub()), now, txs, emptySet(), stealth = true)
        assertEquals(
            "Recent charges changed $INSIGHTS_STEALTH_MASK → $INSIGHTS_STEALTH_MASK",
            masked.rows.single().priceChangeLabel,
        )
    }

    @Test
    fun recurringSectionHonoursDismissals() {
        val section = buildRecurringSection(
            subs = listOf(sub()),
            nowMs = ms(2026, 12, 10),
            txs = emptyList(),
            dismissedKeys = setOf("Netflix-Monthly"),
            stealth = false,
        )
        assertEquals("0 active", section.countLabel)
        assertTrue(section.rows.isEmpty())
    }

    // ---- Reminders ----

    @Test
    fun reminderStatusLabels() {
        assertEquals("On — bills and card dues", billReminderStatusLabel(optIn = true, denied = false))
        assertEquals(
            "Reminders off — due dates still shown in app",
            billReminderStatusLabel(optIn = false, denied = true),
        )
        assertEquals(
            "Off — due dates still shown in app",
            billReminderStatusLabel(optIn = false, denied = false),
        )
    }
}
