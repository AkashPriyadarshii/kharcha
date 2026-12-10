import test from 'node:test';
import assert from 'node:assert/strict';
import { buildCategoryBreakdown, topCategoryShare } from './breakdown.ts';

const FROM = 1_000_000;
const TO = 2_000_000;
const MID = 1_500_000;

const tx = (overrides = {}) => ({
  amountPaise: 100,
  isIncome: false,
  category: 'Food',
  paymentMethod: 'UPI',
  timestampMs: MID,
  ...overrides,
});

test('breakdown: rows reconcile to the paise against total on a mixed fixture', () => {
  const txs = [
    tx({ amountPaise: 300, category: 'Food', timestampMs: FROM }),
    tx({ amountPaise: 200, category: ' Food ', timestampMs: TO - 1 }),
    tx({ amountPaise: 500, category: 'Travel' }),
    tx({ amountPaise: 250, category: '' }),
    tx({ amountPaise: 50, category: 'Other' }),
    // Excluded rows must contribute nothing.
    tx({ amountPaise: 9999, category: 'Food', isIncome: true }),
    tx({ amountPaise: 9999, category: 'Transfer' }),
    tx({ amountPaise: 9999, category: 'Food', paymentMethod: 'TRANSFER' }),
    tx({ amountPaise: 9999, category: 'Food', isDeleted: true }),
    tx({ amountPaise: 9999, category: 'Food', timestampMs: FROM - 1 }),
    tx({ amountPaise: 9999, category: 'Food', timestampMs: TO }),
  ];
  const result = buildCategoryBreakdown(txs, FROM, TO);
  assert.equal(result.totalPaise, 1300);
  assert.equal(result.rows.reduce((sum, r) => sum + r.spendPaise, 0), result.totalPaise);
  assert.deepEqual(result.rows, [
    { category: 'Food', spendPaise: 500, sharePctFloored: 38, txCount: 2, isUncategorized: false },
    { category: 'Travel', spendPaise: 500, sharePctFloored: 38, txCount: 1, isUncategorized: false },
    { category: 'Other', spendPaise: 300, sharePctFloored: 23, txCount: 2, isUncategorized: true },
  ]);
});

test('breakdown: shares floored via BigInt (1/3 -> 33, sum <= 100)', () => {
  const txs = [
    tx({ amountPaise: 100, category: 'Alpha' }),
    tx({ amountPaise: 100, category: 'Beta' }),
    tx({ amountPaise: 100, category: 'Gamma' }),
  ];
  const result = buildCategoryBreakdown(txs, FROM, TO);
  assert.equal(result.totalPaise, 300);
  assert.deepEqual(result.rows.map((r) => r.sharePctFloored), [33, 33, 33]);
  assert.ok(result.rows.reduce((sum, r) => sum + r.sharePctFloored, 0) <= 100);
});

test('breakdown: sort spend desc, tie category asc (locale-independent)', () => {
  const txs = [
    tx({ amountPaise: 100, category: 'Beta' }),
    tx({ amountPaise: 100, category: 'Alpha' }),
    tx({ amountPaise: 200, category: 'Gamma' }),
    tx({ amountPaise: 100, category: 'alpha' }),
  ];
  const result = buildCategoryBreakdown(txs, FROM, TO);
  assert.deepEqual(result.rows.map((r) => r.category), ['Gamma', 'Alpha', 'Beta', 'alpha']);
});

test("breakdown: '' / blank / literal 'Other' merge into one flagged Other bucket", () => {
  const txs = [
    tx({ amountPaise: 100, category: '' }),
    tx({ amountPaise: 50, category: '   ' }),
    tx({ amountPaise: 25, category: 'Other' }),
    tx({ amountPaise: 25, category: ' Other ' }),
    tx({ amountPaise: 400, category: 'Food' }),
  ];
  const result = buildCategoryBreakdown(txs, FROM, TO);
  assert.equal(result.totalPaise, 600);
  const other = result.rows.find((r) => r.category === 'Other');
  assert.deepEqual(other, {
    category: 'Other',
    spendPaise: 200,
    sharePctFloored: 33,
    txCount: 4,
    isUncategorized: true,
  });
  assert.equal(result.rows.find((r) => r.category === 'Food')?.isUncategorized, false);
});

