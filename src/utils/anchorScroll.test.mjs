import test from 'node:test';
import assert from 'node:assert/strict';
import { resolveAnchorOffset } from './anchorScroll.ts';

// Pure decision behind profile.tsx's pending-anchor scroll: given the
// offsets registered so far and a requested sectionId, where (if anywhere)
// the single ScrollView should jump.
test('known direct anchor resolves to its registered offset', () => {
  const offsets = new Map([
    ['identity', 120],
    ['data', 2400],
  ]);
  assert.equal(resolveAnchorOffset(offsets, 'data'), 2400);
  assert.equal(resolveAnchorOffset(offsets, 'identity'), 120);
});

test('unknown or unregistered anchor no-ops (null = stay at top / keep pending)', () => {
  assert.equal(resolveAnchorOffset(new Map(), 'data'), null);
  assert.equal(resolveAnchorOffset(new Map([['identity', 10]]), 'nope'), null);
});

test('nested appearance resolves only once card base + relative offset both land', () => {
  const offsets = new Map();
  assert.equal(resolveAnchorOffset(offsets, 'appearance'), null);
  offsets.set('appearance-relative', 180);
  assert.equal(resolveAnchorOffset(offsets, 'appearance'), null); // pending: base missing
  offsets.set('preferences-card', 900);
  assert.equal(resolveAnchorOffset(offsets, 'appearance'), 1080);
});

test('invalid sectionId degrades to null (no scroll)', () => {
  const offsets = new Map([['data', 50]]);
  assert.equal(resolveAnchorOffset(offsets, ''), null);
  assert.equal(resolveAnchorOffset(offsets, '   '), null);
  assert.equal(resolveAnchorOffset(offsets, undefined), null);
  assert.equal(resolveAnchorOffset(offsets, ['data']), null);
});
