import test from 'node:test';
import assert from 'node:assert/strict';
import { computeSpendingRhythm, intensityToLevel } from './rhythm.ts';

const DAY_MS = 24 * 60 * 60 * 1000;

test('computeSpendingRhythm: returns 30 cells, excludes income, and computes trend', () => {
  const nowMs = new Date(2026, 5, 30, 12, 0, 0).getTime();
  const txs = [
    // Last 7 days: 2000 paise
    { timestampMs: nowMs - 1 * DAY_MS, amountPaise: 1000, isIncome: false },
    { timestampMs: nowMs - 2 * DAY_MS, amountPaise: 1000, isIncome: false },
    { timestampMs: nowMs - 1 * DAY_MS, amountPaise: 5000, isIncome: true }, // ignored
    // Prior 7 days (days 8..14 ago): 1000 paise
    { timestampMs: nowMs - 8 * DAY_MS, amountPaise: 1000, isIncome: false },
  ];

  const res = computeSpendingRhythm(txs, 30, nowMs);
  assert.equal(res.cells.length, 30);
  assert.equal(res.last7Paise, 2000);
  assert.equal(res.prior7Paise, 1000);
  assert.equal(res.deltaPct, 100);
  assert.equal(res.trend, 'up');
  assert.ok(res.cells.every((c) => c.intensity >= 0 && c.intensity <= 1));
});

test('computeSpendingRhythm: stable trend when abs(deltaPct) < 10', () => {
  const nowMs = new Date(2026, 5, 30, 12, 0, 0).getTime();
  const txs = [
    { timestampMs: nowMs - 1 * DAY_MS, amountPaise: 1050, isIncome: false },
    { timestampMs: nowMs - 8 * DAY_MS, amountPaise: 1000, isIncome: false },
  ];
  const res = computeSpendingRhythm(txs, 30, nowMs);
  assert.equal(res.deltaPct, 5);
  assert.equal(res.trend, 'stable');
});

test('computeSpendingRhythm: down trend when spending drops >= 10%', () => {
  const nowMs = new Date(2026, 5, 30, 12, 0, 0).getTime();
  const txs = [
    { timestampMs: nowMs - 1 * DAY_MS, amountPaise: 500, isIncome: false },
    { timestampMs: nowMs - 8 * DAY_MS, amountPaise: 1000, isIncome: false },
  ];
  const res = computeSpendingRhythm(txs, 30, nowMs);
  assert.equal(res.deltaPct, -50);
  assert.equal(res.trend, 'down');
});

test('intensityToLevel: maps [0, 1] intensity to discrete 0..4 levels', () => {
  assert.equal(intensityToLevel(0), 0);
  assert.equal(intensityToLevel(-0.2), 0);
  assert.equal(intensityToLevel(0.01), 1);
  assert.equal(intensityToLevel(0.25), 1);
  assert.equal(intensityToLevel(0.26), 2);
  assert.equal(intensityToLevel(0.5), 2);
  assert.equal(intensityToLevel(0.51), 3);
  assert.equal(intensityToLevel(0.75), 3);
  assert.equal(intensityToLevel(0.76), 4);
  assert.equal(intensityToLevel(1), 4);
  assert.equal(intensityToLevel(1.5), 4);
  assert.equal(intensityToLevel(Number.NaN), 0);
  assert.equal(intensityToLevel(Number.POSITIVE_INFINITY), 0);
  assert.equal(intensityToLevel(Number.NEGATIVE_INFINITY), 0);
});

test('computeSpendingRhythm: empty or zero-amount transactions yield stable 0% delta and zero intensities', () => {
  const nowMs = new Date(2026, 5, 30, 12, 0, 0).getTime();
  const res = computeSpendingRhythm(
    [{ timestampMs: nowMs, amountPaise: 0, isIncome: false }],
    14,
    nowMs,
  );
  assert.equal(res.cells.length, 14);
  assert.equal(res.last7Paise, 0);
  assert.equal(res.prior7Paise, 0);
  assert.equal(res.deltaPct, 0);
  assert.equal(res.trend, 'stable');
  assert.ok(res.cells.every((c) => c.intensity === 0 && c.totalPaise === 0));
});

test('computeSpendingRhythm: prior7Paise === 0 with recent spend yields deltaPct 100 and up trend', () => {
  const nowMs = new Date(2026, 5, 30, 12, 0, 0).getTime();
  const res = computeSpendingRhythm(
    [{ timestampMs: nowMs - 1 * DAY_MS, amountPaise: 750, isIncome: false }],
    14,
    nowMs,
  );
  assert.equal(res.last7Paise, 750);
  assert.equal(res.prior7Paise, 0);
  assert.equal(res.deltaPct, 100);
  assert.equal(res.trend, 'up');
});
