import test from 'node:test';
import assert from 'node:assert/strict';
import {
  detectBillsDueFacts,
  detectCardUseFacts,
  detectCategorySpikes,
  detectLargeTransactions,
  detectMerchantOutliers,
} from './insightFacts.ts';

const d = (y, m, day) => new Date(y, m, day, 12, 0, 0).getTime();
const NOW = d(2026, 3, 15); // Apr 15 2026
const t = (ms, paise, category = 'Food', extra = {}) => ({
  amountPaise: paise,
  isIncome: false,
  category,
  timestampMs: ms,
  merchant: 'Shop',
  ...extra,
});
const MAR = d(2026, 2, 5);
const FEB = d(2026, 1, 5);
const JAN = d(2026, 0, 5);
const DEC = d(2025, 11, 5);
const APR = d(2026, 3, 5);

test('spike: fires at exactly 1.5x usual with material excess', () => {
  const txs = [t(MAR, 10000), t(FEB, 10000), t(APR, 15000)];
  assert.deepEqual(detectCategorySpikes(txs, NOW), [
    { category: 'Food', currentPaise: 15000, usualPaise: 10000, excessPaise: 5000, pctOver: 50 },
  ]);
});

test('spike: no fire at 1.49x nor 1 paise below 1.5x', () => {
  const base = [t(MAR, 10000), t(FEB, 10000)];
  assert.deepEqual(detectCategorySpikes([...base, t(APR, 14900)], NOW), []);
  assert.deepEqual(detectCategorySpikes([...base, t(APR, 14999)], NOW), []);
});

test('spike: mean over 3 differing baselines, pctOver rounds half-up', () => {
  const txs = [t(JAN, 10000), t(FEB, 20000), t(MAR, 30000), t(APR, 30000)];
  assert.deepEqual(detectCategorySpikes(txs, NOW), [
    { category: 'Food', currentPaise: 30000, usualPaise: 20000, excessPaise: 10000, pctOver: 50 },
  ]);
  const roundTxs = [t(MAR, 10000), t(FEB, 10000), t(APR, 15555)];
  assert.equal(detectCategorySpikes(roundTxs, NOW)[0].pctOver, 56); // 55.55 -> 56
});

test('spike: no fire with fewer than 2 baselines (thin history never flags)', () => {
  assert.deepEqual(detectCategorySpikes([t(MAR, 10000), t(APR, 99999)], NOW), []);
  assert.deepEqual(detectCategorySpikes([t(APR, 99999)], NOW), []);
  // Zero-paise rows are not activity: still no baseline.
  assert.deepEqual(
    detectCategorySpikes([t(MAR, 0), t(FEB, 0), t(APR, 99999)], NOW),
    [],
  );
});

test('spike: baselines only from the 3 immediately prior months', () => {
  // Dec + Jan activity, nothing in Feb/Mar: only 1 baseline inside the window.
  const txs = [t(DEC, 10000), t(JAN, 10000), t(APR, 15000)];
  assert.deepEqual(detectCategorySpikes(txs, NOW), []);
});

test('spike: materiality boundary - excess exactly 5% of mean total fires, 1 paise below does not', () => {
  // Food usual 10000; Rent 190000 in each baseline month -> mean total 200000, 5% = 10000.
  const base = [t(MAR, 10000), t(FEB, 10000), t(MAR, 190000, 'Rent'), t(FEB, 190000, 'Rent')];
  assert.deepEqual(detectCategorySpikes([...base, t(APR, 19999)], NOW), []); // excess 9999 < 10000
  assert.deepEqual(detectCategorySpikes([...base, t(APR, 20000)], NOW), [
    { category: 'Food', currentPaise: 20000, usualPaise: 10000, excessPaise: 10000, pctOver: 100 },
  ]);
});

test('spike: Other and empty category are excluded as candidates', () => {
  const txs = [
    t(MAR, 10000, 'Other'), t(FEB, 10000, 'Other'), t(APR, 20000, 'Other'),
    t(MAR, 10000, ''), t(FEB, 10000, ''), t(APR, 20000, ''),
  ];
  assert.deepEqual(detectCategorySpikes(txs, NOW), []);
});

