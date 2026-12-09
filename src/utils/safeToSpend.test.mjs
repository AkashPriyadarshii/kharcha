import test from 'node:test';
import assert from 'node:assert/strict';
import { computeSafeToSpendLite } from './safeToSpend.ts';

const MAX = Number.MAX_SAFE_INTEGER;
const MIN = Number.MIN_SAFE_INTEGER;

test('plain case: derived minus bills, bills named as binding constraint', () => {
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 10000, billsDuePaise: 3000, monthlyLimitRemainingPaise: null }),
    { amountPaise: 7000, cappedBy: 'bills', partial: false },
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 10000, billsDuePaise: 0, monthlyLimitRemainingPaise: null }),
    { amountPaise: 10000, cappedBy: 'balance', partial: false },
  );
});

test('limit binds when strictly below the bills-adjusted base', () => {
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 10000, billsDuePaise: 0, monthlyLimitRemainingPaise: 4000 }),
    { amountPaise: 4000, cappedBy: 'limit', partial: false },
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 10000, billsDuePaise: 3000, monthlyLimitRemainingPaise: 5000 }),
    { amountPaise: 5000, cappedBy: 'limit', partial: false },
  );
  // base - 1 paise still binds.
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 10000, billsDuePaise: 3000, monthlyLimitRemainingPaise: 6999 }),
    { amountPaise: 6999, cappedBy: 'limit', partial: false },
  );
});

test('limit exactly equal to base does not bind (strict <), bills/balance named instead', () => {
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 10000, billsDuePaise: 3000, monthlyLimitRemainingPaise: 7000 }),
    { amountPaise: 7000, cappedBy: 'bills', partial: false },
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 10000, billsDuePaise: 0, monthlyLimitRemainingPaise: 10000 }),
    { amountPaise: 10000, cappedBy: 'balance', partial: false },
  );
  // base + 1 paise does not bind either.
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 10000, billsDuePaise: 3000, monthlyLimitRemainingPaise: 7001 }),
    { amountPaise: 7000, cappedBy: 'bills', partial: false },
  );
});

test('bills driving base negative (including -1 paise) clamp to 0 capped by bills', () => {
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 1000, billsDuePaise: 1500, monthlyLimitRemainingPaise: null }),
    { amountPaise: 0, cappedBy: 'bills', partial: false },
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 1000, billsDuePaise: 1001, monthlyLimitRemainingPaise: null }),
    { amountPaise: 0, cappedBy: 'bills', partial: false },
  );
  // bills exactly equal to derived: base 0, still bills.
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 1000, billsDuePaise: 1000, monthlyLimitRemainingPaise: null }),
    { amountPaise: 0, cappedBy: 'bills', partial: false },
  );
  // bills = derived - 1: exactly 1 paise spendable.
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 1000, billsDuePaise: 999, monthlyLimitRemainingPaise: null }),
    { amountPaise: 1, cappedBy: 'bills', partial: false },
  );
});

test('negative derived total means overdrawn wallets: 0 capped by balance', () => {
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: -500, billsDuePaise: 0, monthlyLimitRemainingPaise: null }),
    { amountPaise: 0, cappedBy: 'balance', partial: false },
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: -500, billsDuePaise: 100, monthlyLimitRemainingPaise: null }),
    { amountPaise: 0, cappedBy: 'balance', partial: false },
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: -1, billsDuePaise: 0, monthlyLimitRemainingPaise: 999999 }),
    { amountPaise: 0, cappedBy: 'balance', partial: false },
  );
});

test('missing derived total yields null, never a fabricated number', () => {
  assert.equal(
    computeSafeToSpendLite({ derivedTotalPaise: null, billsDuePaise: 0, monthlyLimitRemainingPaise: null }),
    null,
  );
  assert.equal(computeSafeToSpendLite(null), null);
  assert.equal(computeSafeToSpendLite(undefined), null);
});

test('unknown billsDue is treated as 0 due with partial=true, amount equals derived', () => {
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 5000, billsDuePaise: null, monthlyLimitRemainingPaise: null }),
    { amountPaise: 5000, cappedBy: 'balance', partial: true },
  );
  // A valid limit can still cap a partial result.
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 5000, billsDuePaise: null, monthlyLimitRemainingPaise: 2000 }),
    { amountPaise: 2000, cappedBy: 'limit', partial: true },
  );
});

test('negative billsDue is a caller bug: clamped to 0 due plus partial=true', () => {
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 5000, billsDuePaise: -100, monthlyLimitRemainingPaise: null }),
    { amountPaise: 5000, cappedBy: 'balance', partial: true },
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 5000, billsDuePaise: -1, monthlyLimitRemainingPaise: null }),
    { amountPaise: 5000, cappedBy: 'balance', partial: true },
  );
});

test('negative limit remaining means budget overspent: 0 capped by limit', () => {
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 10000, billsDuePaise: 0, monthlyLimitRemainingPaise: -1 }),
    { amountPaise: 0, cappedBy: 'limit', partial: false },
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 10000, billsDuePaise: 3000, monthlyLimitRemainingPaise: -500 }),
    { amountPaise: 0, cappedBy: 'limit', partial: false },
  );
});

test('limit of exactly 0 caps to 0 by limit when base is positive', () => {
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 10000, billsDuePaise: 3000, monthlyLimitRemainingPaise: 0 }),
    { amountPaise: 0, cappedBy: 'limit', partial: false },
  );
  // base is also 0: strict < means limit does not bind, bills named.
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 3000, billsDuePaise: 3000, monthlyLimitRemainingPaise: 0 }),
    { amountPaise: 0, cappedBy: 'bills', partial: false },
  );
});

