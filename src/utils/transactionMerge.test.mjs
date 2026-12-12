// Merge-by-id union at hydrate set time: a wholesale set must not clobber
// local mutations made while the native read was in flight. Native rows
// win for ids still present locally; rows deleted during flight drop out
// of the native list; rows added during flight survive, appended in
// local order after the native rows (native order preserved).
import test from 'node:test';
import assert from 'node:assert/strict';
import { mergeHydratedTransactions } from './transactionMerge.ts';

const row = (id, merchant) => ({ id, merchant });

test('unchanged local: native wins', () => {
  const nativeRows = [row(1, 'native-1'), row(2, 'native-2')];
  const localStartIds = new Set([1, 2]);
  const localNowRows = [row(1, 'local-1'), row(2, 'local-2')];
  const merged = mergeHydratedTransactions(nativeRows, localStartIds, localNowRows);
  assert.deepEqual(merged, [row(1, 'native-1'), row(2, 'native-2')]);
});

test('added during flight: preserved appended after native rows, in local order', () => {
  const nativeRows = [row(1, 'native-1'), row(2, 'native-2')];
  const localStartIds = new Set([1, 2]);
  const localNowRows = [row(1, 'local-1'), row(9, 'added-9'), row(2, 'local-2'), row(7, 'added-7')];
  const merged = mergeHydratedTransactions(nativeRows, localStartIds, localNowRows);
  assert.deepEqual(merged, [
    row(1, 'native-1'),
    row(2, 'native-2'),
    row(9, 'added-9'),
    row(7, 'added-7'),
  ]);
});

test('deleted during flight: dropped from native rows', () => {
  const nativeRows = [row(1, 'native-1'), row(2, 'native-2'), row(3, 'native-3')];
  const localStartIds = new Set([1, 2, 3]);
  // id 2 was present at pass start and is gone now.
  const localNowRows = [row(1, 'local-1'), row(3, 'local-3')];
  const merged = mergeHydratedTransactions(nativeRows, localStartIds, localNowRows);
  assert.deepEqual(merged, [row(1, 'native-1'), row(3, 'native-3')]);
});

test('row present in both (started locally, still present): native version, not duplicated', () => {
  const nativeRows = [row(1, 'native-1')];
  const localStartIds = new Set([1]);
  const localNowRows = [row(1, 'local-edited-1')];
  const merged = mergeHydratedTransactions(nativeRows, localStartIds, localNowRows);
  assert.deepEqual(merged, [row(1, 'native-1')]);
});

test('row present in both but not at pass start: native version in native position, not duplicated', () => {
  const nativeRows = [row(5, 'native-5'), row(1, 'native-1')];
  const localStartIds = new Set([1]);
  const localNowRows = [row(1, 'local-1'), row(5, 'local-5')];
  const merged = mergeHydratedTransactions(nativeRows, localStartIds, localNowRows);
  assert.deepEqual(merged, [row(5, 'native-5'), row(1, 'native-1')]);
});

test('native row absent at pass start and absent locally: kept (arrived natively during flight)', () => {
  const nativeRows = [row(1, 'native-1'), row(8, 'native-arrived-8')];
  const localStartIds = new Set([1]);
  const localNowRows = [row(1, 'local-1')];
  const merged = mergeHydratedTransactions(nativeRows, localStartIds, localNowRows);
  assert.deepEqual(merged, [row(1, 'native-1'), row(8, 'native-arrived-8')]);
});

test('empty native + added during flight: local added rows survive', () => {
  const merged = mergeHydratedTransactions([], new Set([1]), [row(1, 'local-1'), row(4, 'added-4')]);
  assert.deepEqual(merged, [row(4, 'added-4')]);
});

test('empty everything: empty result', () => {
  assert.deepEqual(mergeHydratedTransactions([], new Set(), []), []);
});

test('added then deleted during flight (absent from localNow): not resurrected', () => {
  const nativeRows = [row(1, 'native-1')];
  const localStartIds = new Set([1]);
  // id 6 was added and removed again before the set; it is in neither
  // localNowRows nor nativeRows, so nothing to resurrect.
  const localNowRows = [row(1, 'local-1')];
  const merged = mergeHydratedTransactions(nativeRows, localStartIds, localNowRows);
  assert.deepEqual(merged, [row(1, 'native-1')]);
});

