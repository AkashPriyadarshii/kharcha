import test from 'node:test';
import assert from 'node:assert/strict';
import { mergeReviewInbox } from './reviewInbox.ts';

const tx = (over = {}) => ({
  id: 1,
  amountPaise: 42000,
  merchant: 'Uber',
  category: 'Travel',
  isIncome: false,
  needsReview: true,
  isDeleted: false,
  sender: 'AX-AXISBK-S',
  timestampMs: 1000,
  ...over,
});

test('empty / omitted sources yield []', () => {
  assert.deepEqual(mergeReviewInbox(), []);
  assert.deepEqual(mergeReviewInbox({}), []);
  assert.deepEqual(
    mergeReviewInbox({ transactions: [], balanceDiscrepancies: [], unrecognized: [] }),
    [],
  );
  assert.deepEqual(mergeReviewInbox(null), []);
});

test('merges three sources with stable source:refId ids and raw paise fields', () => {
  const items = mergeReviewInbox({
    transactions: [tx({ id: 5, merchant: 'Uber', amountPaise: 42000, timestampMs: 5000 })],
    balanceDiscrepancies: [
      { txId: 7, key: 'HDFC-1234', expectedPaise: 100000, reportedPaise: 90000, deltaPaise: -10000, atMs: 9000 },
    ],
    unrecognized: [
      { id: 9, sender: 'AD-HDFCBK-S', body: 'Rs.500 debited', receivedMs: 3000, status: 'pending' },
    ],
  });
  assert.deepEqual(
    items.map((i) => i.id),
    ['balance:balance-tx:7', 'review:5', 'unparsed:9'],
  );
  const [balance, review, unparsed] = items;
  assert.equal(balance.source, 'balance');
  assert.equal(balance.refId, 'balance-tx:7');
  assert.equal(balance.txId, 7);
  assert.equal(balance.timestampMs, 9000);
  assert.equal(balance.expectedPaise, 100000);
  assert.equal(balance.reportedPaise, 90000);
  assert.equal(balance.deltaPaise, -10000);
  assert.equal(balance.amountPaise, null); // no matching tx in list

  assert.equal(review.source, 'review');
  assert.equal(review.title, 'Uber');
  assert.equal(review.category, 'Travel');
  assert.equal(review.amountPaise, 42000);
  assert.equal(typeof review.amountPaise, 'number'); // raw paise, never formatted
  assert.equal(review.isIncome, false);

  assert.equal(unparsed.source, 'unparsed');
  assert.equal(unparsed.title, 'AD-HDFCBK-S');
  assert.equal(unparsed.body, 'Rs.500 debited');
  assert.equal(unparsed.amountPaise, null);
  assert.equal(unparsed.txId, null);
});

test('memo order: balance group, then review, then unparsed; newest first within group', () => {
  const items = mergeReviewInbox({
    transactions: [
      tx({ id: 1, timestampMs: 100 }),
      tx({ id: 2, timestampMs: 900 }),
      tx({ id: 3, timestampMs: 900 }),
    ],
    balanceDiscrepancies: [
      { txId: 8, key: 'k', expectedPaise: 1, reportedPaise: 2, deltaPaise: 1, atMs: 50 },
      { txId: 9, key: 'k', expectedPaise: 1, reportedPaise: 2, deltaPaise: 1, atMs: 60 },
    ],
    unrecognized: [
      { id: 4, sender: 'S', body: 'b', receivedMs: 99999, status: 'pending' },
    ],
  });
  // Balance first despite being oldest; review newest-first (2 before 3 on tie);
  // unparsed last despite being newest overall.
  assert.deepEqual(
    items.map((i) => i.id),
    ['balance:balance-tx:9', 'balance:balance-tx:8', 'review:2', 'review:3', 'review:1', 'unparsed:4'],
  );
});

