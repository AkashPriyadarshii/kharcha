import test from 'node:test';
import assert from 'node:assert/strict';
import { computePeriodReview } from './periodReview.ts';

const at = (y, m, d, h = 12) => new Date(y, m - 1, d, h).getTime();
const tx = (amountPaise, isIncome, category, timestampMs, extra = {}) => ({
  amountPaise, isIncome, category, timestampMs, ...extra,
});

test('month: totals, delta pct, and zero-current category included', () => {
  const txs = [
    tx(10000, false, 'Food', at(2026, 11, 5)),          // Nov Food
    tx(5000, false, 'Food', at(2026, 10, 5)),           // Oct Food
    tx(3000, false, 'Travel', at(2026, 10, 10)),        // Oct only
    tx(20000, true, 'Salary', at(2026, 11, 1)),         // Nov income
    tx(9999, false, 'Food', at(2026, 9, 5)),            // Sep: outside both windows
  ];
  const r = computePeriodReview(txs, 'month', at(2026, 11, 15));
  assert.equal(r.startMs, at(2026, 11, 1, 0));
  assert.equal(r.endMs, at(2026, 12, 1, 0));
  assert.equal(r.prevStartMs, at(2026, 10, 1, 0));
  assert.equal(r.prevEndMs, at(2026, 11, 1, 0));
  assert.equal(r.spentPaise, 10000);
  assert.equal(r.incomePaise, 20000);
  assert.equal(r.count, 2); // 1 expense + 1 income in Nov
  // prev spent = 8000, curr 10000 -> +25%
  assert.equal(r.spentDeltaPct, 25);
  const food = r.entries.find((e) => e.category === 'Food');
  const travel = r.entries.find((e) => e.category === 'Travel');
  assert.deepEqual(food, { category: 'Food', spentPaise: 10000, deltaPaise: 5000 });
  assert.deepEqual(travel, { category: 'Travel', spentPaise: 0, deltaPaise: -3000 });
  // sorted by |delta| desc
  assert.equal(r.entries[0].category, 'Food');
});

test('week: Monday 00:00 local boundary, Sunday included, prior Sunday excluded', () => {
  const monday = new Date(2026, 10, 16); // 2026-11-16 (verify Monday below)
  assert.equal(monday.getDay(), 1);
  const txs = [
    tx(1000, false, 'Food', at(2026, 11, 16, 0)),   // Mon 00:00 exactly: in
    tx(2000, false, 'Food', at(2026, 11, 22, 23)),  // Sun: in
    tx(4000, false, 'Food', at(2026, 11, 23, 0)),   // next Mon 00:00: out
    tx(8000, false, 'Food', at(2026, 11, 15, 23)),  // prev Sun: prev week
  ];
  const r = computePeriodReview(txs, 'week', at(2026, 11, 18));
  assert.equal(r.startMs, new Date(2026, 10, 16).getTime());
  assert.equal(r.endMs, new Date(2026, 10, 23).getTime());
  assert.equal(r.prevStartMs, new Date(2026, 10, 9).getTime());
  assert.equal(r.prevEndMs, new Date(2026, 10, 16).getTime());
  assert.equal(r.spentPaise, 3000);
  assert.equal(r.spentDeltaPct, Math.round(((3000 - 8000) / 8000) * 100)); // -63 (from -62.5)
  assert.equal(r.count, 2);
});

test('year: Jan-Dec window and previous year', () => {
  const txs = [
    tx(5000, false, 'Bills', at(2026, 1, 1, 0)),
    tx(7000, false, 'Bills', at(2026, 12, 31, 23)),
    tx(9000, false, 'Bills', at(2025, 6, 15)),
    tx(11000, false, 'Bills', at(2027, 1, 1, 0)),
  ];
  const r = computePeriodReview(txs, 'year', at(2026, 6, 15));
  assert.equal(r.startMs, new Date(2026, 0, 1).getTime());
  assert.equal(r.endMs, new Date(2027, 0, 1).getTime());
  assert.equal(r.prevStartMs, new Date(2025, 0, 1).getTime());
  assert.equal(r.prevEndMs, new Date(2026, 0, 1).getTime());
  assert.equal(r.spentPaise, 12000);
  assert.equal(r.count, 2);
});

