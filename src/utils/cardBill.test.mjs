import test from 'node:test';
import assert from 'node:assert/strict';
import { REFUND_WORDS, computeCardPaidSinceStatement, cardAvailablePaise } from './cardBill.ts';

const CARD = 'Bank A|9999';
const OTHER = 'Bank A|1234';
const START = 1_000_000;
const NOW = 2_000_000;
const keyOf = (tx) => tx.key ?? null;
const opts = (over = {}) => ({ statementStartMs: START, nowMs: NOW, cardAccountKey: CARD, ...over });

// A "payment toward the card" is a credit ON the card account in the lite
// model: isIncome transfer-in (category Transfer / paymentMethod TRANSFER)
// or any other income-on-card row. Expenses on the card are spends, never pay.
const credit = (over = {}) => ({
  amountPaise: 1000,
  isIncome: true,
  category: 'Transfer',
  paymentMethod: 'TRANSFER',
  merchant: 'Card payment',
  note: null,
  timestampMs: START + 1,
  key: CARD,
  ...over,
});

test('REFUND_WORDS is the exact documented tuple', () => {
  assert.deepEqual([...REFUND_WORDS], ['refund', 'cashback', 'reversal', 'chargeback']);
});

test('window is (statementStartMs, nowMs]: start excluded, start+1 and now included, future excluded', () => {
  const txs = [
    credit({ timestampMs: START - 1, amountPaise: 100 }),
    credit({ timestampMs: START, amountPaise: 200 }),
    credit({ timestampMs: START + 1, amountPaise: 300 }),
    credit({ timestampMs: NOW, amountPaise: 400 }),
    credit({ timestampMs: NOW + 1, amountPaise: 500 }),
  ];
  const r = computeCardPaidSinceStatement(txs, keyOf, opts());
  assert.deepEqual(r, { paidPaise: 700, paymentCount: 2, excludedRefundCount: 0, includedCount: 2 });
});

test('counts transfer-in and plain income-on-card credits; bank-side leg on other key never counts', () => {
  const txs = [
    credit({ amountPaise: 5000, category: 'Transfer', paymentMethod: 'TRANSFER' }),
    credit({ amountPaise: 2000, category: 'Other', paymentMethod: 'UPI', merchant: 'Employer' }),
    // bank leg of a transfer pair (expense out of bank) lives on another key
    credit({ key: OTHER, amountPaise: 5000, isIncome: false, category: 'Transfer', paymentMethod: 'TRANSFER' }),
    // credit on another account
    credit({ key: OTHER, amountPaise: 9999 }),
    // no key at all
    credit({ key: null, amountPaise: 9999 }),
  ];
  const r = computeCardPaidSinceStatement(txs, keyOf, opts());
  assert.deepEqual(r, { paidPaise: 7000, paymentCount: 2, excludedRefundCount: 0, includedCount: 2 });
});

test('card spends (expenses on card) are never counted as paid, not even as excluded refunds', () => {
  const txs = [
    credit({ isIncome: false, category: 'Food', paymentMethod: 'RUPAY_CC', merchant: 'Refund Cafe' }),
    credit({ isIncome: false, category: 'Transfer', paymentMethod: 'TRANSFER', merchant: 'Pay other card' }),
    credit({ amountPaise: 1000 }),
  ];
  const r = computeCardPaidSinceStatement(txs, keyOf, opts());
  assert.deepEqual(r, { paidPaise: 1000, paymentCount: 1, excludedRefundCount: 0, includedCount: 1 });
});

test('refund-worded credits (merchant or note, any casing) are excluded and counted separately', () => {
  const txs = [
    credit({ amountPaise: 1100, merchant: 'Store REFUND', note: null }),
    credit({ amountPaise: 1200, merchant: 'Store', note: 'Refund processed' }),
    credit({ amountPaise: 1300, merchant: 'CashBack Rewards', note: null }),
    credit({ amountPaise: 1400, merchant: 'Store', note: 'REVERSAL of charge' }),
    credit({ amountPaise: 1500, merchant: 'Chargeback filed', note: null }),
    credit({ amountPaise: 600, merchant: 'Card payment', note: 'monthly bill' }),
  ];
  const r = computeCardPaidSinceStatement(txs, keyOf, opts());
  assert.deepEqual(r, { paidPaise: 600, paymentCount: 1, excludedRefundCount: 5, includedCount: 1 });
});

test('refund-worded credits on other accounts, deleted, or out of window do not inflate excludedRefundCount', () => {
  const txs = [
    credit({ key: OTHER, merchant: 'Refund Store' }),
    credit({ merchant: 'Refund Store', isDeleted: true }),
    credit({ merchant: 'Refund Store', timestampMs: START }),
    credit({ merchant: 'Refund Store', timestampMs: NOW + 1 }),
    credit({ amountPaise: 700 }),
  ];
  const r = computeCardPaidSinceStatement(txs, keyOf, opts());
  assert.deepEqual(r, { paidPaise: 700, paymentCount: 1, excludedRefundCount: 0, includedCount: 1 });
});

