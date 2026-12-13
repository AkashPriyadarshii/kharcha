// Backup-schedule radio wrap invariant — static source scan only. The
// Off/Daily/Weekly/Monthly group must wrap instead of squeezing pillars
// at 320dp, where "Monthly" broke mid-word: row wraps (flexWrap) and
// each chip keeps a minWidth wide enough for the longest label.
// Run: node --test src/utils/backupScheduleWrapInvariants.test.mjs
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const ebs = readFileSync(new URL('../components/EncryptedBackupSheet.tsx', import.meta.url), 'utf8');

function styleBlock(name) {
  const m = ebs.match(new RegExp(`${name}: \\{([^}]*)\\}`));
  return m ? m[1] : null;
}

test('backup schedule: radio group wraps with a label-safe chip minWidth', () => {
  assert.ok(
    ebs.includes('optionWrapStyle={styles.backupScheduleOption}'),
    'backup schedule group must pass optionWrapStyle',
  );
  const group = styleBlock('backupScheduleOptions');
  assert.ok(group, 'backupScheduleOptions style block missing');
  assert.match(group, /flexWrap:\s*'wrap'/, 'backup schedule row must wrap');
  const chip = styleBlock('backupScheduleOption');
  assert.ok(chip, 'backupScheduleOption style block missing');
  const minWidth = chip.match(/minWidth:\s*(\d+)/);
  assert.ok(minWidth && Number(minWidth[1]) >= 72, `chip minWidth must be >= 72 ("Monthly"), got ${chip}`);
});
