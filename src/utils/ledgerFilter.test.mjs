import test from 'node:test';
import assert from 'node:assert/strict';
import { filterTransactions, reconcileSelectedIds, sortTransactions } from './ledgerFilter.ts';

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

test('filterTransactions: unsorted uses isUnsortedTx (Other clean + needsReview), review unchanged', () => {
  const base = { merchant: 'Store', amountPaise: 10000, paymentMethod: 'UPI', timestampMs: 1000 };
  const txs = [
    { ...base, id: 1, category: 'Other', isIncome: false, needsReview: false },
    { ...base, id: 2, category: 'Food', isIncome: false, needsReview: true },
    { ...base, id: 3, category: 'Other', isIncome: false, needsReview: true },
    { ...base, id: 4, category: 'Food', isIncome: false, needsReview: false },
    { ...base, id: 5, category: 'Other', isIncome: true, needsReview: false },
    { ...base, id: 6, category: 'Other', isIncome: false, needsReview: false, paymentMethod: 'TRANSFER' },
    { ...base, id: 7, category: 'Transfer', isIncome: false, needsReview: true },
    { ...base, id: 8, category: 'Other', isIncome: false, needsReview: false, isDeleted: true },
  ];
  assert.deepEqual(filterTransactions(txs, '', 'unsorted').map((t) => t.id), [1, 2, 3]);
  assert.deepEqual(filterTransactions(txs, '', 'review').map((t) => t.id), [2, 3, 7]);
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

const SORTABLE = [
  { id: 11, merchant: 'Zeta', category: 'Food', amountPaise: 30000, isIncome: false, timestampMs: 3000 },
  { id: 12, merchant: 'alpha Mart', category: 'Groceries', amountPaise: 10000, isIncome: false, timestampMs: 1000 },
  { id: 13, merchant: 'Metro', category: 'Transport', amountPaise: 20000, isIncome: false, timestampMs: 2000 },
];

test('sortTransactions: newest is timestamp desc, oldest is timestamp asc', () => {
  assert.deepEqual(sortTransactions(SORTABLE, 'newest').map((t) => t.id), [11, 13, 12]);
  assert.deepEqual(sortTransactions(SORTABLE, 'oldest').map((t) => t.id), [12, 13, 11]);
});

test('sortTransactions: amountDesc/amountAsc order by amountPaise', () => {
  assert.deepEqual(sortTransactions(SORTABLE, 'amountDesc').map((t) => t.id), [11, 13, 12]);
  assert.deepEqual(sortTransactions(SORTABLE, 'amountAsc').map((t) => t.id), [12, 13, 11]);
});

test('sortTransactions: name orders merchant asc via localeCompare', () => {
  assert.deepEqual(sortTransactions(SORTABLE, 'name').map((t) => t.id), [12, 13, 11]);
});

test('sortTransactions: does not mutate input array', () => {
  const input = [...SORTABLE];
  const before = input.map((t) => t.id);
  const result = sortTransactions(input, 'amountDesc');
  assert.deepEqual(input.map((t) => t.id), before);
  assert.notEqual(result, input);
});

test('sortTransactions: stable for equal keys', () => {
  const ties = [
    { id: 21, merchant: 'Same', category: 'Food', amountPaise: 5000, isIncome: false, timestampMs: 5000 },
    { id: 22, merchant: 'Same', category: 'Food', amountPaise: 5000, isIncome: false, timestampMs: 5000 },
    { id: 23, merchant: 'Same', category: 'Food', amountPaise: 5000, isIncome: false, timestampMs: 5000 },
  ];
  for (const key of ['newest', 'oldest', 'amountDesc', 'amountAsc', 'name']) {
    assert.deepEqual(sortTransactions(ties, key).map((t) => t.id), [21, 22, 23], key);
  }
});

test('reconcileSelectedIds: prunes IDs no longer present in visible transactions', () => {
  const prev = new Set([1, 2, 99]);
  const next = reconcileSelectedIds(prev, [SAMPLE[0], SAMPLE[2]]);
  assert.deepEqual([...next], [1]);

  // Returns same Set reference when nothing changed
  const unchanged = new Set([1, 3]);
  assert.equal(reconcileSelectedIds(unchanged, [SAMPLE[0], SAMPLE[2]]), unchanged);
});
