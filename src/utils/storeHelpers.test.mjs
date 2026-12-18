import test from 'node:test';
import assert from 'node:assert/strict';
import {
  computeSmsDrainSinceMs,
  buildBackupPayload,
  extractBackupSettingsPatch,
  sanitizeCategoryLimits,
  sanitizeHomeBannerDismissedForPeriod,
  sanitizeGoals,
  sanitizeChallenges,
  sanitizeBudgets,
  effectiveBudgets,
  applyBudgetWriteThrough,
  nextFallbackIdBase,
  sanitizeAccounts,
  backfillAccountsFromHints,
  sanitizeConsciencePrefs,
  sanitizeInsightDismissals,
  insightDismissalKey,
  isInsightDismissed,
  sanitizeRules,
  applyRulesToPastTwoPass,
  sanitizeTrackedBills,
  sanitizeEvidenceSnippet,
  sanitizeOutcomeKind,
  sanitizeTxConfidence,
  sanitizeReviewReason,
  sanitizeTxGroupId,
  withSanitizedOutcomeFields,
  sanitizeCardBills,
  HOME_SECTION_IDS,
  HOME_LOCKED_SECTION_IDS,
  HOME_SECTION_LABELS,
  sanitizeHomeLayout,
  sanitizeNumberFormat,
  sanitizeDateFormat,
  sanitizeBackupIntervalHours,
  sanitizeCorrectionEventCounters,
  classifyCorrectionEvent,
  correctionFixRate,
  applyCorrectionEvent,
  DEFAULT_CORRECTION_EVENT_COUNTERS,
  isScheduledBackupDue,
  BACKUP_INTERVAL_MAX_HOURS,
  sanitizeBillRemindersOptIn,
  billReminderOverdueKey,
  sanitizeBillReminderOverdueFiredKeys,
  withBillReminderOverdueFiredKeys,
  BILL_REMINDER_OVERDUE_FIRED_KEYS_MAX,
} from './storeHelpers.ts';
import { accountKeyFor } from './accountKey.ts';

const DAY_MS = 24 * 60 * 60 * 1000;

test('computeSmsDrainSinceMs: uses 30d window when lastSmsSyncMs is null or invalid', () => {
  const now = 1_700_000_000_000;
  assert.equal(computeSmsDrainSinceMs(null, now), now - 30 * DAY_MS);
  assert.equal(computeSmsDrainSinceMs(0, now), now - 30 * DAY_MS);
  assert.equal(computeSmsDrainSinceMs(-100, now), now - 30 * DAY_MS);
  assert.equal(computeSmsDrainSinceMs(Number.NaN, now), now - 30 * DAY_MS);
});

test('computeSmsDrainSinceMs: subtracts 60s overlap from lastSmsSyncMs and clamps to 30d floor', () => {
  const now = 1_700_000_000_000;
  const recent = now - 5 * 60 * 1000;
  assert.equal(computeSmsDrainSinceMs(recent, now), recent - 60_000);

  const stale = now - 45 * DAY_MS;
  assert.equal(computeSmsDrainSinceMs(stale, now), now - 30 * DAY_MS);

  const future = now + 10 * DAY_MS;
  assert.equal(computeSmsDrainSinceMs(future, now), now - 30 * DAY_MS);
});

test('buildBackupPayload: includes categoryLimitsPaise, themeMode, stealth, hapticsEnabled', () => {
  const payload = buildBackupPayload({
    monthlyLimitPaise: 500_000,
    categoryLimitsPaise: { Food: 100_000 },
    themeMode: 'light',
    stealth: true,
    hapticsEnabled: false,
    transactions: [],
  });
  assert.equal(payload.version, 1);
  assert.equal(payload.monthlyLimitPaise, 500_000);
  assert.deepEqual(payload.categoryLimitsPaise, { Food: 100_000 });
  assert.equal(payload.themeMode, 'light');
  assert.equal(payload.stealth, true);
  assert.equal(payload.hapticsEnabled, false);
  assert.deepEqual(payload.transactions, []);
  assert.equal(typeof payload.exportedAt, 'string');
});

test('extractBackupSettingsPatch: restores optional settings when present and valid, preserves current otherwise', () => {
  const current = {
    monthlyLimitPaise: 3_000_000,
    categoryLimitsPaise: { Travel: 50_000 },
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
  };

  const restored = extractBackupSettingsPatch(
    {
      monthlyLimitPaise: 1_200_000,
      categoryLimitsPaise: { Food: 80_000, Bad: -10, Zero: 0 },
      themeMode: 'light',
      stealth: true,
      hapticsEnabled: false,
    },
    current
  );
  assert.equal(restored.monthlyLimitPaise, 1_200_000);
  assert.deepEqual(restored.categoryLimitsPaise, { Food: 80_000 });
  assert.equal(restored.themeMode, 'light');
  assert.equal(restored.stealth, true);
  assert.equal(restored.hapticsEnabled, false);

  const fallback = extractBackupSettingsPatch({}, current);
  assert.deepEqual(fallback, current);
});

test('sanitizeCategoryLimits: handles null, arrays, NaN, and Infinity', () => {
  assert.equal(sanitizeCategoryLimits(null), null);
  assert.equal(sanitizeCategoryLimits([]), null);
  assert.deepEqual(
    sanitizeCategoryLimits({
      Food: 100_000,
      BadNaN: Number.NaN,
      BadInf: Number.POSITIVE_INFINITY,
      BadNegInf: Number.NEGATIVE_INFINITY,
    }),
    { Food: 100_000 }
  );
});

test('sanitizeHomeBannerDismissedForPeriod: trims strings, null for non-strings', () => {
  assert.equal(sanitizeHomeBannerDismissedForPeriod(' 2026-12 '), '2026-12');
  assert.equal(sanitizeHomeBannerDismissedForPeriod(''), '');
  assert.equal(sanitizeHomeBannerDismissedForPeriod(undefined), null);
  assert.equal(sanitizeHomeBannerDismissedForPeriod(202612), null);
  assert.equal(sanitizeHomeBannerDismissedForPeriod(null), null);
});

test('buildBackupPayload: home banner dismissal included only when non-empty', () => {
  const base = {
    monthlyLimitPaise: 500_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    transactions: [],
  };
  assert.equal('homeBannerDismissedForPeriod' in buildBackupPayload(base), false);
  assert.equal(
    buildBackupPayload({ ...base, homeBannerDismissedForPeriod: '' }).homeBannerDismissedForPeriod,
    undefined,
  );
  assert.equal(
    buildBackupPayload({ ...base, homeBannerDismissedForPeriod: '2026-12' }).homeBannerDismissedForPeriod,
    '2026-12',
  );
});

test('extractBackupSettingsPatch: home banner dismissal surfaces only when present and valid', () => {
  const current = {
    monthlyLimitPaise: 3_000_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    homeBannerDismissedForPeriod: '2026-11',
  };
  assert.equal(extractBackupSettingsPatch({}, current).homeBannerDismissedForPeriod, undefined);
  assert.equal(
    extractBackupSettingsPatch({ homeBannerDismissedForPeriod: 42 }, current).homeBannerDismissedForPeriod,
    undefined,
  );
  assert.equal(
    extractBackupSettingsPatch({ homeBannerDismissedForPeriod: '2026-12' }, current).homeBannerDismissedForPeriod,
    '2026-12',
  );
});

function makeGoal(id, overrides = {}) {
  return {
    id,
    name: `Goal ${id}`,
    targetPaise: 500_000,
    targetDateMs: null,
    createdAtMs: 1_700_000_000_000,
    linkedTxIds: [],
    active: true,
    ...overrides,
  };
}

test('sanitizeGoals: trims, rounds dates, dedupes linked ids, keeps active=false', () => {
  assert.deepEqual(
    sanitizeGoals([
      {
        id: ' goal-1 ',
        name: ' Bike ',
        targetPaise: 500_000,
        targetDateMs: 1_700_000_000_000.6,
        createdAtMs: 1_700_000_000_123.4,
        linkedTxIds: ['t1', ' t1 ', 't2', 42, '', 't2'],
        active: false,
      },
    ]),
    [
      {
        id: 'goal-1',
        name: 'Bike',
        targetPaise: 500_000,
        targetDateMs: 1_700_000_000_001,
        createdAtMs: 1_700_000_000_123,
        linkedTxIds: ['t1', 't2'],
        active: false,
      },
    ],
  );
});

test('sanitizeGoals: defaults targetDateMs null, createdAtMs 0, active true, linked []', () => {
  assert.deepEqual(sanitizeGoals([{ id: 'g1', name: 'Trip', targetPaise: 100 }]), [
    {
      id: 'g1',
      name: 'Trip',
      targetPaise: 100,
      targetDateMs: null,
      createdAtMs: 0,
      linkedTxIds: [],
      active: true,
    },
  ]);
  // Non-finite / non-number targetDateMs becomes null, goal is kept.
  for (const bad of ['tomorrow', Number.NaN, Number.POSITIVE_INFINITY, {}]) {
    assert.equal(sanitizeGoals([makeGoal('g', { targetDateMs: bad })])[0].targetDateMs, null);
  }
  assert.equal(sanitizeGoals([makeGoal('g', { createdAtMs: 'x' })])[0].createdAtMs, 0);
  assert.equal(sanitizeGoals([makeGoal('g', { active: 'yes' })])[0].active, true);
});

test('sanitizeGoals: drops invalid rows and non-arrays; dup ids dropped', () => {
  assert.deepEqual(sanitizeGoals(null), []);
  assert.deepEqual(sanitizeGoals('goals'), []);
  assert.deepEqual(sanitizeGoals({}), []);
  const out = sanitizeGoals([
    null,
    'x',
    makeGoal('', {}),
    makeGoal('x'.repeat(81), {}),
    makeGoal('g-empty-name', { name: '   ' }),
    makeGoal('g-long-name', { name: 'a'.repeat(61) }),
    makeGoal('g-zero', { targetPaise: 0 }),
    makeGoal('g-neg', { targetPaise: -100 }),
    makeGoal('g-float', { targetPaise: 100.5 }),
    makeGoal('g-str', { targetPaise: '100' }),
    makeGoal('dup', { name: 'First' }),
    makeGoal('dup', { name: 'Second' }),
    makeGoal('ok', {}),
  ]);
  assert.deepEqual(
    out.map((g) => g.id),
    ['dup', 'ok'],
  );
  assert.equal(out[0].name, 'First');
});

test('sanitizeGoals: caps at 50 goals and 500 linked ids per goal', () => {
  const many = Array.from({ length: 60 }, (_, i) => makeGoal(`g${i}`, {}));
  const capped = sanitizeGoals(many);
  assert.equal(capped.length, 50);
  assert.equal(capped[49].id, 'g49');

  const linked = Array.from({ length: 505 }, (_, i) => `t${i}`);
  assert.equal(sanitizeGoals([makeGoal('g', { linkedTxIds: linked })])[0].linkedTxIds.length, 500);
});

test('sanitizeGoals: a txId linked to an earlier goal is stripped from later goals', () => {
  const out = sanitizeGoals([
    makeGoal('g1', { linkedTxIds: ['t1', 't2'] }),
    makeGoal('g2', { linkedTxIds: ['t2', 't3'] }),
    makeGoal('g3', { linkedTxIds: ['t1', 't3'] }),
  ]);
  assert.deepEqual(out[0].linkedTxIds, ['t1', 't2']);
  assert.deepEqual(out[1].linkedTxIds, ['t3']);
  assert.deepEqual(out[2].linkedTxIds, []);
});

test('buildBackupPayload: goals included only when sanitized non-empty', () => {
  const base = {
    monthlyLimitPaise: 500_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    transactions: [],
  };
  assert.equal('goals' in buildBackupPayload(base), false);
  assert.equal('goals' in buildBackupPayload({ ...base, goals: [] }), false);
  assert.equal(
    'goals' in buildBackupPayload({ ...base, goals: [makeGoal('g', { targetPaise: 0 })] }),
    false,
  );
  const payload = buildBackupPayload({
    ...base,
    goals: [makeGoal(' g1 ', { name: ' Bike ', linkedTxIds: ['t1', 't1'], active: 'yes' })],
  });
  assert.deepEqual(payload.goals, [
    {
      id: 'g1',
      name: 'Bike',
      targetPaise: 500_000,
      targetDateMs: null,
      createdAtMs: 1_700_000_000_000,
      linkedTxIds: ['t1'],
      active: true,
    },
  ]);
});

test('extractBackupSettingsPatch: goals surface only when a non-empty sanitized result survives', () => {
  const current = {
    monthlyLimitPaise: 3_000_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    goals: [makeGoal('cur', {})],
  };
  assert.equal(extractBackupSettingsPatch({}, current).goals, undefined);
  assert.equal(extractBackupSettingsPatch({ goals: 'nope' }, current).goals, undefined);
  assert.equal(extractBackupSettingsPatch({ goals: [] }, current).goals, undefined);
  assert.equal(
    extractBackupSettingsPatch({ goals: [makeGoal('g', { targetPaise: 0 })] }, current).goals,
    undefined,
  );
  assert.deepEqual(
    extractBackupSettingsPatch({ goals: [makeGoal(' g1 ', { name: ' Bike ' })] }, current).goals,
    [makeGoal('g1', { name: 'Bike' })],
  );
});

