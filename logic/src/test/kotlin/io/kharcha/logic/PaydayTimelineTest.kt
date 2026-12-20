package io.kharcha.logic

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone

/**
 * Port of kharcha `src/utils/paydayTimeline.test.mjs` (13 JS tests).
 *
 * Timezone: the JS goldens build dates with local-time `new Date(...)`
 * constructors while the window end is fixed-ms arithmetic. In a DST zone
 * the JS oracle itself fails 2 of its 13 tests (interleave feed, cap), so
 * the suite is pinned to UTC (local == UTC) for determinism.
 *
 * Excluded JS cases (unrepresentable in the typed Kotlin API):
 *  - bill amountPaise 1.5, paymentsMade 1.5, totalPayments 2.5: Long/Int are
 *    always integers (Number.isSafeInteger fractional path dies).
 *  - bill cadence 'Daily': [BillCadence] has no such member.
 *  - bill nextDueMs NaN/Infinity: Long is always finite.
 *  - card statementDay 1.5/NaN: Int is always an integer.
 *  - bill/card row `'not-a-bill'`/`'not-a-card'`: element type is the row
 *    class or null, not arbitrary string.
 *  - nowMs NaN/Infinity: Long is always finite.
 *  - horizonDays NaN/1.5/'45'/Infinity fallback loop: Long cannot hold them
 *    (omitted/default 45 is still covered; unsafe Longs are covered).
 *
 * Documented collapses: JS `totalPayments` null and undefined both map to
 * Kotlin null. `paymentsMade`/`totalPayments` are Int (JS accepts safe
 * integers up to 2^53-1; values above Int range are unrepresentable).
 * Frozen-input assertions are tautological in Kotlin: data classes are
 * immutable, so they are kept only to mirror the JS assertions.
 */
class PaydayTimelineTest {
    private var previousZone: TimeZone? = null

