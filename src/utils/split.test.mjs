import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildSettlementTxPayload,
  isValidVpa,
  parseSplitPrefillParams,
  prepareBalancesForSettlement,
} from './split.ts';
import { parseSignedRupeesToPaise } from './money.ts';

test('prepareBalancesForSettlement: falls back to Person N when name is blank', () => {
  const res = prepareBalancesForSettlement(
    [
      { name: '  ', netRupees: '100' },
      { name: 'Bob', netRupees: '-100' },
    ],
    parseSignedRupeesToPaise,
  );
  assert.deepEqual(res.parsed, [
    { id: 'row-1', name: 'Person 1', netBalancePaise: 10000 },
    { id: 'row-2', name: 'Bob', netBalancePaise: -10000 },
  ]);
  assert.equal(res.sumPaise, 0);
  assert.equal(res.hasNonZero, true);
});

test('prepareBalancesForSettlement: detects non-zero sum', () => {
  const res = prepareBalancesForSettlement(
    [
      { name: 'Alice', netRupees: '50' },
      { name: 'Bob', netRupees: '-20' },
    ],
    parseSignedRupeesToPaise,
  );
  assert.equal(res.sumPaise, 3000);
  assert.equal(res.hasNonZero, true);
});

test('prepareBalancesForSettlement: all empty/zero balances report sumPaise=0 and hasNonZero=false', () => {
  const res = prepareBalancesForSettlement(
    [
      { name: '', netRupees: '' },
      { name: '', netRupees: '0' },
    ],
    parseSignedRupeesToPaise,
  );
  assert.equal(res.sumPaise, 0);
  assert.equal(res.hasNonZero, false);
  // Untouched draft rows are unset, not invalid: empty must not block.
  assert.equal(res.hasInvalid, false);
  assert.deepEqual(res.invalidLabels, []);
});

test('prepareBalancesForSettlement: carries stable participant ids through (VPA keying)', () => {
  const res = prepareBalancesForSettlement(
    [
      { id: 'p-7', name: 'Bob', netRupees: '10' },
      { id: 'p-9', name: 'Bob', netRupees: '-10' },
    ],
    parseSignedRupeesToPaise,
  );
  assert.deepEqual(
    res.parsed.map((p) => p.id),
    ['p-7', 'p-9'],
    'duplicate names must keep distinct stable ids',
  );
});

test('parseSplitPrefillParams: returns billRupees and split mode for valid positive amount', () => {
  const res = parseSplitPrefillParams({ amount: ' 250.50 ', merchant: ' Swiggy ' });
  assert.deepEqual(res, {
    billRupees: '250.50',
    merchant: 'Swiggy',
    mode: 'split',
  });

  const withCommas = parseSplitPrefillParams({ amount: '1,250.50', merchant: 'Zomato' });
  assert.deepEqual(withCommas, {
    billRupees: '1250.50',
    merchant: 'Zomato',
    mode: 'split',
  });
});

test('parseSplitPrefillParams: returns null when amount is missing, zero, negative, or invalid', () => {
  assert.equal(parseSplitPrefillParams({}), null);
  assert.equal(parseSplitPrefillParams({ amount: '0' }), null);
  assert.equal(parseSplitPrefillParams({ amount: '-50' }), null);
  assert.equal(parseSplitPrefillParams({ amount: 'abc' }), null);
  assert.equal(parseSplitPrefillParams({ amount: '1e5' }), null);
  assert.equal(parseSplitPrefillParams({ amount: '10.999' }), null);
});

test('buildSettlementTxPayload: formats Transfer transaction payload for settlement', () => {
  const payload = buildSettlementTxPayload({
    debtor: 'Alice',
    creditor: 'Bob',
    amountPaise: 15000,
  });
  assert.deepEqual(payload, {
    amountPaise: 15000,
    merchant: 'Alice → Bob',
    category: 'Transfer',
    note: 'Split settlement',
  });
});

test('parseSplitPrefillParams: normalizes blank merchant to null and rejects non-finite amounts', () => {
  assert.deepEqual(parseSplitPrefillParams({ amount: '100', merchant: '   ' }), {
    billRupees: '100',
    merchant: null,
    mode: 'split',
  });
  assert.equal(parseSplitPrefillParams({ amount: 'Infinity' }), null);
  assert.equal(parseSplitPrefillParams({ amount: 'NaN' }), null);
});

test('prepareBalancesForSettlement: invalid rupee strings block instead of coercing to 0', () => {
  const res = prepareBalancesForSettlement(
    [
      { name: 'Alice', netRupees: 'not-a-number' },
      { name: 'Bob', netRupees: '-100' },
    ],
    parseSignedRupeesToPaise,
  );
  // Parsed value stays 0 for the invalid row (callers must not settle it),
  // but hasInvalid/invalidLabels tell the UI to block with a message
  // instead of silently treating a typo as ₹0 owed.
  assert.deepEqual(res.parsed, [
    { id: 'row-1', name: 'Alice', netBalancePaise: 0 },
    { id: 'row-2', name: 'Bob', netBalancePaise: -10000 },
  ]);
  assert.equal(res.hasInvalid, true);
  assert.deepEqual(res.invalidLabels, ['Alice']);
});

test('isValidVpa: accepts well-formed UPIs and rejects malformed ones', () => {
  for (const ok of ['alice@okhdfcbank', 'a.b-c_d@okaxis', 'name@okbank', 'ab@ok']) {
    assert.equal(isValidVpa(ok), true, `expected valid: ${ok}`);
  }
  for (const bad of ['', 'alice', 'alice@', '@okbank', 'alice@@okbank', 'alice @okbank', 'alice@okbank!', 'a@okbank', 'alice@ok_bank']) {
    assert.equal(isValidVpa(bad), false, `expected invalid: ${bad}`);
  }
});
