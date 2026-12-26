package io.kharcha.logic

import java.math.BigInteger

enum class BudgetTrafficStatus(val wire: String) { OK("ok"), WARN("warn"), OVER("over") }

data class CategoryBudgetStatusFields(
    val spendPaise: Long,
    val limitPaise: Long,
    val pct: Long,
    val barPct: Long,
    val status: BudgetTrafficStatus,
)

data class CategoryBudgetStatus(
    val category: String,
    val spendPaise: Long,
    val limitPaise: Long,
    val pct: Long,
    val barPct: Long,
    val status: BudgetTrafficStatus,
)

/**
 * Port of `categoryBudgets.ts` with the Long-paise API. JS Math.round is
 * half-up (floor(x+0.5)); pct is computed with exact BigInteger half-up
 * division instead of float ratio*100. JS fractional/NaN inputs excluded.
 */
object CategoryBudgets {
    fun computeCategoryBudgetStatus(spendPaise: Long, limitPaise: Long): CategoryBudgetStatusFields {
        val safeSpend = maxOf(0L, spendPaise)
        if (limitPaise <= 0L) {
            return CategoryBudgetStatusFields(safeSpend, 0L, 0L, 0L, BudgetTrafficStatus.OK)
        }
        // pct = half-up(safeSpend * 100 / limit) = floor((2*spend*100 + limit) / (2*limit)).
        val spend = BigInteger.valueOf(safeSpend)
        val limit = BigInteger.valueOf(limitPaise)
        val pct = spend.multiply(BigInteger.valueOf(200L)).add(limit)
            .divide(limit.multiply(BigInteger.valueOf(2L))).toLong()
        val barPct = pct.coerceIn(0L, 100L)
        val status = when {
            pct >= 90L -> BudgetTrafficStatus.OVER
            pct >= 70L -> BudgetTrafficStatus.WARN
            else -> BudgetTrafficStatus.OK
        }
        return CategoryBudgetStatusFields(safeSpend, limitPaise, pct, barPct, status)
    }

    fun computeCategoryBudgets(
        spendByCategoryPaise: Map<String, Long>,
        limitsPaise: Map<String, Long>,
    ): List<CategoryBudgetStatus> {
        val results = mutableListOf<CategoryBudgetStatus>()
        for ((category, limitPaise) in limitsPaise) {
            if (limitPaise <= 0L) continue
            val f = computeCategoryBudgetStatus(spendByCategoryPaise[category] ?: 0L, limitPaise)
            results.add(CategoryBudgetStatus(category, f.spendPaise, f.limitPaise, f.pct, f.barPct, f.status))
        }
        results.sortWith(compareByDescending<CategoryBudgetStatus> { it.pct }.thenComparator { a, b ->
            JsCompat.localeCompare(a.category, b.category)
        })
        return results
    }
}
