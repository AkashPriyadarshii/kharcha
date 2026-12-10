import { computeSavingsRate } from './savingsRate.ts';

/**
 * Achievement detection — derived from real history on every call,
 * never stored as fabricated event history (scout §5.6: derive, don't
 * store; thin data -> fewer badges, never fake). Each unlock carries
 * `unlockedAtMs` = the actual moment the condition became true.
 *
 * Counting rules (mirror forecast.ts / periodSeries.ts):
 * - common guards: !isDeleted, category !== 'Transfer',
 *   paymentMethod !== 'TRANSFER', finite amountPaise > 0, finite
 *   timestampMs <= nowMs. Invalid nowMs -> [].
 * - Transfer rows are plumbing, not logging: excluded in BOTH
 *   directions (a Transfer income row never earns anything either).
 * - Logging rules (first / week / month / hundred) count either
 *   direction; big-saver separates income from counted spend.
 *
 * Unlock timestamps:
 * - first-transaction / first-hundred-transactions: the actual ts of
 *   the earliest / 100th counted row (the row that made it true).
 * - week-of-logging / month-of-logging: local day start of the
 *   7th consecutive day / 20th distinct day.
 * - big-saver-month: local start of the month FOLLOWING the earliest
 *   qualifying complete month (when it became known-complete).
 * - big-saver uses computeSavingsRate(income, spent, daysInMonth) on
 *   monthly aggregates, i.e. its rounded rate >= 20% ('good' band) —
 *   same semantics as savingsRate.ts, including its documented
 *   limitation that refunds arrive as income and inflate the rate.
 *   A qualifying month must ALSO have counted spend > 0 and
 *   incomePaise > 0: an income-only month (e.g. a lone ₹0.01 credit) is
 *   arithmetically 100% saved, so without the spend requirement it
 *   would unlock big-saver on noise alone. The refund-as-income
 *   limitation above remains.
 */
export interface AchievementTxLike {
  amountPaise: number;
  isIncome: boolean;
  category: string;
  paymentMethod?: string | null;
  isDeleted?: boolean;
  timestampMs: number;
}

export interface AchievementUnlock {
  id: string;
  unlockedAtMs: number;
}

const DAY_MS = 86_400_000;

function isCounted(tx: AchievementTxLike, nowMs: number): boolean {
  return (
    tx !== null &&
    typeof tx === 'object' &&
    !tx.isDeleted &&
    tx.category !== 'Transfer' &&
    tx.paymentMethod !== 'TRANSFER' &&
    Number.isFinite(tx.amountPaise) &&
    tx.amountPaise > 0 &&
    Number.isFinite(tx.timestampMs) &&
    !Number.isNaN(new Date(tx.timestampMs).getTime()) &&
    tx.timestampMs <= nowMs
  );
}

interface DistinctDay {
  startMs: number;
  /** UTC day number of the local calendar date (DST-free consecutiveness). */
  dayNumber: number;
}

function distinctDays(sortedCounted: readonly AchievementTxLike[]): DistinctDay[] {
  const byKey = new Map<string, DistinctDay>();
  for (const tx of sortedCounted) {
    const d = new Date(tx.timestampMs);
    const year = d.getFullYear();
    const month = d.getMonth();
    const day = d.getDate();
    const key = `${String(year).padStart(4, '0')}-${String(month + 1).padStart(2, '0')}-${String(day).padStart(2, '0')}`;
    if (!byKey.has(key)) {
      byKey.set(key, {
        startMs: new Date(year, month, day).getTime(),
        dayNumber: Math.round(Date.UTC(year, month, day) / DAY_MS),
      });
    }
  }
  // sortedCounted is chronological, so insertion order is chronological.
  return [...byKey.values()];
}

interface MonthBucket {
  year: number;
  month: number; // 0-based local month
  incomePaise: number;
  spendPaise: number;
}

export function detectAchievements(
  txs: readonly AchievementTxLike[],
  nowMs: number,
): AchievementUnlock[] {
  if (!Array.isArray(txs)) return [];
  if (!Number.isFinite(nowMs) || Number.isNaN(new Date(nowMs).getTime())) return [];

  const counted = txs.filter((tx) => isCounted(tx, nowMs));
  if (counted.length === 0) return [];
  const sorted = [...counted].sort((a, b) => a.timestampMs - b.timestampMs);

  const unlocks: AchievementUnlock[] = [];

  // 1. First counted row (either direction, Transfer excluded above).
  unlocks.push({ id: 'first-transaction', unlockedAtMs: sorted[0].timestampMs });

  const days = distinctDays(sorted);

  // 2. Seven consecutive local days with >= 1 counted row each.
  let run = 0;
  let prevDayNumber = 0;
  for (const day of days) {
    run = run > 0 && day.dayNumber === prevDayNumber + 1 ? run + 1 : 1;
    prevDayNumber = day.dayNumber;
    if (run >= 7) {
      unlocks.push({ id: 'week-of-logging', unlockedAtMs: day.startMs });
      break;
    }
  }

  // 3. Activity on >= 20 distinct local days (not necessarily consecutive).
  if (days.length >= 20) {
    unlocks.push({ id: 'month-of-logging', unlockedAtMs: days[19].startMs });
  }

  // 4. Hundredth counted row chronologically.
  if (sorted.length >= 100) {
    unlocks.push({ id: 'first-hundred-transactions', unlockedAtMs: sorted[99].timestampMs });
  }

  // 5. Earliest complete past month saving >= 20% of its income.
  const now = new Date(nowMs);
  const nowAbsMonth = now.getFullYear() * 12 + now.getMonth();
  const buckets = new Map<number, MonthBucket>();
  for (const tx of sorted) {
    const d = new Date(tx.timestampMs);
    const year = d.getFullYear();
    const month = d.getMonth();
    const absMonth = year * 12 + month;
    if (absMonth >= nowAbsMonth) continue; // current partial month never qualifies
    let bucket = buckets.get(absMonth);
    if (!bucket) {
      bucket = { year, month, incomePaise: 0, spendPaise: 0 };
      buckets.set(absMonth, bucket);
    }
    if (tx.isIncome) {
      bucket.incomePaise += tx.amountPaise;
    } else {
      bucket.spendPaise += tx.amountPaise;
    }
  }
  for (const absMonth of [...buckets.keys()].sort((a, b) => a - b)) {
    const bucket = buckets.get(absMonth);
    if (!bucket || bucket.incomePaise <= 0 || bucket.spendPaise <= 0) continue;
    const daysInMonth = new Date(bucket.year, bucket.month + 1, 0).getDate();
    const rate = computeSavingsRate(bucket.incomePaise, bucket.spendPaise, daysInMonth);
    if (rate.ratePct !== null && rate.ratePct >= 20) {
      unlocks.push({
        id: 'big-saver-month',
        unlockedAtMs: new Date(bucket.year, bucket.month + 1, 1).getTime(),
      });
      break;
    }
  }

  unlocks.sort((a, b) => {
    if (a.unlockedAtMs !== b.unlockedAtMs) return a.unlockedAtMs - b.unlockedAtMs;
    return a.id < b.id ? -1 : a.id > b.id ? 1 : 0;
  });
  return unlocks;
}
