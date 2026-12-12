// Wave-5 progress-surface invariants: the SMS check-up screen and the
// ProfileSettingsSections (PSS) scan row already had a Cancel affordance
// (wave 3/4) but no scan-progress text, while Insights and Onboarding
// (wave 4) surface the throttled onSmsScanProgress drain events as quiet
// "Checked N messages…" text. This suite locks the same wave-4 pattern on
// the two remaining surfaces: local scanProgressExamined state, a
// scanning-gated addSmsScanProgressListener subscription with remove()
// cleanup, a reset at scan start, and Type.meta progress text shown only
// while scanning && count > 0, placed after the existing Cancel button.
// Progress is fire-and-forget UI state: no new Haptics.*Async callsites.
// Baselines measured pre-change on this tree (node count over raw source):
// checkup Haptics. = 0 (no haptics at all); PSS Haptics.\w+Async = 26
// (also budget-locked by hapticTaxonomy.test.mjs — profile+sections <= 28).
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const checkup = R('../../app/settings-sms-checkup.tsx');
const pss = R('../components/ProfileSettingsSections.tsx');

function sliceBetween(src, startMarker, endMarker, label) {
  const start = src.indexOf(startMarker);
  assert.ok(start > -1, `${label}: start marker not found: ${startMarker}`);
  const end = src.indexOf(endMarker, start);
  assert.ok(end > start, `${label}: end marker not found after start: ${endMarker}`);
  return src.slice(start, end);
}

const CHECKUP_EFFECT_BASELINE_HAPTICS = 0; // `Haptics.` occurrences in settings-sms-checkup.tsx
const PSS_BASELINE_HAPTIC_ASYNC = 26; // `Haptics.\w+Async` occurrences in ProfileSettingsSections.tsx

const checkupScanningSlice = () =>
  sliceBetween(checkup, 'Cancel scan', '{scanError ? (', 'checkup scanning area');
const pssScanRowSlice = () =>
  sliceBetween(pss, "highlighted={highlightedRowId === 'scan-30d-sms'}", 'title="Unrecognized messages"', 'PSS scan row');

function assertProgressEffect(src, fromMarker, toMarker, label) {
  assert.ok(
    src.includes('const [scanProgressExamined, setScanProgressExamined] = useState(0);'),
    `${label} must hold the examined count in local state`,
  );
  const effect = sliceBetween(src, fromMarker, toMarker, `${label} progress effect`);
  assert.ok(effect.includes('if (!scanning) return;'), `${label} progress subscription must only run while scanning`);
  assert.ok(
    effect.includes('const subscription = KharchaEngine.addSmsScanProgressListener((event) => {'),
    `${label} must subscribe via KharchaEngine.addSmsScanProgressListener`,
  );
  assert.ok(effect.includes('setScanProgressExamined(event.examined);'), `${label} progress events must set the examined count`);
  assert.ok(effect.includes('return () => subscription.remove();'), `${label} progress effect must unsubscribe on cleanup`);
  assert.ok(effect.includes('}, [scanning]);'), `${label} progress effect must depend on scanning`);
}

function assertResetOnScanStart(src, handlerMarker, label) {
  const handler = sliceBetween(src, handlerMarker, 'await drainSms()', `${label} scan-start handler`);
  assert.ok(handler.includes('setScanning(true);'), `${label} scan start must set scanning`);
  assert.ok(handler.includes('setScanProgressExamined(0);'), `${label} scan start must reset the examined count`);
  assert.ok(
    handler.indexOf('setScanning(true);') < handler.indexOf('setScanProgressExamined(0);'),
    `${label} reset must follow setScanning(true) at scan start`,
  );
}

function assertProgressText(slice, label) {
  assert.ok(slice.includes('scanning && scanProgressExamined > 0'), `${label} progress must gate on scanning && count > 0`);
  assert.ok(
    slice.includes('`Checked ${scanProgressExamined} messages…`'),
    `${label} must render the Checked-N-messages progress copy`,
  );
  assert.ok(slice.includes('Type.meta'), `${label} progress must use the quiet Type.meta style`);
  assert.ok(
    slice.indexOf('Cancel scan') < slice.indexOf('scanning && scanProgressExamined > 0'),
    `${label} progress must sit after the existing Cancel button`,
  );
}

test('checkup: examined state, scanning-gated listener effect with cleanup, reset on scan start', () => {
  assertProgressEffect(checkup, 'const [scanProgressExamined', 'const loadInFlight', 'checkup');
  assertResetOnScanStart(checkup, 'const onScanAgain', 'checkup');
});

test('checkup scanning area: while scanning, quiet Type.meta Checked-N progress text after Cancel', () => {
  assertProgressText(checkupScanningSlice(), 'checkup');
});

test('PSS: examined state, scanning-gated listener effect with cleanup, reset on scan start', () => {
  assertProgressEffect(pss, 'const [scanProgressExamined', 'const [showRestore', 'PSS');
  assertResetOnScanStart(pss, 'const runSmsScan', 'PSS');
});

test('PSS scan row: while scanning, quiet Type.meta Checked-N progress text after Cancel', () => {
  assertProgressText(pssScanRowSlice(), 'PSS scan row');
});

test('haptic census: progress surfaces add no Haptics callsites (checkup baseline 0, PSS baseline 26 Async)', () => {
  assert.strictEqual(
    (checkup.match(/Haptics\./g) || []).length,
    CHECKUP_EFFECT_BASELINE_HAPTICS,
    'checkup must not add Haptics callsites',
  );
  assert.strictEqual(
    (pss.match(/Haptics\.\w+Async/g) || []).length,
    PSS_BASELINE_HAPTIC_ASYNC,
    'PSS must not add Haptics.*Async callsites',
  );
  assert.ok(!pssScanRowSlice().includes('Haptics.'), 'PSS scan-row slice must not add Haptics callsites');
  assert.ok(!checkupScanningSlice().includes('Haptics.'), 'checkup scanning slice must not add Haptics callsites');
});
