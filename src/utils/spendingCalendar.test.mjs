import test from 'node:test';
import assert from 'node:assert/strict';
import { computeDailyTotals, spendIntensity } from './spendingCalendar.ts';

function tx(day, amountPaise, overrides = {}, year = 2026, month = 11) {
  return {
    amountPaise,
    isIncome: false,
    category: 'Food',
    timestampMs: new Date(year, month, day, 12).getTime(),
    ...overrides,
  };
}

test('spendingCalendar: totals per day in local month', () => {
  const r = computeDailyTotals([tx(3, 10000), tx(3, 5000), tx(5, 20000)], 2026, 11);
  assert.equal(r.days.length, 31);
  assert.deepEqual(r.days[2], { day: 3, spentPaise: 15000 });
  assert.deepEqual(r.days[4], { day: 5, spentPaise: 20000 });
  assert.deepEqual(r.days[0], { day: 1, spentPaise: 0 });
  assert.equal(r.maxSpentPaise, 20000);
});

test('spendingCalendar: excludes income, Transfer, deleted, and other months', () => {
  const r = computeDailyTotals(
    [
      tx(3, 10000),
      tx(3, 99900, { isIncome: true }),
      tx(3, 88800, { category: 'Transfer' }),
      tx(3, 77700, { isDeleted: true }),
      tx(3, 66600, {}, 2026, 10),
      tx(3, 55500, {}, 2025, 11),
    ],
    2026,
    11,
  );
  assert.equal(r.days[2].spentPaise, 10000);
  assert.equal(r.maxSpentPaise, 10000);
});

test('spendingCalendar: TRANSFER paymentMethod excluded even when category is Other (legacy rows)', () => {
  const r = computeDailyTotals(
    [tx(3, 10000), tx(3, 88800, { category: 'Other', paymentMethod: 'TRANSFER' })],
    2026,
    11,
  );
  assert.equal(r.days[2].spentPaise, 10000);
  assert.equal(r.maxSpentPaise, 10000);
});

test('spendingCalendar: leap Feb length 29, non-leap 28', () => {
  assert.equal(computeDailyTotals([], 2024, 1).days.length, 29);
  assert.equal(computeDailyTotals([], 2026, 1).days.length, 28);
  assert.equal(computeDailyTotals([], 2026, 11).maxSpentPaise, 0);
});

test('spendingCalendar: intensity boundaries', () => {
  assert.equal(spendIntensity(0, 10000), 0);
  assert.equal(spendIntensity(5000, 0), 0);
  assert.equal(spendIntensity(0, 0), 0);
  assert.equal(spendIntensity(1, 10000), 1);
  assert.equal(spendIntensity(3333, 10000), 1);
  assert.equal(spendIntensity(3334, 10000), 2);
  assert.equal(spendIntensity(6666, 10000), 2);
  assert.equal(spendIntensity(6667, 10000), 3);
  assert.equal(spendIntensity(10000, 10000), 3);
});
