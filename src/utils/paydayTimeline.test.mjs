import test from 'node:test';
import assert from 'node:assert/strict';
import { buildPaydayTimeline } from './paydayTimeline.ts';

const DAY_MS = 86_400_000;
const at = (y, m, day, hour = 12, minute = 0, second = 0, ms = 0) =>
  new Date(y, m, day, hour, minute, second, ms).getTime();

// Feb 10 2026, noon local. February 2026 has 28 days.
const NOW = at(2026, 1, 10);

function bill(over = {}) {
  return {
    id: 'rent-1',
    merchant: 'Rent',
    amountPaise: 100_000,
    cadence: 'Monthly',
    nextDueMs: at(2026, 1, 20),
    lastPaidMs: null,
    paymentsMade: 0,
    totalPayments: null,
    active: true,
    ...over,
  };
}

function card(over = {}) {
  return {
    key: 'key-a',
    label: 'Card A',
    statementDay: 15,
    active: true,
    ...over,
  };
}

test('bill and card events interleave in one sorted feed', () => {
  const events = buildPaydayTimeline({
    bills: [
      bill({ id: 'rent-1', merchant: 'Rent', nextDueMs: at(2026, 0, 20) }),
      bill({
        id: 'gym-1',
        merchant: 'Gym',
        amountPaise: 5_000,
        cadence: 'Weekly',
        nextDueMs: at(2026, 1, 12),
      }),
    ],
    cards: [card()],
    nowMs: NOW,
  });
  assert.deepEqual(
    events.map((e) => [e.dateMs, e.kind, e.label]),
    [
      [at(2026, 1, 12), 'bill', 'Gym'],
      [at(2026, 1, 15), 'card-statement', 'Card A'],
      [at(2026, 1, 19), 'bill', 'Gym'],
      [at(2026, 1, 20), 'bill', 'Rent'],
      [at(2026, 1, 26), 'bill', 'Gym'],
      [at(2026, 2, 5), 'bill', 'Gym'],
      [at(2026, 2, 12), 'bill', 'Gym'],
      [at(2026, 2, 15), 'card-statement', 'Card A'],
      [at(2026, 2, 19), 'bill', 'Gym'],
      [at(2026, 2, 20), 'bill', 'Rent'],
      [at(2026, 2, 26), 'bill', 'Gym'],
    ],
  );
  // Card lines carry no amount: the owed-at-close figure is unknowable
  // here, so the event shape pins amountPaise to null (never invented).
  assert.deepEqual(events[1], {
    dateMs: at(2026, 1, 15),
    kind: 'card-statement',
    label: 'Card A',
    amountPaise: null,
    sourceId: 'key-a',
  });
  assert.deepEqual(events[0], {
    dateMs: at(2026, 1, 12),
    kind: 'bill',
    label: 'Gym',
    amountPaise: 5_000,
    sourceId: 'gym-1',
  });
});

test('Feb clamp: Jan31 monthly anchor lands on Feb28', () => {
  const events = buildPaydayTimeline({
    bills: [bill({ nextDueMs: at(2026, 0, 31) })],
    cards: [],
    nowMs: NOW,
  });
  // Mar31 is past the default 45-day horizon (Mar27), so only Feb28 shows.
  assert.deepEqual(
    events.map((e) => e.dateMs),
    [at(2026, 1, 28)],
  );
});

test('window is (nowMs, nowMs + horizonDays]: both edges', () => {
  const events = buildPaydayTimeline({
    bills: [
      bill({ id: 'at-now', merchant: 'AtNow', nextDueMs: NOW }),
      bill({ id: 'just-after', merchant: 'JustAfterNow', nextDueMs: NOW + 1 }),
      bill({ id: 'at-end', merchant: 'AtHorizonEnd', nextDueMs: NOW + 10 * DAY_MS }),
      bill({ id: 'past-end', merchant: 'PastHorizonEnd', nextDueMs: NOW + 10 * DAY_MS + 1 }),
    ],
    cards: [],
    nowMs: NOW,
    horizonDays: 10,
  });
  assert.deepEqual(
    events.map((e) => e.label),
    ['JustAfterNow', 'AtHorizonEnd'],
  );
});

