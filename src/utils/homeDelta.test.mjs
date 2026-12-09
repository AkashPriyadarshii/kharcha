import test from 'node:test';
import assert from 'node:assert/strict';
import { samePointLastMonthDelta } from './homeDelta.ts';

const MAX = Number.MAX_SAFE_INTEGER;
const at = (y, m, day, h = 12, min = 0, s = 0, ms = 0) => new Date(y, m, day, h, min, s, ms).getTime();

let seq = 0;
function tx(timestampMs, amountPaise, extra = {}) {
  seq += 1;
  return {
    id: seq,
    amountPaise,
    isIncome: false,
    category: 'Food',
    paymentMethod: 'UPI',
    isDeleted: false,
    timestampMs,
    ...extra,
  };
}

test('samePointLastMonthDelta: basic delta compares this month to date with last month same point', () => {
  // Now: 15 Jun 2026, noon.
  const now = at(2026, 5, 15, 12);
  const result = samePointLastMonthDelta(
    [
      tx(at(2026, 5, 10, 9), 10_000), // current month
      tx(at(2026, 5, 15, 11), 5_000), // current, before now
      tx(at(2026, 5, 15, 13), 7_777), // future today -> excluded
      tx(at(2026, 5, 16, 9), 8_888), // future this month -> excluded
      tx(at(2026, 4, 10, 9), 4_000), // last month, before same point
      tx(at(2026, 4, 15, 11), 1_000), // last month, before same point
      tx(at(2026, 4, 15, 13), 9_999), // last month, after same point -> excluded
      tx(at(2026, 4, 16, 9), 6_666), // last month, after same point -> excluded
      tx(at(2026, 3, 20, 9), 5_555), // two months ago -> excluded from both
    ],
    now,
  );
  assert.deepEqual(result, {
    currentPaise: 15_000,
    lastMonthPaise: 5_000,
    deltaPaise: 10_000,
    hasLastMonth: true,
  });
});

test('samePointLastMonthDelta: spending less than same point last month gives a negative delta', () => {
  const now = at(2026, 5, 15, 12);
  const result = samePointLastMonthDelta(
    [tx(at(2026, 5, 3, 9), 2_000), tx(at(2026, 4, 3, 9), 9_000)],
    now,
  );
  assert.deepEqual(result, {
    currentPaise: 2_000,
    lastMonthPaise: 9_000,
    deltaPaise: -7_000,
    hasLastMonth: true,
  });
});

test('samePointLastMonthDelta: no counted rows last month hides the delta (zeros, hasLastMonth false)', () => {
  const now = at(2026, 5, 15, 12);
  const result = samePointLastMonthDelta([tx(at(2026, 5, 3, 9), 2_000)], now);
  assert.deepEqual(result, {
    currentPaise: 2_000,
    lastMonthPaise: 0,
    deltaPaise: 2_000,
    hasLastMonth: false,
  });
  assert.deepEqual(samePointLastMonthDelta([], now), {
    currentPaise: 0,
    lastMonthPaise: 0,
    deltaPaise: 0,
    hasLastMonth: false,
  });
});

test('samePointLastMonthDelta: window boundaries are inclusive at month start, now, and the same point', () => {
  const now = at(2026, 5, 15, 12);
  const result = samePointLastMonthDelta(
    [
      tx(at(2026, 5, 1, 0), 100), // exactly this month start
      tx(now, 200), // exactly now
      tx(at(2026, 4, 1, 0), 300), // exactly last month start
      tx(at(2026, 4, 15, 12), 400), // exactly the same point last month
      tx(at(2026, 4, 15, 12, 0, 0, 1), 999), // 1ms after the same point -> excluded
    ],
    now,
  );
  assert.deepEqual(result, {
    currentPaise: 300,
    lastMonthPaise: 700,
    deltaPaise: -400,
    hasLastMonth: true,
  });
});

test('samePointLastMonthDelta: Mar 31 clamps to the full last month ending Feb 28 (2026)', () => {
  // Now: 31 Mar 2026, noon. Elapsed (30d12h) overshoots February, so the
  // last window ends at the last ms of Feb 2026 (28 Feb 23:59:59.999 local).
  const now = at(2026, 2, 31, 12);
  const result = samePointLastMonthDelta(
    [
      tx(at(2026, 2, 30, 9), 1_000), // current month
      tx(at(2026, 1, 27, 9), 2_000), // last month
      tx(at(2026, 1, 28, 23), 3_000), // Feb 28 late evening: still last month (clamped end)
      tx(at(2026, 2, 1, 0), 4_000), // 1 Mar belongs to current month, never last
    ],
    now,
  );
  assert.deepEqual(result, {
    currentPaise: 5_000,
    lastMonthPaise: 5_000,
    deltaPaise: 0,
    hasLastMonth: true,
  });
});

test('samePointLastMonthDelta: Mar 30 also clamps to end of Feb 28, not Feb 28 noon', () => {
  const now = at(2026, 2, 30, 12);
  const result = samePointLastMonthDelta(
    [tx(at(2026, 2, 5, 9), 500), tx(at(2026, 1, 28, 23), 700), tx(at(2026, 1, 28, 11), 300)],
    now,
  );
  assert.deepEqual(result, {
    currentPaise: 500,
    lastMonthPaise: 1_000,
    deltaPaise: -500,
    hasLastMonth: true,
  });
});

