// Post-import CSV row-fix invariants (P2-2 dead-end fix) — static source
// scans only. A row fixed after the first import must become importable
// through an explicit "Import fixed rows" CTA carrying only the newly
// valid rows (never a full re-import of the fixed source).
// Run: node --test src/utils/csvRowFixImportInvariants.test.mjs
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const pss = readFileSync(new URL('../components/ProfileSettingsSections.tsx', import.meta.url), 'utf8');

test('post-import fix: save handler computes newly valid rows and queues them for import', () => {
  const at = pss.indexOf('const handleSaveCsvRowFix');
  assert.ok(at > -1, 'handleSaveCsvRowFix missing');
  const slice = pss.slice(at, at + 2200);
  assert.ok(slice.includes('newlyValidRowsAfterFix('), 'save handler must diff before/after parses for newly valid rows');
  assert.ok(slice.includes('setCsvPendingFixedRows'), 'save handler must queue fixed rows in pending-import state');
});

test('post-import fix: Import fixed rows CTA imports the queued rows', () => {
  assert.ok(pss.includes('handleImportFixedCsv'), 'Import-fixed handler missing');
  assert.ok(pss.includes('Import fixed rows'), 'Import fixed rows CTA label missing');
  const at = pss.indexOf('const handleImportFixedCsv');
  assert.ok(at > -1, 'handleImportFixedCsv definition missing');
  const slice = pss.slice(at, at + 1600);
  assert.ok(slice.includes('csvPendingFixedRows'), 'handler must import the queued pending rows');
  assert.ok(slice.includes('setCsvPendingFixedRows([])'), 'handler must clear pending rows after import (no double import)');
});

test('post-import fix: dead-end copy is gone', () => {
  assert.equal(pss.includes('not imported automatically'), false, 'dead-end copy "not imported automatically" must be gone');
  assert.equal(pss.includes('does not import automatically'), false, 'dead-end copy "does not import automatically" must be gone');
});