test('spike: deleted / Transfer / income / future rows never count (current or baseline)', () => {
  const txs = [
    t(MAR, 10000), t(FEB, 10000),
    t(MAR, 100000, 'Food', { isDeleted: true }), // would inflate usual if counted
    t(APR, 15000),
    t(APR, 100000, 'Food', { isDeleted: true }),
    t(APR, 100000, 'Transfer'),
    t(APR, 100000, 'Food', { isIncome: true }),
    t(d(2026, 3, 20), 100000), // future-dated, same month
  ];
  assert.deepEqual(detectCategorySpikes(txs, NOW), [
    { category: 'Food', currentPaise: 15000, usualPaise: 10000, excessPaise: 5000, pctOver: 50 },
  ]);
});

test('spike: capped at 3, sorted by pctOver desc', () => {
  const cats = [['A', 30000], ['B', 40000], ['C', 20000], ['D', 25000]];
  const txs = [];
  for (const [c] of cats) { txs.push(t(MAR, 10000, c), t(FEB, 10000, c)); }
  for (const [c, amt] of cats) txs.push(t(APR, amt, c));
  const out = detectCategorySpikes(txs, NOW);
  assert.deepEqual(out.map((r) => r.category), ['B', 'A', 'D']);
  assert.deepEqual(out.map((r) => r.pctOver), [300, 200, 150]);
});

const foodGroup = (bigAmt, extra = {}) => [
  t(APR, 1000, 'Food', { id: 'a', merchant: 'A' }),
  t(APR, 1000, 'Food', { id: 'b', merchant: 'B' }),
  t(APR, 1000, 'Food', { id: 'c', merchant: 'C' }),
  t(APR, 1000, 'Food', { id: 'd', merchant: 'D' }),
  t(APR, bigAmt, 'Food', { id: 'big', merchant: 'BigShop', ...extra }),
];

test('large-tx: exactly 3x median does not fire, 1 paise above fires with multiple 3', () => {
  assert.deepEqual(detectLargeTransactions(foodGroup(3000), NOW), []);
  assert.deepEqual(detectLargeTransactions(foodGroup(3001), NOW), [
    { txId: 'big', merchant: 'BigShop', category: 'Food', amountPaise: 3001, medianPaise: 1000, multiple: 3 },
  ]);
});

test('large-tx: fewer than 5 in group never fires; excluded rows do not reach 5', () => {
  const plain = [
    t(APR, 1000), t(APR, 1000), t(APR, 1000),
    t(APR, 3001, 'Food', { id: 'big', merchant: 'BigShop' }),
  ];
  assert.deepEqual(detectLargeTransactions(plain, NOW), []);
  assert.deepEqual(
    detectLargeTransactions([...plain, t(APR, 1000, 'Food', { isDeleted: true })], NOW),
    [],
  );
});

test('large-tx: deleted / Transfer / income / future rows are not candidates and not in the pool', () => {
  const txs = [
    ...foodGroup(3001),
    t(APR, 99999, 'Food', { id: 'del', isDeleted: true }),
    t(APR, 99999, 'Transfer', { id: 'tr' }),
    t(APR, 99999, 'Food', { id: 'inc', isIncome: true }),
    t(d(2026, 3, 20), 99999, 'Food', { id: 'fut' }),
  ];
  assert.deepEqual(detectLargeTransactions(txs, NOW), [
    { txId: 'big', merchant: 'BigShop', category: 'Food', amountPaise: 3001, medianPaise: 1000, multiple: 3 },
  ]);
});

