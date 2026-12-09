import test from 'node:test';
import assert from 'node:assert/strict';
import { budgetWindowFor, budgetUsage } from './budgetWindows.ts';

const MAX = Number.MAX_SAFE_INTEGER;
const at = (y, m, day, h = 12, min = 0, s = 0, ms = 0) => new Date(y, m, day, h, min, s, ms).getTime();

test('budgetWindowFor: cycleStartDay 1 is the calendar month (local time)', () => {
  assert.deepEqual(budgetWindowFor(at(2026, 2, 15), 1), {
    startMs: new Date(2026, 2, 1).getTime(),
    endMsExclusive: new Date(2026, 3, 1).getTime(),
  });
  // December rolls into January of the next year.
  assert.deepEqual(budgetWindowFor(at(2026, 11, 15), 1), {
    startMs: new Date(2026, 11, 1).getTime(),
    endMsExclusive: new Date(2027, 0, 1).getTime(),
  });
});

test('budgetWindowFor: startDay 15 mid-month before the 15th belongs to the window started previous month', () => {
  assert.deepEqual(budgetWindowFor(at(2026, 2, 10), 15), {
    startMs: new Date(2026, 1, 15).getTime(),
    endMsExclusive: new Date(2026, 2, 15).getTime(),
  });
  // January before the 15th reaches back into December of the previous year.
  assert.deepEqual(budgetWindowFor(at(2026, 0, 10), 15), {
    startMs: new Date(2025, 11, 15).getTime(),
    endMsExclusive: new Date(2026, 0, 15).getTime(),
  });
});

test('budgetWindowFor: on/after the cycle day belongs to the window starting that cycle day', () => {
  assert.deepEqual(budgetWindowFor(at(2026, 2, 20), 15), {
    startMs: new Date(2026, 2, 15).getTime(),
    endMsExclusive: new Date(2026, 3, 15).getTime(),
  });
});

test('budgetWindowFor: exactly at startMs belongs to the new window; 1ms before belongs to the previous', () => {
  const start = new Date(2026, 2, 15).getTime();
  assert.deepEqual(budgetWindowFor(start, 15), {
    startMs: start,
    endMsExclusive: new Date(2026, 3, 15).getTime(),
  });
  assert.deepEqual(budgetWindowFor(start - 1, 15), {
    startMs: new Date(2026, 1, 15).getTime(),
    endMsExclusive: start,
  });
});

test('budgetWindowFor: cycleStartDay 28 works in a 28-day February (2026)', () => {
  assert.deepEqual(budgetWindowFor(at(2026, 1, 27), 28), {
    startMs: new Date(2026, 0, 28).getTime(),
    endMsExclusive: new Date(2026, 1, 28).getTime(),
  });
  assert.deepEqual(budgetWindowFor(at(2026, 1, 28), 28), {
    startMs: new Date(2026, 1, 28).getTime(),
    endMsExclusive: new Date(2026, 2, 28).getTime(),
  });
});

test('budgetWindowFor: invalid cycleStartDay or nowMs returns null, never a guessed window', () => {
  const now = at(2026, 2, 15);
  for (const bad of [0, 29, -1, 31, 1.5, Number.NaN, Number.POSITIVE_INFINITY]) {
    assert.equal(budgetWindowFor(now, bad), null);
  }
  for (const bad of [Number.NaN, Number.POSITIVE_INFINITY, Number.NEGATIVE_INFINITY, 1.5, MAX + 1]) {
    assert.equal(budgetWindowFor(bad, 15), null);
  }
  assert.equal(budgetWindowFor(undefined, 15), null);
  assert.equal(budgetWindowFor(now, '15'), null);
});

test('budgetUsage: pctFloored floors (99.6% -> 99) and may exceed 100', () => {
  assert.deepEqual(budgetUsage(9960, 10000, 0, 10000), { pctFloored: 99, isOver: false, warn: true });
  assert.deepEqual(budgetUsage(0, 10000, 0, 10000), { pctFloored: 0, isOver: false, warn: false });
  assert.deepEqual(budgetUsage(15000, 10000, 0, 10000), { pctFloored: 150, isOver: true, warn: true });
});

test('budgetUsage: over only when spent > limit (spent == limit is 100% but not over)', () => {
  assert.deepEqual(budgetUsage(10000, 10000, 9000, 10000), { pctFloored: 100, isOver: false, warn: false });
  // limit + 1 paise: floor still reads 100, but it IS over.
  assert.deepEqual(budgetUsage(10001, 10000, 9000, 10000), { pctFloored: 100, isOver: true, warn: false });
  assert.deepEqual(budgetUsage(9999, 10000, 9000, 10000), { pctFloored: 99, isOver: false, warn: false });
});

