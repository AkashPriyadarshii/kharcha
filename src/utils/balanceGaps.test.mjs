import test from 'node:test';
import assert from 'node:assert/strict';
import {
  findBalanceGaps,
  gapTolerancePaise,
  balanceGapDismissalKey,
  MAX_GAP_DELTA_PAISE,
} from './balanceGaps.ts';
import { DEFAULT_TOLERANCE_PAISE } from './balanceDiscrepancy.ts';

const d = (over = {}) => ({
  key: 'HDFC-1234',
  expectedPaise: 100000,
  reportedPaise: 90000,
  deltaPaise: -10000,
  atMs: 1000,
  ...over,
});

test('gapTolerancePaise: paise units, floored at the ₹1 discrepancy tolerance, capped at ₹5', () => {
  assert.equal(DEFAULT_TOLERANCE_PAISE, 100); // ₹1 in paise (balanceDiscrepancy semantics)
  assert.equal(gapTolerancePaise(null), 100);
  assert.equal(gapTolerancePaise(undefined), 100);
  assert.equal(gapTolerancePaise(0), 100);
  assert.equal(gapTolerancePaise(-5000), 100);
  assert.equal(gapTolerancePaise(Number.NaN), 100);
  assert.equal(gapTolerancePaise(100_000), 100); // ₹1,000 balance -> 100 (floor)
  assert.equal(gapTolerancePaise(250_000), 250); // ₹2,500 -> 250 paise (₹2.50)
  assert.equal(gapTolerancePaise(500_000), 500); // ₹5,000 -> capped 500 paise (₹5)
  assert.equal(gapTolerancePaise(50_000_000), 500); // ₹5,00,000 -> still capped
});

test('persistent same-delta run across >=2 anchors collapses into ONE gap card', () => {
  const gaps = findBalanceGaps([
    d({ atMs: 3000 }),
    d({ atMs: 1000 }),
    d({ atMs: 2000 }),
    d({ key: 'ICICI-9999', deltaPaise: -5000, atMs: 1500 }), // singleton: no card
  ]);
  assert.equal(gaps.length, 1);
  assert.equal(gaps[0].key, 'HDFC-1234');
  assert.equal(gaps[0].deltaPaise, -10000);
  assert.equal(gaps[0].fromMs, 1000);
  assert.equal(gaps[0].toMs, 3000);
  assert.equal(gaps[0].anchorCount, 3);
});

test('a changed delta breaks the run; separate runs surface separately', () => {
  const gaps = findBalanceGaps([
    d({ atMs: 1000, deltaPaise: -10000 }),
    d({ atMs: 2000, deltaPaise: -10000 }),
    d({ atMs: 3000, deltaPaise: -4000 }),
    d({ atMs: 4000, deltaPaise: -4000 }),
  ]);
  // Newest run first (toMs desc), matching the inbox's newest-first order.
  assert.deepEqual(
    gaps.map((g) => [g.deltaPaise, g.fromMs, g.toMs]),
    [
      [-4000, 3000, 4000],
      [-10000, 1000, 2000],
    ],
  );
});

test('deltas within the balance-scaled tolerance, or above the ₹500 no-SMS cap, make no card', () => {
  // ₹2,500 balance -> tolerance 250 paise; a persistent 200-paise delta is noise.
  assert.deepEqual(
    findBalanceGaps([d({ deltaPaise: -200, atMs: 1 }), d({ deltaPaise: -200, atMs: 2 })], {
      balancePaiseByKey: { 'HDFC-1234': 250_000 },
    }),
    [],
  );
  // Persistent but larger than ₹500: not a small no-SMS txn; stays a plain
  // balance-mismatch row in the inbox, never a gap card.
  assert.equal(MAX_GAP_DELTA_PAISE, 50_000);
  assert.deepEqual(
    findBalanceGaps([d({ deltaPaise: -60000, atMs: 1 }), d({ deltaPaise: -60000, atMs: 2 })]),
    [],
  );
});

test('malformed rows are skipped; frozen input is not mutated', () => {
  const rows = Object.freeze([
    null,
    { key: '', deltaPaise: -1000, atMs: 1 },
    { key: 'K', deltaPaise: Number.NaN, atMs: 1 },
    Object.freeze(d({ key: 'K', deltaPaise: -1000, atMs: 1 })),
    Object.freeze(d({ key: 'K', deltaPaise: -1000, atMs: 2 })),
  ]);
  const gaps = findBalanceGaps(rows);
  assert.equal(gaps.length, 1);
  assert.equal(gaps[0].anchorCount, 2);
});

test('balanceGapDismissalKey is stable per account+window+delta', () => {
  const gap = findBalanceGaps([d({ atMs: 1000 }), d({ atMs: 2000 })])[0];
  assert.equal(balanceGapDismissalKey(gap), 'balance-gap:HDFC-1234:1000:-10000');
  assert.equal(balanceGapDismissalKey(null), null);
});