test('large-tx: even-count median is half-up mean of middles (boundary at 3x that median)', () => {
  const mk = (bigAmt) => [
    t(APR, 900), t(APR, 1000), t(APR, 1000), t(APR, 1001), t(APR, 1100),
    t(APR, bigAmt, 'Food', { id: 'big', merchant: 'BigShop' }),
  ]; // median of [900,1000,1000,1001,1100,big] = half-up((1000+1001)/2) = 1001
  assert.deepEqual(detectLargeTransactions(mk(3003), NOW), []); // exactly 3*1001
  assert.deepEqual(detectLargeTransactions(mk(3004), NOW), [
    { txId: 'big', merchant: 'BigShop', category: 'Food', amountPaise: 3004, medianPaise: 1001, multiple: 3 },
  ]);
});

test('large-tx: currentMonthOnly defaults to current month; false scans all history', () => {
  const old = [
    t(MAR, 1000, 'Food', { id: 'a' }), t(MAR, 1000, 'Food', { id: 'b' }),
    t(MAR, 1000, 'Food', { id: 'c' }), t(MAR, 1000, 'Food', { id: 'd' }),
    t(MAR, 3001, 'Food', { id: 'old', merchant: 'OldShop' }),
  ];
  assert.deepEqual(detectLargeTransactions(old, NOW), []);
  assert.deepEqual(detectLargeTransactions(old, NOW, false), [
    { txId: 'old', merchant: 'OldShop', category: 'Food', amountPaise: 3001, medianPaise: 1000, multiple: 3 },
  ]);
  assert.deepEqual(detectLargeTransactions(old, NOW, { currentMonthOnly: false }), [
    { txId: 'old', merchant: 'OldShop', category: 'Food', amountPaise: 3001, medianPaise: 1000, multiple: 3 },
  ]);
});

test('large-tx: excludeMerchants removes those rows from pool and candidates (normalized match)', () => {
  assert.deepEqual(detectLargeTransactions(foodGroup(3001), NOW, true, new Set(['BigShop'])), []);
  assert.deepEqual(detectLargeTransactions(foodGroup(3001), NOW, true, new Set(['bigshop'])), []);
  // Five rows total with SubMerchant among the four small rows: excluding it
  // drops the pool below five, so nothing flags.
  const txs = [
    t(APR, 1000, 'Food', { id: 'sub', merchant: 'SubMerchant' }),
    t(APR, 1000, 'Food', { id: 'a', merchant: 'A' }),
    t(APR, 1000, 'Food', { id: 'b', merchant: 'B' }),
    t(APR, 1000, 'Food', { id: 'c', merchant: 'C' }),
    t(APR, 3001, 'Food', { id: 'big', merchant: 'BigShop' }),
  ];
  assert.deepEqual(detectLargeTransactions(txs, NOW), [
    { txId: 'big', merchant: 'BigShop', category: 'Food', amountPaise: 3001, medianPaise: 1000, multiple: 3 },
  ]);
  assert.deepEqual(detectLargeTransactions(txs, NOW, true, new Set(['SubMerchant'])), []);
});

test('large-tx: paymentMethod TRANSFER rows are neither pool nor candidate (ordinary Other still flags)', () => {
  const other = (paise, extra = {}) => t(APR, paise, 'Other', extra);
  const base = [
    other(1000, { id: 'a' }), other(1000, { id: 'b' }), other(1000, { id: 'c' }), other(1000, { id: 'd' }),
  ];
  const transfer = other(3001, { id: 'tr', paymentMethod: 'TRANSFER' });
  assert.deepEqual(detectLargeTransactions([...base, transfer], NOW), []);
  // Same amount as an ordinary Other expense stays eligible and flags.
  const ordinary = other(3001, { id: 'big', merchant: 'BigShop' });
  assert.deepEqual(detectLargeTransactions([...base, ordinary], NOW), [
    { txId: 'big', merchant: 'BigShop', category: 'Other', amountPaise: 3001, medianPaise: 1000, multiple: 3 },
  ]);
});

test('spike: paymentMethod TRANSFER rows never inflate current or baseline spend', () => {
  const txs = [
    t(MAR, 10000), t(FEB, 10000),
    t(MAR, 100000, 'Food', { paymentMethod: 'TRANSFER' }), // would inflate usual
    t(APR, 100000, 'Food', { paymentMethod: 'TRANSFER' }), // would inflate current
    t(APR, 15000),
  ];
  assert.deepEqual(detectCategorySpikes(txs, NOW), [
    { category: 'Food', currentPaise: 15000, usualPaise: 10000, excessPaise: 5000, pctOver: 50 },
  ]);
});

