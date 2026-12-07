import test from 'node:test';
import assert from 'node:assert/strict';
import { buildWavyPath, clampProgress } from './wavyMeter.ts';

test('clampProgress: clamps values to [0, 1] and handles NaN/Infinity', () => {
  assert.equal(clampProgress(-0.5), 0);
  assert.equal(clampProgress(0), 0);
  assert.equal(clampProgress(0.42), 0.42);
  assert.equal(clampProgress(1), 1);
  assert.equal(clampProgress(1.8), 1);
  assert.equal(clampProgress(Number.NaN), 0);
  assert.equal(clampProgress(Number.POSITIVE_INFINITY), 1);
  assert.equal(clampProgress(Number.NEGATIVE_INFINITY), 0);
});

test('buildWavyPath: returns empty string for non-positive width', () => {
  assert.equal(buildWavyPath(0, 8, 3, 24), '');
  assert.equal(buildWavyPath(-10, 8, 3, 24), '');
});

test('buildWavyPath: generates valid SVG M/L path starting at x=0 and ending at width', () => {
  const path = buildWavyPath(48, 8, 3, 24, 0, 4);
  assert.ok(path.startsWith('M 0.00 '), `Expected path to start with M 0.00, got: ${path}`);
  assert.ok(path.includes(' L 48.00 '), `Expected path to end at x=48.00, got: ${path}`);
  assert.ok(!path.includes('NaN'));
});

test('buildWavyPath: stays flat when amplitude is 0', () => {
  const path = buildWavyPath(20, 10, 0, 24, 0, 5);
  assert.equal(path, 'M 0.00 10.00 L 5.00 10.00 L 10.00 10.00 L 15.00 10.00 L 20.00 10.00');
});

test('buildWavyPath: guards non-finite inputs and clamps tiny stepPx', () => {
  assert.equal(buildWavyPath(20, Number.NaN, 3, 24), '');
  assert.equal(buildWavyPath(20, 10, Number.POSITIVE_INFINITY, 24), '');
  assert.equal(buildWavyPath(20, 10, 3, 24, Number.NaN), '');

  const path = buildWavyPath(10, 10, 0, 24, 0, 0.0001);
  // Clamped to >= 0.5px step -> at most ~21 points, never millions
  const segments = path.split(' L ');
  assert.ok(segments.length <= 25, `Expected clamped step count, got ${segments.length}`);
});
