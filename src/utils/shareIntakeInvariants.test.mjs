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

// Wave C2 C3-live: the LIVE parse bridge. Kotlin exposes
// AsyncFunction("parseOutcomeText") calling the uniffi
// parseCaptureOutcome, capped at the core input cap (16 * 1024 bytes),
// returning a flat map (null payment -> null result, not an error); the
// TS wrapper is optional-method guarded for stale binaries (the
// setHighFrameRate pattern); the route consumes it and never books.
const kotlinModule = R('../../modules/kharcha-engine/android/src/main/java/expo/modules/kharchaengine/KharchaEngineModule.kt');

function kotlinChunk(src, marker, span = 2600) {
  const i = src.indexOf(marker);
  assert.ok(i >= 0, `marker ${marker} missing from Kotlin module`);
  return src.slice(i, i + span);
}

test('C3-live: Kotlin parseOutcomeText calls uniffi parseCaptureOutcome with a 16KB cap', () => {
  const chunk = kotlinChunk(kotlinModule, 'AsyncFunction("parseOutcomeText")');
  assert.match(chunk, /parseCaptureOutcome\(/, 'parseOutcomeText never calls uniffi parseCaptureOutcome');
  assert.match(chunk, /MAX_SHARE_TEXT_BYTES/, 'parseOutcomeText does not apply the byte cap');
  assert.match(kotlinModule, /MAX_SHARE_TEXT_BYTES = 16\s*\*\s*1024|MAX_SHARE_TEXT_BYTES = 16_384|MAX_SHARE_TEXT_BYTES = 16384/, 'byte cap does not mirror the core 16KB cap');
  assert.match(chunk, /return@AsyncFunction null/, 'null payment must return a null result (not an error)');
});

test('C3-live: Kotlin parseOutcomeText returns the flat map incl. secretContext, and never logs text', () => {
  const chunk = kotlinChunk(kotlinModule, 'AsyncFunction("parseOutcomeText")');
  for (const key of ['kind', 'amountPaise', 'merchant', 'isIncome', 'upiRef', 'accountMask', 'confidence', 'reviewReasons', 'infoReasons', 'secretContext', 'evidenceSnippet']) {
    assert.match(chunk, new RegExp(`"${key}" to`), `parseOutcomeText map missing "${key}"`);
  }
  assert.match(chunk, /secret_context/, 'secretContext is not derived from secret_context');
  assert.doesNotMatch(chunk, /Log\./, 'parseOutcomeText must never log shared text');
});

test('C3-live: TS bridge exposes guarded optional parseOutcomeText (stale-binary safe)', () => {
  assert.match(engine, /parseOutcomeText\?:/, 'NativeKharchaEngine has no optional parseOutcomeText');
  assert.match(engine, /typeof Native\.parseOutcomeText !== 'function'/, 'parseOutcomeText wrapper not guarded for stale binaries');
  assert.match(engine, /async parseOutcomeText\(text: string\)/, 'KharchaEngine.parseOutcomeText(text) wrapper missing');
});

test('C3-live: share-intake route uses the live bridge + category suggestion, still confirm-tap only', () => {
  assert.match(route, /KharchaEngine\.parseOutcomeText\(/, 'route does not call KharchaEngine.parseOutcomeText');
  assert.match(route, /suggestFor\(/, 'route does not apply categorySuggestion to the prefill');
  assert.match(route, /look like a payment/, 'route has no honest not-a-payment message');
  assert.doesNotMatch(route, /\.ingestText\s*\(/, 'share-intake calls ingestText (auto-book risk)');
  assert.doesNotMatch(route, /\.addManual\(|addManualBatch\(/, 'share-intake books directly (confirm-tap only)');
});
