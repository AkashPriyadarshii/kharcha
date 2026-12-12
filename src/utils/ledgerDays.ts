/**
 * Day-grouped rows for the ledger list, newest-first.
 *
 * Input order is preserved exactly (the caller sorts timestamp-desc before
 * grouping); this util never re-sorts. A header row is emitted at the first
 * transaction seen for each local calendar day, carrying that day's spend
 * total precomputed over the whole input, so same-day transactions share a
 * single header even if a later sort ever interleaves them.
 *
 * daySpendPaise sums only spend, mirroring computeFilteredTotals
 * exclusions exactly: deleted rows, income, category 'Transfer', and
 * paymentMethod 'TRANSFER' never count. Excluded rows still appear as tx
 * rows under the header; they just do not count toward the day total.
 */

export interface DayGroupableTransaction {
  id: number;
  timestampMs: number;
  amountPaise: number;
  isIncome: boolean;
  category: string;
  paymentMethod?: string | null;
  isDeleted?: boolean;
  deleted?: boolean;
}

export type LedgerDayRow<T extends DayGroupableTransaction> =
  | { type: 'header'; key: string; dateMs: number; daySpendPaise: number }
  | { type: 'tx'; tx: T };

const pad2 = (value: number): string => String(value).padStart(2, '0');

function dayKeyOf(timestampMs: number): { key: string; dateMs: number } {
  const date = new Date(timestampMs);
  const year = date.getFullYear();
  const month = date.getMonth();
  const day = date.getDate();
  // Local-midnight start of the transaction's calendar day. An invalid
  // timestamp yields NaN fields throughout (one 'NaN-NaN-NaN' bucket whose
  // label the date formatter renders as ''); real transactions always carry
  // a valid timestampMs.
  const label = `${year}-${pad2(month + 1)}-${pad2(day)}`;
  return { key: `header:${label}`, dateMs: new Date(year, month, day).getTime() };
}

export function buildDayRows<T extends DayGroupableTransaction>(
  txs: readonly T[],
): LedgerDayRow<T>[] {
  const daySpendByKey = new Map<string, number>();
  for (const tx of txs) {
    if (tx.isDeleted || tx.deleted || tx.isIncome || tx.category === 'Transfer' || tx.paymentMethod === 'TRANSFER') continue;
    const { key } = dayKeyOf(tx.timestampMs);
    daySpendByKey.set(key, (daySpendByKey.get(key) ?? 0) + tx.amountPaise);
  }

  const rows: LedgerDayRow<T>[] = [];
  const seenDays = new Set<string>();
  for (const tx of txs) {
    const { key, dateMs } = dayKeyOf(tx.timestampMs);
    if (!seenDays.has(key)) {
      seenDays.add(key);
      rows.push({ type: 'header', key, dateMs, daySpendPaise: daySpendByKey.get(key) ?? 0 });
    }
    rows.push({ type: 'tx', tx });
  }
  return rows;
}
