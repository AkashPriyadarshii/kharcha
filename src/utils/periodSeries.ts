import { roundHalfUpDiv } from './stats.ts';

/**
 * Monthly period series for charts — the oracle every chart must consult
 * before rendering. Thin history must yield data tables, never chart
 * theatre over a fake axis.
 *
 * Counting rules (mirror forecast.ts / periodReview.ts):
 * - common guards: !isDeleted, category !== 'Transfer',
 *   paymentMethod !== 'TRANSFER', finite amountPaise > 0, finite
 *   timestampMs <= nowMs (future-dated rows excluded everywhere,
 *   countedRows included).
 * - Transfer exclusion applies to BOTH sides: periodReview.ts skips
 *   category 'Transfer' before its income branch (so Transfer income
 *   never reaches incomePaise); forecast.ts adds the paymentMethod
 *   'TRANSFER' guard. Both guards are applied symmetrically here.
 * - spend sums counted expenses; income sums counted income;
 *   countedRows = counted expense + income rows (the rows feeding the
 *   totals, so the count reconciles — same policy as periodReview).
 *
 * Series shape:
 * - window = the monthCount local calendar months ending at the current
 *   month; monthCount must be an integer in 1..24, else [].
 * - leading months with no counted rows are trimmed: the series starts
 *   at the first month in the window containing countedRows > 0.
 *   An empty dataset (or no counted rows in window) -> [] (never
 *   zero-filled fake months).
 * - months after the first data month are emitted even when empty
 *   (real zero gaps), complete=true for past months; the current
 *   (partial) month is complete=false so charts can hatch/label it.
 * - key 'YYYY-MM' local; label 'MMM YY' from a fixed month-name array
 *   (no Intl locale variance).
 */
export interface PeriodSeriesTxLike {
  amountPaise: number;
  isIncome: boolean;
  category: string;
  paymentMethod?: string | null;
  isDeleted?: boolean;
  timestampMs: number;
}

export interface PeriodSeriesEntry {
  key: string;
  label: string;
  spendPaise: number;
  incomePaise: number;
  countedRows: number;
  complete: boolean;
}

const MONTH_NAMES: readonly string[] = [
  'Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun',
  'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec',
];

function isCounted(tx: PeriodSeriesTxLike, nowMs: number): boolean {
  return (
    !tx.isDeleted &&
    tx.category !== 'Transfer' &&
    tx.paymentMethod !== 'TRANSFER' &&
    Number.isFinite(tx.amountPaise) &&
    tx.amountPaise > 0 &&
    Number.isFinite(tx.timestampMs) &&
    tx.timestampMs <= nowMs
  );
}

interface MonthBucket {
  year: number;
  month: number;
  spendPaise: number;
  incomePaise: number;
  countedRows: number;
}

export function buildMonthlySeries(
  txs: PeriodSeriesTxLike[],
  nowMs: number,
  monthCount: number,
): PeriodSeriesEntry[] {
  if (!Number.isInteger(monthCount) || monthCount < 1 || monthCount > 24) return [];
  if (!Number.isFinite(nowMs) || !Array.isArray(txs)) return [];

  const now = new Date(nowMs);
  const nowYear = now.getFullYear();
  const nowMonth = now.getMonth();
  const nowAbsMonth = nowYear * 12 + nowMonth;
  const startAbsMonth = nowAbsMonth - (monthCount - 1);

  const buckets: MonthBucket[] = [];
  for (let i = 0; i < monthCount; i += 1) {
    const absMonth = startAbsMonth + i;
    buckets.push({
      year: Math.floor(absMonth / 12),
      month: ((absMonth % 12) + 12) % 12,
      spendPaise: 0,
      incomePaise: 0,
      countedRows: 0,
    });
  }

  for (const tx of txs) {
    if (!isCounted(tx, nowMs)) continue;
    const txDate = new Date(tx.timestampMs);
    const absMonth = txDate.getFullYear() * 12 + txDate.getMonth();
    const index = absMonth - startAbsMonth;
    if (index < 0 || index >= monthCount) continue;
    const bucket = buckets[index];
    if (!bucket) continue;
    if (tx.isIncome) {
      bucket.incomePaise += tx.amountPaise;
    } else {
      bucket.spendPaise += tx.amountPaise;
    }
    bucket.countedRows += 1;
  }

  const firstIndex = buckets.findIndex((bucket) => bucket.countedRows > 0);
  if (firstIndex === -1) return [];

  return buckets.slice(firstIndex).map((bucket, offset) => {
    const absMonth = startAbsMonth + firstIndex + offset;
    const yy = String(((bucket.year % 100) + 100) % 100).padStart(2, '0');
    return {
      key: `${String(bucket.year).padStart(4, '0')}-${String(bucket.month + 1).padStart(2, '0')}`,
      label: `${MONTH_NAMES[bucket.month] ?? ''} ${yy}`,
      spendPaise: bucket.spendPaise,
      incomePaise: bucket.incomePaise,
      countedRows: bucket.countedRows,
      complete: absMonth !== nowAbsMonth,
    };
  });
}

/**
 * Chart gate: true iff the series has >= 2 entries AND >= 2 complete
 * entries with countedRows > 0. The current partial month never makes
 * a series chartable on its own — a chart needs two complete periods
 * of real data (plan: "charts hide <2 periods", "no chart renders a
 * fake axis"). Anything else must render a data table instead.
 */
export function isChartableSeries(series: readonly PeriodSeriesEntry[]): boolean {
  if (!Array.isArray(series) || series.length < 2) return false;
  let completeWithRows = 0;
  for (const entry of series) {
    if (entry?.complete === true && entry.countedRows > 0) completeWithRows += 1;
  }
  return completeWithRows >= 2;
}

/**
 * Signed percent change from previous to current, rounded half-up on
 * the magnitude with the sign reapplied (-1.5% -> -2, never banker's
 * rounding, never -0). Null when previousPaise <= 0 or either side is
 * not finite — never Infinity%.
 */
export function seriesDeltaPct(currentPaise: number, previousPaise: number): number | null {
  if (!Number.isFinite(currentPaise) || !Number.isFinite(previousPaise) || previousPaise <= 0) {
    return null;
  }
  const diffPaise = currentPaise - previousPaise;
  const rounded = roundHalfUpDiv(Math.abs(diffPaise) * 100, previousPaise);
  if (rounded === 0) return 0;
  return diffPaise < 0 ? -rounded : rounded;
}
