// Capture-event / battery / hibernation / passphrase invariants (POV3-F2,
// POV4-P4/P5/P10) — static source scans only, no device.
// Run: node --test src/utils/captureEventInvariants.test.mjs
//
// Mirrors the existing realtime patterns exactly:
// - events: KharchaCapturePipeline.noteCardBillChanged -> module
//   sendEvent(EVENT_CARD_BILL_CHANGED) -> KharchaEngine.addCardBillChangedListener
//   -> store refreshCardBills(). The transaction path copies that chain and
//   hydrates on realtime inserts only (drain passes isRealtime = false).
// - settings intents: openNotificationListenerSettings (reactContext +
//   FLAG_ACTIVITY_NEW_TASK + resolveActivity guard).
// - unused-app restrictions: androidx.core PackageManagerCompat /
//   IntentCompat (official app-hibernation API). Status ints are the
//   UnusedAppRestrictionsConstants values verified against
//   developer.android.com: 0 ERROR, 1 FEATURE_NOT_AVAILABLE,
//   2 DISABLED (user disabled restrictions = exempt), 3 API_30_BACKPORT,
//   4 API_30, 5 API_31 (enabled). -1 is the JS wrapper's unknown sentinel.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const moduleKt = R('../../modules/kharcha-engine/android/src/main/java/expo/modules/kharchaengine/KharchaEngineModule.kt');
const pipelineKt = R('../../modules/kharcha-engine/android/src/main/java/expo/modules/kharchaengine/KharchaCapturePipeline.kt');
const indexTs = R('../../modules/kharcha-engine/index.ts');
const store = R('../store/useKharchaStore.ts');
const onboarding = R('../components/OnboardingModal.tsx');
const checkup = R('../../app/settings-sms-checkup.tsx');
const encrypted = R('../components/EncryptedBackupSheet.tsx');

const sliceBetween = (src, start, end) => {
  const a = src.indexOf(start);
  const b = src.indexOf(end, a + start.length);
  assert.ok(a > -1 && b > a, `slice markers missing: ${start} .. ${end}`);
  return src.slice(a, b);
};

test('capture events: module declares onTransactionChanged and re-emits the pipeline listener', () => {
  assert.ok(
    moduleKt.includes('private const val EVENT_TRANSACTION_CHANGED = "onTransactionChanged"'),
    'EVENT_TRANSACTION_CHANGED const missing from KharchaEngineModule.kt'
  );
  assert.ok(
    moduleKt.includes('Events(EVENT_CARD_BILL_CHANGED, EVENT_TRANSACTION_CHANGED, EVENT_SMS_SCAN_PROGRESS)'),
    'Events(...) must list EVENT_TRANSACTION_CHANGED and EVENT_SMS_SCAN_PROGRESS alongside EVENT_CARD_BILL_CHANGED'
  );
  assert.ok(
    moduleKt.includes('KharchaCapturePipeline.setOnTransactionChangedListener { revision ->'),
    'module must register setOnTransactionChangedListener in OnCreate like the card-bill listener'
  );
  assert.ok(
    moduleKt.includes('sendEvent(EVENT_TRANSACTION_CHANGED, mapOf("revision" to revision))'),
    'module must sendEvent EVENT_TRANSACTION_CHANGED with the revision payload'
  );
});

test('capture events: pipeline notes realtime inserts only (single call site inside isRealtime after insert)', () => {
  assert.ok(
    pipelineKt.includes('internal fun setOnTransactionChangedListener(listener: ((Long) -> Unit)?)'),
    'pipeline setOnTransactionChangedListener missing (mirror setOnCardBillChangedListener)'
  );
  assert.ok(
    pipelineKt.includes('private fun noteTransactionChanged() {'),
    'pipeline noteTransactionChanged missing (mirror noteCardBillChanged)'
  );
  // Call sites only: the definition line reads `noteTransactionChanged() {`.
  // K3/K4 batch drain added a second site (chunk flush after the batch
  // insert); both sites stay under an isRealtime guard, so drain (false)
  // still never emits.
  const noteCallIdxs = [...pipelineKt.matchAll(/noteTransactionChanged\(\)\r?\n/g)].map((m) => m.index);
  assert.equal(noteCallIdxs.length, 2, 'noteTransactionChanged must have exactly two call sites (single insert + batch chunk flush)');
  for (const idx of noteCallIdxs) {
    assert.ok(
      pipelineKt.slice(Math.max(0, idx - 80), idx).includes('if (isRealtime) {'),
      'every noteTransactionChanged call site must sit under if (isRealtime)',
    );
  }
  const insertSlice = sliceBetween(pipelineKt, 'val id = try {', 'IngestOutcome(row.copy(id = id)');
  assert.ok(
    insertSlice.includes('if (isRealtime) {') && insertSlice.includes('noteTransactionChanged()'),
    'realtime insert block must call noteTransactionChanged() under if (isRealtime) after db.insertTransaction(row)'
  );
  // Drain stays silent: it is the only other ingest caller and passes false.
  assert.ok(
    moduleKt.includes('isRealtime = false'),
    'drain ingest must keep passing isRealtime = false so drain does not emit'
  );
});

