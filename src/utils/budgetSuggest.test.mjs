import test from 'node:test';
import assert from 'node:assert/strict';
import { suggestBudgetPaise } from './budgetSuggest.ts';

const MAX = Number.MAX_SAFE_INTEGER;

test('suggestBudgetPaise: mean of prior months, already on a 1000-paise boundary', () => {
  assert.equal(suggestBudgetPaise([10000, 20000]), 15000);
  assert.equal(suggestBudgetPaise([10000, 20000, 30000]), 20000);
  assert.equal(suggestBudgetPaise([250000, 250000]), 250000);
});

test('suggestBudgetPaise: needs >=2 valid months, otherwise null (never a guessed limit)', () => {
  assert.equal(suggestBudgetPaise([]), null);
  assert.equal(suggestBudgetPaise([10000]), null);
  assert.equal(suggestBudgetPaise([10000, -1]), null);
  assert.equal(suggestBudgetPaise([Number.NaN, Number.POSITIVE_INFINITY]), null);
  assert.equal(suggestBudgetPaise(null), null);
  assert.equal(suggestBudgetPaise(undefined), null);
  assert.equal(suggestBudgetPaise('10000'), null);
});

test('suggestBudgetPaise: invalid entries are filtered out; the valid remainder decides', () => {
  assert.equal(
    suggestBudgetPaise([10000, -5, 1.5, Number.NaN, Number.POSITIVE_INFINITY, MAX + 1, 20000]),
    15000,
  );
  assert.equal(suggestBudgetPaise(['10000', 10000, null, undefined, 20000]), 15000);
});

test('suggestBudgetPaise: stage 1 mean rounds half-up (not floor) before the 1000-paise rounding', () => {
  // Mean 10499.5 -> half-up 10500 -> nearest 1000 half-up 11000. A floored mean (10499) would give 10000.
  assert.equal(suggestBudgetPaise([10499, 10500]), 11000);
  // Mean 499.5 -> half-up 500 -> nearest 1000 half-up 1000.
  assert.equal(suggestBudgetPaise([0, 999]), 1000);
});

test('suggestBudgetPaise: stage 2 rounds half-up to the nearest 1000 paise, exact at +-1', () => {
  assert.equal(suggestBudgetPaise([1499, 1499]), 1000);
  assert.equal(suggestBudgetPaise([1500, 1500]), 2000);
  assert.equal(suggestBudgetPaise([10499, 10499]), 10000);
  assert.equal(suggestBudgetPaise([10500, 10500]), 11000);
  assert.equal(suggestBudgetPaise([500, 500]), 1000);
});

test('suggestBudgetPaise: all-zero valid months give null (no signal), and a mean rounding to 0 gives null', () => {
  assert.equal(suggestBudgetPaise([0, 0]), null);
  assert.equal(suggestBudgetPaise([0, 0, 0]), null);
  // Valid zeros mixed with real spend still count: mean 5000 -> 5000.
  assert.equal(suggestBudgetPaise([0, 10000]), 5000);
  // Mean 249.5 -> 250 -> nearest 1000 is 0, which is not a usable limit -> null.
  assert.equal(suggestBudgetPaise([0, 499]), null);
  assert.equal(suggestBudgetPaise([499, 499]), null);
});

test('suggestBudgetPaise: MAX_SAFE_INTEGER +-1 boundaries stay exact (BigInt mean + rounding)', () => {
  // Mean 9007199254740499 rounds down to 9007199254740000 (still a safe integer).
  assert.equal(suggestBudgetPaise([9007199254740499, 9007199254740499]), 9007199254740000);
  // Mean 9007199254740500 rounds half-up to 9007199254741000, above MAX_SAFE_INTEGER -> null.
  assert.equal(suggestBudgetPaise([9007199254740500, 9007199254740500]), null);
  assert.equal(suggestBudgetPaise([MAX, MAX]), null);
});