test('ended, inactive and invalid bill rows are skipped; valid sibling kept', () => {
  const bad = [
    bill({ id: 'ended', merchant: 'BadEnded', paymentsMade: 3, totalPayments: 3 }),
    bill({ id: 'inactive', merchant: 'BadInactive', active: false }),
    bill({ id: 'zero-amt', merchant: 'BadZeroAmount', amountPaise: 0 }),
    bill({ id: 'neg-amt', merchant: 'BadNegativeAmount', amountPaise: -5 }),
    bill({ id: 'frac-amt', merchant: 'BadFractionalAmount', amountPaise: 1.5 }),
    bill({ id: 'unsafe-amt', merchant: 'BadUnsafeAmount', amountPaise: 2 ** 53 }),
    bill({ id: 'daily', merchant: 'BadCadence', cadence: 'Daily' }),
    bill({ id: 'nan-due', merchant: 'BadNanDue', nextDueMs: NaN }),
    bill({ id: 'inf-due', merchant: 'BadInfDue', nextDueMs: Infinity }),
    bill({ id: 'zero-due', merchant: 'BadZeroDue', nextDueMs: 0 }),
    bill({ id: 'neg-made', merchant: 'BadPaymentsMade', paymentsMade: -1 }),
    bill({ id: 'frac-made', merchant: 'BadFractionalMade', paymentsMade: 1.5 }),
    bill({ id: 'neg-total', merchant: 'BadTotalPayments', totalPayments: -1 }),
    bill({ id: 'frac-total', merchant: 'BadFractionalTotal', totalPayments: 2.5 }),
    bill({ id: 42, merchant: 'BadIdType' }),
    bill({ id: 'bad-merchant', merchant: null }),
    null,
    'not-a-bill',
  ];
  const events = buildPaydayTimeline({
    bills: [bill({ id: 'valid', merchant: 'Valid' }), ...bad],
    cards: [],
    nowMs: NOW,
    horizonDays: 10,
  });
  assert.deepEqual(events, [
    {
      dateMs: at(2026, 1, 20),
      kind: 'bill',
      label: 'Valid',
      amountPaise: 100_000,
      sourceId: 'valid',
    },
  ]);
});

test('card statementDay 31 clamps to Feb28 (2026 is not a leap year)', () => {
  const events = buildPaydayTimeline({
    bills: [],
    cards: [card({ key: 'key-31', label: 'Card 31', statementDay: 31 })],
    nowMs: NOW,
  });
  assert.deepEqual(events, [
    {
      dateMs: at(2026, 1, 28),
      kind: 'card-statement',
      label: 'Card 31',
      amountPaise: null,
      sourceId: 'key-31',
    },
  ]);
});

test('null/invalid/inactive cards are skipped; valid sibling kept', () => {
  const bad = [
    card({ key: 'null-day', label: 'BadNullDay', statementDay: null }),
    card({ key: 'undef-day', label: 'BadUndefinedDay', statementDay: undefined }),
    card({ key: 'zero-day', label: 'BadZeroDay', statementDay: 0 }),
    card({ key: 'day-32', label: 'BadDay32', statementDay: 32 }),
    card({ key: 'frac-day', label: 'BadFractionalDay', statementDay: 1.5 }),
    card({ key: 'nan-day', label: 'BadNanDay', statementDay: NaN }),
    card({ key: 'inactive', label: 'BadInactiveCard', statementDay: 20, active: false }),
    card({ key: 7, label: 'BadKeyType', statementDay: 20 }),
    card({ key: 'bad-label', label: 9, statementDay: 20 }),
    null,
    'not-a-card',
  ];
  const events = buildPaydayTimeline({
    bills: [],
    cards: [card({ key: 'valid', label: 'Valid Card', statementDay: 20 }), ...bad],
    nowMs: NOW,
    horizonDays: 10,
  });
  assert.deepEqual(events, [
    {
      dateMs: at(2026, 1, 20),
      kind: 'card-statement',
      label: 'Valid Card',
      amountPaise: null,
      sourceId: 'valid',
    },
  ]);
});

test('card close exactly at nowMs is excluded; next month is included', () => {
  const events = buildPaydayTimeline({
    bills: [],
    cards: [card({ statementDay: 15 })],
    nowMs: at(2026, 1, 15),
  });
  assert.deepEqual(
    events.map((e) => e.dateMs),
    [at(2026, 2, 15)],
  );
});

test('ties: bill before card-statement, then label ascending', () => {
  const sameDay = at(2026, 1, 15);
  const events = buildPaydayTimeline({
    bills: [
      bill({ id: 'b-z', merchant: 'Zebra Bill', nextDueMs: sameDay }),
      bill({ id: 'b-a', merchant: 'Alpha Bill', nextDueMs: sameDay }),
    ],
    cards: [
      card({ key: 'c-z', label: 'Zebra Card', statementDay: 15 }),
      card({ key: 'c-a', label: 'Alpha Card', statementDay: 15 }),
    ],
    nowMs: NOW,
  });
  // Ignore the Mar15 card closes (default horizon) by checking Feb15 only.
  assert.deepEqual(
    events.filter((e) => e.dateMs === sameDay).map((e) => [e.kind, e.label]),
    [
      ['bill', 'Alpha Bill'],
      ['bill', 'Zebra Bill'],
      ['card-statement', 'Alpha Card'],
      ['card-statement', 'Zebra Card'],
    ],
  );
});

