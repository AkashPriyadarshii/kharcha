// Onboarding permission-priming invariants, node-runnable source scans.
// Step 2 must prime SMS access before any request, carry the restricted-
// settings rescue hint, and label the battery button honestly (it opens
// generic app settings, not a battery screen).
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const onboarding = R('../components/OnboardingModal.tsx');

const SMS_PRIMING =
  'Kharcha reads bank and UPI transaction messages on this device to build your ledger. Nothing is uploaded. Personal messages and OTPs are ignored.';
const BATTERY_HINT =
  'Then set Battery to Unrestricted. On Xiaomi, Oppo, Vivo or Realme, also enable Autostart.';
const LIVE_CAPTURE_OFF =
  'Live capture is off — allow the Messages permission for automatic capture.';

test('onboarding: SMS priming copy is present before SMS rows', () => {
  assert.ok(
    onboarding.includes(SMS_PRIMING),
    'exact SMS priming sentence missing from OnboardingModal.tsx'
  );
  const primingAt = onboarding.indexOf(SMS_PRIMING);
  const smsRowAt = onboarding.indexOf('label="Read messages"');
  assert.ok(primingAt > -1 && smsRowAt > -1, 'priming copy and SMS row must both exist');
  assert.ok(primingAt < smsRowAt, 'priming copy must appear above the SMS rows in step 2');
});

test('onboarding: SMS status is checked via PermissionsAndroid.check for READ_SMS and RECEIVE_SMS', () => {
  assert.ok(
    onboarding.includes('PermissionsAndroid.check(PermissionsAndroid.PERMISSIONS.READ_SMS)'),
    'PermissionsAndroid.check with READ_SMS missing'
  );
  assert.ok(
    onboarding.includes('PermissionsAndroid.check(PermissionsAndroid.PERMISSIONS.RECEIVE_SMS)'),
    'PermissionsAndroid.check with RECEIVE_SMS missing'
  );
});

test('onboarding: Allow requests both SMS permissions via requestMultiple', () => {
  assert.ok(
    onboarding.includes(
      'PermissionsAndroid.requestMultiple([PermissionsAndroid.PERMISSIONS.READ_SMS, PermissionsAndroid.PERMISSIONS.RECEIVE_SMS])'
    ),
    'requestMultiple([READ_SMS, RECEIVE_SMS]) missing'
  );
});

test('onboarding: PermissionsAndroid use is platform-guarded', () => {
  assert.match(onboarding, /Platform\.OS !== 'android'/);
  assert.match(onboarding, /Platform\.OS === 'android'/);
});

test('onboarding: restricted-settings rescue phrase is present', () => {
  assert.ok(
    onboarding.includes('Allow restricted settings'),
    '"Allow restricted settings" rescue hint missing'
  );
});

test('onboarding: battery button opens the native battery-optimization settings', () => {
  assert.ok(onboarding.includes('Open battery settings'), '"Open battery settings" label missing');
  assert.ok(
    onboarding.includes('KharchaEngine.openBatteryOptimizationSettings()'),
    'battery button must call the native ignore-optimizations intent',
  );
});

test('onboarding: battery hint names Unrestricted and Autostart OEM guidance', () => {
  assert.ok(onboarding.includes(BATTERY_HINT), 'exact battery hint missing');
  assert.ok(onboarding.includes('Autostart'), '"Autostart" guidance missing');
});

test('onboarding: scan appends live-capture-off note when RECEIVE_SMS denied', () => {
  assert.ok(onboarding.includes(LIVE_CAPTURE_OFF), 'exact live-capture-off sentence missing');
});