test('large-tx: sorted by amount desc, multiple floored', () => {
  const txs = [
    t(APR, 1000, 'Food', { id: 'f1' }), t(APR, 1000, 'Food', { id: 'f2' }),
    t(APR, 1000, 'Food', { id: 'f3' }), t(APR, 1000, 'Food', { id: 'f4' }),
    t(APR, 4001, 'Food', { id: 'bigFood', merchant: 'FoodBig' }),
    t(APR, 2000, 'Travel', { id: 't1' }), t(APR, 2000, 'Travel', { id: 't2' }),
    t(APR, 2000, 'Travel', { id: 't3' }), t(APR, 2000, 'Travel', { id: 't4' }),
    t(APR, 10001, 'Travel', { id: 'bigTravel', merchant: 'TravelBig' }),
  ];
  assert.deepEqual(detectLargeTransactions(txs, NOW), [
    { txId: 'bigTravel', merchant: 'TravelBig', category: 'Travel', amountPaise: 10001, medianPaise: 2000, multiple: 5 },
    { txId: 'bigFood', merchant: 'FoodBig', category: 'Food', amountPaise: 4001, medianPaise: 1000, multiple: 4 },
  ]);
});

test('large-tx: missing merchant/id tolerated', () => {
  const raw = (paise, extra = {}) => ({ amountPaise: paise, isIncome: false, category: 'Food', timestampMs: APR, ...extra });
  const txs = [raw(1000), raw(1000), raw(1000), raw(1000), raw(3001)];
  const out = detectLargeTransactions(txs, NOW);
  assert.equal(out.length, 1);
  assert.equal(out[0].merchant, '');
  assert.equal(out[0].txId, undefined);
  assert.equal(out[0].amountPaise, 3001);
});

const DAY_MS = 86_400_000;
const bill = (over = {}) => ({
  id: 'b1',
  merchant: 'Electric',
  amountPaise: 150_000,
  cadence: 'Monthly',
  nextDueMs: NOW + DAY_MS,
  lastPaidMs: null,
  paymentsMade: 0,
  totalPayments: null,
  active: true,
  ...over,
});

test('bills-due: flags an occurrence inside the 3-day window', () => {
  assert.deepEqual(detectBillsDueFacts([bill()], NOW), [
    { billId: 'b1', merchant: 'Electric', amountPaise: 150_000, dueMs: NOW + DAY_MS },
  ]);
});

test('bills-due: window is (now, now+3d] — at now and past +3d excluded, exactly +3d included', () => {
  assert.deepEqual(detectBillsDueFacts([bill({ nextDueMs: NOW })], NOW), []);
  assert.deepEqual(detectBillsDueFacts([bill({ nextDueMs: NOW - 1 })], NOW), []);
  assert.deepEqual(detectBillsDueFacts([bill({ nextDueMs: NOW + 3 * DAY_MS + 1 })], NOW), []);
  assert.deepEqual(detectBillsDueFacts([bill({ nextDueMs: NOW + 3 * DAY_MS })], NOW), [
    { billId: 'b1', merchant: 'Electric', amountPaise: 150_000, dueMs: NOW + 3 * DAY_MS },
  ]);
});

