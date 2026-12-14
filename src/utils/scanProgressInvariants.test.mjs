// SMS scan-progress invariants (POV4-P12 progress leg): the native SMS
// drain emits throttled onSmsScanProgress events ({examined, saved}) that
// JS surfaces as quiet "Checked N messages..." text while scanning, and
// the Profile scan row gains the Cancel affordance wave 3 left it without.
// Progress is fire-and-forget UI state: the store drainSms signature and
// logic are untouched, and no new Haptics callsites are added.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const moduleKt = R('../../modules/kharcha-engine/android/src/main/java/expo/modules/kharchaengine/KharchaEngineModule.kt');
const engineTs = R('../../modules/kharcha-engine/index.ts');
const insights = R('../../app/(tabs)/insights.tsx');
const onboarding = R('../components/OnboardingModal.tsx');
const pss = R('../components/ProfileSettingsSections.tsx');

function sliceBetween(src, startMarker, endMarker, label) {
  const start = src.indexOf(startMarker);
  assert.ok(start > -1, `${label}: start marker not found: ${startMarker}`);
  const end = src.indexOf(endMarker, start);
  assert.ok(end > start, `${label}: end marker not found after start: ${endMarker}`);
  return src.slice(start, end);
}

const drainSlice = () =>
  sliceBetween(moduleKt, 'AsyncFunction("drainSmsInbox")', 'AsyncFunction("getLatestScanRecord")', 'drainSmsInbox');
const insightsFooterSlice = () =>
  sliceBetween(insights, 'const footer', 'const keyExtractor', 'insights footer');
const onboardingScanningSlice = () =>
  sliceBetween(onboarding, 'styles.scanningRow', '{scanError ? (', 'onboarding scanning row');
const pssScanRowSlice = () =>
  sliceBetween(pss, "highlighted={highlightedRowId === 'scan-30d-sms'}", 'title="Unrecognized messages"', 'PSS scan row');

test('native: Events lists onSmsScanProgress alongside the existing events', () => {
  assert.ok(
    moduleKt.includes('private const val EVENT_SMS_SCAN_PROGRESS = "onSmsScanProgress"'),
    'EVENT_SMS_SCAN_PROGRESS const missing from KharchaEngineModule.kt',
  );
  assert.ok(
    moduleKt.includes('Events(EVENT_CARD_BILL_CHANGED, EVENT_TRANSACTION_CHANGED, EVENT_SMS_SCAN_PROGRESS)'),
    'Events(...) must list EVENT_SMS_SCAN_PROGRESS alongside the existing events',
  );
});

test('native: drain emits throttled progress per chunk flush after the per-row cancel check', () => {
  // K3 chunked the drain: rows accumulate into chunks and flushChunk()
  // (defined before the cursor loop, invoked per chunk) carries the same
  // 250ms-throttled emit. The cancel check stays first per row in the loop.
  const slice = drainSlice();
  const initIdx = slice.indexOf('var lastProgressEmitMs = 0L');
  const flushIdx = slice.indexOf('fun flushChunk()');
  const loopIdx = slice.indexOf('while (c.moveToNext())');
  const cancelIdx = slice.indexOf('if (smsScanCancelRequested) {');
  const examinedIdx = slice.indexOf('examined += 1');
  const guardIdx = slice.indexOf('if (nowMs - lastProgressEmitMs >= 250L) {');
  const emitIdx = slice.indexOf(
    'sendEvent(EVENT_SMS_SCAN_PROGRESS, mapOf("examined" to examined, "saved" to inserted))',
  );
  const flushCallIdx = slice.indexOf('flushChunk()', loopIdx);
  assert.ok(initIdx > -1, 'drain must init lastProgressEmitMs to 0 so the first chunk emits immediately');
  assert.ok(initIdx < loopIdx, 'throttle clock must init before the drain loop');
  assert.ok(cancelIdx > loopIdx, 'cancel check must stay first inside the drain loop (wave 3)');
  assert.ok(examinedIdx > cancelIdx, 'examined must increment after the cancel check');
  assert.ok(flushIdx > initIdx && flushIdx < loopIdx, 'flushChunk must be defined before the drain loop');
  assert.ok(guardIdx > flushIdx, '250ms throttle guard must gate the emit inside flushChunk');
  assert.ok(emitIdx > guardIdx, 'progress sendEvent must sit inside the throttle guard');
  assert.ok(flushCallIdx > examinedIdx, 'flushChunk must be invoked per chunk after rows are examined');
  assert.ok(slice.includes('val nowMs = System.nanoTime() / 1_000_000L'), 'throttle must read the monotonic clock per flush');
  assert.ok(slice.includes('lastProgressEmitMs = nowMs'), 'throttle guard must stamp the last emit time');
});

