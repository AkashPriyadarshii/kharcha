import test from 'node:test';
import assert from 'node:assert/strict';
import {
  detectSpendingBurst,
  detectLateNightSpend,
  detectWeeklySpike,
  LATE_NIGHT_EXEMPT_WORDS,
} from './conscience.ts';

const at = (y, m, d, h = 12, min = 0, sec = 0, ms = 0) =>
  new Date(y, m, d, h, min, sec, ms).getTime();
const tx = (timestampMs, paise, extra = {}) => ({
  amountPaise: paise,
  isIncome: false,
  category: 'Food',
  timestampMs,
  merchant: 'Shop',
  ...extra,
});
const MAX = Number.MAX_SAFE_INTEGER;

// ---------- detectSpendingBurst ----------

test('burst: fires above minCount with window bounds and total', () => {
  const t0 = at(2026, 3, 15, 9);
  const txs = [
    tx(t0, 1000),
    tx(t0 + 10 * 60_000, 2000),
    tx(t0 + 20 * 60_000, 3000),
    tx(at(2026, 3, 14, 9), 9999), // earlier singleton
  ];
  const out = detectSpendingBurst(txs, at(2026, 3, 15, 12), {
    minCount: 3,
    windowMs: 3_600_000,
  });
  assert.deepEqual(out, {
    count: 3,
    windowStartMs: t0,
    windowEndMs: t0 + 3_600_000,
    totalPaise: 6000,
  });
});

test('burst: below minCount returns null; spacing beyond window does not pair', () => {
  const t0 = at(2026, 3, 15, 9);
  const txs = [tx(t0, 1000), tx(t0 + 3_600_001, 1000)]; // 1ms past a 1h window
  assert.equal(
    detectSpendingBurst(txs, at(2026, 3, 15, 12), { minCount: 2, windowMs: 3_600_000 }),
    null,
  );
  const single = [tx(t0, 1000)];
  assert.equal(
    detectSpendingBurst(single, at(2026, 3, 15, 12), { minCount: 2, windowMs: 3_600_000 }),
    null,
  );
});

test('burst: window end is inclusive — txs exactly windowMs apart both count', () => {
  const t0 = at(2026, 3, 15, 9);
  const txs = [tx(t0, 1000), tx(t0 + 3_600_000, 2500)];
  const out = detectSpendingBurst(txs, at(2026, 3, 15, 12), {
    minCount: 2,
    windowMs: 3_600_000,
  });
  assert.deepEqual(out, {
    count: 2,
    windowStartMs: t0,
    windowEndMs: t0 + 3_600_000,
    totalPaise: 3500,
  });
});

test('burst: tie on count returns the earliest window; larger later cluster wins', () => {
  const a = at(2026, 3, 14, 9);
  const b = at(2026, 3, 15, 9);
  const tie = [
    tx(a, 100), tx(a + 60_000, 100),
    tx(b, 900), tx(b + 60_000, 900),
  ];
  const tieOut = detectSpendingBurst(tie, at(2026, 3, 15, 12), {
    minCount: 2,
    windowMs: 3_600_000,
  });
  assert.equal(tieOut.windowStartMs, a);
  assert.equal(tieOut.totalPaise, 200);

  const bigger = [...tie, tx(b + 120_000, 900)];
  const bigOut = detectSpendingBurst(bigger, at(2026, 3, 15, 12), {
    minCount: 2,
    windowMs: 3_600_000,
  });
  assert.equal(bigOut.windowStartMs, b);
  assert.equal(bigOut.count, 3);
  assert.equal(bigOut.totalPaise, 2700);
});

test('burst: unsorted input is sorted; transfer/deleted/income/future/zero rows excluded', () => {
  const t0 = at(2026, 3, 15, 9);
  const txs = [
    tx(t0 + 20 * 60_000, 3000),
    tx(t0, 1000),
    tx(t0 + 10 * 60_000, 2000),
    tx(t0 + 5 * 60_000, 77777, { category: 'Transfer' }),
    tx(t0 + 6 * 60_000, 77777, { paymentMethod: 'TRANSFER' }),
    tx(t0 + 7 * 60_000, 77777, { isDeleted: true }),
    tx(t0 + 8 * 60_000, 77777, { isIncome: true }),
    tx(t0 + 9 * 60_000, 0),
    tx(t0 + 9 * 60_000, Number.NaN),
    tx(at(2026, 3, 16, 9), 77777), // future vs nowMs
  ];
  const out = detectSpendingBurst(txs, at(2026, 3, 15, 12), {
    minCount: 3,
    windowMs: 3_600_000,
  });
  assert.deepEqual(out, {
    count: 3,
    windowStartMs: t0,
    windowEndMs: t0 + 3_600_000,
    totalPaise: 6000,
  });
});

