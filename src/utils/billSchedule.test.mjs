import test from 'node:test';
import assert from 'node:assert/strict';
import { nextDueAfter, occurrencesBetween, isBillEnded } from './billSchedule.ts';

const d = (y, m, day) => new Date(y, m, day, 12, 0, 0).getTime();
const DAY = 86_400_000;

function bill(over = {}) {
  return {
    id: 'b1',
    merchant: 'Netflix',
    amountPaise: 64900,
    cadence: 'Monthly',
    nextDueMs: d(2026, 0, 31),
    lastPaidMs: null,
    paymentsMade: 0,
    totalPayments: null,
    fundingAccountKey: null,
    active: true,
    note: null,
    ...over,
  };
}

test('monthly Jan31 anchor clamps to Feb28 then returns to Mar31 (no drift)', () => {
  const b = bill();
  assert.equal(nextDueAfter(b, d(2026, 1, 1)), d(2026, 1, 28));
  assert.equal(nextDueAfter(b, d(2026, 2, 1)), d(2026, 2, 31));
  assert.equal(nextDueAfter(b, d(2026, 0, 31)), d(2026, 0, 31));
});

test('monthly Jan30 anchor clamps to Feb28 then returns to Mar30', () => {
  const b = bill({ nextDueMs: d(2026, 0, 30) });
  assert.equal(nextDueAfter(b, d(2026, 1, 1)), d(2026, 1, 28));
  assert.equal(nextDueAfter(b, d(2026, 2, 1)), d(2026, 2, 30));
});

test('nextDueAfter before the anchor returns the anchor itself', () => {
  const b = bill({ cadence: 'Weekly', nextDueMs: d(2026, 0, 5) });
  assert.equal(nextDueAfter(b, d(2025, 11, 1)), d(2026, 0, 5));
  assert.equal(nextDueAfter(b, d(2026, 0, 5)), d(2026, 0, 5));
});

test('weekly cadence steps in exact 7-day increments', () => {
  const anchor = d(2026, 0, 5);
  const b = bill({ cadence: 'Weekly', nextDueMs: anchor });
  assert.equal(nextDueAfter(b, anchor + 3 * DAY), anchor + 7 * DAY);
  assert.equal(nextDueAfter(b, anchor + 7 * DAY), anchor + 7 * DAY);
  assert.equal(nextDueAfter(b, anchor + 8 * DAY), anchor + 14 * DAY);
});

test('yearly Feb29 anchor clamps to Feb28 in non-leap years and returns in leap years', () => {
  const b = bill({ cadence: 'Yearly', nextDueMs: d(2024, 1, 29) });
  assert.equal(nextDueAfter(b, d(2025, 0, 1)), d(2025, 1, 28));
  assert.equal(nextDueAfter(b, d(2028, 0, 1)), d(2028, 1, 29));
});

test('occurrencesBetween includes both window edges and stays ascending', () => {
  const b = bill();
  assert.deepEqual(occurrencesBetween(b, d(2026, 1, 28), d(2026, 2, 31)), [d(2026, 1, 28), d(2026, 2, 31)]);
  assert.deepEqual(occurrencesBetween(b, d(2026, 2, 1), d(2026, 2, 30)), []);
  assert.deepEqual(occurrencesBetween(b, d(2026, 2, 30), d(2026, 2, 1)), []);
});

test('occurrencesBetween expands weekly cadence across the window', () => {
  const anchor = d(2026, 0, 5);
  const b = bill({ cadence: 'Weekly', nextDueMs: anchor });
  assert.deepEqual(
    occurrencesBetween(b, anchor, anchor + 14 * DAY),
    [anchor, anchor + 7 * DAY, anchor + 14 * DAY],
  );
  assert.deepEqual(occurrencesBetween(b, anchor + DAY, anchor + 6 * DAY), []);
});

test('occurrencesBetween caps at 64 occurrences', () => {
  const anchor = d(2026, 0, 5);
  const b = bill({ cadence: 'Weekly', nextDueMs: anchor });
  const out = occurrencesBetween(b, anchor, anchor + 100 * 7 * DAY);
  assert.equal(out.length, 64);
  assert.equal(out[0], anchor);
  assert.equal(out[63], anchor + 63 * 7 * DAY);
});

test('occurrencesBetween stops at the final unpaid installment', () => {
  const b = bill({ totalPayments: 5, paymentsMade: 3 });
  const firstDue = d(2026, 0, 31);
  const finalDue = d(2026, 1, 28);
  const afterSchedule = d(2026, 3, 30);

  assert.deepEqual(occurrencesBetween(b, firstDue, afterSchedule), [firstDue, finalDue]);
  assert.deepEqual(occurrencesBetween(b, finalDue, afterSchedule), [finalDue]);
  assert.deepEqual(occurrencesBetween(b, finalDue + 1, afterSchedule), []);
});

test('nextDueAfter returns null past the 400-step cap', () => {
  const b = bill({ cadence: 'Weekly', nextDueMs: d(2020, 0, 6) });
  assert.equal(nextDueAfter(b, d(2035, 0, 1)), null);
  assert.deepEqual(occurrencesBetween(b, d(2035, 0, 1), d(2035, 1, 1)), []);
});

test('isBillEnded is true only when payments made reaches a set total', () => {
  assert.equal(isBillEnded(bill({ totalPayments: 3, paymentsMade: 3 })), true);
  assert.equal(isBillEnded(bill({ totalPayments: 3, paymentsMade: 4 })), true);
  assert.equal(isBillEnded(bill({ totalPayments: 3, paymentsMade: 2 })), false);
  assert.equal(isBillEnded(bill({ totalPayments: null, paymentsMade: 99 })), false);
  assert.equal(isBillEnded(bill({ totalPayments: 0, paymentsMade: 0 })), true);
});

test('an ended bill has no next due and no occurrences', () => {
  const b = bill({ totalPayments: 2, paymentsMade: 2 });
  assert.equal(nextDueAfter(b, d(2025, 0, 1)), null);
  assert.deepEqual(occurrencesBetween(b, d(2026, 0, 1), d(2026, 11, 31)), []);
});

test('schedule functions are pure: frozen bill input is never mutated', () => {
  const b = Object.freeze(bill());
  const before = b.nextDueMs;
  assert.equal(nextDueAfter(b, d(2026, 2, 1)), d(2026, 2, 31));
  assert.deepEqual(occurrencesBetween(b, d(2026, 1, 1), d(2026, 2, 28)), [d(2026, 1, 28)]);
  assert.equal(b.nextDueMs, before);
});
