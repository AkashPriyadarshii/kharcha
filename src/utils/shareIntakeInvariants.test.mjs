// Wave C C3 invariants: share-intent config is text-only, the intake
// route is registered, and the route can never auto-book (no ingestText /
// addManual calls) — booking happens only inside AddExpenseModal's own
// confirm-save. Static-scan limits: proves literals/config exist, not
// on-device delivery (device gate owns that).
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const appJson = R('../../app.json');
const layout = R('../../app/_layout.tsx');
const route = R('../../app/share-intake.tsx');
const addExpense = R('../components/AddExpenseModal.tsx');
const engine = R('../../modules/kharcha-engine/index.ts');

test('C3: expo-share-intent plugin is text/plain ACTION_SEND only, no image/video, iOS off', () => {
  const parsed = JSON.parse(appJson);
  const plugins = parsed.expo.plugins;
  const entry = plugins.find((p) => p === 'expo-share-intent' || (Array.isArray(p) && p[0] === 'expo-share-intent'));
  assert.ok(entry, 'expo-share-intent plugin missing from app.json');
  assert.ok(Array.isArray(entry), 'expo-share-intent must carry explicit options (bare entry uses defaults)');
  const opts = entry[1];
  assert.deepEqual(opts.androidIntentFilters, ['text/plain'], 'intent filters must be text/plain only');
  assert.equal(opts.disableIOS, true, 'iOS share extension must stay off (ACTION_SEND scope)');
  assert.ok(!appJson.includes('image/*') && !appJson.includes('video/*'), 'image/video intent filters present');
});

test('C3: share-intake route registered in root Stack', () => {
  assert.match(layout, /<Stack\.Screen name="share-intake"/, 'share-intake Stack.Screen missing');
});

test('C3: intake route never auto-books (no ingestText/addManual/addManualBatch)', () => {
  assert.doesNotMatch(route, /\.ingestText\s*\(/, 'share-intake calls ingestText (auto-book risk)');
  assert.doesNotMatch(route, /\.addManual\(|addManualBatch\(/, 'share-intake books directly (confirm-tap only)');
  assert.match(route, /useShareIntent/, 'share-intake does not use the share-intent hook');
  assert.match(route, /AddExpenseModal/, 'share-intake does not hand off to AddExpenseModal');
});

test('C3: engine TS bridge exposes guarded optional parseCaptureOutcome', () => {
  assert.match(engine, /parseCaptureOutcome\?:/, 'NativeKharchaEngine has no optional parseCaptureOutcome');
  assert.match(engine, /typeof Native\.parseCaptureOutcome !== 'function'/, 'bridge not guarded for stale binaries');
});

test('C3: AddExpenseModal accepts optional initial prefill', () => {
  assert.match(addExpense, /initial\?:/, 'AddExpenseModal has no optional initial prop');
});
