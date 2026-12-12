// Behavioral equivalence for the computeEffectiveBudget precomputed
// overload: overload + test-side aggregation must equal the legacy
// 3-arg scan for every deterministic case below. The aggregation here
// is an independent tiny loop (not imported from production code):
// bucket by cycleStartDay x trimmedCategory with
// {cur, curPoison, prev, prevPoison}, accumulated in ledger order,
// replicating countedSpendPaise prefix-poison (a running sum that is
// not a safe integer poisons its bucket permanently). Windows come
// from the shared budgetWindowFor oracle the util itself uses.
import test from 'node:test';
import assert from 'node:assert/strict';
import { computeEffectiveBudget } from './budgetRollover.ts';
import { budgetWindowFor } from './budgetWindows.ts';

const MAX = Number.MAX_SAFE_INTEGER;
const at = (y, m, day, h = 12, min = 0, s = 0, ms = 0) => new Date(y, m, day, h, min, s, ms).getTime();
// now = 15 Mar 2026 midday (local, clear of DST edges).
const NOW = at(2026, 2, 15);
const MAR1 = new Date(2026, 2, 1).getTime();
const FEB1 = new Date(2026, 1, 1).getTime();

const tx = (over = {}) => ({
  amountPaise: 1000,
  isIncome: false,
  category: 'Food',
  timestampMs: at(2026, 2, 10),
  ...over,
});
const row = (over = {}) => ({
  category: 'Food',
  basePaise: 10000,
  rolloverEnabled: false,
  cycleStartDay: 1,
  createdAtMs: at(2026, 0, 15),
  ...over,
});

function buildBuckets(rows, txs, nowMs) {
  const windows = new Map();
  for (const r of rows) {
    if (!r || typeof r !== 'object') continue;
    if (windows.has(r.cycleStartDay)) continue;
    const window = budgetWindowFor(nowMs, r.cycleStartDay);
    const prevWindow = window ? budgetWindowFor(window.startMs - 1, r.cycleStartDay) : null;
    windows.set(r.cycleStartDay, { window, prevStartMs: prevWindow ? prevWindow.startMs : null });
  }
  const buckets = new Map();
  if (Array.isArray(txs)) {
    for (const t of txs) {
      if (!t || typeof t !== 'object') continue;
      if (t.isIncome || t.isDeleted) continue;
      if (typeof t.category !== 'string') continue;
      const cat = t.category.trim();
      if (cat === 'Transfer' || t.paymentMethod === 'TRANSFER') continue;
      if (!Number.isFinite(t.amountPaise) || t.amountPaise <= 0) continue;
      if (!Number.isFinite(t.timestampMs)) continue;
      for (const [cycle, info] of windows) {
        if (!info.window) continue;
        const inCur = t.timestampMs >= info.window.startMs && t.timestampMs <= nowMs;
        const inPrev =
          !inCur && info.prevStartMs !== null && t.timestampMs >= info.prevStartMs && t.timestampMs < info.window.startMs;
        if (!inCur && !inPrev) continue;
        let byCat = buckets.get(cycle);
        if (!byCat) {
          byCat = new Map();
          buckets.set(cycle, byCat);
        }
        let bucket = byCat.get(cat);
        if (!bucket) {
          bucket = { cur: 0, curPoison: false, prev: 0, prevPoison: false };
          byCat.set(cat, bucket);
        }
        if (inCur) {
          if (!bucket.curPoison) {
            bucket.cur += t.amountPaise;
            if (!Number.isSafeInteger(bucket.cur)) bucket.curPoison = true;
          }
        } else if (!bucket.prevPoison) {
          bucket.prev += t.amountPaise;
          if (!Number.isSafeInteger(bucket.prev)) bucket.prevPoison = true;
        }
      }
    }
  }
  return buckets;
}

