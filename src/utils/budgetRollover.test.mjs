import test from 'node:test';
import assert from 'node:assert/strict';
import { rolloverCarryPaise, effectiveLimitPaise } from './budgetRollover.ts';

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
