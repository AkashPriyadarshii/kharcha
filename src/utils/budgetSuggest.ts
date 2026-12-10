// Budget suggestion oracle: a suggested limit from prior monthly spend,
// so the editor can offer one number derived the same way everywhere.
// Two-stage half-up rounding (same formula as roundHalfUpDiv in
// stats.ts, computed in BigInt so +-1 paise boundaries stay exact at
// MAX_SAFE_INTEGER): mean of the valid months half-up, then that mean
// half-up to the nearest 1000 paise. Invalid entries (non-number,
// fractional, negative, unsafe) are filtered out before counting.
// Fewer than 2 valid months, all-zero valid months, or a mean that
// rounds to 0 -> null (no signal, never a fabricated 0 limit). A result
// above MAX_SAFE_INTEGER -> null.

function isValidMonth(value: unknown): value is number {
  return typeof value === 'number' && Number.isSafeInteger(value) && value >= 0;
}

export function suggestBudgetPaise(priorMonthlySpendPaise: readonly number[]): number | null {
  if (!Array.isArray(priorMonthlySpendPaise)) return null;
  const valid = priorMonthlySpendPaise.filter(isValidMonth);
  if (valid.length < 2) return null;

  let sum = 0n;
  for (const v of valid) sum += BigInt(v);
  if (sum === 0n) return null;

  const count = BigInt(valid.length);
  // Stage 1: mean half-up == floor((2*sum + count) / (2*count)).
  const mean = (2n * sum + count) / (2n * count);
  // Stage 2: nearest 1000 paise half-up.
  const result = ((mean + 500n) / 1000n) * 1000n;
  if (result === 0n) return null;
  if (result > BigInt(Number.MAX_SAFE_INTEGER)) return null;
  return Number(result);
}
