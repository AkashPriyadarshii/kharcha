import test from 'node:test';
import assert from 'node:assert/strict';
import { getCategoryColor } from './categoryColors.ts';

const DARK = ['#22C58B', '#60A5FA', '#FBBF24', '#FB7185', '#A78BFA'];
const LIGHT = ['#0B6E4F', '#2563EB', '#D97706', '#DC2626', '#7C3AED'];
const VIOLET = new Set(['#A78BFA', '#7C3AED']);

test('categoryColors: same category keeps the same colour across calls and orders', () => {
  const cats = ['Food', 'Groceries', 'Transport', 'Health', 'Pets', 'Subscriptions'];
  const forward = Object.fromEntries(cats.map((c) => [c, getCategoryColor(c, DARK)]));
  const reverse = Object.fromEntries(
    [...cats].reverse().map((c) => [c, getCategoryColor(c, DARK)]),
  );
  assert.deepEqual(reverse, forward);
  for (const c of cats) assert.equal(getCategoryColor(c, DARK), forward[c]);
});

test('categoryColors: registered categories mirror TransactionRow ring positions 0-3', () => {
  // Violet is the last ring entry in both palettes, so positions 0-3 are
  // unchanged after violet exclusion (TransactionRow.tsx CATEGORY_VISUALS).
  assert.equal(getCategoryColor('Groceries', DARK), DARK[0]);
  assert.equal(getCategoryColor('Transport', DARK), DARK[1]);
  assert.equal(getCategoryColor('Travel', DARK), DARK[1]);
  assert.equal(getCategoryColor('Food', DARK), DARK[2]);
  assert.equal(getCategoryColor('Bills', DARK), DARK[2]);
  assert.equal(getCategoryColor('Health', DARK), DARK[3]);
  assert.equal(getCategoryColor('Food', LIGHT), LIGHT[2]);
  assert.equal(getCategoryColor('Health', LIGHT), LIGHT[3]);
});

test('categoryColors: violet is never returned for known or unknown categories', () => {
  const cats = [
    'Food', 'Groceries', 'Transport', 'Travel', 'Subscriptions', 'Bills',
    'Health', 'Shopping', 'Other', 'Income', 'Transfer', 'Refund', 'Loan',
    'Cash', 'Coffee', 'Pets', 'Dining Out', 'Misc Stuff', 'zzz-custom', '',
  ];
  for (const palette of [DARK, LIGHT]) {
    for (const c of cats) {
      const colour = getCategoryColor(c, palette);
      assert.ok(!VIOLET.has(colour.toUpperCase()), `${c} returned violet ${colour}`);
      assert.ok(palette.includes(colour), `${c} returned ${colour} outside palette`);
    }
  }
});

test('categoryColors: matching is case- and whitespace-insensitive', () => {
  assert.equal(getCategoryColor('  food ', DARK), getCategoryColor('Food', DARK));
  assert.equal(getCategoryColor('GROCERIES', DARK), getCategoryColor('Groceries', DARK));
});

test('categoryColors: empty or violet-only palette falls back instead of returning violet', () => {
  assert.equal(getCategoryColor('Food', []), '#888888');
  assert.equal(getCategoryColor('Food', ['#A78BFA']), '#888888');
  assert.equal(getCategoryColor('Food', ['#7C3AED'], '#123456'), '#123456');
});
