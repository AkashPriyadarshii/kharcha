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
            }`;

// Idempotent string transform, exported for testing.
function applyReleaseSigning(contents) {
  if (contents.includes('KHARCHA_KEYSTORE_PATH')) {
    return contents;
  }
  // 1) Assign the signing config inside the release buildType first,
  //    so the signingConfigs insertion below cannot be matched here.
  let out = contents.replace(/(\n[ \t]*release\s*\{)/, `$1${RELEASE_SIGNING_LINE}`);
  // 2) Declare the release signing config next to the debug one.
  out = out.replace(/signingConfigs\s*\{/, (match) => `${match}${SIGNING_BLOCK}`);
  return out;
}

/**
 * Env-based release signing for the generated Android project.
 * Local builds can still use android/keystore.properties via the committed
 * project; CI (fresh prebuild) uses KHARCHA_KEYSTORE_* env vars. Without the
 * env vars the release buildType stays unsigned, matching the template.
 */
function withReleaseSigning(config) {
  return withAppBuildGradle(config, (config) => {
    config.modResults.contents = applyReleaseSigning(config.modResults.contents);
    return config;
  });
}

module.exports = withReleaseSigning;
module.exports.applyReleaseSigning = applyReleaseSigning;
