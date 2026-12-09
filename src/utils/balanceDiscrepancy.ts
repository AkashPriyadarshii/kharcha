// Expected-vs-reported balance reconciliation (flag only, never auto-correct).
// For each row that states a balance, expected = previous anchor on the same
// account + signed effects in (anchor, reporter]; the reporter itself is
// excluded from its own window. Flag when |reported - expected| > tolerance.
import {
  accountKeyOf,
  signedEffectPaise,
  type BalanceTxLike,
} from './accountBalance.ts';

export type { BalanceTxLike };

export interface BalanceDiscrepancy {
  txId?: string | number;
  key: string;
  expectedPaise: number;
  reportedPaise: number;
  deltaPaise: number;
  atMs: number;
}

/** ₹1 in paise: bank rounding noise below this is not a discrepancy. */
export const DEFAULT_TOLERANCE_PAISE = 100;

export function findBalanceDiscrepancies(
  txs: readonly BalanceTxLike[],
  tolerancePaise: number = DEFAULT_TOLERANCE_PAISE,
): BalanceDiscrepancy[] {
  const tolerance = Math.max(0, tolerancePaise);
  // Deterministic order: (timestampMs, input order).
  const rows = txs
    .map((tx, index) => ({ tx, index }))
    .sort((a, b) => a.tx.timestampMs - b.tx.timestampMs || a.index - b.index);

  const out: BalanceDiscrepancy[] = [];
  rows.forEach((row, pos) => {
    const reporter = row.tx;
    if (reporter.isDeleted || reporter.balancePaise == null) return;
    if (reporter.category === 'Transfer') return;
    const key = accountKeyOf(reporter);
    if (!key) return;

    // Previous anchor: latest stated-balance row for this key with
    // timestampMs strictly before the reporter (ties: later input wins).
    let anchorPos = -1;
    for (let i = pos - 1; i >= 0; i--) {
      const cand = rows[i].tx;
      if (cand.isDeleted || cand.balancePaise == null) continue;
      if (cand.timestampMs >= reporter.timestampMs) continue;
      if (accountKeyOf(cand) !== key) continue;
      anchorPos = i;
      break;
    }
    if (anchorPos < 0) return;
    const anchor = rows[anchorPos].tx;

    let expected = anchor.balancePaise as number;
    for (let i = 0; i < rows.length; i++) {
      if (i === pos) continue; // reporter's own effect never counts
      const cand = rows[i].tx;
      if (cand.timestampMs <= (anchor.timestampMs) || cand.timestampMs > reporter.timestampMs) continue;
      if (accountKeyOf(cand) !== key) continue;
      expected += signedEffectPaise(cand);
    }

    const reported = reporter.balancePaise;
    const delta = reported - expected;
    if (Math.abs(delta) <= tolerance) return;
    out.push({
      ...(reporter.id != null ? { txId: reporter.id } : {}),
      key,
      expectedPaise: expected,
      reportedPaise: reported,
      deltaPaise: delta,
      atMs: reporter.timestampMs,
    });
  });

  // atMs descending; same-timestamp ties keep reporter input order descending.
  return out
    .map((d, i) => ({ d, i }))
    .sort((a, b) => b.d.atMs - a.d.atMs || b.i - a.i)
    .map(({ d }) => d);
}
