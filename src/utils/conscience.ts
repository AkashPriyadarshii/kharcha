import { roundHalfUpDiv } from './stats.ts';

/**
 * Conscience detectors: pure, counted-rows-only spending nudges.
 * Counted rows mirror forecast/insightFacts: expense only (not income),
 * category !== 'Transfer' AND paymentMethod !== 'TRANSFER', not deleted,
 * amountPaise a positive safe integer, timestampMs finite and <= nowMs.
 * Thin history or invalid input always yields null — never a nag built
 * on a fabricated baseline. All sums are paise integers; a window/week
 * total that leaves the safe-integer range yields null, never a wrap.
 */
export interface ConscienceTxLike {
  amountPaise: number;
  isIncome: boolean;
  category: string;
  paymentMethod?: string | null;
  merchant?: string;
  isDeleted?: boolean;
  timestampMs: number;
}

export interface SpendingBurst {
  count: number;
  windowStartMs: number;
  windowEndMs: number;
  totalPaise: number;
}

export interface LateNightSpend {
  count: number;
  totalPaise: number;
  latestMs: number;
}

export interface WeeklySpike {
  currentWeekPaise: number;
  usualWeekPaise: number;
  excessPaise: number;
  pctOver: number;
}

export const LATE_NIGHT_EXEMPT_WORDS: readonly string[] = [
  'renewal',
  'subscription',
  'recharge',
];

const DAY_MS = 86_400_000;

function isCounted(tx: ConscienceTxLike, nowMs: number): boolean {
  if (!tx || typeof tx !== 'object') return false;
  return (
    !tx.isIncome &&
    !tx.isDeleted &&
    tx.category !== 'Transfer' &&
    tx.paymentMethod !== 'TRANSFER' &&
    Number.isFinite(tx.timestampMs) &&
    tx.timestampMs <= nowMs &&
    Number.isSafeInteger(tx.amountPaise) &&
    tx.amountPaise > 0
  );
}

/** Adds into a running total; null when the sum leaves the safe-integer range. */
function addPaise(total: number, amount: number): number | null {
  const sum = total + amount;
  return Number.isSafeInteger(sum) ? sum : null;
}

/**
 * Densest burst of counted spend: the window anchored at some counted
 * transaction t that maximizes the counted rows in [t, t + windowMs]
 * (BOTH ends inclusive — rows exactly windowMs apart share a window).
 * Ties keep the earliest anchored window. Returns null when the best
 * window holds fewer than minCount rows, on invalid opts
 * (minCount must be an integer >= 2, windowMs finite and > 0), or when
 * the winning window's total leaves the safe-integer range.
 */
export function detectSpendingBurst(
  txs: readonly ConscienceTxLike[],
  nowMs: number,
  opts: { minCount: number; windowMs: number },
): SpendingBurst | null {
  if (!Number.isFinite(nowMs) || !Array.isArray(txs)) return null;
  if (!opts || typeof opts !== 'object') return null;
  const { minCount, windowMs } = opts;
  if (!Number.isInteger(minCount) || minCount < 2) return null;
  if (!Number.isFinite(windowMs) || windowMs <= 0) return null;

  const rows = txs
    .filter((tx) => isCounted(tx, nowMs))
    .sort((a, b) => a.timestampMs - b.timestampMs);
  if (rows.length < minCount) return null;

  let bestLeft = -1;
  let bestRight = -1; // exclusive
  let bestCount = 0;
  let right = 0;
  for (let left = 0; left < rows.length; left += 1) {
    if (right < left) right = left;
    const anchor = rows[left]?.timestampMs as number;
    const limit = anchor + windowMs;
    while (right < rows.length && (rows[right]?.timestampMs as number) <= limit) {
      right += 1;
    }
    const count = right - left;
    if (count > bestCount) {
      bestCount = count;
      bestLeft = left;
      bestRight = right;
    }
  }
  if (bestLeft < 0 || bestCount < minCount) return null;

  let totalPaise = 0;
  for (let i = bestLeft; i < bestRight; i += 1) {
    const next = addPaise(totalPaise, rows[i]?.amountPaise as number);
    if (next === null) return null;
    totalPaise = next;
  }
  const windowStartMs = rows[bestLeft]?.timestampMs as number;
  return {
    count: bestCount,
    windowStartMs,
    windowEndMs: windowStartMs + windowMs,
    totalPaise,
  };
}

function isNightHour(hour: number, startHour: number, endHour: number): boolean {
  if (startHour < endHour) return hour >= startHour && hour < endHour;
  if (startHour > endHour) return hour >= startHour || hour < endHour;
  return false; // equal bounds: empty range, never fires
}

function isRenewalExempt(tx: ConscienceTxLike): boolean {
  if (typeof tx.merchant !== 'string') return false;
  const merchant = tx.merchant.toLowerCase();
  return LATE_NIGHT_EXEMPT_WORDS.some((word) => merchant.includes(word));
}

/**
 * Counted spend in the local night range over the last lookbackMs,
 * excluding renewal-exception rows (merchant contains a word from
 * LATE_NIGHT_EXEMPT_WORDS, case-insensitive). Defaults: 23:00-05:00
 * (23:00 in, 05:00 out), 24h lookback in (nowMs - lookbackMs, nowMs].
 * Hours must be integers in 0..23 and lookbackMs finite and > 0,
 * else null. Null when no qualifying rows remain.
 */