test('bills-due: anchored occurrences, not the stored nextDueMs (past anchor steps into window)', () => {
  // Monthly anchor Mar 16 (noon) -> occurrences Apr 16, May 16, ... Apr 16 is 1d after NOW.
  const pastAnchor = bill({ nextDueMs: d(2026, 2, 16) });
  assert.deepEqual(detectBillsDueFacts([pastAnchor], NOW), [
    { billId: 'b1', merchant: 'Electric', amountPaise: 150_000, dueMs: d(2026, 3, 16) },
  ]);
  // Weekly anchor 10 days ago -> next occurrence in 4 days (outside); 11 days ago -> in 3 days (inside, earliest only).
  const weeklyOut = bill({ cadence: 'Weekly', nextDueMs: NOW - 10 * DAY_MS });
  assert.deepEqual(detectBillsDueFacts([weeklyOut], NOW), []);
  const weeklyIn = bill({ cadence: 'Weekly', nextDueMs: NOW - 11 * DAY_MS });
  assert.deepEqual(detectBillsDueFacts([weeklyIn], NOW), [
    { billId: 'b1', merchant: 'Electric', amountPaise: 150_000, dueMs: NOW - 11 * DAY_MS + 14 * DAY_MS },
  ]);
});

test('bills-due: inactive and ended bills never flag', () => {
  assert.deepEqual(detectBillsDueFacts([bill({ active: false })], NOW), []);
  assert.deepEqual(
    detectBillsDueFacts([bill({ paymentsMade: 2, totalPayments: 2 })], NOW),
    [],
  );
  assert.deepEqual(
    detectBillsDueFacts([bill({ paymentsMade: 3, totalPayments: 2 })], NOW),
    [],
  );
  // One payment left: still flags.
  assert.equal(
    detectBillsDueFacts([bill({ paymentsMade: 1, totalPayments: 2 })], NOW).length,
    1,
  );
});

test('bills-due: invalid bill rows are skipped, valid rows still flag', () => {
  const invalid = [
    bill({ id: 'bad-id', amountPaise: 0 }),
    bill({ id: 'bad-amt-neg', amountPaise: -5 }),
    bill({ id: 'bad-amt-frac', amountPaise: 100.5 }),
    bill({ id: 'bad-merchant', merchant: '   ' }),
    bill({ id: 'bad-cadence', cadence: 'Daily' }),
    bill({ id: 'bad-due-nan', nextDueMs: Number.NaN }),
    bill({ id: 'bad-due-zero', nextDueMs: 0 }),
    bill({ id: '', }),
    bill({ id: 'bad-payments', paymentsMade: -1 }),
    bill({ id: 'bad-total', totalPayments: 1.5 }),
    null,
    'not-a-bill',
  ];
  assert.deepEqual(detectBillsDueFacts(invalid, NOW), []);
  assert.deepEqual(detectBillsDueFacts([...invalid, bill({ id: 'ok' })], NOW), [
    { billId: 'ok', merchant: 'Electric', amountPaise: 150_000, dueMs: NOW + DAY_MS },
  ]);
  assert.deepEqual(detectBillsDueFacts([bill()], Number.NaN), []);
});

test('bills-due: sorted by due asc, capped at 3, one flag per bill', () => {
  const bills = [
    bill({ id: 'late', merchant: 'Late', nextDueMs: NOW + 3 * DAY_MS }),
    bill({ id: 'early', merchant: 'Early', nextDueMs: NOW + 1 * DAY_MS, cadence: 'Weekly' }),
    bill({ id: 'mid', merchant: 'Mid', nextDueMs: NOW + 2 * DAY_MS }),
    bill({ id: 'latest', merchant: 'Latest', nextDueMs: NOW + 3 * DAY_MS, amountPaise: 1 }),
  ];
  const out = detectBillsDueFacts(bills, NOW);
  assert.deepEqual(out.map((f) => f.billId), ['early', 'mid', 'late']);
  // Weekly 'early' occurs on +1d, +8d... only the earliest is reported (already 1 row above).
  assert.equal(out.filter((f) => f.billId === 'early').length, 1);
});

const card = (over = {}) => ({
  key: 'hdfc|1234',
  bankName: 'HDFC',
  mask: '1234',
  creditLimitPaise: 100_000,
  derivedBalancePaise: -80_000,
  ...over,
});