test('deleted, non-positive and non-safe amounts / timestamps are skipped silently (no partial flag in lite)', () => {
  const txs = [
    credit({ amountPaise: 1000, isDeleted: true }),
    credit({ amountPaise: 0 }),
    credit({ amountPaise: -500 }),
    credit({ amountPaise: 1.5 }),
    credit({ amountPaise: Number.NaN }),
    credit({ amountPaise: Number.MAX_SAFE_INTEGER + 1 }),
    credit({ amountPaise: 999, merchant: 'Refund Store', timestampMs: Number.NaN }),
    credit({ amountPaise: 999, merchant: 'Refund Store', timestampMs: Infinity }),
    credit({ amountPaise: 250 }),
  ];
  const r = computeCardPaidSinceStatement(txs, keyOf, opts());
  assert.deepEqual(r, { paidPaise: 250, paymentCount: 1, excludedRefundCount: 0, includedCount: 1 });
});

test('invalid opts return null; start === now is a valid empty window', () => {
  const txs = [credit()];
  assert.equal(computeCardPaidSinceStatement(txs, keyOf, opts({ statementStartMs: Number.NaN })), null);
  assert.equal(computeCardPaidSinceStatement(txs, keyOf, opts({ nowMs: Infinity })), null);
  assert.equal(computeCardPaidSinceStatement(txs, keyOf, opts({ statementStartMs: NOW + 1 })), null);
  assert.equal(computeCardPaidSinceStatement(txs, keyOf, opts({ cardAccountKey: '' })), null);
  assert.equal(computeCardPaidSinceStatement(txs, keyOf, opts({ cardAccountKey: '   ' })), null);
  assert.deepEqual(
    computeCardPaidSinceStatement(txs, keyOf, opts({ statementStartMs: NOW })),
    { paidPaise: 0, paymentCount: 0, excludedRefundCount: 0, includedCount: 0 },
  );
});

test('non-array txs or non-function accountKeyOf return null', () => {
  assert.equal(computeCardPaidSinceStatement(null, keyOf, opts()), null);
  assert.equal(computeCardPaidSinceStatement(undefined, keyOf, opts()), null);
  assert.equal(computeCardPaidSinceStatement([], null, opts()), null);
  assert.equal(computeCardPaidSinceStatement([], keyOf, null), null);
});

test('empty input yields zeros, not null', () => {
  assert.deepEqual(computeCardPaidSinceStatement([], keyOf, opts()), {
    paidPaise: 0, paymentCount: 0, excludedRefundCount: 0, includedCount: 0,
  });
});

test('paidPaise overflow past MAX_SAFE_INTEGER returns null instead of wrapping', () => {
  const txs = [
    credit({ amountPaise: Number.MAX_SAFE_INTEGER }),
    credit({ amountPaise: 1, timestampMs: START + 2 }),
  ];
  assert.equal(computeCardPaidSinceStatement(txs, keyOf, opts()), null);
});

test('frozen inputs are not mutated', () => {
  const tx = Object.freeze(credit({ amountPaise: 800 }));
  const txs = Object.freeze([tx]);
  const o = Object.freeze(opts());
  const r = computeCardPaidSinceStatement(txs, keyOf, o);
  assert.equal(r.paidPaise, 800);
  assert.deepEqual({ ...tx }, credit({ amountPaise: 800 }));
});

test('cardAvailablePaise: limit - max(0, due - paid), and CAN go negative (never clamped)', () => {
  assert.equal(cardAvailablePaise(100_000, 60_000, 0), 40_000);
  assert.equal(cardAvailablePaise(100_000, 60_000, 25_000), 65_000);
  assert.equal(cardAvailablePaise(100_000, 60_000, 60_000), 100_000);
  // over-limit: owed exceeds limit -> negative returned as-is
  assert.equal(cardAvailablePaise(50_000, 90_000, 10_000), -30_000);
  assert.equal(cardAvailablePaise(0, 1, 0), -1);
});

test('cardAvailablePaise: paid > due floors owed at 0 (available = limit)', () => {
  assert.equal(cardAvailablePaise(100_000, 60_000, 250_000), 100_000);
});

test('cardAvailablePaise: any null, non-safe, fractional or negative input -> null (unknown, never fabricated)', () => {
  assert.equal(cardAvailablePaise(null, 60_000, 0), null);
  assert.equal(cardAvailablePaise(100_000, null, 0), null);
  assert.equal(cardAvailablePaise(100_000, 60_000, null), null);
  assert.equal(cardAvailablePaise(-1, 60_000, 0), null);
  assert.equal(cardAvailablePaise(100_000, -1, 0), null);
  assert.equal(cardAvailablePaise(100_000, 60_000, -1), null);
  assert.equal(cardAvailablePaise(1.5, 60_000, 0), null);
  assert.equal(cardAvailablePaise(100_000, Number.NaN, 0), null);
  assert.equal(cardAvailablePaise(100_000, 60_000, Infinity), null);
  assert.equal(cardAvailablePaise(Number.MAX_SAFE_INTEGER + 1, 0, 0), null);
  assert.equal(cardAvailablePaise(undefined, 60_000, 0), null);
});
