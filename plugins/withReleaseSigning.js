const { withAppBuildGradle } = require('expo/config-plugins');

const SIGNING_BLOCK = `
        release {
            if (System.getenv("KHARCHA_KEYSTORE_PATH")) {
                storeFile file(System.getenv("KHARCHA_KEYSTORE_PATH"))
                storePassword System.getenv("KHARCHA_KEYSTORE_PASSWORD")
                keyAlias System.getenv("KHARCHA_KEY_ALIAS")
                keyPassword System.getenv("KHARCHA_KEY_PASSWORD")
            }
        }`;

const RELEASE_SIGNING_LINE = `
            if (System.getenv("KHARCHA_KEYSTORE_PATH")) {
                signingConfig signingConfigs.release
            } else {
                // Preserve the template's local behaviour: debug-signed release
                // APKs for local builds without the CI signing environment.
                signingConfig signingConfigs.debug
            }`;

// Idempotent string transform, exported for testing.
function applyReleaseSigning(contents) {
  if (contents.includes('KHARCHA_KEYSTORE_PATH')) {
    return contents;
  }
  let out = contents;
  // 1) Fix the release buildType first (before the signingConfigs block below
  //    adds another `release {`). The Expo template sets
  //    `signingConfig signingConfigs.debug` there; a later assignment in
  //    Groovy wins, so replace that line instead of inserting above it.
  const buildTypesIdx = out.indexOf('buildTypes');
  const releaseMatch =
    buildTypesIdx >= 0 ? /\n[ \t]*release\s*\{/.exec(out.slice(buildTypesIdx)) : null;
  if (releaseMatch) {
    const releaseStart = buildTypesIdx + releaseMatch.index;
    const debugSigningText = 'signingConfig signingConfigs.debug';
    const debugSigningIdx = out.indexOf(debugSigningText, releaseStart);
    if (debugSigningIdx >= 0) {
      out =
        out.slice(0, debugSigningIdx) +
        RELEASE_SIGNING_LINE.trim() +
        out.slice(debugSigningIdx + debugSigningText.length);
    } else {
      const insertAt = releaseStart + releaseMatch[0].length;
      out = out.slice(0, insertAt) + RELEASE_SIGNING_LINE + out.slice(insertAt);
    }
  }
  // 2) Declare the release signing config next to the debug one.
  out = out.replace(/signingConfigs\s*\{/, (match) => `${match}${SIGNING_BLOCK}`);
  return out;
}

/**
 * Env-based release signing for the generated Android project.
 * Local builds can still use android/keystore.properties via the committed
 * project; CI (fresh prebuild) uses KHARCHA_KEYSTORE_* env vars. Without the
 * env vars the release buildType falls back to debug signing (template behaviour).
 */
function withReleaseSigning(config) {
  return withAppBuildGradle(config, (config) => {
    config.modResults.contents = applyReleaseSigning(config.modResults.contents);
    return config;
  });
}

module.exports = withReleaseSigning;
module.exports.applyReleaseSigning = applyReleaseSigning;
