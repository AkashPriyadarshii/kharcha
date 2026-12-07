import test from 'node:test';
import assert from 'node:assert/strict';
import { filterTransactions, reconcileSelectedIds } from './ledgerFilter.ts';

const SAMPLE = [
  {
    id: 1,
    merchant: 'Swiggy',
    category: 'Food',
    amountPaise: 45000,
    isIncome: false,
    paymentMethod: 'UPI',
    needsReview: false,
    note: 'lunch #office',
    upiRef: '123456789012',
  },
  {
    id: 2,
    merchant: 'Salary',
    category: 'Income',
    amountPaise: 5000000,
    isIncome: true,
    paymentMethod: 'NEFT',
    needsReview: false,
    note: null,
    upiRef: null,
  },
  {
    id: 3,
    merchant: 'Metro',
    category: 'Transport',
    amountPaise: 4000,
    isIncome: false,
    paymentMethod: 'UPI_LITE',
    needsReview: true,
    note: 'commute',
    upiRef: '999888777666',
  },
  {
    id: 4,
    merchant: 'HDFC CC',
    category: 'Transfer',
    amountPaise: 120000,
    isIncome: false,
    paymentMethod: 'RUPAY_CC',
    needsReview: false,
    note: 'bill',
    upiRef: null,
  },
];

test('filterTransactions: filters by category/method/review chips', () => {
  assert.deepEqual(filterTransactions(SAMPLE, '', 'all').map((t) => t.id), [1, 2, 3, 4]);
  assert.deepEqual(filterTransactions(SAMPLE, '', 'debit').map((t) => t.id), [1, 3, 4]);
  assert.deepEqual(filterTransactions(SAMPLE, '', 'income').map((t) => t.id), [2]);
  assert.deepEqual(filterTransactions(SAMPLE, '', 'transfer').map((t) => t.id), [4]);
  assert.deepEqual(filterTransactions(SAMPLE, '', 'rupay').map((t) => t.id), [4]);
  assert.deepEqual(filterTransactions(SAMPLE, '', 'lite').map((t) => t.id), [3]);
  assert.deepEqual(filterTransactions(SAMPLE, '', 'review').map((t) => t.id), [3]);
});

test('filterTransactions: multi-token search matches merchant, note, upiRef, and amount', () => {
  assert.deepEqual(filterTransactions(SAMPLE, 'swiggy #office', 'all').map((t) => t.id), [1]);
  assert.deepEqual(filterTransactions(SAMPLE, '999888', 'all').map((t) => t.id), [3]);
  assert.deepEqual(filterTransactions(SAMPLE, '450', 'all').map((t) => t.id), [1]);
  assert.deepEqual(filterTransactions(SAMPLE, 'swiggy 999', 'all').map((t) => t.id), []);
});

test('filterTransactions: filters by exact category when provided', () => {
  assert.deepEqual(filterTransactions(SAMPLE, '', 'all', 'Food').map((t) => t.id), [1]);
  assert.deepEqual(filterTransactions(SAMPLE, '', 'all', 'Transport').map((t) => t.id), [3]);
  assert.deepEqual(filterTransactions(SAMPLE, '', 'all', null).map((t) => t.id), [1, 2, 3, 4]);
});

test('reconcileSelectedIds: prunes IDs no longer present in visible transactions', () => {
  const prev = new Set([1, 2, 99]);
  const next = reconcileSelectedIds(prev, [SAMPLE[0], SAMPLE[2]]);
  assert.deepEqual([...next], [1]);

  // Returns same Set reference when nothing changed
  const unchanged = new Set([1, 3]);
  assert.equal(reconcileSelectedIds(unchanged, [SAMPLE[0], SAMPLE[2]]), unchanged);
});
