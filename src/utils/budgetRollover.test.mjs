import test from 'node:test';
import assert from 'node:assert/strict';
import { rolloverCarryPaise, effectiveLimitPaise, computeEffectiveBudget } from './budgetRollover.ts';
import { budgetWindowFor } from './budgetWindows.ts';

const MAX = Number.MAX_SAFE_INTEGER;

test('rolloverCarryPaise: missing previous period carries 0 (null and undefined)', () => {
  assert.equal(rolloverCarryPaise(null), 0);
  assert.equal(rolloverCarryPaise(undefined), 0);
});

test('rolloverCarryPaise: unspent carries +, overspent carries -, exact spend carries 0', () => {
  assert.equal(rolloverCarryPaise({ basePaise: 10000, spentPaise: 3000 }), 7000);
  assert.equal(rolloverCarryPaise({ basePaise: 10000, spentPaise: 13000 }), -3000);
  assert.equal(rolloverCarryPaise({ basePaise: 10000, spentPaise: 10000 }), 0);
  // +-1 paise around the base.
  assert.equal(rolloverCarryPaise({ basePaise: 10000, spentPaise: 9999 }), 1);
  assert.equal(rolloverCarryPaise({ basePaise: 10000, spentPaise: 10001 }), -1);
});

test('rolloverCarryPaise: carry clamps to +-base (one period only, no accumulation beyond a single step)', () => {
  // Upper end: spending nothing carries exactly +base.
  assert.equal(rolloverCarryPaise({ basePaise: 10000, spentPaise: 0 }), 10000);
  // Lower end: overspend beyond one whole base still carries only -base (single-step by construction).
  assert.equal(rolloverCarryPaise({ basePaise: 10000, spentPaise: 20000 }), -10000);
  assert.equal(rolloverCarryPaise({ basePaise: 10000, spentPaise: 25000 }), -10000);
  assert.equal(rolloverCarryPaise({ basePaise: 10000, spentPaise: MAX }), -10000);
});

test('rolloverCarryPaise: invalid previous fields return null (limit semantics: invalid base is never 0-carry)', () => {
  for (const badBase of [0, -100, 1.5, Number.NaN, Number.POSITIVE_INFINITY, MAX + 1]) {
    assert.equal(rolloverCarryPaise({ basePaise: badBase, spentPaise: 0 }), null);
  }
  for (const badSpent of [-1, 1.5, Number.NaN, Number.POSITIVE_INFINITY, MAX + 1]) {
    assert.equal(rolloverCarryPaise({ basePaise: 10000, spentPaise: badSpent }), null);
  }
  // Prev present but a field missing/invalid is NOT the missing-prev case.
  assert.equal(rolloverCarryPaise({}), null);
  assert.equal(rolloverCarryPaise({ basePaise: 10000 }), null);
  assert.equal(rolloverCarryPaise({ spentPaise: 100 }), null);
  assert.equal(rolloverCarryPaise(42), null);
  assert.equal(rolloverCarryPaise('prev'), null);
});

test('rolloverCarryPaise: MAX_SAFE_INTEGER boundaries stay exact', () => {
  assert.equal(rolloverCarryPaise({ basePaise: MAX, spentPaise: 0 }), MAX);
  assert.equal(rolloverCarryPaise({ basePaise: MAX, spentPaise: MAX }), 0);
  assert.equal(rolloverCarryPaise({ basePaise: MAX, spentPaise: MAX - 1 }), 1);
  assert.equal(rolloverCarryPaise({ basePaise: 1, spentPaise: MAX }), -1);
  assert.equal(rolloverCarryPaise({ basePaise: 1, spentPaise: 0 }), 1);
});

test('effectiveLimitPaise: base + carry, +-1 paise exact', () => {
  assert.equal(effectiveLimitPaise(10000, 7000), 17000);
  assert.equal(effectiveLimitPaise(10000, -3000), 7000);
  assert.equal(effectiveLimitPaise(10000, 0), 10000);
  assert.equal(effectiveLimitPaise(10000, 1), 10001);
  assert.equal(effectiveLimitPaise(10000, -1), 9999);
});

