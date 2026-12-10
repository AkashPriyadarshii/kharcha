import test from 'node:test';
import assert from 'node:assert/strict';
import { CATEGORIES } from './money.ts';
import {
  BUILTIN_CATEGORIES,
  slugifyCategoryId,
  idForCategoryName,
  categoryNameForId,
  migrateCategoryLimits,
  visibleCategories,
  ensureCustomCategory,
} from './categoryRegistry.ts';

test('slugifyCategoryId: lowercase, trim, non-alnum runs to dash, strip edges', () => {
  assert.equal(slugifyCategoryId('Food & Dining'), 'food-dining');
  assert.equal(slugifyCategoryId('  Groceries  '), 'groceries');
  assert.equal(slugifyCategoryId('Food'), 'food');
  assert.equal(slugifyCategoryId('Other'), 'other');
  assert.equal(slugifyCategoryId('Home -- Utilities!!'), 'home-utilities');
  assert.equal(slugifyCategoryId('a/b_c d'), 'a-b-c-d');
  assert.equal(slugifyCategoryId('---Pets---'), 'pets');
});

test('slugifyCategoryId: empty / punctuation-only -> category', () => {
  assert.equal(slugifyCategoryId(''), 'category');
  assert.equal(slugifyCategoryId('   '), 'category');
  assert.equal(slugifyCategoryId('!!!'), 'category');
});

test('BUILTIN_CATEGORIES: exactly CATEGORIES names, stable, unique ids', () => {
  assert.equal(CATEGORIES.length, 9);
  assert.equal(BUILTIN_CATEGORIES.length, CATEGORIES.length);
  assert.deepEqual(
    BUILTIN_CATEGORIES.map((e) => e.name),
    [...CATEGORIES],
  );
  const ids = BUILTIN_CATEGORIES.map((e) => e.id);
  assert.equal(new Set(ids).size, ids.length);
  assert.deepEqual(ids, CATEGORIES.map(slugifyCategoryId));
  BUILTIN_CATEGORIES.forEach((e, i) => {
    assert.equal(e.system, true);
    assert.equal(e.hidden, false);
    assert.equal(e.parentId, null);
    assert.equal(e.sortOrder, i);
  });
  const other = BUILTIN_CATEGORIES.find((e) => e.name === 'Other');
  assert.equal(other.id, 'other');
});

test('idForCategoryName: case-insensitive exact (trim), else slug match', () => {
  assert.equal(idForCategoryName(BUILTIN_CATEGORIES, 'Food'), 'food');
  assert.equal(idForCategoryName(BUILTIN_CATEGORIES, '  food  '), 'food');
  assert.equal(idForCategoryName(BUILTIN_CATEGORIES, 'FOOD'), 'food');
  assert.equal(idForCategoryName(BUILTIN_CATEGORIES, 'food'), 'food');
  assert.equal(idForCategoryName(BUILTIN_CATEGORIES, 'Groceries'), 'groceries');
  assert.equal(idForCategoryName(BUILTIN_CATEGORIES, 'Nope'), null);
  assert.equal(idForCategoryName(BUILTIN_CATEGORIES, ''), null);
  const custom = [
    { id: 'food-dining', name: 'Food & Dining', parentId: null, system: false, hidden: false, sortOrder: 0 },
  ];
  assert.equal(idForCategoryName(custom, 'food dining'), 'food-dining');
  assert.equal(idForCategoryName(custom, 'Food&Dining'), 'food-dining');
});

test('categoryNameForId + roundtrip', () => {
  for (const e of BUILTIN_CATEGORIES) {
    assert.equal(categoryNameForId(BUILTIN_CATEGORIES, e.id), e.name);
    assert.equal(idForCategoryName(BUILTIN_CATEGORIES, e.name), e.id);
  }
  assert.equal(categoryNameForId(BUILTIN_CATEGORIES, 'nope'), null);
  assert.equal(categoryNameForId(BUILTIN_CATEGORIES, ''), null);
});

test('migrateCategoryLimits: known names -> id, values rounded positive finite', () => {
  const out = migrateCategoryLimits(BUILTIN_CATEGORIES, {
    Food: 100_000,
    groceries: 50_000.4,
    Transport: 10_000.6,
  });
  assert.deepEqual(out, { food: 100_000, groceries: 50_000, transport: 10_001 });
});