test('burst: invalid opts return null', () => {
  const t0 = at(2026, 3, 15, 9);
  const txs = [tx(t0, 1000), tx(t0 + 1000, 1000)];
  const now = at(2026, 3, 15, 12);
  for (const opts of [
    { minCount: 1, windowMs: 1000 },
    { minCount: 0, windowMs: 1000 },
    { minCount: 2.5, windowMs: 1000 },
    { minCount: Number.NaN, windowMs: 1000 },
    { minCount: 2, windowMs: 0 },
    { minCount: 2, windowMs: -5 },
    { minCount: 2, windowMs: Number.NaN },
    { minCount: 2, windowMs: Number.POSITIVE_INFINITY },
  ]) {
    assert.equal(detectSpendingBurst(txs, now, opts), null);
  }
});

test('burst: window total overflowing safe integer returns null', () => {
  const t0 = at(2026, 3, 15, 9);
  const txs = [tx(t0, MAX), tx(t0 + 1000, 1)];
  assert.equal(
    detectSpendingBurst(txs, at(2026, 3, 15, 12), { minCount: 2, windowMs: 3_600_000 }),
    null,
  );
});

// ---------- detectLateNightSpend ----------

test('late-night: 23:00 and 04:59 count, 05:00 and 22:59 do not (defaults 23-05)', () => {
  const now = at(2026, 3, 15, 12); // Apr 15 noon; lookback = Apr 14 noon+
  const txs = [
    tx(at(2026, 3, 14, 23, 0), 1000),
    tx(at(2026, 3, 15, 4, 59), 2000),
    tx(at(2026, 3, 15, 5, 0), 77777),
    tx(at(2026, 3, 14, 22, 59), 77777),
  ];
  assert.deepEqual(detectLateNightSpend(txs, now), {
    count: 2,
    totalPaise: 3000,
    latestMs: at(2026, 3, 15, 4, 59),
  });
});

test('late-night: renewal/subscription/recharge merchants are exempt (case-insensitive)', () => {
  const now = at(2026, 3, 15, 12);
  const exempt = [
    tx(at(2026, 3, 14, 23, 30), 5000, { merchant: 'Monthly Renewal' }),
    tx(at(2026, 3, 15, 0, 30), 5000, { merchant: 'SUBSCRIPTION box' }),
    tx(at(2026, 3, 15, 1, 30), 5000, { merchant: 'Prepaid recharge' }),
  ];
  assert.equal(detectLateNightSpend(exempt, now), null);
  const mixed = [...exempt, tx(at(2026, 3, 15, 2, 0), 1500, { merchant: 'Cafe' })];
  assert.deepEqual(detectLateNightSpend(mixed, now), {
    count: 1,
    totalPaise: 1500,
    latestMs: at(2026, 3, 15, 2, 0),
  });
  assert.deepEqual([...LATE_NIGHT_EXEMPT_WORDS], ['renewal', 'subscription', 'recharge']);
});

test('late-night: missing merchant is not exempt', () => {
  const now = at(2026, 3, 15, 12);
  const bare = { amountPaise: 1200, isIncome: false, category: 'Food', timestampMs: at(2026, 3, 15, 3, 0) };
  assert.deepEqual(detectLateNightSpend([bare], now), {
    count: 1,
    totalPaise: 1200,
    latestMs: at(2026, 3, 15, 3, 0),
  });
});

test('late-night: lookback window is (now-lookback, now] — edge excluded, now included', () => {
  const now = at(2026, 3, 15, 4, 0); // edge = Apr 14 04:00
  const txs = [
    tx(at(2026, 3, 14, 4, 0, 0, 0), 1111), // exactly at edge: excluded
    tx(at(2026, 3, 14, 4, 0, 0, 1), 2222), // 1ms inside: included
    tx(now, 3333), // exactly now: included
  ];
  assert.deepEqual(detectLateNightSpend(txs, now), {
    count: 2,
    totalPaise: 5555,
    latestMs: now,
  });
});