test('breakdown: Transfer category and TRANSFER paymentMethod both excluded', () => {
  const txs = [
    tx({ amountPaise: 100, category: 'Food' }),
    tx({ amountPaise: 700, category: 'Transfer' }),
    tx({ amountPaise: 800, category: 'Other', paymentMethod: 'TRANSFER' }),
    tx({ amountPaise: 900, category: 'Food', paymentMethod: 'TRANSFER' }),
  ];
  const result = buildCategoryBreakdown(txs, FROM, TO);
  assert.deepEqual(result, {
    rows: [{ category: 'Food', spendPaise: 100, sharePctFloored: 100, txCount: 1, isUncategorized: false }],
    totalPaise: 100,
  });
});

test('breakdown: income and deleted rows excluded', () => {
  const txs = [
    tx({ amountPaise: 100, category: 'Food' }),
    tx({ amountPaise: 5000, category: 'Food', isIncome: true }),
    tx({ amountPaise: 6000, category: 'Food', isDeleted: true }),
  ];
  const result = buildCategoryBreakdown(txs, FROM, TO);
  assert.equal(result.totalPaise, 100);
  assert.equal(result.rows[0]?.txCount, 1);
});

test('breakdown: range is half-open [fromMs, toMs) — from inclusive, to exclusive', () => {
  const txs = [
    tx({ amountPaise: 10, category: 'Before', timestampMs: FROM - 1 }),
    tx({ amountPaise: 20, category: 'Food', timestampMs: FROM }),
    tx({ amountPaise: 30, category: 'Food', timestampMs: TO - 1 }),
    tx({ amountPaise: 40, category: 'Food', timestampMs: TO }),
    tx({ amountPaise: 50, category: 'After', timestampMs: TO + 1 }),
  ];
  const result = buildCategoryBreakdown(txs, FROM, TO);
  assert.deepEqual(result.rows, [
    { category: 'Food', spendPaise: 50, sharePctFloored: 100, txCount: 2, isUncategorized: false },
  ]);
  assert.equal(result.totalPaise, 50);
});

test('breakdown: invalid range -> empty breakdown', () => {
  const txs = [tx()];
  const empty = { rows: [], totalPaise: 0 };
  assert.deepEqual(buildCategoryBreakdown(txs, TO, FROM), empty);
  assert.deepEqual(buildCategoryBreakdown(txs, FROM, FROM), empty);
  assert.deepEqual(buildCategoryBreakdown(txs, Number.NaN, TO), empty);
  assert.deepEqual(buildCategoryBreakdown(txs, FROM, Number.POSITIVE_INFINITY), empty);
  assert.deepEqual(buildCategoryBreakdown(txs, Number.NEGATIVE_INFINITY, TO), empty);
});

test('breakdown: non-safe / non-positive / fractional amounts and bad timestamps contribute nothing', () => {
  const txs = [
    tx({ amountPaise: 100, category: 'Food' }),
    tx({ amountPaise: 0, category: 'Food' }),
    tx({ amountPaise: -5, category: 'Food' }),
    tx({ amountPaise: 1.5, category: 'Food' }),
    tx({ amountPaise: Number.NaN, category: 'Food' }),
    tx({ amountPaise: Number.POSITIVE_INFINITY, category: 'Food' }),
    tx({ amountPaise: 2 ** 53, category: 'Food' }),
    tx({ amountPaise: 100, category: 'Food', timestampMs: Number.NaN }),
  ];
  const result = buildCategoryBreakdown(txs, FROM, TO);
  assert.equal(result.totalPaise, 100);
  assert.equal(result.rows[0]?.txCount, 1);
});

