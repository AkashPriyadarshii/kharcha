import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildSettlementTxPayload,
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
    { name: 'Person 1', netBalancePaise: 10000 },
    { name: 'Bob', netBalancePaise: -10000 },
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

test('prepareBalancesForSettlement: treats invalid rupee strings as 0', () => {
  const res = prepareBalancesForSettlement(
    [{ name: 'Alice', netRupees: 'not-a-number' }],
    parseSignedRupeesToPaise,
  );
  assert.deepEqual(res.parsed, [{ name: 'Alice', netBalancePaise: 0 }]);
  assert.equal(res.sumPaise, 0);
  assert.equal(res.hasNonZero, false);
});