    @Before fun pinUtc() {
        previousZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    @After fun restoreZone() {
        previousZone?.let { TimeZone.setDefault(it) }
    }

    private val dayMs = 86_400_000L

    // JS at(y, m0, day) uses 0-based months; m is 0-based here to match verbatim.
    private fun d(
        y: Int,
        m: Int,
        day: Int,
        hour: Int = 12,
        minute: Int = 0,
        second: Int = 0,
        ms: Int = 0,
    ): Long = LocalDateTime.of(y, m + 1, day, hour, minute, second, ms * 1_000_000)
        .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    // Feb 10 2026, noon local. February 2026 has 28 days.
    // Getter, not a field: @Before pins UTC before the body runs.
    private val now: Long get() = d(2026, 1, 10)

    private fun bill(
        id: Any? = "rent-1",
        merchant: String? = "Rent",
        amountPaise: Long? = 100_000L,
        cadence: BillCadence? = BillCadence.MONTHLY,
        nextDueMs: Long? = d(2026, 1, 20),
        lastPaidMs: Long? = null,
        paymentsMade: Int? = 0,
        totalPayments: Int? = null,
        active: Boolean? = true,
    ) = PaydayTimelineBillLike(
        id = id, merchant = merchant, amountPaise = amountPaise, cadence = cadence,
        nextDueMs = nextDueMs, lastPaidMs = lastPaidMs, paymentsMade = paymentsMade,
        totalPayments = totalPayments, active = active,
    )

    private fun card(
        key: Any? = "key-a",
        label: Any? = "Card A",
        statementDay: Int? = 15,
        active: Boolean? = true,
    ) = PaydayTimelineCardLike(key = key, label = label, statementDay = statementDay, active = active)

    private fun build(
        bills: List<PaydayTimelineBillLike?>? = null,
        cards: List<PaydayTimelineCardLike?>? = null,
        nowMs: Long? = now,
        horizonDays: Long? = null,
    ) = PaydayTimeline.buildPaydayTimeline(
        PaydayTimelineInput(bills = bills, cards = cards, nowMs = nowMs, horizonDays = horizonDays),
    )

    @Test fun billAndCardEventsInterleaveInOneSortedFeed() {
        val events = build(
            bills = listOf(
                bill(id = "rent-1", merchant = "Rent", nextDueMs = d(2026, 0, 20)),
                bill(
                    id = "gym-1", merchant = "Gym", amountPaise = 5_000L,
                    cadence = BillCadence.WEEKLY, nextDueMs = d(2026, 1, 12),
                ),
            ),
            cards = listOf(card()),
        )
        assertEquals(
            listOf(
                Triple(d(2026, 1, 12), "bill", "Gym"),
                Triple(d(2026, 1, 15), "card-statement", "Card A"),
                Triple(d(2026, 1, 19), "bill", "Gym"),
                Triple(d(2026, 1, 20), "bill", "Rent"),
                Triple(d(2026, 1, 26), "bill", "Gym"),
                Triple(d(2026, 2, 5), "bill", "Gym"),
                Triple(d(2026, 2, 12), "bill", "Gym"),
                Triple(d(2026, 2, 15), "card-statement", "Card A"),
                Triple(d(2026, 2, 19), "bill", "Gym"),
                Triple(d(2026, 2, 20), "bill", "Rent"),
                Triple(d(2026, 2, 26), "bill", "Gym"),
            ),
            events.map { Triple(it.dateMs, it.kind.wire, it.label) },
        )
        // Card lines carry no amount: the owed-at-close figure is unknowable.
        assertEquals(
            PaydayTimelineEvent(
                dateMs = d(2026, 1, 15), kind = PaydayTimelineKind.CARD_STATEMENT,
                label = "Card A", amountPaise = null, sourceId = "key-a",
            ),
            events[1],
        )
        assertEquals(
            PaydayTimelineEvent(
                dateMs = d(2026, 1, 12), kind = PaydayTimelineKind.BILL,
                label = "Gym", amountPaise = 5_000L, sourceId = "gym-1",
            ),
            events[0],
        )
    }

    @Test fun febClampJan31MonthlyAnchorLandsOnFeb28() {
        val events = build(bills = listOf(bill(nextDueMs = d(2026, 0, 31))))
        // Mar31 is past the default 45-day horizon (Mar27), so only Feb28 shows.
        assertEquals(listOf(d(2026, 1, 28)), events.map { it.dateMs })
    }

    @Test fun windowIsNowMsToNowMsPlusHorizonDaysBothEdges() {
        val events = build(
            bills = listOf(
                bill(id = "at-now", merchant = "AtNow", nextDueMs = now),
                bill(id = "just-after", merchant = "JustAfterNow", nextDueMs = now + 1),
                bill(id = "at-end", merchant = "AtHorizonEnd", nextDueMs = now + 10 * dayMs),
                bill(id = "past-end", merchant = "PastHorizonEnd", nextDueMs = now + 10 * dayMs + 1),
            ),
            horizonDays = 10,
        )
        assertEquals(listOf("JustAfterNow", "AtHorizonEnd"), events.map { it.label })
    }

    @Test fun endedInactiveAndInvalidBillRowsSkippedValidSiblingKept() {
        val bad = listOf(
            bill(id = "ended", merchant = "BadEnded", paymentsMade = 3, totalPayments = 3),
            bill(id = "inactive", merchant = "BadInactive", active = false),
            bill(id = "zero-amt", merchant = "BadZeroAmount", amountPaise = 0),
            bill(id = "neg-amt", merchant = "BadNegativeAmount", amountPaise = -5),
            // JS frac-amt (1.5): excluded, Long is integral.
            bill(id = "unsafe-amt", merchant = "BadUnsafeAmount", amountPaise = 1L shl 53),
            // JS daily cadence: excluded, BillCadence has no Daily.
            // JS nan-due / inf-due: excluded, Long is always finite.
            bill(id = "zero-due", merchant = "BadZeroDue", nextDueMs = 0),
            bill(id = "neg-made", merchant = "BadPaymentsMade", paymentsMade = -1),
            // JS frac-made (1.5): excluded, Int is integral.
            bill(id = "neg-total", merchant = "BadTotalPayments", totalPayments = -1),
            // JS frac-total (2.5): excluded, Int is integral.
            bill(id = 42, merchant = "BadIdType"),
            bill(id = "bad-merchant", merchant = null),
            null,
            // JS 'not-a-bill' string row: excluded, element type is BillLike?.
        )
        val events = build(bills = listOf(bill(id = "valid", merchant = "Valid")) + bad, horizonDays = 10)
        assertEquals(
            listOf(
                PaydayTimelineEvent(
                    dateMs = d(2026, 1, 20), kind = PaydayTimelineKind.BILL,
                    label = "Valid", amountPaise = 100_000L, sourceId = "valid",
                ),
            ),
            events,
        )
    }

    @Test fun cardStatementDay31ClampsToFeb28NonLeapYear() {
        val events = build(cards = listOf(card(key = "key-31", label = "Card 31", statementDay = 31)))
        assertEquals(
            listOf(
                PaydayTimelineEvent(
                    dateMs = d(2026, 1, 28), kind = PaydayTimelineKind.CARD_STATEMENT,
                    label = "Card 31", amountPaise = null, sourceId = "key-31",
                ),
            ),
            events,
        )
    }

    @Test fun nullInvalidInactiveCardsSkippedValidSiblingKept() {
        val bad = listOf(
            card(key = "null-day", label = "BadNullDay", statementDay = null),
            card(key = "undef-day", label = "BadUndefinedDay", statementDay = null),
            card(key = "zero-day", label = "BadZeroDay", statementDay = 0),
            card(key = "day-32", label = "BadDay32", statementDay = 32),
            // JS frac-day (1.5) / nan-day: excluded, Int is always an integer.
            card(key = "inactive", label = "BadInactiveCard", statementDay = 20, active = false),
            card(key = 7, label = "BadKeyType", statementDay = 20),
            card(key = "bad-label", label = 9, statementDay = 20),
            null,
            // JS 'not-a-card' string row: excluded, element type is CardLike?.
        )
        val events = build(
            cards = listOf(card(key = "valid", label = "Valid Card", statementDay = 20)) + bad,
            horizonDays = 10,
        )
        assertEquals(
            listOf(
                PaydayTimelineEvent(
                    dateMs = d(2026, 1, 20), kind = PaydayTimelineKind.CARD_STATEMENT,
                    label = "Valid Card", amountPaise = null, sourceId = "valid",
                ),
            ),
            events,
        )
    }

    @Test fun cardCloseExactlyAtNowMsExcludedNextMonthIncluded() {
        val events = build(cards = listOf(card(statementDay = 15)), nowMs = d(2026, 1, 15))
        assertEquals(listOf(d(2026, 2, 15)), events.map { it.dateMs })
    }

    @Test fun tiesBillBeforeCardStatementThenLabelAscending() {
        val sameDay = d(2026, 1, 15)
        val events = build(
            bills = listOf(
                bill(id = "b-z", merchant = "Zebra Bill", nextDueMs = sameDay),
                bill(id = "b-a", merchant = "Alpha Bill", nextDueMs = sameDay),
            ),
            cards = listOf(
                card(key = "c-z", label = "Zebra Card", statementDay = 15),
                card(key = "c-a", label = "Alpha Card", statementDay = 15),
            ),
        )
        // Ignore the Mar15 card closes (default horizon) by checking Feb15 only.
        assertEquals(
            listOf(
                Pair("bill", "Alpha Bill"),
                Pair("bill", "Zebra Bill"),
                Pair("card-statement", "Alpha Card"),
                Pair("card-statement", "Zebra Card"),
            ),
            events.filter { it.dateMs == sameDay }.map { Pair(it.kind.wire, it.label) },
        )
    }

    @Test fun horizonDaysOutOfRangeIntegersClampDefaultIs45() {
        fun atMs(days: Long): Long = now + days * dayMs

        // Clamp high: 200 -> 92. Day 92 included, day 93 excluded.
        val clampedHigh = build(
            bills = listOf(
                bill(id = "d92", merchant = "Day92", nextDueMs = atMs(92)),
                bill(id = "d93", merchant = "Day93", nextDueMs = atMs(93)),
            ),
            horizonDays = 200,
        )
        assertEquals(listOf("Day92"), clampedHigh.map { it.label })

        // Clamp low: 0 -> 1. Day 1 included, day 2 excluded.
        val clampedLow = build(
            bills = listOf(
                bill(id = "d1", merchant = "Day1", nextDueMs = atMs(1)),
                bill(id = "d2", merchant = "Day2", nextDueMs = atMs(2)),
            ),
            horizonDays = 0,
        )
        assertEquals(listOf("Day1"), clampedLow.map { it.label })

        // Unsafe integers (|v| > 2^53-1) are NOT clamped: JS Number.isSafeInteger
        // fails, so the horizon falls back to 45. Oracle golden: day 44 in, day 46 out.
        for (horizonDays in listOf(10_000_000_000_000_000L, -10_000_000_000_000_000L, 1L shl 53, -(1L shl 53))) {
            val unsafe = build(
                bills = listOf(
                    bill(id = "d44", merchant = "Day44", nextDueMs = atMs(44)),
                    bill(id = "d46", merchant = "Day46", nextDueMs = atMs(46)),
                ),
                horizonDays = horizonDays,
            )
            assertEquals(listOf("Day44"), unsafe.map { it.label })
        }

        // JS fallback loop for [NaN, 1.5, '45', Infinity] is unrepresentable
        // with Long horizonDays (see class header); default (omitted) is 45.

        // Default (omitted) is also 45.
        val byDefault = build(
            bills = listOf(
                bill(id = "d44", merchant = "Day44", nextDueMs = atMs(44)),
                bill(id = "d46", merchant = "Day46", nextDueMs = atMs(46)),
            ),
        )
        assertEquals(listOf("Day44"), byDefault.map { it.label })
    }

    @Test fun capAtMost100EventsEarliestKeptAfterSorting() {
        // 15 weekly bills anchored Feb11: 7 occurrences each inside 45 days
        // (Feb11..Mar25) = 105 events. The cap keeps the earliest 100, so the
        // last kept event is the 10th bill (label order) on the Mar25 round.
        val bills = (0 until 15).map { i ->
            bill(
                id = "w-$i",
                merchant = "Bill ${i.toString().padStart(2, '0')}",
                cadence = BillCadence.WEEKLY,
                nextDueMs = d(2026, 1, 11),
            )
        }
        val events = build(bills = bills)
        assertEquals(100, events.size)
        assertEquals(d(2026, 1, 11), events[0].dateMs)
        assertEquals(Pair(d(2026, 2, 25), "Bill 09"), Pair(events[99].dateMs, events[99].label))
        for (i in 1 until events.size) {
            assertTrue("dates non-decreasing", events[i].dateMs >= events[i - 1].dateMs)
        }
    }

    @Test fun invalidNowMsOrNonObjectInputYieldsEmptyTimeline() {
        // JS nowMs NaN / Infinity: excluded, Long is always finite.
        assertEquals(emptyList<PaydayTimelineEvent>(), build(bills = listOf(bill()), cards = listOf(card()), nowMs = null))
        assertEquals(emptyList<PaydayTimelineEvent>(), PaydayTimeline.buildPaydayTimeline(null)) // JS null
        assertEquals(emptyList<PaydayTimelineEvent>(), PaydayTimeline.buildPaydayTimeline(null)) // JS undefined
    }

    @Test fun nonArrayBillsCardsTreatedAsEmptyValidSiblingSideCounts() {
        val onlyCards = build(bills = null, cards = listOf(card()))
        assertEquals(listOf("card-statement", "card-statement"), onlyCards.map { it.kind.wire })

        val onlyBills = build(bills = listOf(bill()), cards = null, horizonDays = 10)
        assertEquals(listOf("bill"), onlyBills.map { it.kind.wire })
    }

    @Test fun frozenInputsNeverMutated() {
        // Object.freeze has no Kotlin equivalent: data classes are immutable.
        // The snapshot assertions are kept 1:1.
        val b = bill()
        val c = card()
        val billsSnapshot = b.copy()
        val cardsSnapshot = c.copy()
        val events = build(bills = listOf(b), cards = listOf(c))
        assertTrue(events.isNotEmpty())
        assertEquals(billsSnapshot, b)
        assertEquals(cardsSnapshot, c)
    }
}
