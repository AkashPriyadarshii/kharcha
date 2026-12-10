import test from 'node:test';
import assert from 'node:assert/strict';
import { countReviewOutcomes } from './reviewOutcomes.ts';

const tx = (over = {}) => ({
  needsReview: false,
  userEdited: false,
  isDeleted: false,
  ...over,
});

test('empty input yields zeroes and null rates (no NaN/Infinity)', () => {
  const out = countReviewOutcomes([], []);
  assert.deepEqual(out, {
    total: 0,
    live: 0,
    deleted: 0,
    pendingReview: 0,
    corrected: 0,
    untouched: 0,
    editedAmongReviewed: null,
    editedAmongLive: null,
    inboxTotal: 0,
    inboxPending: 0,
    inboxTaught: 0,
    inboxDismissed: 0,
    inboxTeachRate: null,
  });
  assert.equal(Number.isFinite(out.editedAmongReviewed), false); // null, not NaN/Infinity
});

test('each tx class counted; classes partition the live+deleted total', () => {
  const out = countReviewOutcomes([
    tx({ needsReview: true }), // pendingReview
    tx({ needsReview: true, userEdited: true }), // still pending (precedence)
    tx({ userEdited: true }), // corrected
    tx({}), // untouched
    tx({ userEdited: undefined }), // untouched (flag absent)
    tx({ isDeleted: true, needsReview: true }), // deleted wins over pending
    tx({ isDeleted: true, userEdited: true }), // deleted wins over corrected
  ]);
  assert.equal(out.total, 7);
  assert.equal(out.deleted, 2);
  assert.equal(out.live, 5);
  assert.equal(out.pendingReview, 2);
  assert.equal(out.corrected, 1);
  assert.equal(out.untouched, 2);
  assert.equal(
    out.deleted + out.pendingReview + out.corrected + out.untouched,
    out.total,
  );
});

test('editedAmongReviewed = corrected / (corrected + pendingReview); null when pool empty', () => {
  const out = countReviewOutcomes([
    tx({ userEdited: true }),
    tx({ userEdited: true }),
    tx({ needsReview: true }),
    tx({}), // untouched: excluded from the reviewed pool
  ]);
  assert.equal(out.editedAmongReviewed, 2 / 3);
  assert.equal(out.editedAmongLive, 2 / 4);

  const noneReviewed = countReviewOutcomes([tx({}), tx({})]);
  assert.equal(noneReviewed.editedAmongReviewed, null);
  assert.equal(noneReviewed.editedAmongLive, 0);
});

test('editedAmongReviewed boundaries: all corrected -> 1, none corrected -> 0', () => {
  assert.equal(countReviewOutcomes([tx({ userEdited: true })]).editedAmongReviewed, 1);
  assert.equal(countReviewOutcomes([tx({ needsReview: true })]).editedAmongReviewed, 0);
});

test('inbox statuses counted; teach rate over resolved (taught+dismissed) only', () => {
  const out = countReviewOutcomes([], [
    { status: 'pending' },
    { status: 'taught' },
    { status: 'taught' },
    { status: 'dismissed' },
    { status: 'something-else' },
  ]);
  assert.equal(out.inboxTotal, 5);
  assert.equal(out.inboxPending, 1);
  assert.equal(out.inboxTaught, 2);
  assert.equal(out.inboxDismissed, 1);
  assert.equal(out.inboxTeachRate, 2 / 3);

  const onlyPending = countReviewOutcomes([], [{ status: 'pending' }]);
  assert.equal(onlyPending.inboxTeachRate, null);
});

test('inbox argument optional; omitted inbox counts as zero', () => {
  const out = countReviewOutcomes([tx({ userEdited: true })]);
  assert.equal(out.inboxTotal, 0);
  assert.equal(out.inboxTeachRate, null);
});

test('frozen input is not mutated and result is deterministic', () => {
  const txs = Object.freeze([
    Object.freeze(tx({ needsReview: true })),
    Object.freeze(tx({ userEdited: true })),
  ]);
  const inbox = Object.freeze([Object.freeze({ status: 'taught' })]);
  const before = JSON.stringify({ txs, inbox });
  const first = countReviewOutcomes(txs, inbox);
  const second = countReviewOutcomes(txs, inbox);
  assert.deepEqual(first, second);
  assert.equal(JSON.stringify({ txs, inbox }), before);
  assert.equal(first.editedAmongReviewed, 1 / 2);
});

test('input order does not affect counts', () => {
  const rows = [tx({ needsReview: true }), tx({ userEdited: true }), tx({})];
  assert.deepEqual(
    countReviewOutcomes(rows),
    countReviewOutcomes([rows[2], rows[0], rows[1]]),
  );
});
