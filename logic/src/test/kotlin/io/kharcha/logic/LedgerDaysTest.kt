package io.kharcha.logic

import io.kharcha.logic.LedgerDayRow.Header
import io.kharcha.logic.LedgerDayRow.Tx
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 1:1 port of src/utils/ledgerDays.test.mjs (8 JS tests, 8 ported, 0 excluded).
 *
 * Test names keep the JS wording with characters that JVM method names reject
 * spelled out: `: ` -> ` - ` and `->` -> `gives`.
 *
 * Helper parity:
 *  - `new Date(2026, 0, day, hour, minute, 0).getTime()` is a local-time
 *    construction, so `LocalDateTime.of(2026, 1, day, hour, minute)`
 *    in the system zone is equivalent (month is 0-based in JS, 1-based here).
 *  - `new Date(2026, 0, day, 0, 0, 0, 0).getTime()` (local midnight) maps to
 *    `LocalDateTime.of(2026, 1, day, 0, 0)` in the system zone.
 *  - `isDeleted`/`deleted`/`paymentMethod` left undefined in JS map to null.
 *
 * Unrepresentable JS-only inputs (no JS test covers them): NaN/Infinity
 * timestampMs or amountPaise, and fractional numbers (Long maps JS safe-int
 * numbers). JS Dates outside +/-8.64e15 ms are handled by the port (Invalid
 * Date -> "NaN-NaN-NaN" key, null dateMs), documented in LedgerDays.kt.
 */
class LedgerDaysTest {
    private fun at(day: Int, hour: Int = 12, minute: Int = 0): Long =
        LocalDateTime.of(2026, 1, day, hour, minute, 0)
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun midnight(day: Int): Long =
        LocalDateTime.of(2026, 1, day, 0, 0, 0, 0)
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun tx(
        id: Long = 1L,
        timestampMs: Long = at(5, 10),
        amountPaise: Long = 10000L,
        isIncome: Boolean = false,
        category: String = "Food",
        paymentMethod: String? = null,
        isDeleted: Boolean? = null,
        deleted: Boolean? = null,
    ) = DayGroupableTransaction(
        id = id,
        timestampMs = timestampMs,
        amountPaise = amountPaise,
        isIncome = isIncome,
        category = category,
        paymentMethod = paymentMethod,
        isDeleted = isDeleted,
        deleted = deleted,
    )

    @Test
    fun `buildDayRows - empty input gives empty rows`() {
        assertEquals(emptyList<LedgerDayRow>(), buildDayRows(emptyList()))
    }

    @Test
    fun `buildDayRows - grouping order preserves input order with one header per day`() {
        val rows = buildDayRows(
            listOf(
                tx(id = 3, timestampMs = at(5, 18)),
                tx(id = 2, timestampMs = at(5, 9)),
                tx(id = 1, timestampMs = at(4, 12)),
            ),
        )
        assertEquals(
            listOf("header:${midnight(5)}", "tx:3", "tx:2", "header:${midnight(4)}", "tx:1"),
            rows.map { row ->
                when (row) {
                    is Header -> "header:${row.dateMs}"
                    is Tx -> "tx:${row.tx.id}"
                }
            },
        )
        assertEquals(Header("header:2026-01-05", midnight(5), 20000L), rows[0])
        assertEquals("header:2026-01-04", (rows[3] as Header).key)
        assertEquals(midnight(4), (rows[3] as Header).dateMs)
    }

    @Test
    fun `buildDayRows - day total sums spend only (income and Transfer excluded)`() {
        val rows = buildDayRows(
            listOf(
                tx(id = 5, timestampMs = at(5, 20), amountPaise = 10000L),
                tx(id = 4, timestampMs = at(5, 15), amountPaise = 999999L, isIncome = true, category = "Income"),
                tx(id = 3, timestampMs = at(5, 12), amountPaise = 7777L, category = "Transfer"),
                tx(id = 2, timestampMs = at(5, 9), amountPaise = 5000L),
                tx(id = 1, timestampMs = at(4, 9), amountPaise = 250000L, isIncome = true, category = "Income"),
            ),
        )
        val headers = rows.filterIsInstance<Header>()
        assertEquals(2, headers.size)
        assertEquals(15000L, headers[0].daySpendPaise)
        // A day with only income still gets a header, with zero spend.
        assertEquals(0L, headers[1].daySpendPaise)
    }

