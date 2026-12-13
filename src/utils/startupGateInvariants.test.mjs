// Startup gate invariants (v1.6.0 perf Wave 0): the splash gate in
// app/_layout.tsx must never hang forever. Cold relaunch after a
// force-stop during scan left the app on splash indefinitely
// (settingsHydrated gate + synchronous native rule sync on the JS
// thread). Invariants: (1) a timed failsafe opens the gate, (2) a font
// load error still dismisses the native splash before throwing,
// (3) hydrateSettings defers the native rule sync past first frame,
// (4) syncNativeRules never throws into its callers.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('../../', import.meta.url));
const R = (rel) => readFileSync(path.join(root, rel), 'utf8');

const layout = R('app/_layout.tsx');
const store = R('src/store/useKharchaStore.ts');

test('splash gate has a timed failsafe', () => {
  assert.match(layout, /setTimeout\(\(\) => setGateTimedOut\(true\), 3000\)/);
  assert.match(layout, /if \(!settingsHydrated && !gateTimedOut\)/);
  assert.match(layout, /settingsHydrated \|\| gateTimedOut/);
});

test('font error dismisses splash before throwing', () => {
  assert.match(layout, /if \(error\) \{[\s\S]{0,200}hideAsync\(\)/);
});

test('hydrateSettings defers native rule sync past first frames', () => {
  const start = store.indexOf('hydrateSettings: async');
  const end = store.indexOf('hydrate: (() =>', start);
  assert.ok(start > 0 && end > start, 'hydrateSettings region found');
  const region = store.slice(start, end);
  assert.doesNotMatch(region, /(?<!deferAfterFrames\(\(\) => )syncNativeRules\(get\(\)\);/);
  assert.match(region, /deferAfterFrames\(\(\) => syncNativeRules\(get\(\)\)\)/);
  assert.match(store, /function deferAfterFrames[\s\S]{0,600}requestAnimationFrame/);
});

test('syncNativeRules cannot throw into hydration', () => {
  const start = store.indexOf('function syncNativeRules');
  const body = store.slice(start, store.indexOf('setSystemRuleEnabled', start));
  const tryIdx = body.indexOf('try {');
  const callIdx = body.indexOf('KharchaEngine.setNativeRulesJson');
  assert.ok(tryIdx > 0 && callIdx > tryIdx, 'setNativeRulesJson is try-wrapped');
});