test('card-use: flags at exactly 80% utilization, not at 79% nor 1 paise below 80%', () => {
  assert.deepEqual(detectCardUseFacts([card({ derivedBalancePaise: -79_000 })]), []);
  assert.deepEqual(detectCardUseFacts([card({ derivedBalancePaise: -79_999 })]), []);
  assert.deepEqual(detectCardUseFacts([card()]), [
    {
      key: 'hdfc|1234',
      label: 'HDFC ••1234',
      utilizationPctFloored: 80,
      owedPaise: 80_000,
      creditLimitPaise: 100_000,
    },
  ]);
});

test('card-use: negative derived balance is owed; positive (credit) and zero never flag', () => {
  assert.deepEqual(detectCardUseFacts([card({ derivedBalancePaise: 50_000 })]), []);
  assert.deepEqual(detectCardUseFacts([card({ derivedBalancePaise: 0 })]), []);
  assert.deepEqual(detectCardUseFacts([card({ derivedBalancePaise: 1 })]), []);
});

test('card-use: null/unknown limit or derived balance never flags (no fabricated 0)', () => {
  assert.deepEqual(detectCardUseFacts([card({ creditLimitPaise: null })]), []);
  assert.deepEqual(detectCardUseFacts([card({ derivedBalancePaise: null })]), []);
  assert.deepEqual(detectCardUseFacts([card({ creditLimitPaise: 0 })]), []);
  assert.deepEqual(detectCardUseFacts([card({ creditLimitPaise: -100 })]), []);
  assert.deepEqual(detectCardUseFacts([card({ creditLimitPaise: 100_000.5 })]), []);
  assert.deepEqual(detectCardUseFacts([card({ derivedBalancePaise: -80_000.5 })]), []);
  assert.deepEqual(detectCardUseFacts([card({ derivedBalancePaise: Number.NaN })]), []);
  assert.deepEqual(detectCardUseFacts([card({ key: '  ' })]), []);
  assert.deepEqual(detectCardUseFacts([null]), []);
});

test('card-use: utilization floors and scales past 100% (BigInt cross-multiplication at the boundary)', () => {
  assert.equal(detectCardUseFacts([card({ derivedBalancePaise: -85_555 })])[0].utilizationPctFloored, 85);
  assert.deepEqual(detectCardUseFacts([card({ derivedBalancePaise: -150_000 })]), [
    {
      key: 'hdfc|1234',
      label: 'HDFC ••1234',
      utilizationPctFloored: 150,
      owedPaise: 150_000,
      creditLimitPaise: 100_000,
    },
  ]);
  const bigLimit = 1_000_000_000_000_000;
  const bigOwed80 = (bigLimit * 4) / 5;
  assert.deepEqual(
    detectCardUseFacts([card({ creditLimitPaise: bigLimit, derivedBalancePaise: -(bigOwed80 - 1) })]),
    [],
  );
  assert.equal(
    detectCardUseFacts([card({ creditLimitPaise: bigLimit, derivedBalancePaise: -(bigLimit * 4) / 5 })])[0]
      .utilizationPctFloored,
    80,
  );
});

test('card-use: label trims parts and falls back to Card', () => {
  const labelOf = (over) => detectCardUseFacts([card(over)])[0].label;
  assert.equal(labelOf({ bankName: ' HDFC ', mask: ' 1234 ' }), 'HDFC ••1234');
  assert.equal(labelOf({ bankName: 'HDFC', mask: '' }), 'HDFC');
  assert.equal(labelOf({ bankName: '', mask: '1234' }), '••1234');
  assert.equal(labelOf({ bankName: ' ', mask: ' ' }), 'Card');
});

// --- detectMerchantOutliers (MAD-based, per-merchant) ---------------------
// Baseline median 10000 paise, MAD 350: a ₹2,000 charge at the same merchant
// is a wild modified-z outlier; the ₹500 excess floor gates smaller spikes.
const MERCHANT_BASE = [9000, 10000, 10000, 11000, 9500, 10500, 10000, 9800].map((p, i) =>
  t(MAR - i * 86_400_000, p, 'Food', { merchant: 'Cafe Day', id: `b${i}` }),
);

