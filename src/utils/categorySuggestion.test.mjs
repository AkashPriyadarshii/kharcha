import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildCategoryModel,
  suggestFor,
  PRESELECT_CONFIDENCE,
  PRESELECT_MIN_EXAMPLES,
  HINT_CONFIDENCE,
  HINT_MIN_EXAMPLES,
  MIN_TOTAL_EXAMPLES,
} from './categorySuggestion.ts';

function tx(overrides = {}) {
  return {
    id: 1,
    merchant: 'SWIGGY BANGALORE',
    category: 'Food',
    amountPaise: 25000,
    isIncome: false,
    needsReview: false,
    isDeleted: false,
    ...overrides,
  };
}

const VISIBLE = ['Food', 'Shopping', 'Transport', 'Health', 'Groceries'];

function strongTxs() {
  return [
    tx({ id: 1, merchant: 'SWIGGY BANGALORE', category: 'Food', amountPaise: 25000 }),
    tx({ id: 2, merchant: 'SWIGGY INSTAMART', category: 'Food', amountPaise: 18000 }),
    tx({ id: 3, merchant: 'SWIGGY STORE', category: 'Food', amountPaise: 20000 }),
    tx({ id: 4, merchant: 'SWIGGY MART', category: 'Food', amountPaise: 21000 }),
    tx({ id: 5, merchant: 'AMAZON PAY', category: 'Shopping', amountPaise: 90000 }),
    tx({ id: 6, merchant: 'FLIPKART', category: 'Shopping', amountPaise: 120000 }),
    tx({ id: 7, merchant: 'UBER TRIP', category: 'Transport', amountPaise: 15000 }),
  ];
}

test('corpus eligibility: only fully eligible expenses are trained', () => {
  const model = buildCategoryModel([
    tx({ id: 1 }),
    tx({ id: 2, merchant: 'SALARYCO', category: 'Food', isIncome: true }),
    tx({ id: 3, merchant: 'MYSTERY SHOP', category: 'Other' }),
    tx({ id: 4, merchant: 'BANK MOVE', category: 'Transfer' }),
    tx({ id: 5, merchant: 'PARSER LABEL', category: 'Shopping', needsReview: true }),
    tx({ id: 6, merchant: 'UPI Payment', category: 'Shopping' }),
    tx({ id: 7, merchant: 'ATM', category: 'Shopping' }),
    tx({ id: 8, merchant: 'ZERO STORE', category: 'Shopping', amountPaise: 0 }),
    tx({ id: 9, merchant: 'FRACTION STORE', category: 'Shopping', amountPaise: 150.5 }),
    tx({ id: 10, merchant: 'DELETED STORE', category: 'Shopping', isDeleted: true }),
  ]);
  assert.equal(model.totalExamples, 1);
  assert.deepEqual(model.categories, ['Food']);
  assert.equal(model.categoryCounts.Food, 1);
});

test('corpus eligibility: eligible rows accumulate per category', () => {
  const model = buildCategoryModel(strongTxs());
  assert.equal(model.totalExamples, 7);
  assert.equal(model.categoryCounts.Food, 4);
  assert.equal(model.categoryCounts.Shopping, 2);
  assert.equal(model.categoryCounts.Transport, 1);
});

test('excludeId drops the transaction being suggested for (no self-leak)', () => {
  const txs = [
    ...strongTxs(),
    tx({ id: 99, merchant: 'QUORUM ALPHA', category: 'Weird', amountPaise: 30000 }),
    tx({ id: 100, merchant: 'QUORUM BETA', category: 'Weird', amountPaise: 31000 }),
  ];
  const input = { merchant: 'QUORUM ALPHA', amountPaise: 30000, isIncome: false };
  const visible = [...VISIBLE, 'Weird'];

  const leaky = buildCategoryModel(txs);
  assert.equal(leaky.categoryCounts.Weird, 2);
  const leakedSuggestion = suggestFor(input, leaky, visible);
  assert.ok(leakedSuggestion);
  assert.equal(leakedSuggestion.category, 'Weird');

  const excluded = buildCategoryModel(txs, { excludeId: 99 });
  assert.equal(excluded.categoryCounts.Weird, 1);
  assert.equal(excluded.totalExamples, leaky.totalExamples - 1);
  assert.equal(suggestFor(input, excluded, visible), null);
});

test('amt-only matches are suppressed (requires a non-amt token)', () => {
  const model = buildCategoryModel(strongTxs());
  const s = suggestFor(
    { merchant: 'ZZZZQ UNSEEN', amountPaise: 22000, isIncome: false },
    model,
    VISIBLE,
  );
  assert.equal(s, null);
});

