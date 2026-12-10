import test from 'node:test';
import assert from 'node:assert/strict';
import { projectMonthEndBalance } from './paydayProjection.ts';

const at = (y, m, day, hour = 12, minute = 0, second = 0, ms = 0) =>
  new Date(y, m, day, hour, minute, second, ms).getTime();

// Feb 10 2026, noon local. February 2026 has 28 days.
const NOW = at(2026, 1, 10);
const DERIVED = 500_000;

function commitment(over = {}) {
  return {
    amountPaise: 10_000,
    cadence: 'Monthly',
    nextDueMs: at(2026, 1, 20),
    lastPaidMs: null,
    paymentsMade: 0,
    totalPayments: null,
    ...over,
  };
}

test('single monthly due later this month subtracts from the derived total', () => {
  const result = projectMonthEndBalance({
    derivedTotalPaise: DERIVED,
    commitments: [commitment()],
    nowMs: NOW,
  });
  assert.deepEqual(result, {
    projectedPaise: DERIVED - 10_000,
    duesPaise: 10_000,
    incomePaise: 0,
    partial: false,
    occurrenceCount: 1,
  });
});

test('due yesterday (past) is excluded', () => {
  const result = projectMonthEndBalance({
    derivedTotalPaise: DERIVED,
    commitments: [commitment({ nextDueMs: at(2026, 1, 9) })],
    nowMs: NOW,
  });
  assert.deepEqual(result, {
    projectedPaise: DERIVED,
    duesPaise: 0,
    incomePaise: 0,
    partial: false,
    occurrenceCount: 0,
  });
});

test('due exactly at nowMs is excluded, due at nowMs + 1 is included', () => {
  const atNow = projectMonthEndBalance({
    derivedTotalPaise: DERIVED,
    commitments: [commitment({ nextDueMs: NOW })],
    nowMs: NOW,
  });
  assert.equal(atNow.duesPaise, 0);
  assert.equal(atNow.occurrenceCount, 0);

  const justAfter = projectMonthEndBalance({
    derivedTotalPaise: DERIVED,
    commitments: [commitment({ nextDueMs: NOW + 1 })],
    nowMs: NOW,
  });
  assert.equal(justAfter.duesPaise, 10_000);
  assert.equal(justAfter.occurrenceCount, 1);
});

test('due on the 1st of next month is excluded', () => {
  const result = projectMonthEndBalance({
    derivedTotalPaise: DERIVED,
    commitments: [commitment({ nextDueMs: at(2026, 2, 1, 0) })],
    nowMs: NOW,
  });
  assert.equal(result.duesPaise, 0);
  assert.equal(result.occurrenceCount, 0);
  assert.equal(result.projectedPaise, DERIVED);
});

test('due at the last millisecond of this month is included', () => {
  const result = projectMonthEndBalance({
    derivedTotalPaise: DERIVED,
    commitments: [commitment({ nextDueMs: at(2026, 1, 28, 23, 59, 59, 999) })],
    nowMs: NOW,
  });
  assert.equal(result.duesPaise, 10_000);
  assert.equal(result.occurrenceCount, 1);
});

test('Feb monthly clamp: Jan31 anchor occurrence lands on Feb28 and counts in Feb', () => {
  const result = projectMonthEndBalance({
    derivedTotalPaise: DERIVED,
    commitments: [commitment({ nextDueMs: at(2026, 0, 31) })],
    nowMs: NOW,
  });
  assert.equal(result.duesPaise, 10_000);
  assert.equal(result.occurrenceCount, 1);
});

test('weekly cadence counts every occurrence inside the month', () => {
  // Feb 11, 18, 25 are after NOW (Feb 10 noon); Mar 4 is outside.
  const result = projectMonthEndBalance({
    derivedTotalPaise: DERIVED,
    commitments: [commitment({ cadence: 'Weekly', nextDueMs: at(2026, 1, 11) })],
    nowMs: NOW,
  });
  assert.equal(result.duesPaise, 30_000);
  assert.equal(result.occurrenceCount, 3);
  assert.equal(result.projectedPaise, DERIVED - 30_000);
});

test('restored weekly bill anchored 2017 still finds March 2026 occurrences (search starts near window)', () => {
  // Anchored Sun Jan 1 2017 noon; Mar 22 & 29 2026 are Sundays after Mar 20.
  // Walking from the anchor exceeds the 400-step cap, so a naive search
  // reports zero dues before month-end.
  const result = projectMonthEndBalance({
    derivedTotalPaise: DERIVED,
    commitments: [commitment({ cadence: 'Weekly', nextDueMs: at(2017, 0, 1) })],
    nowMs: at(2026, 2, 20),
  });
  assert.equal(result.occurrenceCount, 2);
  assert.equal(result.duesPaise, 20_000);
  assert.equal(result.projectedPaise, DERIVED - 20_000);
  assert.equal(result.partial, false);
});

test('yearly due later this month counts once', () => {
  const result = projectMonthEndBalance({
    derivedTotalPaise: DERIVED,
    commitments: [commitment({ cadence: 'Yearly', nextDueMs: at(2025, 1, 20) })],
    nowMs: NOW,
  });
  assert.equal(result.duesPaise, 10_000);
  assert.equal(result.occurrenceCount, 1);
});

