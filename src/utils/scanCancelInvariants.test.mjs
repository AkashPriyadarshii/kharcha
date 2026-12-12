// Scan-cancel invariants: a long SMS drain must be cooperatively
// cancellable from JS, a cancel must end the native scan record as
// "cancelled" with ran=false (watermark never advances), and the flag
// must be reset at scan start so a stale cancel cannot kill the next scan.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const moduleKt = R('../../modules/kharcha-engine/android/src/main/java/expo/modules/kharchaengine/KharchaEngineModule.kt');
const engineTs = R('../../modules/kharcha-engine/index.ts');
const insights = R('../../app/(tabs)/insights.tsx');
const onboarding = R('../components/OnboardingModal.tsx');
const checkup = R('../../app/settings-sms-checkup.tsx');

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
const checkupScanSlice = () =>
  sliceBetween(checkup, '>{scanLabel}</Text>', '{scanError ? (', 'checkup scan button');

test('native: volatile cancel flag is a module-level field set by cancelSmsScan', () => {
  const flag = '@Volatile private var smsScanCancelRequested = false';
  assert.ok(moduleKt.includes(flag), 'module must declare the volatile cancel flag');
  assert.ok(
    moduleKt.indexOf(flag) < moduleKt.indexOf('override fun definition'),
    'cancel flag must be a class field declared before definition()',
  );
  assert.ok(moduleKt.includes('Function("cancelSmsScan")'), 'module must register Function("cancelSmsScan")');
  const fnSlice = sliceBetween(moduleKt, 'Function("cancelSmsScan")', 'Function("isNotificationListenerEnabled")', 'cancelSmsScan fn');
  assert.ok(fnSlice.includes('smsScanCancelRequested = true'), 'cancelSmsScan must set the flag true');
});

test('native: flag is reset after the scan-start gate succeeds, before the drain loop', () => {
  const slice = drainSlice();
  const gateIdx = slice.indexOf('val scanId = ScanRecords.tryRecordScanStart(scanDb, sinceMs, System.currentTimeMillis())');
  const resetIdx = slice.indexOf('smsScanCancelRequested = false');
  const loopIdx = slice.indexOf('while (c.moveToNext())');
  assert.ok(gateIdx > -1, 'scan-start gate line must be present');
  assert.ok(resetIdx > gateIdx, 'flag reset must come after tryRecordScanStart succeeds');
  assert.ok(loopIdx > resetIdx, 'flag reset must come before the drain loop');
});

test('native: drain loop checks the flag between rows and ends the record as cancelled with ran=false', () => {
  const slice = drainSlice();
  const loopIdx = slice.indexOf('while (c.moveToNext())');
  const checkIdx = slice.indexOf('if (smsScanCancelRequested) {');
  const cancelledIdx = slice.indexOf(
    'ScanRecords.recordScanEnd(scanDb, scanId, "cancelled", examined, 0L, inserted, 0L, failed)',
  );
  const ranFalseIdx = slice.indexOf(
    'return@AsyncFunction drainResult(inserted, blocked, matchedRuleIds.toList(), false)',
    cancelledIdx,
  );
  assert.ok(checkIdx > loopIdx, 'cancel check must be inside the drain while loop');
  assert.ok(cancelledIdx > checkIdx, 'cancelled recordScanEnd must follow the flag check');
  assert.ok(ranFalseIdx > cancelledIdx, 'cancel path must return drainResult(..., false) so the watermark never advances');
});

test('ts wrapper: cancelSmsScan is exposed with a native-availability guard', () => {
  assert.ok(engineTs.includes('cancelSmsScan(): void;'), 'native interface must declare cancelSmsScan(): void');
  const wrapper = [
    '  cancelSmsScan(): void {',
    "    if (!Native || typeof Native.cancelSmsScan !== 'function') return;",
    '    Native.cancelSmsScan();',
    '  },',
  ].join('\n');
  // index.ts is CRLF on this checkout; normalize before the multi-line match.
  assert.ok(engineTs.replace(/\r\n/g, '\n').includes(wrapper), 'wrapper must guard on Native availability / function presence, then call Native');
});

test('insights footer: while scanning, a Cancel button calls KharchaEngine.cancelSmsScan', () => {
  const slice = insightsFooterSlice();
  assert.ok(slice.includes('onPress={() => KharchaEngine.cancelSmsScan()}'), 'footer Cancel must call KharchaEngine.cancelSmsScan()');
  assert.ok(slice.includes('accessibilityLabel="Cancel SMS scan"'), 'footer Cancel must carry the Cancel SMS scan label');
  assert.ok(slice.indexOf('scanning ? (') > -1, 'footer Cancel must be gated on scanning');
  assert.ok(
    slice.indexOf('scanning ? (') < slice.indexOf('KharchaEngine.cancelSmsScan()'),
    'scanning gate must precede the Cancel affordance',
  );
});

test('onboarding scanning area: Cancel button plus honest duration hint', () => {
  const slice = onboardingScanningSlice();
  assert.ok(slice.includes('onPress={() => KharchaEngine.cancelSmsScan()}'), 'onboarding Cancel must call KharchaEngine.cancelSmsScan()');
  assert.ok(slice.includes('accessibilityLabel="Cancel SMS scan"'), 'onboarding Cancel must carry the Cancel SMS scan label');
  assert.ok(
    slice.includes('This can take a few seconds on a large inbox.'),
    'onboarding scanning area must carry the duration hint copy',
  );
});

test('checkup: while scanning, a Cancel affordance calls KharchaEngine.cancelSmsScan', () => {
  const slice = checkupScanSlice();
  assert.ok(slice.includes('scanning ? ('), 'checkup Cancel must be gated on scanning');
  assert.ok(slice.includes('onPress={() => KharchaEngine.cancelSmsScan()}'), 'checkup Cancel must call KharchaEngine.cancelSmsScan()');
  assert.ok(slice.includes('accessibilityLabel="Cancel SMS scan"'), 'checkup Cancel must carry the Cancel SMS scan label');
});
