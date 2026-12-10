import { isBillEnded, occurrencesBetween } from './billSchedule.ts';
import type { TrackedBill } from './billSchedule.ts';

/**
 * Payday-lite month-end projection. Pure and derived only: it books
 * nothing and stores nothing. Every rupee subtracted or added is
 * traceable to one dated schedule occurrence or one explicit income
 * event inside this month; when the derived balance is unknown the
 * projection is null rather than a guessed figure.
 */
export interface PaydayCommitmentLike {
  amountPaise: number;
  cadence: 'Weekly' | 'Monthly' | 'Yearly';
  nextDueMs: number;
  lastPaidMs: number | null;
  paymentsMade: number;
  totalPayments: number | null;
}

export interface PaydayIncomeEvent {
  amountPaise: number;
  atMs: number;
}

function isSafePositivePaise(value: unknown): value is number {
  return typeof value === 'number' && Number.isSafeInteger(value) && value > 0;
}

/** Normalise -0 to +0 so callers never display a negative zero. */
function positiveZero(value: number): number {
  return value === 0 ? 0 : value;
}

export function projectMonthEndBalance(input: {
  derivedTotalPaise: number | null;
  commitments: readonly PaydayCommitmentLike[];
  incomeEvents?: readonly PaydayIncomeEvent[];
  nowMs: number;
}): {
  projectedPaise: number;
  duesPaise: number;
  incomePaise: number;
  partial: boolean;
  occurrenceCount: number;
} | null {
  if (!input || typeof input !== 'object') return null;

  // No balance truth, no projection: null or non-safe-integer derived
  // totals return null instead of a fabricated month-end figure.
  if (typeof input.derivedTotalPaise !== 'number' || !Number.isSafeInteger(input.derivedTotalPaise)) {
    return null;
  }
  const derivedTotalPaise = input.derivedTotalPaise;

  // An invalid "now" cannot define a trustworthy window, so -> null.
  if (typeof input.nowMs !== 'number' || !Number.isSafeInteger(input.nowMs)) return null;
  const nowMs = input.nowMs;

  // The collections themselves must be arrays; a non-array shape is
  // unknown input (null), not an empty list pretending nothing is due.
  if (!Array.isArray(input.commitments)) return null;
  const incomeEvents = input.incomeEvents === undefined ? [] : input.incomeEvents;
  if (!Array.isArray(incomeEvents)) return null;

  // Month window [startOfToday(nowMs), firstOfNextMonth(nowMs)) in local
  // time. Occurrences must be strictly after nowMs, so the effective
  // lower bound applied below is nowMs, not start of today.
  const nowDate = new Date(nowMs);
  const nextMonthStartMs = new Date(nowDate.getFullYear(), nowDate.getMonth() + 1, 1).getTime();
  if (!Number.isFinite(nextMonthStartMs) || nextMonthStartMs <= nowMs) return null;

  let partial = false;
  let duesPaise = 0;
  let occurrenceCount = 0;

  for (let i = 0; i < input.commitments.length; i += 1) {
    const commitment: unknown = input.commitments[i];
    // Invalid commitment -> skip it and flag partial; valid siblings
    // still count, so one corrupt row never poisons the projection.
    if (!commitment || typeof commitment !== 'object') {
      partial = true;
      continue;
    }
    const c = commitment as PaydayCommitmentLike;
    const cadenceValid =
      c.cadence === 'Weekly' || c.cadence === 'Monthly' || c.cadence === 'Yearly';
    // The schedule anchor must be finite and positive (the positive
    // bound is what the schedule engine itself accepts as an anchor).
    const anchorValid = typeof c.nextDueMs === 'number' && Number.isFinite(c.nextDueMs) && c.nextDueMs > 0;
    // Payment counts drive the ended check, so they must be sane
    // integers; totalPayments may be null (open-ended) or >= 0.
    const countsValid =
      Number.isSafeInteger(c.paymentsMade) &&
      c.paymentsMade >= 0 &&
      (c.totalPayments === null ||
        (Number.isSafeInteger(c.totalPayments) && c.totalPayments >= 0));
    if (!isSafePositivePaise(c.amountPaise) || !cadenceValid || !anchorValid || !countsValid) {
      partial = true;
      continue;
    }

    // Adapter: build the full tracked-bill shape the schedule engine
    // expects. Only the fields that drive occurrences are meaningful;
    // lastPaidMs never affects the schedule, so an unusable value is
    // normalised to null instead of failing the commitment.
    const bill: TrackedBill = {
      id: '',
      merchant: '',
      amountPaise: c.amountPaise,
      cadence: c.cadence,
      nextDueMs: c.nextDueMs,
      lastPaidMs:
        typeof c.lastPaidMs === 'number' && Number.isFinite(c.lastPaidMs) ? c.lastPaidMs : null,
      paymentsMade: c.paymentsMade,
      totalPayments: c.totalPayments,
      fundingAccountKey: null,
      active: true,
      note: null,
    };

    // Ended commitments (paymentsMade >= totalPayments) contribute
    // zero and are not partial: running out of payments is normal.
    if (isBillEnded(bill)) continue;

    // Occurrences strictly after nowMs (window starts at nowMs + 1)
    // and before the first of next month (window ends at its last ms).
    const occurrences = occurrencesBetween(bill, nowMs + 1, nextMonthStartMs - 1).filter(
      (dueMs) => dueMs > nowMs && dueMs < nextMonthStartMs,
    );
    if (occurrences.length === 0) continue;

    // dues = amount x counted occurrences, safe-integer checked at
    // every step: overflow has no exact answer, so -> null.
    const duesForCommitment = c.amountPaise * occurrences.length;
    if (!Number.isSafeInteger(duesForCommitment)) return null;
    duesPaise += duesForCommitment;
    if (!Number.isSafeInteger(duesPaise)) return null;
    occurrenceCount += occurrences.length;
    if (!Number.isSafeInteger(occurrenceCount)) return null;
  }

  let incomePaise = 0;
  for (const event of incomeEvents as readonly unknown[]) {
    // Invalid income event -> skip it and flag partial.
    if (!event || typeof event !== 'object') {
      partial = true;
      continue;
    }
    const e = event as PaydayIncomeEvent;
    if (!isSafePositivePaise(e.amountPaise)) {
      partial = true;
      continue;
    }
    if (typeof e.atMs !== 'number' || !Number.isFinite(e.atMs)) {
      partial = true;
      continue;
    }
    // Valid events count only strictly after nowMs and strictly
    // before next month; valid out-of-window events are simply not
    // counted and do not flag partial.
    if (e.atMs > nowMs && e.atMs < nextMonthStartMs) {
      incomePaise += e.amountPaise;
      if (!Number.isSafeInteger(incomePaise)) return null;
    }
  }

  // projected = derived - dues + income, safe-integer checked at each
  // step; overflow -> null. No clamping: month-end can be negative.
  const afterDues = derivedTotalPaise - duesPaise;
  if (!Number.isSafeInteger(afterDues)) return null;
  const projectedPaise = afterDues + incomePaise;
  if (!Number.isSafeInteger(projectedPaise)) return null;

  return {
    projectedPaise: positiveZero(projectedPaise),
    duesPaise: positiveZero(duesPaise),
    incomePaise: positiveZero(incomePaise),
    partial,
    occurrenceCount,
  };
}
