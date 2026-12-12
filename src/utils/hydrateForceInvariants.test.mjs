// Hydrate force/merge invariants in useKharchaStore: only post-write
// callers (SMS drain with saved rows, backup restore) force a rerun;
// boot / Home mount / AppState-foreground stay plain so boot does not pay
// a second full read. The loadOnce set merges by id so local mutations
// made during the native read are not clobbered.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const store = R('../store/useKharchaStore.ts');
const layout = R('../../app/_layout.tsx');
const home = R('../../app/(tabs)/index.tsx');

function sliceBetween(src, startMarker, endMarker, label) {
  const start = src.indexOf(startMarker);
  assert.ok(start > -1, `${label}: start marker not found: ${startMarker}`);
  const end = src.indexOf(endMarker, start);
  assert.ok(end > start, `${label}: end marker not found after start: ${endMarker}`);
  return src.slice(start, end);
}

test('interface: hydrate accepts optional forceRerun opts', () => {
  assert.match(
    store,
    /hydrate:\s*\(opts\?:\s*\{\s*forceRerun\?:\s*boolean\s*\}\)\s*=>\s*Promise<boolean>/,
    'KharchaState.hydrate must be (opts?: { forceRerun?: boolean }) => Promise<boolean>',
  );
});

test('impl: hydrate dispatches opts through to coordinator.run(opts)', () => {
  const impl = sliceBetween(store, 'hydrate: (() => {', 'refreshCardBills:', 'hydrate impl');
  assert.ok(
    impl.includes('coordinator.run(opts)'),
    'hydrate implementation must forward opts via coordinator.run(opts)',
  );
});

test('drainSms (count > 0) calls hydrate({ forceRerun: true })', () => {
  const slice = sliceBetween(store, 'drainSms: async', 'exportJsonBackup', 'drainSms');
  assert.ok(
    slice.includes('get().hydrate({ forceRerun: true })'),
    'drainSms must call get().hydrate({ forceRerun: true }) after a saving drain',
  );
});

test('restoreFromJson calls hydrate({ forceRerun: true }) after replacing transactions', () => {
  const slice = sliceBetween(store, 'restoreFromJson: async', 'wipeAllData:', 'restoreFromJson');
  const replaceIdx = slice.indexOf('replaceTransactions(validTxs)');
  assert.ok(replaceIdx > -1, 'restoreFromJson must replaceTransactions first');
  const hydrateIdx = slice.indexOf('get().hydrate({ forceRerun: true })');
  assert.ok(hydrateIdx > -1, 'restoreFromJson must call get().hydrate({ forceRerun: true })');
  assert.ok(hydrateIdx > replaceIdx, 'forced hydrate must follow replaceTransactions');
});

test('no other get().hydrate() call site in the store stays plain', () => {
  assert.ok(
    !store.includes('get().hydrate()'),
    'every get().hydrate() post-write call site must pass { forceRerun: true }',
  );
});

test('boot layout stays plain: no forceRerun in app/_layout.tsx', () => {
  assert.ok(!layout.includes('forceRerun'), 'boot hydrate in _layout must stay plain hydrate()');
  assert.ok(
    layout.includes('useKharchaStore.getState().hydrate()'),
    'boot hydrate in _layout must remain a plain hydrate() call',
  );
});

test('Home mount/AppState stays plain: no forceRerun in app/(tabs)/index.tsx', () => {
  assert.ok(!home.includes('forceRerun'), 'Home mount/AppState hydrate must stay plain hydrate()');
  assert.ok(home.includes('hydrate();'), 'Home mount/AppState must keep calling plain hydrate()');
});

test('loadOnce captures local start ids before the native read', () => {
  const region = sliceBetween(store, 'const loadOnce', 'createHydrateCoordinator(loadOnce)', 'loadOnce');
  const captureIdx = region.indexOf('localStartIds');
  const readIdx = region.indexOf('await KharchaEngine.getTransactions()');
  assert.ok(captureIdx > -1, 'loadOnce must capture localStartIds');
  assert.ok(readIdx > -1, 'loadOnce must await KharchaEngine.getTransactions()');
  assert.ok(captureIdx < readIdx, 'localStartIds must be captured BEFORE getTransactions()');
  assert.match(
    region,
    /new Set\(get\(\)\.transactions\.map\(\(t\)\s*=>\s*t\.id\)\)/,
    'localStartIds must snapshot get().transactions ids',
  );
});

test('loadOnce set merges via mergeHydratedTransactions before learned categories', () => {
  assert.match(
    store,
    /import\s*\{\s*mergeHydratedTransactions\s*\}\s*from\s*'\.\.\/utils\/transactionMerge'/,
    'store must import mergeHydratedTransactions from ../utils/transactionMerge',
  );
  const region = sliceBetween(store, 'const loadOnce', 'createHydrateCoordinator(loadOnce)', 'loadOnce');
  const mergeIdx = region.indexOf('mergeHydratedTransactions(unique, localStartIds, get().transactions, localStartRows)');
  assert.ok(mergeIdx > -1, 'loadOnce must merge with mergeHydratedTransactions(unique, localStartIds, get().transactions, localStartRows)');
  const learnedIdx = region.indexOf('applyLearnedCategories(merged');
  assert.ok(learnedIdx > mergeIdx, 'applyLearnedCategories must run on the merged rows');
  assert.match(
    region,
    /transactions:\s*withLearned/,
    'loadOnce set must store the merged+learned rows as transactions',
  );
});
