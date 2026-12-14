// Android data-extraction-rules invariants — static source scans only.
// The plugin must exclude cloud backup AND device transfer for every
// domain, wire android:dataExtractionRules in the generated manifest, and
// be registered in app.json (android/ is generated; never hand-edited).
// Run: node --test src/utils/dataExtractionRulesInvariants.test.mjs
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, existsSync } from 'node:fs';

const pluginPath = new URL('../../plugins/withDataExtractionRules.js', import.meta.url);
const appJson = JSON.parse(readFileSync(new URL('../../app.json', import.meta.url), 'utf8'));
const plugin = existsSync(pluginPath) ? readFileSync(pluginPath, 'utf8') : '';

const DOMAINS = ['root', 'file', 'database', 'sharedpref', 'external'];

function sectionXml(name) {
  const start = plugin.indexOf(`<${name}>`);
  const end = plugin.indexOf(`</${name}>`, start);
  assert.ok(start > -1 && end > start, `<${name}> section missing from plugin XML`);
  return plugin.slice(start, end);
}

test('dataExtractionRules: plugin is registered in app.json and allowBackup stays false', () => {
  assert.ok(
    appJson.expo.plugins.includes('./plugins/withDataExtractionRules'),
    'app.json plugins must register ./plugins/withDataExtractionRules',
  );
  assert.equal(appJson.expo.android.allowBackup, false, 'allowBackup must stay false for pre-API-31');
});

test('dataExtractionRules: plugin file exists and writes res/xml/data_extraction_rules.xml', () => {
  assert.ok(existsSync(pluginPath), 'plugins/withDataExtractionRules.js missing');
  assert.ok(plugin.includes('data_extraction_rules.xml'), 'plugin must write data_extraction_rules.xml');
  assert.ok(plugin.includes("'res'") && plugin.includes("'xml'"), 'plugin must target android res/xml');
});

test('dataExtractionRules: cloud-backup and device-transfer both exclude every domain', () => {
  for (const section of ['cloud-backup', 'device-transfer']) {
    const xml = sectionXml(section);
    for (const domain of DOMAINS) {
      assert.ok(
        xml.includes(`domain="${domain}"`),
        `<${section}> must exclude domain="${domain}"`,
      );
    }
    assert.ok(xml.includes('<exclude'), `<${section}> must use <exclude> entries`);
  }
});

test('dataExtractionRules: manifest wiring sets android:dataExtractionRules', () => {
  assert.ok(
    plugin.includes('android:dataExtractionRules') && plugin.includes('@xml/data_extraction_rules'),
    'plugin must set android:dataExtractionRules="@xml/data_extraction_rules"',
  );
});
