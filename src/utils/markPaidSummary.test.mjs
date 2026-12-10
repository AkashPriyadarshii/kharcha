import test from 'node:test';
import assert from 'node:assert/strict';
import { buildMarkPaidSummary } from './markPaidSummary.ts';

const d = (y, m, day, h = 12) => new Date(y, m, day, h, 0, 0).getTime();
const startOfDay = (ms) => {
  const dt = new Date(ms);
  dt.setHours(0, 0, 0, 0);
  return dt.getTime();
};
const DAY = 86_400_000;
const DUE = d(2026, 1, 10); // 2026-02-10 noon local

function bill(over = {}) {
  return {
    id: 'b1',
    merchant: 'Netflix',
    amountPaise: 64900,
    cadence: 'Monthly',
    nextDueMs: DUE,
    lastPaidMs: null,
    paymentsMade: 0,
    totalPayments: null,
    fundingAccountKey: null,
    active: true,
    note: null,
    ...over,
  };
}

function tx(over = {}) {
  return {
    id: 't1',
    merchant: 'Netflix',
    amountPaise: 64900,
    isIncome: false,
    category: 'Subscriptions',
    timestampMs: DUE,
    ...over,
  };
}

test('exact claim surfaces amount and charge timestamp', () => {
  const s = buildMarkPaidSummary({ bill: bill(), txs: [tx()], nowMs: DUE });
  assert.equal(s.dueMs, DUE);
  assert.equal(s.dueLabelKind, 'today');
  assert.deepEqual(s.claim, { kind: 'exact', amountPaise: 64900, txTimestampMs: DUE });
  assert.equal(s.completesBill, false);
});

test('price-change claim surfaces expected vs actual amounts', () => {
  const s = buildMarkPaidSummary({ bill: bill(), txs: [tx({ amountPaise: 79900 })], nowMs: DUE });
  assert.deepEqual(s.claim, {
    kind: 'price-change',
    amountPaise: 79900,
    expectedPaise: 64900,
    txTimestampMs: DUE,
  });
});

test('no matching charge yields claim null, never fabricated', () => {
  const s = buildMarkPaidSummary({ bill: bill(), txs: [tx({ merchant: 'Hulu' })], nowMs: DUE });
  assert.equal(s.claim, null);
  const empty = buildMarkPaidSummary({ bill: bill(), txs: [], nowMs: DUE });
  assert.equal(empty.claim, null);
});

test('completesBill true only at the final payment of a finite bill', () => {
  const final = buildMarkPaidSummary({
    bill: bill({ totalPayments: 3, paymentsMade: 2 }),
    txs: [],
    nowMs: DUE,
  });
  assert.equal(final.completesBill, true);
  const openEnded = buildMarkPaidSummary({
    bill: bill({ totalPayments: null, paymentsMade: 2 }),
    txs: [],
    nowMs: DUE,
  });
  assert.equal(openEnded.completesBill, false);
  const midFinite = buildMarkPaidSummary({
    bill: bill({ totalPayments: 5, paymentsMade: 1 }),
    txs: [],
    nowMs: DUE,
  });
  assert.equal(midFinite.completesBill, false);
});

test('future due date is excluded from paid date options', () => {
  const now = DUE;
  const futureDue = DUE + 10 * DAY;
  const s = buildMarkPaidSummary({ bill: bill({ nextDueMs: futureDue }), txs: [], nowMs: now });
  assert.equal(s.dueLabelKind, 'later');
  assert.equal(s.paidDateOptions.length, 2);
  assert.ok(s.paidDateOptions.every((o) => o.ms <= now));
  assert.ok(!s.paidDateOptions.some((o) => o.ms === startOfDay(futureDue)));
  assert.deepEqual(
    s.paidDateOptions.map((o) => o.kind),
    ['today', 'yesterday'],
  );
});

test('past due date offers today, yesterday and due date, unique and descending', () => {
  const now = d(2026, 1, 10);
  const dueMs = d(2026, 1, 7);
  const s = buildMarkPaidSummary({ bill: bill({ nextDueMs: dueMs }), txs: [], nowMs: now });
  assert.equal(s.dueLabelKind, 'overdue');
  assert.deepEqual(
    s.paidDateOptions.map((o) => o.ms),
    [startOfDay(now), startOfDay(now) - DAY, startOfDay(dueMs)],
  );
  assert.deepEqual(
    s.paidDateOptions.map((o) => o.kind),
    ['today', 'yesterday', 'due'],
  );
});

test('due today dedupes the due option into today', () => {
  const s = buildMarkPaidSummary({ bill: bill(), txs: [], nowMs: DUE });
  assert.deepEqual(
    s.paidDateOptions.map((o) => o.kind),
    ['today', 'yesterday'],
  );
});

test('due within a week is soon', () => {
  const s = buildMarkPaidSummary({
    bill: bill({ nextDueMs: DUE + 3 * DAY }),
    txs: [],
    nowMs: DUE,
  });
  assert.equal(s.dueLabelKind, 'soon');
});

test('ended bill yields claim null even with an exact charge', () => {
  const s = buildMarkPaidSummary({
    bill: bill({ totalPayments: 1, paymentsMade: 1 }),
    txs: [tx()],
    nowMs: DUE,
  });
  assert.equal(s.claim, null);
});

test('non-safe-integer amounts guard the claim to null', () => {
  const s = buildMarkPaidSummary({
    bill: bill({ amountPaise: 64900.5 }),
    txs: [tx({ amountPaise: 64900.5 })],
    nowMs: DUE,
  });
  assert.equal(s.claim, null);
});