function precomputedFor(r, rows, txs, nowMs) {
  const buckets = buildBuckets(rows, txs, nowMs);
  const isObj = r && typeof r === 'object';
  const cycle = isObj ? r.cycleStartDay : undefined;
  const cat = isObj && typeof r.category === 'string' ? r.category.trim() : '';
  const bucket = buckets.get(cycle)?.get(cat);
  return {
    currentPaise: bucket?.curPoison ? null : (bucket?.cur ?? 0),
    previousPaise: bucket?.prevPoison ? null : (bucket?.prev ?? 0),
  };
}

function assertEquivalent(caseName, rows, txs, nowMs = NOW) {
  for (let i = 0; i < rows.length; i += 1) {
    const r = rows[i];
    const legacy = computeEffectiveBudget(r, txs, nowMs);
    const overloaded = computeEffectiveBudget(r, txs, nowMs, precomputedFor(r, rows, txs, nowMs));
    assert.deepEqual(overloaded, legacy, `${caseName} row[${i}]`);
  }
}

// --- Signature behavior (the TDD red): the 4th param must be consulted ---

test('precomputed validation: fractional or negative currentPaise yields null', () => {
  const r = row();
  assert.equal(computeEffectiveBudget(r, [tx()], NOW, { currentPaise: 1.5, previousPaise: 0 }), null);
  assert.equal(computeEffectiveBudget(r, [tx()], NOW, { currentPaise: -5, previousPaise: 0 }), null);
});

test('precomputed poison: currentPaise null yields null even when txs sums are clean', () => {
  const clean = [tx({ amountPaise: 3000 })];
  assert.notEqual(computeEffectiveBudget(row(), clean, NOW), null, 'legacy premise: clean txs are non-null');
  assert.equal(
    computeEffectiveBudget(row(), clean, NOW, { currentPaise: null, previousPaise: 0 }),
    null,
  );
});

test('precomputed poison: previousPaise null yields null only under the rollover gate', () => {
  const txs = [
    tx({ amountPaise: 2000, timestampMs: at(2026, 2, 10) }),
    tx({ amountPaise: 3000, timestampMs: at(2026, 1, 10) }),
  ];
  const gated = row({ rolloverEnabled: true });
  assert.notEqual(computeEffectiveBudget(gated, txs, NOW), null, 'legacy premise');
  assert.equal(
    computeEffectiveBudget(gated, txs, NOW, { currentPaise: 2000, previousPaise: null }),
    null,
    'prev poison under gate (rollover on, created before window) -> null',
  );
  // Rollover off: previousPaise is never consulted.
  const off = row({ rolloverEnabled: false });
  assert.deepEqual(
    computeEffectiveBudget(off, txs, NOW, { currentPaise: 2000, previousPaise: null }),
    computeEffectiveBudget(off, txs, NOW),
    'prev poison with rollover off -> same as legacy',
  );
  // Created inside the window: gate closed even with rollover on.
  const inside = row({ rolloverEnabled: true, createdAtMs: at(2026, 2, 10) });
  assert.deepEqual(
    computeEffectiveBudget(inside, txs, NOW, { currentPaise: 2000, previousPaise: null }),
    computeEffectiveBudget(inside, txs, NOW),
    'prev poison when created inside window -> same as legacy',
  );
});

test('precomputed clean values replace the tx scan entirely (contents ignored, Array check kept)', () => {
  const gated = row({ rolloverEnabled: true });
  const r = computeEffectiveBudget(gated, [], NOW, { currentPaise: 1111, previousPaise: 2222 });
  assert.deepEqual(r, {
    effectiveLimitPaise: 17778,
    spentPaise: 1111,
    carryPaise: 7778,
    windowStartMs: MAR1,
    prevWindowStartMs: FEB1,
    elapsedMs: NOW - MAR1,
    windowMs: new Date(2026, 3, 1).getTime() - MAR1,
  });
  // Dirty/poisoned txs are ignored when precomputed numbers are supplied.
  const poisoned = [tx({ amountPaise: 1.5 })];
  assert.equal(computeEffectiveBudget(row(), poisoned, NOW), null, 'legacy premise: fractional poisons');
  assert.equal(computeEffectiveBudget(row(), poisoned, NOW, { currentPaise: 0, previousPaise: 0 }).spentPaise, 0);
  // Validation is unchanged: a non-array txs still yields null despite precomputed.
  assert.equal(computeEffectiveBudget(row(), null, NOW, { currentPaise: 0, previousPaise: 0 }), null);
  assert.equal(computeEffectiveBudget(row({ basePaise: 0 }), [], NOW, { currentPaise: 0, previousPaise: 0 }), null);
});

