import test from 'node:test';
import assert from 'node:assert/strict';
import { computeConsistencyScore } from './consistency.ts';

function localTimestamp(year, month, day, hour = 12, minute = 0) {
  return new Date(year, month - 1, day, hour, minute, 0, 0).getTime();
}

test('computeConsistencyScore: 0 transactions returns Fresh slate', () => {
  const nowMs = localTimestamp(2026, 12, 5, 18, 0);
  const res = computeConsistencyScore([], 14, nowMs);
  assert.deepEqual(res, {
    activeDays: 0,
    windowDays: 14,
    scorePct: 0,
    label: 'Fresh slate',
  });
});

test('computeConsistencyScore: multiple transactions on the same day count once', () => {
  const nowMs = localTimestamp(2026, 12, 5, 20, 0);
  const txs = [
    { timestampMs: localTimestamp(2026, 12, 5, 8, 15) },
    { timestampMs: localTimestamp(2026, 12, 5, 13, 30) },
    { timestampMs: localTimestamp(2026, 12, 5, 19, 45) },
  ];
  const res = computeConsistencyScore(txs, 14, nowMs);
  assert.deepEqual(res, {
    activeDays: 1,
    windowDays: 14,
    scorePct: 7,
    label: 'Warming up',
  });
});

test('computeConsistencyScore: distinct days within window and ignores out-of-window days', () => {
  const nowMs = localTimestamp(2026, 12, 14, 15, 0);
  // 14-day window ending 2026-12-14 covers 2026-12-01 through 2026-12-14 inclusive.
  const txs = [
    { timestampMs: localTimestamp(2026, 11, 30, 23, 59) }, // outside window (15 days ago)
    { timestampMs: localTimestamp(2026, 12, 1, 9, 0) },   // day 1
    { timestampMs: localTimestamp(2026, 12, 2, 10, 0) },  // day 2
    { timestampMs: localTimestamp(2026, 12, 4, 11, 0) },  // day 3
    { timestampMs: localTimestamp(2026, 12, 6, 12, 0) },  // day 4
    { timestampMs: localTimestamp(2026, 12, 8, 13, 0) },  // day 5
    { timestampMs: localTimestamp(2026, 12, 10, 14, 0) }, // day 6
  ];
  const building = computeConsistencyScore(txs, 14, nowMs);
  assert.deepEqual(building, {
    activeDays: 6,
    windowDays: 14,
    scorePct: 43,
    label: 'Building momentum',
  });

  const steadyTxs = [
    ...txs,
    { timestampMs: localTimestamp(2026, 12, 11, 9, 0) },  // day 7
    { timestampMs: localTimestamp(2026, 12, 12, 9, 0) },  // day 8
    { timestampMs: localTimestamp(2026, 12, 13, 9, 0) },  // day 9
    { timestampMs: localTimestamp(2026, 12, 14, 9, 0) },  // day 10
    { timestampMs: localTimestamp(2026, 12, 3, 9, 0) },   // day 11
  ];
  const steady = computeConsistencyScore(steadyTxs, 14, nowMs);
  assert.deepEqual(steady, {
    activeDays: 11,
    windowDays: 14,
    scorePct: 79,
    label: 'Steady rhythm',
  });
});

test('computeConsistencyScore: handles NaN/Infinity windowDays safely', () => {
  const nowMs = localTimestamp(2026, 12, 14, 15, 0);
  const txs = [{ timestampMs: nowMs }];
  assert.deepEqual(computeConsistencyScore(txs, Number.NaN, nowMs), {
    activeDays: 0,
    windowDays: 0,
    scorePct: 0,
    label: 'Fresh slate',
  });
  assert.deepEqual(computeConsistencyScore(txs, Number.POSITIVE_INFINITY, nowMs), {
    activeDays: 0,
    windowDays: 0,
    scorePct: 0,
    label: 'Fresh slate',
  });
});
