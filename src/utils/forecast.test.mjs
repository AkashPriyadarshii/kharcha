import test from 'node:test';
import assert from 'node:assert/strict';
import { computeMonthForecast } from './forecast.ts';

const d = (y, m, day) => new Date(y, m, day, 12, 0, 0).getTime();
const exp = (ms, paise) => ({ amountPaise: paise, isIncome: false, category: 'Food', timestampMs: ms });
const inc = (ms, paise) => ({ amountPaise: paise, isIncome: true, category: 'Income', timestampMs: ms });

test('forecast: projected + usual from prior 3 complete months', () => {
  const now = d(2026, 3, 15); // Apr 15, 30-day month, elapsed 15
  const txs = [
    exp(d(2026, 3, 2), 15000), // current month spent 15000
    exp(d(2026, 2, 5), 20000), // Mar
    exp(d(2026, 1, 5), 21000), // Feb
    exp(d(2026, 0, 5), 19000), // Jan
    inc(d(2026, 3, 1), 999999), // income ignored
    exp(d(2026, 4, 1), 7777), // future ignored
    { ...exp(d(2026, 3, 3), 5555), category: 'Transfer' }, // transfer ignored
    { ...exp(d(2026, 3, 4), 4444), isDeleted: true }, // deleted ignored
  ];
  const f = computeMonthForecast(txs, now);
  assert.equal(f.spentPaise, 15000);
  assert.equal(f.projectedPaise, 30000); // 15000*30/15
  assert.equal(f.usualPaise, 20000);
  assert.equal(f.overUsualPaise, 10000);
  assert.equal(f.dailyToStayAtUsualPaise, Math.floor((20000 - 15000) / 16));
  assert.equal(f.elapsedDays, 15);
  assert.equal(f.daysLeftInclToday, 16);
});

test('forecast: TRANSFER paymentMethod excluded even when category is Other (legacy rows)', () => {
  const now = d(2026, 3, 15);
  const txs = [
    exp(d(2026, 3, 2), 15000),
    { ...exp(d(2026, 3, 3), 7000), category: 'Other', paymentMethod: 'TRANSFER' },
    { ...exp(d(2026, 3, 4), 8000), category: 'Other', paymentMethod: 'TRANSFER', isIncome: true },
    exp(d(2026, 2, 5), 9000),
    { ...exp(d(2026, 2, 6), 4000), category: 'Other', paymentMethod: 'TRANSFER' },
  ];
  const f = computeMonthForecast(txs, now);
  assert.equal(f.spentPaise, 15000);
});

test('forecast: suppressed before day 7, usual null when a prior month is empty', () => {
  const now = d(2026, 3, 3);
  const txs = [exp(d(2026, 3, 1), 5000), exp(d(2026, 2, 2), 9000)];
  const f = computeMonthForecast(txs, now);
  assert.equal(f.projectedPaise, null);
  assert.equal(f.usualPaise, null);
  assert.equal(f.overUsualPaise, null);
  assert.equal(f.dailyToStayAtUsualPaise, null);
});

test('forecast: under usual gives no overage lines', () => {
  const now = d(2026, 3, 20);
  const txs = [
    exp(d(2026, 3, 2), 6000),
    exp(d(2026, 2, 2), 30000),
    exp(d(2026, 1, 2), 30000),
    exp(d(2026, 0, 2), 30000),
  ];
  const f = computeMonthForecast(txs, now);
  assert.equal(f.projectedPaise, 9000); // 6000*30/20
  assert.equal(f.usualPaise, 30000);
  assert.equal(f.overUsualPaise, null);
  assert.equal(f.dailyToStayAtUsualPaise, null);
});

test('forecast: empty current month (0 counted rows) gives null projected, not ₹0', () => {
  const now = d(2026, 3, 15); // day >= 7, so the day gate alone would project 0
  const f = computeMonthForecast([], now);
  assert.equal(f.spentPaise, 0);
  assert.equal(f.projectedPaise, null);
  assert.equal(f.overUsualPaise, null);
});

test('forecast: single current-month tx still projects', () => {
  const now = d(2026, 3, 15);
  const f = computeMonthForecast([exp(d(2026, 3, 2), 15000)], now);
  assert.equal(f.spentPaise, 15000);
  assert.equal(f.projectedPaise, 30000); // 15000*30/15
});