test('effectiveLimitPaise: floored at 0, never negative (carry may exceed a smaller new base)', () => {
  assert.equal(effectiveLimitPaise(10000, -10000), 0);
  assert.equal(effectiveLimitPaise(10000, -10001), 0);
  assert.equal(effectiveLimitPaise(10000, -MAX), 0);
  assert.equal(effectiveLimitPaise(1, -1), 0);
});

test('effectiveLimitPaise: invalid base/carry returns null; sum above MAX_SAFE_INTEGER returns null', () => {
  for (const badBase of [0, -5, 1.5, Number.NaN, Number.POSITIVE_INFINITY, MAX + 1]) {
    assert.equal(effectiveLimitPaise(badBase, 0), null);
  }
  for (const badCarry of [1.5, Number.NaN, Number.POSITIVE_INFINITY, MAX + 1, undefined, null]) {
    assert.equal(effectiveLimitPaise(10000, badCarry), null);
  }
  assert.equal(effectiveLimitPaise(MAX, 1), null);
  assert.equal(effectiveLimitPaise(MAX - 5, 10), null);
  // Sums landing exactly on MAX_SAFE_INTEGER are still valid.
  assert.equal(effectiveLimitPaise(MAX, 0), MAX);
  assert.equal(effectiveLimitPaise(MAX - 5, 5), MAX);
});

test('rollover oracle agreement: carry from one period applied to a new base reads one number everywhere', () => {
  const carry = rolloverCarryPaise({ basePaise: 10000, spentPaise: 3000 });
  assert.equal(carry, 7000);
  assert.equal(effectiveLimitPaise(8000, carry), 15000);
  const overCarry = rolloverCarryPaise({ basePaise: 10000, spentPaise: 13000 });
  assert.equal(effectiveLimitPaise(8000, overCarry), 5000);
});

// --- computeEffectiveBudget -------------------------------------------------
// Reference instants (local time, midday to stay clear of DST edges):
// now = 15 Mar 2026, cycleStartDay 1 -> window [1 Mar, 1 Apr), prev [1 Feb, 1 Mar).
const at = (y, m, day, h = 12, min = 0, s = 0, ms = 0) => new Date(y, m, day, h, min, s, ms).getTime();
const NOW = at(2026, 2, 15);
const MAR1 = new Date(2026, 2, 1).getTime();
const APR1 = new Date(2026, 3, 1).getTime();
const FEB1 = new Date(2026, 1, 1).getTime();
const eTx = (over = {}) => ({
  amountPaise: 1000,
  isIncome: false,
  category: 'Food',
  timestampMs: at(2026, 2, 10),
  ...over,
});
const eRow = (over = {}) => ({
  category: 'Food',
  basePaise: 10000,
  rolloverEnabled: false,
  cycleStartDay: 1,
  createdAtMs: at(2026, 0, 15),
  ...over,
});

test('computeEffectiveBudget: no rollover -> base is effective, carry 0, prev window null, current spend only', () => {
  const r = computeEffectiveBudget(
    eRow(),
    [
      eTx({ amountPaise: 3000, timestampMs: at(2026, 2, 10) }),
      eTx({ amountPaise: 2000, timestampMs: at(2026, 1, 10) }), // prev window: ignored, no rollover
    ],
    NOW,
  );
  assert.deepEqual(r, {
    effectiveLimitPaise: 10000,
    spentPaise: 3000,
    carryPaise: 0,
    windowStartMs: MAR1,
    prevWindowStartMs: null,
    elapsedMs: NOW - MAR1,
    windowMs: APR1 - MAR1,
  });
});

test('computeEffectiveBudget: rollover carries unspent prev window + and exposes prev window start', () => {
  const r = computeEffectiveBudget(
    eRow({ rolloverEnabled: true }),
    [
      eTx({ amountPaise: 2000, timestampMs: at(2026, 2, 10) }),
      eTx({ amountPaise: 3000, timestampMs: at(2026, 1, 10) }),
    ],
    NOW,
  );
  assert.deepEqual(r, {
    effectiveLimitPaise: 17000,
    spentPaise: 2000,
    carryPaise: 7000,
    windowStartMs: MAR1,
    prevWindowStartMs: FEB1,
    elapsedMs: NOW - MAR1,
    windowMs: APR1 - MAR1,
  });
  // Parity pin: the prev window is derived exactly as Plan derives it.
  assert.equal(budgetWindowFor(MAR1 - 1, 1).startMs, FEB1);
});

