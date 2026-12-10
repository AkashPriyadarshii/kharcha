import test from 'node:test';
import assert from 'node:assert/strict';
import { computePulseBudgetMetrics } from './pulseMetrics.ts';

test('computePulseBudgetMetrics: normal budget calculation', () => {
  // 2026-04-15 (30 days in April): dayOfMonth=15, daysLeft=16, pacePct=50
  const nowMs = new Date(2026, 3, 15, 12, 0, 0).getTime();
  const res = computePulseBudgetMetrics(10_000, 30_000, nowMs);
  assert.equal(res.remaining, 20_000);
  assert.equal(res.pct, 33);
  assert.equal(res.daysLeft, 16);
  assert.equal(res.pacePct, 50);
  assert.equal(res.dailySafe, Math.floor(20_000 / 16));
});

test('computePulseBudgetMetrics: zero monthlyLimitPaise does not produce NaN', () => {
  const nowMs = new Date(2026, 3, 15, 12, 0, 0).getTime();
  const resZeroSpend = computePulseBudgetMetrics(0, 0, nowMs);
  assert.equal(resZeroSpend.pct, 0);
  assert.equal(resZeroSpend.dailySafe, 0);

  const resWithSpend = computePulseBudgetMetrics(5_000, 0, nowMs);
  assert.equal(resWithSpend.pct, 100);
  assert.equal(resWithSpend.remaining, -5_000);
  assert.equal(resWithSpend.dailySafe, 0);
});

test('computePulseBudgetMetrics: overspent caps pct at 100 and dailySafe at 0', () => {
  const nowMs = new Date(2026, 3, 30, 12, 0, 0).getTime();
  const res = computePulseBudgetMetrics(45_000, 30_000, nowMs);
  assert.equal(res.remaining, -15_000);
  assert.equal(res.pct, 100);
  assert.equal(res.daysLeft, 1);
  assert.equal(res.pacePct, 100);
  assert.equal(res.dailySafe, 0);
});

test('computePulseBudgetMetrics: today-vs-tomorrow safe-to-spend with spentTodayPaise', () => {
  // 2026-04-15 (30 days in April): daysLeft=16, tomorrow daysLeft=15
  const nowMs = new Date(2026, 3, 15, 12, 0, 0).getTime();
  // Before today: 10_000 spent of 30_000 -> 20_000 remaining -> dailyAllowance = floor(20_000/16) = 1250
  // Spend 500 today -> total spendPaise = 10_500, remaining = 19_500
  const res = computePulseBudgetMetrics(10_500, 30_000, nowMs, 500);
  assert.equal(res.spentTodayPaise, 500);
  assert.equal(res.todayRemainingPaise, 1250 - 500);
  assert.equal(res.tomorrowDailySafePaise, Math.floor(19_500 / 15));
});

test('computePulseBudgetMetrics: todayRemainingPaise can go negative when overspent today', () => {
  const nowMs = new Date(2026, 3, 15, 12, 0, 0).getTime();
  // Before today: 10_000 spent of 30_000 -> dailyAllowance = 1250
  // Spend 2_000 today -> total spendPaise = 12_000, remaining = 18_000
  const res = computePulseBudgetMetrics(12_000, 30_000, nowMs, 2_000);
  assert.equal(res.spentTodayPaise, 2_000);
  assert.equal(res.todayRemainingPaise, 1250 - 2_000);
  assert.equal(res.tomorrowDailySafePaise, Math.floor(18_000 / 15));
});

test('computePulseBudgetMetrics: last day of month sets tomorrowDailySafePaise to 0', () => {
  const nowMs = new Date(2026, 3, 30, 12, 0, 0).getTime();
  const res = computePulseBudgetMetrics(25_000, 30_000, nowMs, 1_000);
  assert.equal(res.daysLeft, 1);
  assert.equal(res.spentTodayPaise, 1_000);
  assert.equal(res.todayRemainingPaise, 6_000 - 1_000);
  assert.equal(res.tomorrowDailySafePaise, 0);
});

test('computePulseBudgetMetrics: backwards compatible defaults when spentTodayPaise omitted', () => {
  const nowMs = new Date(2026, 3, 15, 12, 0, 0).getTime();
  const res = computePulseBudgetMetrics(10_000, 30_000, nowMs);
  assert.equal(res.spentTodayPaise, 0);
  assert.equal(res.todayRemainingPaise, res.dailySafe);
  assert.equal(res.tomorrowDailySafePaise, Math.floor(20_000 / 15));
});

test('computePulseBudgetMetrics daysOver: over pace positive, under pace negative, fraction truncated, no budget 0', () => {
  // April 2026: 30 days, dayOfMonth 15. daysOver = trunc(spend*30/limit - 15).
  const nowMs = new Date(2026, 3, 15, 12, 0, 0).getTime();
  assert.equal(computePulseBudgetMetrics(20_000, 30_000, nowMs).daysOver, 5); // 20 - 15
  assert.equal(computePulseBudgetMetrics(10_000, 30_000, nowMs).daysOver, -5); // 10 - 15
  assert.equal(computePulseBudgetMetrics(15_500, 30_000, nowMs).daysOver, 0); // trunc(15.5 - 15) = trunc(0.5)
  assert.equal(computePulseBudgetMetrics(9_500, 30_000, nowMs).daysOver, -5); // trunc(9.5 - 15) = trunc(-5.5) toward zero
  assert.equal(computePulseBudgetMetrics(5_000, 0, nowMs).daysOver, 0); // no budget
});

test('computePulseBudgetMetrics: clamps negative spentTodayPaise and negative spendPaise', () => {
  const nowMs = new Date(2026, 3, 15, 12, 0, 0).getTime();
  const negToday = computePulseBudgetMetrics(10_000, 30_000, nowMs, -500);
  assert.equal(negToday.spentTodayPaise, 0);
  assert.equal(negToday.todayRemainingPaise, negToday.dailySafe);

  const negSpend = computePulseBudgetMetrics(-1_000, 30_000, nowMs);
  assert.equal(negSpend.pct, 0);
  assert.equal(negSpend.remaining, 31_000);
});
