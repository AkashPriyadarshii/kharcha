// iOS/web capture gating invariants — static source scans only. The
// native capture engine is Android-only (off-native stubs return false),
// so the Notification Listener and SMS-scan rows must render only on
// Android, with honest copy elsewhere instead of misleading "Off" rows.
// Run: node --test src/utils/capturePlatformInvariants.test.mjs
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const pss = readFileSync(new URL('../components/ProfileSettingsSections.tsx', import.meta.url), 'utf8');

test('capture gating: capture support is derived from Platform.OS === android', () => {
  assert.ok(
    pss.includes("const supportsOnDeviceCapture = Platform.OS === 'android';"),
    'PSS must derive supportsOnDeviceCapture from Platform.OS',
  );
});

test('capture gating: listener and scan rows are gated, honest copy renders off-Android', () => {
  const gated = pss.split('supportsOnDeviceCapture ?').length - 1;
  assert.ok(gated >= 2, `expected >=2 gated blocks (listener + scan), found ${gated}`);
  assert.ok(
    pss.includes('Automatic SMS and notification capture is available on Android only'),
    'off-Android honest copy missing',
  );
  assert.ok(pss.includes('title="Notification Listener"'), 'listener row must remain (Android path)');
  assert.ok(pss.includes("'Scan SMS inbox'") || pss.includes('Scan SMS inbox'), 'scan row must remain (Android path)');
});