test('capture events: index.ts exposes TransactionChangedEvent, listener overload and addTransactionChangedListener wrapper', () => {
  assert.ok(indexTs.includes('export interface TransactionChangedEvent {'), 'TransactionChangedEvent interface missing');
  assert.ok(
    indexTs.includes("eventName: 'onTransactionChanged',"),
    'native addListener typing must include the onTransactionChanged overload'
  );
  const wrapper = sliceBetween(indexTs, 'addTransactionChangedListener(', 'async setUnrecognizedStatus');
  assert.ok(
    wrapper.includes("Native.addListener('onTransactionChanged', listener)"),
    'addTransactionChangedListener must subscribe via Native.addListener(\'onTransactionChanged\', listener)'
  );
  assert.ok(
    wrapper.includes("typeof Native.addListener !== 'function'"),
    'addTransactionChangedListener must guard stale binaries like addCardBillChangedListener'
  );
});

test('capture events: store subscribes to the transaction-changed event and hydrates', () => {
  const at = store.indexOf('addTransactionChangedListener(() => {');
  assert.ok(at > -1, 'store must subscribe via KharchaEngine.addTransactionChangedListener');
  const snippet = store.slice(at, at + 220);
  assert.ok(
    snippet.includes('void useKharchaStore.getState().hydrate({ forceRerun: true });'),
    'transaction-changed subscription must force a post-write re-read'
  );
  assert.ok(
    store.includes('typeof KharchaEngine.addTransactionChangedListener === \'function\''),
    'store subscription must be guarded like the card-bill subscription'
  );
});

test('battery: native openBatteryOptimizationSettings tries ignore-optimizations then app-details fallback', () => {
  const fn = sliceBetween(moduleKt, 'Function("openBatteryOptimizationSettings")', 'Function("openUnusedAppRestrictionsSettings")');
  assert.ok(
    fn.includes('Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS'),
    'battery intent must start from ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS'
  );
  assert.ok(
    fn.includes('Settings.ACTION_APPLICATION_DETAILS_SETTINGS'),
    'battery intent must fall back to ACTION_APPLICATION_DETAILS_SETTINGS'
  );
  assert.ok(fn.includes('appContext.reactContext'), 'battery intent must use appContext.reactContext like openNotificationListenerSettings');
  const idxTs = sliceBetween(indexTs, 'openBatteryOptimizationSettings(): void {', 'async getUnusedAppRestrictionsStatus');
  assert.ok(
    idxTs.includes("typeof Native.openBatteryOptimizationSettings !== 'function'"),
    'index.ts openBatteryOptimizationSettings wrapper must guard native-unavailable/stale binaries'
  );
});

test('battery: onboarding battery button calls the native function and reads "Open battery settings"', () => {
  const at = onboarding.indexOf('label="Battery"');
  assert.ok(at > -1, 'Battery permission row missing');
  const block = onboarding.slice(at, at + 1600);
  assert.ok(
    block.includes('KharchaEngine.openBatteryOptimizationSettings();'),
    'onboarding battery button must call KharchaEngine.openBatteryOptimizationSettings()'
  );
  assert.ok(
    block.includes('accessibilityLabel="Open battery settings"'),
    'battery button accessibilityLabel must be "Open battery settings"'
  );
  assert.ok(
    block.includes('>Open battery settings</Text>'),
    'battery button label text must be "Open battery settings"'
  );
  assert.equal(
    block.includes('Linking.openSettings()'),
    false,
    'battery button must no longer open generic app settings via Linking.openSettings()'
  );
});

