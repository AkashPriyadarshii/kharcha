import test from 'node:test';
import assert from 'node:assert/strict';
import { computeNetWorth } from './netWorth.ts';

// Derived-balance sign (accountBalance.signedEffectPaise): income adds,
// expense subtracts from a stated anchor, so a negative derived balance
// means net spend exceeded the anchor. For bank/wallet that is an
// overdraft (debt-like, counted as a liability + partial); for card/loan
// its magnitude is the amount owed.
const row = (over = {}) => ({ key: 'k', type: 'bank', derivedBalancePaise: 0, ...over });

test('mixed bank+wallet assets and card+loan liabilities partition exactly', () => {
  const r = computeNetWorth([
    row({ key: 'bank', type: 'bank', derivedBalancePaise: 100_000 }),
    row({ key: 'wallet', type: 'wallet', derivedBalancePaise: 25_000 }),
    row({ key: 'card', type: 'card', derivedBalancePaise: -40_000 }),
    row({ key: 'loan', type: 'loan', derivedBalancePaise: -60_000 }),
  ]);
  assert.deepEqual(r, {
    assetsPaise: 125_000,
    liabilitiesPaise: 100_000,
    netPaise: 25_000,
    unknownPaise: 0,
    partial: false,
    countedRows: 4,
  });
});

test('net may be negative and is returned as-is', () => {
  const r = computeNetWorth([
    row({ key: 'bank', derivedBalancePaise: 10_000 }),
    row({ key: 'card', type: 'card', derivedBalancePaise: -30_000 }),
  ]);
  assert.deepEqual(r, {
    assetsPaise: 10_000,
    liabilitiesPaise: 30_000,
    netPaise: -20_000,
    unknownPaise: 0,
    partial: false,
    countedRows: 2,
  });
});

test('card credit balance is neither asset nor negative debt: owed floors at 0, excess goes to unknown + partial', () => {
  const r = computeNetWorth([row({ key: 'card', type: 'card', derivedBalancePaise: 7_500 })]);
  assert.deepEqual(r, {
    assetsPaise: 0,
    liabilitiesPaise: 0,
    netPaise: 0,
    unknownPaise: 7_500,
    partial: true,
    countedRows: 1,
  });
});

test('overpaid loan (positive derived) goes to unknown + partial, never assets', () => {
  const r = computeNetWorth([row({ key: 'loan', type: 'loan', derivedBalancePaise: 9_000 })]);
  assert.deepEqual(r, {
    assetsPaise: 0,
    liabilitiesPaise: 0,
    netPaise: 0,
    unknownPaise: 9_000,
    partial: true,
    countedRows: 1,
  });
});

test('bank/wallet overdraft (negative derived) is debt-like: liabilities at abs value + partial, never unknown', () => {
  const r = computeNetWorth([
    row({ key: 'bank', derivedBalancePaise: -12_000 }),
    row({ key: 'wallet', type: 'wallet', derivedBalancePaise: -3_000 }),
    row({ key: 'savings', derivedBalancePaise: 50_000 }),
  ]);
  assert.deepEqual(r, {
    assetsPaise: 50_000,
    liabilitiesPaise: 15_000,
    netPaise: 35_000,
    unknownPaise: 0,
    partial: true,
    countedRows: 3,
  });
});

test('single -₹50 bank balance is a liability: net -5000 paise, partial, nothing unknown', () => {
  const r = computeNetWorth([row({ key: 'bank', derivedBalancePaise: -5_000 })]);
  assert.deepEqual(r, {
    assetsPaise: 0,
    liabilitiesPaise: 5_000,
    netPaise: -5_000,
    unknownPaise: 0,
    partial: true,
    countedRows: 1,
  });
});

test('unknown type is its own bucket at abs value (sign lost) + partial, excluded from both sides', () => {
  const r = computeNetWorth([
    row({ key: 'mystery-pos', type: 'unknown', derivedBalancePaise: 8_000 }),
    row({ key: 'mystery-neg', type: 'unknown', derivedBalancePaise: -2_000 }),
    row({ key: 'bank', derivedBalancePaise: 20_000 }),
  ]);
  assert.deepEqual(r, {
    assetsPaise: 20_000,
    liabilitiesPaise: 0,
    netPaise: 20_000,
    unknownPaise: 10_000,
    partial: true,
    countedRows: 3,
  });
});

test('all-unknown portfolio is a counted, partial zero headline — NOT null', () => {
  const r = computeNetWorth([row({ key: 'x', type: 'unknown', derivedBalancePaise: -4_500 })]);
  assert.deepEqual(r, {
    assetsPaise: 0,
    liabilitiesPaise: 0,
    netPaise: 0,
    unknownPaise: 4_500,
    partial: true,
    countedRows: 1,
  });
});

test('null derived is skipped (not counted) and marks partial; valid rows still count', () => {
  const r = computeNetWorth([
    row({ key: 'bank', derivedBalancePaise: 15_000 }),
    row({ key: 'gap', type: 'card', derivedBalancePaise: null }),
  ]);
  assert.deepEqual(r, {
    assetsPaise: 15_000,
    liabilitiesPaise: 0,
    netPaise: 15_000,
    unknownPaise: 0,
    partial: true,
    countedRows: 1,
  });
});

