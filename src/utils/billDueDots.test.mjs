import test from 'node:test';
import assert from 'node:assert/strict';
import { dateKeyLocal, dueDateKeysForMonth } from './billDueDots.ts';

const d = (y, m, day) => new Date(y, m, day, 12, 0, 0).getTime();

function bill(over = {}) {
  return {
    id: 'b1',
    merchant: 'Rent',
    amountPaise: 100000,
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

const sorted = (set) => [...set].sort();

test('dateKeyLocal uses local components, zero-padded', () => {
  assert.equal(dateKeyLocal(d(2026, 0, 5)), '2026-01-05');
  assert.equal(dateKeyLocal(d(2026, 11, 31)), '2026-12-31');
  assert.equal(dateKeyLocal(d(2026, 1, 28)), '2026-02-28');
});

test('monthly Jan31 anchor dots Feb 28 (clamped), not Feb 31 or Mar 3', () => {
  const b = bill();
  assert.deepEqual(sorted(dueDateKeysForMonth([b], 2026, 1)), ['2026-02-28']);
  assert.deepEqual(sorted(dueDateKeysForMonth([b], 2026, 0)), ['2026-01-31']);
  assert.deepEqual(sorted(dueDateKeysForMonth([b], 2026, 2)), ['2026-03-31']);
  const feb = dueDateKeysForMonth([b], 2026, 1);
  assert.equal(feb.has('2026-02-31'), false);
  assert.equal(feb.has('2026-03-03'), false);
});

test('weekly bill dots each week in the month', () => {
  const b = bill({ cadence: 'Weekly', nextDueMs: d(2026, 0, 5) });
  assert.deepEqual(sorted(dueDateKeysForMonth([b], 2026, 1)), [
    '2026-02-02',
    '2026-02-09',
    '2026-02-16',
    '2026-02-23',
  ]);
  assert.deepEqual(sorted(dueDateKeysForMonth([b], 2026, 0)), [
    '2026-01-05',
    '2026-01-12',
    '2026-01-19',
    '2026-01-26',
  ]);
});

test('inactive and ended bills never dot', () => {
  assert.equal(dueDateKeysForMonth([bill({ active: false })], 2026, 0).size, 0);
  assert.equal(dueDateKeysForMonth([bill({ totalPayments: 2, paymentsMade: 2 })], 2026, 0).size, 0);
  assert.equal(dueDateKeysForMonth([bill({ totalPayments: 2, paymentsMade: 3 })], 2026, 0).size, 0);
  // ended/inactive siblings do not block an active one
  const mixed = dueDateKeysForMonth(
    [bill({ id: 'off', active: false }), bill({ id: 'on', nextDueMs: d(2026, 0, 15) })],
    2026,
    0,
  );
  assert.deepEqual(sorted(mixed), ['2026-01-15']);
});

test('other-month occurrences are excluded', () => {
  const b = bill({ nextDueMs: d(2026, 2, 15) });
  assert.equal(dueDateKeysForMonth([b], 2026, 1).size, 0);
  assert.deepEqual(sorted(dueDateKeysForMonth([b], 2026, 2)), ['2026-03-15']);
});

test('two bills due the same day produce one key', () => {
  const a = bill({ id: 'a', nextDueMs: d(2026, 3, 10) });
  const b = bill({ id: 'b', nextDueMs: d(2026, 3, 10) });
  const keys = dueDateKeysForMonth([a, b], 2026, 3);
  assert.equal(keys.size, 1);
  assert.equal(keys.has('2026-04-10'), true);
});

test('empty bills -> empty set', () => {
  assert.equal(dueDateKeysForMonth([], 2026, 1).size, 0);
});

test('invalid month -> empty set', () => {
  const b = bill();
  for (const m of [-1, 12, 1.5, Number.NaN]) {
    assert.equal(dueDateKeysForMonth([b], 2026, m).size, 0, `month=${m}`);
  }
});

test('at most the first 200 bills are considered', () => {
  const fillers = Array.from({ length: 200 }, (_, i) =>
    bill({ id: `f${i}`, active: false, nextDueMs: d(2026, 0, 15) }),
  );
  const beyond = bill({ id: 'beyond', nextDueMs: d(2026, 0, 20) });
  assert.equal(dueDateKeysForMonth([...fillers, beyond], 2026, 0).size, 0);
  const within = bill({ id: 'within', nextDueMs: d(2026, 0, 20) });
  assert.deepEqual(sorted(dueDateKeysForMonth([within, ...fillers], 2026, 0)), ['2026-01-20']);
});