test('merchant-outlier: MAD z>3.5 AND >3x median AND excess>=₹500 flags', () => {
  const out = detectMerchantOutliers(
    [...MERCHANT_BASE, t(APR, 200000, 'Food', { merchant: 'Cafe Day', id: 'big' })],
    NOW,
  );
  assert.equal(out.length, 1);
  assert.equal(out[0].txId, 'big');
  assert.equal(out[0].merchant, 'Cafe Day');
  assert.equal(out[0].medianPaise, 10000);
  assert.equal(out[0].multiple, 20);
  assert.equal(out[0].excessPaise, 190000);
  assert.ok(out[0].modifiedZ > 3.5, `modifiedZ=${out[0].modifiedZ}`);
});

test('merchant-outlier: excess below ₹500 gates even a huge z; <3x median never flags', () => {
  const lowExcess = detectMerchantOutliers(
    [...MERCHANT_BASE, t(APR, 31000, 'Food', { merchant: 'Cafe Day', id: 'x' })],
    NOW,
  );
  assert.deepEqual(lowExcess, []);
  const smallMultiple = detectMerchantOutliers(
    [...MERCHANT_BASE, t(APR, 29000, 'Food', { merchant: 'Cafe Day', id: 'y' })],
    NOW,
  );
  assert.deepEqual(smallMultiple, []);
  // Fewer than 8 priors for the merchant: no baseline, no flag.
  const thin = detectMerchantOutliers(
    [...MERCHANT_BASE.slice(0, 7), t(APR, 200000, 'Food', { merchant: 'Cafe Day', id: 'big' })],
    NOW,
  );
  assert.deepEqual(thin, []);
});

test('merchant-outlier: MAD=0 falls back to the 3x-median rule (modifiedZ null)', () => {
  const flat = Array.from({ length: 8 }, (_, i) =>
    t(MAR - i * 86_400_000, 10000, 'Subscriptions', { merchant: 'StreamCo', id: `s${i}` }),
  );
  const out = detectMerchantOutliers(
    [...flat, t(APR, 70000, 'Subscriptions', { merchant: 'StreamCo', id: 'big' })],
    NOW,
  );
  assert.equal(out.length, 1);
  assert.equal(out[0].modifiedZ, null);
  assert.equal(out[0].multiple, 7);
  // 2.5x median under MAD=0: no flag.
  assert.deepEqual(
    detectMerchantOutliers(
      [...flat, t(APR, 25000, 'Subscriptions', { merchant: 'StreamCo', id: 'small' })],
      NOW,
    ),
    [],
  );
});

test('merchant-outlier: Rent/Loan/Transfer, recurring-excluded, blank merchants never flag', () => {
  const big = (over) => t(APR, 500000, 'Food', { merchant: 'Cafe Day', id: 'big', ...over });
  assert.deepEqual(detectMerchantOutliers([...MERCHANT_BASE, big({ category: 'Rent' })], NOW), []);
  assert.deepEqual(detectMerchantOutliers([...MERCHANT_BASE, big({ category: 'Loan' })], NOW), []);
  assert.deepEqual(
    detectMerchantOutliers([...MERCHANT_BASE, big({})], NOW, { excludeMerchants: new Set(['cafe day']) }),
    [],
  );
  assert.deepEqual(detectMerchantOutliers([...MERCHANT_BASE, big({ merchant: '  ' })], NOW), []);
});

test('card-use: sorted by utilization desc, capped at 3', () => {
  const cards = [
    card({ key: 'a|1', bankName: 'A', mask: '1', derivedBalancePaise: -85_000 }),
    card({ key: 'b|2', bankName: 'B', mask: '2', derivedBalancePaise: -95_000 }),
    card({ key: 'c|3', bankName: 'C', mask: '3', derivedBalancePaise: -90_000 }),
    card({ key: 'd|4', bankName: 'D', mask: '4', derivedBalancePaise: -81_000 }),
  ];
  const out = detectCardUseFacts(cards);
  assert.deepEqual(out.map((f) => f.key), ['b|2', 'c|3', 'a|1']);
  assert.deepEqual(out.map((f) => f.utilizationPctFloored), [95, 90, 85]);
});
