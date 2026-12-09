import test from 'node:test';
import assert from 'node:assert/strict';
import { accountKeyOf, deriveBalanceAsOf, derivedBalancesByAccount } from './accountBalance.ts';

const tx = (over) => ({
  amountPaise: 1000,
  isIncome: false,
  category: 'Food',
  bankName: 'Bank A',
  accountMask: '1234',
  timestampMs: 1000,
  ...over,
});

// Batch 5 F1 re-key justification: derived grouping adopts the canonical
// accountKeyFor keying from accountKey.ts (lowercase/collapsed bank,
// digit-normalized mask, bank escaped). Already-canonical rows keep the
// same grouping; case/whitespace/mask variants that used to split into
// separate legacy groups now merge, and mask-only rows become keyable.
test('accountKeyOf canonicalizes bank and mask; missing mask yields trailing bar', () => {
  assert.equal(accountKeyOf(tx({ bankName: '  Bank A ', accountMask: ' 1234 ' })), 'bank a|1234');
  assert.equal(accountKeyOf(tx({ bankName: 'BANK   A', accountMask: 'acct 001234' })), 'bank a|1234');
  assert.equal(accountKeyOf(tx({ bankName: 'Bank A', accountMask: undefined })), 'bank a|');
  assert.equal(accountKeyOf(tx({ bankName: 'Bank A', accountMask: '   ' })), 'bank a|');
  assert.equal(accountKeyOf(tx({ bankName: 'Bank A', accountMask: null })), 'bank a|');
  // Mask-only rows are keyable under canonical keying (legacy required a bank).
  assert.equal(accountKeyOf(tx({ bankName: '', accountMask: '1234' })), '|1234');
});

test('accountKeyOf returns null only when bank and mask both normalize empty', () => {
  assert.equal(accountKeyOf(tx({ bankName: '', accountMask: '' })), null);
  assert.equal(accountKeyOf(tx({ bankName: '   ', accountMask: null })), null);
  assert.equal(accountKeyOf(tx({ bankName: null, accountMask: undefined })), null);
  assert.equal(accountKeyOf(tx({ bankName: undefined, accountMask: '  ' })), null);
});

test('deriveBalanceAsOf walk: income +, expense -', () => {
  const txs = [
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 2000, amountPaise: 3000, isIncome: false }),
    tx({ timestampMs: 3000, amountPaise: 5000, isIncome: true }),
    tx({ timestampMs: 4000, amountPaise: 1000, isIncome: false }),
  ];
  const key = 'bank a|1234';
  assert.equal(deriveBalanceAsOf(txs, key, 1000), 10000);
  assert.equal(deriveBalanceAsOf(txs, key, 2000), 7000);
  assert.equal(deriveBalanceAsOf(txs, key, 3500), 12000);
  assert.equal(deriveBalanceAsOf(txs, key, 4000), 11000);
});

test('deriveBalanceAsOf returns null with no anchor at or before asOf', () => {
  const key = 'bank a|1234';
  assert.equal(deriveBalanceAsOf([], key, 5000), null);
  // no snapshot at all
  assert.equal(deriveBalanceAsOf([tx({ timestampMs: 1000 })], key, 5000), null);
  // snapshot only after asOf
  assert.equal(deriveBalanceAsOf([tx({ timestampMs: 9000, balancePaise: 1000 })], key, 5000), null);
  // only a deleted snapshot
  assert.equal(
    deriveBalanceAsOf([tx({ timestampMs: 1000, balancePaise: 1000, isDeleted: true })], key, 5000),
    null,
  );
  // snapshot on another account only
  assert.equal(
    deriveBalanceAsOf([tx({ timestampMs: 1000, balancePaise: 1000, accountMask: '9999' })], key, 5000),
    null,
  );
  // empty key
  assert.equal(deriveBalanceAsOf([tx({ timestampMs: 1000, balancePaise: 1000 })], '', 5000), null);
});

test('deriveBalanceAsOf skips Transfer, deleted and non-positive amounts', () => {
  const txs = [
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 2000, amountPaise: 4000, isIncome: false, category: 'Transfer' }),
    tx({ timestampMs: 2100, amountPaise: 4000, isIncome: true, category: 'Transfer' }),
    tx({ timestampMs: 3000, amountPaise: 7000, isIncome: false, isDeleted: true }),
    tx({ timestampMs: 3100, amountPaise: 0, isIncome: true }),
    tx({ timestampMs: 3200, amountPaise: -5000, isIncome: true }),
    tx({ timestampMs: 4000, amountPaise: 2000, isIncome: false }),
  ];
  assert.equal(deriveBalanceAsOf(txs, 'bank a|1234', 4000), 8000);
});

test('deriveBalanceAsOf skips TRANSFER paymentMethod rows even when category is Other (legacy rows)', () => {
  const txs = [
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 2000, amountPaise: 4000, isIncome: false, category: 'Other', paymentMethod: 'TRANSFER' }),
    tx({ timestampMs: 2100, amountPaise: 4000, isIncome: true, category: 'Other', paymentMethod: 'TRANSFER' }),
    tx({ timestampMs: 4000, amountPaise: 2000, isIncome: false }),
  ];
  assert.equal(deriveBalanceAsOf(txs, 'bank a|1234', 4000), 8000);
});