test('edited during flight: localNow wins at native position when startRows reference changed', () => {
  const start1 = row(1, 'local-1');
  const start2 = row(2, 'local-2');
  const edited1 = { ...row(1, 'local-edited-1'), amountPaise: 999 };
  // Native order is 2,1; local order is 1,2. The edited row must stay at
  // its native position (index 1), not move to its local position.
  const nativeRows = [row(2, 'native-2'), row(1, 'native-1')];
  const localStartIds = new Set([1, 2]);
  const localStartRows = new Map([[1, start1], [2, start2]]);
  const localNowRows = [edited1, start2];
  const merged = mergeHydratedTransactions(nativeRows, localStartIds, localNowRows, localStartRows);
  assert.deepEqual(merged, [row(2, 'native-2'), edited1]);
  assert.equal(merged[1], edited1, 'edited row must be the localNow object itself');
});

test('untouched during flight (same reference as startRows): native wins', () => {
  const start1 = row(1, 'local-1');
  const start2 = row(2, 'local-2');
  const nativeRows = [row(1, 'native-1'), row(2, 'native-2')];
  const localStartIds = new Set([1, 2]);
  const localStartRows = new Map([[1, start1], [2, start2]]);
  const localNowRows = [start1, start2];
  const merged = mergeHydratedTransactions(nativeRows, localStartIds, localNowRows, localStartRows);
  assert.deepEqual(merged, [row(1, 'native-1'), row(2, 'native-2')]);
});

test('edited row deleted during flight: still dropped (delete rule takes precedence over edit preference)', () => {
  const start1 = row(1, 'local-1');
  const start2 = row(2, 'local-2');
  const start3 = row(3, 'local-3');
  // id 2 was edited during flight and then deleted before the set: a new
  // object was created but it is absent from localNowRows, so the native
  // row must drop out rather than being preferred or resurrected.
  const edited2 = { ...row(2, 'local-edited-2'), amountPaise: 555 };
  void edited2;
  const nativeRows = [row(1, 'native-1'), row(2, 'native-2'), row(3, 'native-3')];
  const localStartIds = new Set([1, 2, 3]);
  const localStartRows = new Map([[1, start1], [2, start2], [3, start3]]);
  const localNowRows = [start1, start3];
  const merged = mergeHydratedTransactions(nativeRows, localStartIds, localNowRows, localStartRows);
  assert.deepEqual(merged, [row(1, 'native-1'), row(3, 'native-3')]);
});

test('startRows omitted: current behavior unchanged (native wins for new-object local rows)', () => {
  const nativeRows = [row(1, 'native-1'), row(2, 'native-2')];
  const localStartIds = new Set([1, 2]);
  const localNowRows = [{ ...row(1, 'local-edited-1'), amountPaise: 999 }, row(2, 'local-2')];
  assert.deepEqual(mergeHydratedTransactions(nativeRows, localStartIds, localNowRows), [row(1, 'native-1'), row(2, 'native-2')]);
  assert.deepEqual(mergeHydratedTransactions(nativeRows, localStartIds, localNowRows, undefined), [row(1, 'native-1'), row(2, 'native-2')]);
});

test('id absent from startRows (added during flight, also in native): native wins', () => {
  const start1 = row(1, 'local-1');
  const nativeRows = [row(5, 'native-5'), row(1, 'native-1')];
  const localStartIds = new Set([1]);
  const localStartRows = new Map([[1, start1]]);
  const localNowRows = [start1, row(5, 'local-5')];
  const merged = mergeHydratedTransactions(nativeRows, localStartIds, localNowRows, localStartRows);
  assert.deepEqual(merged, [row(5, 'native-5'), row(1, 'native-1')]);
});

test('inputs are not mutated (frozen inputs, snapshots unchanged)', () => {
  const nativeRows = Object.freeze([Object.freeze(row(1, 'native-1')), Object.freeze(row(2, 'native-2'))]);
  const localNowRows = Object.freeze([
    Object.freeze(row(1, 'local-1')),
    Object.freeze(row(9, 'added-9')),
  ]);
  const localStartIds = new Set([1, 2]);
  const nativeSnapshot = JSON.stringify(nativeRows);
  const localSnapshot = JSON.stringify(localNowRows);
  const merged = mergeHydratedTransactions(nativeRows, localStartIds, localNowRows);
  // id 2 deleted during flight -> dropped; id 9 added -> appended.
  assert.deepEqual(merged, [row(1, 'native-1'), row(9, 'added-9')]);
  assert.equal(JSON.stringify(nativeRows), nativeSnapshot);
  assert.equal(JSON.stringify(localNowRows), localSnapshot);
  assert.deepEqual([...localStartIds].sort((a, b) => a - b), [1, 2]);
  assert.notEqual(merged, nativeRows, 'result must be a new array, not the native input');
});
