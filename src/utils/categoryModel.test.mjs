import test from 'node:test';
import assert from 'node:assert/strict';
import {
  trainCategoryModel,
  suggestCategory,
  addExamples,
} from './categoryModel.ts';

function ex(merchant, category, amountPaise = 10000) {
  return { merchant, category, amountPaise };
}

test('learns SWIGGY->Food with confidence > 0.5', () => {
  const model = trainCategoryModel([
    ex('SWIGGY BANGALORE', 'Food', 25000),
    ex('SWIGGY INSTAMART', 'Food', 18000),
    ex('ZOMATO ORDER', 'Food', 30000),
    ex('AMAZON PAY', 'Shopping', 90000),
    ex('FLIPKART', 'Shopping', 120000),
    ex('UBER TRIP', 'Transport', 15000),
  ]);
  const s = suggestCategory(model, { merchant: 'SWIGGY', amountPaise: 22000 });
  assert.ok(s);
  assert.equal(s.category, 'Food');
  assert.ok(s.confidence > 0.5, `confidence ${s.confidence}`);
  assert.ok(s.signals.examplesForCategory >= 2);
  assert.ok(s.signals.matchedTokens.includes('swiggy'));
});

test('amount bucket breaks tie when merchant tokens are equal', () => {
  // same merchant token shape, different amount buckets separate categories
  const model = trainCategoryModel([
    ex('PAYMENT MERCHANT', 'Small', 500),      // 5.00 rupees -> bucket 2
    ex('PAYMENT MERCHANT', 'Small', 700),
    ex('PAYMENT MERCHANT', 'Large', 500000),   // 5000.00 rupees -> bucket 5
    ex('PAYMENT MERCHANT', 'Large', 700000),
  ]);
  const small = suggestCategory(model, { merchant: 'PAYMENT MERCHANT', amountPaise: 600 });
  const large = suggestCategory(model, { merchant: 'PAYMENT MERCHANT', amountPaise: 600000 });
  assert.ok(small);
  assert.ok(large);
  assert.equal(small.category, 'Small');
  assert.equal(large.category, 'Large');
  assert.ok(small.signals.matchedTokens.includes('amt:2'));
  assert.ok(large.signals.matchedTokens.includes('amt:5'));
});

test('unseen merchant with valid amount returns deterministic result with no matched merchant tokens', () => {
  const model = trainCategoryModel([
    ex('SWIGGY', 'Food', 25000),
    ex('AMAZON', 'Shopping', 90000),
  ]);
  const a = suggestCategory(model, { merchant: 'ZZZZQ', amountPaise: 12345 });
  const b = suggestCategory(model, { merchant: 'ZZZZQ', amountPaise: 12345 });
  assert.deepEqual(a, b);
  assert.ok(a); // amount bucket is usable
  // no merchant token from "zzzzq" was seen in training
  const merchantLike = a.signals.matchedTokens.filter((t) => !t.startsWith('amt:'));
  assert.deepEqual(merchantLike, []);
});

test('empty model returns null', () => {
  const model = trainCategoryModel([]);
  assert.equal(suggestCategory(model, { merchant: 'SWIGGY', amountPaise: 1000 }), null);
});

test('blank merchant and no valid amount returns null', () => {
  const model = trainCategoryModel([ex('SWIGGY', 'Food', 1000)]);
  assert.equal(suggestCategory(model, { merchant: '   ', amountPaise: 0 }), null);
  assert.equal(suggestCategory(model, { merchant: '!!!', amountPaise: -5 }), null);
});

test('invalid examples are filtered', () => {
  const model = trainCategoryModel([
    ex('', 'Food', 1000),
    ex('SWIGGY', '', 1000),
    ex('SWIGGY', 'Food', 0),
    ex('SWIGGY', 'Food', -1),
    ex('SWIGGY', 'Food', 1.5),
    ex('SWIGGY', 'Food', Number.MAX_SAFE_INTEGER + 1),
    ex('OK', 'Food', 1000),
  ]);
  assert.equal(model.totalExamples, 1);
  assert.deepEqual(model.categories, ['Food']);
});

test('deterministic tie-break: higher category count then category asc', () => {
  // Construct tie: two categories with same tokens/scores but different counts
  const model = trainCategoryModel([
    ex('ACME SHOP', 'Zeta', 1000),
    ex('ACME SHOP', 'Zeta', 1000),
    ex('ACME SHOP', 'Alpha', 1000),
  ]);
  const s = suggestCategory(model, { merchant: 'ACME SHOP', amountPaise: 1000 });
  assert.ok(s);
  // Zeta has higher count (2) vs Alpha (1) so Zeta wins despite alpha asc
  assert.equal(s.category, 'Zeta');
});

test('deterministic tie-break by name when counts equal', () => {
  const model = trainCategoryModel([
    ex('ACME SHOP', 'Zeta', 1000),
    ex('ACME SHOP', 'Alpha', 1000),
  ]);
  const s = suggestCategory(model, { merchant: 'ACME SHOP', amountPaise: 1000 });
  assert.ok(s);
  assert.equal(s.category, 'Alpha');
});

test('frozen inputs not mutated and addExamples is immutable', () => {
  const ex1 = Object.freeze({ merchant: 'SWIGGY', amountPaise: 1000, category: 'Food' });
  const ex2 = Object.freeze({ merchant: 'AMAZON', amountPaise: 2000, category: 'Shopping' });
  const examples = Object.freeze([ex1, ex2]);
  const m1 = trainCategoryModel(examples);
  const m1Snap = JSON.stringify(m1);
  const m2 = addExamples(m1, [Object.freeze({ merchant: 'UBER', amountPaise: 500, category: 'Transport' })]);
  assert.notEqual(m1, m2);
  assert.equal(JSON.stringify(m1), m1Snap); // original unchanged
  assert.equal(m2.totalExamples, 3);
  assert.equal(m1.totalExamples, 2);
});