test('breakdown: safe-integer overflow -> {rows:[], totalPaise:0}', () => {
  const max = Number.MAX_SAFE_INTEGER;
  const acrossCategories = [
    tx({ amountPaise: max, category: 'Alpha' }),
    tx({ amountPaise: max, category: 'Beta' }),
  ];
  assert.deepEqual(buildCategoryBreakdown(acrossCategories, FROM, TO), { rows: [], totalPaise: 0 });

  const sameCategory = [
    tx({ amountPaise: max, category: 'Alpha' }),
    tx({ amountPaise: max, category: 'Alpha' }),
  ];
  assert.deepEqual(buildCategoryBreakdown(sameCategory, FROM, TO), { rows: [], totalPaise: 0 });
});

test('breakdown: frozen input is not mutated', () => {
  const txs = Object.freeze([
    Object.freeze(tx({ amountPaise: 100, category: 'Beta' })),
    Object.freeze(tx({ amountPaise: 100, category: 'Alpha' })),
  ]);
  const snapshot = txs.map((t) => ({ ...t }));
  const result = buildCategoryBreakdown(txs, FROM, TO);
  assert.deepEqual(result.rows.map((r) => r.category), ['Alpha', 'Beta']);
  assert.deepEqual(txs.map((t) => ({ ...t })), snapshot);
  assert.deepEqual(txs.map((t) => t.category), ['Beta', 'Alpha']);
});

test('topCategoryShare: first row, includes Other when it tops, null when empty/total 0', () => {
  const normal = buildCategoryBreakdown(
    [tx({ amountPaise: 300, category: 'Food' }), tx({ amountPaise: 100, category: 'Travel' })],
    FROM,
    TO,
  );
  assert.deepEqual(topCategoryShare(normal), { category: 'Food', sharePctFloored: 75 });

  const otherTops = buildCategoryBreakdown(
    [tx({ amountPaise: 300, category: '' }), tx({ amountPaise: 100, category: 'Food' })],
    FROM,
    TO,
  );
  assert.deepEqual(topCategoryShare(otherTops), { category: 'Other', sharePctFloored: 75 });

  assert.equal(topCategoryShare(buildCategoryBreakdown([], FROM, TO)), null);
  assert.equal(topCategoryShare({ rows: [], totalPaise: 0 }), null);
  assert.equal(
    topCategoryShare({
      rows: [{ category: 'Food', spendPaise: 0, sharePctFloored: 0, txCount: 1, isUncategorized: false }],
      totalPaise: 0,
    }),
    null,
  );
});

test('breakdown rollup: child and grandchild spend rolls into the parent row (transitive)', () => {
  const txs = [
    tx({ amountPaise: 300, category: 'Food' }),
    tx({ amountPaise: 200, category: 'Pets' }),
    tx({ amountPaise: 100, category: 'Toys' }),
    tx({ amountPaise: 400, category: 'Travel' }),
  ];
  const parentByCategory = new Map([
    ['Pets', 'Food'],
    ['Toys', 'Pets'],
  ]);
  const result = buildCategoryBreakdown(txs, FROM, TO, { parentByCategory });
  assert.equal(result.totalPaise, 1000);
  assert.equal(result.rows.reduce((sum, r) => sum + r.spendPaise, 0), result.totalPaise);
  assert.deepEqual(result.rows, [
    { category: 'Food', spendPaise: 600, sharePctFloored: 60, txCount: 3, isUncategorized: false },
    { category: 'Travel', spendPaise: 400, sharePctFloored: 40, txCount: 1, isUncategorized: false },
  ]);
});

test('breakdown rollup: shares are floored on rolled totals (sum <= 100)', () => {
  const txs = [
    tx({ amountPaise: 100, category: 'Alpha' }),
    tx({ amountPaise: 100, category: 'Beta' }),
    tx({ amountPaise: 100, category: 'BetaChild' }),
  ];
  const parentByCategory = new Map([['BetaChild', 'Beta']]);
  const result = buildCategoryBreakdown(txs, FROM, TO, { parentByCategory });
  assert.equal(result.totalPaise, 300);
  assert.deepEqual(result.rows, [
    { category: 'Beta', spendPaise: 200, sharePctFloored: 66, txCount: 2, isUncategorized: false },
    { category: 'Alpha', spendPaise: 100, sharePctFloored: 33, txCount: 1, isUncategorized: false },
  ]);
  assert.ok(result.rows.reduce((sum, r) => sum + r.sharePctFloored, 0) <= 100);
});