export function detectLateNightSpend(
  txs: readonly ConscienceTxLike[],
  nowMs: number,
  opts?: { startHour?: number; endHour?: number; lookbackMs?: number },
): LateNightSpend | null {
  if (!Number.isFinite(nowMs) || !Array.isArray(txs)) return null;
  const startHour = opts?.startHour ?? 23;
  const endHour = opts?.endHour ?? 5;
  const lookbackMs = opts?.lookbackMs ?? DAY_MS;
  if (!Number.isInteger(startHour) || startHour < 0 || startHour > 23) return null;
  if (!Number.isInteger(endHour) || endHour < 0 || endHour > 23) return null;
  if (!Number.isFinite(lookbackMs) || lookbackMs <= 0) return null;

  const windowStart = nowMs - lookbackMs;
  let count = 0;
  let totalPaise = 0;
  let latestMs = -Infinity;
  for (const tx of txs) {
    if (!isCounted(tx, nowMs)) continue;
    if (tx.timestampMs <= windowStart) continue;
    if (isRenewalExempt(tx)) continue;
    if (!isNightHour(new Date(tx.timestampMs).getHours(), startHour, endHour)) continue;
    const next = addPaise(totalPaise, tx.amountPaise);
    if (next === null) return null;
    totalPaise = next;
    count += 1;
    if (tx.timestampMs > latestMs) latestMs = tx.timestampMs;
  }
  if (count === 0) return null;
  return { count, totalPaise, latestMs };
}

/** Local Monday 00:00 of the week containing ms (Date arithmetic, DST-safe). */
function mondayStartMs(ms: number): number {
  const d = new Date(ms);
  const backToMonday = (d.getDay() + 6) % 7;
  return new Date(d.getFullYear(), d.getMonth(), d.getDate() - backToMonday).getTime();
}

/** Start ms of the week `weeksBack` before the week starting at weekStartMs. */
function weekStartBackMs(weekStartMs: number, weeksBack: number): number {
  const d = new Date(weekStartMs);
  return new Date(d.getFullYear(), d.getMonth(), d.getDate() - 7 * weeksBack).getTime();
}

/**
 * Current-week spend vs usual week spend. Weeks are LOCAL calendar weeks
 * starting Monday. The current week is partial (week start .. nowMs, no
 * projection). Baselines are the up-to-4 immediately prior COMPLETE weeks
 * that hold counted spend (week -5 and older never enter); needs >= 2,
 * usual = floor-mean of those weekly spends. Fires when
 * current >= 1.5x usual (2*current >= 3*usual) AND the excess is material
 * (20*excess >= usual, mirroring insightFacts — implied by the 1.5x rule
 * for usual > 0 but kept as an explicit guard) — all cross-multiplied in
 * BigInt so MAX_SAFE_INTEGER boundaries stay exact.
 * Level-shift suppression: when the immediately previous complete week
 * itself reached 1.5x the same usual (2*prevWeek >= 3*usual), the higher
 * level is the new normal and the spike is suppressed (null).
 */
export function detectWeeklySpike(
  txs: readonly ConscienceTxLike[],
  nowMs: number,
): WeeklySpike | null {
  if (!Number.isFinite(nowMs) || !Array.isArray(txs)) return null;

  const currentStart = mondayStartMs(nowMs);
  const bounds: number[] = [];
  for (let back = 0; back <= 4; back += 1) {
    bounds.push(weekStartBackMs(currentStart, back));
  }
  // bounds[0] = current week start, bounds[1..4] = prior week starts.
  // Week k (1..4) spans [bounds[k], bounds[k-1]).
  const weekSpend = [0, 0, 0, 0, 0]; // index 0 = current, 1..4 = prior complete
  const weekRows = [0, 0, 0, 0, 0];
  for (const tx of txs) {
    if (!isCounted(tx, nowMs)) continue;
    let bucket = -1;
    if (tx.timestampMs >= (bounds[0] as number)) {
      bucket = 0;
    } else {
      for (let k = 1; k <= 4; k += 1) {
        if (
          tx.timestampMs >= (bounds[k] as number) &&
          tx.timestampMs < (bounds[k - 1] as number)
        ) {
          bucket = k;
          break;
        }
      }
    }
    if (bucket < 0) continue;
    const next = addPaise(weekSpend[bucket] as number, tx.amountPaise);
    if (next === null) return null;
    weekSpend[bucket] = next;
    weekRows[bucket] = (weekRows[bucket] as number) + 1;
  }

  const baselines: number[] = [];
  for (let k = 1; k <= 4; k += 1) {
    if ((weekRows[k] as number) > 0) baselines.push(weekSpend[k] as number);
  }
  if (baselines.length < 2) return null;

  let sum = 0n;
  for (const spend of baselines) sum += BigInt(spend);
  const usualWeekPaise = Number(sum / BigInt(baselines.length));
  if (!Number.isSafeInteger(usualWeekPaise) || usualWeekPaise <= 0) return null;

  const currentWeekPaise = weekSpend[0] as number;
  const usual = BigInt(usualWeekPaise);
  const current = BigInt(currentWeekPaise);
  if (2n * current < 3n * usual) return null; // current < 1.5x usual
  const excessWeek = current - usual;
  if (excessWeek <= 0n) return null;
  if (20n * excessWeek < usual) return null; // excess < 5% of usual

  // Level-shift suppression: previous complete week already at the bar.
  const prevWeekPaise = weekSpend[1] as number;
  if (2n * BigInt(prevWeekPaise) >= 3n * usual) return null;

  const excessPaise = currentWeekPaise - usualWeekPaise;
  return {
    currentWeekPaise,
    usualWeekPaise,
    excessPaise,
    pctOver: roundHalfUpDiv(excessPaise * 100, usualWeekPaise),
  };
}
