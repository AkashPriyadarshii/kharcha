import test from 'node:test';
import assert from 'node:assert/strict';
import { getGroupedItemRadii } from './groupedList.ts';

test('getGroupedItemRadii: single item has outer radius on all four corners', () => {
  const radii = getGroupedItemRadii(0, 1);
  assert.deepEqual(radii, {
    borderTopLeftRadius: 22,
    borderTopRightRadius: 22,
    borderBottomLeftRadius: 22,
    borderBottomRightRadius: 22,
  });
});

test('getGroupedItemRadii: multi-item group gives outer top on first, inner on middle, outer bottom on last', () => {
  assert.deepEqual(getGroupedItemRadii(0, 3), {
    borderTopLeftRadius: 22,
    borderTopRightRadius: 22,
    borderBottomLeftRadius: 8,
    borderBottomRightRadius: 8,
  });

  assert.deepEqual(getGroupedItemRadii(1, 3), {
    borderTopLeftRadius: 8,
    borderTopRightRadius: 8,
    borderBottomLeftRadius: 8,
    borderBottomRightRadius: 8,
  });

  assert.deepEqual(getGroupedItemRadii(2, 3), {
    borderTopLeftRadius: 8,
    borderTopRightRadius: 8,
    borderBottomLeftRadius: 22,
    borderBottomRightRadius: 22,
  });
});

test('getGroupedItemRadii: supports custom outer and inner radii', () => {
  const radii = getGroupedItemRadii(0, 2, 16, 4);
  assert.deepEqual(radii, {
    borderTopLeftRadius: 16,
    borderTopRightRadius: 16,
    borderBottomLeftRadius: 4,
    borderBottomRightRadius: 4,
  });
});

test('getGroupedItemRadii: handles invalid count <= 0 safely as single item', () => {
  const radii = getGroupedItemRadii(0, 0);
  assert.deepEqual(radii, {
    borderTopLeftRadius: 22,
    borderTopRightRadius: 22,
    borderBottomLeftRadius: 22,
    borderBottomRightRadius: 22,
  });
});