const CHALLENGE_START = 1_700_000_000_000;

function makeChallenge(id, overrides = {}) {
  return {
    id,
    name: `Challenge ${id}`,
    dailyLimitPaise: 50_000,
    graceDaysAllowed: 1,
    startMs: CHALLENGE_START,
    endMs: CHALLENGE_START + 7 * DAY_MS - 1,
    createdAtMs: 1_700_000_000_000,
    active: true,
    ...overrides,
  };
}

test('sanitizeChallenges: trims id/name, rounds timestamps, keeps active=false', () => {
  assert.deepEqual(
    sanitizeChallenges([
      makeChallenge(' challenge-1 ', {
        name: ' No-spend week ',
        graceDaysAllowed: 0,
        startMs: CHALLENGE_START + 0.6,
        endMs: CHALLENGE_START + 7 * DAY_MS - 1 + 0.4,
        createdAtMs: 1_700_000_000_123.4,
        active: false,
      }),
    ]),
    [
      {
        id: 'challenge-1',
        name: 'No-spend week',
        dailyLimitPaise: 50_000,
        graceDaysAllowed: 0,
        startMs: CHALLENGE_START + 1,
        endMs: CHALLENGE_START + 7 * DAY_MS - 1,
        createdAtMs: 1_700_000_000_123,
        active: false,
      },
    ],
  );
});

test('sanitizeChallenges: defaults createdAtMs 0 and active true; grace 0 kept, 30 clamped to window days', () => {
  assert.deepEqual(sanitizeChallenges([makeChallenge('c1', { graceDaysAllowed: 0 })])[0].graceDaysAllowed, 0);
  // Default window is start .. start+7d-1ms: floor(7d-1ms / DAY)+1 = 7 days.
  assert.deepEqual(sanitizeChallenges([makeChallenge('c1', { graceDaysAllowed: 30 })])[0].graceDaysAllowed, 7);
  assert.equal(sanitizeChallenges([makeChallenge('c1', { createdAtMs: 'x' })])[0].createdAtMs, 0);
  assert.equal(sanitizeChallenges([makeChallenge('c1', { createdAtMs: Number.NaN })])[0].createdAtMs, 0);
  assert.equal(sanitizeChallenges([makeChallenge('c1', { active: 'yes' })])[0].active, true);
  // A same-instant window (endMs === startMs) is valid.
  assert.equal(
    sanitizeChallenges([makeChallenge('c1', { endMs: CHALLENGE_START })]).length,
    1,
  );
});

test('sanitizeChallenges: grace clamped to window length in days (totalDays)', () => {
  // 3-day window (end-start = 2d): grace 5 clamps to 3, never > totalDays
  // (the challenges classifier nulls grace > totalDays, so unclamped would
  // be permanently unavailable).
  const threeDay = makeChallenge('c3', { graceDaysAllowed: 5, endMs: CHALLENGE_START + 2 * DAY_MS });
  assert.equal(sanitizeChallenges([threeDay])[0].graceDaysAllowed, 3);
  // 90-day window: grace 5 is within the window and is kept verbatim.
  const ninetyDay = makeChallenge('c90', {
    graceDaysAllowed: 5,
    endMs: CHALLENGE_START + 89 * DAY_MS,
  });
  assert.equal(sanitizeChallenges([ninetyDay])[0].graceDaysAllowed, 5);
  // Same-instant window: totalDays = 1, any grace clamps to 1.
  const instant = makeChallenge('c1d', { graceDaysAllowed: 5, endMs: CHALLENGE_START });
  assert.equal(sanitizeChallenges([instant])[0].graceDaysAllowed, 1);
  // Grace exactly at the window length is kept; grace 31 still drops the row
  // (0..30 validation runs before clamping).
  const exact = makeChallenge('cx', { graceDaysAllowed: 3, endMs: CHALLENGE_START + 2 * DAY_MS });
  assert.equal(sanitizeChallenges([exact])[0].graceDaysAllowed, 3);
  assert.deepEqual(sanitizeChallenges([makeChallenge('cbad', { graceDaysAllowed: 31 })]), []);
});

test('sanitizeChallenges: drops invalid rows and non-arrays; dup ids dropped', () => {
  assert.deepEqual(sanitizeChallenges(null), []);
  assert.deepEqual(sanitizeChallenges('challenges'), []);
  assert.deepEqual(sanitizeChallenges({}), []);
  const out = sanitizeChallenges([
    null,
    'x',
    makeChallenge('', {}),
    makeChallenge('x'.repeat(81), {}),
    makeChallenge('c-empty-name', { name: '   ' }),
    makeChallenge('c-long-name', { name: 'a'.repeat(61) }),
    makeChallenge('c-zero-limit', { dailyLimitPaise: 0 }),
    makeChallenge('c-neg-limit', { dailyLimitPaise: -100 }),
    makeChallenge('c-float-limit', { dailyLimitPaise: 100.5 }),
    makeChallenge('c-str-limit', { dailyLimitPaise: '100' }),
    makeChallenge('c-neg-grace', { graceDaysAllowed: -1 }),
    makeChallenge('c-big-grace', { graceDaysAllowed: 31 }),
    makeChallenge('c-float-grace', { graceDaysAllowed: 1.5 }),
    makeChallenge('c-str-grace', { graceDaysAllowed: '1' }),
    makeChallenge('c-nan-start', { startMs: Number.NaN }),
    makeChallenge('c-inf-end', { endMs: Number.POSITIVE_INFINITY }),
    makeChallenge('c-str-start', { startMs: 'now' }),
    makeChallenge('c-reversed', { endMs: CHALLENGE_START - 1 }),
    makeChallenge('c-too-long', { endMs: CHALLENGE_START + 366 * DAY_MS + 1 }),
    makeChallenge('dup', { name: 'First' }),
    makeChallenge('dup', { name: 'Second' }),
    makeChallenge('ok', {}),
  ]);
  assert.deepEqual(
    out.map((c) => c.id),
    ['dup', 'ok'],
  );
  assert.equal(out[0].name, 'First');
});

test('sanitizeChallenges: window of exactly 366 days kept, caps at 20 challenges', () => {
  assert.equal(
    sanitizeChallenges([makeChallenge('c1', { endMs: CHALLENGE_START + 366 * DAY_MS })]).length,
    1,
  );
  const many = Array.from({ length: 25 }, (_, i) => makeChallenge(`c${i}`, {}));
  const capped = sanitizeChallenges(many);
  assert.equal(capped.length, 20);
  assert.equal(capped[19].id, 'c19');
});

test('buildBackupPayload: challenges included only when sanitized non-empty', () => {
  const base = {
    monthlyLimitPaise: 500_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    transactions: [],
  };
  assert.equal('challenges' in buildBackupPayload(base), false);
  assert.equal('challenges' in buildBackupPayload({ ...base, challenges: [] }), false);
  assert.equal(
    'challenges' in buildBackupPayload({ ...base, challenges: [makeChallenge('c', { dailyLimitPaise: 0 })] }),
    false,
  );
  const payload = buildBackupPayload({
    ...base,
    challenges: [makeChallenge(' c1 ', { name: ' Low spend ', active: 'yes' })],
  });
  assert.deepEqual(payload.challenges, [makeChallenge('c1', { name: 'Low spend' })]);
});

test('extractBackupSettingsPatch: challenges surface only when a non-empty sanitized result survives', () => {
  const current = {
    monthlyLimitPaise: 3_000_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    challenges: [makeChallenge('cur', {})],
  };
  assert.equal(extractBackupSettingsPatch({}, current).challenges, undefined);
  assert.equal(extractBackupSettingsPatch({ challenges: 'nope' }, current).challenges, undefined);
  assert.equal(extractBackupSettingsPatch({ challenges: [] }, current).challenges, undefined);
  assert.equal(
    extractBackupSettingsPatch({ challenges: [makeChallenge('c', { graceDaysAllowed: 31 })] }, current).challenges,
    undefined,
  );
  assert.deepEqual(
    extractBackupSettingsPatch({ challenges: [makeChallenge(' c1 ', { name: ' Low spend ' })] }, current).challenges,
    [makeChallenge('c1', { name: 'Low spend' })],
  );
});

function makeBudget(id, overrides = {}) {
  return {
    id,
    category: 'Food',
    kind: 'LIMIT',
    basePaise: 100_000,
    rolloverEnabled: false,
    cycleStartDay: 1,
    createdAtMs: 1_700_000_000_000,
    active: true,
    ...overrides,
  };
}

test('sanitizeBudgets: trims, rounds createdAtMs, keeps active=false, defaults cycle/active', () => {
  assert.deepEqual(
    sanitizeBudgets([
      makeBudget(' budget-1 ', {
        category: ' Food ',
        basePaise: 100_000,
        cycleStartDay: 11,
        createdAtMs: 1_700_000_000_123.4,
        active: false,
      }),
    ]),
    [makeBudget('budget-1', { createdAtMs: 1_700_000_000_123, active: false, cycleStartDay: 11 })],
  );
  // Invalid cycleStartDay falls back to 1 (row kept); bad createdAtMs -> 0;
  // non-boolean active -> true; non-boolean rollover -> false.
  for (const bad of [0, 29, 1.5, 'x', null, undefined]) {
    assert.equal(sanitizeBudgets([makeBudget('b', { cycleStartDay: bad })])[0].cycleStartDay, 1);
  }
  assert.equal(sanitizeBudgets([makeBudget('b', { createdAtMs: 'x' })])[0].createdAtMs, 0);
  assert.equal(sanitizeBudgets([makeBudget('b', { createdAtMs: Number.NaN })])[0].createdAtMs, 0);
  assert.equal(sanitizeBudgets([makeBudget('b', { active: 'yes' })])[0].active, true);
  assert.equal(sanitizeBudgets([makeBudget('b', { rolloverEnabled: 'yes' })])[0].rolloverEnabled, false);
  // Rollover exists on LIMIT rows only: EXPECTED/TARGET rows lose it.
  assert.equal(
    sanitizeBudgets([makeBudget('b', { kind: 'EXPECTED', rolloverEnabled: true })])[0].rolloverEnabled,
    false,
  );
  assert.equal(
    sanitizeBudgets([makeBudget('b', { kind: 'TARGET', rolloverEnabled: true })])[0].rolloverEnabled,
    false,
  );
  assert.equal(
    sanitizeBudgets([makeBudget('b', { kind: 'LIMIT', rolloverEnabled: true })])[0].rolloverEnabled,
    true,
  );
});

test('sanitizeBudgets: drops invalid rows and non-arrays; dup ids dropped (first wins)', () => {
  assert.deepEqual(sanitizeBudgets(null), []);
  assert.deepEqual(sanitizeBudgets('budgets'), []);
  assert.deepEqual(sanitizeBudgets({}), []);
  const out = sanitizeBudgets([
    null,
    'x',
    makeBudget('', {}),
    makeBudget('x'.repeat(81), {}),
    makeBudget('b-empty-cat', { category: '   ' }),
    makeBudget('b-long-cat', { category: 'a'.repeat(61) }),
    makeBudget('b-bad-kind', { kind: 'CAP' }),
    makeBudget('b-lower-kind', { kind: 'limit' }),
    makeBudget('b-zero', { basePaise: 0 }),
    makeBudget('b-neg', { basePaise: -100 }),
    makeBudget('b-float', { basePaise: 100.5 }),
    makeBudget('b-str', { basePaise: '100' }),
    makeBudget('dup', { category: 'Food' }),
    makeBudget('dup', { category: 'Travel' }),
    makeBudget('ok', { category: 'Travel' }),
  ]);
  assert.deepEqual(
    out.map((b) => b.id),
    ['dup', 'ok'],
  );
  assert.equal(out[0].category, 'Food');
});

test('sanitizeBudgets: one row per category, latest createdAtMs wins (tie: later row wins)', () => {
  const out = sanitizeBudgets([
    makeBudget('old', { category: 'Food', basePaise: 111, createdAtMs: 100 }),
    makeBudget('new', { category: 'Food', basePaise: 222, createdAtMs: 200 }),
    makeBudget('stale', { category: 'Food', basePaise: 333, createdAtMs: 150 }),
    makeBudget('tie-a', { category: 'Travel', basePaise: 444, createdAtMs: 300 }),
    makeBudget('tie-b', { category: 'Travel', basePaise: 555, createdAtMs: 300 }),
  ]);
  assert.deepEqual(
    out.map((b) => b.id),
    ['new', 'tie-b'],
  );
  assert.equal(out[0].basePaise, 222);
  assert.equal(out[1].basePaise, 555);
});

