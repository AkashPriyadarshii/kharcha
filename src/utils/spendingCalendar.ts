export interface SpendingCalendarTx {
  amountPaise: number;
  isIncome: boolean;
  category: string;
  timestampMs: number;
  isDeleted?: boolean;
  paymentMethod?: string | null;
}

export interface DailyTotal {
  day: number;
  spentPaise: number;
}

export interface DailyTotals {
  days: DailyTotal[];
  maxSpentPaise: number;
}

/**
 * Per-day spend totals for one local calendar month (month is 0-based,
 * matching Date.getMonth()). Excludes income, Transfer, and deleted rows.
 * days[i] holds day i+1; length equals days in the month.
 */
export function computeDailyTotals(
  txs: readonly SpendingCalendarTx[],
  year: number,
  month: number,
): DailyTotals {
  const daysInMonth = new Date(year, month + 1, 0).getDate();
  const days: DailyTotal[] = Array.from({ length: daysInMonth }, (_, i) => ({
    day: i + 1,
    spentPaise: 0,
  }));
  const startMs = new Date(year, month, 1).getTime();
  const endMs = new Date(year, month + 1, 1).getTime();
  let maxSpentPaise = 0;

  for (const tx of txs) {
    if (tx.isIncome || tx.isDeleted || tx.category === 'Transfer' || tx.paymentMethod === 'TRANSFER') continue;
    if (!Number.isFinite(tx.amountPaise) || tx.amountPaise <= 0) continue;
    if (!Number.isFinite(tx.timestampMs)) continue;
    if (tx.timestampMs < startMs || tx.timestampMs >= endMs) continue;
    const day = new Date(tx.timestampMs).getDate();
    const cell = days[day - 1];
    if (!cell) continue;
    cell.spentPaise += tx.amountPaise;
    if (cell.spentPaise > maxSpentPaise) maxSpentPaise = cell.spentPaise;
  }

  return { days, maxSpentPaise };
}

/** 0 = no spend; otherwise 1..3 by quartile of the month's biggest day. */
export function spendIntensity(spentPaise: number, maxSpentPaise: number): 0 | 1 | 2 | 3 {
  if (spentPaise <= 0 || maxSpentPaise <= 0) return 0;
  const level = Math.ceil((spentPaise / maxSpentPaise) * 3);
  if (level <= 1) return 1;
  if (level === 2) return 2;
  return 3;
}
