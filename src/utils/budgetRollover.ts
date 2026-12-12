import { budgetWindowFor } from './budgetWindows.ts';

// Rollover carry oracle: one single-step carry from the immediately
// previous period, clamped to +-that period's base, plus the effective
// limit derived from it. Single-step by construction: there is no
// chaining parameter, so carry can never accumulate over periods.
// LIMIT semantics: an invalid base is null, never a fabricated 0.
// All amounts are integer paise.

export interface RolloverPrev {
  basePaise: number;
  spentPaise: number;
}

function isSafeInt(value: unknown): value is number {
  return typeof value === 'number' && Number.isSafeInteger(value);
}

/**
 * Carry from prev into the next period: clamp(base - spent, -base, +base).
 * A missing prev (null or undefined) carries 0. A present prev with
 * invalid fields -> null: basePaise must be a safe integer > 0 (a limit)
 * and spentPaise a safe integer >= 0. BigInt keeps the subtraction and
 * clamp exact at MAX_SAFE_INTEGER; the result is within +-base, so the
 * Number conversion is always a safe integer.
 */
export function rolloverCarryPaise(prev: RolloverPrev | null): number | null {
  if (prev === null || prev === undefined) return 0;
  if (typeof prev !== 'object') return null;
  if (!isSafeInt(prev.basePaise) || !isSafeInt(prev.spentPaise)) return null;
  if (prev.basePaise <= 0 || prev.spentPaise < 0) return null;
  const base = BigInt(prev.basePaise);
  const diff = base - BigInt(prev.spentPaise);
  const clamped = diff < -base ? -base : diff > base ? base : diff;
  return Number(clamped);
}

/**
 * Effective limit for a period: base + carry, floored at 0 (an effective
 * limit is never negative; a carry taken from a larger previous base can
 * outweigh a smaller new base). basePaise must be a safe integer > 0 and
 * carryPaise a safe integer, otherwise null. A sum above
 * MAX_SAFE_INTEGER -> null (no exact answer); a sum below 0 floors to 0.
 */
export function effectiveLimitPaise(basePaise: number, carryPaise: number): number | null {
  if (!isSafeInt(basePaise) || !isSafeInt(carryPaise)) return null;
  if (basePaise <= 0) return null;
  const sum = BigInt(basePaise) + BigInt(carryPaise);
  if (sum > BigInt(Number.MAX_SAFE_INTEGER)) return null;
  if (sum < 0n) return 0;
  return Number(sum);
}

// --- Effective budget for the current window ---------------------------------
// Pure extraction of the arithmetic Plan's budget rows originally
// performed inline (app/plan.tsx renderBudgetRow + categorySpendInWindow),
// so every surface can consume one helper instead of re-deriving window,
// spend, and carry. Parity with that inline derivation, and the deltas:
// - Prev window: derived exactly as Plan does,
//   budgetWindowFor(windowStartMs - 1, cycleStartDay); carry applies only
//   when rolloverEnabled AND the row predates the current window
//   (createdAtMs < windowStartMs), the same gate Plan uses.
// - Current spend upper bound is nowMs INCLUSIVE here, where the inline
//   Plan derivation counted to the window end (endMsExclusive):
//   future-dated rows are excluded here even though it included them.
//   Prev spend is [prevWindowStartMs, windowStartMs), identical in both.
// - Category match trims both sides here (Plan matches exactly); the
//   counted-spend guards otherwise mirror Plan: expense only, deleted
//   excluded, neither Transfer guard (trimmed category 'Transfer' or
//   paymentMethod 'TRANSFER'), finite amountPaise > 0, finite timestamp.
// - Invalid input -> null here. Plan instead falls back (spend 0, carry 0,
//   effective = base) so a row always renders; this helper is an oracle,
//   so it refuses to fabricate. Overflow likewise: Plan's fallbacks mask
//   it, here a non-safe-integer spend sum or effective/carry null -> null.
// - Malformed tx entries (null, non-object, non-string category) are
//   skipped, where Plan's inline loop would throw on them.
// Prev-base trap: only the current basePaise is known, so when the base
// was lowered after the prev window the prev period is still priced at
// the CURRENT base (assumed). An overdraft carry can then floor the
// effective limit to 0; budgetWindows.budgetUsage zero-limit semantics
// cover that display (100% capped + isOver, never a fabricated 0%).

export interface EffectiveBudgetTxLike {
  amountPaise: number;
  isIncome: boolean;
  category: string;
  paymentMethod?: string | null;
  isDeleted?: boolean;
  timestampMs: number;
}

export interface EffectiveBudgetRowLike {
  category: string;
  basePaise: number;
  rolloverEnabled: boolean;
  cycleStartDay: number;
  createdAtMs: number;
}

