package io.kharcha.nativeapp.ui

import io.kharcha.logic.BillCadence
import io.kharcha.logic.PriceChangeTxLike
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecurringStateTest {

    private val zone: ZoneId = ZoneId.systemDefault()

    private fun ms(year: Int, month: Int, day: Int, hour: Int = 10): Long =
        LocalDate.of(year, month, day).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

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

    // ---- Labels ----

    @Test
    fun cadenceLabelsMapEveryCadence() {
        assertEquals("Weekly", cadenceLabel(BillCadence.WEEKLY))
        assertEquals("Monthly", cadenceLabel(BillCadence.MONTHLY))
        assertEquals("Yearly", cadenceLabel(BillCadence.YEARLY))
    }

    @Test
    fun nextDateLabelCoversUnknownOverdueAndUpcoming() {
        val now = ms(2026, 12, 10)
        assertEquals("Next date unknown", nextDateLabel(0L, now, zone))
        assertEquals("Was due 5 Dec", nextDateLabel(ms(2026, 12, 5), now, zone))
        assertEquals("Due today", nextDateLabel(ms(2026, 12, 10, hour = 23), now, zone))
        assertEquals("Due tomorrow", nextDateLabel(ms(2026, 12, 11), now, zone))
        assertEquals("Due in 5 days", nextDateLabel(ms(2026, 12, 15), now, zone))
        assertEquals("Due in 14 days", nextDateLabel(ms(2026, 12, 24), now, zone))
        assertEquals("Next 30 Dec", nextDateLabel(ms(2026, 12, 30), now, zone))
    }

    // ---- Grouping and sorting ----

    @Test
    fun groupsSplitActiveAndDismissed() {
        val netflix = sub()
        val spotify = sub(merchant = "Spotify", amountPaise = 5_000L)
        val groups = buildRecurringGroups(
            subs = listOf(netflix, spotify),
            nowMs = ms(2026, 12, 10),
            txs = emptyList(),
            dismissedKeys = setOf("Netflix-Monthly"),
        )
        assertEquals(listOf("Spotify"), groups.active.map { it.merchant })
        assertEquals(listOf("Netflix"), groups.dismissed.map { it.merchant })
        assertEquals("Netflix-Monthly", groups.dismissed.single().dismissKey)
    }

    @Test
    fun legacyDismissalKeyStillHidesSeries() {
        val groups = buildRecurringGroups(
            subs = listOf(sub()),
            nowMs = ms(2026, 12, 10),
            txs = emptyList(),
            dismissedKeys = setOf("Netflix-10000-Monthly"),
        )
        assertTrue(groups.active.isEmpty())
        assertEquals(1, groups.dismissed.size)
    }

    @Test
    fun groupsSortActiveByNextDateThenMerchant() {
        val late = sub(merchant = "Zeta", nextExpectedMs = ms(2026, 12, 25))
        val early = sub(merchant = "Beta", nextExpectedMs = ms(2026, 12, 12))
        val sameDayA = sub(merchant = "Alpha", nextExpectedMs = ms(2026, 12, 12))
        val groups = buildRecurringGroups(
            subs = listOf(late, early, sameDayA),
            nowMs = ms(2026, 12, 10),
            txs = emptyList(),
            dismissedKeys = emptySet(),
        )
        assertEquals(listOf("Alpha", "Beta", "Zeta"), groups.active.map { it.merchant })
    }

    @Test
    fun groupsAttachPriceChangesByMerchant() {
        val now = ms(2026, 12, 10)
        val txs = listOf(
            PriceChangeTxLike("  netflix ", 10_000L, false, now - 2 * 86_400_000L),
            PriceChangeTxLike("NETFLIX", 12_000L, false, now - 86_400_000L),
        )
        val groups = buildRecurringGroups(
            subs = listOf(sub()),
            nowMs = now,
            txs = txs,
            dismissedKeys = emptySet(),
        )
        val change = groups.active.single().priceChange
        assertNotNull(change)
        assertEquals(10_000L, change!!.previousPaise)
        assertEquals(12_000L, change.latestPaise)
    }

    @Test
    fun groupsLeavePriceChangeNullWithoutDrift() {
        val now = ms(2026, 12, 10)
        val txs = listOf(
            PriceChangeTxLike("Netflix", 10_000L, false, now - 2 * 86_400_000L),
            PriceChangeTxLike("Netflix", 10_100L, false, now - 86_400_000L),
        )
        val groups = buildRecurringGroups(
            subs = listOf(sub()),
            nowMs = now,
            txs = txs,
            dismissedKeys = emptySet(),
        )
        assertNull(groups.active.single().priceChange)
    }

    @Test
    fun groupsSumMonthlyEquivalentOfActiveOnly() {
        val netflix = sub(amountPaise = 10_000L)
        val spotify = sub(merchant = "Spotify", amountPaise = 5_000L)
        val both = buildRecurringGroups(
            subs = listOf(netflix, spotify),
            nowMs = ms(2026, 12, 10),
            txs = emptyList(),
            dismissedKeys = emptySet(),
        )
        assertEquals(15_000L, both.monthlyEquivalentPaise)

        val oneDismissed = buildRecurringGroups(
            subs = listOf(netflix, spotify),
            nowMs = ms(2026, 12, 10),
            txs = emptyList(),
            dismissedKeys = setOf("Netflix-Monthly"),
        )
        assertEquals(5_000L, oneDismissed.monthlyEquivalentPaise)
    }

    @Test
    fun groupsEmptyInputs() {
        val groups = buildRecurringGroups(
            subs = emptyList(),
            nowMs = ms(2026, 12, 10),
            txs = emptyList(),
            dismissedKeys = emptySet(),
        )
        assertTrue(groups.active.isEmpty())
        assertTrue(groups.dismissed.isEmpty())
        assertEquals(0L, groups.monthlyEquivalentPaise)
    }

    // ---- Restore ----

    @Test
    fun restoreClearsBothKeyFormats() {
        val target = sub()
        assertEquals(
            setOf("Netflix-Monthly", "Netflix-10000-Monthly"),
            recurringRestoreKeys(target),
        )
        val keys = setOf("Netflix-Monthly", "Netflix-10000-Monthly", "Spotify-5000-Weekly")
        assertEquals(
            setOf("Spotify-5000-Weekly"),
            withoutRecurringDismissal(keys, target),
        )
    }
}