test('non-safe-integer derived (fraction, NaN, Infinity, past MAX_SAFE) is skipped + partial', () => {
  for (const bad of [1.5, Number.NaN, Number.POSITIVE_INFINITY, Number.MAX_SAFE_INTEGER + 1]) {
    const r = computeNetWorth([
      row({ key: 'bank', derivedBalancePaise: 1_000 }),
      row({ key: 'bad', derivedBalancePaise: bad }),
    ]);
    assert.deepEqual(r, {
      assetsPaise: 1_000,
      liabilitiesPaise: 0,
      netPaise: 1_000,
      unknownPaise: 0,
      partial: true,
      countedRows: 1,
    }, String(bad));
  }
});

test('off-enum runtime type is skipped + partial, never guessed as asset or debt', () => {
  const r = computeNetWorth([
    row({ key: 'bank', derivedBalancePaise: 2_000 }),
    row({ key: 'odd', type: 'crypto', derivedBalancePaise: 99_000 }),
  ]);
  assert.deepEqual(r, {
    assetsPaise: 2_000,
    liabilitiesPaise: 0,
    netPaise: 2_000,
    unknownPaise: 0,
    partial: true,
    countedRows: 1,
  });
});

test('empty input and all-null derived return null (no counted rows)', () => {
  assert.equal(computeNetWorth([]), null);
  assert.equal(computeNetWorth([row({ derivedBalancePaise: null })]), null);
  assert.equal(computeNetWorth(null), null);
});

test('inactive rows are skipped entirely: not counted, no partial — even with null derived, unknown type, or bad type', () => {
  const r = computeNetWorth([
    row({ key: 'bank', derivedBalancePaise: 5_000, active: true }),
    row({ key: 'dead-bank', derivedBalancePaise: 90_000, active: false }),
    row({ key: 'dead-gap', type: 'unknown', derivedBalancePaise: null, active: false }),
    row({ key: 'dead-odd', type: 'crypto', derivedBalancePaise: 1, active: false }),
  ]);
  assert.deepEqual(r, {
    assetsPaise: 5_000,
    liabilitiesPaise: 0,
    netPaise: 5_000,
    unknownPaise: 0,
    partial: false,
    countedRows: 1,
  });
  // Inactive-only input has no counted rows.
  assert.equal(computeNetWorth([row({ derivedBalancePaise: 5_000, active: false })]), null);
});

test('zero derived balances are counted rows in their type bucket (no partial except unknown type)', () => {
  assert.deepEqual(computeNetWorth([row({ derivedBalancePaise: 0 })]), {
    assetsPaise: 0, liabilitiesPaise: 0, netPaise: 0, unknownPaise: 0, partial: false, countedRows: 1,
  });
  assert.deepEqual(computeNetWorth([row({ type: 'card', derivedBalancePaise: 0 })]), {
    assetsPaise: 0, liabilitiesPaise: 0, netPaise: 0, unknownPaise: 0, partial: false, countedRows: 1,
  });
  assert.deepEqual(computeNetWorth([row({ type: 'unknown', derivedBalancePaise: 0 })]), {
    assetsPaise: 0, liabilitiesPaise: 0, netPaise: 0, unknownPaise: 0, partial: true, countedRows: 1,
  });
});

test('overflow past MAX_SAFE_INTEGER in any bucket at any accumulation returns null', () => {
  const MAX = Number.MAX_SAFE_INTEGER;
  assert.equal(computeNetWorth([
    row({ key: 'a', derivedBalancePaise: MAX }),
    row({ key: 'b', derivedBalancePaise: 1 }),
  ]), null);
  assert.equal(computeNetWorth([
    row({ key: 'a', type: 'card', derivedBalancePaise: -MAX }),
    row({ key: 'b', type: 'loan', derivedBalancePaise: -1 }),
  ]), null);
  assert.equal(computeNetWorth([
    row({ key: 'a', type: 'unknown', derivedBalancePaise: MAX }),
    row({ key: 'b', type: 'unknown', derivedBalancePaise: 1 }),
  ]), null);
  assert.equal(computeNetWorth([
    row({ key: 'a', type: 'card', derivedBalancePaise: MAX }),
    row({ key: 'b', type: 'card', derivedBalancePaise: 1 }),
  ]), null);
  // Bank/wallet overdrafts accumulate into liabilities, so they overflow there too.
  assert.equal(computeNetWorth([
    row({ key: 'a', derivedBalancePaise: -MAX }),
    row({ key: 'b', type: 'wallet', derivedBalancePaise: -1 }),
  ]), null);
});

test('frozen inputs are not mutated', () => {
  const rows = Object.freeze([
    Object.freeze(row({ key: 'bank', derivedBalancePaise: 3_000 })),
    Object.freeze(row({ key: 'card', type: 'card', derivedBalancePaise: -1_000 })),
  ]);
  const r = computeNetWorth(rows);
  assert.deepEqual(r, {
    assetsPaise: 3_000, liabilitiesPaise: 1_000, netPaise: 2_000,
    unknownPaise: 0, partial: false, countedRows: 2,
  });
  assert.deepEqual(rows.map((r2) => ({ ...r2 })), [
    { key: 'bank', type: 'bank', derivedBalancePaise: 3_000 },
    { key: 'card', type: 'card', derivedBalancePaise: -1_000 },
  ]);
});
