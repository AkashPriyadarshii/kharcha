import test from 'node:test';
import assert from 'node:assert/strict';
import { detectAchievements } from './achievements.ts';

function local(year, month, day, hour = 12, minute = 0) {
  return new Date(year, month - 1, day, hour, minute).getTime();
}

function dayStart(year, month, day) {
  return new Date(year, month - 1, day).getTime();
}

function tx(timestampMs, overrides = {}) {
  return {
    amountPaise: 1000,
    isIncome: false,
    category: 'Food',
    timestampMs,
    ...overrides,
  };
}

function find(result, id) {
  return result.find((a) => a.id === id);
}

function ids(result) {
  return result.map((a) => a.id);
}

const NOW = local(2026, 2, 15);

test('achievements: empty input -> []', () => {
  assert.deepEqual(detectAchievements([], NOW), []);
});

test('achievements: invalid nowMs -> []', () => {
  const rows = [tx(local(2026, 1, 1))];
  for (const bad of [NaN, Infinity, -Infinity]) {
    assert.deepEqual(detectAchievements(rows, bad), [], String(bad));
  }
});

test('achievements: 1 expense row -> only first-transaction with exact ts', () => {
  const ts = local(2026, 1, 1, 9, 30);
  assert.deepEqual(detectAchievements([tx(ts)], NOW), [
    { id: 'first-transaction', unlockedAtMs: ts },
  ]);
});

test('achievements: 1 income row -> only first-transaction with exact ts', () => {
  // Current month (NOW is Feb 15) so no complete-month big-saver can fire.
  const ts = local(2026, 2, 3, 18, 5);
  assert.deepEqual(
    detectAchievements([tx(ts, { isIncome: true, category: 'Salary' })], NOW),
    [{ id: 'first-transaction', unlockedAtMs: ts }],
  );
});

test('achievements: 6-day streak has no week badge; 7th day unlocks at its local start', () => {
  // Jan29,30,31, Feb1,2,3 = 6 consecutive days crossing the month boundary.
  const six = [
    tx(local(2026, 1, 29)),
    tx(local(2026, 1, 30)),
    tx(local(2026, 1, 31)),
    tx(local(2026, 2, 1)),
    tx(local(2026, 2, 2)),
    tx(local(2026, 2, 3)),
  ];
  assert.equal(find(detectAchievements(six, NOW), 'week-of-logging'), undefined);

  const seven = [...six, tx(local(2026, 2, 4, 23, 59))];
  const week = find(detectAchievements(seven, NOW), 'week-of-logging');
  assert.deepEqual(week, { id: 'week-of-logging', unlockedAtMs: dayStart(2026, 2, 4) });
});

test('achievements: a gap day resets the week streak', () => {
  const rows = [];
  for (let d = 1; d <= 6; d += 1) rows.push(tx(local(2026, 1, d)));
  // Jan 7 missing; Jan 8..13 is another 6-day run.
  for (let d = 8; d <= 13; d += 1) rows.push(tx(local(2026, 1, d)));
  assert.equal(find(detectAchievements(rows, NOW), 'week-of-logging'), undefined);

  const unlocked = find(
    detectAchievements([...rows, tx(local(2026, 1, 14))], NOW),
    'week-of-logging',
  );
  assert.deepEqual(unlocked, { id: 'week-of-logging', unlockedAtMs: dayStart(2026, 1, 14) });
});

test('achievements: 20 distinct days unlock month-of-logging at start of 20th day; duplicates do not count', () => {
  const rows = [];
  for (let d = 1; d <= 19; d += 1) rows.push(tx(local(2026, 1, d)));
  // 19 distinct days only: no badge yet (extra row on an existing day).
  rows.push(tx(local(2026, 1, 19, 20)));
  assert.equal(find(detectAchievements(rows, NOW), 'month-of-logging'), undefined);

  rows.push(tx(local(2026, 1, 20, 8, 15)));
  rows.push(tx(local(2026, 1, 20, 21))); // duplicate same day: still the 20th distinct day
  const month = find(detectAchievements(rows, NOW), 'month-of-logging');
  assert.deepEqual(month, { id: 'month-of-logging', unlockedAtMs: dayStart(2026, 1, 20) });
});

