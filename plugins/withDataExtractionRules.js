const fs = require('fs');
const path = require('path');
const { withAndroidManifest, withDangerousMod } = require('expo/config-plugins');

// Android 12+ (API 31+) governs backup/transfer via data-extraction rules;
// allowBackup=false in app.json only covers older APIs. Kharcha's ledger
// (plaintext SQLite + settings) must never leave the device via cloud
// backup or device-to-device transfer: the encrypted backup file is the
// only sanctioned export. Every domain is excluded in both sections.
const DATA_EXTRACTION_RULES_XML = `<?xml version="1.0" encoding="utf-8"?>
<data-extraction-rules>
  <cloud-backup>
    <exclude domain="root" path="." />
    <exclude domain="file" path="." />
    <exclude domain="database" path="." />
    <exclude domain="sharedpref" path="." />
    <exclude domain="external" path="." />
  </cloud-backup>
  <device-transfer>
    <exclude domain="root" path="." />
    <exclude domain="file" path="." />
    <exclude domain="database" path="." />
    <exclude domain="sharedpref" path="." />
    <exclude domain="external" path="." />
  </device-transfer>
</data-extraction-rules>
`;

// Pure manifest mutation, exported for testing. Expo's parsed manifest
// keeps attributes on the application's `$` object.
function applyDataExtractionRulesToManifest(manifest) {
  const application = manifest.manifest.application?.[0];
  if (!application) {
    throw new Error('withDataExtractionRules: no <application> in AndroidManifest');
  }
  application.$ = application.$ ?? {};
  application.$['android:dataExtractionRules'] = '@xml/data_extraction_rules';
  // Pre-API-31 complement of allowBackup=false (app.json).
  application.$['android:fullBackupContent'] = 'false';
  return manifest;
}

/**
 * Writes res/xml/data_extraction_rules.xml and points the generated
 * AndroidManifest's <application> at it during prebuild (android/ is
 * gitignored; never hand-edit it), so cloud backup and device transfer
 * are both excluded on every Android version.
 */
function withDataExtractionRules(config) {
  config = withAndroidManifest(config, (config) => {
    config.modResults = applyDataExtractionRulesToManifest(config.modResults);
    return config;
  });
  return withDangerousMod(config, [
    'android',
    async (config) => {
      const xmlDir = path.join(
        config.modRequest.projectRoot,
        'android',
        'app',
        'src',
        'main',
        'res',
        'xml'
      );
      fs.mkdirSync(xmlDir, { recursive: true });
      fs.writeFileSync(path.join(xmlDir, 'data_extraction_rules.xml'), DATA_EXTRACTION_RULES_XML);
      return config;
    },
  ]);
}

module.exports = withDataExtractionRules;
module.exports.DATA_EXTRACTION_RULES_XML = DATA_EXTRACTION_RULES_XML;
module.exports.applyDataExtractionRulesToManifest = applyDataExtractionRulesToManifest;
