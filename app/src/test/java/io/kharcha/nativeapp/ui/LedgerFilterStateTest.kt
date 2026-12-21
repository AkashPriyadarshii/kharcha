package io.kharcha.nativeapp.ui

import io.kharcha.logic.LedgerFilterId
import io.kharcha.logic.LedgerSortKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LedgerFilterStateTest {

    @Test
    fun `review param selects the review chip`() {
        assertEquals(LedgerFilterId.REVIEW, parseInitialLedgerFilter("review"))
    }

    @Test
    fun `absent or unknown params fall back to all`() {
        assertEquals(LedgerFilterId.ALL, parseInitialLedgerFilter(null))
        assertEquals(LedgerFilterId.ALL, parseInitialLedgerFilter(""))
        assertEquals(LedgerFilterId.ALL, parseInitialLedgerFilter("debit"))
        // JS params are lowercase ids; "REVIEW" is not a match.
        assertEquals(LedgerFilterId.ALL, parseInitialLedgerFilter("REVIEW"))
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
    fun `active filters track query and chip`() {
        assertFalse(hasActiveLedgerFilters("", LedgerFilterId.ALL))
        assertFalse(hasActiveLedgerFilters("   ", LedgerFilterId.ALL))
        assertTrue(hasActiveLedgerFilters("swiggy", LedgerFilterId.ALL))
        assertTrue(hasActiveLedgerFilters("", LedgerFilterId.REVIEW))
    }
}
