// Hydrate-refresh invariants in useKharchaStore: joins during a flight must
// rerun (no stale-snapshot dedupe), a failed load keeps prior state, and
// drainSms only advances the SMS watermark after a successful refresh.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const store = R('../store/useKharchaStore.ts');

function drainSmsSlice(src) {
  const start = src.indexOf('drainSms: async');
  assert.ok(start > 0, 'drainSms not found');
  const end = src.indexOf('exportJsonBackup', start);
  assert.ok(end > start, 'exportJsonBackup not found after drainSms');
  return src.slice(start, end);
}

test('store imports createHydrateCoordinator from ../utils/hydrateCoordinator', () => {
  assert.match(
    store,
    /import\s*\{\s*createHydrateCoordinator\s*\}\s*from\s*'\.\.\/utils\/hydrateCoordinator'/,
  );
});

test('hydrate dispatches through coordinator.run(opts)', () => {
  assert.match(store, /return\s*\(opts[^)]*\)\s*=>\s*coordinator\.run\(opts\)/);
});

test('old hydratePromise dedupe is gone', () => {
  assert.ok(
    !store.includes('if (hydratePromise) return hydratePromise'),
    'stale-snapshot dedupe must be gone',
  );
  assert.ok(!store.includes('hydratePromise'), 'hydratePromise declaration must be deleted');
});

test('hydrate load catch keeps prior state (no slice resets)', () => {
  const loadStart = store.indexOf('const loadOnce');
  assert.ok(loadStart > 0, 'loadOnce closure not found');
  const loadEnd = store.indexOf('createHydrateCoordinator(loadOnce)', loadStart);
  assert.ok(loadEnd > loadStart, 'coordinator creation not found after loadOnce');
  const loadRegion = store.slice(loadStart, loadEnd);
  const catchStart = loadRegion.indexOf('} catch (err) {');
  assert.ok(catchStart > 0, 'hydrate load catch block not found');
  const catchRegion = loadRegion.slice(catchStart);
  for (const reset of ['transactions: []', 'recurring: []', 'cardBills: []', 'balanceDiscrepancies: []']) {
    assert.ok(!catchRegion.includes(reset), `catch must not reset ${reset}`);
  }
  assert.match(catchRegion, /\bhydrated:\s*true\b/, 'catch must still mark hydrated');
  assert.match(catchRegion, /\berrorMsg\b/, 'catch must record the error');
  assert.match(catchRegion, /\breturn false\b/, 'catch must resolve false');
});

test('drainSms refreshes before advancing the watermark, gated on refreshed && result.ran', () => {
  const slice = drainSmsSlice(store);
  const hydrateIdx = slice.indexOf('await get().hydrate({ forceRerun: true })');
  assert.ok(hydrateIdx > -1, 'drainSms must await a forced hydrate()');
  const watermarkIdx = slice.indexOf('lastSmsSyncMs: nowMs');
  assert.ok(watermarkIdx > -1, 'drainSms must advance the watermark somewhere');
  assert.ok(
    hydrateIdx < watermarkIdx,
    'await get().hydrate() must appear before any lastSmsSyncMs: nowMs assignment',
  );
  const gateIdx = slice.indexOf('refreshed && result.ran');
  assert.ok(gateIdx > -1, 'watermark must be gated by refreshed && result.ran');
  assert.ok(gateIdx < watermarkIdx, 'refreshed gate must precede the watermark assignment');
  const refreshIdx = slice.indexOf('await get().refreshCardBills()');
  assert.ok(refreshIdx > hydrateIdx, 'count==0 branch must refresh card bills after the hydrate branch');
  assert.match(
    slice.slice(refreshIdx),
    /if \(result\.ran\)/,
    'count==0 branch must still gate the watermark on result.ran',
  );
});
