import test from 'node:test';
import assert from 'node:assert/strict';
import { computeGoalProgress, goalMonthlyPace } from './goalProgress.ts';

const NOW = 1_700_000_000_000;
const c = (txId, amountPaise, timestampMs = NOW - 1000) => ({ txId, amountPaise, timestampMs });

test('computeGoalProgress: sums counted contributions, floored pct, remaining', () => {
  const r = computeGoalProgress(
    { targetPaise: 10000, contributions: [c('a', 2500), c('b', 1500, NOW)] },
    NOW,
  );
  assert.deepEqual(r, { savedPaise: 4000, remainingPaise: 6000, pctFloored: 40, capped: false });
});

test('computeGoalProgress: pct floored at every boundary (99.9 -> 99, never 100)', () => {
  assert.equal(
    computeGoalProgress({ targetPaise: 1000, contributions: [c('a', 999)] }, NOW)?.pctFloored,
    99,
  );
  assert.equal(
    computeGoalProgress({ targetPaise: 1000, contributions: [c('a', 990)] }, NOW)?.pctFloored,
    99,
  );
  assert.equal(
    computeGoalProgress({ targetPaise: 1000, contributions: [c('a', 989)] }, NOW)?.pctFloored,
    98,
  );
  assert.equal(
    computeGoalProgress({ targetPaise: 3, contributions: [c('a', 2)] }, NOW)?.pctFloored,
    66,
  );
  assert.equal(
    computeGoalProgress({ targetPaise: 1000, contributions: [c('a', 1)] }, NOW)?.pctFloored,
    0,
  );
});

test('computeGoalProgress: empty contributions is a known 0%, not null', () => {
  assert.deepEqual(computeGoalProgress({ targetPaise: 5000, contributions: [] }, NOW), {
    savedPaise: 0,
    remainingPaise: 5000,
    pctFloored: 0,
    capped: false,
  });
});

test('computeGoalProgress: raw sum over target caps saved at target, capped=true', () => {
  assert.deepEqual(
    computeGoalProgress({ targetPaise: 1000, contributions: [c('a', 700), c('b', 700)] }, NOW),
    { savedPaise: 1000, remainingPaise: 0, pctFloored: 100, capped: true },
  );
});

test('computeGoalProgress: raw sum exactly at target is funded but capped=false', () => {
  assert.deepEqual(
    computeGoalProgress({ targetPaise: 1000, contributions: [c('a', 400), c('b', 600)] }, NOW),
    { savedPaise: 1000, remainingPaise: 0, pctFloored: 100, capped: false },
  );
});

test('computeGoalProgress: future-dated contributions count toward nothing (not saved, not capped)', () => {
  const r = computeGoalProgress(
    {
      targetPaise: 1000,
      contributions: [c('past', 100), c('future', 999999, NOW + 1)],
    },
    NOW,
  );
  assert.deepEqual(r, { savedPaise: 100, remainingPaise: 900, pctFloored: 10, capped: false });
});

test('computeGoalProgress: timestamp exactly at nowMs counts; after nowMs does not', () => {
  const r = computeGoalProgress(
    { targetPaise: 1000, contributions: [c('at', 100, NOW), c('after', 100, NOW + 1)] },
    NOW,
  );
  assert.equal(r?.savedPaise, 100);
});

test('computeGoalProgress: invalid amounts/timestamps/ids are skipped individually, valid ones still count', () => {
  const r = computeGoalProgress(
    {
      targetPaise: 10000,
      contributions: [
        c('ok', 1000),
        c('zero', 0),
        c('neg', -500),
        c('frac-amt', 1.5),
        c('nan-amt', NaN),
        c('inf-amt', Infinity),
        c('unsafe-amt', 2 ** 53),
        c('frac-ts', 1000, NOW - 0.5),
        c('nan-ts', 1000, NaN),
        c('', 1000),
        { txId: 42, amountPaise: 1000, timestampMs: NOW - 1 },
        null,
        undefined,
        'junk',
        {},
      ],
    },
    NOW,
  );
  assert.deepEqual(r, { savedPaise: 1000, remainingPaise: 9000, pctFloored: 10, capped: false });
});

test('computeGoalProgress: invalid targetPaise -> null (never a fake 0%)', () => {
  for (const targetPaise of [0, -100, 1.5, NaN, Infinity, 2 ** 53, undefined]) {
    assert.equal(computeGoalProgress({ targetPaise, contributions: [c('a', 100)] }, NOW), null);
  }
});

test('computeGoalProgress: invalid nowMs -> null', () => {
  for (const nowMs of [NaN, Infinity, -Infinity, 1.5, undefined]) {
    assert.equal(computeGoalProgress({ targetPaise: 1000, contributions: [] }, nowMs), null);
  }
});

test('computeGoalProgress: malformed goal/contributions shape -> null', () => {
  assert.equal(computeGoalProgress(null, NOW), null);
  assert.equal(computeGoalProgress(undefined, NOW), null);
  assert.equal(computeGoalProgress({ targetPaise: 1000 }, NOW), null);
  assert.equal(computeGoalProgress({ targetPaise: 1000, contributions: 'nope' }, NOW), null);
  assert.equal(computeGoalProgress({ targetPaise: 1000, contributions: null }, NOW), null);
});