test('null limit is uncapped and not partial (no budget set is the normal state)', () => {
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 123456, billsDuePaise: 0, monthlyLimitRemainingPaise: null }),
    { amountPaise: 123456, cappedBy: 'balance', partial: false },
  );
});

test('zero derived with zero bills is a real 0 capped by balance', () => {
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 0, billsDuePaise: 0, monthlyLimitRemainingPaise: null }),
    { amountPaise: 0, cappedBy: 'balance', partial: false },
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 0, billsDuePaise: null, monthlyLimitRemainingPaise: null }),
    { amountPaise: 0, cappedBy: 'balance', partial: true },
  );
});

test('MAX_SAFE_INTEGER derived arithmetic stays exact at the boundary', () => {
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: MAX, billsDuePaise: 1, monthlyLimitRemainingPaise: null }),
    { amountPaise: MAX - 1, cappedBy: 'bills', partial: false },
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: MAX, billsDuePaise: MAX, monthlyLimitRemainingPaise: null }),
    { amountPaise: 0, cappedBy: 'bills', partial: false },
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: MAX, billsDuePaise: 0, monthlyLimitRemainingPaise: MAX - 1 }),
    { amountPaise: MAX - 1, cappedBy: 'limit', partial: false },
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: MIN, billsDuePaise: 0, monthlyLimitRemainingPaise: null }),
    { amountPaise: 0, cappedBy: 'balance', partial: false },
  );
});

test('subtraction overflowing the safe range yields null, not a clamped guess', () => {
  // MIN_SAFE derived minus any positive due falls below the safe floor.
  assert.equal(
    computeSafeToSpendLite({ derivedTotalPaise: MIN, billsDuePaise: 1, monthlyLimitRemainingPaise: null }),
    null,
  );
  assert.equal(
    computeSafeToSpendLite({ derivedTotalPaise: MIN, billsDuePaise: MAX, monthlyLimitRemainingPaise: null }),
    null,
  );
});

test('NaN/Infinity derived totals yield null', () => {
  for (const bad of [Number.NaN, Number.POSITIVE_INFINITY, Number.NEGATIVE_INFINITY]) {
    assert.equal(
      computeSafeToSpendLite({ derivedTotalPaise: bad, billsDuePaise: 0, monthlyLimitRemainingPaise: null }),
      null,
    );
  }
});

test('NaN/Infinity billsDue count as unknown: 0 due plus partial=true', () => {
  for (const bad of [Number.NaN, Number.POSITIVE_INFINITY, Number.NEGATIVE_INFINITY]) {
    assert.deepEqual(
      computeSafeToSpendLite({ derivedTotalPaise: 5000, billsDuePaise: bad, monthlyLimitRemainingPaise: null }),
      { amountPaise: 5000, cappedBy: 'balance', partial: true },
    );
  }
});

test('invalid limit (NaN/Infinity) is treated as unset: uncapped, not partial', () => {
  for (const bad of [Number.NaN, Number.POSITIVE_INFINITY, Number.NEGATIVE_INFINITY]) {
    assert.deepEqual(
      computeSafeToSpendLite({ derivedTotalPaise: 5000, billsDuePaise: 1000, monthlyLimitRemainingPaise: bad }),
      { amountPaise: 4000, cappedBy: 'bills', partial: false },
    );
  }
});

test('fractional paise are rejected per-field: derived null, bills partial, limit unset', () => {
  assert.equal(
    computeSafeToSpendLite({ derivedTotalPaise: 100.5, billsDuePaise: 0, monthlyLimitRemainingPaise: null }),
    null,
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 5000, billsDuePaise: 10.5, monthlyLimitRemainingPaise: null }),
    { amountPaise: 5000, cappedBy: 'balance', partial: true },
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 5000, billsDuePaise: 0, monthlyLimitRemainingPaise: 99.5 }),
    { amountPaise: 5000, cappedBy: 'balance', partial: false },
  );
});

test('unsafe integers beyond MAX_SAFE_INTEGER are rejected per field', () => {
  const unsafe = MAX + 1;
  assert.equal(
    computeSafeToSpendLite({ derivedTotalPaise: unsafe, billsDuePaise: 0, monthlyLimitRemainingPaise: null }),
    null,
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 5000, billsDuePaise: unsafe, monthlyLimitRemainingPaise: null }),
    { amountPaise: 5000, cappedBy: 'balance', partial: true },
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 5000, billsDuePaise: 0, monthlyLimitRemainingPaise: unsafe }),
    { amountPaise: 5000, cappedBy: 'balance', partial: false },
  );
});

test('tie-breaks: balance negativity beats limit, limit negativity beats bills overrun', () => {
  // Derived < 0 and limit < 0 both give 0; balance is named (wallet truth first).
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: -500, billsDuePaise: 0, monthlyLimitRemainingPaise: -100 }),
    { amountPaise: 0, cappedBy: 'balance', partial: false },
  );
  // Bills overrun base and limit < 0 both give 0; limit is named.
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 1000, billsDuePaise: 1500, monthlyLimitRemainingPaise: -100 }),
    { amountPaise: 0, cappedBy: 'limit', partial: false },
  );
  // Unknown bills keeps partial=true even on the negative-derived early exit.
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: -500, billsDuePaise: null, monthlyLimitRemainingPaise: null }),
    { amountPaise: 0, cappedBy: 'balance', partial: true },
  );
});

test('pure oracle: frozen input is never mutated and repeated calls agree', () => {
  const input = Object.freeze({
    derivedTotalPaise: 10000,
    billsDuePaise: 3000,
    monthlyLimitRemainingPaise: 5000,
  });
  const first = computeSafeToSpendLite(input);
  assert.deepEqual(first, { amountPaise: 5000, cappedBy: 'limit', partial: false });
  assert.deepEqual(computeSafeToSpendLite(input), first);
  assert.equal(input.billsDuePaise, 3000);
});