    @Test
    fun `buildDayRows - same-day multiple rows share a single header`() {
        val rows = buildDayRows(
            listOf(
                tx(id = 3, timestampMs = at(5, 23, 59)),
                tx(id = 2, timestampMs = at(5, 12)),
                tx(id = 1, timestampMs = at(5, 0, 1)),
            ),
        )
        assertEquals(1, rows.filterIsInstance<Header>().size)
        assertEquals(4, rows.size)
        assertEquals(30000L, (rows[0] as Header).daySpendPaise)
    }

    @Test
    fun `buildDayRows - non-consecutive same-day rows still share one header (first-seen order)`() {
        val rows = buildDayRows(
            listOf(
                tx(id = 3, timestampMs = at(5, 18)),
                tx(id = 2, timestampMs = at(4, 12)),
                tx(id = 1, timestampMs = at(5, 9)),
            ),
        )
        val headers = rows.filterIsInstance<Header>()
        assertEquals(2, headers.size)
        assertEquals(
            listOf<Any>("header:2026-01-05", 3L, "header:2026-01-04", 2L, 1L),
            rows.map { row -> if (row is Header) row.key else (row as Tx).tx.id },
        )
        assertEquals(20000L, headers[0].daySpendPaise)
    }

    @Test
    fun `buildDayRows - day total mirrors ledgerTotals exclusions (TRANSFER payment + deleted)`() {
        val rows = buildDayRows(
            listOf(
                tx(id = 4, timestampMs = at(5, 20), amountPaise = 10000L),
                tx(id = 3, timestampMs = at(5, 15), amountPaise = 8888L, category = "Food", paymentMethod = "TRANSFER"),
                tx(id = 2, timestampMs = at(5, 12), amountPaise = 6666L, isDeleted = true),
                tx(id = 1, timestampMs = at(5, 9), amountPaise = 5555L, deleted = true),
            ),
        )
        val headers = rows.filterIsInstance<Header>()
        assertEquals(1, headers.size)
        assertEquals(10000L, headers[0].daySpendPaise)
    }

    @Test
    fun `buildDayRows - precomputed group edges match neighbour-header derivation (M5)`() {
        val rows = buildDayRows(
            listOf(
                tx(id = 3, timestampMs = at(5, 18)),
                tx(id = 2, timestampMs = at(5, 9)),
                tx(id = 1, timestampMs = at(4, 12)),
            ),
        )
        val edges = rows.filterIsInstance<Tx>()
            .map { Triple(it.tx.id, it.isFirstInGroup, it.isLastInGroup) }
        // tx3 first+last-neighbour rules: first after header, not last (tx2 next);
        // tx2 last before next header; tx1 first after header AND last overall.
        assertEquals(
            listOf(
                Triple(3L, true, false),
                Triple(2L, false, true),
                Triple(1L, true, true),
            ),
            edges,
        )
        // Provably identical to the old renderItem derivation for every row.
        rows.forEachIndexed { i, row ->
            if (row !is Tx) return@forEachIndexed
            assertEquals(i == 0 || rows[i - 1] is Header, row.isFirstInGroup)
            assertEquals(i == rows.size - 1 || rows[i + 1] is Header, row.isLastInGroup)
        }
    }

    @Test
    fun `buildDayRows - preserves tx identity and does not mutate input`() {
        val a = tx(id = 2, timestampMs = at(5, 10))
        val b = tx(id = 1, timestampMs = at(5, 9))
        val input = listOf(a, b)
        val rows = buildDayRows(input)
        assertSame(a, (rows[1] as Tx).tx)
        assertSame(b, (rows[2] as Tx).tx)
        assertEquals(listOf(a, b), input)
    }

    @Test
    fun `buildDayRows - day spend sum saturates at Long MAX and MIN instead of wrapping`() {
        val positive = buildDayRows(
            listOf(
                tx(id = 2, timestampMs = at(5, 10), amountPaise = Long.MAX_VALUE),
                tx(id = 1, timestampMs = at(5, 9), amountPaise = 1L),
            ),
        )
        assertEquals(Long.MAX_VALUE, positive.filterIsInstance<Header>().single().daySpendPaise)

        val negative = buildDayRows(
            listOf(
                tx(id = 2, timestampMs = at(5, 10), amountPaise = Long.MIN_VALUE),
                tx(id = 1, timestampMs = at(5, 9), amountPaise = -1L),
            ),
        )
        assertEquals(Long.MIN_VALUE, negative.filterIsInstance<Header>().single().daySpendPaise)
    }
}
