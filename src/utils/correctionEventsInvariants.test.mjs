// Correction EVENT counters invariant — static source scan only.
// updateTx must classify (wasNeedsReview, fieldChanged) into exactly one
// persisted counter (approve-as-is / fix-fields / edit-never-reviewed),
// roll the counter back when the native write fails, and the review inbox
// must read those honest counts — never the conflated snapshot "checked"
// rate from reviewOutcomes.
// Run: node --test src/utils/correctionEventsInvariants.test.mjs
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const store = readFileSync(new URL('../store/useKharchaStore.ts', import.meta.url), 'utf8');
const inbox = readFileSync(new URL('../../app/review-inbox.tsx', import.meta.url), 'utf8');

test('store: updateTx classifies the correction event at the edit site', () => {
  assert.ok(store.includes('classifyCorrectionEvent'), 'updateTx must classify via classifyCorrectionEvent');
  assert.ok(store.includes('applyCorrectionEvent'), 'updateTx must increment via applyCorrectionEvent');
  assert.ok(store.includes('correctionEventCounters'), 'counters must live in store state');
  assert.ok(store.includes('sanitizeCorrectionEventCounters'), 'hydrate/restore must sanitize counters');
});

test('store: failed native write rolls counters back with the other optimistic state', () => {
  const catchAt = store.indexOf('await KharchaEngine.updateTransaction(id, merchant, category, note, nextIsIncome);');
  assert.ok(catchAt >= 0, 'updateTx native write present');
  const tail = store.slice(catchAt, catchAt + 3000);
  assert.ok(
    /correctionEventCounters:\s*prevCorrectionEventCounters/.test(tail),
    'catch block must restore prevCorrectionEventCounters',
  );
});

test('review inbox: honest event counts, no conflated checked-of-flagged rate', () => {
  assert.ok(inbox.includes('correctionEventCounters'), 'inbox must read correctionEventCounters');
  assert.ok(!inbox.includes('checked of'), 'conflated "checked of flagged" readout must be gone');
  assert.ok(!inbox.includes('countReviewOutcomes'), 'snapshot outcome counter must no longer drive the readout');
});
