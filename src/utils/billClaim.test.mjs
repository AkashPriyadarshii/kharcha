import test from 'node:test';
import assert from 'node:assert/strict';
import { findBillClaim, claimChargesForBills } from './billClaim.ts';

const d = (y, m, day) => new Date(y, m, day, 12, 0, 0).getTime();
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
    category: 'Entertainment',
    timestampMs: DUE,
    ...over,
  };
}

test('exact amount match claims the charge at the due date', () => {
  const claim = findBillClaim(bill(), [tx()], DUE);
  assert.deepEqual(claim, { kind: 'exact', txId: 't1', dueMs: DUE, amountPaise: 64900 });
});

test('exact match wins over a nearer repriced candidate', () => {
  const txs = [
    tx({ id: 'exact', timestampMs: DUE + DAY }),
    tx({ id: 'repriced', amountPaise: 79900, timestampMs: DUE }),
  ];
  const claim = findBillClaim(bill(), txs, DUE);
  assert.equal(claim.kind, 'exact');
  assert.equal(claim.txId, 'exact');
});

test('nearest exact charge wins when several exact charges match', () => {
  const txs = [
    tx({ id: 'far', timestampMs: DUE - 2 * DAY }),
    tx({ id: 'near', timestampMs: DUE + DAY }),
  ];
  const claim = findBillClaim(bill(), txs, DUE);
  assert.equal(claim.txId, 'near');
});

test('repriced charge inside the band claims as price-change when no exact exists', () => {
  const claim = findBillClaim(bill(), [tx({ amountPaise: 79900 })], DUE);
  assert.deepEqual(claim, {
    kind: 'price-change',
    txId: 't1',
    dueMs: DUE,
    expectedPaise: 64900,
    actualPaise: 79900,
  });
});

test('a within-5% non-exact amount is neither exact nor a price change', () => {
  // 66000 vs 64900: drift 1100 is inside 5% of the larger amount.
  assert.equal(findBillClaim(bill(), [tx({ amountPaise: 66000 })], DUE), null);
});

test('amounts outside the 0.5x-2x band never claim', () => {
  assert.equal(findBillClaim(bill(), [tx({ amountPaise: 130000 })], DUE), null); // > 2x 64900
  assert.equal(findBillClaim(bill(), [tx({ amountPaise: 30000 })], DUE), null); // < 0.5x 64900
});

test('band edges at exactly 2x and 0.5x still claim as price changes', () => {
  const up = findBillClaim(bill({ amountPaise: 10000 }), [tx({ amountPaise: 20000 })], DUE);
  assert.equal(up.kind, 'price-change');
  assert.equal(up.actualPaise, 20000);
  const down = findBillClaim(bill({ amountPaise: 10000 }), [tx({ amountPaise: 5000 })], DUE);
  assert.equal(down.kind, 'price-change');
  assert.equal(down.actualPaise, 5000);
});

test('charge exactly 5 days from the due date is in; 5 days plus 1ms is out', () => {
  assert.equal(findBillClaim(bill(), [tx({ timestampMs: DUE + 5 * DAY })], DUE)?.txId, 't1');
  assert.equal(findBillClaim(bill(), [tx({ timestampMs: DUE - 5 * DAY })], DUE)?.txId, 't1');
  assert.equal(findBillClaim(bill(), [tx({ timestampMs: DUE + 5 * DAY + 1 })], DUE), null);
  assert.equal(findBillClaim(bill(), [tx({ timestampMs: DUE - 5 * DAY - 1 })], DUE), null);
});

test('due occurrence exactly 5 days before now anchors the claim; 1ms further does not', () => {
  assert.equal(findBillClaim(bill(), [tx()], DUE + 5 * DAY)?.txId, 't1');
  assert.equal(findBillClaim(bill(), [tx()], DUE + 5 * DAY + 1), null);
});

test('no occurrence inside the +/-5d window means no claim', () => {
  // now = Mar 2: Feb 10 occurrence is stale, Mar 10 occurrence is beyond +5d.
  assert.equal(findBillClaim(bill(), [tx()], d(2026, 2, 2)), null);
});

test('merchant matching trims, lowercases and collapses whitespace', () => {
  const b = bill({ merchant: '  Netflix   India ' });
  const claim = findBillClaim(b, [tx({ merchant: 'netflix india' })], DUE);
  assert.equal(claim?.txId, 't1');
});

