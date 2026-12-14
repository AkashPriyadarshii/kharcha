const { withAndroidManifest } = require('expo/config-plugins');

// expo-notifications' library manifest declares
// ExpoFirebaseMessagingService and its gradle pulls in firebase-messaging.
// Kharcha is local-only: it registers no push token
// (enableRemoteNotifications=false in app.json) and ships no
// google-services.json, so that service can never fire -- it is dead
// weight in the merged manifest that contradicts the no-FCM claim. Add a
// tools:node="remove" entry for it to the generated app manifest so the
// manifest merger drops the library service from the final build.
// (The firebase-messaging library itself stays on the classpath via the
// expo-notifications dependency; removing the service is the manifest
// merge this plugin controls.)
const FIREBASE_MESSAGING_SERVICE =
  'expo.modules.notifications.service.ExpoFirebaseMessagingService';

// Pure manifest mutation, exported for testing. Expo's parsed manifest
// keeps attributes on the application's `$` object.
function applyWithoutFirebaseMessagingServiceToManifest(manifest) {
  const application = manifest.manifest.application?.[0];
  if (!application) {
    throw new Error('withoutFirebaseMessagingService: no <application> in AndroidManifest');
  }
  manifest.manifest.$ = manifest.manifest.$ ?? {};
  manifest.manifest.$['xmlns:tools'] = 'http://schemas.android.com/tools';
  application.$ = application.$ ?? {};
  application.service = application.service ?? [];
  const existing = application.service.find(
    (service) => service.$?.['android:name'] === FIREBASE_MESSAGING_SERVICE,
  );
  if (existing) {
    existing.$ = existing.$ ?? {};
    existing.$['tools:node'] = 'remove';
  } else {
    application.service.push({
      $: {
        'android:name': FIREBASE_MESSAGING_SERVICE,
        'tools:node': 'remove',
      },
    });
  }
  return manifest;
}

/**
 * Removes expo-notifications' ExpoFirebaseMessagingService from the
 * merged manifest during prebuild (android/ is generated; never
 * hand-edit it) via a tools:node="remove" service entry.
 */
function withWithoutFirebaseMessagingService(config) {
  config = withAndroidManifest(config, (config) => {
    config.modResults = applyWithoutFirebaseMessagingServiceToManifest(config.modResults);
    return config;
  });
  return config;
}

module.exports = withWithoutFirebaseMessagingService;
module.exports.FIREBASE_MESSAGING_SERVICE = FIREBASE_MESSAGING_SERVICE;
module.exports.applyWithoutFirebaseMessagingServiceToManifest =
  applyWithoutFirebaseMessagingServiceToManifest;
