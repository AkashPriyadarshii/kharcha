// Editable TxEdit amount invariant — static source scan only.
// The editor must offer an amount input wired through updateTx's
// amountPaise opt, the store must validate + persist it natively
// (applyLedgerPatch — the native updateTransaction has no amount param),
// and the old display-only copy must be gone.
// Run: node --test src/utils/txEditAmountInvariants.test.mjs
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const editor = readFileSync(new URL('../components/TransactionEditModal.tsx', import.meta.url), 'utf8');
const store = readFileSync(new URL('../store/useKharchaStore.ts', import.meta.url), 'utf8');

test('editor: amount is an editable input saved via updateTx amountPaise', () => {
  assert.ok(!editor.includes('can’t be edited here'), 'display-only amount copy must be gone');
  assert.ok(!editor.includes("can't be edited here"), 'display-only amount copy must be gone');
  assert.ok(editor.includes('parseEditAmountPaise'), 'editor must validate via parseEditAmountPaise');
  assert.ok(editor.includes('amountPaise'), 'editor must pass amountPaise to updateTx');
  assert.ok(/accessibilityLabel="Amount/.test(editor), 'amount input needs an accessibility label');
});

test('store: updateTx validates amountPaise and persists it via applyLedgerPatch', () => {
  assert.ok(/opts\?\.\s*amountPaise|amountPaise\?:\s*number/.test(store), 'updateTx opts must carry amountPaise');
  assert.ok(store.includes('applyLedgerPatch'), 'amount edits must persist via applyLedgerPatch');
  assert.ok(store.includes('Amount must be a positive whole number of paise'), 'store must reject invalid amounts');
});