test('breakdown rollup: parent name is trimmed; uncategorized follows the parent bucket', () => {
  const txs = [
    tx({ amountPaise: 100, category: 'Food' }),
    tx({ amountPaise: 100, category: 'Pets' }),
    tx({ amountPaise: 50, category: '' }),
    tx({ amountPaise: 25, category: 'Other' }),
  ];
  const parentByCategory = new Map([['Pets', ' Food ']]);
  const result = buildCategoryBreakdown(txs, FROM, TO, { parentByCategory });
  assert.deepEqual(result.rows, [
    { category: 'Food', spendPaise: 200, sharePctFloored: 72, txCount: 2, isUncategorized: false },
    { category: 'Other', spendPaise: 75, sharePctFloored: 27, txCount: 2, isUncategorized: true },
  ]);
});

test('breakdown rollup: unknown / Other / cyclic parents are ignored, no phantom rows', () => {
  const txs = [
    tx({ amountPaise: 100, category: 'Food' }),
    tx({ amountPaise: 50, category: 'Pets' }),
    tx({ amountPaise: 30, category: 'Alpha' }),
    tx({ amountPaise: 20, category: 'Beta' }),
  ];
  const parentByCategory = new Map([
    ['Ghost', 'Nowhere'], // category never appears -> no phantom 'Nowhere' row
    ['Pets', 'Other'], // rollup never targets the uncategorized bucket
    ['Alpha', 'Beta'], // Alpha <-> Beta cycle -> both keep their own rows
    ['Beta', 'Alpha'],
  ]);
  const result = buildCategoryBreakdown(txs, FROM, TO, { parentByCategory });
  assert.equal(result.totalPaise, 200);
  assert.deepEqual(result.rows, [
    { category: 'Food', spendPaise: 100, sharePctFloored: 50, txCount: 1, isUncategorized: false },
    { category: 'Pets', spendPaise: 50, sharePctFloored: 25, txCount: 1, isUncategorized: false },
    { category: 'Alpha', spendPaise: 30, sharePctFloored: 15, txCount: 1, isUncategorized: false },
    { category: 'Beta', spendPaise: 20, sharePctFloored: 10, txCount: 1, isUncategorized: false },
  ]);
});

test('breakdown rollup: padded child keys (and padded chain values) resolve after trim', () => {
  const txs = [
    tx({ amountPaise: 100, category: 'Food' }),
    tx({ amountPaise: 200, category: 'Pets' }),
    tx({ amountPaise: 50, category: 'Toys' }),
  ];
  const parentByCategory = new Map([
    [' Pets ', ' Food '],
    [' Toys ', ' Pets '],
  ]);
  const result = buildCategoryBreakdown(txs, FROM, TO, { parentByCategory });
  assert.deepEqual(result.rows, [
    { category: 'Food', spendPaise: 350, sharePctFloored: 100, txCount: 3, isUncategorized: false },
  ]);
});

test('breakdown rollup: no opts / empty map is byte-identical to the plain breakdown', () => {
  const txs = [
    tx({ amountPaise: 100, category: 'Pets' }),
    tx({ amountPaise: 100, category: 'Food' }),
    tx({ amountPaise: 50, category: '' }),
  ];
  const plain = buildCategoryBreakdown(txs, FROM, TO);
  assert.deepEqual(buildCategoryBreakdown(txs, FROM, TO, {}), plain);
  assert.deepEqual(buildCategoryBreakdown(txs, FROM, TO, { parentByCategory: new Map() }), plain);
  assert.deepEqual(buildCategoryBreakdown(txs, FROM, TO, { parentByCategory: undefined }), plain);
});