// --- Equivalence table: overload + test-side buckets == legacy scan ---

test('equivalence: cycle 1 rollover off/on, created before window', () => {
  const txs = [
    tx({ amountPaise: 3000, timestampMs: at(2026, 2, 10) }),
    tx({ amountPaise: 2000, timestampMs: at(2026, 1, 10) }),
  ];
  assertEquivalent('cycle1 off', [row()], txs);
  assertEquivalent('cycle1 on created-before', [row({ rolloverEnabled: true })], txs);
});

test('equivalence: created inside window and exactly at window start get no carry (incl. prev poison)', () => {
  const txs = [
    tx({ amountPaise: 2000, timestampMs: at(2026, 2, 12) }),
    tx({ amountPaise: 1.5, timestampMs: at(2026, 1, 10) }), // prev fractional poison, gated off below
  ];
  assertEquivalent('created inside', [row({ rolloverEnabled: true, createdAtMs: at(2026, 2, 10) })], txs);
  assertEquivalent('created at start', [row({ rolloverEnabled: true, createdAtMs: MAR1 })], txs);
});

test('equivalence: cycle 15 and cycle 28 windows (current + previous)', () => {
  const now10 = at(2026, 2, 10); // cycle15: cur [15Feb,15Mar), prev [15Jan,15Feb)
  assertEquivalent(
    'cycle15',
    [row({ rolloverEnabled: true, cycleStartDay: 15, createdAtMs: at(2025, 11, 1) })],
    [
      tx({ amountPaise: 1000, timestampMs: at(2026, 1, 20) }),
      tx({ amountPaise: 4000, timestampMs: at(2026, 0, 20) }),
      tx({ amountPaise: 500, timestampMs: at(2026, 1, 15) }), // exactly cur start
      tx({ amountPaise: 9000, timestampMs: at(2026, 2, 12) }), // after now10
    ],
    now10,
  );
  // cycle28 at 15Mar: cur [28Feb,28Mar), prev [28Jan,28Feb)
  assertEquivalent(
    'cycle28',
    [row({ rolloverEnabled: true, cycleStartDay: 28, createdAtMs: at(2025, 11, 1) })],
    [
      tx({ amountPaise: 1000, timestampMs: at(2026, 2, 1) }),
      tx({ amountPaise: 250, timestampMs: at(2026, 1, 28) }), // exactly cur start
      tx({ amountPaise: 4000, timestampMs: at(2026, 1, 27) }), // prev
      tx({ amountPaise: 4000, timestampMs: at(2026, 0, 28) }), // exactly prev start
    ],
  );
});