test('sanitizeBudgets: caps at 60 rows after category dedupe', () => {
  const many = Array.from({ length: 65 }, (_, i) =>
    makeBudget(`b${i}`, { category: `Cat${i}` }),
  );
  const capped = sanitizeBudgets(many);
  assert.equal(capped.length, 60);
  assert.equal(capped[59].category, 'Cat59');
  // A duplicate-category row past the cap input still dedupes before capping:
  // 61 inputs, 60 categories -> all 60 kept.
  const withDup = [
    ...Array.from({ length: 60 }, (_, i) => makeBudget(`c${i}`, { category: `Cat${i}` })),
    makeBudget('late', { category: 'Cat0', createdAtMs: 9_999_999_999_999 }),
  ];
  const deduped = sanitizeBudgets(withDup);
  assert.equal(deduped.length, 60);
  assert.equal(deduped[0].id, 'late');
});

test('effectiveBudgets: real rows win when present; legacy limits synthesise LIMIT rows otherwise', () => {
  const rows = [makeBudget('b1', { kind: 'EXPECTED' })];
  assert.deepEqual(effectiveBudgets(rows, { Food: 999 }), rows);

  assert.deepEqual(effectiveBudgets([], { Food: 100_000, Travel: 50_000 }), [
    {
      id: 'legacy-Food',
      category: 'Food',
      kind: 'LIMIT',
      basePaise: 100_000,
      rolloverEnabled: false,
      cycleStartDay: 1,
      createdAtMs: 0,
      active: true,
    },
    {
      id: 'legacy-Travel',
      category: 'Travel',
      kind: 'LIMIT',
      basePaise: 50_000,
      rolloverEnabled: false,
      cycleStartDay: 1,
      createdAtMs: 0,
      active: true,
    },
  ]);
  assert.deepEqual(effectiveBudgets([], {}), []);
  // Invalid legacy entries are skipped; finite floats round like the legacy sanitizer.
  assert.deepEqual(
    effectiveBudgets([], { Zero: 0, Neg: -5, Nan: Number.NaN, Str: '100', '': 500, '  ': 500, Float: 100.4 }).map(
      (b) => [b.category, b.basePaise],
    ),
    [['Float', 100]],
  );
});

test('applyBudgetWriteThrough: active LIMIT writes the legacy map; other states clear only their own value', () => {
  const limitRow = makeBudget('b1', { category: 'Food', kind: 'LIMIT', basePaise: 100_000, active: true });
  // Create/update an active LIMIT -> legacy set.
  assert.deepEqual(applyBudgetWriteThrough({}, null, limitRow), { Food: 100_000 });
  assert.deepEqual(applyBudgetWriteThrough({ Food: 50_000 }, { ...limitRow, basePaise: 50_000 }, limitRow), {
    Food: 100_000,
  });
  // Delete an active LIMIT whose value the legacy map still holds -> removed.
  assert.deepEqual(applyBudgetWriteThrough({ Food: 100_000 }, limitRow, null), {});
  // Delete when the legacy map holds a DIFFERENT value (set again by the old
  // UI after this row was written) -> left untouched, never clobbered.
  assert.deepEqual(applyBudgetWriteThrough({ Food: 77_000 }, limitRow, null), { Food: 77_000 });
  // Kind change LIMIT -> EXPECTED -> legacy removed (it equals the prev base).
  const expectedRow = { ...limitRow, kind: 'EXPECTED' };
  assert.deepEqual(applyBudgetWriteThrough({ Food: 100_000 }, limitRow, expectedRow), {});
  // Inactive LIMIT behaves like a non-LIMIT for the legacy map.
  assert.deepEqual(applyBudgetWriteThrough({ Food: 100_000 }, limitRow, { ...limitRow, active: false }), {});
  assert.deepEqual(applyBudgetWriteThrough({}, limitRow, { ...limitRow, active: false }), {});
  // Creating an EXPECTED/TARGET row never writes legacy, and leaves an
  // unrelated divergent legacy value alone on delete.
  assert.deepEqual(applyBudgetWriteThrough({}, null, expectedRow), {});
  assert.deepEqual(applyBudgetWriteThrough({ Food: 77_000 }, expectedRow, null), { Food: 77_000 });
  // Category change: old key cleared only when it holds the prev base; new
  // key set for an active LIMIT.
  const moved = { ...limitRow, category: 'Travel', basePaise: 60_000 };
  assert.deepEqual(applyBudgetWriteThrough({ Food: 100_000 }, limitRow, moved), { Travel: 60_000 });
  assert.deepEqual(applyBudgetWriteThrough({ Food: 77_000 }, limitRow, moved), {
    Food: 77_000,
    Travel: 60_000,
  });
  // Input map is never mutated.
  const input = { Food: 100_000 };
  applyBudgetWriteThrough(input, limitRow, null);
  assert.deepEqual(input, { Food: 100_000 });
});

test('buildBackupPayload: budgets included only when sanitized non-empty', () => {
  const base = {
    monthlyLimitPaise: 500_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    transactions: [],
  };
  assert.equal('budgets' in buildBackupPayload(base), false);
  assert.equal('budgets' in buildBackupPayload({ ...base, budgets: [] }), false);
  assert.equal(
    'budgets' in buildBackupPayload({ ...base, budgets: [makeBudget('b', { basePaise: 0 })] }),
    false,
  );
  const payload = buildBackupPayload({
    ...base,
    budgets: [makeBudget(' b1 ', { category: ' Food ', kind: 'EXPECTED', rolloverEnabled: true, active: 'yes' })],
  });
  assert.deepEqual(payload.budgets, [makeBudget('b1', { kind: 'EXPECTED' })]);
});

test('extractBackupSettingsPatch: budgets surface only when a non-empty sanitized result survives', () => {
  const current = {
    monthlyLimitPaise: 3_000_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    budgets: [makeBudget('cur', {})],
  };
  assert.equal(extractBackupSettingsPatch({}, current).budgets, undefined);
  assert.equal(extractBackupSettingsPatch({ budgets: 'nope' }, current).budgets, undefined);
  assert.equal(extractBackupSettingsPatch({ budgets: [] }, current).budgets, undefined);
  assert.equal(
    extractBackupSettingsPatch({ budgets: [makeBudget('b', { basePaise: 0 })] }, current).budgets,
    undefined,
  );
  assert.deepEqual(
    extractBackupSettingsPatch({ budgets: [makeBudget(' b1 ', { category: ' Food ' })] }, current).budgets,
    [makeBudget('b1', {})],
  );
});

function makeAccount(key, overrides = {}) {
  const sep = key.indexOf('|');
  return {
    key,
    bankName: sep >= 0 ? key.slice(0, sep) : key,
    accountMask: sep >= 0 ? key.slice(sep + 1) : '',
    type: 'unknown',
    inferred: true,
    creditLimitPaise: null,
    statementDay: null,
    createdAtMs: 0,
    active: true,
    ...overrides,
  };
}

test('sanitizeAccounts: key wins over segment fields; enum/defaults applied; inferred=true round-trips', () => {
  assert.deepEqual(
    sanitizeAccounts([
      {
        key: 'hdfc|1234',
        bankName: 'WRONG NAME',
        accountMask: '9999',
        type: 'savings-plus',
        // inferred missing -> false (backfill writes true explicitly)
        creditLimitPaise: 0,
        statementDay: 29,
        createdAtMs: 1_700_000_000_123.4,
      },
      makeAccount('icici|5678', { type: 'card', creditLimitPaise: 250_000, statementDay: 28, active: false }),
    ]),
    [
      {
        key: 'hdfc|1234',
        bankName: 'hdfc',
        accountMask: '1234',
        type: 'unknown',
        inferred: false,
        creditLimitPaise: null,
        statementDay: null,
        createdAtMs: 1_700_000_000_123,
        active: true,
      },
      makeAccount('icici|5678', { type: 'card', creditLimitPaise: 250_000, statementDay: 28, active: false }),
    ],
  );
  // Invalid creditLimit/statementDay/createdAt keep the row with null/0 defaults.
  for (const bad of [-5, 1.5, '100', Number.NaN, null, undefined]) {
    assert.equal(sanitizeAccounts([makeAccount('axis|42', { creditLimitPaise: bad })])[0].creditLimitPaise, null);
  }
  for (const bad of [0, 29, 1.5, '5', null, undefined]) {
    assert.equal(sanitizeAccounts([makeAccount('axis|42', { statementDay: bad })])[0].statementDay, null);
  }
  assert.equal(sanitizeAccounts([makeAccount('axis|42', { statementDay: 1 })])[0].statementDay, 1);
  for (const bad of ['x', Number.NaN, -100, null, undefined]) {
    assert.equal(sanitizeAccounts([makeAccount('axis|42', { createdAtMs: bad })])[0].createdAtMs, 0);
  }
  assert.equal(sanitizeAccounts([makeAccount('axis|42', { active: 'yes' })])[0].active, true);
  assert.equal(sanitizeAccounts([makeAccount('axis|42', { inferred: 'yes' })])[0].inferred, false);
});

test('sanitizeAccounts: drops non-canonical/malformed keys, non-arrays; dup keys first wins; cap 100', () => {
  assert.deepEqual(sanitizeAccounts(null), []);
  assert.deepEqual(sanitizeAccounts('accounts'), []);
  assert.deepEqual(sanitizeAccounts({}), []);
  const out = sanitizeAccounts([
    null,
    'x',
    makeAccount(''),
    makeAccount('|'),
    makeAccount('no-separator'),
    makeAccount('HDFC|1234'), // uppercase bank: parses but not canonical -> dropped
    makeAccount('hdfc bank|12345'), // over-4-digit mask -> dropped
    makeAccount('hdfc|12a4'), // non-digit mask -> dropped
    makeAccount('hdfc|1234', { type: 'bank', inferred: false }),
    makeAccount('hdfc|1234', { type: 'card' }), // dup key: first wins
    makeAccount('|9876'), // mask-only canonical key kept
    makeAccount('kotak|'), // bank-only canonical key kept
  ]);
  assert.deepEqual(
    out.map((a) => a.key),
    ['hdfc|1234', '|9876', 'kotak|'],
  );
  assert.equal(out[0].type, 'bank');

  const many = Array.from({ length: 105 }, (_, i) => makeAccount(`bank${i}|${String(i).padStart(4, '0')}`));
  const capped = sanitizeAccounts(many);
  assert.equal(capped.length, 100);
  assert.equal(capped[99].key, 'bank99|0099');
});

test('sanitizeAccounts: escaped-bank canonical keys round-trip with decoded segments', () => {
  const key = accountKeyFor({ bank: 'a|b % bank', mask: 'acct 0042' });
  const out = sanitizeAccounts([makeAccount(key, { bankName: 'ignored', accountMask: '0000' })]);
  assert.equal(out.length, 1);
  assert.equal(out[0].key, key);
  assert.equal(out[0].bankName, 'a|b % bank');
  assert.equal(out[0].accountMask, '0042');
});

test('backfillAccountsFromHints: adds missing keys as inferred unknown rows; existing rows untouched', () => {
  const existing = [
    makeAccount('hdfc|1234', { type: 'card', inferred: false, creditLimitPaise: 500_000, createdAtMs: 42 }),
  ];
  const out = backfillAccountsFromHints(existing, [
    { key: 'hdfc|1234', bank: 'hdfc', mask: '1234' },
    { key: 'icici|5678', bank: 'icici', mask: '5678' },
    { key: 'icici|5678', bank: 'icici', mask: '5678' },
  ]);
  assert.deepEqual(out, [
    makeAccount('hdfc|1234', { type: 'card', inferred: false, creditLimitPaise: 500_000, createdAtMs: 42 }),
    {
      key: 'icici|5678',
      bankName: 'icici',
      accountMask: '5678',
      type: 'unknown',
      inferred: true,
      creditLimitPaise: null,
      statementDay: null,
      createdAtMs: 0,
      active: true,
    },
  ]);
  // Input array/rows not mutated.
  assert.equal(existing.length, 1);
});

test('backfillAccountsFromHints: inactive rows block re-add (never resurrect); idempotent; bad hints skipped', () => {
  const existing = [makeAccount('axis|42', { active: false, type: 'wallet', inferred: false })];
  const hints = [
    { key: 'axis|42', bank: 'axis', mask: '42' },
    { key: 'HDFC|1234', bank: 'HDFC', mask: '1234' },
    { key: 'bogus', bank: 'x', mask: '1' },
    { key: '|', bank: '', mask: '' },
    { key: 'sbi|7777', bank: 'WRONG', mask: '0000' },
  ];
  const once = backfillAccountsFromHints(existing, hints);
  assert.deepEqual(
    once.map((a) => [a.key, a.active]),
    [
      ['axis|42', false],
      ['sbi|7777', true],
    ],
  );
  // Key wins over hint segments.
  assert.equal(once[1].bankName, 'sbi');
  assert.equal(once[1].accountMask, '7777');
  // Idempotent: re-running with the same hints changes nothing.
  assert.deepEqual(backfillAccountsFromHints(once, hints), once);
  assert.deepEqual(backfillAccountsFromHints([], []), []);
});