test('tie-break is source+id lexical, independent of input order', () => {
  const a = [
    tx({ id: 20, timestampMs: 500 }),
    tx({ id: 3, timestampMs: 500 }),
    tx({ id: 100, timestampMs: 500 }),
  ];
  const forward = mergeReviewInbox({ transactions: a });
  const shuffled = mergeReviewInbox({ transactions: [a[2], a[0], a[1]] });
  assert.deepEqual(forward, shuffled);
  // Lexical on stable id: 'review:100' < 'review:20' < 'review:3'
  assert.deepEqual(
    forward.map((i) => i.id),
    ['review:100', 'review:20', 'review:3'],
  );
});

test('dedupes repeated same-source refs (first wins); cross-source same tx kept', () => {
  const items = mergeReviewInbox({
    transactions: [
      tx({ id: 5, merchant: 'First', timestampMs: 100 }),
      tx({ id: 5, merchant: 'Second', timestampMs: 200 }),
    ],
    balanceDiscrepancies: [
      { txId: 5, key: 'k', expectedPaise: 1, reportedPaise: 2, deltaPaise: 1, atMs: 300 },
      { txId: 5, key: 'k', expectedPaise: 9, reportedPaise: 9, deltaPaise: 0, atMs: 400 },
    ],
    unrecognized: [
      { id: 9, sender: 'S', body: 'one', receivedMs: 100, status: 'pending' },
      { id: 9, sender: 'S', body: 'two', receivedMs: 200, status: 'pending' },
    ],
  });
  assert.deepEqual(items.map((i) => i.id), ['balance:balance-tx:5', 'review:5', 'unparsed:9']);
  assert.equal(items[0].expectedPaise, 1);
  assert.equal(items[1].title, 'First');
  assert.equal(items[2].body, 'one');
});

test('only live needsReview txs and pending unrecognized rows are included', () => {
  const items = mergeReviewInbox({
    transactions: [
      tx({ id: 1 }),
      tx({ id: 2, needsReview: false }),
      tx({ id: 3, needsReview: true, isDeleted: true }),
      tx({ id: 4, needsReview: 1 }), // truthy non-boolean: strict flag, excluded
    ],
    unrecognized: [
      { id: 10, sender: 'S', body: 'b', receivedMs: 1, status: 'pending' },
      { id: 11, sender: 'S', body: 'b', receivedMs: 2, status: 'taught' },
      { id: 12, sender: 'S', body: 'b', receivedMs: 3, status: 'dismissed' },
    ],
  });
  assert.deepEqual(items.map((i) => i.id), ['review:1', 'unparsed:10']);
});

test('balance row enriches from matching tx; falls back to key@atMs+discriminators ref without txId', () => {
  const items = mergeReviewInbox({
    transactions: [tx({ id: 7, merchant: 'Booked Shop', amountPaise: 12300, isIncome: true, needsReview: false })],
    balanceDiscrepancies: [
      { txId: 7, key: 'HDFC-1234', expectedPaise: 500, reportedPaise: 400, deltaPaise: -100, atMs: 7000 },
      { key: 'ICICI-9999', expectedPaise: 500, reportedPaise: 400, deltaPaise: -100, atMs: 8000 },
    ],
  });
  assert.deepEqual(items.map((i) => i.id), [
    'balance:balance-fallback:ICICI-9999@8000#delta=-100#expected=500#reported=400',
    'balance:balance-tx:7',
  ]);
  assert.equal(items[0].title, 'Balance mismatch');
  assert.equal(items[0].txId, null);
  assert.equal(items[0].amountPaise, null);
  assert.equal(items[1].title, 'Booked Shop');
  assert.equal(items[1].amountPaise, 12300);
  assert.equal(items[1].isIncome, true);
});

