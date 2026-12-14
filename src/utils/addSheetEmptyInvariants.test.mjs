// Add-sheet + empty-state invariants: the primary Save CTA must be pinned
// outside the scrollable body (it can otherwise scroll off-screen), saving
// closes instantly with no post-save pill lockout, merchant sits directly
// under the amount display (before the numpad), and the review-inbox /
// unrecognized empty states must offer a recovery action that distinguishes
// "nothing ever captured" (empty ledger) from "all processed".
// Static source scan — proves the structural wiring exists, not device layout.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');

const addSheet = R('../components/AddExpenseModal.tsx');
const reviewInbox = R('../../app/review-inbox.tsx');
const unrecognized = R('../../app/unrecognized.tsx');

function sheetSlice(src) {
  const start = src.indexOf('accessibilityViewIsModal');
  assert.ok(start > 0, 'sheet Animated.View (accessibilityViewIsModal) not found');
  return src.slice(start);
}

test('AddExpenseModal: Save CTA is after the main ScrollView close, inside a saveFooter', () => {
  const slice = sheetSlice(addSheet);
  const saveIdx = slice.indexOf('onPress={handleSave}');
  assert.ok(saveIdx > 0, 'save handler snippet onPress={handleSave} not found');
  const lastScrollClose = slice.lastIndexOf('</ScrollView>');
  assert.ok(lastScrollClose > 0, 'main </ScrollView> close not found in sheet body');
  assert.ok(
    saveIdx > lastScrollClose,
    'Save CTA must sit after the main ScrollView close (pinned footer), not inside it',
  );
  const footerIdx = slice.indexOf('styles.saveFooter');
  assert.ok(footerIdx > lastScrollClose, 'saveFooter container must open after the ScrollView close');
  assert.ok(footerIdx < saveIdx, 'saveFooter must wrap the Save CTA');
  assert.match(
    addSheet,
    /\bsaveFooter:\s*\{[^}]*borderTopWidth:\s*1/,
    'saveFooter style must exist with a hairline borderTopWidth',
  );
});

test('AddExpenseModal: no post-save pill (instant close on save, Wave B B3)', () => {
  assert.ok(!addSheet.includes('FadeIn.duration(180)'), 'hardcoded FadeIn.duration(180) must be gone');
  assert.ok(!addSheet.includes('loggedLabel'), 'logged-pill state must be gone (no 1100ms lockout)');
  assert.ok(!addSheet.includes('setTimeout'), 'save must close instantly, not on a timer');
});

test('AddExpenseModal: merchant sits directly under amount, before the numpad', () => {
  const slice = sheetSlice(addSheet);
  const amountIdx = slice.indexOf('styles.amountDisplay');
  const merchantIdx = slice.indexOf('accessibilityLabel="Expense merchant"');
  const numpadIdx = slice.indexOf('styles.numpad');
  assert.ok(amountIdx > 0 && merchantIdx > 0 && numpadIdx > 0, 'amount/merchant/numpad anchors missing');
  assert.ok(merchantIdx > amountIdx, 'merchant must render after the amount display');
  assert.ok(merchantIdx < numpadIdx, 'merchant must render before the numpad');
});

test('review-inbox: empty state offers Scan SMS inbox when the ledger is empty', () => {
  const emptyIdx = reviewInbox.indexOf('items.length === 0');
  assert.ok(emptyIdx > 0, 'review-inbox empty branch (items.length === 0) not found');
  const slice = reviewInbox.slice(emptyIdx, emptyIdx + 1400);
  assert.ok(
    slice.includes('transactions.length === 0'),
    'review-inbox empty state must condition on transactions.length === 0',
  );
  assert.ok(slice.includes('actionLabel="Scan SMS inbox"'), 'empty-ledger action must be "Scan SMS inbox"');
  assert.ok(
    slice.includes("'/settings-sms-checkup'"),
    "Scan SMS inbox action must route to '/settings-sms-checkup'",
  );
  assert.ok(
    reviewInbox.includes('Balance mismatches, unsure transactions, and unrecognized messages will appear here.'),
    'genuinely-processed (inbox zero) copy must be preserved',
  );
});

test('unrecognized: empty state offers Scan SMS when ledger empty, else Open Review inbox', () => {
  assert.ok(
    unrecognized.includes('const transactions = useKharchaStore((s) => s.transactions);'),
    'unrecognized must select transactions to distinguish nothing-captured from all-processed',
  );
  const emptyIdx = unrecognized.indexOf('items.length === 0');
  assert.ok(emptyIdx > 0, 'unrecognized empty branch (items.length === 0) not found');
  const slice = unrecognized.slice(emptyIdx, emptyIdx + 1600);
  assert.ok(
    slice.includes('transactions.length === 0'),
    'unrecognized empty state must condition on transactions.length === 0',
  );
  assert.ok(slice.includes('"Scan SMS inbox"'), 'empty-ledger action must be "Scan SMS inbox"');
  assert.ok(
    slice.includes("'/settings-sms-checkup'"),
    "Scan SMS action must route to '/settings-sms-checkup'",
  );
  assert.ok(slice.includes('"Open Review inbox"'), 'processed-case action must be "Open Review inbox"');
  assert.ok(slice.includes("'/review-inbox'"), "Review action must route to '/review-inbox'");
  assert.ok(
    unrecognized.includes("Messages the parser doesn't recognise will appear here instead of vanishing."),
    'genuinely-processed copy must be preserved',
  );
});
