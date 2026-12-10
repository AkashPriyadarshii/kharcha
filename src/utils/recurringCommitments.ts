import { roundHalfUpDiv } from './stats.ts';

/**
 * Recurring commitments maths (clean-room scout reference):
 * - monthlyEquivalent: Weekly ×52/12, Monthly ×1, Yearly ÷12 — summed as an
 *   exact rational over 12 and rounded ONCE at the total (per-item rounding drifts).
 * - dueThisMonth: cadence occurrences in [startOfToday, monthEnd], expanded
 *   from nextExpectedMs with clamped calendar anchors (Jan31 → Feb28 → Mar31,
 *   never iterate-add months). Overdue anchors roll forward to ≥ today.
 * - detectPriceChanges: latest vs previous same-merchant expense beyond 5%
 *   tolerance within a plausible 0.5×–2× band.
 */
export interface RecurringLike {
  merchant: string;
  amountPaise: number;
  cadence: string;
  nextExpectedMs: number;
}

export interface RecurringOccurrence {
  merchant: string;
  amountPaise: number;
  dueMs: number;
}

export interface RecurringCommitments {
  monthlyEquivalentPaise: number;
  dueThisMonthPaise: number;
  occurrences: RecurringOccurrence[];
  nextDueMs: number | null;
}

const DAY_MS = 86_400_000;

function startOfToday(nowMs: number): number {
  const d = new Date(nowMs);
  d.setHours(0, 0, 0, 0);
  return d.getTime();
}

function monthEndMs(nowMs: number): number {
  const d = new Date(nowMs);
  return new Date(d.getFullYear(), d.getMonth() + 1, 1).getTime() - 1;
}

/** Advance `fromMs` by k cadence steps from the ORIGINAL anchor date. */
function advance(anchorMs: number, cadence: string, steps: number): number {
  const anchor = new Date(anchorMs);
  if (cadence === 'Weekly') {
    return anchorMs + steps * 7 * DAY_MS;
  }
  if (cadence === 'Yearly') {
    return new Date(
      anchor.getFullYear() + steps,
      anchor.getMonth(),
      Math.min(anchor.getDate(), new Date(anchor.getFullYear() + steps, anchor.getMonth() + 1, 0).getDate()),
      anchor.getHours(), anchor.getMinutes(), anchor.getSeconds(), anchor.getMilliseconds(),
    ).getTime();
  }
  // Monthly (and any unknown cadence treated as monthly), clamped day-of-month.
  const targetMonth = new Date(anchor.getFullYear(), anchor.getMonth() + steps, 1);
  const lastDay = new Date(targetMonth.getFullYear(), targetMonth.getMonth() + 1, 0).getDate();
  return new Date(
    targetMonth.getFullYear(),
    targetMonth.getMonth(),
    Math.min(anchor.getDate(), lastDay),
    anchor.getHours(), anchor.getMinutes(), anchor.getSeconds(), anchor.getMilliseconds(),
  ).getTime();
}

export function computeRecurringCommitments(
  subs: RecurringLike[],
  nowMs: number,
): RecurringCommitments {
  const todayStart = startOfToday(nowMs);
  const end = monthEndMs(nowMs);

  let totalTwelfths = 0;
  const occurrences: RecurringOccurrence[] = [];
  let nextDueMs: number | null = null;

  for (const sub of subs) {
    const amount = Math.max(0, sub.amountPaise);
    if (sub.cadence === 'Weekly') totalTwelfths += amount * 52;
    else if (sub.cadence === 'Yearly') totalTwelfths += amount;
    else totalTwelfths += amount * 12;

    if (!Number.isFinite(sub.nextExpectedMs) || sub.nextExpectedMs <= 0) continue;
    // Roll the anchor forward to the first occurrence >= today (max ~60 steps).
    let steps = 0;
    let due = sub.nextExpectedMs;
    while (due < todayStart && steps < 60) {
      steps += 1;
      due = advance(sub.nextExpectedMs, sub.cadence, steps);
    }
    // Cap exhausted while still in the past: never emit phantom past dues.
    if (due < todayStart) continue;
    let guard = 0;
    while (due <= end && guard < 40) {
      occurrences.push({ merchant: sub.merchant, amountPaise: amount, dueMs: due });
      if (nextDueMs === null || due < nextDueMs) nextDueMs = due;
      guard += 1;
      due = advance(sub.nextExpectedMs, sub.cadence, steps + guard);
    }
  }

  occurrences.sort((a, b) => a.dueMs - b.dueMs);
  const dueThisMonthPaise = occurrences.reduce((sum, o) => sum + o.amountPaise, 0);

  return {
    monthlyEquivalentPaise:subs.length === 0 ? 0 : roundHalfUpDiv(totalTwelfths, 12),
    dueThisMonthPaise,
    occurrences,
    nextDueMs,
  };
}

export interface PriceChangeTxLike {
  merchant: string;
  amountPaise: number;
  isIncome: boolean;
  timestampMs: number;
  isDeleted?: boolean;
}

export interface PriceChange {
  merchant: string;
  previousPaise: number;
  latestPaise: number;
  latestMs: number;
}

/**
 * Flag recurring merchants whose latest charge drifted from the previous one:
 * beyond 5% of the larger amount, but inside a plausible 0.5×–2× band
 * (outside the band reads as a different purchase, not a price change).
 */
export function detectPriceChanges(
  txs: PriceChangeTxLike[],
  subMerchants: string[],
  nowMs?: number,
): PriceChange[] {
  if (subMerchants.length === 0) return [];
  // When a cutoff is supplied, future-dated rows (e.g. an imported debit
  // dated next month) are excluded before grouping so they cannot become
  // the "latest" charge. Rows at or before nowMs keep prior behaviour.
  const cutoff = typeof nowMs === 'number' && Number.isFinite(nowMs) ? nowMs : null;
  const wanted = new Set(subMerchants.map((m) => m.trim().toLowerCase()));
  const byMerchant = new Map<string, PriceChangeTxLike[]>();
  for (const tx of txs) {
    if (tx.isIncome || tx.isDeleted || tx.amountPaise <= 0) continue;
    if (cutoff !== null && tx.timestampMs > cutoff) continue;
    const key = tx.merchant.trim().toLowerCase();
    if (!wanted.has(key)) continue;
    const list = byMerchant.get(key) ?? [];
    list.push(tx);
    byMerchant.set(key, list);
  }

  const flags: PriceChange[] = [];
  for (const [key, list] of byMerchant) {
    if (list.length < 2) continue;
    const sorted = [...list].sort((a, b) => b.timestampMs - a.timestampMs);
    const latest = sorted[0];
    const previous = sorted[1];
    const hi = Math.max(latest.amountPaise, previous.amountPaise);
    const lo = Math.min(latest.amountPaise, previous.amountPaise);
    if (hi === 0) continue;
    const beyondTolerance = (hi - lo) * 100 > hi * 5;
    const inPlausibleBand = latest.amountPaise * 2 >= previous.amountPaise && previous.amountPaise * 2 >= latest.amountPaise;
    if (beyondTolerance && inPlausibleBand) {
      flags.push({
        merchant: latest.merchant,
        previousPaise: previous.amountPaise,
        latestPaise: latest.amountPaise,
        latestMs: latest.timestampMs,
      });
    }
    void key;
  }
  return flags;
}
