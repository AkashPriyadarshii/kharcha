import test from 'node:test';
import assert from 'node:assert/strict';
import { computeRecurringCommitments, detectPriceChanges } from './recurringCommitments.ts';

const d = (y, m, day) => new Date(y, m, day, 12, 0, 0).getTime();

test('monthly equivalent: weekly x52/12, yearly /12, one rounding at total', () => {
  const subs = [
    { merchant: 'W', amountPaise: 1200, cadence: 'Weekly', nextExpectedMs: d(2026, 3, 20) },
    { merchant: 'M', amountPaise: 3000, cadence: 'Monthly', nextExpectedMs: d(2026, 3, 20) },
    { merchant: 'Y', amountPaise: 12000, cadence: 'Yearly', nextExpectedMs: d(2026, 3, 20) },
  ];
  const c = computeRecurringCommitments(subs, d(2026, 3, 15));
  // twelfths = 1200*52 + 3000*12 + 12000 = 62400+36000+12000=110400; /12 = 9200
  assert.equal(c.monthlyEquivalentPaise, 9200);
});

test('due-this-month expands weekly cadence and clamps monthly 31st anchor', () => {
  const subs = [
    { merchant: 'W', amountPaise: 1000, cadence: 'Weekly', nextExpectedMs: d(2026, 0, 7) }, // overdue anchor rolls forward
    { merchant: 'M31', amountPaise: 5000, cadence: 'Monthly', nextExpectedMs: d(2026, 0, 31) },
  ];
  // "today" = Feb 10 2026: weekly occurrences Feb 11,18,25 (Wednesdays from Jan 7 +7d steps... anchor Jan7 Wed -> Feb11 Wed)
  const c = computeRecurringCommitments(subs, d(2026, 1, 10));
  const weekly = c.occurrences.filter((o) => o.merchant === 'W');
  assert.deepEqual(weekly.map((o) => o.dueMs), [d(2026, 1, 11), d(2026, 1, 18), d(2026, 1, 25)]);
  assert.equal(weekly.reduce((s, o) => s + o.amountPaise, 0), 3000);
  // Jan31 monthly anchor clamps to Feb 28 in Feb — must appear exactly once in Feb window.
  const m31 = c.occurrences.filter((o) => o.merchant === 'M31');
  assert.equal(m31.length, 1);
  assert.equal(new Date(m31[0].dueMs).getDate(), 28);
  assert.equal(c.dueThisMonthPaise, 8000); // 3 weekly (1000) + 1 monthly (5000)
});

test('phantom dues: weekly anchor 2023-12-04 roll-forward past 60-step cap emits nothing at 2026-12-09', () => {
  const c = computeRecurringCommitments(
    [{ merchant: 'OldWeekly', amountPaise: 1000, cadence: 'Weekly', nextExpectedMs: d(2023, 11, 4) }],
    d(2026, 11, 9),
  );
  assert.equal(c.dueThisMonthPaise, 0);
  assert.equal(c.occurrences.filter((o) => o.merchant === 'OldWeekly').length, 0);
  assert.equal(c.nextDueMs, null);
});

test('phantom dues: monthly anchor from 2016 roll-forward past 60-step cap emits nothing at 2026-12-09', () => {
  const c = computeRecurringCommitments(
    [{ merchant: 'OldMonthly', amountPaise: 5000, cadence: 'Monthly', nextExpectedMs: d(2016, 0, 15) }],
    d(2026, 11, 9),
  );
  assert.equal(c.dueThisMonthPaise, 0);
  assert.equal(c.occurrences.filter((o) => o.merchant === 'OldMonthly').length, 0);
  assert.equal(c.nextDueMs, null);
});

test('price change: >5% drift inside 0.5x-2x band flags; tiny drift and wild jumps do not', () => {
  const tx = (merchant, paise, ms) => ({ merchant, amountPaise: paise, isIncome: false, timestampMs: ms });
  const txs = [
    tx('Netflix', 64900, d(2026, 0, 10)), tx('Netflix', 79900, d(2026, 1, 10)), // +23% -> flag
    tx('Gym', 100000, d(2026, 0, 10)), tx('Gym', 102000, d(2026, 1, 10)), // +2% -> no
    tx('OldPlan', 10000, d(2026, 0, 10)), tx('OldPlan', 50000, d(2026, 1, 10)), // 5x -> no (implausible)
    tx('Other', 100, d(2026, 0, 10)), tx('Other', 10000, d(2026, 1, 10)), // not a sub -> ignored
  ];
  const flags = detectPriceChanges(txs, ['Netflix', 'Gym', 'OldPlan']);
  assert.equal(flags.length, 1);
  assert.equal(flags[0].merchant, 'Netflix');
  assert.equal(flags[0].previousPaise, 64900);
  assert.equal(flags[0].latestPaise, 79900);
});

test('price change: future-dated charge is ignored when nowMs given; at-or-before nowMs still flags', () => {
  const tx = (merchant, paise, ms) => ({ merchant, amountPaise: paise, isIncome: false, timestampMs: ms });
  const NOW = d(2026, 2, 1);
  const txs = [
    tx('Netflix', 10000, d(2026, 0, 10)),
    tx('Netflix', 10000, d(2026, 1, 10)),
    tx('Netflix', 12000, d(2026, 3, 10)), // future vs NOW: must not become "latest"
  ];
  assert.deepEqual(detectPriceChanges(txs, ['Netflix'], NOW), []);
  // A ₹120 charge dated at-or-before nowMs still triggers the alert.
  const past = [...txs.slice(0, 2), tx('Netflix', 12000, NOW)];
  const flags = detectPriceChanges(past, ['Netflix'], NOW);
  assert.equal(flags.length, 1);
  assert.equal(flags[0].previousPaise, 10000);
  assert.equal(flags[0].latestPaise, 12000);
});

test('empty subs give zeros, never NaN', () => {
  const c = computeRecurringCommitments([], d(2026, 3, 15));
  assert.equal(c.monthlyEquivalentPaise, 0);
  assert.equal(c.dueThisMonthPaise, 0);
  assert.equal(c.nextDueMs, null);
});
