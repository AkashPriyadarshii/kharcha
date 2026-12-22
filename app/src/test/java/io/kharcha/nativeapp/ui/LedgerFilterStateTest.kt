package io.kharcha.nativeapp.ui

import io.kharcha.logic.FilterableTransaction
import io.kharcha.logic.LedgerDayRow
import io.kharcha.logic.LedgerFilterId
import io.kharcha.logic.LedgerSortKey
import java.net.URLDecoder
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LedgerFilterStateTest {

    private fun tx(
        id: Long,
        timestampMs: Long? = 1_700_000_000_000L,
        amountPaise: Long = 10_000L,
        isIncome: Boolean = false,
        category: String = "Food",
        paymentMethod: String? = "UPI",
        isDeleted: Boolean = false,
        merchant: String = "Merchant $id",
        note: String? = null,
        upiRef: String? = null,
    ) = FilterableTransaction(
        id = id,
        merchant = merchant,
        category = category,
        amountPaise = amountPaise,
        isIncome = isIncome,
        paymentMethod = paymentMethod,
        isDeleted = isDeleted,
        timestampMs = timestampMs,
        note = note,
        upiRef = upiRef,
    )

    private fun localNoonMs(date: LocalDate): Long =
        date.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test
    fun `review param selects the review chip`() {
        assertEquals(LedgerFilterId.REVIEW, parseInitialLedgerFilter("review").filter)
    }

    @Test
    fun `absent or unknown params fall back to all`() {
        assertEquals(LedgerFilterId.ALL, parseInitialLedgerFilter(null).filter)
        assertEquals(LedgerFilterId.ALL, parseInitialLedgerFilter("").filter)
        assertEquals(LedgerFilterId.ALL, parseInitialLedgerFilter("debit").filter)
        // JS params are lowercase ids; "REVIEW" is not a match.
        assertEquals(LedgerFilterId.ALL, parseInitialLedgerFilter("REVIEW").filter)
    }

    @Test
    fun `chip query and category combine in one parsed filter`() {
        val parsed = parseInitialLedgerFilter("review", "  Swiggy  ", " Food ")
        assertEquals(LedgerFilterId.REVIEW, parsed.filter)
        assertEquals("Swiggy", parsed.query)
        assertEquals("Food", parsed.category)
    }

    @Test
    fun `query and category alone keep the all chip`() {
        val merchant = parseInitialLedgerFilter(null, "Uber")
        assertEquals(LedgerFilterId.ALL, merchant.filter)
        assertEquals("Uber", merchant.query)
        assertEquals(null, merchant.category)

        val category = parseInitialLedgerFilter(null, null, "Travel")
        assertEquals(LedgerFilterId.ALL, category.filter)
        assertEquals("", category.query)
        assertEquals("Travel", category.category)
    }

    @Test
    fun `no params yield the neutral filter`() {
        assertEquals(LedgerInitialFilter(), parseInitialLedgerFilter(null))
    }

    @Test
    fun `blank and junk param values are ignored`() {
        val parsed = parseInitialLedgerFilter("nonsense", "   ", "  ")
        assertEquals(LedgerFilterId.ALL, parsed.filter)
        assertEquals("", parsed.query)
        assertEquals(null, parsed.category)
    }

    @Test
    fun `route arg encoding round-trips through percent decoding`() {
        val samples = listOf(
            "Swiggy Inc",
            "Food & Drink",
            "50% off",
            "a+b",
            "café",
            "UPI/Ref#1?x=2",
        )
        for (value in samples) {
            assertEquals(value, URLDecoder.decode(encodeLedgerRouteArg(value), "UTF-8"))
        }
        // Space is %20, not '+': Navigation's Uri.decode leaves '+' literal.
        assertEquals("Swiggy%20Inc", encodeLedgerRouteArg("Swiggy Inc"))
        assertEquals("", encodeLedgerRouteArg(null))
        assertEquals("", encodeLedgerRouteArg(""))
    }

    @Test
    fun `chips mirror the js filter order and labels`() {
        assertEquals(
            listOf("All", "Debits", "Income", "Transfers", "RuPay CC", "UPI Lite", "Review", "Unsorted"),
            LedgerFilterChips.map { it.label },
        )
        assertEquals(
            listOf(
                LedgerFilterId.ALL,
                LedgerFilterId.DEBIT,
                LedgerFilterId.INCOME,
                LedgerFilterId.TRANSFER,
                LedgerFilterId.RUPAY,
                LedgerFilterId.LITE,
                LedgerFilterId.REVIEW,
                LedgerFilterId.UNSORTED,
            ),
            LedgerFilterChips.map { it.id },
        )
    }

    @Test
    fun `sort order mirrors the js sort order`() {
        assertEquals(
            listOf(
                LedgerSortKey.NEWEST,
                LedgerSortKey.OLDEST,
                LedgerSortKey.AMOUNT_DESC,
                LedgerSortKey.AMOUNT_ASC,
                LedgerSortKey.NAME,
            ),
            LedgerSortOrder,
        )
    }

    @Test
    fun `sort labels mirror the js labels`() {
        assertEquals("Newest", ledgerSortLabel(LedgerSortKey.NEWEST))
        assertEquals("Oldest", ledgerSortLabel(LedgerSortKey.OLDEST))
        assertEquals("Amount ↓", ledgerSortLabel(LedgerSortKey.AMOUNT_DESC))
        assertEquals("Amount ↑", ledgerSortLabel(LedgerSortKey.AMOUNT_ASC))
        assertEquals("Name A–Z", ledgerSortLabel(LedgerSortKey.NAME))
    }

    @Test
    fun `count label pluralizes like the js screen`() {
        assertEquals("0 transactions", ledgerCountLabel(0))
        assertEquals("1 transaction", ledgerCountLabel(1))
        assertEquals("2 transactions", ledgerCountLabel(2))
    }

    @Test
    fun `active filters track query chip and category`() {
        assertFalse(hasActiveLedgerFilters("", LedgerFilterId.ALL))
        assertFalse(hasActiveLedgerFilters("   ", LedgerFilterId.ALL))
        assertFalse(hasActiveLedgerFilters("", LedgerFilterId.ALL, "  "))
        assertTrue(hasActiveLedgerFilters("swiggy", LedgerFilterId.ALL))
        assertTrue(hasActiveLedgerFilters("", LedgerFilterId.REVIEW))
        assertTrue(hasActiveLedgerFilters("", LedgerFilterId.ALL, "Food"))
    }

    @Test
    fun `selection toggles add and remove ids`() {
        assertEquals(setOf(1L), toggleLedgerSelection(emptySet(), 1L))
        assertEquals(setOf(1L, 2L), toggleLedgerSelection(setOf(1L), 2L))
        assertEquals(setOf(2L), toggleLedgerSelection(setOf(1L, 2L), 1L))
        assertEquals(emptySet<Long>(), toggleLedgerSelection(setOf(1L), 1L))
    }

    @Test
    fun `select all covers exactly the filtered set`() {
        val visible = listOf(tx(3), tx(1), tx(2))
        assertEquals(setOf(3L, 1L, 2L), selectAllFiltered(visible))
        assertEquals(emptySet<Long>(), selectAllFiltered(emptyList()))
        assertTrue(isAllFilteredSelected(setOf(1L, 2L), listOf(tx(1), tx(2))))
        assertFalse(isAllFilteredSelected(setOf(1L), listOf(tx(1), tx(2))))
        // An empty filtered set is never "all selected" (select-all stays off).
        assertFalse(isAllFilteredSelected(emptySet(), emptyList()))
    }

    @Test
    fun `selection reconcile prunes hidden rows and keeps the same set when unchanged`() {
        val visible = listOf(tx(2), tx(3))
        assertEquals(setOf(2L, 3L), reconcileLedgerSelection(setOf(1L, 2L, 3L), visible))
        val unchanged = linkedSetOf(2L, 3L)
        // Ported reconcile returns the input instance when nothing was pruned.
        assertSame(unchanged, reconcileLedgerSelection(unchanged, visible))
        // Empty selection short-circuits to the same empty instance.
        val empty = emptySet<Long>()
        assertSame(empty, reconcileLedgerSelection(empty, visible))
    }

    @Test
    fun `filtered totals exclude transfers and deleted rows`() {
        val totals = ledgerFilteredTotals(
            listOf(
                tx(1, amountPaise = 10_000, isIncome = false),
                tx(2, amountPaise = 50_000, isIncome = true, category = "Income"),
                tx(3, amountPaise = 7_000, category = "Transfer"),
                tx(4, amountPaise = 3_000, isDeleted = true),
            ),
        )
        assertEquals(10_000L, totals.spentPaise)
        assertEquals(50_000L, totals.incomePaise)
        assertEquals(4, totals.count)
    }

    @Test
    fun `totals label shows spend income and net and masks under stealth`() {
        val totals = ledgerFilteredTotals(
            listOf(
                tx(1, amountPaise = 10_000, isIncome = false),
                tx(2, amountPaise = 50_000, isIncome = true, category = "Income"),
            ),
        )
        assertEquals("Spent ₹100 · Income +₹500 · Net +₹400", ledgerTotalsLabel(totals, stealth = false))
        assertEquals("Spent •••• · Income +•••• · Net ••••", ledgerTotalsLabel(totals, stealth = true))
    }

    @Test
    fun `newest sort groups by local day with header keys and group edges`() {
        val day1 = LocalDate.of(2026, 3, 4)
        val day2 = LocalDate.of(2026, 3, 5)
        val rows = ledgerDayRows(
            listOf(
                tx(1, localNoonMs(day2), amountPaise = 1_000),
                tx(2, localNoonMs(day2), amountPaise = 2_000),
                tx(3, localNoonMs(day1), amountPaise = 3_000),
            ),
            LedgerSortKey.NEWEST,
        )
        val headers = rows.filterIsInstance<LedgerDayRow.Header>()
        assertEquals(listOf("header:2026-03-05", "header:2026-03-04"), headers.map { it.key })
        assertEquals(listOf(3_000L, 3_000L), headers.map { it.daySpendPaise })
        val txs = rows.filterIsInstance<LedgerDayRow.Tx>()
        assertEquals(listOf(1L, 2L, 3L), txs.map { it.tx.id })
        assertTrue(txs[0].isFirstInGroup)
        assertFalse(txs[0].isLastInGroup)
        assertFalse(txs[1].isFirstInGroup)
        assertTrue(txs[1].isLastInGroup)
        assertTrue(txs[2].isFirstInGroup)
        assertTrue(txs[2].isLastInGroup)
    }

    @Test
    fun `non-newest sorts stay flat with list edges`() {
        val rows = ledgerDayRows(listOf(tx(1), tx(2), tx(3)), LedgerSortKey.OLDEST)
        assertTrue(rows.all { it is LedgerDayRow.Tx })
        val txs = rows.filterIsInstance<LedgerDayRow.Tx>()
        assertTrue(txs.first().isFirstInGroup)
        assertTrue(txs.last().isLastInGroup)
        assertFalse(txs[1].isFirstInGroup)
        assertFalse(txs[1].isLastInGroup)
    }

    @Test
    fun `csv rows carry the export fields and fall back a missing timestamp`() {
        val rows = ledgerCsvRows(
            listOf(
                tx(
                    7,
                    timestampMs = null,
                    amountPaise = 12_345,
                    merchant = "Swiggy, Inc",
                    note = "lunch",
                    upiRef = "ref-1",
                ),
            ),
        )
        val row = rows.single()
        assertEquals(7L, row.id)
        assertEquals(0L, row.timestampMs)
        assertEquals("Swiggy, Inc", row.merchant)
        assertEquals(12_345L, row.amountPaise)
        assertEquals("UPI", row.paymentMethod)
        assertEquals("ref-1", row.upiRef)
        assertEquals("lunch", row.note)
    }

    @Test
    fun `csv text has the js header and one escaped row per transaction`() {
        val csv = ledgerCsv(
            listOf(
                tx(
                    1,
                    timestampMs = 1_700_000_000_000L,
                    amountPaise = 12_345,
                    merchant = "Swiggy, Inc",
                    note = "lunch \"set\"",
                    upiRef = "ref-1",
                ),
            ),
        )
        val lines = csv.split('\n')
        assertEquals("id,date,merchant,category,type,amount_inr,payment_method,upi_ref,note", lines[0])
        assertEquals(2, lines.size)
        assertEquals(
            "1,2023-11-14T22:13:20.000Z,\"Swiggy, Inc\",\"Food\",debit,123.45,UPI,ref-1,\"lunch \"\"set\"\"\"",
            lines[1],
        )
        // Empty list still emits the header only.
        assertEquals("id,date,merchant,category,type,amount_inr,payment_method,upi_ref,note", ledgerCsv(emptyList()))
    }

    @Test
    fun `batch delete message reports honest counts`() {
        assertEquals("Deleted 2 transactions.", batchDeleteMessage(BatchDeleteResult(2, 0)))
        assertEquals("Deleted 1 transaction.", batchDeleteMessage(BatchDeleteResult(1, 0)))
        assertEquals("Deleted 2 · 1 failed.", batchDeleteMessage(BatchDeleteResult(2, 1)))
        assertEquals("Couldn't delete 3 transactions.", batchDeleteMessage(BatchDeleteResult(0, 3)))
        assertEquals("No transactions deleted.", batchDeleteMessage(BatchDeleteResult(0, 0)))
    }
}