test('equivalence: multiple cycles and categories share one bucket build without cross-talk', () => {
  const rows = [
    row({ rolloverEnabled: true, cycleStartDay: 1 }),
    row({ rolloverEnabled: true, cycleStartDay: 15, createdAtMs: at(2025, 11, 1) }),
    row({ rolloverEnabled: false, cycleStartDay: 28, category: 'Rent', createdAtMs: at(2025, 11, 1) }),
    row({ rolloverEnabled: true, cycleStartDay: 1, category: 'food' }),
  ];
  const txs = [
    tx({ amountPaise: 1000, timestampMs: at(2026, 2, 10) }), // Food cur(c1), cur(c15? no: 15Mar start) -> prev for c15
    tx({ amountPaise: 2000, category: 'food', timestampMs: at(2026, 2, 10) }),
    tx({ amountPaise: 3000, category: 'Rent', timestampMs: at(2026, 2, 10) }),
    tx({ amountPaise: 4000, timestampMs: at(2026, 1, 10) }), // Food prev c1, prev c15
    tx({ amountPaise: 5000, category: 'Rent', timestampMs: at(2026, 1, 10) }),
    tx({ amountPaise: 6000, timestampMs: at(2026, 0, 20) }), // Food: prev c15 only (before Feb)
  ];
  assertEquivalent('multi cycle/category', rows, txs);
});

test('equivalence: income/Transfer/TRANSFER-payment/deleted and malformed exclusions, bounds', () => {
  const txs = [
    tx({ amountPaise: 1000, timestampMs: MAR1 }), // cur start
    tx({ amountPaise: 2000, category: ' Food ', timestampMs: at(2026, 2, 10) }),
    tx({ amountPaise: 4000, timestampMs: NOW }), // exactly now
    tx({ amountPaise: 3000, timestampMs: FEB1 }), // prev start
    tx({ amountPaise: 500, category: 'Food  ', timestampMs: MAR1 - 1 }), // prev last ms
    tx({ amountPaise: 7000, category: 'Rent', timestampMs: at(2026, 2, 10) }),
    tx({ amountPaise: 7000, isIncome: true, timestampMs: at(2026, 2, 10) }),
    tx({ amountPaise: 7000, isDeleted: true, timestampMs: at(2026, 2, 10) }),
    tx({ amountPaise: 7000, category: 'Transfer', timestampMs: at(2026, 2, 10) }),
    tx({ amountPaise: 7000, category: ' Transfer ', timestampMs: at(2026, 2, 10) }),
    tx({ amountPaise: 7000, paymentMethod: 'TRANSFER', timestampMs: at(2026, 2, 10) }),
    tx({ amountPaise: 7000, paymentMethod: 'transfer', category: 'Rent', timestampMs: at(2026, 2, 10) }),
    tx({ amountPaise: 0, timestampMs: at(2026, 2, 10) }),
    tx({ amountPaise: -100, timestampMs: at(2026, 2, 10) }),
    tx({ amountPaise: Number.NaN, timestampMs: at(2026, 2, 10) }),
    tx({ amountPaise: Number.POSITIVE_INFINITY, timestampMs: at(2026, 2, 10) }),
    tx({ amountPaise: 7000, timestampMs: at(2026, 2, 20) }), // future vs now
    tx({ amountPaise: 7000, timestampMs: Number.NaN }),
    tx({ amountPaise: 7000, category: 42, timestampMs: at(2026, 2, 10) }),
    tx({ amountPaise: 7000, category: null, timestampMs: at(2026, 2, 10) }),
    tx({ amountPaise: 7000, category: undefined, timestampMs: at(2026, 2, 10) }),
    null,
    'junk',
    42,
    undefined,
  ];
  assertEquivalent('exclusions rollover on', [row({ rolloverEnabled: true, category: '  Food  ' })], txs);
  assertEquivalent('exclusions rollover off', [row()], txs);
  assertEquivalent('Transfer row', [row({ category: ' Transfer ' })], txs);
});

