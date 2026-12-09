import test from 'node:test';
import assert from 'node:assert/strict';
import { computeFilteredTotals } from './ledgerTotals.ts';

const tx = (over) => ({
  id: 1,
  merchant: 'M',
  category: 'Food',
  amountPaise: 10000,
  isIncome: false,
  ...over,
});

test('computeFilteredTotals: mixed spent and income sums', () => {
  const totals = computeFilteredTotals([
    tx({ id: 1, amountPaise: 45000 }),
    tx({ id: 2, amountPaise: 5000, category: 'Groceries' }),
    tx({ id: 3, amountPaise: 5000000, isIncome: true, category: 'Income' }),
  ]);
  assert.deepEqual(totals, { spentPaise: 50000, incomePaise: 5000000, count: 3 });
});

test('computeFilteredTotals: Transfer excluded from both spent and income', () => {
  const totals = computeFilteredTotals([
    tx({ id: 1, amountPaise: 120000, category: 'Transfer' }),
    tx({ id: 2, amountPaise: 90000, category: 'Transfer', isIncome: true }),
    tx({ id: 3, amountPaise: 10000 }),
  ]);
  assert.deepEqual(totals, { spentPaise: 10000, incomePaise: 0, count: 3 });
});

test('computeFilteredTotals: TRANSFER paymentMethod excluded even when category is Other (legacy rows)', () => {
  const totals = computeFilteredTotals([
    tx({ id: 1, amountPaise: 120000, category: 'Other', paymentMethod: 'TRANSFER' }),
    tx({ id: 2, amountPaise: 90000, category: 'Other', paymentMethod: 'TRANSFER', isIncome: true }),
    tx({ id: 3, amountPaise: 10000 }),
  ]);
  assert.deepEqual(totals, { spentPaise: 10000, incomePaise: 0, count: 3 });
});

test('computeFilteredTotals: deleted excluded from money totals', () => {
  const totals = computeFilteredTotals([
    tx({ id: 1, amountPaise: 45000, isDeleted: true }),
    tx({ id: 2, amountPaise: 200000, isIncome: true, isDeleted: true }),
    tx({ id: 3, amountPaise: 5000 }),
  ]);
  assert.deepEqual(totals, { spentPaise: 5000, incomePaise: 0, count: 3 });
});

test('computeFilteredTotals: empty input is all zeros', () => {
  assert.deepEqual(computeFilteredTotals([]), { spentPaise: 0, incomePaise: 0, count: 0 });
});