test('empty period: zeros and null pct', () => {
  const r = computePeriodReview([], 'month', at(2026, 11, 15));
  assert.equal(r.spentPaise, 0);
  assert.equal(r.incomePaise, 0);
  assert.equal(r.count, 0);
  assert.equal(r.spentDeltaPct, null);
  assert.deepEqual(r.entries, []);
});

test('prev spent 0 with current spend: pct null', () => {
  const r = computePeriodReview([tx(1000, false, 'Food', at(2026, 11, 3))], 'month', at(2026, 11, 15));
  assert.equal(r.spentPaise, 1000);
  assert.equal(r.spentDeltaPct, null);
});

test('zero, negative and non-finite amounts excluded from spent, income, count, entries', () => {
  const txs = [
    tx(2000, false, 'Food', at(2026, 11, 6)),
    tx(3000, true, 'Salary', at(2026, 11, 7)),
    tx(-5000, false, 'Food', at(2026, 11, 5)), // -₹50 must not subtract
    tx(0, false, 'Food', at(2026, 11, 5)),
    tx(Number.NaN, false, 'Food', at(2026, 11, 5)),
    tx(-5000, true, 'Salary', at(2026, 11, 5)),
    tx(0, true, 'Salary', at(2026, 11, 5)),
    tx(-5000, false, 'Food', at(2026, 10, 5)), // prev period: must not inflate/deflate prev spent
  ];
  const r = computePeriodReview(txs, 'month', at(2026, 11, 15));
  assert.equal(r.spentPaise, 2000);
  assert.equal(r.incomePaise, 3000);
  assert.equal(r.count, 2);
  assert.equal(r.spentDeltaPct, null);
  assert.deepEqual(r.entries, [{ category: 'Food', spentPaise: 2000, deltaPaise: 2000 }]);
});

test('paymentMethod TRANSFER rows excluded from spent, income, count, entries (current and previous)', () => {
  const txs = [
    tx(2000, false, 'Food', at(2026, 11, 6)),
    tx(3000, true, 'Salary', at(2026, 11, 7)),
    tx(9999, false, 'Food', at(2026, 11, 5), { paymentMethod: 'TRANSFER' }),
    tx(9999, true, 'Salary', at(2026, 11, 5), { paymentMethod: 'TRANSFER' }),
    tx(8888, false, 'Food', at(2026, 10, 5), { paymentMethod: 'TRANSFER' }), // prev period
  ];
  const r = computePeriodReview(txs, 'month', at(2026, 11, 15));
  assert.equal(r.spentPaise, 2000);
  assert.equal(r.incomePaise, 3000);
  assert.equal(r.count, 2);
  assert.equal(r.spentDeltaPct, null); // prev spent is 0 once transfers are excluded
  assert.deepEqual(r.entries, [{ category: 'Food', spentPaise: 2000, deltaPaise: 2000 }]);
});

test('Transfer and deleted rows excluded from spent, income, count, entries', () => {
  const txs = [
    tx(10000, false, 'Transfer', at(2026, 11, 5)),
    tx(10000, true, 'Transfer', at(2026, 11, 5)),
    tx(5000, false, 'Food', at(2026, 11, 5), { isDeleted: true }),
    tx(5000, true, 'Salary', at(2026, 11, 5), { isDeleted: true }),
    tx(2000, false, 'Food', at(2026, 11, 6)),
    tx(3000, true, 'Salary', at(2026, 11, 7)),
    // deleted prev-period row must not inflate previous spent
    tx(9000, false, 'Food', at(2026, 10, 6), { isDeleted: true }),
  ];
  const r = computePeriodReview(txs, 'month', at(2026, 11, 15));
  assert.equal(r.spentPaise, 2000);
  assert.equal(r.incomePaise, 3000);
  assert.equal(r.count, 2);
  assert.equal(r.spentDeltaPct, null);
  assert.deepEqual(r.entries, [{ category: 'Food', spentPaise: 2000, deltaPaise: 2000 }]);
});