test('backfillAccountsFromHints: total capped at 100 rows', () => {
  const existing = Array.from({ length: 99 }, (_, i) =>
    makeAccount(`bank${i}|${String(i).padStart(4, '0')}`),
  );
  const out = backfillAccountsFromHints(existing, [
    { key: 'newa|1111', bank: 'newa', mask: '1111' },
    { key: 'newb|2222', bank: 'newb', mask: '2222' },
  ]);
  assert.equal(out.length, 100);
  assert.equal(out[99].key, 'newa|1111');
});

test('buildBackupPayload: accounts included only when sanitized non-empty', () => {
  const base = {
    monthlyLimitPaise: 500_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    transactions: [],
  };
  assert.equal('accounts' in buildBackupPayload(base), false);
  assert.equal('accounts' in buildBackupPayload({ ...base, accounts: [] }), false);
  assert.equal('accounts' in buildBackupPayload({ ...base, accounts: [makeAccount('HDFC|1234')] }), false);
  const payload = buildBackupPayload({
    ...base,
    accounts: [makeAccount('hdfc|1234', { type: 'bogus', bankName: 'WRONG' })],
  });
  assert.deepEqual(payload.accounts, [makeAccount('hdfc|1234', { bankName: 'hdfc' })]);
});

test('extractBackupSettingsPatch: accounts surface only when a non-empty sanitized result survives', () => {
  const current = {
    monthlyLimitPaise: 3_000_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    accounts: [makeAccount('cur|1111')],
  };
  assert.equal(extractBackupSettingsPatch({}, current).accounts, undefined);
  assert.equal(extractBackupSettingsPatch({ accounts: 'nope' }, current).accounts, undefined);
  assert.equal(extractBackupSettingsPatch({ accounts: [] }, current).accounts, undefined);
  assert.equal(extractBackupSettingsPatch({ accounts: [makeAccount('HDFC|1234')] }, current).accounts, undefined);
  assert.deepEqual(
    extractBackupSettingsPatch({ accounts: [makeAccount('hdfc|1234', { type: 'loan', inferred: false })] }, current)
      .accounts,
    [makeAccount('hdfc|1234', { type: 'loan', inferred: false })],
  );
});

test('nextFallbackIdBase: allocates monotonically above maxExistingId and nowMs', () => {
  const nowMs = 1_700_000_000_000;
  assert.equal(nextFallbackIdBase([], nowMs), nowMs);
  assert.equal(nextFallbackIdBase([{ id: 10 }, { id: 500 }], nowMs), nowMs);
  assert.equal(nextFallbackIdBase([{ id: nowMs }, { id: nowMs + 5 }], nowMs), nowMs + 6);
});

// Defaults per Batch 6 plan: burst + late-night on (first-slice conscience
// detectors), weekly-spike OFF — it ships last, behind an explicit opt-in.
const CONSCIENCE_DEFAULTS = { burst: true, lateNight: true, weeklySpike: false };

test('sanitizeConsciencePrefs: non-object shapes fall back wholesale to defaults', () => {
  for (const bad of [undefined, null, 42, 'prefs', true, [], ['burst']]) {
    assert.deepEqual(sanitizeConsciencePrefs(bad), CONSCIENCE_DEFAULTS);
  }
  // Each call returns a fresh object; mutating one result corrupts nothing.
  const first = sanitizeConsciencePrefs(undefined);
  first.burst = false;
  first.weeklySpike = true;
  assert.deepEqual(sanitizeConsciencePrefs(undefined), CONSCIENCE_DEFAULTS);
});

test('sanitizeConsciencePrefs: per-field boolean-or-default; one bad key never nukes good fields', () => {
  assert.deepEqual(sanitizeConsciencePrefs({ burst: false }), {
    burst: false,
    lateNight: true,
    weeklySpike: false,
  });
  assert.deepEqual(sanitizeConsciencePrefs({ weeklySpike: true }), {
    burst: true,
    lateNight: true,
    weeklySpike: true,
  });
  assert.deepEqual(
    sanitizeConsciencePrefs({ burst: 'yes', lateNight: false, weeklySpike: 1, extra: true }),
    { burst: true, lateNight: false, weeklySpike: false },
  );
  assert.deepEqual(
    sanitizeConsciencePrefs({ burst: null, lateNight: undefined, weeklySpike: {} }),
    CONSCIENCE_DEFAULTS,
  );
});

test('sanitizeInsightDismissals: keeps valid keys/values, drops the rest entry-by-entry', () => {
  assert.deepEqual(sanitizeInsightDismissals(null), {});
  assert.deepEqual(sanitizeInsightDismissals(undefined), {});
  assert.deepEqual(sanitizeInsightDismissals('dismissals'), {});
  assert.deepEqual(sanitizeInsightDismissals([]), {});
  assert.deepEqual(sanitizeInsightDismissals(42), {});

  const atMaxKey = 'k'.repeat(120);
  assert.deepEqual(
    sanitizeInsightDismissals({
      'spike:Food:50': 1_700_000_000_000,
      'bills-due:bill-1:0': 0, // zero is a valid dismissedAtMs boundary
      'a b:1': 5, // spaces are loose-ok; only control chars are rejected
      [atMaxKey]: 7,
      '': 100,
      ['k'.repeat(121)]: 100,
      'bad\nkey:1': 100,
      'bad\tkey:1': 100,
      'bad\x7fkey:1': 100,
      'neg:1': -1,
      'nan:1': Number.NaN,
      'inf:1': Number.POSITIVE_INFINITY,
      'float:1': 1.5,
      'str:1': '100',
      'null:1': null,
      'unsafe:1': Number.MAX_SAFE_INTEGER + 1,
    }),
    {
      'spike:Food:50': 1_700_000_000_000,
      'bills-due:bill-1:0': 0,
      'a b:1': 5,
      [atMaxKey]: 7,
    },
  );
});

test('sanitizeInsightDismissals: caps at 200 entries, newest kept (ties: key ascending kept first)', () => {
  const many = {};
  for (let i = 0; i <= 204; i += 1) many[`k${i}`] = i * 1000;
  const capped = sanitizeInsightDismissals(many);
  assert.equal(Object.keys(capped).length, 200);
  assert.equal(capped.k0, undefined);
  assert.equal(capped.k4, undefined);
  assert.equal(capped.k5, 5000);
  assert.equal(capped.k204, 204_000);

  const tied = {};
  for (let i = 0; i <= 200; i += 1) tied[`k${String(i).padStart(3, '0')}`] = 100;
  const tiedOut = sanitizeInsightDismissals(tied);
  assert.equal(Object.keys(tiedOut).length, 200);
  assert.equal(tiedOut.k000, 100);
  assert.equal(tiedOut.k199, 100);
  assert.equal(tiedOut.k200, undefined);
});

test('insightDismissalKey: `${kind}:${id}:${severity}` with severity clamped int>=0', () => {
  assert.equal(insightDismissalKey('spike', 'Food', 50), 'spike:Food:50');
  assert.equal(insightDismissalKey('bills-due', 'bill-1', 0), 'bills-due:bill-1:0');
  assert.equal(insightDismissalKey('card-use', 'hdfc|1234', 85), 'card-use:hdfc|1234:85');
  assert.equal(insightDismissalKey('large-tx', 'merchant', 3), 'large-tx:merchant:3');
  assert.equal(insightDismissalKey('weekly-spike', 'week', 120), 'weekly-spike:week:120');
  // Clamping: negatives floor at 0, floats truncate, non-finite becomes 0.
  assert.equal(insightDismissalKey('spike', 'Food', -5), 'spike:Food:0');
  assert.equal(insightDismissalKey('spike', 'Food', 49.9), 'spike:Food:49');
  assert.equal(insightDismissalKey('spike', 'Food', Number.NaN), 'spike:Food:0');
  assert.equal(insightDismissalKey('spike', 'Food', Number.POSITIVE_INFINITY), 'spike:Food:0');
});

test('insightDismissalKey: higher severity is a different key — dismissing a warning never hides the later alert', () => {
  const warned = insightDismissalKey('spike', 'Food', 50);
  assert.notEqual(warned, insightDismissalKey('spike', 'Food', 80));
  assert.notEqual(warned, insightDismissalKey('card-use', 'Food', 50));
  assert.notEqual(warned, insightDismissalKey('spike', 'Travel', 50));

  const dismissals = { [warned]: 1_700_000_000_000 };
  assert.equal(isInsightDismissed(dismissals, warned), true);
  assert.equal(isInsightDismissed(dismissals, insightDismissalKey('spike', 'Food', 80)), false);
});

test('isInsightDismissed: true only for a present, valid entry; tolerant of bad inputs', () => {
  assert.equal(isInsightDismissed({ 'spike:Food:50': 100 }, 'spike:Food:50'), true);
  assert.equal(isInsightDismissed({ 'spike:Food:50': 0 }, 'spike:Food:50'), true);
  assert.equal(isInsightDismissed({}, 'spike:Food:50'), false);
  assert.equal(isInsightDismissed({ 'spike:Food:50': -1 }, 'spike:Food:50'), false);
  assert.equal(isInsightDismissed({ 'spike:Food:50': '100' }, 'spike:Food:50'), false);
  assert.equal(isInsightDismissed(null, 'spike:Food:50'), false);
  assert.equal(isInsightDismissed(undefined, 'spike:Food:50'), false);
  assert.equal(isInsightDismissed('nope', 'spike:Food:50'), false);
  assert.equal(isInsightDismissed({ 'spike:Food:50': 100 }, ''), false);
  assert.equal(isInsightDismissed({ 'spike:Food:50': 100 }, 42), false);
});

test('buildBackupPayload: consciencePrefs included only when sanitized prefs differ from defaults', () => {
  const base = {
    monthlyLimitPaise: 500_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    transactions: [],
  };
  assert.equal('consciencePrefs' in buildBackupPayload(base), false);
  assert.equal(
    'consciencePrefs' in buildBackupPayload({ ...base, consciencePrefs: { ...CONSCIENCE_DEFAULTS } }),
    false,
  );
  // Bad fields sanitise back TO defaults, so this also stays omitted.
  assert.equal(
    'consciencePrefs' in buildBackupPayload({ ...base, consciencePrefs: { burst: 'yes' } }),
    false,
  );
  assert.deepEqual(
    buildBackupPayload({ ...base, consciencePrefs: { burst: false } }).consciencePrefs,
    { burst: false, lateNight: true, weeklySpike: false },
  );
  assert.deepEqual(
    buildBackupPayload({
      ...base,
      consciencePrefs: { burst: false, lateNight: 'x', weeklySpike: true, extra: 1 },
    }).consciencePrefs,
    { burst: false, lateNight: true, weeklySpike: true },
  );
});

test('buildBackupPayload: insightDismissals included only when sanitized non-empty', () => {
  const base = {
    monthlyLimitPaise: 500_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    transactions: [],
  };
  assert.equal('insightDismissals' in buildBackupPayload(base), false);
  assert.equal('insightDismissals' in buildBackupPayload({ ...base, insightDismissals: {} }), false);
  assert.equal(
    'insightDismissals' in
      buildBackupPayload({ ...base, insightDismissals: { 'bad\nkey:1': 100, 'neg:1': -1 } }),
    false,
  );
  assert.deepEqual(
    buildBackupPayload({
      ...base,
      insightDismissals: { 'spike:Food:50': 123, 'bad\nkey:1': 100, 'float:1': 1.5 },
    }).insightDismissals,
    { 'spike:Food:50': 123 },
  );
});

test('extractBackupSettingsPatch: consciencePrefs surface only when a prefs object is present', () => {
  const current = {
    monthlyLimitPaise: 3_000_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    consciencePrefs: { burst: false, lateNight: false, weeklySpike: true },
  };
  // Absent or non-object backups (every older backup) leave this device alone.
  assert.equal(extractBackupSettingsPatch({}, current).consciencePrefs, undefined);
  assert.equal(extractBackupSettingsPatch({ consciencePrefs: 'nope' }, current).consciencePrefs, undefined);
  assert.equal(extractBackupSettingsPatch({ consciencePrefs: 42 }, current).consciencePrefs, undefined);
  assert.equal(extractBackupSettingsPatch({ consciencePrefs: null }, current).consciencePrefs, undefined);
  assert.equal(extractBackupSettingsPatch({ consciencePrefs: [] }, current).consciencePrefs, undefined);
  // A present object sanitises field-by-field against DEFAULTS, not current.
  assert.deepEqual(
    extractBackupSettingsPatch({ consciencePrefs: { weeklySpike: false } }, current).consciencePrefs,
    { burst: true, lateNight: true, weeklySpike: false },
  );
  assert.deepEqual(
    extractBackupSettingsPatch({ consciencePrefs: { burst: false, lateNight: 1 } }, current).consciencePrefs,
    { burst: false, lateNight: true, weeklySpike: false },
  );
  assert.deepEqual(
    extractBackupSettingsPatch({ consciencePrefs: {} }, current).consciencePrefs,
    CONSCIENCE_DEFAULTS,
  );
});

