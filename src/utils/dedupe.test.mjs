import test from 'node:test';
import assert from 'node:assert/strict';
import { createSubmissionDeduper } from './dedupe.ts';

test('createSubmissionDeduper: blocks identical key within ttlMs and allows after ttlMs', () => {
  const deduper = createSubmissionDeduper(5000);
  assert.equal(deduper.shouldAllow('tx:100:Food', 1000), true);
  assert.equal(deduper.shouldAllow('tx:100:Food', 1500), false);
  assert.equal(deduper.shouldAllow('tx:100:Food', 5999), false);
  assert.equal(deduper.shouldAllow('tx:100:Food', 6000), true);
});

test('createSubmissionDeduper: allows different keys within ttlMs', () => {
  const deduper = createSubmissionDeduper(5000);
  assert.equal(deduper.shouldAllow('tx:100:Food', 1000), true);
  assert.equal(deduper.shouldAllow('tx:200:Food', 1001), true);
});

test('createSubmissionDeduper: release(key) allows immediate retry after failure', () => {
  const deduper = createSubmissionDeduper(5000);
  assert.equal(deduper.shouldAllow('tx:100:Food', 1000), true);
  assert.equal(deduper.shouldAllow('tx:100:Food', 1200), false);
  deduper.release('tx:100:Food');
  assert.equal(deduper.shouldAllow('tx:100:Food', 1300), true);
});

test('createSubmissionDeduper: prunes expired keys on subsequent shouldAllow calls', () => {
  const deduper = createSubmissionDeduper(5000);
  assert.equal(deduper.shouldAllow('tx:100:Food', 1000), true);
  assert.equal(deduper.shouldAllow('tx:200:Food', 2000), true);
  assert.equal(deduper._size(), 2);
  // At 6000ms, tx:100:Food (1000 + 5000 <= 6000) is expired and pruned
  assert.equal(deduper.shouldAllow('tx:300:Food', 6000), true);
  assert.equal(deduper._size(), 2);
});
