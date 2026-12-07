import test from 'node:test';
import assert from 'node:assert/strict';
import {
  computeCategoryBudgetStatus,
  computeCategoryBudgets,
} from './categoryBudgets.ts';

test('computeCategoryBudgetStatus: ok below 70%, warn at 70%-89%, over at >=90%', () => {
  const ok = computeCategoryBudgetStatus(69_400, 100_000);
  assert.equal(ok.status, 'ok');
  assert.equal(ok.pct, 69);

  const warnRounded70 = computeCategoryBudgetStatus(69_900, 100_000);
  assert.equal(warnRounded70.pct, 70);
  assert.equal(warnRounded70.status, 'warn');

  const overRounded90 = computeCategoryBudgetStatus(89_900, 100_000);
  assert.equal(overRounded90.pct, 90);
  assert.equal(overRounded90.status, 'over');

  const okStrict = computeCategoryBudgetStatus(50_000, 100_000);
  assert.equal(okStrict.status, 'ok');
  assert.equal(okStrict.pct, 50);

  const warnAt70 = computeCategoryBudgetStatus(70_000, 100_000);
  assert.equal(warnAt70.status, 'warn');
  assert.equal(warnAt70.pct, 70);

  const warnAt89 = computeCategoryBudgetStatus(89_400, 100_000);
  assert.equal(warnAt89.pct, 89);
  assert.equal(warnAt89.status, 'warn');

  const overAt90 = computeCategoryBudgetStatus(90_000, 100_000);
  assert.equal(overAt90.status, 'over');
  assert.equal(overAt90.pct, 90);

  const overAt120 = computeCategoryBudgetStatus(120_000, 100_000);
  assert.equal(overAt120.status, 'over');
  assert.equal(overAt120.pct, 120);
  assert.equal(overAt120.barPct, 100);
});

test('computeCategoryBudgetStatus: handles zero or negative limit safely', () => {
  const res = computeCategoryBudgetStatus(50_000, 0);
  assert.equal(res.status, 'ok');
  assert.equal(res.pct, 0);
  assert.equal(res.barPct, 0);
});

test('computeCategoryBudgets: computes entries for configured limits sorted by pct desc', () => {
  const items = computeCategoryBudgets(
    { Food: 95_000, Transport: 40_000, Shopping: 75_000 },
    { Food: 100_000, Transport: 100_000, Shopping: 100_000, Bills: 50_000 },
  );
  assert.equal(items.length, 4);
  assert.deepEqual(
    items.map((i) => [i.category, i.status, i.pct]),
    [
      ['Food', 'over', 95],
      ['Shopping', 'warn', 75],
      ['Transport', 'ok', 40],
      ['Bills', 'ok', 0],
    ],
  );
});