function countedSpendPaise(
  txs: readonly EffectiveBudgetTxLike[],
  categoryTrimmed: string,
  startMs: number,
  endMs: number,
  inclusiveEnd: boolean,
): number | null {
  let sum = 0;
  for (const tx of txs) {
    if (!tx || typeof tx !== 'object') continue;
    if (tx.isIncome || tx.isDeleted) continue;
    if (typeof tx.category !== 'string') continue;
    const txCategory = tx.category.trim();
    if (txCategory === 'Transfer' || tx.paymentMethod === 'TRANSFER') continue;
    if (txCategory !== categoryTrimmed) continue;
    if (!Number.isFinite(tx.amountPaise) || tx.amountPaise <= 0) continue;
    if (!Number.isFinite(tx.timestampMs)) continue;
    if (tx.timestampMs < startMs) continue;
    if (inclusiveEnd ? tx.timestampMs > endMs : tx.timestampMs >= endMs) continue;
    sum += tx.amountPaise;
    // Integer-paise oracle: a fractional or overflowing sum has no exact answer.
    if (!Number.isSafeInteger(sum)) return null;
  }
  return sum;
}

/**
 * Current-window effective budget for one row: counted spend in
 * [windowStartMs, nowMs], single-step rollover carry from the immediately
 * previous window when eligible (see parity notes above), and the
 * effective limit (floored at 0). prevWindowStartMs is null whenever no
 * previous window fed the carry (rollover off, row created this window,
 * or no prev window exists). Invalid row/now/txs, a non-safe-integer
 * spend sum, or an overflowing carry/effective -> null.
 *
 * Optional `precomputed` lets a caller that already bucketed the ledger
 * in one pass supply both window sums in O(1) per row: currentPaise
 * replaces the current countedSpendPaise scan, previousPaise replaces
 * the previous scan but is consulted only under the same rollover gate.
 * A null field is a poisoned bucket (prefix sum was not a safe integer)
 * and yields null exactly as a poisoned scan does. Absent (undefined or
 * null) `precomputed` keeps the per-row scan byte-identical for existing
 * callers. Validation and window derivation run unchanged either way,
 * including the Array.isArray(txs) check; tx contents are ignored when
 * precomputed is provided.
 */
export function computeEffectiveBudget(
  row: EffectiveBudgetRowLike,
  txs: readonly EffectiveBudgetTxLike[],
  nowMs: number,
  precomputed?: { currentPaise: number | null; previousPaise: number | null },
): {
  effectiveLimitPaise: number;
  spentPaise: number;
  carryPaise: number;
  windowStartMs: number;
  prevWindowStartMs: number | null;
  elapsedMs: number;
  windowMs: number;
} | null {
  if (!row || typeof row !== 'object') return null;
  if (typeof row.category !== 'string') return null;
  const category = row.category.trim();
  if (!category) return null;
  if (!isSafeInt(row.basePaise) || row.basePaise <= 0) return null;
  if (typeof row.rolloverEnabled !== 'boolean') return null;
  if (!isSafeInt(row.createdAtMs)) return null;
  if (!Array.isArray(txs)) return null;

  const window = budgetWindowFor(nowMs, row.cycleStartDay);
  if (!window) return null;
  const windowMs = window.endMsExclusive - window.startMs;
  if (!isSafeInt(windowMs) || windowMs <= 0) return null;

  const spentPaise = precomputed
    ? precomputed.currentPaise
    : countedSpendPaise(txs, category, window.startMs, nowMs, true);
  if (spentPaise === null || !isSafeInt(spentPaise) || spentPaise < 0) return null;

  let carryPaise = 0;
  let prevWindowStartMs: number | null = null;
  if (row.rolloverEnabled && row.createdAtMs < window.startMs) {
    const prevWindow = budgetWindowFor(window.startMs - 1, row.cycleStartDay);
    if (prevWindow) {
      const prevSpentPaise = precomputed ? precomputed.previousPaise : countedSpendPaise(
        txs,
        category,
        prevWindow.startMs,
        window.startMs,
        false,
      );
      if (prevSpentPaise === null) return null;
      const carry = rolloverCarryPaise({ basePaise: row.basePaise, spentPaise: prevSpentPaise });
      if (carry === null) return null;
      carryPaise = carry;
      prevWindowStartMs = prevWindow.startMs;
    }
  }

  const effectivePaise = effectiveLimitPaise(row.basePaise, carryPaise);
  if (effectivePaise === null) return null;

  const elapsedMs = Math.min(windowMs, Math.max(0, nowMs - window.startMs));
  return {
    effectiveLimitPaise: effectivePaise,
    spentPaise,
    carryPaise,
    windowStartMs: window.startMs,
    prevWindowStartMs,
    elapsedMs,
    windowMs,
  };
}