test('computeGoalProgress: duplicate txId counts once, first occurrence wins', () => {
  const r = computeGoalProgress(
    { targetPaise: 10000, contributions: [c('a', 600), c('a', 400), c('b', 100)] },
    NOW,
  );
  assert.equal(r?.savedPaise, 700);
});

test('computeGoalProgress: duplicate txId whose first occurrence is future-dated still blocks the later one', () => {
  const r = computeGoalProgress(
    {
      targetPaise: 10000,
      contributions: [c('a', 5000, NOW + 5000), c('a', 600)],
    },
    NOW,
  );
  assert.equal(r?.savedPaise, 0);
});

test('computeGoalProgress: duplicate txId whose first occurrence has an invalid amount still blocks the later one', () => {
  const r = computeGoalProgress(
    { targetPaise: 10000, contributions: [c('a', -1), c('a', 600)] },
    NOW,
  );
  assert.equal(r?.savedPaise, 0);
});

test('computeGoalProgress: huge safe-int amounts cap without overflow; pct stays exact via BigInt', () => {
  const MAX = Number.MAX_SAFE_INTEGER;
  const capped = computeGoalProgress(
    { targetPaise: MAX, contributions: [c('a', MAX), c('b', MAX)] },
    NOW,
  );
  assert.deepEqual(capped, {
    savedPaise: MAX,
    remainingPaise: 0,
    pctFloored: 100,
    capped: true,
  });
  // (MAX-1)*100/MAX = 99.999... -> 99. Float (saved/target*100) can round this to 100.
  const nearFull = computeGoalProgress(
    { targetPaise: MAX, contributions: [c('a', MAX - 1)] },
    NOW,
  );
  assert.equal(nearFull?.pctFloored, 99);
  assert.equal(nearFull?.capped, false);
});

test('computeGoalProgress: frozen inputs are not mutated', () => {
  const contributions = Object.freeze([Object.freeze(c('a', 2500)), Object.freeze(c('b', 500))]);
  const goal = Object.freeze({ targetPaise: 10000, contributions });
  const before = JSON.stringify(goal);
  const r = computeGoalProgress(goal, NOW);
  assert.equal(r?.savedPaise, 3000);
  assert.equal(JSON.stringify(goal), before);
});

test('goalMonthlyPace: ceil(requirement/months) with exact division not ceiled up', () => {
  assert.equal(goalMonthlyPace({ savedPaise: 0, targetPaise: 10000, monthsLeft: 3 }), 3334);
  assert.equal(goalMonthlyPace({ savedPaise: 0, targetPaise: 10000, monthsLeft: 2 }), 5000);
  assert.equal(goalMonthlyPace({ savedPaise: 5000, targetPaise: 10000, monthsLeft: 5 }), 1000);
  assert.equal(goalMonthlyPace({ savedPaise: 0, targetPaise: 10000, monthsLeft: 1 }), 10000);
  // Tiny remainder still ceils to a positive 1 paise/month.
  assert.equal(goalMonthlyPace({ savedPaise: 9999, targetPaise: 10000, monthsLeft: 12 }), 1);
});

test('goalMonthlyPace: already funded (saved >= target) -> 0 with valid months', () => {
  assert.equal(goalMonthlyPace({ savedPaise: 10000, targetPaise: 10000, monthsLeft: 6 }), 0);
  assert.equal(goalMonthlyPace({ savedPaise: 15000, targetPaise: 10000, monthsLeft: 6 }), 0);
});

test('goalMonthlyPace: monthsLeft 0 / negative / fractional / non-finite -> null', () => {
  for (const monthsLeft of [0, -1, 1.5, NaN, Infinity, undefined]) {
    assert.equal(goalMonthlyPace({ savedPaise: 0, targetPaise: 10000, monthsLeft }), null);
  }
});

test('goalMonthlyPace: invalid target/saved -> null', () => {
  for (const targetPaise of [0, -5, 1.5, NaN, Infinity, 2 ** 53]) {
    assert.equal(goalMonthlyPace({ savedPaise: 0, targetPaise, monthsLeft: 3 }), null);
  }
  for (const savedPaise of [-1, 1.5, NaN, Infinity, 2 ** 53, undefined]) {
    assert.equal(goalMonthlyPace({ savedPaise, targetPaise: 10000, monthsLeft: 3 }), null);
  }
});

test('goalMonthlyPace: malformed input -> null; funded shortcut does not mask invalid monthsLeft', () => {
  assert.equal(goalMonthlyPace(null), null);
  assert.equal(goalMonthlyPace(undefined), null);
  assert.equal(goalMonthlyPace({ savedPaise: 10000, targetPaise: 10000, monthsLeft: 0 }), null);
});

test('goalMonthlyPace: huge values ceil exactly (no float overflow)', () => {
  const MAX = Number.MAX_SAFE_INTEGER;
  // ceil(MAX/2) = 2^52
  assert.equal(
    goalMonthlyPace({ savedPaise: 0, targetPaise: MAX, monthsLeft: 2 }),
    4503599627370496,
  );
  assert.equal(goalMonthlyPace({ savedPaise: MAX - 1, targetPaise: MAX, monthsLeft: 1 }), 1);
});

test('goalMonthlyPace: frozen input is not mutated', () => {
  const input = Object.freeze({ savedPaise: 2500, targetPaise: 10000, monthsLeft: 3 });
  assert.equal(goalMonthlyPace(input), 2500);
  assert.deepEqual({ ...input }, { savedPaise: 2500, targetPaise: 10000, monthsLeft: 3 });
});
