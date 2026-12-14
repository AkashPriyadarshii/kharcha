// M1 frame-rate vote invariants (v1.0.7 scout-stack120 sect.3 M1; measure
// gates G1/G2 in v107-scout-measure.md sect.4): static source scans only --
// string presence proves the vote SHIPS, not that the panel switches (G1/G2
// are device-only and stay unverified until a connected run). The Kotlin
// bridge must: pick max refreshRate over supportedModes at the current
// physical resolution, skip under 90Hz, set preferredRefreshRate via
// setAttributes for every mode except off, vote
// REQUESTED_FRAME_RATE_CATEGORY_HIGH only on API>=35 for auto, enable touch
// boost only on API>=35, never call hasArrSupport (API36) unguarded, run on
// the UI thread via activityProvider, and return {target, applied, api35}.
// Run: node --test src/utils/frameRateInvariants.test.mjs
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const kotlin = R('../../modules/kharcha-engine/android/src/main/java/expo/modules/kharchaengine/KharchaEngineModule.kt');
const tsWrapper = R('../../modules/kharcha-engine/index.ts');
const layout = R('../../app/_layout.tsx');

test('M1 Kotlin: setHighFrameRate AsyncFunction dispatched to UI thread via activityProvider', () => {
  assert.match(kotlin, /AsyncFunction\("setHighFrameRate"\) \{ mode: String ->/);
  assert.ok(kotlin.includes('activityProvider'), 'activityProvider access not found');
  assert.ok(kotlin.includes('runOnUiThread'), 'UI-thread dispatch (runOnUiThread) not found');
});

test('M1 Kotlin: target = max refreshRate over supportedModes at current physical resolution, <90Hz skip', () => {
  assert.ok(kotlin.includes('supportedModes'), 'supportedModes not read');
  assert.ok(kotlin.includes('physicalWidth') && kotlin.includes('physicalHeight'), 'current-resolution filter missing');
  assert.ok(kotlin.includes('refreshRate'), 'refreshRate not read');
  assert.match(kotlin, /< 90/, 'under-90Hz skip guard missing');
  assert.ok(kotlin.includes('frResult(target, false'), 'skip path must return applied=false');
});

test('M1 Kotlin: preferredRefreshRate arm via setAttributes for all modes except off', () => {
  assert.ok(kotlin.includes('preferredRefreshRate'), 'preferredRefreshRate not set');
  assert.ok(kotlin.includes('setAttributes'), 'window.setAttributes not used');
  const offIdx = kotlin.indexOf('"off"');
  assert.ok(offIdx > 0, '"off" mode branch not found');
  const offBranch = kotlin.slice(offIdx, offIdx + 400);
  assert.ok(!offBranch.includes('preferredRefreshRate'), '"off" must be a no-op (no preferredRefreshRate in its branch)');
});

test('M1 Kotlin: API>=35 category vote for auto + touch boost, both SDK-guarded', () => {
  assert.ok(kotlin.includes('REQUESTED_FRAME_RATE_CATEGORY_HIGH'), 'HIGH category vote missing');
  assert.ok(kotlin.includes('setRequestedFrameRate'), 'setRequestedFrameRate call missing');
  assert.ok(kotlin.includes('setFrameRateBoostOnTouchEnabled(true)'), 'touch boost not enabled');
  assert.ok(kotlin.includes('Build.VERSION.SDK_INT >= 35'), 'API35 guard missing');
});

test('M1 Kotlin: API30+ display + preferredRefreshRate behind SDK_INT>=30 guard; API<30 returns applied:false with reason', () => {
  const guardIdx = kotlin.indexOf('SDK_INT >= 30');
  assert.ok(guardIdx > -1, 'SDK_INT >= 30 guard missing (minSdk 24; decorView.display and preferredRefreshRate are API30+)');
  const displayIdx = kotlin.indexOf('decorView.display ?:');
  assert.ok(displayIdx > guardIdx, 'decorView.display (API30) must sit behind the API30 guard');
  const prefIdx = kotlin.indexOf('preferredRefreshRate =');
  assert.ok(prefIdx > guardIdx, 'preferredRefreshRate assignment (API30 field) must sit behind the API30 guard');
  const guardSlice = kotlin.slice(guardIdx, guardIdx + 600);
  assert.ok(guardSlice.includes('frResult(0f, false'), 'API<30 path must return applied:false');
  assert.ok(guardSlice.includes('"reason" to'), 'API<30 path must return a reason key');
  assert.ok(guardSlice.includes('api_lt_30'), 'API<30 reason must name api_lt_30');
});

test('M1 Kotlin: hasArrSupport (API36) never called unguarded', () => {
  if (!kotlin.includes('.hasArrSupport()')) return; // not calling it at all is safe
  const guardIdx = kotlin.indexOf('SDK_INT >= 36');
  const callIdx = kotlin.indexOf('.hasArrSupport()');
  assert.ok(guardIdx > -1 && guardIdx < callIdx, 'hasArrSupport must sit behind an SDK_INT >= 36 guard');
});

test('M1 Kotlin: returns {target, applied, api35}; no preferredDisplayModeId (rejected M5)', () => {
  for (const key of ['"target" to', '"applied" to', '"api35" to']) {
    assert.ok(kotlin.includes(key), `result key ${key} missing`);
  }
  assert.ok(!kotlin.includes('preferredDisplayModeId'), 'preferredDisplayModeId must not be used (forces mode switch)');
});

test('M1 TS wrapper: setHighFrameRate(mode) with auto|sticky|off, stale-binary safe', () => {
  assert.match(tsWrapper, /setHighFrameRate\?\?:|setHighFrameRate\(mode/);
  assert.ok(tsWrapper.includes("type FrameRateMode = 'auto' | 'sticky' | 'off'"), 'FrameRateMode union missing');
  assert.ok(tsWrapper.includes('typeof Native.setHighFrameRate'), 'stale-binary typeof guard missing');
});

test('M1 call site: root layout calls setHighFrameRate after mount and re-calls on AppState active', () => {
  assert.ok(layout.includes("setHighFrameRate('auto')"), 'root layout must call setHighFrameRate(\'auto\')');
  assert.match(layout, /AppState\.addEventListener\('change'/);
  assert.ok(layout.includes("'active'"), 'AppState active re-call missing');
});
