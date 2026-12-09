import test from 'node:test';
import assert from 'node:assert/strict';
import { isUnsortedTx, selectUnsortedQueue } from './unsorted.ts';

function tx(overrides = {}) {
  return {
    id: 1,
    merchant: 'Store',
    category: 'Other',
    isIncome: false,
    isDeleted: false,
    needsReview: false,
    timestampMs: 1000,
    ...overrides,
  };
}

test('unsorted: Other expense is queued, categorized reviewed expense is queued', () => {
  assert.equal(isUnsortedTx(tx()), true);
  assert.equal(isUnsortedTx(tx({ category: 'Food', needsReview: true })), true);
  assert.equal(isUnsortedTx(tx({ category: 'Other', needsReview: true })), true);
});

test('unsorted: excludes income, Transfer, deleted, and categorized clean expenses', () => {
  assert.equal(isUnsortedTx(tx({ isIncome: true })), false);
  assert.equal(isUnsortedTx(tx({ isIncome: true, needsReview: true })), false);
  assert.equal(isUnsortedTx(tx({ category: 'Transfer' })), false);
  assert.equal(isUnsortedTx(tx({ category: 'Transfer', needsReview: true })), false);
  assert.equal(isUnsortedTx(tx({ isDeleted: true })), false);
  assert.equal(isUnsortedTx(tx({ isDeleted: true, needsReview: true })), false);
  assert.equal(isUnsortedTx(tx({ category: 'Food' })), false);
});

test('unsorted: TRANSFER paymentMethod excluded even when category is Other (legacy rows)', () => {
  assert.equal(isUnsortedTx(tx({ category: 'Other', paymentMethod: 'TRANSFER' })), false);
  assert.equal(isUnsortedTx(tx({ category: 'Other', needsReview: true, paymentMethod: 'TRANSFER' })), false);
});

test('unsorted: selectUnsortedQueue filters and sorts oldest first', () => {
  const queue = selectUnsortedQueue([
    tx({ id: 3, timestampMs: 3000 }),
    tx({ id: 1, timestampMs: 1000, category: 'Food', needsReview: true }),
    tx({ id: 99, timestampMs: 500, category: 'Food' }),
    tx({ id: 2, timestampMs: 2000 }),
    tx({ id: 4, timestampMs: 4000, isIncome: true }),
  ]);
  assert.deepEqual(queue.map((t) => t.id), [1, 2, 3]);
});

test('unsorted: empty input and no matches yield [] without mutating input', () => {
  assert.deepEqual(selectUnsortedQueue([]), []);
  const input = [tx({ id: 1, category: 'Food' })];
  assert.deepEqual(selectUnsortedQueue(input), []);
  const mutable = [tx({ id: 2, timestampMs: 2000 }), tx({ id: 1, timestampMs: 1000 })];
  selectUnsortedQueue(mutable);
  assert.deepEqual(mutable.map((t) => t.id), [2, 1]);
});
