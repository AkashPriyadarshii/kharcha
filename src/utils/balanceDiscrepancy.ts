// Expected-vs-reported balance reconciliation (flag only, never auto-correct).
// Rows are walked in (timestampMs, input-order) sequence. For each row that
// states a balance, expected = previous anchor on the same account (the last
// balance row strictly before the reporter's INDEX in that sequence, so an
// earlier-input snapshot at the SAME timestamp can anchor a later reporter)
// + signed effects of rows after the anchor index and before the reporter
// index. Flag when |reported - expected| > tolerance.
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

    // Previous anchor: latest stated-balance row for this key strictly
    // before the reporter INDEX in (timestampMs, input-order) sequence.
    // Same-timestamp rows earlier in input order therefore CAN anchor.
    let anchorPos = -1;
    for (let i = pos - 1; i >= 0; i--) {
      const cand = rows[i].tx;
      if (cand.isDeleted || cand.balancePaise == null) continue;
      if (accountKeyOf(cand) !== key) continue;
      anchorPos = i;
      break;
    }
    if (anchorPos < 0) return;
    const anchor = rows[anchorPos].tx;

    let expected = anchor.balancePaise as number;
    for (let i = anchorPos + 1; i < pos; i++) {
      const cand = rows[i].tx;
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
