import test from 'node:test';
import assert from 'node:assert/strict';
import {
  applyLearnedCategories,
  clearLearnedCategory,
  isOtherCategory,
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

test('clear-on-other: explicit Other clears only that direction-scoped lesson', () => {
  assert.equal(isOtherCategory('Other'), true);
  assert.equal(isOtherCategory(' other '), true);
  assert.equal(isOtherCategory('Food'), false);
  let m = learnCategory({}, 'Netflix', 'Subscriptions', false);
  m = learnCategory(m, 'Netflix', 'Subscriptions', true);
  const cleared = clearLearnedCategory(m, 'netflix', false);
  assert.equal(learnedCategoryFor(cleared, 'Netflix', false), null);
  assert.equal(learnedCategoryFor(cleared, 'Netflix', true), 'Subscriptions');
  // Absent lesson keeps the same map reference (no churn).
  assert.equal(clearLearnedCategory(cleared, 'Netflix', false), cleared);
  assert.equal(clearLearnedCategory(cleared, 'Uber', false), cleared);
});

test('overlay siblings retroactively after updateTx-style learn (old+new merchant), clear stops flips', () => {
  // updateTx learns the edited category for BOTH the old and new merchant.
  let m = {};
  m = learnCategory(m, 'Netflix', 'Subscriptions', false);
  m = learnCategory(m, 'Hulu', 'Subscriptions', false);
  const txs = [
    { merchant: 'Hulu', category: 'Subscriptions', isIncome: false, userEdited: true },
    { merchant: 'Netflix', category: 'Other', isIncome: false },
    { merchant: 'Hulu', category: 'Other', isIncome: false },
    { merchant: 'Hulu', category: 'Other', isIncome: false, userEdited: true },
  ];
  const out = applyLearnedCategories(txs, m);
  assert.equal(out[0].category, 'Subscriptions');
  assert.equal(out[1].category, 'Subscriptions');
  assert.equal(out[2].category, 'Subscriptions');
  assert.equal(out[3].category, 'Other');
  // Clearing both lessons (explicit Other edit) leaves siblings at Other.
  const cleared = clearLearnedCategory(clearLearnedCategory(m, 'Netflix', false), 'Hulu', false);
  const again = applyLearnedCategories(txs, cleared);
  assert.equal(again[1].category, 'Other');
  assert.equal(again[2].category, 'Other');
});

test('sanitize drops junk and caps entries', () => {
  const clean = sanitizeMerchantCategoryMap({ 'e:a': 'Food', 'e:b': 42, 'e:c': '  ', x: 'y' });
  assert.deepEqual(clean, { 'e:a': 'Food', x: 'y' });
  assert.equal(sanitizeMerchantCategoryMap(null), null);
  assert.equal(sanitizeMerchantCategoryMap([1, 2]), null);
});
