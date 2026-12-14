// No-FCM-service invariants (v1.0.7 LOW-1): expo-notifications' library
// manifest merges ExpoFirebaseMessagingService (+ firebase-messaging dep)
// into the app even though Kharcha registers no push token and ships no
// google-services.json. The removal plugin must add a tools:node="remove"
// service entry for that FQCN to the generated app manifest (so the
// manifest merger drops the library service), declare xmlns:tools, be
// idempotent, and be registered in app.json. Unit-level: the exported pure
// transform runs on fixture manifests in Expo's parsed shape.
// Run: node --test src/utils/noFirebaseMessagingInvariants.test.mjs
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, existsSync } from 'node:fs';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';

const require = createRequire(import.meta.url);
const pluginUrl = new URL('../../plugins/withoutFirebaseMessagingService.js', import.meta.url);
const pluginPath = fileURLToPath(pluginUrl);
const appJson = JSON.parse(readFileSync(new URL('../../app.json', import.meta.url), 'utf8'));

const FCM_SERVICE = 'expo.modules.notifications.service.ExpoFirebaseMessagingService';

function loadApply() {
  assert.ok(existsSync(pluginPath), 'plugins/withoutFirebaseMessagingService.js missing');
  const plugin = require(pluginPath);
  assert.equal(typeof plugin.applyWithoutFirebaseMessagingServiceToManifest, 'function',
    'plugin must export applyWithoutFirebaseMessagingServiceToManifest');
  return plugin.applyWithoutFirebaseMessagingServiceToManifest;
}

function fixture() {
  return {
    manifest: {
      $: {},
      application: [{
        $: { 'android:name': 'com.akashpriyadarshii.kharcha.KharchaApplication' },
        service: [{ $: { 'android:name': 'com.example.OtherService', 'android:exported': 'false' } }],
      }],
    },
  };
}

const fcmEntries = (manifest) =>
  (manifest.manifest.application[0].service ?? []).filter((s) => s.$?.['android:name'] === FCM_SERVICE);

test('noFCM: plugin is registered in app.json', () => {
  assert.ok(
    appJson.expo.plugins.includes('./plugins/withoutFirebaseMessagingService'),
    'app.json plugins must register ./plugins/withoutFirebaseMessagingService',
  );
});

test('noFCM: transform adds tools:node=remove service entry and declares xmlns:tools', () => {
  const apply = loadApply();
  const out = apply(fixture());
  assert.equal(out.manifest.$['xmlns:tools'], 'http://schemas.android.com/tools',
    'manifest root must declare xmlns:tools');
  const entries = fcmEntries(out);
  assert.equal(entries.length, 1, 'exactly one removal entry for ExpoFirebaseMessagingService');
  assert.equal(entries[0].$['tools:node'], 'remove', 'service entry must carry tools:node="remove"');
  // Unrelated services and application attrs survive untouched.
  const services = out.manifest.application[0].service;
  assert.ok(services.some((s) => s.$?.['android:name'] === 'com.example.OtherService'),
    'unrelated services must be preserved');
  assert.equal(out.manifest.application[0].$['android:name'],
    'com.akashpriyadarshii.kharcha.KharchaApplication');
});

test('noFCM: transform is idempotent and creates the service array when absent', () => {
  const apply = loadApply();
  const bare = { manifest: { $: {}, application: [{ $: {} }] } };
  const once = apply(bare);
  assert.equal(fcmEntries(once).length, 1, 'removal entry added to a service-less application');
  const twice = apply(once);
  assert.equal(fcmEntries(twice).length, 1, 'second application must not duplicate the removal entry');
  assert.equal(fcmEntries(twice)[0].$['tools:node'], 'remove');
});

test('noFCM: transform throws when the manifest has no <application>', () => {
  const apply = loadApply();
  assert.throws(() => apply({ manifest: { $: {}, application: [] } }), /no <application>/);
});
