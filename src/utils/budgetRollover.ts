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