test('deriveBalanceAsOf uses the latest anchor at or before asOf, not the final snapshot', () => {
  const txs = [
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 2000, amountPaise: 1000, isIncome: false }),
    tx({ timestampMs: 3000, balancePaise: 50000, amountPaise: 0 }),
    tx({ timestampMs: 4000, amountPaise: 2000, isIncome: true }),
  ];
  assert.equal(deriveBalanceAsOf(txs, 'bank a|1234', 2500), 9000);
  assert.equal(deriveBalanceAsOf(txs, 'bank a|1234', 4000), 52000);
});

test('deriveBalanceAsOf: multiple accounts isolated', () => {
  const txs = [
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 1000, bankName: 'Bank B', accountMask: '5678', balancePaise: 20000, amountPaise: 0 }),
    tx({ timestampMs: 2000, amountPaise: 3000, isIncome: false }),
    tx({ timestampMs: 2000, bankName: 'Bank B', accountMask: '5678', amountPaise: 9000, isIncome: true }),
  ];
  assert.equal(deriveBalanceAsOf(txs, 'bank a|1234', 3000), 7000);
  assert.equal(deriveBalanceAsOf(txs, 'bank b|5678', 3000), 29000);
});

test('deriveBalanceAsOf handles unsorted input', () => {
  const ordered = [
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 2000, amountPaise: 3000, isIncome: false }),
    tx({ timestampMs: 3000, amountPaise: 5000, isIncome: true }),
  ];
  const shuffled = [ordered[2], ordered[0], ordered[1]];
  assert.equal(deriveBalanceAsOf(shuffled, 'bank a|1234', 3000), 12000);
});

test('deriveBalanceAsOf tie timestamps: later input anchor wins; effects at anchor ts excluded', () => {
  const txs = [
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 1000, balancePaise: 40000, amountPaise: 0 }),
    tx({ timestampMs: 1000, amountPaise: 9999, isIncome: false }),
    tx({ timestampMs: 2000, amountPaise: 1000, isIncome: false }),
  ];
  // later-input anchor at t=1000 wins; the t=1000 expense is not > anchor ts
  assert.equal(deriveBalanceAsOf(txs, 'bank a|1234', 2000), 39000);
});

test('derivedBalancesByAccount derives past the latest snapshot and isolates accounts', () => {
  const txs = [
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 2000, amountPaise: 2500, isIncome: false }),
    tx({ timestampMs: 3000, amountPaise: 500, isIncome: true }),
    tx({ timestampMs: 1000, bankName: 'Bank B', accountMask: '5678', balancePaise: -700, amountPaise: 0 }),
    tx({ timestampMs: 2000, bankName: 'Bank B', accountMask: '5678', amountPaise: 700, isIncome: false }),
    // no snapshot ever: not a group
    tx({ timestampMs: 2000, bankName: 'Bank C', accountMask: '0000', amountPaise: 100, isIncome: true }),
    // no bank and no mask: not a group
    tx({ timestampMs: 1000, bankName: '', accountMask: '', balancePaise: 55500, amountPaise: 0 }),
  ];
  const map = derivedBalancesByAccount(txs, 4000);
  assert.equal(map.get('bank a|1234'), 8000);
  assert.equal(map.get('bank b|5678'), -1400);
  assert.equal(map.has('Bank C|0000'), false);
  assert.equal(map.size, 2);
});

test('derivedBalancesByAccount falls back to latest snapshot when derive has no anchor as of now', () => {
  const txs = [tx({ timestampMs: 9000, balancePaise: 77700, amountPaise: 0 })];
  assert.equal(derivedBalancesByAccount(txs, 1000).get('bank a|1234'), 77700);
});

test('derivedBalancesByAccount merges bank/mask variants into one canonical group', () => {
  const txs = [
    tx({ timestampMs: 1000, bankName: 'Bank A', accountMask: '1234', balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 2000, bankName: '  BANK   a ', accountMask: 'xx1234', amountPaise: 3000, isIncome: false }),
  ];
  const map = derivedBalancesByAccount(txs, 3000);
  assert.equal(map.size, 1);
  assert.equal(map.get('bank a|1234'), 7000);
});

test('derivedBalancesByAccount groups mask-only rows under the leading-bar canonical key', () => {
  const txs = [
    tx({ timestampMs: 1000, bankName: '', accountMask: '1234', balancePaise: 55500, amountPaise: 0 }),
    tx({ timestampMs: 2000, bankName: null, accountMask: '1234', amountPaise: 500, isIncome: true }),
  ];
  assert.equal(derivedBalancesByAccount(txs, 3000).get('|1234'), 56000);
});

test('deriveBalanceAsOf accepts a legacy (non-canonical) key by canonicalizing on read', () => {
  const txs = [
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 2000, amountPaise: 3000, isIncome: false }),
  ];
  assert.equal(deriveBalanceAsOf(txs, 'Bank A|1234', 2000), 7000);
});

test('derivedBalancesByAccount empty input yields empty map', () => {
  assert.equal(derivedBalancesByAccount([], 1000).size, 0);
});