test('computeEffectiveBudget: rollover carries overspent prev window - without flooring at a full base', () => {
  const r = computeEffectiveBudget(
    eRow({ rolloverEnabled: true }),
    [eTx({ amountPaise: 13000, timestampMs: at(2026, 1, 10) })],
    NOW,
  );
  assert.equal(r.carryPaise, -3000);
  assert.equal(r.effectiveLimitPaise, 7000);
  assert.equal(r.spentPaise, 0);
});

test('computeEffectiveBudget: lowered base floors effective to 0 (prev base unknown, current base assumed)', () => {
  // Base was lowered to 5000 after the prev window (whose true base is
  // unknown and assumed to be the current 5000): prev spend 12000 clamps
  // carry to -5000, flooring the effective limit at 0.
  const r = computeEffectiveBudget(
    eRow({ rolloverEnabled: true, basePaise: 5000 }),
    [
      eTx({ amountPaise: 12000, timestampMs: at(2026, 1, 10) }),
      eTx({ amountPaise: 1000, timestampMs: at(2026, 2, 10) }),
    ],
    NOW,
  );
  assert.equal(r.carryPaise, -5000);
  assert.equal(r.effectiveLimitPaise, 0);
  assert.equal(r.spentPaise, 1000);
  assert.equal(r.prevWindowStartMs, FEB1);
});

test('computeEffectiveBudget: row created this window gets no carry even with rollover on and prev spend present', () => {
  const r = computeEffectiveBudget(
    eRow({ rolloverEnabled: true, createdAtMs: at(2026, 2, 10) }),
    [
      eTx({ amountPaise: 3000, timestampMs: at(2026, 1, 10) }),
      eTx({ amountPaise: 2000, timestampMs: at(2026, 2, 12) }),
    ],
    NOW,
  );
  assert.equal(r.carryPaise, 0);
  assert.equal(r.effectiveLimitPaise, 10000);
  assert.equal(r.spentPaise, 2000);
  assert.equal(r.prevWindowStartMs, null);
  // Created exactly at the window start also predates nothing -> no carry.
  const atStart = computeEffectiveBudget(
    eRow({ rolloverEnabled: true, createdAtMs: MAR1 }),
    [eTx({ amountPaise: 3000, timestampMs: at(2026, 1, 10) })],
    NOW,
  );
  assert.equal(atStart.carryPaise, 0);
  assert.equal(atStart.prevWindowStartMs, null);
});

test('computeEffectiveBudget: category isolation, trimmed match, Transfer guards, bounds, and counted-spend guards', () => {
  const r = computeEffectiveBudget(
    eRow({ rolloverEnabled: true, category: '  Food  ' }),
    [
      // Counted current-window spend for Food (trimmed match on both sides).
      eTx({ amountPaise: 1000, timestampMs: MAR1 }), // exactly window start: current, not prev
      eTx({ amountPaise: 2000, category: ' Food ', timestampMs: at(2026, 2, 10) }),
      eTx({ amountPaise: 4000, timestampMs: NOW }), // exactly nowMs: counted
      // Counted prev-window spend.
      eTx({ amountPaise: 3000, timestampMs: FEB1 }), // exactly prev start
      eTx({ amountPaise: 500, category: 'Food  ', timestampMs: MAR1 - 1 }), // last ms of prev
      // Excluded everywhere.
      eTx({ amountPaise: 7000, category: 'Rent', timestampMs: at(2026, 2, 10) }),
      eTx({ amountPaise: 7000, category: 'Rent', timestampMs: at(2026, 1, 10) }),
      eTx({ amountPaise: 7000, isIncome: true, timestampMs: at(2026, 2, 10) }),
      eTx({ amountPaise: 7000, isDeleted: true, timestampMs: at(2026, 2, 10) }),
      eTx({ amountPaise: 7000, category: 'Transfer', timestampMs: at(2026, 2, 10) }),
      eTx({ amountPaise: 7000, paymentMethod: 'TRANSFER', timestampMs: at(2026, 2, 10) }),
      eTx({ amountPaise: 0, timestampMs: at(2026, 2, 10) }),
      eTx({ amountPaise: -100, timestampMs: at(2026, 2, 10) }),
      eTx({ amountPaise: Number.NaN, timestampMs: at(2026, 2, 10) }),
      eTx({ amountPaise: 7000, timestampMs: at(2026, 2, 20) }), // future-dated vs now: excluded
      eTx({ amountPaise: 7000, timestampMs: Number.NaN }),
      null,
      'junk',
    ],
    NOW,
  );
  assert.equal(r.spentPaise, 7000); // 1000 + 2000 + 4000
  assert.equal(r.prevWindowStartMs, FEB1);
  assert.equal(r.carryPaise, 6500); // prev 3500 unspent of base 10000
  assert.equal(r.effectiveLimitPaise, 16500);
});

