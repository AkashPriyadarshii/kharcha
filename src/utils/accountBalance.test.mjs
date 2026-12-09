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

test('accountKeyOf trims bank and mask; missing mask yields trailing bar', () => {
  assert.equal(accountKeyOf(tx({ bankName: '  Bank A ', accountMask: ' 1234 ' })), 'Bank A|1234');
  assert.equal(accountKeyOf(tx({ bankName: 'Bank A', accountMask: undefined })), 'Bank A|');
  assert.equal(accountKeyOf(tx({ bankName: 'Bank A', accountMask: '   ' })), 'Bank A|');
  assert.equal(accountKeyOf(tx({ bankName: 'Bank A', accountMask: null })), 'Bank A|');
});

test('accountKeyOf returns null without a non-empty bank name', () => {
  assert.equal(accountKeyOf(tx({ bankName: '' })), null);
  assert.equal(accountKeyOf(tx({ bankName: '   ' })), null);
  assert.equal(accountKeyOf(tx({ bankName: null })), null);
  assert.equal(accountKeyOf(tx({ bankName: undefined })), null);
});

test('deriveBalanceAsOf walk: income +, expense -', () => {
  const txs = [
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 2000, amountPaise: 3000, isIncome: false }),
    tx({ timestampMs: 3000, amountPaise: 5000, isIncome: true }),
    tx({ timestampMs: 4000, amountPaise: 1000, isIncome: false }),
  ];
  const key = 'Bank A|1234';
  assert.equal(deriveBalanceAsOf(txs, key, 1000), 10000);
  assert.equal(deriveBalanceAsOf(txs, key, 2000), 7000);
  assert.equal(deriveBalanceAsOf(txs, key, 3500), 12000);
  assert.equal(deriveBalanceAsOf(txs, key, 4000), 11000);
});

test('deriveBalanceAsOf returns null with no anchor at or before asOf', () => {
  const key = 'Bank A|1234';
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
  assert.equal(deriveBalanceAsOf(txs, 'Bank A|1234', 4000), 8000);
});

test('deriveBalanceAsOf skips TRANSFER paymentMethod rows even when category is Other (legacy rows)', () => {
  const txs = [
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 2000, amountPaise: 4000, isIncome: false, category: 'Other', paymentMethod: 'TRANSFER' }),
    tx({ timestampMs: 2100, amountPaise: 4000, isIncome: true, category: 'Other', paymentMethod: 'TRANSFER' }),
    tx({ timestampMs: 4000, amountPaise: 2000, isIncome: false }),
  ];
  assert.equal(deriveBalanceAsOf(txs, 'Bank A|1234', 4000), 8000);
});

test('deriveBalanceAsOf uses the latest anchor at or before asOf, not the final snapshot', () => {
  const txs = [
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 2000, amountPaise: 1000, isIncome: false }),
    tx({ timestampMs: 3000, balancePaise: 50000, amountPaise: 0 }),
    tx({ timestampMs: 4000, amountPaise: 2000, isIncome: true }),
  ];
  assert.equal(deriveBalanceAsOf(txs, 'Bank A|1234', 2500), 9000);
  assert.equal(deriveBalanceAsOf(txs, 'Bank A|1234', 4000), 52000);
});

test('deriveBalanceAsOf: multiple accounts isolated', () => {
  const txs = [
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 1000, bankName: 'Bank B', accountMask: '5678', balancePaise: 20000, amountPaise: 0 }),
    tx({ timestampMs: 2000, amountPaise: 3000, isIncome: false }),
    tx({ timestampMs: 2000, bankName: 'Bank B', accountMask: '5678', amountPaise: 9000, isIncome: true }),
  ];
  assert.equal(deriveBalanceAsOf(txs, 'Bank A|1234', 3000), 7000);
  assert.equal(deriveBalanceAsOf(txs, 'Bank B|5678', 3000), 29000);
});

test('deriveBalanceAsOf handles unsorted input', () => {
  const ordered = [
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 2000, amountPaise: 3000, isIncome: false }),
    tx({ timestampMs: 3000, amountPaise: 5000, isIncome: true }),
  ];
  const shuffled = [ordered[2], ordered[0], ordered[1]];
  assert.equal(deriveBalanceAsOf(shuffled, 'Bank A|1234', 3000), 12000);
});

test('deriveBalanceAsOf tie timestamps: later input anchor wins; effects at anchor ts excluded', () => {
  const txs = [
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 1000, balancePaise: 40000, amountPaise: 0 }),
    tx({ timestampMs: 1000, amountPaise: 9999, isIncome: false }),
    tx({ timestampMs: 2000, amountPaise: 1000, isIncome: false }),
  ];
  // later-input anchor at t=1000 wins; the t=1000 expense is not > anchor ts
  assert.equal(deriveBalanceAsOf(txs, 'Bank A|1234', 2000), 39000);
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
    // no bank: not a group
    tx({ timestampMs: 1000, bankName: '', balancePaise: 55500, amountPaise: 0 }),
  ];
  const map = derivedBalancesByAccount(txs, 4000);
  assert.equal(map.get('Bank A|1234'), 8000);
  assert.equal(map.get('Bank B|5678'), -1400);
  assert.equal(map.has('Bank C|0000'), false);
  assert.equal(map.size, 2);
});

test('derivedBalancesByAccount falls back to latest snapshot when derive has no anchor as of now', () => {
  const txs = [tx({ timestampMs: 9000, balancePaise: 77700, amountPaise: 0 })];
  assert.equal(derivedBalancesByAccount(txs, 1000).get('Bank A|1234'), 77700);
});

test('derivedBalancesByAccount empty input yields empty map', () => {
  assert.equal(derivedBalancesByAccount([], 1000).size, 0);
});