test('preselect tier: high confidence and enough examples', () => {
  assert.equal(PRESELECT_CONFIDENCE, 0.6);
  assert.equal(PRESELECT_MIN_EXAMPLES, 3);
  const model = buildCategoryModel(strongTxs());
  // Exact merchant match carries the `m:<normalized>` token (specificity gate).
  const s = suggestFor(
    { merchant: 'SWIGGY BANGALORE', amountPaise: 22000, isIncome: false },
    model,
    VISIBLE,
  );
  assert.ok(s);
  assert.equal(s.category, 'Food');
  assert.equal(s.tier, 'preselect');
  assert.ok(s.confidence >= PRESELECT_CONFIDENCE, `confidence ${s.confidence}`);
  assert.ok(s.signals.examplesForCategory >= PRESELECT_MIN_EXAMPLES);
  assert.ok(s.signals.matchedTokens.some((t) => t.startsWith('m:')));
});

test('preselect requires specificity: generic token + amt bucket saturation stays hint', () => {
  // Fuel Point (bucket 5) x80 -> Transport vs Coffee Point (bucket 4) x10 -> Coffee.
  // Tea Point @15000 lands in Coffee's amt bucket (4) and matches only the generic
  // `point` token, yet saturates to ~0.9997 confidence for Coffee.
  const txs = [
    ...Array.from({ length: 80 }, (_, i) =>
      tx({ id: i + 1, merchant: 'Fuel Point', category: 'Transport', amountPaise: 150000 }),
    ),
    ...Array.from({ length: 10 }, (_, i) =>
      tx({ id: 81 + i, merchant: 'Coffee Point', category: 'Coffee', amountPaise: 15000 }),
    ),
  ];
  const model = buildCategoryModel(txs);
  const s = suggestFor(
    { merchant: 'Tea Point', amountPaise: 15000, isIncome: false },
    model,
    ['Coffee', 'Transport'],
  );
  assert.ok(s);
  assert.equal(s.category, 'Coffee');
  assert.ok(s.confidence >= PRESELECT_CONFIDENCE, `confidence ${s.confidence}`);
  assert.ok(s.signals.examplesForCategory >= PRESELECT_MIN_EXAMPLES);
  assert.deepEqual(
    s.signals.matchedTokens.filter((t) => !t.startsWith('amt:')),
    ['point'],
  );
  assert.ok(!s.signals.matchedTokens.some((t) => t.startsWith('m:')));
  assert.equal(s.tier, 'hint');
});

test('hint tier: confidence in hint band with enough examples', () => {
  assert.equal(HINT_CONFIDENCE, 0.45);
  assert.equal(HINT_MIN_EXAMPLES, 2);
  const model = buildCategoryModel([
    tx({ id: 1, merchant: 'GAMMA ONE', category: 'Food', amountPaise: 20000 }),
    tx({ id: 2, merchant: 'GAMMA ONE', category: 'Food', amountPaise: 20000 }),
    tx({ id: 3, merchant: 'GAMMA ONE', category: 'Food', amountPaise: 20000 }),
    tx({ id: 4, merchant: 'DELTA TWO', category: 'Shopping', amountPaise: 90000 }),
    tx({ id: 5, merchant: 'EPSILON THREE', category: 'Transport', amountPaise: 15000 }),
    tx({ id: 6, merchant: 'ZETA FOUR', category: 'Health', amountPaise: 30000 }),
  ]);
  const s = suggestFor({ merchant: 'GAMMA', amountPaise: 22000, isIncome: false }, model, VISIBLE);
  assert.ok(s);
  assert.equal(s.category, 'Food');
  assert.equal(s.tier, 'hint');
  assert.ok(s.confidence >= HINT_CONFIDENCE && s.confidence < PRESELECT_CONFIDENCE, `confidence ${s.confidence}`);
});

test('hint tier: high confidence but too few examples for preselect', () => {
  const model = buildCategoryModel([
    tx({ id: 1, merchant: 'SWIGGY BANGALORE', category: 'Food', amountPaise: 25000 }),
    tx({ id: 2, merchant: 'SWIGGY INSTAMART', category: 'Food', amountPaise: 18000 }),
    tx({ id: 3, merchant: 'AMAZON PAY', category: 'Shopping', amountPaise: 90000 }),
    tx({ id: 4, merchant: 'FLIPKART', category: 'Shopping', amountPaise: 120000 }),
    tx({ id: 5, merchant: 'UBER TRIP', category: 'Transport', amountPaise: 15000 }),
    tx({ id: 6, merchant: 'OLA CAB', category: 'Transport', amountPaise: 14000 }),
  ]);
  const s = suggestFor({ merchant: 'SWIGGY', amountPaise: 22000, isIncome: false }, model, VISIBLE);
  assert.ok(s);
  assert.equal(s.tier, 'hint');
  assert.ok(s.signals.examplesForCategory >= HINT_MIN_EXAMPLES);
  assert.ok(s.signals.examplesForCategory < PRESELECT_MIN_EXAMPLES);
});

