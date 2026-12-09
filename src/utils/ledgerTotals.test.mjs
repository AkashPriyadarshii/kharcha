import test from 'node:test';
import assert from 'node:assert/strict';
import { computeFilteredTotals } from './ledgerTotals.ts';

const tx = (overrides) => ({
  amountPaise: 10000,
  isIncome: false,
  category: 'Food',
  isDeleted: false,
  ...overrides,
});

test('computeFilteredTotals: mixed spent and income sum separately', () => {
  const result = computeFilteredTotals([
    tx({ amountPaise: 45000, category: 'Food' }),
    tx({ amountPaise: 5000, category: 'Transport' }),
    tx({ amountPaise: 5000000, isIncome: true, category: 'Income' }),
  ]);
  assert.deepEqual(result, { spentPaise: 50000, incomePaise: 5000000, count: 3 });
});

test('computeFilteredTotals: Transfer rows excluded from both spent and income', () => {
  const result = computeFilteredTotals([
    tx({ amountPaise: 120000, category: 'Transfer' }),
    tx({ amountPaise: 80000, isIncome: true, category: 'Transfer' }),
    tx({ amountPaise: 10000, category: 'Food' }),
  ]);
  assert.deepEqual(result, { spentPaise: 10000, incomePaise: 0, count: 3 });
});

test('computeFilteredTotals: deleted rows excluded from money totals', () => {
  const result = computeFilteredTotals([
    tx({ amountPaise: 45000, isDeleted: true }),
    tx({ amountPaise: 5000000, isIncome: true, isDeleted: true }),
    tx({ amountPaise: 5000 }),
  ]);
  assert.deepEqual(result, { spentPaise: 5000, incomePaise: 0, count: 3 });
});

test('computeFilteredTotals: empty list yields zeros', () => {
  assert.deepEqual(computeFilteredTotals([]), { spentPaise: 0, incomePaise: 0, count: 0 });
});

test('computeFilteredTotals: rows without isDeleted count as live', () => {
  const result = computeFilteredTotals([{ amountPaise: 2500, isIncome: false, category: 'Other' }]);
  assert.deepEqual(result, { spentPaise: 2500, incomePaise: 0, count: 1 });
});