test('fallback balance refs without txId discriminate on delta/expected/reported (D1)', () => {
  // Same account key + same atMs, different delta, no txId: both survive.
  const sameKeyAtMs = mergeReviewInbox({
    balanceDiscrepancies: [
      { key: 'HDFC-1234', expectedPaise: 100000, reportedPaise: 90000, deltaPaise: -10000, atMs: 9000 },
      { key: 'HDFC-1234', expectedPaise: 100000, reportedPaise: 80000, deltaPaise: -20000, atMs: 9000 },
      // Exact repeat of the first row still dedupes (first wins).
      { key: 'HDFC-1234', expectedPaise: 100000, reportedPaise: 90000, deltaPaise: -10000, atMs: 9000 },
    ],
  });
  assert.equal(sameKeyAtMs.length, 2);
  assert.deepEqual(
    sameKeyAtMs.map((i) => i.id),
    [
      'balance:balance-fallback:HDFC-1234@9000#delta=-10000#expected=100000#reported=90000',
      'balance:balance-fallback:HDFC-1234@9000#delta=-20000#expected=100000#reported=80000',
    ],
  );
  assert.deepEqual(
    sameKeyAtMs.map((i) => i.deltaPaise),
    [-10000, -20000],
  );
  assert.notEqual(sameKeyAtMs[0].id, sameKeyAtMs[1].id);
  assert.equal(sameKeyAtMs[0].txId, null);

  // No key / no atMs: would all collapse to `balance:balance-fallback:@0` without discriminators.
  const bare = mergeReviewInbox({
    balanceDiscrepancies: [
      { expectedPaise: 500, reportedPaise: 400, deltaPaise: -100 },
      { expectedPaise: 500, reportedPaise: 300, deltaPaise: -200 },
      { deltaPaise: -300 }, // missing expected/reported -> stable 0 segments
    ],
  });
  assert.equal(bare.length, 3);
  assert.deepEqual(
    bare.map((i) => i.id),
    [
      'balance:balance-fallback:@0#delta=-100#expected=500#reported=400',
      'balance:balance-fallback:@0#delta=-200#expected=500#reported=300',
      'balance:balance-fallback:@0#delta=-300#expected=0#reported=0',
    ],
  );
  assert.deepEqual(bare.map((i) => i.timestampMs), [0, 0, 0]);
});

test('crafted txId cannot spoof a fallback balance ref', () => {
  const items = mergeReviewInbox({
    balanceDiscrepancies: [
      // Crafted txId equal to the old un-namespaced fallback ref for the row below.
      { txId: 'k@5#delta=1#expected=2#reported=3', key: 'x', expectedPaise: 99, reportedPaise: 99, deltaPaise: 0, atMs: 5 },
      { key: 'k', expectedPaise: 2, reportedPaise: 3, deltaPaise: 1, atMs: 5 },
      // Exact repeat of the genuine fallback still dedupes.
      { key: 'k', expectedPaise: 2, reportedPaise: 3, deltaPaise: 1, atMs: 5 },
    ],
  });
  assert.equal(items.length, 2);
  assert.deepEqual(items.map((i) => i.id), [
    'balance:balance-fallback:k@5#delta=1#expected=2#reported=3',
    'balance:balance-tx:k@5#delta=1#expected=2#reported=3',
  ]);
  assert.equal(items[0].refId, 'balance-fallback:k@5#delta=1#expected=2#reported=3');
  assert.equal(items[0].deltaPaise, 1);
  assert.equal(items[1].refId, 'balance-tx:k@5#delta=1#expected=2#reported=3');
  assert.equal(items[1].expectedPaise, 99);
});

test('crafted txId equal to a fallback ref cannot collide with genuine fallback row', () => {
  const items = mergeReviewInbox({
    balanceDiscrepancies: [
      // Format-aware craft: txId is the full fallback ref text itself.
      { txId: 'balance-fallback:k@5#delta=1#expected=2#reported=3', key: 'x', expectedPaise: 99, reportedPaise: 99, deltaPaise: 0, atMs: 5 },
      { key: 'k', expectedPaise: 2, reportedPaise: 3, deltaPaise: 1, atMs: 5 },
    ],
  });
  assert.equal(items.length, 2);
  assert.deepEqual(items.map((i) => i.id), [
    'balance:balance-fallback:k@5#delta=1#expected=2#reported=3',
    'balance:balance-tx:balance-fallback:k@5#delta=1#expected=2#reported=3',
  ]);
  assert.equal(items[0].refId, 'balance-fallback:k@5#delta=1#expected=2#reported=3');
  assert.equal(items[0].deltaPaise, 1);
  assert.equal(items[1].refId, 'balance-tx:balance-fallback:k@5#delta=1#expected=2#reported=3');
  assert.equal(items[1].expectedPaise, 99);
});