test('late-night: invalid hours or lookback return null', () => {
  const now = at(2026, 3, 15, 12);
  const txs = [tx(at(2026, 3, 15, 3, 0), 1000)];
  for (const opts of [
    { startHour: 24 },
    { startHour: -1 },
    { startHour: 2.5 },
    { endHour: 24 },
    { endHour: -1 },
    { endHour: 4.5 },
    { lookbackMs: 0 },
    { lookbackMs: -1000 },
    { lookbackMs: Number.NaN },
  ]) {
    assert.equal(detectLateNightSpend(txs, now, opts), null);
  }
});

test('late-night: zero qualifying rows returns null; custom wrap and non-wrap ranges', () => {
  const now = at(2026, 3, 15, 12);
  assert.equal(detectLateNightSpend([tx(at(2026, 3, 15, 10, 0), 1000)], now), null);
  assert.equal(detectLateNightSpend([], now), null);

  const wrap = [
    tx(at(2026, 3, 14, 22, 0), 100), // in [22,6)
    tx(at(2026, 3, 15, 5, 59), 200), // in
    tx(at(2026, 3, 15, 6, 0), 77777), // out
  ];
  assert.deepEqual(detectLateNightSpend(wrap, now, { startHour: 22, endHour: 6 }), {
    count: 2,
    totalPaise: 300,
    latestMs: at(2026, 3, 15, 5, 59),
  });

  const plain = [
    tx(at(2026, 3, 15, 2, 0), 400), // in [1,4)
    tx(at(2026, 3, 15, 0, 30), 77777), // out
    tx(at(2026, 3, 15, 5, 0), 77777), // out
  ];
  assert.deepEqual(detectLateNightSpend(plain, now, { startHour: 1, endHour: 4 }), {
    count: 1,
    totalPaise: 400,
    latestMs: at(2026, 3, 15, 2, 0),
  });
});

test('late-night: transfer/deleted/income/future rows excluded; total overflow null', () => {
  const now = at(2026, 3, 15, 12);
  const txs = [
    tx(at(2026, 3, 15, 3, 0), 1000),
    tx(at(2026, 3, 15, 3, 10), 77777, { category: 'Transfer' }),
    tx(at(2026, 3, 15, 3, 20), 77777, { paymentMethod: 'TRANSFER' }),
    tx(at(2026, 3, 15, 3, 30), 77777, { isDeleted: true }),
    tx(at(2026, 3, 15, 3, 40), 77777, { isIncome: true }),
    tx(at(2026, 3, 15, 23, 0), 77777), // future vs now
  ];
  assert.deepEqual(detectLateNightSpend(txs, now), {
    count: 1,
    totalPaise: 1000,
    latestMs: at(2026, 3, 15, 3, 0),
  });

  const big = [tx(at(2026, 3, 15, 3, 0), MAX), tx(at(2026, 3, 15, 3, 30), 1)];
  assert.equal(detectLateNightSpend(big, now), null);
});

// ---------- detectWeeklySpike ----------
// NOW = Wed Apr 15 2026 noon. Current week starts Mon Apr 13.
// Prior complete weeks start Apr 6 (-1), Mar 30 (-2), Mar 23 (-3), Mar 16 (-4), Mar 9 (-5).
const W_NOW = at(2026, 3, 15, 12);
const CUR = at(2026, 3, 14, 12); // current week
const W1 = at(2026, 3, 7, 12);
const W2 = at(2026, 2, 31, 12);
const W3 = at(2026, 2, 24, 12);
const W4 = at(2026, 2, 17, 12);
const W5 = at(2026, 2, 10, 12);

test('weekly: fires at exactly 1.5x usual on a partial current week', () => {
  const txs = [tx(W1, 10000), tx(W2, 10000), tx(CUR, 15000)];
  assert.deepEqual(detectWeeklySpike(txs, W_NOW), {
    currentWeekPaise: 15000,
    usualWeekPaise: 10000,
    excessPaise: 5000,
    pctOver: 50,
  });
});

test('weekly: no fire below 1.5x (1.49x and 1 paise under)', () => {
  const base = [tx(W1, 10000), tx(W2, 10000)];
  assert.equal(detectWeeklySpike([...base, tx(CUR, 14900)], W_NOW), null);
  assert.equal(detectWeeklySpike([...base, tx(CUR, 14999)], W_NOW), null);
});

test('weekly: floor-mean usual and half-up pctOver', () => {
  // baselines 10001 + 10000 -> floor mean 10000; current 15555 -> excess 5555 -> 56%
  const txs = [tx(W1, 10001), tx(W2, 10000), tx(CUR, 15555)];
  assert.deepEqual(detectWeeklySpike(txs, W_NOW), {
    currentWeekPaise: 15555,
    usualWeekPaise: 10000,
    excessPaise: 5555,
    pctOver: 56,
  });
});

