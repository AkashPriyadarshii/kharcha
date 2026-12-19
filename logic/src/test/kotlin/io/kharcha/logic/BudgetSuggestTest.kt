package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BudgetSuggestTest {
    private val max = 9007199254740991L

    @Test fun meanOfPriorMonthsOnBoundary() {
        assertEquals(15000L, BudgetSuggest.suggestBudgetPaise(listOf(10000L, 20000L)))
        assertEquals(20000L, BudgetSuggest.suggestBudgetPaise(listOf(10000L, 20000L, 30000L)))
        assertEquals(250000L, BudgetSuggest.suggestBudgetPaise(listOf(250000L, 250000L)))
    }

    // EXCLUDED (Long API, PORTING_RULES §1): JS fractional/NaN/Infinity/string/null/undefined
    // entries and non-array input are unrepresentable; negative-filtering kept below.
    @Test fun needsAtLeast2ValidMonths() {
        assertNull(BudgetSuggest.suggestBudgetPaise(emptyList()))
        assertNull(BudgetSuggest.suggestBudgetPaise(listOf(10000L)))
        assertNull(BudgetSuggest.suggestBudgetPaise(listOf(10000L, -1L)))
    }

    @Test fun invalidEntriesFilteredValidRemainderDecides() {
        // JS also filters 1.5/NaN/Infinity/MAX+1/'10000'/null here; MAX+1 kept as Long > MAX_SAFE.
        assertEquals(15000L, BudgetSuggest.suggestBudgetPaise(listOf(10000L, -5L, max + 1, 20000L)))
    }

    @Test fun stage1MeanRoundsHalfUpBefore1000Rounding() {
        assertEquals(11000L, BudgetSuggest.suggestBudgetPaise(listOf(10499L, 10500L)))
        assertEquals(1000L, BudgetSuggest.suggestBudgetPaise(listOf(0L, 999L)))
    }

    @Test fun stage2RoundsHalfUpToNearest1000ExactAtPlusMinus1() {
        assertEquals(1000L, BudgetSuggest.suggestBudgetPaise(listOf(1499L, 1499L)))
        assertEquals(2000L, BudgetSuggest.suggestBudgetPaise(listOf(1500L, 1500L)))
        assertEquals(10000L, BudgetSuggest.suggestBudgetPaise(listOf(10499L, 10499L)))
        assertEquals(11000L, BudgetSuggest.suggestBudgetPaise(listOf(10500L, 10500L)))
        assertEquals(1000L, BudgetSuggest.suggestBudgetPaise(listOf(500L, 500L)))
    }

    @Test fun allZeroValidMonthsGiveNull() {
        assertNull(BudgetSuggest.suggestBudgetPaise(listOf(0L, 0L)))
        assertNull(BudgetSuggest.suggestBudgetPaise(listOf(0L, 0L, 0L)))
        assertEquals(5000L, BudgetSuggest.suggestBudgetPaise(listOf(0L, 10000L)))
        assertNull(BudgetSuggest.suggestBudgetPaise(listOf(0L, 499L)))
        assertNull(BudgetSuggest.suggestBudgetPaise(listOf(499L, 499L)))
    }

    @Test fun maxSafeBoundariesStayExact() {
        assertEquals(9007199254740000L, BudgetSuggest.suggestBudgetPaise(listOf(9007199254740499L, 9007199254740499L)))
        assertNull(BudgetSuggest.suggestBudgetPaise(listOf(9007199254740500L, 9007199254740500L)))
        assertNull(BudgetSuggest.suggestBudgetPaise(listOf(max, max)))
    }
}
