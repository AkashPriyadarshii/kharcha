// Tiny deterministic statistics primitives (paise-safe, no deps).
// Null-on-thin-data policy: callers get null instead of a fabricated 0 —
// a new user must see "not enough history", never "usual ₹0".

/** Median of a list; even counts average the two middles (half-up). Null on empty. */
export function median(values: number[]): number | null {
  if (values.length === 0) return null;
  const sorted = [...values].sort((a, b) => a - b);
  const mid = Math.floor(sorted.length / 2);
  if (sorted.length % 2 === 1) return sorted[mid];
  return Math.floor((sorted[mid - 1] + sorted[mid] + 1) / 2);
}

/** Mean only when every requested cycle has data; null otherwise (never 0). */
export function meanOrNull(values: (number | null)[]): number | null {
  if (values.length === 0 || values.some((v) => v === null)) return null;
  let sum = 0;
  for (const v of values) sum += v as number;
  return Math.floor(sum / values.length);
}

/** Nearest-rank percentile: index ceil(p*n)-1 via integer index math. */
export function percentile(values: number[], p: number): number | null {
  if (values.length === 0 || p <= 0 || p > 1) return null;
  const sorted = [...values].sort((a, b) => a - b);
  const rank = Math.ceil(p * sorted.length);
  return sorted[Math.min(sorted.length - 1, Math.max(0, rank - 1))];
}

/** roundHalfUp for non-negative integers: floor((2n + d) / (2d)) computes round(n/d). */
export function roundHalfUpDiv(numerator: number, denominator: number): number {
  return Math.floor((2 * numerator + denominator) / (2 * denominator));
}
