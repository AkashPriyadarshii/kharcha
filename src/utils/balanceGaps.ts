/**
 * Balance-gap cards (pure): collapse findBalanceDiscrepancies output into
 * one dismissible card per persistent-delta run — the same unexplained
 * delta repeating across >=2 balance anchors on one account, the shape a
 * missing small transaction (e.g. a <=₹500 payment with no SMS alert)
 * leaves behind. Flag-only surfacing: gaps are NEVER auto-booked.
 *
 * Tolerance (paise, verified against balanceDiscrepancy's DEFAULT_TOLERANCE
 * = 100 paise = ₹1): max(100, min(500, balancePaise / 1000)) — i.e. ₹1..₹5
 * scaled by the account balance; an unknown balance uses the ₹1 floor.
 * Runs whose |delta| exceeds ₹500 are not small-no-SMS gaps and stay plain
 * balance-mismatch rows.
 */
import type { BalanceDiscrepancy } from './balanceDiscrepancy.ts';

export interface BalanceGap {
  key: string;
  fromMs: number;
  toMs: number;
  deltaPaise: number;
  anchorCount: number;
}

/** ₹500 in paise: above this a delta is not pitched as a small no-SMS txn. */
export const MAX_GAP_DELTA_PAISE = 50_000;

export const MIN_GAP_TOLERANCE_PAISE = 100;
export const MAX_GAP_TOLERANCE_PAISE = 500;

export function gapTolerancePaise(balancePaise: unknown): number {
  if (typeof balancePaise !== 'number' || !Number.isFinite(balancePaise) || balancePaise <= 0) {
    return MIN_GAP_TOLERANCE_PAISE;
  }
  const scaled = Math.floor(balancePaise / 1000);
  return Math.min(MAX_GAP_TOLERANCE_PAISE, Math.max(MIN_GAP_TOLERANCE_PAISE, scaled));
}

/** Stable dismissal key (stored in the sanitized insightDismissals record). */
export function balanceGapDismissalKey(gap: BalanceGap | null | undefined): string | null {
  if (!gap || typeof gap.key !== 'string' || gap.key === '') return null;
  if (!Number.isFinite(gap.fromMs) || !Number.isFinite(gap.deltaPaise)) return null;
  return `balance-gap:${gap.key}:${gap.fromMs}:${gap.deltaPaise}`;
}

interface GapOptions {
  /** Latest derived balance per account key, for the scaled tolerance. */
  balancePaiseByKey?: Readonly<Record<string, number>> | ReadonlyMap<string, number>;
  /** Minimum anchors in a run (default 2). */
  minAnchors?: number;
}

function balanceFor(opts: GapOptions | undefined, key: string): number | undefined {
  const src = opts?.balancePaiseByKey;
  if (!src) return undefined;
  if (src instanceof Map) return src.get(key);
  return (src as Readonly<Record<string, number>>)[key];
}

export function findBalanceGaps(
  discrepancies: readonly BalanceDiscrepancy[],
  opts?: GapOptions,
): BalanceGap[] {
  if (!Array.isArray(discrepancies)) return [];
  const minAnchors =
    opts?.minAnchors !== undefined && Number.isSafeInteger(opts.minAnchors) && opts.minAnchors >= 1
      ? opts.minAnchors
      : 2;

  const byKey = new Map<string, { atMs: number; deltaPaise: number }[]>();
  for (const row of discrepancies) {
    if (!row || typeof row !== 'object') continue;
    if (typeof row.key !== 'string' || row.key === '') continue;
    if (!Number.isFinite(row.deltaPaise) || !Number.isFinite(row.atMs)) continue;
    const list = byKey.get(row.key);
    if (list) list.push({ atMs: row.atMs, deltaPaise: row.deltaPaise });
    else byKey.set(row.key, [{ atMs: row.atMs, deltaPaise: row.deltaPaise }]);
  }

  const gaps: BalanceGap[] = [];
  for (const [key, rows] of byKey) {
    rows.sort((a, b) => a.atMs - b.atMs);
    const tolerance = gapTolerancePaise(balanceFor(opts, key));
    let runStart = 0;
    for (let i = 1; i <= rows.length; i += 1) {
      const continues = i < rows.length && rows[i].deltaPaise === rows[runStart].deltaPaise;
      if (!continues) {
        const count = i - runStart;
        const deltaPaise = rows[runStart].deltaPaise;
        if (
          count >= minAnchors &&
          Math.abs(deltaPaise) > tolerance &&
          Math.abs(deltaPaise) <= MAX_GAP_DELTA_PAISE
        ) {
          gaps.push({
            key,
            fromMs: rows[runStart].atMs,
            toMs: rows[i - 1].atMs,
            deltaPaise,
            anchorCount: count,
          });
        }
        runStart = i;
      }
    }
  }

  gaps.sort((a, b) => b.toMs - a.toMs || (a.key < b.key ? -1 : a.key > b.key ? 1 : 0) || a.deltaPaise - b.deltaPaise);
  return gaps;
}