test('equivalence: fractional amounts poison current and previous buckets (prefix poison permanence)', () => {
  assertEquivalent('fractional cur', [row()], [tx({ amountPaise: 1.5 })]);
  // 1.5 then 0.5 sums to a safe 2 if summed blindly; prefix poison must win.
  assertEquivalent('fractional cur prefix-then-recover-attempt', [row()], [
    tx({ amountPaise: 1.5, timestampMs: at(2026, 2, 10) }),
    tx({ amountPaise: 0.5, timestampMs: at(2026, 2, 11) }),
  ]);
  // Other-category fractional does not poison the Food bucket.
  assertEquivalent('fractional other category', [row()], [
    tx({ amountPaise: 1.5, category: 'Rent' }),
    tx({ amountPaise: 1000 }),
  ]);
  // Prev fractional: rollover-on row nulls, rollover-off row (same bucket) does not.
  assertEquivalent(
    'fractional prev shared bucket',
    [row({ rolloverEnabled: true }), row({ rolloverEnabled: false })],
    [tx({ amountPaise: 1000 }), tx({ amountPaise: 2.5, timestampMs: at(2026, 1, 10) })],
  );
});

test('equivalence: MAX_SAFE_INTEGER overflow poisons; single MAX and effective-limit overflow unchanged', () => {
  assertEquivalent('overflow cur', [row()], [
    tx({ amountPaise: MAX }),
    tx({ amountPaise: 1, timestampMs: at(2026, 2, 11) }),
  ]);
  assertEquivalent('single MAX cur', [row()], [tx({ amountPaise: MAX })]);
  assertEquivalent(
    'overflow prev shared bucket',
    [row({ rolloverEnabled: true }), row({ rolloverEnabled: false })],
    [
      tx({ amountPaise: 1000 }),
      tx({ amountPaise: MAX, timestampMs: at(2026, 1, 10) }),
      tx({ amountPaise: 1, timestampMs: at(2026, 1, 11) }),
    ],
  );
  // Prev spend 0 carries +MAX onto base MAX: effective-limit overflow -> null either way.
  assertEquivalent('effective overflow', [row({ rolloverEnabled: true, basePaise: MAX })], [tx({ amountPaise: 1000 })]);
});

test('equivalence: empty txs and trimmed/case-sensitive category matching', () => {
  assertEquivalent('empty txs on/off', [row({ rolloverEnabled: true }), row()], []);
  assertEquivalent(
    'case sensitivity',
    [row({ category: 'Food' }), row({ category: 'food' }), row({ category: ' FOOD ' })],
    [
      tx({ amountPaise: 1000, category: 'Food' }),
      tx({ amountPaise: 2000, category: 'food' }),
      tx({ amountPaise: 4000, category: ' FOOD ' }),
      tx({ amountPaise: 8000, category: ' food ' }),
    ],
  );
});

test('equivalence: invalid rows, invalid now, and invalid txs all stay null', () => {
  const goodTxs = [tx()];
  const badRows = [
    null,
    undefined,
    'row',
    42,
    {},
    row({ category: '' }),
    row({ category: '   ' }),
    row({ category: 42 }),
    row({ category: null }),
    row({ basePaise: 0 }),
    row({ basePaise: -100 }),
    row({ basePaise: 1.5 }),
    row({ basePaise: Number.NaN }),
    row({ basePaise: Number.POSITIVE_INFINITY }),
    row({ cycleStartDay: 0 }),
    row({ cycleStartDay: 29 }),
    row({ cycleStartDay: 1.5 }),
    row({ cycleStartDay: Number.NaN }),
    row({ cycleStartDay: '1' }),
    row({ rolloverEnabled: 'yes' }),
    row({ rolloverEnabled: undefined }),
    row({ createdAtMs: Number.NaN }),
    row({ createdAtMs: 1.5 }),
    row({ createdAtMs: undefined }),
    row({ createdAtMs: Number.POSITIVE_INFINITY }),
  ];
  assertEquivalent('invalid rows', badRows, goodTxs);
  for (const badNow of [Number.NaN, Number.POSITIVE_INFINITY, 1.5, undefined, null]) {
    assertEquivalent(`invalid now ${String(badNow)}`, [row()], goodTxs, badNow);
  }
  for (const badTxs of [null, undefined, 'txs', 42]) {
    assertEquivalent(`invalid txs ${String(badTxs)}`, [row()], badTxs);
  }
});