test('extractBackupSettingsPatch: insightDismissals surface only when a non-empty sanitized result survives', () => {
  const current = {
    monthlyLimitPaise: 3_000_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    insightDismissals: { 'old:1': 1 },
  };
  assert.equal(extractBackupSettingsPatch({}, current).insightDismissals, undefined);
  assert.equal(extractBackupSettingsPatch({ insightDismissals: 'nope' }, current).insightDismissals, undefined);
  assert.equal(extractBackupSettingsPatch({ insightDismissals: [] }, current).insightDismissals, undefined);
  assert.equal(extractBackupSettingsPatch({ insightDismissals: {} }, current).insightDismissals, undefined);
  assert.equal(
    extractBackupSettingsPatch({ insightDismissals: { 'bad\nkey:1': 100, 'neg:1': -1 } }, current)
      .insightDismissals,
    undefined,
  );
  assert.deepEqual(
    extractBackupSettingsPatch(
      { insightDismissals: { 'spike:Food:50': 123, 'float:1': 1.5, 'card:hdfc|1234:85': 0 } },
      current,
    ).insightDismissals,
    { 'spike:Food:50': 123, 'card:hdfc|1234:85': 0 },
  );
});

test('backup round-trip: non-default prefs + dismissals survive payload -> patch; defaults leave current untouched', () => {
  const payload = buildBackupPayload({
    monthlyLimitPaise: 500_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    consciencePrefs: { burst: false, lateNight: true, weeklySpike: true },
    insightDismissals: { 'spike:Food:50': 1_700_000_000_000, 'card-use:hdfc|1234:85': 42 },
    transactions: [],
  });
  const current = {
    monthlyLimitPaise: 3_000_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    consciencePrefs: { burst: true, lateNight: false, weeklySpike: false },
    insightDismissals: { 'old:1': 1 },
  };
  const restored = extractBackupSettingsPatch(payload, current);
  assert.deepEqual(restored.consciencePrefs, { burst: false, lateNight: true, weeklySpike: true });
  assert.deepEqual(restored.insightDismissals, {
    'spike:Food:50': 1_700_000_000_000,
    'card-use:hdfc|1234:85': 42,
  });

  // A defaults payload carries neither field, so restore preserves current prefs.
  const defaultsPayload = buildBackupPayload({
    monthlyLimitPaise: 500_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    consciencePrefs: { ...CONSCIENCE_DEFAULTS },
    insightDismissals: {},
    transactions: [],
  });
  const preserved = extractBackupSettingsPatch(defaultsPayload, current);
  assert.equal(preserved.consciencePrefs, undefined);
  assert.equal(preserved.insightDismissals, undefined);
});

function makeRule(id, overrides = {}) {
  return {
    id,
    name: `Rule ${id}`,
    enabled: true,
    priority: 0,
    createdAtMs: 1_700_000_000_000,
    conditions: [{ field: 'merchant', op: 'contains', value: 'zomato' }],
    actions: [{ type: 'setCategory', value: 'Dining' }],
    usageCount: 0,
    ...overrides,
  };
}

test('sanitizeRules: valid rows round-trip through validateRule normalization; system preserved as-is', () => {
  assert.deepEqual(
    sanitizeRules([
      makeRule(' r1 ', {
        name: '  Zomato food  ',
        system: true,
        usageCount: 7,
        conditions: [{ field: 'merchant', op: 'contains', value: ' zom ', connector: 'OR' }],
        actions: [{ type: 'setCategory', value: ' Dining ' }],
      }),
      makeRule('r2', { system: false, usageCount: 0 }),
      makeRule('r3', {}),
    ]),
    [
      {
        id: 'r1',
        name: 'Zomato food',
        enabled: true,
        priority: 0,
        system: true,
        createdAtMs: 1_700_000_000_000,
        conditions: [{ field: 'merchant', op: 'contains', value: 'zom' }],
        actions: [{ type: 'setCategory', value: 'Dining' }],
        usageCount: 7,
      },
      makeRule('r2', { system: false }),
      makeRule('r3', {}),
    ],
  );
  // Absent system stays absent — never synthesised to false.
  assert.equal('system' in sanitizeRules([makeRule('r3', {})])[0], false);
});

test('sanitizeRules: non-arrays yield []; invalid rows drop silently (never partially repaired)', () => {
  assert.deepEqual(sanitizeRules(null), []);
  assert.deepEqual(sanitizeRules(undefined), []);
  assert.deepEqual(sanitizeRules('rules'), []);
  assert.deepEqual(sanitizeRules({}), []);
  const out = sanitizeRules([
    null,
    'x',
    [],
    makeRule('', {}),
    makeRule('bad-op', { conditions: [{ field: 'merchant', op: 'between', value: 1 }] }),
    makeRule('empty-conds', { conditions: [] }),
    makeRule('empty-actions', { actions: [] }),
    makeRule('long-name', { name: 'a'.repeat(61) }),
    makeRule('bad-system', { system: 'yes' }),
    makeRule('no-enabled', { enabled: undefined }),
    makeRule('unknown-key', { bogus: 1 }),
    makeRule('ok', {}),
  ]);
  assert.deepEqual(out.map((r) => r.id), ['ok']);
  // usageCount is the one store-managed extra key: stripped pre-validation,
  // so a row carrying only it still validates and keeps its count.
  assert.equal(sanitizeRules([makeRule('u', { usageCount: 3 })])[0].usageCount, 3);
  // An invalid row does not reserve its id: a later valid row with the same id is kept.
  assert.deepEqual(
    sanitizeRules([makeRule('dup', { conditions: [] }), makeRule('dup', {})]).map((r) => r.id),
    ['dup'],
  );
});

test('sanitizeRules: duplicate ids dropped, first valid wins (ids compared after trim)', () => {
  const out = sanitizeRules([
    makeRule('dup', { name: 'First' }),
    makeRule(' dup ', { name: 'Second' }),
    makeRule('other', {}),
  ]);
  assert.deepEqual(out.map((r) => r.id), ['dup', 'other']);
  assert.equal(out[0].name, 'First');
});

test('sanitizeRules: caps user rows at 90 (10 slots reserved for system templates, store total 100); invalid rows consume no slots', () => {
  const many = Array.from({ length: 105 }, (_, i) => makeRule(`r${i}`, {}));
  const capped = sanitizeRules(many);
  assert.equal(capped.length, 90);
  assert.equal(capped[89].id, 'r89');

  const withInvalidFirst = [
    ...Array.from({ length: 5 }, (_, i) => makeRule(`bad${i}`, { conditions: [] })),
    ...Array.from({ length: 100 }, (_, i) => makeRule(`v${i}`, {})),
  ];
  const kept = sanitizeRules(withInvalidFirst);
  assert.equal(kept.length, 90);
  assert.equal(kept[0].id, 'v0');
  assert.equal(kept[89].id, 'v89');
});

test('sanitizeRules: system rows after 100 user rows survive the cap (reserved slots); user rows fill the rest', () => {
  const users = Array.from({ length: 100 }, (_, i) => makeRule(`r${i}`, {}));
  const systems = Array.from({ length: 10 }, (_, i) =>
    makeRule(`system-builtin-b${i + 1}`, { system: true, enabled: i !== 0 }),
  );
  const capped = sanitizeRules([...users, ...systems]);
  assert.equal(capped.length, 100);
  assert.deepEqual(
    capped.slice(90).map((r) => r.id),
    systems.map((r) => r.id),
  );
  // System toggles survive verbatim (not re-seeded enabled by a later ensure).
  assert.equal(capped[90].enabled, false);
  assert.equal(capped[89].id, 'r89');
});

test('sanitizeRules: non-template system-flagged rows do not consume template slots or evict an earlier user rule', () => {
  const user = makeRule('user-first', {});
  const bogus = Array.from({ length: 100 }, (_, i) => makeRule(`bogus${i}`, { system: true }));
  const capped = sanitizeRules([user, ...bogus]);
  assert.equal(capped.length, 90);
  assert.equal(capped[0].id, 'user-first');
  assert.equal(capped.some((r) => r.id === 'bogus99'), false);
});

test('sanitizeRules: recognized template ids keep reserved slots after a full user cap', () => {
  const users = Array.from({ length: 95 }, (_, i) => makeRule(`u${i}`, {}));
  const template = makeRule('system-builtin-b1', { system: true, enabled: false });
  const capped = sanitizeRules([...users, template]);
  assert.equal(capped.length, 91);
  assert.equal(capped[capped.length - 1].id, 'system-builtin-b1');
  assert.equal(capped[capped.length - 1].enabled, false);
});

const twoPassRule = (overrides = {}) => ({
  id: 'tp1',
  name: 'TP',
  enabled: true,
  priority: 1,
  createdAtMs: 1000,
  conditions: [{ field: 'merchant', op: 'contains', value: 'zomato' }],
  actions: [{ type: 'setCategory', value: 'Food' }],
  ...overrides,
});
const twoPassTx = (overrides = {}) => ({
  id: 1,
  amountPaise: 50000,
  isIncome: false,
  merchant: 'Zomato',
  category: 'Other',
  bankName: 'HDFC',
  accountMask: '1234',
  isDeleted: false,
  ...overrides,
});

test('applyRulesToPastTwoPass: user rule sees the system-enriched row (commit transform)', () => {
  const system = twoPassRule({ id: 'system-builtin-b5', system: true });
  const user = twoPassRule({
    id: 'user-rename',
    conditions: [{ field: 'category', op: 'eq', value: 'Food' }],
    actions: [{ type: 'renameMerchant', value: 'Zomato Ltd' }],
  });
  const t = twoPassTx({ category: 'Food' });
  const out = applyRulesToPastTwoPass([system, user], [t]);
  assert.equal(out.txs[0].merchant, 'Zomato Ltd');
  assert.equal(out.changedCount, 1);
});

test('applyRulesToPastTwoPass: a user-rule block in pass 2 restores the original row, not the enriched one', () => {
  const system = twoPassRule({ id: 'system-builtin-b5', system: true });
  const blocker = twoPassRule({ id: 'blocker', actions: [{ type: 'blockSave' }] });
  const t = twoPassTx();
  const out = applyRulesToPastTwoPass([system, blocker], [t]);
  assert.equal(out.txs[0], t);
  assert.equal(out.changedCount, 0);
  assert.ok(out.blockedCount >= 1);
});

test('applyRulesToPastTwoPass: a system-rule block in pass 1 restores the original row even if pass 2 would change it', () => {
  const systemBlock = twoPassRule({
    id: 'system-block',
    system: true,
    actions: [{ type: 'blockSave' }],
  });
  const user = twoPassRule({
    id: 'user-rename',
    actions: [{ type: 'renameMerchant', value: 'Zomato Ltd' }],
  });
  const t = twoPassTx();
  const out = applyRulesToPastTwoPass([systemBlock, user], [t]);
  assert.equal(out.txs[0], t);
  assert.equal(out.changedCount, 0);
  assert.ok(out.blockedCount >= 1);
});

test('applyRulesToPastTwoPass: Transfer preservation between rule passes', () => {
  const system = twoPassRule({ id: 'system-builtin-b5', system: true });
  const blocker = twoPassRule({
    id: 'block-transfer',
    conditions: [{ field: 'category', op: 'eq', value: 'Transfer' }],
    actions: [{ type: 'blockSave' }],
  });
  const original = twoPassTx({ category: 'Transfer' });
  const blocked = applyRulesToPastTwoPass([system, blocker], [original]);
  assert.equal(blocked.txs[0], original);
  assert.equal(blocked.changedCount, 0);
  assert.ok(blocked.blockedCount >= 1);

  const rename = twoPassRule({
    id: 'rename-transfer',
    conditions: [{ field: 'category', op: 'eq', value: 'Transfer' }],
    actions: [{ type: 'renameMerchant', value: 'Zomato Ltd' }],
  });
  const renamed = applyRulesToPastTwoPass([system, rename], [original]);
  assert.equal(renamed.txs[0].merchant, 'Zomato Ltd');
  assert.equal(renamed.txs[0].category, 'Transfer');
  assert.equal(renamed.changedCount, 1);

  const unchanged = applyRulesToPastTwoPass([system], [original]);
  assert.equal(unchanged.txs[0], original);
  assert.equal(unchanged.changedCount, 0);
});

test('sanitizeRules: usageCount kept only as a safe integer >= 0, else 0 (row itself kept)', () => {
  assert.equal(sanitizeRules([makeRule('r', { usageCount: 42 })])[0].usageCount, 42);
  assert.equal(sanitizeRules([makeRule('r', { usageCount: 0 })])[0].usageCount, 0);
  for (const bad of [-1, 1.5, '3', Number.NaN, Number.POSITIVE_INFINITY, null, undefined, {}, Number.MAX_SAFE_INTEGER + 1]) {
    const out = sanitizeRules([makeRule('r', { usageCount: bad })]);
    assert.equal(out.length, 1);
    assert.equal(out[0].usageCount, 0);
  }
});