test('title fallbacks for blank merchant / sender', () => {
  const items = mergeReviewInbox({
    transactions: [tx({ id: 1, merchant: '' })],
    unrecognized: [{ id: 2, sender: '', body: 'b', receivedMs: 5, status: 'pending' }],
  });
  assert.equal(items[0].title, 'Unknown');
  assert.equal(items[1].title, 'Unknown sender');
});

test('null / non-object rows are skipped defensively', () => {
  const items = mergeReviewInbox({
    transactions: [null, undefined, 42, tx({ id: 1 })],
    balanceDiscrepancies: [null, { txId: 3, key: 'k', expectedPaise: 1, reportedPaise: 2, deltaPaise: 1, atMs: 10 }],
    unrecognized: [null, { id: 8, sender: 'S', body: 'b', receivedMs: 1, status: 'pending' }],
  });
  assert.deepEqual(items.map((i) => i.id), ['balance:balance-tx:3', 'review:1', 'unparsed:8']);
});

test('review group sorts by confidence ASC, then amount DESC; null/undefined confidence last', () => {
  const items = mergeReviewInbox({
    transactions: [
      tx({ id: 1, confidence: 0.9, amountPaise: 10000, timestampMs: 9000 }),
      tx({ id: 2, confidence: 0.5, amountPaise: 5000, timestampMs: 1000 }),
      tx({ id: 3, confidence: 0.5, amountPaise: 90000, timestampMs: 2000 }),
      tx({ id: 4, amountPaise: 999999, timestampMs: 9999 }), // confidence undefined -> last
      tx({ id: 5, confidence: null, amountPaise: 1, timestampMs: 1 }), // null -> last, amount desc after 4
      tx({ id: 6, confidence: Number.NaN, amountPaise: 500000, timestampMs: 5000 }), // non-finite -> null
    ],
  });
  // 0.5 group first (3 before 2: larger amount), then 0.9, then nulls by amount desc.
  assert.deepEqual(items.map((i) => i.id), ['review:3', 'review:2', 'review:1', 'review:4', 'review:6', 'review:5']);
  assert.equal(items[0].confidence, 0.5);
  assert.equal(items[3].confidence, null);
});

test('review items carry confidence and reviewReason from the tx', () => {
  const items = mergeReviewInbox({
    transactions: [tx({ id: 7, confidence: 0.75, reviewReason: 'uncorroborated' })],
  });
  assert.equal(items.length, 1);
  assert.equal(items[0].confidence, 0.75);
  assert.equal(items[0].reviewReason, 'uncorroborated');
});

test('frozen inputs are not mutated; output items are fresh objects', () => {
  const transactions = Object.freeze([Object.freeze(tx({ id: 2, timestampMs: 2 })), Object.freeze(tx({ id: 1, timestampMs: 1 }))]);
  const balanceDiscrepancies = Object.freeze([
    Object.freeze({ txId: 2, key: 'k', expectedPaise: 1, reportedPaise: 2, deltaPaise: 1, atMs: 3 }),
  ]);
  const unrecognized = Object.freeze([
    Object.freeze({ id: 9, sender: 'S', body: 'b', receivedMs: 4, status: 'pending' }),
  ]);
  const before = JSON.stringify({ transactions, balanceDiscrepancies, unrecognized });
  const items = mergeReviewInbox({ transactions, balanceDiscrepancies, unrecognized });
  assert.equal(JSON.stringify({ transactions, balanceDiscrepancies, unrecognized }), before);
  assert.deepEqual(items.map((i) => i.id), ['balance:balance-tx:2', 'review:2', 'review:1', 'unparsed:9']);
  items[1].title = 'mutated';
  assert.equal(transactions[0].merchant, 'Uber');
});
