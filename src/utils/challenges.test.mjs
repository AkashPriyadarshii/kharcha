import test from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { classifyChallengeDays, challengeProgressPct } from './challenges.ts';

function local(year, month, day, hour = 12) {
  return new Date(year, month - 1, day, hour).getTime();
}

function kinds(result) {
  return result.days.map((d) => d.kind);
}

function keys(result) {
  return result.days.map((d) => d.dateKey);
}

test('challenges: all-clean month counts every past day and streak', () => {
  const r = classifyChallengeDays({
    startMs: local(2026, 1, 1),
    endMs: local(2026, 1, 31),
    dailySpendPaise: {},
    dailyLimitPaise: 10000,
    graceDaysAllowed: 1,
    nowMs: local(2026, 2, 1),
  });
  assert.notEqual(r, null);
  assert.equal(r.days.length, 31);
  assert.equal(r.cleanDays, 31);
  assert.equal(r.graceUsed, 0);
  assert.equal(r.failed, false);
  assert.equal(r.longestCleanStreak, 31);
  assert.equal(r.days[0].dateKey, '2026-01-01');
  assert.equal(r.days[30].dateKey, '2026-01-31');
  assert.ok(kinds(r).every((k) => k === 'clean'));
  assert.equal(challengeProgressPct(r, r.days.length), 100);
});

test('challenges: grace absorbs first overspend chronologically, second fails when grace=1', () => {
  const r = classifyChallengeDays({
    startMs: local(2026, 1, 1),
    endMs: local(2026, 1, 5),
    dailySpendPaise: { '2026-01-02': 20000, '2026-01-04': 20000 },
    dailyLimitPaise: 10000,
    graceDaysAllowed: 1,
    nowMs: local(2026, 1, 6),
  });
  assert.deepEqual(kinds(r), ['clean', 'grace', 'clean', 'spent', 'clean']);
  assert.equal(r.graceUsed, 1);
  assert.equal(r.failed, true);
  assert.equal(r.cleanDays, 3);
  assert.equal(r.longestCleanStreak, 1);
});

test('challenges: grace with no later overspend does not fail', () => {
  const r = classifyChallengeDays({
    startMs: local(2026, 1, 1),
    endMs: local(2026, 1, 3),
    dailySpendPaise: { '2026-01-02': 10001 },
    dailyLimitPaise: 10000,
    graceDaysAllowed: 1,
    nowMs: local(2026, 1, 4),
  });
  assert.deepEqual(kinds(r), ['clean', 'grace', 'clean']);
  assert.equal(r.failed, false);
  assert.equal(r.graceUsed, 1);
});

test('challenges: today is today-open, never clean, never grace, never fails', () => {
  const r = classifyChallengeDays({
    startMs: local(2026, 1, 1),
    endMs: local(2026, 1, 10),
    dailySpendPaise: {
      '2026-01-02': 20000,
      '2026-01-05': 999999,
      '2026-01-07': 999999,
    },
    dailyLimitPaise: 10000,
    graceDaysAllowed: 1,
    nowMs: local(2026, 1, 5, 9),
  });
  assert.equal(r.days[4].kind, 'today-open');
  assert.equal(r.days[4].dateKey, '2026-01-05');
  assert.deepEqual(kinds(r).slice(0, 4), ['clean', 'grace', 'clean', 'clean']);
  assert.deepEqual(kinds(r).slice(5), ['future', 'future', 'future', 'future', 'future']);
  assert.equal(r.cleanDays, 3);
  assert.equal(r.graceUsed, 1);
  assert.equal(r.failed, false);
});

test('challenges: future days are never clean even with missing spend', () => {
  const r = classifyChallengeDays({
    startMs: local(2026, 1, 1),
    endMs: local(2026, 1, 4),
    dailySpendPaise: {},
    dailyLimitPaise: 10000,
    graceDaysAllowed: 0,
    nowMs: local(2026, 1, 2),
  });
  assert.deepEqual(kinds(r), ['clean', 'today-open', 'future', 'future']);
  assert.equal(r.cleanDays, 1);
  assert.equal(r.longestCleanStreak, 1);
});

test('challenges: missing spend keys count as zero spend (clean for past days)', () => {
  const r = classifyChallengeDays({
    startMs: local(2026, 3, 1),
    endMs: local(2026, 3, 3),
    dailySpendPaise: { '2026-03-02': 5000 },
    dailyLimitPaise: 10000,
    graceDaysAllowed: 0,
    nowMs: local(2026, 3, 4),
  });
  assert.deepEqual(kinds(r), ['clean', 'clean', 'clean']);
  assert.equal(r.cleanDays, 3);
});

test('challenges: Map input is supported', () => {
  const r = classifyChallengeDays({
    startMs: local(2026, 1, 1),
    endMs: local(2026, 1, 2),
    dailySpendPaise: new Map([['2026-01-01', 10001]]),
    dailyLimitPaise: 10000,
    graceDaysAllowed: 1,
    nowMs: local(2026, 1, 3),
  });
  assert.deepEqual(kinds(r), ['grace', 'clean']);
});