test('buildBackupPayload: rules included only when sanitized non-empty', () => {
  const base = {
    monthlyLimitPaise: 500_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    transactions: [],
  };
  assert.equal('rules' in buildBackupPayload(base), false);
  assert.equal('rules' in buildBackupPayload({ ...base, rules: [] }), false);
  assert.equal(
    'rules' in buildBackupPayload({ ...base, rules: [makeRule('bad', { conditions: [] })] }),
    false,
  );
  const payload = buildBackupPayload({
    ...base,
    rules: [makeRule(' r1 ', { name: ' Zomato food ', system: true, usageCount: 2 })],
  });
  assert.deepEqual(payload.rules, [makeRule('r1', { name: 'Zomato food', system: true, usageCount: 2 })]);
});

test('extractBackupSettingsPatch: rules surface only when a non-empty sanitized result survives', () => {
  const current = {
    monthlyLimitPaise: 3_000_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    rules: [makeRule('cur', {})],
  };
  assert.equal(extractBackupSettingsPatch({}, current).rules, undefined);
  assert.equal(extractBackupSettingsPatch({ rules: 'nope' }, current).rules, undefined);
  assert.equal(extractBackupSettingsPatch({ rules: [] }, current).rules, undefined);
  assert.equal(
    extractBackupSettingsPatch({ rules: [makeRule('bad', { conditions: [] })] }, current).rules,
    undefined,
  );
  assert.deepEqual(
    extractBackupSettingsPatch({ rules: [makeRule(' r1 ', { name: ' Zomato food ', usageCount: 5 })] }, current)
      .rules,
    [makeRule('r1', { name: 'Zomato food', usageCount: 5 })],
  );
});

test('backup round-trip: rules survive payload -> patch; rule-less payload leaves current untouched', () => {
  const payload = buildBackupPayload({
    monthlyLimitPaise: 500_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    rules: [
      makeRule('r1', { system: true, usageCount: 9 }),
      makeRule('r2', {
        enabled: false,
        actions: [{ type: 'blockSave' }],
      }),
    ],
    transactions: [],
  });
  const current = {
    monthlyLimitPaise: 3_000_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    rules: [makeRule('cur', {})],
  };
  assert.deepEqual(extractBackupSettingsPatch(payload, current).rules, payload.rules);

  const ruleLess = buildBackupPayload({
    monthlyLimitPaise: 500_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    transactions: [],
  });
  assert.equal(extractBackupSettingsPatch(ruleLess, current).rules, undefined);
});

// --- Edit-home layout (Batch 2 leftover §1.5) -------------------------------

const HOME_CANONICAL = [
  'hero',
  'safeToSpend',
  'reviewBanner',
  'shortcuts',
  'budgets',
  'bankAccounts',
  'recent',
  'activity',
];

test('HOME_SECTION_IDS: canonical map of the real Pulse blocks, locked hero+recent, labels cover every id', () => {
  assert.deepEqual([...HOME_SECTION_IDS], HOME_CANONICAL);
  assert.deepEqual([...HOME_LOCKED_SECTION_IDS], ['hero', 'recent']);
  for (const id of HOME_CANONICAL) {
    assert.equal(typeof HOME_SECTION_LABELS[id], 'string', `${id} needs a label`);
    assert.ok(HOME_SECTION_LABELS[id].length > 0, `${id} label must be non-empty`);
  }
});

test('sanitizeHomeLayout: non-array inputs fall back to canonical order and no hidden sections', () => {
  for (const [orderRaw, hiddenRaw] of [
    [undefined, undefined],
    [null, 'hidden'],
    ['hero', 42],
    [{}, {}],
  ]) {
    assert.deepEqual(sanitizeHomeLayout(orderRaw, hiddenRaw), {
      order: HOME_CANONICAL,
      hidden: [],
    });
  }
  assert.deepEqual(sanitizeHomeLayout([], []), { order: HOME_CANONICAL, hidden: [] });
});

test('sanitizeHomeLayout: unknown, duplicate and non-string ids drop (first occurrence kept, ids trimmed)', () => {
  const out = sanitizeHomeLayout(
    ['shortcuts', 'bogus', 'shortcuts', 42, null, 'budgets', ' hero ', 'HERO'],
    ['budgets', 'bogus', 'budgets', 42, ' bankAccounts '],
  );
  // Kept order is shortcuts, budgets, hero; missing ids then append in
  // canonical order and the hero pin moves hero to the front.
  assert.deepEqual(out.order, [
    'hero',
    'shortcuts',
    'budgets',
    'safeToSpend',
    'reviewBanner',
    'bankAccounts',
    'recent',
    'activity',
  ]);
  assert.deepEqual(out.hidden, ['budgets', 'bankAccounts']);
});

test('sanitizeHomeLayout: missing known ids append in canonical order', () => {
  assert.deepEqual(sanitizeHomeLayout(['activity', 'budgets'], []).order, [
    'hero',
    'activity',
    'budgets',
    'safeToSpend',
    'reviewBanner',
    'shortcuts',
    'bankAccounts',
    'recent',
  ]);
});

test('sanitizeHomeLayout: hero is pinned first even when stored last (reversed input)', () => {
  assert.deepEqual(sanitizeHomeLayout([...HOME_CANONICAL].reverse(), []).order, [
    'hero',
    'activity',
    'recent',
    'bankAccounts',
    'budgets',
    'shortcuts',
    'reviewBanner',
    'safeToSpend',
  ]);
});

test('sanitizeHomeLayout: locked ids are removed from hidden even from corrupt input (hero+recent always visible)', () => {
  const out = sanitizeHomeLayout(HOME_CANONICAL, ['hero', 'recent', 'budgets', 'hero']);
  assert.deepEqual(out.hidden, ['budgets']);
  // Caps: order can never exceed the known-id count, hidden never exceeds
  // the hideable count.
  assert.equal(sanitizeHomeLayout([...HOME_CANONICAL, ...HOME_CANONICAL], []).order.length, HOME_CANONICAL.length);
  assert.ok(sanitizeHomeLayout([], [...HOME_CANONICAL]).hidden.length <= HOME_CANONICAL.length - 2);
});

test('sanitizeHomeLayout: results are fresh copies (mutating one corrupts neither the constants nor later calls)', () => {
  const first = sanitizeHomeLayout(undefined, undefined);
  first.order.push('bogus');
  first.order[0] = 'bogus';
  first.hidden.push('budgets');
  assert.deepEqual([...HOME_SECTION_IDS], HOME_CANONICAL);
  assert.deepEqual(sanitizeHomeLayout(undefined, undefined), { order: HOME_CANONICAL, hidden: [] });
});

test('buildBackupPayload: home layout rides along only when it differs from defaults (both fields together)', () => {
  const base = {
    monthlyLimitPaise: 500_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    transactions: [],
  };
  // Absent and explicit-default layouts stay omitted, so a defaults backup
  // never stomps another device's customised home.
  assert.equal('homeSectionOrder' in buildBackupPayload(base), false);
  assert.equal('homeHiddenSections' in buildBackupPayload(base), false);
  const defaults = buildBackupPayload({
    ...base,
    homeSectionOrder: HOME_CANONICAL,
    homeHiddenSections: [],
  });
  assert.equal('homeSectionOrder' in defaults, false);
  assert.equal('homeHiddenSections' in defaults, false);
  // Corrupt values sanitise back TO defaults, so they also stay omitted.
  const corrupt = buildBackupPayload({
    ...base,
    homeSectionOrder: ['bogus'],
    homeHiddenSections: ['hero', 'recent'],
  });
  assert.equal('homeSectionOrder' in corrupt, false);
  assert.equal('homeHiddenSections' in corrupt, false);

  // Non-default order only: BOTH fields ride along (sanitised).
  const reordered = buildBackupPayload({
    ...base,
    homeSectionOrder: ['budgets', 'hero', 'bogus'],
    homeHiddenSections: [],
  });
  assert.deepEqual(reordered.homeSectionOrder, [
    'hero',
    'budgets',
    'safeToSpend',
    'reviewBanner',
    'shortcuts',
    'bankAccounts',
    'recent',
    'activity',
  ]);
  assert.deepEqual(reordered.homeHiddenSections, []);

  // Non-default hidden only: BOTH fields ride along (sanitised, locked dropped).
  const hiddenOnly = buildBackupPayload({
    ...base,
    homeSectionOrder: HOME_CANONICAL,
    homeHiddenSections: ['activity', 'hero', 'bogus'],
  });
  assert.deepEqual(hiddenOnly.homeSectionOrder, HOME_CANONICAL);
  assert.deepEqual(hiddenOnly.homeHiddenSections, ['activity']);
});

test('extractBackupSettingsPatch: home layout surfaces only when a backup field is present (older backups untouched)', () => {
  const current = {
    monthlyLimitPaise: 3_000_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    homeSectionOrder: ['hero', 'budgets', 'safeToSpend', 'reviewBanner', 'shortcuts', 'bankAccounts', 'recent', 'activity'],
    homeHiddenSections: ['budgets'],
  };
  assert.equal(extractBackupSettingsPatch({}, current).homeSectionOrder, undefined);
  assert.equal(extractBackupSettingsPatch({}, current).homeHiddenSections, undefined);
  assert.equal(
    extractBackupSettingsPatch({ homeSectionOrder: 'nope', homeHiddenSections: 42 }, current)
      .homeSectionOrder,
    undefined,
  );
  // Order-only backup: hidden sanitises to the default [].
  const orderOnly = extractBackupSettingsPatch({ homeSectionOrder: ['recent', 'hero'] }, current);
  assert.deepEqual(orderOnly.homeSectionOrder, [
    'hero',
    'recent',
    'safeToSpend',
    'reviewBanner',
    'shortcuts',
    'budgets',
    'bankAccounts',
    'activity',
  ]);
  assert.deepEqual(orderOnly.homeHiddenSections, []);
  // Hidden-only backup: order sanitises to canonical; locked ids dropped.
  const hiddenOnly = extractBackupSettingsPatch({ homeHiddenSections: ['hero', 'activity'] }, current);
  assert.deepEqual(hiddenOnly.homeSectionOrder, HOME_CANONICAL);
  assert.deepEqual(hiddenOnly.homeHiddenSections, ['activity']);
});

test('backup round-trip: customised home layout survives payload -> patch; defaults leave current untouched', () => {
  const payload = buildBackupPayload({
    monthlyLimitPaise: 500_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    homeSectionOrder: ['activity', 'hero', 'shortcuts'],
    homeHiddenSections: ['budgets', 'recent'],
    transactions: [],
  });
  const current = {
    monthlyLimitPaise: 3_000_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    homeSectionOrder: HOME_CANONICAL,
    homeHiddenSections: [],
  };
  const restored = extractBackupSettingsPatch(payload, current);
  assert.deepEqual(restored.homeSectionOrder, payload.homeSectionOrder);
  assert.deepEqual(restored.homeHiddenSections, payload.homeHiddenSections);

  const defaultsPayload = buildBackupPayload({
    monthlyLimitPaise: 500_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    homeSectionOrder: HOME_CANONICAL,
    homeHiddenSections: [],
    transactions: [],
  });
  const preserved = extractBackupSettingsPatch(defaultsPayload, current);
  assert.equal(preserved.homeSectionOrder, undefined);
  assert.equal(preserved.homeHiddenSections, undefined);
});

test('sanitizeNumberFormat/sanitizeDateFormat: exact enums pass, everything else -> null', () => {
  assert.equal(sanitizeNumberFormat('in'), 'in');
  assert.equal(sanitizeNumberFormat('intl'), 'intl');
  assert.equal(sanitizeNumberFormat('IN'), null);
  assert.equal(sanitizeNumberFormat('en-IN'), null);
  assert.equal(sanitizeNumberFormat(''), null);
  assert.equal(sanitizeNumberFormat(undefined), null);
  assert.equal(sanitizeNumberFormat(null), null);
  assert.equal(sanitizeNumberFormat(42), null);
  assert.equal(sanitizeDateFormat('DMY'), 'DMY');
  assert.equal(sanitizeDateFormat('MDY'), 'MDY');
  assert.equal(sanitizeDateFormat('ISO'), 'ISO');
  assert.equal(sanitizeDateFormat('dmy'), null);
  assert.equal(sanitizeDateFormat('YMD'), null);
  assert.equal(sanitizeDateFormat(undefined), null);
  assert.equal(sanitizeDateFormat(null), null);
  assert.equal(sanitizeDateFormat(0), null);
});

test('buildBackupPayload: numberFormat/dateFormat included only when non-default', () => {
  const base = {
    monthlyLimitPaise: 500_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    transactions: [],
  };
  assert.equal('numberFormat' in buildBackupPayload(base), false);
  assert.equal('dateFormat' in buildBackupPayload(base), false);
  assert.equal('numberFormat' in buildBackupPayload({ ...base, numberFormat: 'in' }), false);
  assert.equal('dateFormat' in buildBackupPayload({ ...base, dateFormat: 'DMY' }), false);
  // Unknown values sanitise away entirely, never into the payload.
  assert.equal('numberFormat' in buildBackupPayload({ ...base, numberFormat: 'bogus' }), false);
  assert.equal('dateFormat' in buildBackupPayload({ ...base, dateFormat: 'bogus' }), false);
  const payload = buildBackupPayload({ ...base, numberFormat: 'intl', dateFormat: 'ISO' });
  assert.equal(payload.numberFormat, 'intl');
  assert.equal(payload.dateFormat, 'ISO');
  const mdy = buildBackupPayload({ ...base, dateFormat: 'MDY' });
  assert.equal(mdy.dateFormat, 'MDY');
  assert.equal('numberFormat' in mdy, false);
});

