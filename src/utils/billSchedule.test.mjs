import test from 'node:test';
import assert from 'node:assert/strict';
import { nextDueAfter, occurrencesBetween, isBillEnded, recurrenceAnchorMs, reconciledAnchorMs } from './billSchedule.ts';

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

test('finite stored-anchor bill stops at its final installment in a later window', () => {
  // Anchor Jan31, first installment paid (nextDue Feb28, 2 remaining of 3):
  // the final occurrences are Feb28 and Mar31 — nothing after them, and no
  // next due once the window starts past Mar31.
  const b = bill({ anchorMs: d(2026, 0, 31), nextDueMs: d(2026, 1, 28), totalPayments: 3, paymentsMade: 1 });
  assert.deepEqual(occurrencesBetween(b, d(2026, 1, 1), d(2026, 5, 30)), [d(2026, 1, 28), d(2026, 2, 31)]);
  assert.deepEqual(occurrencesBetween(b, d(2026, 2, 31) + 1, d(2026, 5, 30)), []);
  assert.equal(nextDueAfter(b, d(2026, 2, 31) + 1), null);
});

test('search starts near the requested window, not the anchor (far-future window still resolves)', () => {
  // Anchor 2020 -> Jan 2035 is ~782 weekly steps, past the old absolute
  // 400-step-from-anchor cap that hid restored old-anchor bills. The cap
  // now bounds steps forward from the window start.
  const b = bill({ cadence: 'Weekly', nextDueMs: d(2020, 0, 6) });
  const from = d(2035, 0, 1);
  const next = nextDueAfter(b, from);
  assert.ok(next !== null && next >= from && next < from + 7 * DAY);
  assert.ok(occurrencesBetween(b, from, d(2035, 1, 1)).length > 0);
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

test('stored anchor survives a clamped advance: Feb28 nextDue still yields Mar31', () => {
  // After the Jan31 occurrence is paid/skipped, nextDueMs holds the
  // clamped Feb28; the immutable anchor must restore Mar31 (not Mar28).
  const b = bill({ nextDueMs: d(2026, 1, 28), anchorMs: d(2026, 0, 31) });
  assert.equal(recurrenceAnchorMs(b), d(2026, 0, 31));
  assert.equal(nextDueAfter(b, d(2026, 1, 28) + 1), d(2026, 2, 31));
  assert.deepEqual(occurrencesBetween(b, d(2026, 2, 1), d(2026, 3, 30)), [d(2026, 2, 31), d(2026, 3, 30)]);
});

test('absent or invalid anchor falls back to nextDueMs', () => {
  assert.equal(recurrenceAnchorMs(bill()), d(2026, 0, 31));
  assert.equal(recurrenceAnchorMs(bill({ anchorMs: null })), d(2026, 0, 31));
  assert.equal(recurrenceAnchorMs(bill({ anchorMs: 0 })), d(2026, 0, 31));
  assert.equal(recurrenceAnchorMs(bill({ anchorMs: Number.NaN })), d(2026, 0, 31));
  assert.equal(nextDueAfter(bill({ anchorMs: -5 }), d(2026, 2, 1)), d(2026, 2, 31));
});

test('queries exclude occurrences before the next unpaid due date (paid Jan31 occurrence not re-reserved)', () => {
  // Jan31 paid early: anchor stays Jan31, nextDue advances to clamped Feb28.
  const b = bill({ anchorMs: d(2026, 0, 31), nextDueMs: d(2026, 1, 28) });
  assert.equal(nextDueAfter(b, d(2026, 0, 1)), d(2026, 1, 28));
  assert.deepEqual(occurrencesBetween(b, d(2026, 0, 1), d(2026, 2, 31)), [d(2026, 1, 28), d(2026, 2, 31)]);
});

test('reconciledAnchorMs: explicit due-date edit re-anchors to the new due date', () => {
  const b = bill({ anchorMs: d(2026, 0, 31), nextDueMs: d(2026, 0, 31) });
  assert.equal(reconciledAnchorMs(b, { nextDueMs: d(2026, 1, 15) }), d(2026, 1, 15));
});

test('reconciledAnchorMs: cadence-only edit re-anchors to the current due date', () => {
  const b = bill({ anchorMs: d(2026, 0, 31), nextDueMs: d(2026, 1, 28) });
  assert.equal(reconciledAnchorMs(b, { cadence: 'Weekly' }), d(2026, 1, 28));
});

test('reconciledAnchorMs: no schedule change preserves the stored anchor (payment/skip advances)', () => {
  const b = bill({ anchorMs: d(2026, 0, 31), nextDueMs: d(2026, 1, 28) });
  assert.equal(reconciledAnchorMs(b, {}), d(2026, 0, 31));
  assert.equal(reconciledAnchorMs(b, { merchant: 'X' }), d(2026, 0, 31));
  assert.equal(reconciledAnchorMs(b, { nextDueMs: d(2026, 1, 28) }), d(2026, 0, 31));
});

test('schedule functions are pure: frozen bill input is never mutated', () => {
  const b = Object.freeze(bill());
  const before = b.nextDueMs;
  assert.equal(nextDueAfter(b, d(2026, 2, 1)), d(2026, 2, 31));
  assert.deepEqual(occurrencesBetween(b, d(2026, 1, 1), d(2026, 2, 28)), [d(2026, 1, 28)]);
  assert.equal(b.nextDueMs, before);
});
