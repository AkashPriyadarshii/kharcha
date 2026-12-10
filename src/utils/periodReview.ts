export interface PeriodReviewTx {
  amountPaise: number;
  isIncome: boolean;
  category: string;
  timestampMs: number;
  isDeleted?: boolean;
  paymentMethod?: string | null;
}

export type PeriodKind = 'week' | 'month' | 'year';

export interface PeriodReviewEntry {
  category: string;
  spentPaise: number;
  deltaPaise: number;
}

export interface PeriodReview {
  startMs: number;
  endMs: number;
  prevStartMs: number;
  prevEndMs: number;
  spentPaise: number;
  incomePaise: number;
  count: number;
  entries: PeriodReviewEntry[];
  spentDeltaPct: number | null;
}

function windowFor(period: PeriodKind, anchorMs: number): { startMs: number; endMs: number } {
  const d = new Date(anchorMs);
  if (period === 'year') {
    return {
      startMs: new Date(d.getFullYear(), 0, 1).getTime(),
      endMs: new Date(d.getFullYear() + 1, 0, 1).getTime(),
    };
  }
  if (period === 'month') {
    return {
      startMs: new Date(d.getFullYear(), d.getMonth(), 1).getTime(),
      endMs: new Date(d.getFullYear(), d.getMonth() + 1, 1).getTime(),
    };
  }
  // week: Monday 00:00 local containing anchor (getDay: 0=Sun..6=Sat)
  const mondayOffset = (d.getDay() + 6) % 7;
  const start = new Date(d.getFullYear(), d.getMonth(), d.getDate() - mondayOffset);
  const end = new Date(start.getFullYear(), start.getMonth(), start.getDate() + 7);
  return { startMs: start.getTime(), endMs: end.getTime() };
}

function previousWindow(period: PeriodKind, startMs: number): { startMs: number; endMs: number } {
  const d = new Date(startMs);
  if (period === 'year') {
    return { startMs: new Date(d.getFullYear() - 1, 0, 1).getTime(), endMs: startMs };
  }
  if (period === 'month') {
    return { startMs: new Date(d.getFullYear(), d.getMonth() - 1, 1).getTime(), endMs: startMs };
  }
  return { startMs: new Date(d.getFullYear(), d.getMonth(), d.getDate() - 7).getTime(), endMs: startMs };
}

/**
 * Local-calendar week/month/year review vs the immediately preceding period.
 * Windows are half-open [startMs, endMs). Count = expense + income rows counted
 * in the current period (non-deleted, excluding Transfer) — i.e. the rows that
 * feed spentPaise/incomePaise, so the count reconciles with the totals.
 */
export function computePeriodReview(
  txs: PeriodReviewTx[],
  period: PeriodKind,
  anchorMs: number,
): PeriodReview {
  const { startMs, endMs } = windowFor(period, anchorMs);
  const prev = previousWindow(period, startMs);

  let spentPaise = 0;
  let prevSpentPaise = 0;
  let incomePaise = 0;
  let count = 0;
  const currentByCategory = new Map<string, number>();
  const previousByCategory = new Map<string, number>();

  for (const t of txs) {
    if (t.isDeleted || t.category === 'Transfer' || t.paymentMethod === 'TRANSFER') continue;
    if (!Number.isFinite(t.amountPaise) || t.amountPaise <= 0) continue;
    const inCurrent = t.timestampMs >= startMs && t.timestampMs < endMs;
    const inPrevious = t.timestampMs >= prev.startMs && t.timestampMs < prev.endMs;
    if (!inCurrent && !inPrevious) continue;
    if (t.isIncome) {
      if (inCurrent) {
        incomePaise += t.amountPaise;
        count += 1;
      }
      continue;
    }
    if (inCurrent) {
      spentPaise += t.amountPaise;
      count += 1;
      currentByCategory.set(t.category, (currentByCategory.get(t.category) ?? 0) + t.amountPaise);
    } else {
      prevSpentPaise += t.amountPaise;
      previousByCategory.set(t.category, (previousByCategory.get(t.category) ?? 0) + t.amountPaise);
    }
  }

  const categories = new Set([...currentByCategory.keys(), ...previousByCategory.keys()]);
  const entries: PeriodReviewEntry[] = [...categories].map((category) => {
    const spent = currentByCategory.get(category) ?? 0;
    const previous = previousByCategory.get(category) ?? 0;
    return { category, spentPaise: spent, deltaPaise: spent - previous };
  });
  entries.sort((a, b) => Math.abs(b.deltaPaise) - Math.abs(a.deltaPaise) || a.category.localeCompare(b.category));

  return {
    startMs,
    endMs,
    prevStartMs: prev.startMs,
    prevEndMs: prev.endMs,
    spentPaise,
    incomePaise,
    count,
    entries,
    spentDeltaPct: prevSpentPaise > 0 ? Math.round(((spentPaise - prevSpentPaise) / prevSpentPaise) * 100) : null,
  };
}
