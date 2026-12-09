import { roundHalfUpDiv } from './stats.ts';

/**
 * Month-end spend forecast vs the user's own usual month.
 * Behaviour (clean-room scout reference):
 * - projected = spent × daysInMonth ÷ elapsedDays(incl today), suppressed
 *   before day 7 (too noisy to show) and when the current month has zero
 *   counted rows (an empty dataset must not render a ₹0 projection).
 * - usual = mean of the previous 3 complete calendar months, only when all
 *   3 have data; otherwise null (never a fabricated ₹0 baseline).
 * - dailyToStayAtUsual = floor((usual − spent) ÷ daysLeft) shown only when
 *   projected exceeds usual.
 * Calendar months are LOCAL (matches Pulse monthStart), never fixed-ms windows.
 */
export interface ForecastTxLike {
  amountPaise: number;
  isIncome: boolean;
  category: string;
  timestampMs: number;
  isDeleted?: boolean;
  paymentMethod?: string | null;
}

export interface MonthForecast {
  spentPaise: number;
  projectedPaise: number | null;
  usualPaise: number | null;
  overUsualPaise: number | null;
  dailyToStayAtUsualPaise: number | null;
  elapsedDays: number;
  daysInMonth: number;
  daysLeftInclToday: number;
}

function isCounted(tx: ForecastTxLike, nowMs: number): boolean {
  return (
    !tx.isIncome &&
    !tx.isDeleted &&
    tx.category !== 'Transfer' &&
    tx.paymentMethod !== 'TRANSFER' &&
    tx.timestampMs <= nowMs &&
    tx.amountPaise > 0
  );
}

function monthSpendPaise(txs: ForecastTxLike[], year: number, month: number, nowMs: number): number | null {
  const start = new Date(year, month, 1).getTime();
  const end = new Date(year, month + 1, 1).getTime();
  let sum = 0;
  let rows = 0;
  for (const tx of txs) {
    if (!isCounted(tx, nowMs)) continue;
    if (tx.timestampMs >= start && tx.timestampMs < end) {
      sum += tx.amountPaise;
      rows += 1;
    }
  }
  return rows > 0 ? sum : null;
}

export function computeMonthForecast(txs: ForecastTxLike[], nowMs: number): MonthForecast {
  const now = new Date(nowMs);
  const year = now.getFullYear();
  const month = now.getMonth();
  const daysInMonth = new Date(year, month + 1, 0).getDate();
  const elapsedDays = now.getDate();
  const daysLeftInclToday = daysInMonth - elapsedDays + 1;

  const currentMonthSpendPaise = monthSpendPaise(txs, year, month, nowMs);
  const spentPaise = currentMonthSpendPaise ?? 0;
  // Zero counted rows this month -> null (never a fabricated ₹0 projection).
  const projectedPaise =
    elapsedDays >= 7 && currentMonthSpendPaise !== null
      ? roundHalfUpDiv(spentPaise * daysInMonth, elapsedDays)
      : null;

  const prior: (number | null)[] = [];
  for (let back = 1; back <= 3; back += 1) {
    const d = new Date(year, month - back, 1);
    prior.push(monthSpendPaise(txs, d.getFullYear(), d.getMonth(), nowMs));
  }
  let usualPaise: number | null = null;
  if (prior.every((v) => v !== null)) {
    const sum = (prior[0] as number) + (prior[1] as number) + (prior[2] as number);
    usualPaise = roundHalfUpDiv(sum, 3);
  }

  const overUsualPaise =
    projectedPaise !== null && usualPaise !== null && projectedPaise > usualPaise
      ? projectedPaise - usualPaise
      : null;
  const dailyToStayAtUsualPaise =
    projectedPaise !== null &&
    usualPaise !== null &&
    projectedPaise > usualPaise &&
    spentPaise < usualPaise &&
    daysLeftInclToday > 0
      ? Math.floor((usualPaise - spentPaise) / daysLeftInclToday)
      : null;

  return {
    spentPaise,
    projectedPaise,
    usualPaise,
    overUsualPaise,
    dailyToStayAtUsualPaise,
    elapsedDays,
    daysInMonth,
    daysLeftInclToday,
  };
}
