// Share-intent routing invariants (device-proven bug 2026-12-14:
// ACTION_SEND reached MainActivity but nothing navigated to
// /share-intake, because the only hook instance lived inside the
// intake screen itself).
//
// Why a single provider: expo-share-intent v9's native Android
// getShareIntent consumes ExpoShareIntentSingleton.intent on first
// read (ExpoShareIntentModule.kt AsyncFunction("getShareIntent") ->
// handleShareIntent -> singleton.intent = null), and the warm
// OnNewIntent path only broadcasts to listeners registered at emit
// time. A second useShareIntent() instance in the screen therefore
// starves for both cold and warm shares. The fix is one
// ShareIntentProvider at the root holding the sole hook instance,
// a root receiver that pushes /share-intake exactly once per intent,
// and the screen reading the same state via useShareIntentContext.
// Static-scan limits: proves wiring/literals exist, not on-device
// delivery (the orchestrator device re-test owns that).
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const layout = R('../../app/_layout.tsx');
const route = R('../../app/share-intake.tsx');

function chunk(src, marker, span = 2200) {
  const i = src.indexOf(marker);
  assert.ok(i >= 0, `marker ${marker} missing`);
  return src.slice(i, i + span);
}

const getReceiver = () => chunk(layout, 'function ShareIntentReceiver');

test('root layout mounts the single ShareIntentProvider around the router tree', () => {
  assert.match(layout, /ShareIntentProvider/, 'ShareIntentProvider missing from root layout');
  const providerOpen = layout.indexOf('<ShareIntentProvider');
  const stackOpen = layout.indexOf('<Stack');
  const stackClose = layout.indexOf('</Stack>');
  const providerClose = layout.indexOf('</ShareIntentProvider>');
  assert.ok(providerOpen >= 0, 'ShareIntentProvider never rendered');
  assert.ok(providerOpen < stackOpen, 'provider must open before <Stack> so screens consume its context');
  assert.ok(stackClose > stackOpen && stackClose < providerClose, 'provider must close after </Stack>');
});

test('exactly one hook instance: provider owns useShareIntent, screen reads context', () => {
  assert.doesNotMatch(layout, /useShareIntent\(\)/, 'root layout instantiates its own useShareIntent (duplicate-instance starvation)');
  assert.match(route, /useShareIntentContext\(\)/, 'share-intake must read the shared provider context');
  assert.doesNotMatch(route, /useShareIntent\(\)/, 'share-intake instantiates its own useShareIntent (duplicate-instance starvation)');
});

test('root receiver pushes /share-intake exactly once per intent and never resets', () => {
  const receiver = getReceiver();
  assert.match(receiver, /hasShareIntent/, 'receiver does not watch hasShareIntent');
  assert.match(receiver, /useRef<[^>]*string[^>]*>\(null\)/, 'receiver has no handled-key ref guard');
  assert.match(receiver, /handledKeyRef\.current === key/, 'receiver does not dedupe by handled key');
  assert.match(receiver, /pathname !== '\/share-intake'/, 'receiver does not guard against pushing while already on share-intake');
  assert.match(receiver, /router\.push\([^)]*'\/share-intake'/, 'receiver does not router.push(/share-intake)');
  assert.doesNotMatch(receiver, /router\.replace\([^)]*share-intake/, 'receiver must push (not replace) so Done/back returns to the prior screen');
  assert.doesNotMatch(receiver, /resetShareIntent\(/, 'receiver must not reset — reset belongs to the screen on consume');
});

test('receiver is queued behind the splash/hydration gate (mounted in RootLayoutNav)', () => {
  assert.match(layout, /if \(!settingsHydrated && !gateTimedOut\)/, 'splash/hydration gate changed');
  const gate = layout.indexOf('if (!settingsHydrated && !gateTimedOut)');
  const nav = layout.indexOf('function RootLayoutNav');
  const receiverAt = layout.indexOf('function ShareIntentReceiver');
  assert.ok(nav > gate, 'RootLayoutNav must be defined after the gate return');
  assert.ok(receiverAt > 0 && receiverAt > gate, 'receiver must live post-gate so it cannot navigate before the gate opens');
  assert.match(layout, /<ShareIntentReceiver \/>/, 'receiver not mounted in the nav tree');
});

test('screen reset semantics preserved: Done resets the shared intent then leaves', () => {
  assert.match(route, /resetShareIntent\(\)/, 'share-intake no longer resets on consume');
  assert.match(route, /router\.canGoBack\(\)/, 'share-intake lost its canGoBack exit path');
});

test('no auto-book path in receiver or layout (confirm-tap only, unchanged)', () => {
  assert.doesNotMatch(layout, /\.ingestText\s*\(/, 'layout calls ingestText (auto-book risk)');
  assert.doesNotMatch(layout, /\.addManual\(|addManualBatch\(/, 'layout books directly (confirm-tap only)');
  assert.doesNotMatch(getReceiver(), /\.ingestText\s*\(|addManual/, 'receiver touches booking APIs');
});
