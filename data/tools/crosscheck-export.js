#!/usr/bin/env node
// Reverse M5 interop proof: the JS oracle must restore the Kotlin-produced
// backup JSON to exactly the settings the JS fixture originally produced.
//
// How to run:
//   1. build the oracle: cd /root/kharcha && ./node_modules/.bin/tsc \
//        src/utils/storeHelpers.ts --ignoreConfig --outDir $JS_ORACLE \
//        --module commonjs --target es2020 --esModuleInterop --skipLibCheck \
//        --noEmitOnError false --moduleResolution node
//   2. run the Kotlin writer: ./gradlew :data:testDebugUnitTest \
//        --tests 'io.kharcha.data.BackupExportInteropTest'
//   3. node data/tools/crosscheck-export.js   (exit 0 = every section PASS)
//
//  1. restore-compare: extractBackupSettingsPatch() on the original JS
//     plaintext vs on the Kotlin export, section by section.
//  2. wire-compare: the raw payload sections must be identical (same keys,
//     same insertion order, same values) to the JS JSON.stringify output.
//     `exportedAt` (test clock) and `customCategories` (the fixture generator
//     passed a partial 4-key literal; real persisted CategoryEntry rows carry
//     system/hidden) are excluded there and covered by (1) instead.
'use strict';
const fs = require('fs');
const path = require('path');
// Transpiled JS oracle (see the header note): point JS_ORACLE at the tsc output
// of /root/kharcha's src/utils. Default matches this machine's scratch build.
const ORACLE = process.env.JS_ORACLE || '/tmp/opencode/jsoracle';
const h = require(path.join(ORACLE, 'src/utils/storeHelpers.js'));

const REPO = path.resolve(__dirname, '..', '..');
const FIXTURE = path.join(REPO, 'data/src/test/resources/backup-fixture-rich.json');
const EXPORT = path.join(REPO, 'data/build/interop/kotlin-export.json');

const fixture = JSON.parse(fs.readFileSync(FIXTURE, 'utf8'));
const original = JSON.parse(fixture.plaintext);
const exportedText = fs.readFileSync(EXPORT, 'utf8');
const exported = JSON.parse(exportedText);

// Sentinel current: disagrees everywhere, so a fallback instead of a restored
// value shows up as a mismatch.
const current = {
  monthlyLimitPaise: 1,
  categoryLimitsPaise: { Sentinel: 1 },
  themeMode: 'light',
  stealth: false,
  hapticsEnabled: true,
};
const fromOriginal = h.extractBackupSettingsPatch(original, current);
const fromExport = h.extractBackupSettingsPatch(exported, current);

let failures = 0;
function report(ok, name, detail) {
  if (!ok) failures += 1;
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${ok || !detail ? '' : `  <- ${detail}`}`);
}
function same(x, y) {
  return JSON.stringify(x) === JSON.stringify(y);
}
function short(v) {
  const s = JSON.stringify(v);
  return s === undefined ? 'undefined' : s.length > 160 ? `${s.slice(0, 160)}...` : s;
}

console.log('== restore-compare: extractBackupSettingsPatch(original) vs (kotlin export) ==');
const restoreSections = [
  'monthlyLimitPaise', 'categoryLimitsPaise', 'themeMode', 'stealth', 'hapticsEnabled',
  'numberFormat', 'dateFormat', 'merchantCategories', 'customCategories', 'hiddenCategoryIds',
  'profileName', 'lockTimeoutMs', 'homeBannerDismissedForPeriod', 'trackedBills', 'goals',
  'challenges', 'budgets', 'accounts', 'consciencePrefs', 'insightDismissals', 'rules',
  'homeSectionOrder', 'homeHiddenSections',
];
for (const section of restoreSections) {
  const x = fromOriginal[section];
  const y = fromExport[section];
  report(same(x, y), section, `expected ${short(x)} got ${short(y)}`);
}

console.log('\n== wire-compare: raw payload section bytes (JSON.stringify) ==');
const wireSections = [
  'version', 'monthlyLimitPaise', 'categoryLimitsPaise', 'themeMode', 'stealth', 'hapticsEnabled',
  'merchantCategories', 'hiddenCategoryIds', 'profileName', 'lockTimeoutMs',
  'homeBannerDismissedForPeriod', 'trackedBills', 'goals', 'challenges', 'budgets', 'accounts',
  'consciencePrefs', 'insightDismissals', 'rules', 'homeSectionOrder', 'homeHiddenSections',
  'numberFormat', 'dateFormat', 'transactions',
];
for (const section of wireSections) {
  report(same(original[section], exported[section]), section, `expected ${short(original[section])} got ${short(exported[section])}`);
}

console.log('\n== raw text checks ==');
report(exportedText.includes('"merchant":"Café ₹ — “chai”"'), 'raw UTF-8 merchant (no \\u escapes)');
report(exportedText.includes('"note":"emoji 🔐 ünïcode"'), 'raw UTF-8 note + emoji (no surrogate escapes)');
report(!/\\u[0-9a-f]{4}/i.test(exportedText), 'no \\u escapes anywhere in the export');
report(Object.keys(exported).join(',') === Object.keys(original).join(','), 'top-level key order');

console.log(`\n${failures === 0 ? 'ALL SECTIONS PASS' : `${failures} SECTION(S) FAILED`}`);
process.exit(failures === 0 ? 0 : 1);