test('deleted, Transfer-category and income charges are excluded', () => {
  assert.equal(findBillClaim(bill(), [tx({ isDeleted: true })], DUE), null);
  assert.equal(findBillClaim(bill(), [tx({ category: 'Transfer' })], DUE), null);
  assert.equal(findBillClaim(bill(), [tx({ isIncome: true })], DUE), null);
  assert.equal(findBillClaim(bill(), [tx({ merchant: 'Hulu' })], DUE), null);
  assert.equal(findBillClaim(bill(), [tx({ amountPaise: 0 })], DUE), null);
});

test('an ended bill yields no claim', () => {
  const b = bill({ totalPayments: 1, paymentsMade: 1 });
  assert.equal(findBillClaim(b, [tx()], DUE), null);
  assert.equal(claimChargesForBills([b], [tx()], DUE).size, 0);
});

test('claimChargesForBills claims each charge at most once, earliest due first', () => {
  const b1 = bill({ id: 'b1' });
  const b2 = bill({ id: 'b2', nextDueMs: DUE + 2 * DAY });
  const map = claimChargesForBills([b2, b1], [tx({ timestampMs: DUE + DAY })], DUE + DAY);
  assert.equal(map.size, 1);
  assert.equal(map.get('b1')?.txId, 't1');
  assert.equal(map.has('b2'), false);
});

test('claimChargesForBills runs the exact pass before the price-change pass', () => {
  const early = bill({ id: 'early', merchant: 'Stream', amountPaise: 10000 });
  const late = bill({ id: 'late', merchant: 'Stream', amountPaise: 15000, nextDueMs: DUE + 2 * DAY });
  const charge = tx({ id: 'shared', merchant: 'Stream', amountPaise: 15000, timestampMs: DUE + DAY });
  const map = claimChargesForBills([early, late], [charge], DUE + DAY);
  // 15000 is a band match for `early` (1.5x) but exact for `late`; exact must win.
  assert.equal(map.has('early'), false);
  assert.deepEqual(map.get('late'), { kind: 'exact', txId: 'shared', dueMs: DUE + 2 * DAY, amountPaise: 15000 });
});

test('claimChargesForBills reports price changes with expected and actual amounts', () => {
  const map = claimChargesForBills([bill()], [tx({ id: 't9', amountPaise: 79900 })], DUE);
  assert.deepEqual(map.get('b1'), {
    kind: 'price-change',
    txId: 't9',
    dueMs: DUE,
    amountPaise: 79900,
    expectedPaise: 64900,
  });
});

const WEEKLY_DUE_1 = d(2026, 10, 30); // Mon Nov 30 noon local
const WEEKLY_DUE_2 = d(2026, 11, 7); // Mon Dec 7 noon local
const weeklyBill = () =>
  bill({ cadence: 'Weekly', nextDueMs: WEEKLY_DUE_1, amountPaise: 10000 });

test('weekly nearest-due: charge Dec 1 claims Nov 30 due, not latest in window', () => {
  const now = d(2026, 11, 4); // window Nov 29..Dec 9 contains both weekly dues
  const claim = findBillClaim(weeklyBill(), [tx({ amountPaise: 10000, timestampMs: d(2026, 11, 1) })], now);
  assert.equal(claim?.dueMs, WEEKLY_DUE_1);
  assert.equal(claim?.txId, 't1');
});

test('weekly nearest-due: charge Dec 4 claims Dec 7 due (closest occurrence)', () => {
  const now = d(2026, 11, 4);
  const claim = findBillClaim(weeklyBill(), [tx({ amountPaise: 10000, timestampMs: d(2026, 11, 4) })], now);
  assert.equal(claim?.dueMs, WEEKLY_DUE_2);
});

test('weekly nearest-due: claimChargesForBills picks closest due for the charge', () => {
  const now = d(2026, 11, 4);
  const early = claimChargesForBills(
    [weeklyBill()],
    [tx({ id: 'c1', amountPaise: 10000, timestampMs: d(2026, 11, 1) })],
    now,
  );
  assert.equal(early.get('b1')?.dueMs, WEEKLY_DUE_1);
  const late = claimChargesForBills(
    [weeklyBill()],
    [tx({ id: 'c4', amountPaise: 10000, timestampMs: d(2026, 11, 4) })],
    now,
  );
  assert.equal(late.get('b1')?.dueMs, WEEKLY_DUE_2);
});
