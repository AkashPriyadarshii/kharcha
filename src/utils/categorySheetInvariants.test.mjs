// Bounded-rendering invariants for CategoryDetailSheet (node-runnable source
// scans). The sheet previously mounted every transaction of a month-category
// via ScrollView + map, allocating a PressableScale (shared values) per row —
// unbounded on large ledgers.
//
// Chosen contract: named cap (MAX_VISIBLE_ROWS = 50) + Ledger deep-link footer,
// not FlashList. Why: the sheet is a content-sized bottom Modal constrained
// only by maxHeight: '85%' (no flex height for a virtualized list to size
// against), so FlashList inside it risks collapsing/overflowing; the cap
// bounds mounts without layout risk. The first test keeps the either/or
// contract explicit; the rest pin the cap implementation actually chosen.
//
// Static-scan limits: proves source wiring, not on-device render/navigation.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const src = readFileSync(new URL('../components/CategoryDetailSheet.tsx', import.meta.url), 'utf8');

const usesFlashList =
  /from\s+['"]@shopify\/flash-list['"]/.test(src) && /<FlashList\b/.test(src);
const capMatch = src.match(/MAX_VISIBLE_ROWS\s*=\s*(\d+)/);
const usesCap =
  capMatch !== null &&
  /\.slice\(0,\s*MAX_VISIBLE_ROWS\)/.test(src) &&
  /\bvisibleRows\.map\(/.test(src);

test('CategoryDetailSheet bounds rendered rows (FlashList or MAX_VISIBLE_ROWS cap)', () => {
  assert.ok(
    usesFlashList || usesCap,
    'sheet must bound mounted rows via FlashList or a MAX_VISIBLE_ROWS slice',
  );
});

test('no unbounded map over the full sorted array in the sheet body', () => {
  assert.ok(
    !/\bsorted\.map\(/.test(src),
    'sorted.map mounts a PressableScale per transaction — unbounded on large ledgers',
  );
});

test('cap is 50, slices via the constant, and the footer gate uses it', () => {
  assert.ok(capMatch, 'MAX_VISIBLE_ROWS constant not found');
  assert.equal(Number(capMatch[1]), 50, 'MAX_VISIBLE_ROWS must be 50');
  assert.match(src, /\.slice\(0,\s*MAX_VISIBLE_ROWS\)/, 'rendered rows must come from slice(0, MAX_VISIBLE_ROWS)');
  assert.match(src, /sorted\.length\s*>\s*MAX_VISIBLE_ROWS/, 'footer must render only when rows exceed the cap');
});

test('capped footer: count line, See all in Ledger button, a11y label with total', () => {
  assert.match(src, /Showing \{MAX_VISIBLE_ROWS\} of \{sorted\.length\}/, 'count line not found');
  assert.match(src, /See all in Ledger/, 'footer button label not found');
  assert.match(src, /onPress=\{handleSeeAllInLedger\}/, 'footer button must use handleSeeAllInLedger');
  assert.match(
    src,
    /accessibilityLabel=\{`See all \$\{sorted\.length\} transactions in Ledger`\}/,
    'footer a11y label must name the full transaction count',
  );
});

test('See-all closes the sheet before pushing Ledger (category param when single-category)', () => {
  assert.match(src, /from\s+['"]expo-router['"]/, 'expo-router import not found');
  const handlerStart = src.indexOf('const handleSeeAllInLedger');
  assert.ok(handlerStart > 0, 'handleSeeAllInLedger not found');
  const pushIdx = src.indexOf('router.push', handlerStart);
  assert.ok(pushIdx > handlerStart, 'handleSeeAllInLedger never calls router.push');
  const handlerChunk = src.slice(handlerStart, pushIdx);
  assert.match(handlerChunk, /onClose\(\)/, 'must close the sheet before router.push (HomeMoreSheet go pattern)');
  assert.match(src, /pathname:\s*['"]\/\(tabs\)\/ledger['"]/, 'must push /(tabs)/ledger');
  assert.match(src, /params:\s*\{\s*category:/, 'single-category sheets must deep-link with the category param');
});

test('soleCategory derives only when every row shares the first category', () => {
  assert.match(
    src,
    /const soleCategory =\s*\n?\s*firstCategory !== undefined && sorted\.every\(\(tx\) => tx\.category === firstCategory\) \? firstCategory : null;/,
    'soleCategory must be firstCategory only when defined and shared by every row',
  );
  assert.match(src, /if \(soleCategory\)/, 'deep-link must gate on soleCategory');
});

test('row a11y + open-then-close behaviour preserved', () => {
  const rowStart = src.indexOf('const handleRowPress');
  assert.ok(rowStart > 0, 'handleRowPress not found');
  const chunk = src.slice(rowStart, src.indexOf('};', rowStart));
  const openIdx = chunk.indexOf('onOpenTransaction(txId)');
  const closeIdx = openIdx >= 0 ? chunk.indexOf('onClose()', openIdx) : -1;
  assert.ok(openIdx >= 0 && closeIdx > openIdx, 'row press must open the transaction, then close the sheet');
  assert.match(src, /accessibilityLabel=\{`Edit /, 'row Edit a11y label must be preserved');
});