test('migrateCategoryLimits: unknown keys preserved under slugified key (never dropped)', () => {
  const out = migrateCategoryLimits(BUILTIN_CATEGORIES, {
    'Pet Care': 1234,
    'My Custom!!': 999,
    Food: 100,
  });
  assert.deepEqual(out, { 'pet-care': 1234, 'my-custom': 999, food: 100 });
});

test('migrateCategoryLimits: non-positive / non-finite values dropped', () => {
  const out = migrateCategoryLimits(BUILTIN_CATEGORIES, {
    Food: 0,
    Groceries: -5,
    Transport: Number.NaN,
    Travel: Number.POSITIVE_INFINITY,
    Bills: 0.4,
    Health: 100,
  });
  assert.deepEqual(out, { health: 100 });
});

test('migrateCategoryLimits: empty input -> {}; does not mutate input', () => {
  const input = { Food: 100, 'Pet Care': 200 };
  const out = migrateCategoryLimits(BUILTIN_CATEGORIES, input);
  assert.deepEqual(input, { Food: 100, 'Pet Care': 200 });
  assert.notEqual(out, input);
  assert.deepEqual(migrateCategoryLimits(BUILTIN_CATEGORIES, {}), {});
});

test('visibleCategories: hidden filtered, sortOrder then name, input unmutated', () => {
  const entries = [
    { id: 'b', name: 'Beta', parentId: null, system: false, hidden: false, sortOrder: 1 },
    { id: 'a', name: 'Alpha', parentId: null, system: false, hidden: false, sortOrder: 1 },
    { id: 'c', name: 'Gamma', parentId: null, system: false, hidden: true, sortOrder: 0 },
    { id: 'd', name: 'Delta', parentId: null, system: false, hidden: false, sortOrder: 0 },
  ];
  assert.deepEqual(visibleCategories(entries).map((e) => e.id), ['d', 'a', 'b']);
  assert.deepEqual(entries.map((e) => e.id), ['b', 'a', 'c', 'd']);
  assert.deepEqual(visibleCategories([]), []);
  assert.equal(visibleCategories(BUILTIN_CATEGORIES).length, CATEGORIES.length);
});

test('ensureCustomCategory: appends custom (system:false), new array, idempotent', () => {
  const once = ensureCustomCategory(BUILTIN_CATEGORIES, '  Pets  ');
  assert.notEqual(once, BUILTIN_CATEGORIES);
  assert.equal(once.length, BUILTIN_CATEGORIES.length + 1);
  const pets = once[once.length - 1];
  assert.deepEqual(pets, {
    id: 'pets',
    name: 'Pets',
    parentId: null,
    system: false,
    hidden: false,
    sortOrder: BUILTIN_CATEGORIES.length,
  });
  // idempotent: case-insensitive existing name -> same array reference
  assert.equal(ensureCustomCategory(once, 'pets'), once);
  assert.equal(ensureCustomCategory(once, '  PETS '), once);
  // existing builtin -> same array
  assert.equal(ensureCustomCategory(BUILTIN_CATEGORIES, 'food'), BUILTIN_CATEGORIES);
  assert.equal(ensureCustomCategory(BUILTIN_CATEGORIES, ' Food '), BUILTIN_CATEGORIES);
});

test('ensureCustomCategory: empty name returns same array', () => {
  assert.equal(ensureCustomCategory(BUILTIN_CATEGORIES, ''), BUILTIN_CATEGORIES);
  assert.equal(ensureCustomCategory(BUILTIN_CATEGORIES, '   '), BUILTIN_CATEGORIES);
});

test('ensureCustomCategory: slug collision with different name keeps ids unique', () => {
  const entries = [
    { id: 'food-dining', name: 'Food & Dining', parentId: null, system: false, hidden: false, sortOrder: 0 },
  ];
  const out = ensureCustomCategory(entries, 'Food Dining');
  assert.equal(out.length, 2);
  assert.equal(new Set(out.map((e) => e.id)).size, 2);
  assert.equal(out[0].id, 'food-dining');
  assert.notEqual(out[1].id, 'food-dining');
});
