// Hardware-BACK precedence for ProfileSettingsSections' stacked dialogs.
// Rendered order (later sibling / later open = on top):
//   confirmSmsDisclosure, privacy, licenses, confirmWipe,
//   confirmRestore, exportSheet, restoreSheet, aboutSheet
// confirmRestore/confirmWipe are opened from a sheet or base screen, so they
// always sit above whatever spawned them.
import test from 'node:test';
import assert from 'node:assert/strict';
import { dialogDismissDecision, topDialog } from './dialogDismissOrder.ts';

const CLOSED = {
  aboutSheet: false,
  restoreSheet: false,
  exportSheet: false,
  confirmRestore: false,
  confirmWipe: false,
  licenses: false,
  privacyPolicy: false,
  confirmSmsDisclosure: false,
  restoring: false,
  wiping: false,
  csvBusy: false,
  biometricBusy: false,
};

test('topDialog: single open dialog is the top one', () => {
  assert.equal(topDialog({ aboutSheet: true }), 'aboutSheet');
  assert.equal(topDialog({ confirmWipe: true }), 'confirmWipe');
  assert.equal(topDialog({ licenses: true }), 'licenses');
});

test('topDialog: restore confirm sits above the restore sheet that opened it', () => {
  assert.equal(
    topDialog({ restoreSheet: true, confirmRestore: true }),
    'confirmRestore',
  );
});

test('topDialog: later-mounted sheet wins over an earlier sibling', () => {
  assert.equal(topDialog({ exportSheet: true, aboutSheet: true }), 'aboutSheet');
  assert.equal(topDialog({ exportSheet: true, restoreSheet: true }), 'restoreSheet');
  assert.equal(topDialog({ licenses: true, privacyPolicy: true }), 'licenses');
});

test('topDialog: nothing open returns null', () => {
  assert.equal(topDialog({}), null);
  assert.equal(topDialog(CLOSED), null);
});

test('dialogDismissDecision: dismisses the top-most dialog', () => {
  assert.deepEqual(
    dialogDismissDecision({ ...CLOSED, restoreSheet: true, confirmRestore: true }),
    { action: 'dismiss', dialog: 'confirmRestore' },
  );
  assert.deepEqual(
    dialogDismissDecision({ ...CLOSED, aboutSheet: true }),
    { action: 'dismiss', dialog: 'aboutSheet' },
  );
});

test('dialogDismissDecision: destructive commit in flight consumes back', () => {
  for (const busy of ['restoring', 'wiping', 'csvBusy', 'biometricBusy']) {
    assert.deepEqual(
      dialogDismissDecision({ ...CLOSED, restoreSheet: true, confirmRestore: true, [busy]: true }),
      { action: 'consume' },
      `${busy} must consume back with a dialog open`,
    );
    assert.deepEqual(
      dialogDismissDecision({ ...CLOSED, [busy]: true }),
      { action: 'consume' },
      `${busy} must consume back with no dialog open`,
    );
  }
});

test('dialogDismissDecision: no dialog and no commit passes through', () => {
  assert.deepEqual(dialogDismissDecision(CLOSED), { action: 'passThrough' });
});