test('budgetUsage: warn at >=80% used while <80% elapsed, exact at both 80% edges', () => {
  // spent exactly 80%, elapsed 79% (window 10000) -> warn.
  assert.deepEqual(budgetUsage(8000, 10000, 7900, 10000), { pctFloored: 80, isOver: false, warn: true });
  // spent exactly 80%, elapsed exactly 80% -> no warn (pace is on track).
  assert.deepEqual(budgetUsage(8000, 10000, 8000, 10000), { pctFloored: 80, isOver: false, warn: false });
  // 1ms of elapsed before the 80% edge still warns.
  assert.deepEqual(budgetUsage(8000, 10000, 7999, 10000), { pctFloored: 80, isOver: false, warn: true });
  // spent 1 paise below 80% never warns, even at 0% elapsed.
  assert.deepEqual(budgetUsage(7999, 10000, 0, 10000), { pctFloored: 79, isOver: false, warn: false });
  assert.deepEqual(budgetUsage(7999, 10000, 7999, 10000), { pctFloored: 79, isOver: false, warn: false });
  // spent 1 paise above 80% warns.
  assert.deepEqual(budgetUsage(8001, 10000, 0, 10000), { pctFloored: 80, isOver: false, warn: true });
});

test('budgetUsage: elapsedMs is clamped to [0, windowMs] (negative -> 0, beyond window -> window)', () => {
  // Negative elapsed clamps to 0, which is <80% elapsed, so 80% spent warns.
  assert.deepEqual(budgetUsage(8000, 10000, -1, 10000), { pctFloored: 80, isOver: false, warn: true });
  assert.deepEqual(budgetUsage(8000, 10000, -999999, 10000), { pctFloored: 80, isOver: false, warn: true });
  // Beyond the window clamps to the full window (100% elapsed), so no warn.
  assert.deepEqual(budgetUsage(8000, 10000, 10001, 10000), { pctFloored: 80, isOver: false, warn: false });
  assert.deepEqual(budgetUsage(8000, 10000, 10000, 10000), { pctFloored: 80, isOver: false, warn: false });
});

test('budgetUsage: zero limit is a real reading, not null (spent>0 -> pct capped at 100 display + isOver carries truth; spent==0 -> 0%)', () => {
  // Rollover can floor the effective limit to 0: that must read over-limit,
  // not the old null fallback that rendered as "of ₹0 0%".
  assert.deepEqual(budgetUsage(500, 0, 0, 10000), { pctFloored: 100, isOver: true, warn: false });
  assert.deepEqual(budgetUsage(1, 0, 5000, 10000), { pctFloored: 100, isOver: true, warn: false });
  assert.deepEqual(budgetUsage(50000, 0, 10000, 10000), { pctFloored: 100, isOver: true, warn: false });
  assert.deepEqual(budgetUsage(0, 0, 0, 10000), { pctFloored: 0, isOver: false, warn: false });
  assert.deepEqual(budgetUsage(0, 0, 10000, 10000), { pctFloored: 0, isOver: false, warn: false });
  // Invalid companions still null even at a zero limit.
  assert.equal(budgetUsage(500, 0, 0, 0), null);
  assert.equal(budgetUsage(-1, 0, 0, 10000), null);
  assert.equal(budgetUsage(500, 0, Number.NaN, 10000), null);
  assert.equal(budgetUsage(0, -5, 0, 10000), null);
});

test('budgetUsage: invalid limit/spent/window/elapsed returns null, never a fabricated 0%', () => {
  for (const badLimit of [-1, 1.5, Number.NaN, Number.POSITIVE_INFINITY, MAX + 1]) {
    assert.equal(budgetUsage(5000, badLimit, 0, 10000), null);
  }
  for (const badSpent of [-1, 1.5, Number.NaN, Number.POSITIVE_INFINITY, MAX + 1]) {
    assert.equal(budgetUsage(badSpent, 10000, 0, 10000), null);
  }
  for (const badWindow of [0, -100, 1.5, Number.NaN, Number.POSITIVE_INFINITY]) {
    assert.equal(budgetUsage(5000, 10000, 0, badWindow), null);
  }
  for (const badElapsed of [Number.NaN, Number.POSITIVE_INFINITY, 1.5, MAX + 1]) {
    assert.equal(budgetUsage(5000, 10000, badElapsed, 10000), null);
  }
  assert.equal(budgetUsage(undefined, 10000, 0, 10000), null);
  assert.equal(budgetUsage(5000, undefined, 0, 10000), null);
});

test('budgetUsage: BigInt cross-multiplication stays exact at MAX_SAFE_INTEGER +-1 boundaries', () => {
  // Smallest spent with spent*100 >= 80*MAX is 7205759403792793 (0.8*MAX = ...792.8).
  assert.deepEqual(budgetUsage(7205759403792793, MAX, 0, 100), { pctFloored: 80, isOver: false, warn: true });
  assert.deepEqual(budgetUsage(7205759403792792, MAX, 0, 100), { pctFloored: 79, isOver: false, warn: false });
  assert.deepEqual(budgetUsage(MAX, MAX, 0, 100), { pctFloored: 100, isOver: false, warn: true });
  // Elapsed edge with window = MAX: 80% of MAX = 7205759403792792.8, so ...792 is <80% elapsed, ...793 is not.
  assert.deepEqual(budgetUsage(8000, 10000, 7205759403792792, MAX), { pctFloored: 80, isOver: false, warn: true });
  assert.deepEqual(budgetUsage(8000, 10000, 7205759403792793, MAX), { pctFloored: 80, isOver: false, warn: false });
});
