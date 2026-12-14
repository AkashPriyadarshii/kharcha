// Restore-JSON picker parity invariants — static source scans only. The
// plain-JSON restore must offer a document picker like the encrypted
// restore (and CSV import), feeding the SAME preview/confirm guard:
// picking a file only fills restoreText, never restores directly.
// Run: node --test src/utils/restoreJsonPickerInvariants.test.mjs
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, existsSync } from 'node:fs';

const pss = readFileSync(new URL('../components/ProfileSettingsSections.tsx', import.meta.url), 'utf8');
const utilPath = new URL('./backupJsonFileImport.ts', import.meta.url);

test('restore picker: util exists and mirrors the CSV picker contract', () => {
  assert.ok(existsSync(utilPath), 'src/utils/backupJsonFileImport.ts missing');
  const util = readFileSync(utilPath, 'utf8');
  assert.ok(util.includes('export async function pickBackupJsonText'), 'pickBackupJsonText must be exported');
  assert.ok(util.includes('application/json'), 'picker must accept application/json');
});

test('restore picker: PSS wires Choose backup JSON file into restoreText only', () => {
  assert.ok(pss.includes("from '../utils/backupJsonFileImport'"), 'PSS must import the backup picker util');
  assert.ok(pss.includes('handlePickRestoreFile'), 'restore pick handler missing');
  assert.ok(pss.includes('Choose backup JSON file'), 'Choose backup JSON file button missing');
  const at = pss.indexOf('const handlePickRestoreFile');
  assert.ok(at > -1, 'handlePickRestoreFile definition missing');
  const slice = pss.slice(at, at + 900);
  assert.ok(slice.includes('setRestoreText('), 'picker handler must fill restoreText');
  assert.equal(
    slice.includes('restoreFromJson('),
    false,
    'picker handler must not restore directly — the preview/confirm guard decides',
  );
});

test('restore picker: disabled hint covers choosing as well as pasting (a11y + visible)', () => {
  const hint = 'Choose or paste a backup JSON file to enable restore';
  assert.ok(pss.split(hint).length - 1 >= 2, 'hint must appear as accessibilityHint + visible Text');
});