test('ended commitment contributes zero and is not partial', () => {
  const result = projectMonthEndBalance({
    derivedTotalPaise: DERIVED,
    commitments: [commitment({ paymentsMade: 3, totalPayments: 3 })],
    nowMs: NOW,
  });
  assert.deepEqual(result, {
    projectedPaise: DERIVED,
    duesPaise: 0,
    incomePaise: 0,
    partial: false,
    occurrenceCount: 0,
  });
});

test('income inside the window counts; at/past nowMs and next month do not', () => {
  const result = projectMonthEndBalance({
    derivedTotalPaise: DERIVED,
    commitments: [],
    incomeEvents: [
      { amountPaise: 5_000, atMs: at(2026, 1, 20) },
      { amountPaise: 7_000, atMs: NOW },
      { amountPaise: 9_000, atMs: NOW - 1 },
      { amountPaise: 11_000, atMs: at(2026, 2, 1, 0) },
      { amountPaise: 13_000, atMs: at(2026, 2, 15) },
    ],
    nowMs: NOW,
  });
  assert.deepEqual(result, {
    projectedPaise: DERIVED + 5_000,
    duesPaise: 0,
    incomePaise: 5_000,
    partial: false,
    occurrenceCount: 0,
  });
});

test('invalid commitments are skipped and flag partial; valid ones still count', () => {
  const result = projectMonthEndBalance({
    derivedTotalPaise: DERIVED,
    commitments: [
      commitment(),
      commitment({ amountPaise: 0 }),
      commitment({ cadence: 'Daily' }),
      commitment({ nextDueMs: NaN }),
    ],
    nowMs: NOW,
  });
  assert.equal(result.duesPaise, 10_000);
  assert.equal(result.occurrenceCount, 1);
  assert.equal(result.partial, true);
});

test('invalid income events are skipped and flag partial; valid ones still count', () => {
  const result = projectMonthEndBalance({
    derivedTotalPaise: DERIVED,
    commitments: [],
    incomeEvents: [
      { amountPaise: 5_000, atMs: at(2026, 1, 20) },
      { amountPaise: 0, atMs: at(2026, 1, 20) },
      { amountPaise: 2_500, atMs: NaN },
      { amountPaise: 1.5, atMs: at(2026, 1, 21) },
    ],
    nowMs: NOW,
  });
  assert.equal(result.incomePaise, 5_000);
  assert.equal(result.partial, true);
  assert.equal(result.projectedPaise, DERIVED + 5_000);
});

test('derived null or non-safe-integer returns null (no fabricated projection)', () => {
  for (const derivedTotalPaise of [null, undefined, NaN, 1.5, 2 ** 53, '500000']) {
    assert.equal(
      projectMonthEndBalance({ derivedTotalPaise, commitments: [], nowMs: NOW }),
      null,
    );
  }
});

test('invalid nowMs returns null', () => {
  for (const nowMs of [NaN, Infinity, -Infinity, 1.5, undefined, null]) {
    assert.equal(
      projectMonthEndBalance({ derivedTotalPaise: DERIVED, commitments: [], nowMs }),
      null,
    );
  }
});

test('non-array commitments returns null', () => {
  assert.equal(
    projectMonthEndBalance({ derivedTotalPaise: DERIVED, commitments: null, nowMs: NOW }),
    null,
  );
});

test('empty commitments and no income: projected equals derived, not partial', () => {
  const result = projectMonthEndBalance({
    derivedTotalPaise: DERIVED,
    commitments: [],
    nowMs: NOW,
  });
  assert.deepEqual(result, {
    projectedPaise: DERIVED,
    duesPaise: 0,
    incomePaise: 0,
    partial: false,
    occurrenceCount: 0,
  });
});

test('dues exceeding the derived total project negative (never clamped)', () => {
  const result = projectMonthEndBalance({
    derivedTotalPaise: 1_000,
    commitments: [commitment()],
    nowMs: NOW,
  });
  assert.equal(result.projectedPaise, 1_000 - 10_000);
});

test('overflow in dues returns null', () => {
  const result = projectMonthEndBalance({
    derivedTotalPaise: 0,
    commitments: [
      commitment({
        amountPaise: Number.MAX_SAFE_INTEGER,
        cadence: 'Weekly',
        nextDueMs: at(2026, 1, 11),
      }),
    ],
    nowMs: NOW,
  });
  assert.equal(result, null);
});

test('overflow in the projected total returns null', () => {
  const result = projectMonthEndBalance({
    derivedTotalPaise: Number.MAX_SAFE_INTEGER,
    commitments: [],
    incomeEvents: [{ amountPaise: Number.MAX_SAFE_INTEGER, atMs: at(2026, 1, 20) }],
    nowMs: NOW,
  });
  assert.equal(result, null);
});

test('frozen inputs are never mutated', () => {
  const c = Object.freeze(commitment());
  const income = Object.freeze({ amountPaise: 5_000, atMs: at(2026, 1, 21) });
  const result = projectMonthEndBalance({
    derivedTotalPaise: DERIVED,
    commitments: Object.freeze([c]),
    incomeEvents: Object.freeze([income]),
    nowMs: NOW,
  });
  assert.equal(result.projectedPaise, DERIVED - 10_000 + 5_000);
  assert.equal(c.nextDueMs, at(2026, 1, 20));
});
