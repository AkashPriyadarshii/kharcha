package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Test

class CategoryBudgetsTest {

    // JS tests use the same integer inputs through the Double API; fractional
    // rounding cases are EXCLUDED under the Long-paise API (PORTING_RULES §1).
    @Test fun statusThresholdsOkWarnOver() {
        assertEquals(BudgetTrafficStatus.OK, CategoryBudgets.computeCategoryBudgetStatus(50_000L, 100_000L).status)
        assertEquals(50L, CategoryBudgets.computeCategoryBudgetStatus(50_000L, 100_000L).pct)
        assertEquals(BudgetTrafficStatus.WARN, CategoryBudgets.computeCategoryBudgetStatus(70_000L, 100_000L).status)
        assertEquals(70L, CategoryBudgets.computeCategoryBudgetStatus(70_000L, 100_000L).pct)
        assertEquals(BudgetTrafficStatus.WARN, CategoryBudgets.computeCategoryBudgetStatus(89_000L, 100_000L).status)
        assertEquals(89L, CategoryBudgets.computeCategoryBudgetStatus(89_000L, 100_000L).pct)
        assertEquals(BudgetTrafficStatus.OVER, CategoryBudgets.computeCategoryBudgetStatus(90_000L, 100_000L).status)
        assertEquals(90L, CategoryBudgets.computeCategoryBudgetStatus(90_000L, 100_000L).pct)
        val over = CategoryBudgets.computeCategoryBudgetStatus(120_000L, 100_000L)
        assertEquals(BudgetTrafficStatus.OVER, over.status)
        assertEquals(120L, over.pct)
        assertEquals(100L, over.barPct)
    }

    @Test fun handlesZeroOrNegativeLimitSafely() {
        val res = CategoryBudgets.computeCategoryBudgetStatus(50_000L, 0L)
        assertEquals(BudgetTrafficStatus.OK, res.status)
        assertEquals(0L, res.pct)
        assertEquals(0L, res.barPct)
        assertEquals(0L, res.limitPaise)
    }

    @Test fun computesEntriesSortedByPctDesc() {
        val items = CategoryBudgets.computeCategoryBudgets(
            mapOf("Food" to 95_000L, "Transport" to 40_000L, "Shopping" to 75_000L),
            mapOf("Food" to 100_000L, "Transport" to 100_000L, "Shopping" to 100_000L, "Bills" to 50_000L),
        )
        assertEquals(4, items.size)
        assertEquals(
            listOf(
                Triple("Food", BudgetTrafficStatus.OVER, 95L),
                Triple("Shopping", BudgetTrafficStatus.WARN, 75L),
                Triple("Transport", BudgetTrafficStatus.OK, 40L),
                Triple("Bills", BudgetTrafficStatus.OK, 0L),
            ),
            items.map { Triple(it.category, it.status, it.pct) },
        )
    }
}
