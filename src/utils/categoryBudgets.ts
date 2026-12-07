export type BudgetTrafficStatus = 'ok' | 'warn' | 'over';

export interface CategoryBudgetStatus {
  category: string;
  spendPaise: number;
  limitPaise: number;
  pct: number;
  barPct: number;
  status: BudgetTrafficStatus;
}

/**
 * Compute percentage, clamped bar percentage, and traffic-light status
 * ('ok' < 70%, 'warn' >= 70% and < 90%, 'over' >= 90%) for a single category.
 */
export function computeCategoryBudgetStatus(
  spendPaise: number,
  limitPaise: number,
): Omit<CategoryBudgetStatus, 'category'> {
  const safeSpend = Number.isFinite(spendPaise) ? Math.max(0, Math.round(spendPaise)) : 0;
  if (!Number.isFinite(limitPaise) || limitPaise <= 0) {
    return {
      spendPaise: safeSpend,
      limitPaise: 0,
      pct: 0,
      barPct: 0,
      status: 'ok',
    };
  }

  const safeLimit = Math.round(limitPaise);
  const ratio = safeSpend / safeLimit;
  const pct = Math.round(ratio * 100);
  const barPct = Math.min(100, Math.max(0, pct));

  let status: BudgetTrafficStatus = 'ok';
  if (pct >= 90) {
    status = 'over';
  } else if (pct >= 70) {
    status = 'warn';
  }

  return {
    spendPaise: safeSpend,
    limitPaise: safeLimit,
    pct,
    barPct,
    status,
  };
}

/**
 * Compute budget status for all categories with a positive configured limit,
 * sorted by percentage descending (then category name ascending).
 */
export function computeCategoryBudgets(
  spendByCategoryPaise: Record<string, number>,
  limitsPaise: Record<string, number>,
): CategoryBudgetStatus[] {
  const results: CategoryBudgetStatus[] = [];
  for (const [category, limitPaise] of Object.entries(limitsPaise)) {
    if (!Number.isFinite(limitPaise) || limitPaise <= 0) continue;
    const spendPaise = spendByCategoryPaise[category] ?? 0;
    results.push({
      category,
      ...computeCategoryBudgetStatus(spendPaise, limitPaise),
    });
  }
  results.sort((a, b) => b.pct - a.pct || a.category.localeCompare(b.category));
  return results;
}