test('extractBackupSettingsPatch: formats surface only when present and valid', () => {
  const current = {
    monthlyLimitPaise: 3_000_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    numberFormat: 'intl',
    dateFormat: 'MDY',
  };
  // Older backups (no such fields) leave this device's formats untouched.
  assert.equal(extractBackupSettingsPatch({}, current).numberFormat, undefined);
  assert.equal(extractBackupSettingsPatch({}, current).dateFormat, undefined);
  assert.equal(extractBackupSettingsPatch({ numberFormat: 'bogus' }, current).numberFormat, undefined);
  assert.equal(extractBackupSettingsPatch({ dateFormat: 'bogus' }, current).dateFormat, undefined);
  assert.equal(extractBackupSettingsPatch({ numberFormat: 42 }, current).numberFormat, undefined);
  assert.equal(extractBackupSettingsPatch({ dateFormat: null }, current).dateFormat, undefined);
  // Valid values (incl. the defaults, when a backup spells them) surface.
  const restored = extractBackupSettingsPatch(
    { numberFormat: 'in', dateFormat: 'ISO' },
    current,
  );
  assert.equal(restored.numberFormat, 'in');
  assert.equal(restored.dateFormat, 'ISO');
});

test('formats backup round-trip: non-defaults survive payload -> patch; defaults leave current untouched', () => {
  const current = {
    monthlyLimitPaise: 3_000_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    numberFormat: 'in',
    dateFormat: 'DMY',
  };
  const payload = buildBackupPayload({
    monthlyLimitPaise: 500_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    numberFormat: 'intl',
    dateFormat: 'MDY',
    transactions: [],
  });
  const restored = extractBackupSettingsPatch(payload, current);
  assert.equal(restored.numberFormat, 'intl');
  assert.equal(restored.dateFormat, 'MDY');
  const defaultsPayload = buildBackupPayload({
    monthlyLimitPaise: 500_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    transactions: [],
  });
  const preserved = extractBackupSettingsPatch(defaultsPayload, current);
  assert.equal(preserved.numberFormat, undefined);
  assert.equal(preserved.dateFormat, undefined);
});

// --- Tracked-bill anchorMs persistence ------------------------------------

function makeBill(overrides = {}) {
  return {
    id: 'bill-1',
    merchant: 'Rent',
    amountPaise: 1_200_000,
    cadence: 'Monthly',
    nextDueMs: 1_700_000_000_000 + 28 * DAY_MS,
    lastPaidMs: null,
    paymentsMade: 0,
    totalPayments: null,
    fundingAccountKey: null,
    active: true,
    note: null,
    ...overrides,
  };
}

test('sanitizeTrackedBills: valid anchorMs preserved (rounded), even when nextDueMs has advanced', () => {
  const anchor = 1_700_000_000_000;
  const out = sanitizeTrackedBills([makeBill({ anchorMs: anchor + 0.4 })]);
  assert.equal(out.length, 1);
  assert.equal(out[0].anchorMs, anchor);
  assert.equal(out[0].nextDueMs, anchor + 28 * DAY_MS);
});

test('sanitizeTrackedBills: present-but-invalid anchorMs dropped (omitted), never fabricated', () => {
  for (const bad of [null, 0, -5, Number.NaN, Number.POSITIVE_INFINITY, '1700000000000', true]) {
    const out = sanitizeTrackedBills([makeBill({ anchorMs: bad })]);
    assert.equal(out.length, 1);
    assert.equal('anchorMs' in out[0], false, `anchorMs=${String(bad)} must omit the field`);
  }
});

test('sanitizeTrackedBills: absent anchorMs migrates once from nextDueMs (idempotent under later due changes)', () => {
  const legacy = makeBill();
  const first = sanitizeTrackedBills([legacy]);
  assert.equal(first[0].anchorMs, legacy.nextDueMs);
  // Second sanitize with an advanced nextDueMs keeps the first derived anchor.
  const second = sanitizeTrackedBills([{ ...first[0], nextDueMs: legacy.nextDueMs + 30 * DAY_MS }]);
  assert.equal(second[0].anchorMs, legacy.nextDueMs);
  assert.equal(second[0].nextDueMs, legacy.nextDueMs + 30 * DAY_MS);
});

test('backup round-trip: bill anchorMs survives buildBackupPayload -> extractBackupSettingsPatch', () => {
  const anchor = 1_700_000_000_000;
  const bill = makeBill({ anchorMs: anchor });
  const payload = buildBackupPayload({
    monthlyLimitPaise: 500_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    trackedBills: [bill],
    transactions: [],
  });
  assert.deepEqual(payload.trackedBills, [bill]);
  const current = {
    monthlyLimitPaise: 3_000_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    trackedBills: [],
  };
  const restored = extractBackupSettingsPatch(payload, current);
  assert.deepEqual(restored.trackedBills, [bill]);
});

// --- DB v7 outcome fields (snippet / kind / confidence / card bills) -------

function makeTx(overrides = {}) {
  return {
    id: 7,
    amountPaise: 12_500,
    merchant: 'Zomato',
    category: 'Food',
    isIncome: false,
    upiRef: null,
    balancePaise: null,
    accountMask: '1234',
    bankName: 'HDFC',
    needsReview: false,
    paymentMethod: 'UPI',
    note: null,
    sender: 'AD-HDFCBK-S',
    timestampMs: 1_700_000_000_000,
    contentHash: '42',
    isDeleted: false,
    ...overrides,
  };
}

test('sanitizeEvidenceSnippet: keeps a clean one-liner (trimmed), null for non-strings/blank', () => {
  assert.equal(sanitizeEvidenceSnippet('Rs 125 debited to Zomato'), 'Rs 125 debited to Zomato');
  assert.equal(sanitizeEvidenceSnippet('  padded snippet  '), 'padded snippet');
  assert.equal(sanitizeEvidenceSnippet(''), null);
  assert.equal(sanitizeEvidenceSnippet('   '), null);
  assert.equal(sanitizeEvidenceSnippet(null), null);
  assert.equal(sanitizeEvidenceSnippet(undefined), null);
  assert.equal(sanitizeEvidenceSnippet(42), null);
  assert.equal(sanitizeEvidenceSnippet({}), null);
});

test('sanitizeEvidenceSnippet: any control char (incl. newline/tab) drops to null, never partial-scrubbed', () => {
  assert.equal(sanitizeEvidenceSnippet('line one\nline two'), null);
  assert.equal(sanitizeEvidenceSnippet('tab\there'), null);
  assert.equal(sanitizeEvidenceSnippet('bell\u0007ring'), null);
  assert.equal(sanitizeEvidenceSnippet('del\u007fchar'), null);
});

test('sanitizeEvidenceSnippet: overlong truncates to 120 codepoints at a char boundary (emoji-safe)', () => {
  const out = sanitizeEvidenceSnippet('a'.repeat(119) + '\u{1F600}' + 'b'.repeat(10));
  assert.equal([...out].length, 120);
  assert.ok(out.endsWith('\u{1F600}'), 'surrogate pair must survive intact, never sliced');
  assert.equal(sanitizeEvidenceSnippet('x'.repeat(121)), 'x'.repeat(120));
  assert.equal(sanitizeEvidenceSnippet('x'.repeat(120)), 'x'.repeat(120));
});

test('sanitizeOutcomeKind: closed whitelist only, exact match', () => {
  for (const kind of ['debit', 'credit', 'card_bill', 'upcoming', 'financial_unparsed', 'non_financial']) {
    assert.equal(sanitizeOutcomeKind(kind), kind);
  }
  for (const bad of ['DEBIT', 'transfer', 'foo', '', null, undefined, 1, {}]) {
    assert.equal(sanitizeOutcomeKind(bad), null, `kind=${String(bad)}`);
  }
});

test('sanitizeTxConfidence: finite 0..1 kept, everything else null', () => {
  assert.equal(sanitizeTxConfidence(0), 0);
  assert.equal(sanitizeTxConfidence(0.85), 0.85);
  assert.equal(sanitizeTxConfidence(1), 1);
  for (const bad of [-0.1, 1.1, Number.NaN, Number.POSITIVE_INFINITY, '0.5', null, undefined]) {
    assert.equal(sanitizeTxConfidence(bad), null, `confidence=${String(bad)}`);
  }
});

test('sanitizeReviewReason/sanitizeTxGroupId: clean codes kept, garbage null', () => {
  assert.equal(sanitizeReviewReason('uncorroborated'), 'uncorroborated');
  assert.equal(sanitizeReviewReason('bad\ncode'), null);
  assert.equal(sanitizeReviewReason('  '), null);
  assert.equal(sanitizeReviewReason(7), null);
  assert.equal(sanitizeTxGroupId('trip-goa'), 'trip-goa');
  assert.equal(sanitizeTxGroupId(null), null);
});

test('withSanitizedOutcomeFields: sanitizes outcome fields, preserves the rest, absent -> null', () => {
  const clean = withSanitizedOutcomeFields(
    makeTx({ evidenceSnippet: 'ok snippet', outcomeKind: 'debit', confidence: 0.9, reviewReason: 'uncorroborated', groupId: null }),
  );
  assert.equal(clean.evidenceSnippet, 'ok snippet');
  assert.equal(clean.outcomeKind, 'debit');
  assert.equal(clean.confidence, 0.9);
  assert.equal(clean.merchant, 'Zomato');
  const dirty = withSanitizedOutcomeFields(
    makeTx({ evidenceSnippet: 'bad\nsnippet', outcomeKind: 'bogus', confidence: 9, reviewReason: 3, groupId: '' }),
  );
  assert.equal(dirty.evidenceSnippet, null);
  assert.equal(dirty.outcomeKind, null);
  assert.equal(dirty.confidence, null);
  assert.equal(dirty.reviewReason, null);
  assert.equal(dirty.groupId, null);
  const bare = withSanitizedOutcomeFields(makeTx());
  assert.equal(bare.evidenceSnippet, null);
  assert.equal(bare.outcomeKind, null);
  assert.equal(bare.confidence, null);
});

test('backup round-trip: snippet/kind/confidence survive JSON backup; garbage degrades, row kept', () => {
  const payload = buildBackupPayload({
    monthlyLimitPaise: 500_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    transactions: [
      makeTx({ evidenceSnippet: 'Rs 125 debited', outcomeKind: 'debit', confidence: 0.75 }),
      makeTx({ id: 8, evidenceSnippet: 'evil\n'.repeat(50), outcomeKind: 'nope', confidence: 'high' }),
      makeTx({ id: 9 }),
    ],
  });
  const roundTripped = JSON.parse(JSON.stringify(payload.transactions));
  assert.equal(roundTripped.length, 3);
  assert.equal(roundTripped[0].evidenceSnippet, 'Rs 125 debited');
  assert.equal(roundTripped[0].outcomeKind, 'debit');
  assert.equal(roundTripped[0].confidence, 0.75);
  assert.equal(roundTripped[1].evidenceSnippet, null);
  assert.equal(roundTripped[1].outcomeKind, null);
  assert.equal(roundTripped[1].confidence, null);
  assert.equal(roundTripped[2].evidenceSnippet, null);
  assert.equal(roundTripped[2].merchant, 'Zomato');
});

test('sanitizeCardBills: canonical rows kept, bad rows dropped, min>total nulled, aliases dropped', () => {
  const out = sanitizeCardBills([
    {
      id: 1, sender: 'AD-HDFCBK-S', bankName: 'HDFC', accountMask: '1234',
      totalDuePaise: 500_000, minDuePaise: 25_000, dueMs: 1_700_100_000_123.6,
      receivedMs: 1_700_000_000_000, issuer: 'HDFC', totalPaise: 500_000, mask: '1234', createdMs: 1_700_000_000_000,
    },
    { id: 2, sender: 'X', bankName: null, accountMask: null, totalDuePaise: 1000, minDuePaise: 5000, dueMs: null, receivedMs: 5 },
    { id: 'bad', sender: 'X', receivedMs: 5 },
    { id: 3, sender: '', receivedMs: 5 },
    { id: 4, sender: 'X', receivedMs: Number.NaN },
    { id: 5, sender: 'Y', bankName: 42, accountMask: '5678', totalDuePaise: -1, minDuePaise: 10.5, dueMs: 'soon', receivedMs: 9 },
    'junk',
    null,
  ]);
  assert.equal(out.length, 3);
  assert.deepEqual(out[0], {
    id: 1, sender: 'AD-HDFCBK-S', bankName: 'HDFC', accountMask: '1234',
    totalDuePaise: 500_000, minDuePaise: 25_000, dueMs: 1_700_100_000_124, receivedMs: 1_700_000_000_000,
  });
  assert.equal('issuer' in out[0], false);
  assert.equal(out[1].minDuePaise, null);
  assert.equal(out[2].bankName, null);
  assert.equal(out[2].totalDuePaise, null);
  assert.equal(out[2].minDuePaise, null);
  assert.equal(out[2].dueMs, null);
  assert.deepEqual(sanitizeCardBills(null), []);
  assert.deepEqual(sanitizeCardBills('nope'), []);
});

