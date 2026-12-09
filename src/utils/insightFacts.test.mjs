import test from 'node:test';
import assert from 'node:assert/strict';
import { detectCategorySpikes, detectLargeTransactions } from './insightFacts.ts';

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
  // Excluded small row leaves a qualifying pool of 5 that still flags the big row.
  const txs = [
    t(APR, 1000, 'Food', { id: 'sub', merchant: 'SubMerchant' }),
    ...foodGroup(3001),
  ];
  assert.deepEqual(detectLargeTransactions(txs, NOW, true, new Set(['SubMerchant'])), [
    { txId: 'big', merchant: 'BigShop', category: 'Food', amountPaise: 3001, medianPaise: 1000, multiple: 3 },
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