test('challenges: limit boundary - spend == limit is clean, limit+1 is grace then spent', () => {
  const r = classifyChallengeDays({
    startMs: local(2026, 1, 1),
    endMs: local(2026, 1, 3),
    dailySpendPaise: {
      '2026-01-01': 10000,
      '2026-01-02': 10001,
      '2026-01-03': 10001,
    },
    dailyLimitPaise: 10000,
    graceDaysAllowed: 1,
    nowMs: local(2026, 1, 4),
  });
  assert.deepEqual(kinds(r), ['clean', 'grace', 'spent']);
  assert.equal(r.failed, true);
  assert.equal(r.cleanDays, 1);
});

test('challenges: grace resets clean streak; streak counts clean days only', () => {
  const r = classifyChallengeDays({
    startMs: local(2026, 1, 1),
    endMs: local(2026, 1, 6),
    dailySpendPaise: { '2026-01-03': 20000 },
    dailyLimitPaise: 10000,
    graceDaysAllowed: 1,
    nowMs: local(2026, 1, 7),
  });
  assert.deepEqual(kinds(r), ['clean', 'clean', 'grace', 'clean', 'clean', 'clean']);
  assert.equal(r.longestCleanStreak, 3);
  assert.equal(r.cleanDays, 5);
  assert.equal(r.failed, false);
});

test('challenges: spent day also resets clean streak', () => {
  const r = classifyChallengeDays({
    startMs: local(2026, 1, 1),
    endMs: local(2026, 1, 5),
    dailySpendPaise: { '2026-01-03': 20000 },
    dailyLimitPaise: 10000,
    graceDaysAllowed: 0,
    nowMs: local(2026, 1, 6),
  });
  assert.deepEqual(kinds(r), ['clean', 'clean', 'spent', 'clean', 'clean']);
  assert.equal(r.longestCleanStreak, 2);
  assert.equal(r.failed, true);
});

test('challenges: month-boundary window Jan30-Feb2 iterates local calendar days', () => {
  const r = classifyChallengeDays({
    startMs: local(2026, 1, 30),
    endMs: local(2026, 2, 2),
    dailySpendPaise: {},
    dailyLimitPaise: 10000,
    graceDaysAllowed: 0,
    nowMs: local(2026, 2, 3),
  });
  assert.deepEqual(keys(r), ['2026-01-30', '2026-01-31', '2026-02-01', '2026-02-02']);
  assert.equal(r.cleanDays, 4);
  assert.equal(r.longestCleanStreak, 4);
});

test('challenges: leap Feb29 2024 window is valid', () => {
  const r = classifyChallengeDays({
    startMs: local(2024, 2, 28),
    endMs: local(2024, 3, 1),
    dailySpendPaise: { '2024-02-29': 10000 },
    dailyLimitPaise: 10000,
    graceDaysAllowed: 0,
    nowMs: local(2024, 3, 2),
  });
  assert.notEqual(r, null);
  assert.deepEqual(keys(r), ['2024-02-28', '2024-02-29', '2024-03-01']);
  assert.equal(r.cleanDays, 3);
});

test('challenges: non-leap Feb has no Feb29', () => {
  const r = classifyChallengeDays({
    startMs: local(2026, 2, 28),
    endMs: local(2026, 3, 1),
    dailySpendPaise: {},
    dailyLimitPaise: 10000,
    graceDaysAllowed: 0,
    nowMs: local(2026, 3, 2),
  });
  assert.deepEqual(keys(r), ['2026-02-28', '2026-03-01']);
});

test('challenges: graceDaysAllowed equal to total days is valid', () => {
  const r = classifyChallengeDays({
    startMs: local(2026, 1, 1),
    endMs: local(2026, 1, 3),
    dailySpendPaise: {
      '2026-01-01': 20000,
      '2026-01-02': 20000,
      '2026-01-03': 20000,
    },
    dailyLimitPaise: 10000,
    graceDaysAllowed: 3,
    nowMs: local(2026, 1, 4),
  });
  assert.deepEqual(kinds(r), ['grace', 'grace', 'grace']);
  assert.equal(r.graceUsed, 3);
  assert.equal(r.failed, false);
  assert.equal(r.cleanDays, 0);
  assert.equal(r.longestCleanStreak, 0);
});

test('challenges: single-day window entirely today is today-open', () => {
  const r = classifyChallengeDays({
    startMs: local(2026, 1, 1, 0),
    endMs: local(2026, 1, 1, 23),
    dailySpendPaise: { '2026-01-01': 0 },
    dailyLimitPaise: 10000,
    graceDaysAllowed: 0,
    nowMs: local(2026, 1, 1, 12),
  });
  assert.deepEqual(kinds(r), ['today-open']);
  assert.equal(r.cleanDays, 0);
  assert.equal(r.failed, false);
});

