// Wave-3/6 audit residuals: (1) edits to pre-existing rows made during a
// hydrate flight must not be clobbered by the native snapshot — the store
// captures the pass-start rows (by reference) before the native read and
// passes them to mergeHydratedTransactions, which prefers the localNow
// version only for rows whose reference changed during flight. (2) The
// Pulse aggregation loop must mirror countedSpendPaise's guard order:
// nullish recording first, then typeof-object + income/deleted checks,
// and only then any t.category read — so a hostile category getter on an
// income/deleted or non-object row is never invoked before the guards
// have already excluded the row.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const store = R('../store/useKharchaStore.ts');
const mergeUtil = R('./transactionMerge.ts');
const home = R('../../app/(tabs)/index.tsx');

function sliceBetween(src, startMarker, endMarker, label) {
  const start = src.indexOf(startMarker);
  assert.ok(start > -1, `${label}: start marker not found: ${startMarker}`);
  const end = src.indexOf(endMarker, start);
  assert.ok(end > start, `${label}: end marker not found after start: ${endMarker}`);
  return src.slice(start, end);
}

test('loadOnce captures localStartRows before getTransactions and passes it to the merge before learned categories', () => {
  const region = sliceBetween(store, 'const loadOnce', 'createHydrateCoordinator(loadOnce)', 'loadOnce');
  const captureIdx = region.indexOf('const localStartRows = new Map(get().transactions.map((t) => [t.id, t]));');
  const readIdx = region.indexOf('await KharchaEngine.getTransactions()');
  const mergeIdx = region.indexOf('mergeHydratedTransactions(unique, localStartIds, get().transactions, localStartRows)');
  const learnedIdx = region.indexOf('applyLearnedCategories(merged');
  assert.ok(captureIdx > -1, 'loadOnce must capture localStartRows = new Map(get().transactions.map((t) => [t.id, t]))');
  assert.ok(readIdx > -1, 'loadOnce must await KharchaEngine.getTransactions()');
  assert.ok(mergeIdx > -1, 'loadOnce must pass localStartRows into mergeHydratedTransactions');
  assert.ok(captureIdx < readIdx, 'localStartRows must be captured BEFORE getTransactions()');
  assert.ok(readIdx < mergeIdx, 'merge must run after the native read');
  assert.ok(learnedIdx > mergeIdx, 'applyLearnedCategories must still run on the merged rows');
});

test('transactionMerge signature gains the optional localStartRows param', () => {
  assert.ok(
    mergeUtil.includes('localStartRows?: ReadonlyMap<number, T>'),
    'mergeHydratedTransactions must accept localStartRows?: ReadonlyMap<number, T>',
  );
});

test('Pulse aggregation guard order: nullish recording, then object + income/deleted guards, before any category read', () => {
  const agg = sliceBetween(home, 'const spendBuckets', 'let totalRemainingPaise', 'Pulse aggregation');
  const nullishIdx = agg.indexOf('if (t == null)');
  const legacyIdx = agg.indexOf('legacyThrowTx = t');
  const objectGuardIdx = agg.indexOf("if (typeof t !== 'object') continue;");
  const incomeGuardIdx = agg.indexOf('if (t.isIncome || t.isDeleted) continue;');
  const categoryIdx = agg.indexOf("typeof t.category === 'string'");
  assert.ok(nullishIdx > -1, 'aggregation must keep the nullish (legacyThrowTx) check first');
  assert.ok(legacyIdx > nullishIdx, 'legacyThrowTx recording must stay inside the nullish branch');
  assert.ok(objectGuardIdx > -1, 'aggregation must guard typeof t !== object before reading category');
  assert.ok(incomeGuardIdx > -1, 'aggregation must guard t.isIncome || t.isDeleted before reading category');
  assert.ok(categoryIdx > -1, 'aggregation must read t.category for the buckets');
  assert.ok(objectGuardIdx < categoryIdx, 'typeof-object guard must precede the first t.category read');
  assert.ok(incomeGuardIdx < categoryIdx, 'income/deleted guard must precede the first t.category read');
  assert.ok(legacyIdx < objectGuardIdx, 'nullish recording must stay first, before the object guard');
  // Category coercion for the buckets is preserved verbatim (non-string -> '').
  assert.ok(
    agg.includes("const fallbackCat = typeof t.category === 'string' ? t.category.trim() : '';"),
    'fallbackCat coercion line must be preserved verbatim',
  );
});
