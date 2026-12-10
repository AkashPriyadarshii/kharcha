import test from 'node:test';
import assert from 'node:assert/strict';
import { median, meanOrNull, percentile, roundHalfUpDiv } from './stats.ts';

test('median: odd, even (half-up), empty', () => {
  assert.equal(median([3, 1, 2]), 2);
  assert.equal(median([10, 20, 30, 41]), 25); // (20+30)/2
  assert.equal(median([10, 21]), 16); // 15.5 rounds half-up
  assert.equal(median([]), null);
});

test('meanOrNull: null unless all cycles present', () => {
  assert.equal(meanOrNull([100, 200, 300]), 200);
  assert.equal(meanOrNull([100, null, 300]), null);
  assert.equal(meanOrNull([]), null);
});

test('percentile: nearest-rank', () => {
  assert.equal(percentile([10, 20, 30, 40], 0.9), 40);
  assert.equal(percentile([10, 20, 30, 40], 0.5), 20);
  assert.equal(percentile([], 0.9), null);
});

test('roundHalfUpDiv: exact .5 rounds up', () => {
  assert.equal(roundHalfUpDiv(5, 2), 3); // 2.5
  assert.equal(roundHalfUpDiv(4, 2), 2);
  assert.equal(roundHalfUpDiv(7, 3), 2); // 2.33
  assert.equal(roundHalfUpDiv(8, 3), 3); // 2.67
});