test('challenges: invalid inputs return null', () => {
  const valid = {
    startMs: local(2026, 1, 1),
    endMs: local(2026, 1, 3),
    dailySpendPaise: {},
    dailyLimitPaise: 10000,
    graceDaysAllowed: 1,
    nowMs: local(2026, 1, 4),
  };
  const cases = [
    ['null input', null],
    ['end before start', { ...valid, startMs: local(2026, 1, 3), endMs: local(2026, 1, 1) }],
    ['NaN start', { ...valid, startMs: NaN }],
    ['Infinity end', { ...valid, endMs: Infinity }],
    ['NaN now', { ...valid, nowMs: NaN }],
    ['infinite now', { ...valid, nowMs: -Infinity }],
    ['date out of range', { ...valid, startMs: 1e20 }],
    ['zero limit', { ...valid, dailyLimitPaise: 0 }],
    ['negative limit', { ...valid, dailyLimitPaise: -100 }],
    ['fractional limit', { ...valid, dailyLimitPaise: 100.5 }],
    ['unsafe limit', { ...valid, dailyLimitPaise: Number.MAX_SAFE_INTEGER + 1 }],
    ['NaN limit', { ...valid, dailyLimitPaise: NaN }],
    ['negative grace', { ...valid, graceDaysAllowed: -1 }],
    ['fractional grace', { ...valid, graceDaysAllowed: 0.5 }],
    ['grace greater than total days', { ...valid, graceDaysAllowed: 4 }],
    ['null spend map', { ...valid, dailySpendPaise: null }],
  ];
  for (const [name, input] of cases) {
    assert.equal(classifyChallengeDays(input), null, name);
  }
});

test('challenges: invalid spend value on a past day returns null', () => {
  const base = {
    startMs: local(2026, 1, 1),
    endMs: local(2026, 1, 2),
    dailyLimitPaise: 10000,
    graceDaysAllowed: 1,
    nowMs: local(2026, 1, 3),
  };
  for (const bad of [-1, NaN, Infinity, 100.5, '100']) {
    assert.equal(
      classifyChallengeDays({ ...base, dailySpendPaise: { '2026-01-01': bad } }),
      null,
      `spend=${String(bad)}`,
    );
  }
});

test('challenges: DST-skipped midnight resets cursor to each new local boundary (Africa/Cairo)', () => {
  // Africa/Cairo springs forward at Apr 24 2026 00:00 -> 01:00. A cursor that
  // retains its hour via setDate stays at 01:00 on later days, misclassifying
  // Apr 27 as future and dropping Apr 28. Run in a child with TZ set.
  const href = new URL('./challenges.ts', import.meta.url).href;
  const code = `
    const { classifyChallengeDays } = await import(${JSON.stringify(href)});
    const local = (y, m, day, hour = 12) => new Date(y, m - 1, day, hour).getTime();
    const r = classifyChallengeDays({
      startMs: local(2026, 4, 22), endMs: local(2026, 4, 28),
      dailySpendPaise: {}, dailyLimitPaise: 10000, graceDaysAllowed: 0,
      nowMs: local(2026, 4, 27),
    });
    console.log(JSON.stringify(r));
  `;
  const out = execFileSync(process.execPath, ['--input-type=module', '-e', code], {
    encoding: 'utf8',
    env: { ...process.env, TZ: 'Africa/Cairo' },
  });
  const r = JSON.parse(out);
  assert.equal(r.days.length, 7);
  assert.deepEqual(keys(r), [
    '2026-04-22', '2026-04-23', '2026-04-24', '2026-04-25', '2026-04-26', '2026-04-27', '2026-04-28',
  ]);
  assert.deepEqual(kinds(r), ['clean', 'clean', 'clean', 'clean', 'clean', 'today-open', 'future']);
});

test('challenges: progress pct floors (2/3 -> 66, 996/1000 -> 99)', () => {
  const r = classifyChallengeDays({
    startMs: local(2026, 1, 1),
    endMs: local(2026, 1, 3),
    dailySpendPaise: { '2026-01-03': 20000 },
    dailyLimitPaise: 10000,
    graceDaysAllowed: 0,
    nowMs: local(2026, 1, 4),
  });
  assert.equal(r.cleanDays, 2);
  assert.equal(challengeProgressPct(r, 3), 66);
  assert.equal(challengeProgressPct({ cleanDays: 996 }, 1000), 99);
  assert.equal(challengeProgressPct({ cleanDays: 0 }, 7), 0);
  assert.equal(challengeProgressPct({ cleanDays: 7 }, 7), 100);
  assert.equal(challengeProgressPct({ cleanDays: 1 }, 3), 33);
});

test('challenges: progress pct invalid inputs return null', () => {
  assert.equal(challengeProgressPct(null, 3), null);
  assert.equal(challengeProgressPct(undefined, 3), null);
  assert.equal(challengeProgressPct({ cleanDays: 1 }, 0), null);
  assert.equal(challengeProgressPct({ cleanDays: 1 }, -3), null);
  assert.equal(challengeProgressPct({ cleanDays: 1 }, 2.5), null);
  assert.equal(challengeProgressPct({ cleanDays: 1 }, NaN), null);
  assert.equal(challengeProgressPct({ cleanDays: -1 }, 3), null);
  assert.equal(challengeProgressPct({ cleanDays: 1.5 }, 3), null);
  assert.equal(challengeProgressPct({ cleanDays: 4 }, 3), null);
  assert.equal(challengeProgressPct({}, 3), null);
});