test('hibernation: native status + settings functions use PackageManagerCompat / IntentCompat', () => {
  assert.ok(
    moduleKt.includes('AsyncFunction("getUnusedAppRestrictionsStatus")'),
    'module must expose AsyncFunction getUnusedAppRestrictionsStatus'
  );
  assert.ok(
    moduleKt.includes('PackageManagerCompat.getUnusedAppRestrictionsStatus(ctx).get()'),
    'status must come from PackageManagerCompat.getUnusedAppRestrictionsStatus(ctx).get()'
  );
  assert.ok(
    moduleKt.includes('Function("openUnusedAppRestrictionsSettings")'),
    'module must expose Function openUnusedAppRestrictionsSettings'
  );
  assert.ok(
    moduleKt.includes('IntentCompat.createManageUnusedAppRestrictionsIntent(ctx, ctx.packageName)'),
    'settings intent must come from IntentCompat.createManageUnusedAppRestrictionsIntent(ctx, ctx.packageName)'
  );
  const statusWrapper = sliceBetween(indexTs, 'async getUnusedAppRestrictionsStatus', 'openUnusedAppRestrictionsSettings(): void {');
  assert.ok(
    statusWrapper.includes("typeof Native.getUnusedAppRestrictionsStatus !== 'function') return -1;"),
    'index.ts getUnusedAppRestrictionsStatus must return -1 when native is unavailable/stale'
  );
  const openWrapper = sliceBetween(indexTs, 'openUnusedAppRestrictionsSettings(): void {', 'async ingestText');
  assert.ok(
    openWrapper.includes("typeof Native.openUnusedAppRestrictionsSettings !== 'function'"),
    'index.ts openUnusedAppRestrictionsSettings wrapper must guard native-unavailable/stale binaries'
  );
});

test('hibernation: checkup health card renders the exemption row with verified status labels', () => {
  assert.ok(checkup.includes('KharchaEngine.getUnusedAppRestrictionsStatus()'), 'checkup must fetch getUnusedAppRestrictionsStatus()');
  const at = checkup.indexOf('label="Hibernation"');
  assert.ok(at > -1, 'checkup must render a Hibernation health row');
  const block = checkup.slice(at, at + 2200);
  // Verified UnusedAppRestrictionsConstants meanings (developer.android.com):
  // 2 = DISABLED (exempt), 1 = FEATURE_NOT_AVAILABLE, 3/4/5 = enabled/applicable.
  assert.ok(block.includes("'Exempt'"), 'status 2 (DISABLED) must render as Exempt');
  assert.ok(block.includes("'Not applicable'"), 'status 1 (FEATURE_NOT_AVAILABLE) must render as Not applicable');
  assert.ok(block.includes("'Applicable'"), 'statuses 3/4/5 (enabled) must render as Applicable');
  assert.ok(block.includes("'Unknown'"), 'error/unknown statuses must render as Unknown');
  assert.ok(
    block.includes('KharchaEngine.openUnusedAppRestrictionsSettings()'),
    'applicable row must offer openUnusedAppRestrictionsSettings()'
  );
  assert.ok(block.includes('Open unused app settings'), 'applicable row button label missing');
});

test('passphrase floor: export validation requires at least 12 characters, restore path unchanged', () => {
  const exportBranch = sliceBetween(encrypted, 'const handleExport', 'const handlePickFile');
  assert.ok(
    exportBranch.includes('passphrase.length < 12'),
    'handleExport must reject passphrases shorter than 12 chars'
  );
  assert.ok(
    exportBranch.includes("'Use a passphrase of at least 12 characters.'"),
    'handleExport must show the at-least-12-characters error copy'
  );
  const restoreBranch = sliceBetween(encrypted, 'const handleRestore', 'const handleConfirmRestore');
  assert.equal(
    restoreBranch.includes('passphrase.length < 12'),
    false,
    'restore path must not gain the export passphrase floor'
  );
  assert.equal(
    restoreBranch.includes('at least 12 characters'),
    false,
    'restore path must not show the export passphrase-floor copy'
  );
});