test('ts wrapper: SmsScanProgressEvent, addListener overload and guarded addSmsScanProgressListener', () => {
  const iface = [
    'export interface SmsScanProgressEvent {',
    '  examined: number;',
    '  saved: number;',
    '}',
  ].join('\n');
  assert.ok(engineTs.replace(/\r\n/g, '\n').includes(iface), 'SmsScanProgressEvent interface missing');
  assert.ok(
    engineTs.includes("(eventName: 'onSmsScanProgress', listener: (event: SmsScanProgressEvent) => void): EventSubscription;"),
    'native addListener typing must include the onSmsScanProgress overload',
  );
  const wrapper = sliceBetween(engineTs, 'addSmsScanProgressListener(', 'async setUnrecognizedStatus', 'addSmsScanProgressListener wrapper');
  assert.ok(
    wrapper.includes("const subscription = Native.addListener('onSmsScanProgress', listener);"),
    'addSmsScanProgressListener must subscribe via Native.addListener(\'onSmsScanProgress\', listener)',
  );
  assert.ok(
    wrapper.includes("if (!Native || typeof Native.addListener !== 'function') return { remove() {} };"),
    'addSmsScanProgressListener must guard stale binaries like addTransactionChangedListener',
  );
});

test('insights: examined state, scanning-gated listener effect with cleanup, reset on scan start', () => {
  assert.ok(
    insights.includes('const [scanProgressExamined, setScanProgressExamined] = useState(0);'),
    'insights must hold the examined count in local state',
  );
  const effect = sliceBetween(insights, 'const [scanProgressExamined', 'const [period', 'insights progress effect');
  assert.ok(effect.includes('if (!scanning) return;'), 'progress subscription must only run while scanning');
  assert.ok(
    effect.includes('const subscription = KharchaEngine.addSmsScanProgressListener((event) => {'),
    'insights must subscribe via KharchaEngine.addSmsScanProgressListener',
  );
  assert.ok(effect.includes('setScanProgressExamined(event.examined);'), 'progress events must set the examined count');
  assert.ok(effect.includes('return () => subscription.remove();'), 'progress effect must unsubscribe on cleanup');
  const handler = sliceBetween(insights, 'const handleScanSms', 'await drainSms()', 'insights handleScanSms');
  assert.ok(handler.includes('setScanProgressExamined(0);'), 'scan start must reset the examined count');
});

test('insights footer: while scanning, quiet Type.meta Checked-N progress text', () => {
  const slice = insightsFooterSlice();
  assert.ok(slice.includes('scanning && scanProgressExamined > 0'), 'footer progress must gate on scanning && count > 0');
  assert.ok(
    slice.includes('`Checked ${scanProgressExamined} messages…`'),
    'footer must render the Checked-N-messages progress copy',
  );
  assert.ok(slice.includes('Type.meta'), 'footer progress must use the quiet Type.meta style');
  assert.ok(slice.includes('scanProgressExamined]'), 'footer memo deps must include scanProgressExamined');
});

test('onboarding: examined state, scanning-gated listener effect with cleanup, progress text in the scanning row', () => {
  assert.ok(
    onboarding.includes('const [scanProgressExamined, setScanProgressExamined] = useState(0);'),
    'onboarding must hold the examined count in local state',
  );
  assert.ok(onboarding.includes('if (!scanning) return;'), 'onboarding progress subscription must only run while scanning');
  assert.ok(
    onboarding.includes('const subscription = KharchaEngine.addSmsScanProgressListener((event) => {'),
    'onboarding must subscribe via KharchaEngine.addSmsScanProgressListener',
  );
  assert.ok(onboarding.includes('setScanProgressExamined(event.examined);'), 'onboarding progress events must set the examined count');
  assert.ok(onboarding.includes('return () => subscription.remove();'), 'onboarding progress effect must unsubscribe on cleanup');
  const handler = sliceBetween(onboarding, 'const handleScan = async', 'const scanStartedAt', 'onboarding handleScan');
  assert.ok(handler.includes('setScanProgressExamined(0);'), 'onboarding scan start must reset the examined count');
  const slice = onboardingScanningSlice();
  assert.ok(slice.includes('scanProgressExamined > 0'), 'onboarding progress must gate on count > 0 inside the scanning row');
  assert.ok(
    slice.includes('`Checked ${scanProgressExamined} messages…`'),
    'onboarding scanning row must render the Checked-N-messages progress copy',
  );
  assert.ok(slice.includes('Type.meta'), 'onboarding progress must use the quiet Type.meta style');
});

test('PSS scan row: while scanning, a Cancel button calls KharchaEngine.cancelSmsScan', () => {
  const slice = pssScanRowSlice();
  assert.ok(slice.includes('scanning ? ('), 'PSS Cancel must be gated on scanning');
  assert.ok(slice.includes('<PressableScale'), 'PSS Cancel must be a PressableScale');
  assert.ok(slice.includes('onPress={() => KharchaEngine.cancelSmsScan()}'), 'PSS Cancel must call KharchaEngine.cancelSmsScan()');
  assert.ok(slice.includes('accessibilityLabel="Cancel SMS scan"'), 'PSS Cancel must carry the Cancel SMS scan label');
  assert.ok(
    slice.indexOf('scanning ? (') < slice.indexOf('KharchaEngine.cancelSmsScan()'),
    'scanning gate must precede the PSS Cancel affordance',
  );
});

test('haptic census: the new progress and PSS-cancel surfaces add no Haptics callsites', () => {
  assert.ok(!pssScanRowSlice().includes('Haptics.'), 'PSS scan-row slice must not add Haptics callsites');
  assert.ok(!insightsFooterSlice().includes('Haptics.'), 'insights footer slice must not add Haptics callsites');
  assert.ok(!onboardingScanningSlice().includes('Haptics.'), 'onboarding scanning slice must not add Haptics callsites');
});