test('weekly: fewer than 2 baseline weeks (or only a week-5 row) returns null', () => {
  assert.equal(detectWeeklySpike([tx(W1, 10000), tx(CUR, 99999)], W_NOW), null);
  assert.equal(detectWeeklySpike([tx(CUR, 99999)], W_NOW), null);
  // Week -5 is outside the 4-week baseline window: only 1 baseline in-window.
  assert.equal(
    detectWeeklySpike([tx(W1, 10000), tx(W5, 10000), tx(CUR, 99999)], W_NOW),
    null,
  );
  // Zero-spend counted rows do not create a baseline week.
  assert.equal(
    detectWeeklySpike([tx(W1, 10000), tx(W2, 0), tx(CUR, 99999)], W_NOW),
    null,
  );
});

test('weekly: baselines are the up-to-4 prior complete weeks with spend (week-5 ignored)', () => {
  const txs = [
    tx(W1, 10000), tx(W2, 10000), tx(W3, 10000), tx(W4, 10000),
    tx(W5, 999999),
    tx(CUR, 15000),
  ];
  assert.deepEqual(detectWeeklySpike(txs, W_NOW), {
    currentWeekPaise: 15000,
    usualWeekPaise: 10000,
    excessPaise: 5000,
    pctOver: 50,
  });
});

test('weekly: level-shift suppression — previous week at/above 1.5x usual suppresses', () => {
  // baselines [15000, 5000, 10000, 10000] -> usual 10000; prev 15000*2 >= 3*10000.
  const suppressed = [
    tx(W1, 15000), tx(W2, 5000), tx(W3, 10000), tx(W4, 10000),
    tx(CUR, 20000),
  ];
  assert.equal(detectWeeklySpike(suppressed, W_NOW), null);

  // Just below: prev 14999*2 < 3*10000 -> not suppressed, spike fires.
  const firing = [
    tx(W1, 14999), tx(W2, 5001), tx(W3, 10000), tx(W4, 10000),
    tx(CUR, 15000),
  ];
  assert.deepEqual(detectWeeklySpike(firing, W_NOW), {
    currentWeekPaise: 15000,
    usualWeekPaise: 10000,
    excessPaise: 5000,
    pctOver: 50,
  });
});

test('weekly: transfer/deleted/income/future rows never count in current or baselines', () => {
  const txs = [
    tx(W1, 10000), tx(W2, 10000),
    tx(W1, 88888, { isDeleted: true }),
    tx(W2, 88888, { category: 'Transfer' }),
    tx(CUR, 15000),
    tx(CUR, 88888, { paymentMethod: 'TRANSFER' }),
    tx(CUR, 88888, { isIncome: true }),
    tx(at(2026, 3, 16, 12), 88888), // future Monday
  ];
  assert.deepEqual(detectWeeklySpike(txs, W_NOW), {
    currentWeekPaise: 15000,
    usualWeekPaise: 10000,
    excessPaise: 5000,
    pctOver: 50,
  });
});

test('weekly: empty current week returns null; overflowing week sum returns null', () => {
  assert.equal(detectWeeklySpike([tx(W1, 10000), tx(W2, 10000)], W_NOW), null);
  const overflow = [
    tx(W1, MAX), tx(W1, 1), tx(W2, 10000), tx(CUR, 15000),
  ];
  assert.equal(detectWeeklySpike(overflow, W_NOW), null);
});

test('weekly: Monday-start weeks across the Dec-Jan year boundary', () => {
  // NOW = Fri Jan 2 2026 noon; current week starts Mon Dec 29 2025.
  // Dec 28 (Sun) belongs to week -1, Dec 29 00:00 to the current week.
  const now = at(2026, 0, 2, 12);
  const txs = [
    tx(at(2025, 11, 28, 12), 10000), // week -1 (Sun)
    tx(at(2025, 11, 16, 12), 10000), // week -2
    tx(at(2025, 11, 29, 0, 0), 14000), // current week, first minute
    tx(at(2026, 0, 1, 12), 1000), // current week, new year
  ];
  assert.deepEqual(detectWeeklySpike(txs, now), {
    currentWeekPaise: 15000,
    usualWeekPaise: 10000,
    excessPaise: 5000,
    pctOver: 50,
  });
});