test('computeEffectiveBudget: non-1 cycleStartDay uses that cycle window for current and prev spend', () => {
  // cycleStartDay 15, now 10 Mar -> window [15 Feb, 15 Mar), prev [15 Jan, 15 Feb).
  const now10 = at(2026, 2, 10);
  const r = computeEffectiveBudget(
    eRow({ rolloverEnabled: true, cycleStartDay: 15, createdAtMs: at(2025, 11, 1) }),
    [
      eTx({ amountPaise: 1000, timestampMs: at(2026, 1, 20) }), // current cycle
      eTx({ amountPaise: 4000, timestampMs: at(2026, 0, 20) }), // prev cycle
      eTx({ amountPaise: 9000, timestampMs: at(2026, 2, 12) }), // after now (10 Mar), still in window: excluded
    ],
    now10,
  );
  assert.equal(r.windowStartMs, new Date(2026, 1, 15).getTime());
  assert.equal(r.prevWindowStartMs, new Date(2026, 0, 15).getTime());
  assert.equal(r.spentPaise, 1000);
  assert.equal(r.carryPaise, 6000);
  assert.equal(r.effectiveLimitPaise, 16000);
});

test('computeEffectiveBudget: invalid row / now / txs -> null, never a fabricated budget', () => {
  const goodTxs = [eTx()];
  for (const badRow of [
    null,
    undefined,
    'row',
    eRow({ category: '' }),
    eRow({ category: '   ' }),
    eRow({ category: 42 }),
    eRow({ basePaise: 0 }),
    eRow({ basePaise: -100 }),
    eRow({ basePaise: 1.5 }),
    eRow({ basePaise: Number.NaN }),
    eRow({ cycleStartDay: 0 }),
    eRow({ cycleStartDay: 29 }),
    eRow({ cycleStartDay: 1.5 }),
    eRow({ rolloverEnabled: 'yes' }),
    eRow({ rolloverEnabled: undefined }),
    eRow({ createdAtMs: Number.NaN }),
    eRow({ createdAtMs: 1.5 }),
    eRow({ createdAtMs: undefined }),
  ]) {
    assert.equal(computeEffectiveBudget(badRow, goodTxs, NOW), null, JSON.stringify(badRow));
  }
  for (const badNow of [Number.NaN, Number.POSITIVE_INFINITY, 1.5, undefined, null]) {
    assert.equal(computeEffectiveBudget(eRow(), goodTxs, badNow), null, String(badNow));
  }
  for (const badTxs of [null, undefined, 'txs', 42]) {
    assert.equal(computeEffectiveBudget(eRow(), badTxs, NOW), null, String(badTxs));
  }
});

test('computeEffectiveBudget: spend overflow and effective-limit overflow -> null', () => {
  assert.equal(
    computeEffectiveBudget(
      eRow(),
      [
        eTx({ amountPaise: Number.MAX_SAFE_INTEGER }),
        eTx({ amountPaise: 1 }),
      ],
      NOW,
    ),
    null,
  );
  // Prev spend 0 carries +base; base MAX + carry MAX overflows the safe range.
  assert.equal(
    computeEffectiveBudget(
      eRow({ rolloverEnabled: true, basePaise: Number.MAX_SAFE_INTEGER }),
      [],
      NOW,
    ),
    null,
  );
});