test('achievements: 100th counted row unlocks first-hundred-transactions at its exact ts', () => {
  const base = local(2026, 1, 1, 0, 30);
  const rows = [];
  for (let i = 0; i < 99; i += 1) rows.push(tx(base + i * 3_600_000));
  const now = base + 300 * 3_600_000;
  assert.equal(find(detectAchievements(rows, now), 'first-hundred-transactions'), undefined);

  const hundredthTs = base + 99 * 3_600_000;
  rows.push(tx(hundredthTs));
  // Reverse input order: unlock must follow chronology, not array order.
  const result = detectAchievements([...rows].reverse(), now);
  assert.deepEqual(find(result, 'first-hundred-transactions'), {
    id: 'first-hundred-transactions',
    unlockedAtMs: hundredthTs,
  });
});

test('achievements: big-saver-month qualifies at 30% saved and unlocks at next month start', () => {
  const rows = [
    tx(local(2026, 1, 5), { isIncome: true, category: 'Salary', amountPaise: 100000 }),
    tx(local(2026, 1, 10), { amountPaise: 70000 }),
  ];
  const result = detectAchievements(rows, local(2026, 2, 15));
  assert.deepEqual(find(result, 'big-saver-month'), {
    id: 'big-saver-month',
    unlockedAtMs: dayStart(2026, 2, 1),
  });
});

test('achievements: big-saver-month does not qualify for an income-only month (spend 0)', () => {
  // A ₹0.01-income-only month is arithmetically 100% saved; with zero counted
  // spend there is nothing saved against, so it must not unlock.
  const onlyIncome = [
    tx(local(2026, 1, 5), { isIncome: true, category: 'Salary', amountPaise: 1 }),
  ];
  assert.equal(find(detectAchievements(onlyIncome, local(2026, 2, 15)), 'big-saver-month'), undefined);

  const bigIncomeNoSpend = [
    tx(local(2026, 1, 5), { isIncome: true, category: 'Salary', amountPaise: 100000 }),
  ];
  assert.equal(find(detectAchievements(bigIncomeNoSpend, local(2026, 2, 15)), 'big-saver-month'), undefined);
});

test('achievements: big-saver-month still qualifies with income + small spend at >=20%', () => {
  const rows = [
    tx(local(2026, 1, 5), { isIncome: true, category: 'Salary', amountPaise: 100000 }),
    tx(local(2026, 1, 10), { amountPaise: 100 }),
  ];
  assert.deepEqual(find(detectAchievements(rows, local(2026, 2, 15)), 'big-saver-month'), {
    id: 'big-saver-month',
    unlockedAtMs: dayStart(2026, 2, 1),
  });
});

test('achievements: big-saver-month does not qualify at 10% saved', () => {
  const rows = [
    tx(local(2026, 1, 5), { isIncome: true, category: 'Salary', amountPaise: 100000 }),
    tx(local(2026, 1, 10), { amountPaise: 90000 }),
  ];
  assert.equal(find(detectAchievements(rows, local(2026, 2, 15)), 'big-saver-month'), undefined);
});

test('achievements: current partial month never qualifies for big-saver-month', () => {
  const rows = [
    tx(local(2026, 2, 5), { isIncome: true, category: 'Salary', amountPaise: 100000 }),
    tx(local(2026, 2, 6), { amountPaise: 10000 }),
  ];
  assert.equal(find(detectAchievements(rows, local(2026, 2, 20)), 'big-saver-month'), undefined);
});

test('achievements: big-saver-month uses the earliest qualifying month only', () => {
  const rows = [
    tx(local(2025, 12, 5), { isIncome: true, category: 'Salary', amountPaise: 100000 }),
    tx(local(2025, 12, 10), { amountPaise: 50000 }),
    tx(local(2026, 1, 5), { isIncome: true, category: 'Salary', amountPaise: 100000 }),
    tx(local(2026, 1, 10), { amountPaise: 50000 }),
  ];
  const result = detectAchievements(rows, local(2026, 3, 15));
  assert.deepEqual(find(result, 'big-saver-month'), {
    id: 'big-saver-month',
    unlockedAtMs: dayStart(2026, 1, 1),
  });
});

