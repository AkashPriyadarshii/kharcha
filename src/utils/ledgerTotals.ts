export interface TotalsTransaction {
  amountPaise: number;
  isIncome: boolean;
  category: string;
  isDeleted?: boolean;
}

/**
 * Sums an already-filtered transaction list.
 * Spent = non-income, not Transfer, not deleted.
 * Income = income, not Transfer, not deleted.
 * Count is the input length (deleted/Transfer rows still counted as rows).
 */
export function computeFilteredTotals(txs: readonly TotalsTransaction[]): {
  spentPaise: number;
  incomePaise: number;
  count: number;
} {
  let spentPaise = 0;
  let incomePaise = 0;
  for (const t of txs) {
    if (t.isDeleted || t.category === 'Transfer') continue;
    if (t.isIncome) incomePaise += t.amountPaise;
    else spentPaise += t.amountPaise;
  }
  return { spentPaise, incomePaise, count: txs.length };
}
