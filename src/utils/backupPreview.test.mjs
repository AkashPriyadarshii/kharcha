import test from 'node:test';
import assert from 'node:assert/strict';
import { summarizeBackupJson } from './backupPreview.ts';

test('valid backup reports transaction count', () => {
  const raw = JSON.stringify({ transactions: [{ id: 1 }, { id: 2 }, { id: 3 }] });
  assert.deepEqual(summarizeBackupJson(raw), { count: 3 });
});

test('empty transactions array reports zero', () => {
  assert.deepEqual(summarizeBackupJson('{"transactions":[]}'), { count: 0 });
});

test('malformed JSON returns Invalid JSON', () => {
  assert.deepEqual(summarizeBackupJson('{not json'), {
    error: 'Invalid JSON — paste the complete backup, then tap Restore again.',
  });
  assert.deepEqual(summarizeBackupJson(''), {
    error: 'Invalid JSON — paste the complete backup, then tap Restore again.',
  });
});

test('missing transactions array returns missing-array error', () => {
  assert.deepEqual(summarizeBackupJson('{"foo":1}'), {
    error: 'Invalid backup JSON — choose a Kharcha backup file, then try again.',
  });
  assert.deepEqual(summarizeBackupJson('{"transactions":"nope"}'), {
    error: 'Invalid backup JSON — choose a Kharcha backup file, then try again.',
  });
});

test('non-object payloads return missing-array error', () => {
  for (const raw of ['null', '42', '"text"', '[1,2]']) {
    assert.deepEqual(summarizeBackupJson(raw), {
      error: 'Invalid backup JSON — choose a Kharcha backup file, then try again.',
    });
  }
});