test('achievements: deleted, Transfer, future and invalid-amount rows never count', () => {
  const bad = [
    tx(local(2026, 1, 1), { isDeleted: true }),
    tx(local(2026, 1, 2), { category: 'Transfer' }),
    tx(local(2026, 1, 3), { category: 'Transfer', isIncome: true }),
    tx(local(2026, 1, 4), { paymentMethod: 'TRANSFER' }),
    tx(local(2026, 2, 16)), // after NOW
    tx(local(2026, 1, 5), { amountPaise: 0 }),
    tx(local(2026, 1, 6), { amountPaise: -500 }),
    tx(local(2026, 1, 7), { amountPaise: NaN }),
    tx(NaN),
  ];
  assert.deepEqual(detectAchievements(bad, NOW), []);
});

test('achievements: timestamps outside the JS Date range never count', () => {
  assert.deepEqual(detectAchievements([tx(-1e20)], NOW), []);
  assert.deepEqual(detectAchievements([tx(1e20)], NOW), []);
  const validTs = local(2026, 1, 5, 9);
  const rows = [tx(-1e20), tx(validTs)];
  assert.deepEqual(detectAchievements(rows, NOW), [
    { id: 'first-transaction', unlockedAtMs: validTs },
  ]);
});

test('achievements: an earlier deleted row does not steal first-transaction', () => {
  const validTs = local(2026, 1, 5, 9);
  const rows = [tx(local(2026, 1, 1), { isDeleted: true }), tx(validTs)];
  assert.deepEqual(detectAchievements(rows, NOW), [
    { id: 'first-transaction', unlockedAtMs: validTs },
  ]);
});

test('achievements: frozen input is unmutated and order is preserved', () => {
  const feb = Object.freeze(tx(local(2026, 2, 2)));
  const jan = Object.freeze(tx(local(2026, 1, 2)));
  const input = Object.freeze([feb, jan]);
  const result = detectAchievements(input, NOW);
  assert.deepEqual(result, [{ id: 'first-transaction', unlockedAtMs: local(2026, 1, 2) }]);
  assert.equal(input[0], feb);
  assert.equal(input[1], jan);
});

test('achievements: results sorted by unlockedAtMs asc then id', () => {
  const rows = [];
  for (let d = 1; d <= 20; d += 1) rows.push(tx(local(2026, 1, d)));
  const result = detectAchievements(rows, NOW);
  assert.deepEqual(ids(result), ['first-transaction', 'week-of-logging', 'month-of-logging']);
  assert.deepEqual(result, [
    { id: 'first-transaction', unlockedAtMs: local(2026, 1, 1) },
    { id: 'week-of-logging', unlockedAtMs: dayStart(2026, 1, 7) },
    { id: 'month-of-logging', unlockedAtMs: dayStart(2026, 1, 20) },
  ]);
});

test('achievements: same-day unlocks tie-break by id (big-saver before week on Feb 1)', () => {
  const rows = [
    tx(local(2026, 1, 26), { isIncome: true, category: 'Salary', amountPaise: 100000 }),
    tx(local(2026, 1, 27), { amountPaise: 70000 }),
    tx(local(2026, 1, 28), { amountPaise: 100 }),
    tx(local(2026, 1, 29), { amountPaise: 100 }),
    tx(local(2026, 1, 30), { amountPaise: 100 }),
    tx(local(2026, 1, 31), { amountPaise: 100 }),
    tx(local(2026, 2, 1), { amountPaise: 100 }),
  ];
  const result = detectAchievements(rows, local(2026, 2, 10));
  assert.deepEqual(ids(result), ['first-transaction', 'big-saver-month', 'week-of-logging']);
  assert.equal(find(result, 'big-saver-month').unlockedAtMs, dayStart(2026, 2, 1));
  assert.equal(find(result, 'week-of-logging').unlockedAtMs, dayStart(2026, 2, 1));
});