test('below hint thresholds returns null', () => {
  const model = buildCategoryModel([
    tx({ id: 1, merchant: 'ACME SHOP', category: 'Food', amountPaise: 10000 }),
    tx({ id: 2, merchant: 'ACME SHOP', category: 'Food', amountPaise: 10000 }),
    tx({ id: 3, merchant: 'ACME MART', category: 'Shopping', amountPaise: 10000 }),
    tx({ id: 4, merchant: 'ACME MART', category: 'Shopping', amountPaise: 10000 }),
    tx({ id: 5, merchant: 'ACME STORE', category: 'Transport', amountPaise: 10000 }),
    tx({ id: 6, merchant: 'ACME STORE', category: 'Transport', amountPaise: 10000 }),
    tx({ id: 7, merchant: 'OTHER THING', category: 'Health', amountPaise: 10000 }),
  ]);
  // 'ACME' alone: low confidence (~0.26) despite a matched token and 2 examples.
  assert.equal(
    suggestFor({ merchant: 'ACME', amountPaise: 10000, isIncome: false }, model, VISIBLE),
    null,
  );
});

test('gates: income, placeholder merchant, tiny model', () => {
  const model = buildCategoryModel(strongTxs());
  assert.equal(MIN_TOTAL_EXAMPLES, 5);
  assert.equal(
    suggestFor({ merchant: 'SWIGGY', amountPaise: 22000, isIncome: true }, model, VISIBLE),
    null,
  );
  assert.equal(
    suggestFor({ merchant: 'UPI Payment', amountPaise: 22000, isIncome: false }, model, VISIBLE),
    null,
  );
  const tiny = buildCategoryModel(strongTxs().slice(0, 4));
  assert.equal(tiny.totalExamples, 4);
  assert.equal(
    suggestFor({ merchant: 'SWIGGY', amountPaise: 22000, isIncome: false }, tiny, VISIBLE),
    null,
  );
});

test('gates: hidden or special categories never surface', () => {
  const model = buildCategoryModel(strongTxs());
  // Food not visible -> suppressed even though it wins outright.
  assert.equal(
    suggestFor(
      { merchant: 'SWIGGY', amountPaise: 22000, isIncome: false },
      model,
      ['Shopping', 'Transport'],
    ),
    null,
  );

  const special = buildCategoryModel([
    tx({ id: 1, merchant: 'SALARYCO PAY', category: 'Income', amountPaise: 500000 }),
    tx({ id: 2, merchant: 'SALARYCO PAY', category: 'Income', amountPaise: 500000 }),
    tx({ id: 3, merchant: 'SALARYCO PAY', category: 'Income', amountPaise: 500000 }),
    tx({ id: 4, merchant: 'AMAZON PAY', category: 'Shopping', amountPaise: 90000 }),
    tx({ id: 5, merchant: 'FLIPKART', category: 'Shopping', amountPaise: 120000 }),
    tx({ id: 6, merchant: 'UBER TRIP', category: 'Transport', amountPaise: 15000 }),
  ]);
  assert.equal(
    suggestFor(
      { merchant: 'SALARYCO', amountPaise: 500000, isIncome: false },
      special,
      [...VISIBLE, 'Income'],
    ),
    null,
  );
});

test('empty corpus and no-match merchant return null', () => {
  const empty = buildCategoryModel([]);
  assert.equal(empty.totalExamples, 0);
  assert.equal(
    suggestFor({ merchant: 'SWIGGY', amountPaise: 22000, isIncome: false }, empty, VISIBLE),
    null,
  );
  const model = buildCategoryModel(strongTxs());
  assert.equal(
    suggestFor({ merchant: 'NEVER SEEN ANYWHERE', amountPaise: 0, isIncome: false }, model, VISIBLE),
    null,
  );
  assert.equal(
    suggestFor({ merchant: '', amountPaise: 22000, isIncome: false }, model, VISIBLE),
    null,
  );
});

test('frozen inputs are not mutated and suggestions are deterministic', () => {
  const txs = Object.freeze(strongTxs().map((t) => Object.freeze({ ...t })));
  const snapshot = JSON.stringify(txs);
  const visible = Object.freeze([...VISIBLE]);
  const model = buildCategoryModel(txs);
  assert.equal(JSON.stringify(txs), snapshot);

  const input = Object.freeze({ merchant: 'SWIGGY', amountPaise: 22000, isIncome: false });
  const a = suggestFor(input, model, visible);
  const b = suggestFor(input, model, visible);
  assert.deepEqual(a, b);
  assert.ok(a);
  assert.equal(JSON.stringify(txs), snapshot);
});