test('horizonDays: out-of-range integers clamp to 1..92, non-integers fall back to 45', () => {
  const atMs = (days) => NOW + days * DAY_MS;

  // Clamp high: 200 -> 92. Day 92 included, day 93 excluded.
  const clampedHigh = buildPaydayTimeline({
    bills: [
      bill({ id: 'd92', merchant: 'Day92', nextDueMs: atMs(92) }),
      bill({ id: 'd93', merchant: 'Day93', nextDueMs: atMs(93) }),
    ],
    cards: [],
    nowMs: NOW,
    horizonDays: 200,
  });
  assert.deepEqual(clampedHigh.map((e) => e.label), ['Day92']);

  // Clamp low: 0 -> 1. Day 1 included, day 2 excluded.
  const clampedLow = buildPaydayTimeline({
    bills: [
      bill({ id: 'd1', merchant: 'Day1', nextDueMs: atMs(1) }),
      bill({ id: 'd2', merchant: 'Day2', nextDueMs: atMs(2) }),
    ],
    cards: [],
    nowMs: NOW,
    horizonDays: 0,
  });
  assert.deepEqual(clampedLow.map((e) => e.label), ['Day1']);

  // Fallback: NaN / fractional / non-number -> 45. Day 44 in, day 46 out.
  for (const horizonDays of [NaN, 1.5, '45', Infinity]) {
    const fallback = buildPaydayTimeline({
      bills: [
        bill({ id: 'd44', merchant: 'Day44', nextDueMs: atMs(44) }),
        bill({ id: 'd46', merchant: 'Day46', nextDueMs: atMs(46) }),
      ],
      cards: [],
      nowMs: NOW,
      horizonDays,
    });
    assert.deepEqual(fallback.map((e) => e.label), ['Day44']);
  }

  // Default (omitted) is also 45.
  const byDefault = buildPaydayTimeline({
    bills: [
      bill({ id: 'd44', merchant: 'Day44', nextDueMs: atMs(44) }),
      bill({ id: 'd46', merchant: 'Day46', nextDueMs: atMs(46) }),
    ],
    cards: [],
    nowMs: NOW,
  });
  assert.deepEqual(byDefault.map((e) => e.label), ['Day44']);
});

test('cap: at most 100 events, earliest kept after sorting', () => {
  // 15 weekly bills anchored Feb11: 7 occurrences each inside 45 days
  // (Feb11..Mar25) = 105 events. The cap keeps the earliest 100, so the
  // last kept event is the 10th bill (label order) on the Mar25 round.
  const bills = Array.from({ length: 15 }, (_, i) =>
    bill({
      id: `w-${i}`,
      merchant: `Bill ${String(i).padStart(2, '0')}`,
      cadence: 'Weekly',
      nextDueMs: at(2026, 1, 11),
    }),
  );
  const events = buildPaydayTimeline({ bills, cards: [], nowMs: NOW });
  assert.equal(events.length, 100);
  assert.equal(events[0].dateMs, at(2026, 1, 11));
  assert.deepEqual([events[99].dateMs, events[99].label], [at(2026, 2, 25), 'Bill 09']);
  for (let i = 1; i < events.length; i += 1) {
    assert.ok(events[i].dateMs >= events[i - 1].dateMs, 'dates non-decreasing');
  }
});

test('invalid nowMs or non-object input yields an empty timeline', () => {
  assert.deepEqual(buildPaydayTimeline({ bills: [bill()], cards: [card()], nowMs: NaN }), []);
  assert.deepEqual(
    buildPaydayTimeline({ bills: [bill()], cards: [card()], nowMs: Infinity }),
    [],
  );
  assert.deepEqual(buildPaydayTimeline(null), []);
  assert.deepEqual(buildPaydayTimeline(undefined), []);
});

test('non-array bills/cards are treated as empty, valid sibling side still counts', () => {
  const onlyCards = buildPaydayTimeline({ bills: null, cards: [card()], nowMs: NOW });
  assert.deepEqual(onlyCards.map((e) => e.kind), ['card-statement', 'card-statement']);

  const onlyBills = buildPaydayTimeline({ bills: [bill()], cards: 'nope', nowMs: NOW, horizonDays: 10 });
  assert.deepEqual(onlyBills.map((e) => e.kind), ['bill']);
});

test('frozen inputs are never mutated', () => {
  const b = bill();
  const c = card();
  const billsSnapshot = JSON.parse(JSON.stringify([b]));
  const cardsSnapshot = JSON.parse(JSON.stringify([c]));
  const events = buildPaydayTimeline({
    bills: Object.freeze([Object.freeze(b)]),
    cards: Object.freeze([Object.freeze(c)]),
    nowMs: NOW,
  });
  assert.ok(events.length > 0);
  assert.deepEqual(JSON.parse(JSON.stringify(b)), billsSnapshot[0]);
  assert.deepEqual(JSON.parse(JSON.stringify(c)), cardsSnapshot[0]);
});
