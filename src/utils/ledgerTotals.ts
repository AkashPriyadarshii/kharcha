export interface TotalableTransaction {
  category: string;
  amountPaise: number;
  isIncome: boolean;
  isDeleted?: boolean;
  deleted?: boolean;
  paymentMethod?: string | null;
}

export interface FilteredTotals {
  spentPaise: number;
  incomePaise: number;
  count: number;
}

/** Money totals for an already-filtered list: Transfers and deleted rows count toward neither side. */
export function computeFilteredTotals(txs: readonly TotalableTransaction[]): FilteredTotals {
  let spentPaise = 0;
  let incomePaise = 0;
  for (const t of txs) {
    if (t.isDeleted || t.deleted) continue;
    if (t.category === 'Transfer' || t.paymentMethod === 'TRANSFER') continue;
    if (t.isIncome) incomePaise += t.amountPaise;
    else spentPaise += t.amountPaise;
  }
  return { spentPaise, incomePaise, count: txs.length };
}
