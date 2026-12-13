// Post-save pill lockout invariant — static source scan only.
// Saving must close instantly: no 1100ms timer may gate dismissal in the
// add-expense modal, quick-add sheet, or transaction editor (the undo
// toast covers mistakes). Other guards (in-flight `saving`) stay.
// Run: node --test src/utils/pillLockoutInvariants.test.mjs
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const files = {
  AddExpenseModal: readFileSync(new URL('../components/AddExpenseModal.tsx', import.meta.url), 'utf8'),
  QuickAddSheet: readFileSync(new URL('../components/QuickAddSheet.tsx', import.meta.url), 'utf8'),
  TransactionEditModal: readFileSync(new URL('../components/TransactionEditModal.tsx', import.meta.url), 'utf8'),
};

test('no 1100ms post-save pill timer remains in any save sheet', () => {
  for (const [name, src] of Object.entries(files)) {
    assert.ok(!src.includes('}, 1100)'), `${name} still holds the 1100ms saved-pill timer`);
    assert.ok(!src.includes('setTimeout'), `${name} still schedules a delayed close`);
  }
});

test('dismissal is not blocked by a saved-pill label', () => {
  for (const [name, src] of Object.entries(files)) {
    assert.ok(!/if\s*\([^)]*savedLabel/.test(src), `${name} still gates on savedLabel`);
    assert.ok(!/if\s*\([^)]*loggedLabel/.test(src), `${name} still gates on loggedLabel`);
  }
});
