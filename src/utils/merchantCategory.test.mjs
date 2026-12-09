import test from 'node:test';
import assert from 'node:assert/strict';
import {
  applyLearnedCategories,
  learnCategory,
  learnedCategoryFor,
  sanitizeMerchantCategoryMap,
} from './merchantCategory.ts';

test('learn + recall is direction-scoped', () => {
  const m = learnCategory({}, 'Zomato', 'Food', false);
  assert.equal(learnedCategoryFor(m, 'zomato', false), 'Food');
  assert.equal(learnedCategoryFor(m, 'Zomato', true), null);
});

test('placeholders and Other teach nothing', () => {
  assert.deepEqual(learnCategory({}, 'UPI Payment', 'Food', false), {});
  assert.deepEqual(learnCategory({}, 'ATM', 'Other', false), {});
  assert.deepEqual(learnCategory({}, 'Zomato', 'Other', false), {});
});

test('overlay only fills Other rows and never user-edited ones', () => {
  const m = learnCategory({}, 'Swiggy', 'Food', false);
  const txs = [
    { merchant: 'Swiggy', category: 'Other', isIncome: false },
    { merchant: 'Swiggy', category: 'Travel', isIncome: false },
    { merchant: 'Swiggy', category: 'Other', isIncome: false, userEdited: true },
    { merchant: 'Uber', category: 'Other', isIncome: false },
  ];
  const out = applyLearnedCategories(txs, m);
  assert.equal(out[0].category, 'Food');
  assert.equal(out[1].category, 'Travel');
  assert.equal(out[2].category, 'Other');
  assert.equal(out[3].category, 'Other');
});

test('sanitize drops junk and caps entries', () => {
  const clean = sanitizeMerchantCategoryMap({ 'e:a': 'Food', 'e:b': 42, 'e:c': '  ', x: 'y' });
  assert.deepEqual(clean, { 'e:a': 'Food', x: 'y' });
  assert.equal(sanitizeMerchantCategoryMap(null), null);
  assert.equal(sanitizeMerchantCategoryMap([1, 2]), null);
});
