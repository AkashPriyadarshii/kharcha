// Budget window + usage oracle: the local-time cycle window containing
// "now" and the floored-% / over / warn reading every surface (Pulse,
// Insights, pill) must agree on. LIMIT semantics only: a negative or
// otherwise invalid limit is null, never a fabricated 0%. A zero limit
// is the one deliberate exception (see budgetUsage): rollover can floor
// an effective limit to 0, and that state needs a truthful reading, not
// a null that renders as "0% of ₹0". All amounts are integer paise;
// percentages and pace comparisons use BigInt cross-multiplication so
// they stay exact at MAX_SAFE_INTEGER boundaries.

export interface BudgetWindow {
  startMs: number;
  endMsExclusive: number;
}

export interface BudgetUsage {
  pctFloored: number;
  isOver: boolean;
  warn: boolean;
}

function isSafeInt(value: unknown): value is number {
  return typeof value === 'number' && Number.isSafeInteger(value);
}

/**
 * Local-time window containing nowMs, starting on cycleStartDay of the
 * cycle month and ending the same day next month (exclusive).
 * cycleStartDay must be a safe integer in 1..28 (valid in every month,
 * so no clamping is ever needed); nowMs must be a safe-integer ms
 * timestamp inside the representable Date range. Anything else -> null.
 * An instant exactly at startMs belongs to the window starting there.
 */
export function budgetWindowFor(nowMs: number, cycleStartDay: number): BudgetWindow | null {
  if (!isSafeInt(nowMs) || !isSafeInt(cycleStartDay)) return null;
  if (cycleStartDay < 1 || cycleStartDay > 28) return null;
  const now = new Date(nowMs);
  if (Number.isNaN(now.getTime())) return null;
  const beforeCycleDay = now.getDate() < cycleStartDay;
  const start = new Date(now.getFullYear(), now.getMonth() - (beforeCycleDay ? 1 : 0), cycleStartDay);
  const end = new Date(start.getFullYear(), start.getMonth() + 1, cycleStartDay);
  const startMs = start.getTime();
  const endMsExclusive = end.getTime();
  if (Number.isNaN(startMs) || Number.isNaN(endMsExclusive)) return null;
  return { startMs, endMsExclusive };
}

/**
 * Usage reading for spentPaise against limitPaise.
 * - pctFloored = floor(spent * 100 / limit), BigInt; may exceed 100.
 * - isOver = spent > limit (spent == limit is 100% but not over).
 * - warn = spent >= 80% of limit AND elapsed < 80% of the window
 *   (BigInt cross-multiplication, exact at both 80% edges).
 * elapsedMs must be a safe integer and is clamped to [0, windowMs]:
 * negative counts as 0 elapsed, beyond the window counts as the full
 * window. Non-safe-integer inputs, limit < 0, spent < 0, or
 * windowMs <= 0 -> null.
 *
 * Zero limit (rollover can floor an effective limit to 0, so this is a
 * real state, not invalid input): spent > 0 -> { pctFloored: 100,
 * isOver: true, warn: false } — the pct is capped at 100 for display
 * and isOver carries the truth that any spend exceeds a zero limit;
 * spent === 0 -> { pctFloored: 0, isOver: false, warn: false }. warn is
 * always false at a zero limit (no pace warning against no budget;
 * over already signals the breach).
 */
export function budgetUsage(
  spentPaise: number,
  limitPaise: number,
  elapsedMs: number,
  windowMs: number,
): BudgetUsage | null {
  if (!isSafeInt(spentPaise) || !isSafeInt(limitPaise) || !isSafeInt(elapsedMs) || !isSafeInt(windowMs)) {
    return null;
  }
  if (limitPaise < 0 || spentPaise < 0 || windowMs <= 0) return null;
  if (limitPaise === 0) {
    return spentPaise > 0
      ? { pctFloored: 100, isOver: true, warn: false }
      : { pctFloored: 0, isOver: false, warn: false };
  }

  const clampedElapsed = Math.min(windowMs, Math.max(0, elapsedMs));
  const spent = BigInt(spentPaise);
  const limit = BigInt(limitPaise);
  const pctFloored = Number((spent * 100n) / limit);
  const isOver = spent > limit;
  const warn = spent * 100n >= 80n * limit && BigInt(clampedElapsed) * 100n < 80n * BigInt(windowMs);
  return { pctFloored, isOver, warn };
}