// --- Scheduled-backup interval sanitizer + due computation -------------------

test('sanitizeBackupIntervalHours: 0=off, fractional rounds to whole hours, cap 720', () => {
  assert.equal(BACKUP_INTERVAL_MAX_HOURS, 720);
  assert.equal(sanitizeBackupIntervalHours(0), 0);
  // Math.round semantics: .4 down, .5 up — a rounded-to-0 value is off too.
  assert.equal(sanitizeBackupIntervalHours(0.4), 0);
  assert.equal(sanitizeBackupIntervalHours(0.5), 1);
  assert.equal(sanitizeBackupIntervalHours(1.4), 1);
  assert.equal(sanitizeBackupIntervalHours(1.5), 2);
  assert.equal(sanitizeBackupIntervalHours(23.6), 24);
  assert.equal(sanitizeBackupIntervalHours(168), 168);
  assert.equal(sanitizeBackupIntervalHours(720), 720);
  assert.equal(sanitizeBackupIntervalHours(721), 720);
  assert.equal(sanitizeBackupIntervalHours(9999), 720);
});

test('sanitizeBackupIntervalHours: negatives -> 0; NaN/Infinity/non-number -> null', () => {
  assert.equal(sanitizeBackupIntervalHours(-1), 0);
  assert.equal(sanitizeBackupIntervalHours(-720), 0);
  assert.equal(sanitizeBackupIntervalHours(-0.4), 0);
  for (const bad of [Number.NaN, Number.POSITIVE_INFINITY, Number.NEGATIVE_INFINITY, '24', '0', null, undefined, true, {}, []]) {
    assert.equal(sanitizeBackupIntervalHours(bad), null, `interval=${String(bad)}`);
  }
});

test('isScheduledBackupDue: interval 0 (or unsanitizable) is never due', () => {
  const now = 1_700_000_000_000;
  for (const off of [0, 0.4, -5, null, undefined, Number.NaN, Number.POSITIVE_INFINITY, '24']) {
    // Even never-backed-up and long-stale timestamps stay not-due when off.
    assert.equal(isScheduledBackupDue(null, off, now), false, `interval=${String(off)}`);
    assert.equal(isScheduledBackupDue(now - 10_000 * 3_600_000, off, now), false, `interval=${String(off)}`);
  }
});

test('isScheduledBackupDue: never-backed-up (null/invalid lastBackup) is due once scheduled', () => {
  const now = 1_700_000_000_000;
  for (const never of [null, undefined, 0, -1, Number.NaN, Number.POSITIVE_INFINITY, '2026-01-01']) {
    assert.equal(isScheduledBackupDue(never, 24, now), true, `lastBackup=${String(never)}`);
  }
  // Fractional intervals sanitize inside the due check too (1.5 -> 2h).
  assert.equal(isScheduledBackupDue(null, 1.5, now), true);
});

test('isScheduledBackupDue: exact interval equality is due; 1ms before is not', () => {
  const last = 1_700_000_000_000;
  const intervalMs = 24 * 3_600_000;
  assert.equal(isScheduledBackupDue(last, 24, last + intervalMs - 1), false);
  assert.equal(isScheduledBackupDue(last, 24, last + intervalMs), true);
  assert.equal(isScheduledBackupDue(last, 24, last + intervalMs + 1), true);
  // Rounding: 1.5h sanitizes to 2h, so 1h elapsed is not yet due, 2h is.
  assert.equal(isScheduledBackupDue(last, 1.5, last + 3_600_000), false);
  assert.equal(isScheduledBackupDue(last, 1.5, last + 2 * 3_600_000), true);
});

test('sanitizeCorrectionEventCounters: absent/corrupt shapes yield defaults; fields sanitize independently', () => {
  const d = { approveAsIs: 0, fixFields: 0, editNeverReviewed: 0 };
  assert.deepEqual(DEFAULT_CORRECTION_EVENT_COUNTERS, d);
  for (const bad of [null, undefined, 42, 'x', [], true]) {
    assert.deepEqual(sanitizeCorrectionEventCounters(bad), d, `raw=${String(bad)}`);
  }
  assert.deepEqual(sanitizeCorrectionEventCounters({ approveAsIs: 3, fixFields: 2, editNeverReviewed: 1 }), {
    approveAsIs: 3,
    fixFields: 2,
    editNeverReviewed: 1,
  });
  // One bad field never nukes the surviving counts; floats/negatives/strings -> 0.
  assert.deepEqual(
    sanitizeCorrectionEventCounters({ approveAsIs: 5, fixFields: -1, editNeverReviewed: '9' }),
    { approveAsIs: 5, fixFields: 0, editNeverReviewed: 0 },
  );
  assert.deepEqual(
    sanitizeCorrectionEventCounters({ approveAsIs: 1.5, fixFields: Number.NaN, editNeverReviewed: 2 ** 53 }),
    { approveAsIs: 0, fixFields: 0, editNeverReviewed: 0 },
  );
  // Fresh object every call; defaults never mutated.
  const a = sanitizeCorrectionEventCounters(null);
  a.approveAsIs = 99;
  assert.equal(DEFAULT_CORRECTION_EVENT_COUNTERS.approveAsIs, 0);
});

test('classifyCorrectionEvent: approve-as-is vs fix vs edit-never-reviewed vs no-op save', () => {
  assert.equal(classifyCorrectionEvent(true, false), 'approveAsIs');
  assert.equal(classifyCorrectionEvent(true, true), 'fixFields');
  assert.equal(classifyCorrectionEvent(false, true), 'editNeverReviewed');
  assert.equal(classifyCorrectionEvent(false, false), null);
});

test('correctionFixRate: fix share of reviewed saves; editNeverReviewed excluded; null at zero', () => {
  assert.deepEqual(correctionFixRate({ approveAsIs: 0, fixFields: 0, editNeverReviewed: 0 }), {
    rate: null,
    reviewedEvents: 0,
  });
  assert.deepEqual(correctionFixRate({ approveAsIs: 7, fixFields: 3, editNeverReviewed: 99 }), {
    rate: 0.3,
    reviewedEvents: 10,
  });
  assert.deepEqual(correctionFixRate({ approveAsIs: 0, fixFields: 4, editNeverReviewed: 0 }), {
    rate: 1,
    reviewedEvents: 4,
  });
  // Corrupt shapes sanitize instead of yielding NaN/Infinity.
  assert.deepEqual(correctionFixRate(null), { rate: null, reviewedEvents: 0 });
  assert.deepEqual(correctionFixRate({ approveAsIs: -1, fixFields: Number.NaN, editNeverReviewed: 2 ** 53 }), {
    rate: null,
    reviewedEvents: 0,
  });
});

test('applyCorrectionEvent: increments exactly one counter, never mutates input', () => {
  const start = Object.freeze({ approveAsIs: 1, fixFields: 2, editNeverReviewed: 3 });
  assert.deepEqual(applyCorrectionEvent(start, 'approveAsIs'), { approveAsIs: 2, fixFields: 2, editNeverReviewed: 3 });
  assert.deepEqual(applyCorrectionEvent(start, 'fixFields'), { approveAsIs: 1, fixFields: 3, editNeverReviewed: 3 });
  assert.deepEqual(applyCorrectionEvent(start, 'editNeverReviewed'), { approveAsIs: 1, fixFields: 2, editNeverReviewed: 4 });
  assert.deepEqual(applyCorrectionEvent(start, null), { approveAsIs: 1, fixFields: 2, editNeverReviewed: 3 });
  assert.deepEqual(applyCorrectionEvent(null, 'fixFields'), { approveAsIs: 0, fixFields: 1, editNeverReviewed: 0 });
});

test('isScheduledBackupDue: future lastBackup -> not due (computed, negative elapsed)', () => {
  const now = 1_700_000_000_000;
  assert.equal(isScheduledBackupDue(now + 3_600_000, 1, now), false);
  assert.equal(isScheduledBackupDue(now + 24 * 3_600_000, 24, now), false);
  // Just-backed-up (elapsed well under the interval) is likewise not due.
  assert.equal(isScheduledBackupDue(now - 1_000, 24, now), false);
});

// --- Bill-reminder opt-in + overdue fired-set (T-D2) --------------------------

test('sanitizeBillRemindersOptIn: only real booleans survive; everything else is null (hydrate keeps prior)', () => {
  assert.equal(sanitizeBillRemindersOptIn(true), true);
  assert.equal(sanitizeBillRemindersOptIn(false), false);
  for (const bad of ['true', 'false', 1, 0, null, undefined, {}, [], Number.NaN]) {
    assert.equal(sanitizeBillRemindersOptIn(bad), null, `optIn=${String(bad)}`);
  }
});

test('billReminderOverdueKey: billKey|dueDateKey for valid parts, null otherwise', () => {
  assert.equal(billReminderOverdueKey('b1', '2026-02-10'), 'b1|2026-02-10');
  assert.equal(billReminderOverdueKey('cardacct:hdfc-bank-1234', '2026-02-12'), 'cardacct:hdfc-bank-1234|2026-02-12');
  assert.equal(billReminderOverdueKey('a|b', '2026-02-10'), 'a|b|2026-02-10', 'pipes inside billKey ride along verbatim');
  assert.equal(billReminderOverdueKey('', '2026-02-10'), null);
  assert.equal(billReminderOverdueKey('   ', '2026-02-10'), null);
  assert.equal(billReminderOverdueKey(null, '2026-02-10'), null);
  assert.equal(billReminderOverdueKey('b1', '2026-2-10'), null);
  assert.equal(billReminderOverdueKey('b1', '10/02/2026'), null);
  assert.equal(billReminderOverdueKey('b1', '2026-13-01'), null);
  assert.equal(billReminderOverdueKey('b1', '2026-02-32'), null);
  assert.equal(billReminderOverdueKey('b1', ''), null);
  assert.equal(billReminderOverdueKey('b1', null), null);
  assert.equal(billReminderOverdueKey('b1\nx', '2026-02-10'), null, 'control chars never enter a persisted key');
});

test('sanitizeBillReminderOverdueFiredKeys: valid keys kept verbatim, invalid dropped, deduped, newest kept at cap', () => {
  assert.deepEqual(sanitizeBillReminderOverdueFiredKeys(null), []);
  assert.deepEqual(sanitizeBillReminderOverdueFiredKeys('b1|2026-02-10'), []);
  assert.deepEqual(sanitizeBillReminderOverdueFiredKeys({}), []);
  const out = sanitizeBillReminderOverdueFiredKeys([
    'b1|2026-02-10',
    'b1|2026-02-10', // dup
    'cardacct:x|2026-03-01',
    'a|b|2026-02-10', // pipe inside billKey
    '|2026-02-10', // empty billKey
    'b2|not-a-date',
    'b2|2026-13-40',
    '',
    42,
    null,
    'b3|2026-02-10\n',
  ]);
  assert.deepEqual(out, ['b1|2026-02-10', 'cardacct:x|2026-03-01', 'a|b|2026-02-10']);
  const many = Array.from({ length: BILL_REMINDER_OVERDUE_FIRED_KEYS_MAX + 100 }, (_, i) =>
    billReminderOverdueKey(`bill-${i}`, '2026-02-10'),
  );
  const capped = sanitizeBillReminderOverdueFiredKeys(many);
  assert.equal(capped.length, BILL_REMINDER_OVERDUE_FIRED_KEYS_MAX);
  assert.equal(capped[0], 'bill-100|2026-02-10', 'cap keeps the newest keys (tail)');
  assert.equal(capped[capped.length - 1], `bill-${BILL_REMINDER_OVERDUE_FIRED_KEYS_MAX + 99}|2026-02-10`);
});

test('withBillReminderOverdueFiredKeys: merges sanitized additions without mutating existing', () => {
  const existing = Object.freeze(['b1|2026-02-10']);
  assert.deepEqual(withBillReminderOverdueFiredKeys(existing, ['b2|2026-02-11', 'b1|2026-02-10', 'junk']), [
    'b1|2026-02-10',
    'b2|2026-02-11',
  ]);
  assert.deepEqual(withBillReminderOverdueFiredKeys(existing, []), ['b1|2026-02-10']);
  assert.deepEqual(withBillReminderOverdueFiredKeys(null, ['b9|2026-01-01']), ['b9|2026-01-01']);
  assert.deepEqual(existing, ['b1|2026-02-10'], 'existing array is not mutated');
});