test('samePointLastMonthDelta: Feb 28 same point excludes Jan 29-31 rows (incl. Jan 31)', () => {
  // Now: 28 Feb 2026, noon. Same point last month is 28 Jan noon, so a
  // Jan 31 row is after the same point and must not count.
  const now = at(2026, 1, 28, 12);
  const result = samePointLastMonthDelta(
    [
      tx(at(2026, 1, 10, 9), 1_000), // current month
      tx(at(2026, 0, 27, 9), 2_000), // last month, before same point
      tx(at(2026, 0, 28, 11), 3_000), // last month, before same point
      tx(at(2026, 0, 28, 13), 9_999), // after same point -> excluded
      tx(at(2026, 0, 31, 9), 8_888), // Jan 31 -> after same point -> excluded
    ],
    now,
  );
  assert.deepEqual(result, {
    currentPaise: 1_000,
    lastMonthPaise: 5_000,
    deltaPaise: -4_000,
    hasLastMonth: true,
  });
});

test('samePointLastMonthDelta: Jan 31 compares with Dec 31 same point (31-to-31, no clamp)', () => {
  const now = at(2026, 0, 31, 12);
  const result = samePointLastMonthDelta(
    [
      tx(at(2026, 0, 31, 11), 1_000), // current, before now
      tx(at(2025, 11, 31, 11), 2_000), // last month same point, before
      tx(at(2025, 11, 31, 13), 9_999), // after same point -> excluded
    ],
    now,
  );
  assert.deepEqual(result, {
    currentPaise: 1_000,
    lastMonthPaise: 2_000,
    deltaPaise: -1_000,
    hasLastMonth: true,
  });
});

test('samePointLastMonthDelta: leap-year Feb 29 is the clamp end for Mar 31 2024, and Feb 29 same point is Jan 29', () => {
  const mar31 = at(2024, 2, 31, 12);
  assert.deepEqual(
    samePointLastMonthDelta(
      [tx(at(2024, 2, 2, 9), 100), tx(at(2024, 1, 29, 23), 400), tx(at(2024, 2, 1, 0), 900)],
      mar31,
    ),
    { currentPaise: 1_000, lastMonthPaise: 400, deltaPaise: 600, hasLastMonth: true },
  );
  const feb29 = at(2024, 1, 29, 12);
  assert.deepEqual(
    samePointLastMonthDelta(
      [tx(at(2024, 1, 29, 11), 100), tx(at(2024, 0, 29, 11), 200), tx(at(2024, 0, 30, 9), 999)],
      feb29,
    ),
    { currentPaise: 100, lastMonthPaise: 200, deltaPaise: -100, hasLastMonth: true },
  );
});

test('samePointLastMonthDelta: January compares with December of the previous year', () => {
  const now = at(2026, 0, 15, 12);
  const result = samePointLastMonthDelta(
    [
      tx(at(2026, 0, 14, 9), 1_000),
      tx(at(2025, 11, 14, 9), 2_500),
      tx(at(2025, 11, 16, 9), 9_999), // after Dec 15 same point -> excluded
    ],
    now,
  );
  assert.deepEqual(result, {
    currentPaise: 1_000,
    lastMonthPaise: 2_500,
    deltaPaise: -1_500,
    hasLastMonth: true,
  });
});

test('samePointLastMonthDelta: forecast counted-spend rules exclude transfer, deleted, income and bad amounts', () => {
  const now = at(2026, 5, 15, 12);
  const excluded = [
    tx(at(2026, 4, 10, 9), 10_000, { category: 'Transfer' }),
    tx(at(2026, 4, 10, 9), 10_000, { paymentMethod: 'TRANSFER' }),
    tx(at(2026, 4, 10, 9), 10_000, { isDeleted: true }),
    tx(at(2026, 4, 10, 9), 10_000, { isIncome: true }),
    tx(at(2026, 4, 10, 9), 0),
    tx(at(2026, 4, 10, 9), -500),
    tx(at(2026, 4, 10, 9), Number.NaN),
    tx(at(2026, 4, 10, 9), Number.POSITIVE_INFINITY),
    tx(at(2026, 5, 10, 9), 10_000, { category: 'Transfer' }),
    tx(at(2026, 5, 10, 9), 10_000, { isDeleted: true }),
    tx(at(2026, 5, 10, 9), 10_000, { isIncome: true }),
  ];
  // Only-excluded last-month rows must not flip hasLastMonth on.
  assert.deepEqual(samePointLastMonthDelta(excluded, now), {
    currentPaise: 0,
    lastMonthPaise: 0,
    deltaPaise: 0,
    hasLastMonth: false,
  });
  assert.deepEqual(
    samePointLastMonthDelta(
      [...excluded, tx(at(2026, 5, 10, 9), 700), tx(at(2026, 4, 10, 9), 300)],
      now,
    ),
    { currentPaise: 700, lastMonthPaise: 300, deltaPaise: 400, hasLastMonth: true },
  );
});

test('samePointLastMonthDelta: invalid nowMs returns null, never a fabricated comparison', () => {
  const rows = [tx(at(2026, 5, 10, 9), 100)];
  for (const bad of [Number.NaN, Number.POSITIVE_INFINITY, Number.NEGATIVE_INFINITY, 1.5, MAX + 1]) {
    assert.equal(samePointLastMonthDelta(rows, bad), null);
  }
  assert.equal(samePointLastMonthDelta(rows, undefined), null);
  assert.equal(samePointLastMonthDelta(rows, '2026-06-15'), null);
});