test('JSON round-trip gives same suggestion', () => {
  const model = trainCategoryModel([
    ex('SWIGGY', 'Food', 25000),
    ex('AMAZON', 'Shopping', 90000),
    ex('UBER', 'Transport', 15000),
  ]);
  const input = { merchant: 'SWIGGY', amountPaise: 22000 };
  const before = suggestCategory(model, input);
  const rt = JSON.parse(JSON.stringify(model));
  const after = suggestCategory(rt, input);
  assert.deepEqual(after, before);
});

test('merchant token CONSTRUCTOR is counted as an own numeric token, not inherited function', () => {
  const model = trainCategoryModel([
    ex('CONSTRUCTOR SHOP', 'Food', 10000),
    ex('CONSTRUCTOR DEPOT', 'Food', 11000),
    ex('AMAZON PAY', 'Shopping', 90000),
  ]);
  assert.equal(Object.prototype.hasOwnProperty.call(model.tokenCounts.Food, 'constructor'), true);
  assert.equal(typeof model.tokenCounts.Food.constructor, 'number');
  assert.equal(model.tokenCounts.Food.constructor, 2);
  const s = suggestCategory(model, { merchant: 'CONSTRUCTOR SHOP', amountPaise: 10000 });
  assert.ok(s);
  assert.equal(s.category, 'Food');
  assert.ok(Number.isFinite(s.confidence) && s.confidence > 0.5, `confidence ${s.confidence}`);
  assert.equal(s.signals.examplesForCategory, 2);
});

test('inherited-name categories constructor/toString/__proto__ enter model correctly', () => {
  const model = trainCategoryModel([
    ex('ALPHA MERCHANT', 'constructor', 10000),
    ex('BRAVO MERCHANT', 'toString', 20000),
    ex('CHARLIE MERCHANT', '__proto__', 30000),
    ex('SWIGGY', 'Food', 25000),
  ]);
  for (const cat of ['constructor', 'toString', '__proto__']) {
    assert.ok(model.categories.includes(cat), `categories missing ${cat}: ${model.categories}`);
    assert.equal(Object.prototype.hasOwnProperty.call(model.categoryCounts, cat), true, cat);
    assert.equal(model.categoryCounts[cat], 1, cat);
    assert.equal(Object.prototype.hasOwnProperty.call(model.amountSums, cat), true, cat);
    assert.equal(typeof model.amountSums[cat], 'number', cat);
    assert.equal(Object.prototype.hasOwnProperty.call(model.tokenCounts, cat), true, cat);
    assert.equal(typeof model.tokenCounts[cat], 'object', cat);
  }
  assert.equal(model.amountSums['__proto__'], 30000);
  assert.equal(model.tokenCounts['__proto__'].charlie, 1);
  assert.equal(model.tokenCounts.constructor.alpha, 1);
  assert.equal(model.tokenCounts.toString.bravo, 1);
  assert.equal(Object.getPrototypeOf(model.categoryCounts), Object.prototype);
  assert.equal(Object.getPrototypeOf(model.tokenCounts), Object.prototype);

  const s = suggestCategory(model, { merchant: 'CHARLIE MERCHANT', amountPaise: 30000 });
  assert.ok(s);
  assert.equal(s.category, '__proto__');
  assert.equal(s.signals.examplesForCategory, 1);
  assert.ok(Number.isFinite(s.confidence) && s.confidence > 0, `confidence ${s.confidence}`);

  const rt = JSON.parse(JSON.stringify(model));
  const s2 = suggestCategory(rt, { merchant: 'CHARLIE MERCHANT', amountPaise: 30000 });
  assert.deepEqual(s2, s);

  // addExamples cloning must keep __proto__ as own property, not a prototype
  const grown = addExamples(model, [ex('CHARLIE SHOP', '__proto__', 31000)]);
  assert.equal(Object.prototype.hasOwnProperty.call(grown.categoryCounts, '__proto__'), true);
  assert.equal(grown.categoryCounts['__proto__'], 2);
  assert.equal(grown.tokenCounts['__proto__'].charlie, 2);
  assert.equal(Object.getPrototypeOf(grown.tokenCounts), Object.prototype);
});

test('absent CONSTRUCTOR token in suggest returns 0-count treatment, finite confidence', () => {
  const model = trainCategoryModel([
    ex('SWIGGY', 'Food', 25000),
    ex('AMAZON', 'Shopping', 90000),
  ]);
  const s = suggestCategory(model, { merchant: 'CONSTRUCTOR', amountPaise: 12345 });
  assert.ok(s);
  assert.ok(Number.isFinite(s.confidence), `confidence ${s.confidence}`);
  assert.ok(s.confidence > 0, `confidence ${s.confidence}`);
  assert.equal(s.signals.matchedTokens.includes('constructor'), false);
});

test('amountSums saturates at MAX_SAFE_INTEGER instead of overflowing', () => {
  const model = trainCategoryModel([
    ex('BIG SPEND', 'Food', Number.MAX_SAFE_INTEGER),
    ex('BIG SPEND', 'Food', Number.MAX_SAFE_INTEGER),
  ]);
  assert.equal(model.amountSums.Food, Number.MAX_SAFE_INTEGER);
  assert.equal(Number.isSafeInteger(model.amountSums.Food), true);

  const grown = addExamples(model, [ex('BIG SPEND', 'Food', Number.MAX_SAFE_INTEGER)]);
  assert.equal(grown.amountSums.Food, Number.MAX_SAFE_INTEGER);
  assert.equal(Number.isSafeInteger(grown.amountSums.Food), true);
  assert.equal(grown.categoryCounts.Food, 3);
});
