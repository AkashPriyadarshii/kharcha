import test from 'node:test';
import assert from 'node:assert/strict';
import { buildDayRows } from './ledgerDays.ts';

// Local-time construction keeps every expectation timezone-independent:
// the util must bucket by the same local calendar day it was given.
const at = (day, hour = 12, minute = 0) => new Date(2026, 0, day, hour, minute, 0).getTime();
const midnight = (day) => new Date(2026, 0, day, 0, 0, 0, 0).getTime();

function tx(overrides = {}) {
  return {
    id: 1,
    timestampMs: at(5, 10),
    amountPaise: 10000,
    isIncome: false,
    category: 'Food',
    ...overrides,
  };
}

test('buildDayRows: empty input -> empty rows', () => {
  assert.deepEqual(buildDayRows([]), []);
});

test('buildDayRows: grouping order preserves input order with one header per day', () => {
  const rows = buildDayRows([
    tx({ id: 3, timestampMs: at(5, 18) }),
    tx({ id: 2, timestampMs: at(5, 9) }),
    tx({ id: 1, timestampMs: at(4, 12) }),
  ]);
  assert.deepEqual(
    rows.map((r) => (r.type === 'header' ? `header:${r.dateMs}` : `tx:${r.tx.id}`)),
    [`header:${midnight(5)}`, 'tx:3', 'tx:2', `header:${midnight(4)}`, 'tx:1'],
  );
  assert.deepEqual(rows[0], {
    type: 'header',
    key: 'header:2026-01-05',
    dateMs: midnight(5),
    daySpendPaise: 20000,
  });
  assert.equal(rows[3].key, 'header:2026-01-04');
  assert.equal(rows[3].dateMs, midnight(4));
});

test('buildDayRows: day total sums spend only (income and Transfer excluded)', () => {
  const rows = buildDayRows([
    tx({ id: 5, timestampMs: at(5, 20), amountPaise: 10000 }),
    tx({ id: 4, timestampMs: at(5, 15), amountPaise: 999999, isIncome: true, category: 'Income' }),
    tx({ id: 3, timestampMs: at(5, 12), amountPaise: 7777, category: 'Transfer' }),
    tx({ id: 2, timestampMs: at(5, 9), amountPaise: 5000 }),
    tx({ id: 1, timestampMs: at(4, 9), amountPaise: 250000, isIncome: true, category: 'Income' }),
  ]);
  const headers = rows.filter((r) => r.type === 'header');
  assert.equal(headers.length, 2);
  assert.equal(headers[0].daySpendPaise, 15000);
  // A day with only income still gets a header, with zero spend.
  assert.equal(headers[1].daySpendPaise, 0);
});

test('buildDayRows: same-day multiple rows share a single header', () => {
  const rows = buildDayRows([
    tx({ id: 3, timestampMs: at(5, 23, 59) }),
    tx({ id: 2, timestampMs: at(5, 12) }),
    tx({ id: 1, timestampMs: at(5, 0, 1) }),
  ]);
  assert.equal(rows.filter((r) => r.type === 'header').length, 1);
  assert.equal(rows.length, 4);
  assert.equal(rows[0].daySpendPaise, 30000);
});

test('buildDayRows: non-consecutive same-day rows still share one header (first-seen order)', () => {
  const rows = buildDayRows([
    tx({ id: 3, timestampMs: at(5, 18) }),
    tx({ id: 2, timestampMs: at(4, 12) }),
    tx({ id: 1, timestampMs: at(5, 9) }),
  ]);
  const headers = rows.filter((r) => r.type === 'header');
  assert.equal(headers.length, 2);
  assert.deepEqual(
    rows.map((r) => (r.type === 'header' ? r.key : r.tx.id)),
    ['header:2026-01-05', 3, 'header:2026-01-04', 2, 1],
  );
  assert.equal(headers[0].daySpendPaise, 20000);
});

test('buildDayRows: day total mirrors ledgerTotals exclusions (TRANSFER payment + deleted)', () => {
  const rows = buildDayRows([
    tx({ id: 4, timestampMs: at(5, 20), amountPaise: 10000 }),
    tx({ id: 3, timestampMs: at(5, 15), amountPaise: 8888, category: 'Food', paymentMethod: 'TRANSFER' }),
    tx({ id: 2, timestampMs: at(5, 12), amountPaise: 6666, isDeleted: true }),
    tx({ id: 1, timestampMs: at(5, 9), amountPaise: 5555, deleted: true }),
  ]);
  const headers = rows.filter((r) => r.type === 'header');
  assert.equal(headers.length, 1);
  assert.equal(headers[0].daySpendPaise, 10000);
});

test('buildDayRows: precomputed group edges match neighbour-header derivation (M5)', () => {
  const rows = buildDayRows([
    tx({ id: 3, timestampMs: at(5, 18) }),
    tx({ id: 2, timestampMs: at(5, 9) }),
    tx({ id: 1, timestampMs: at(4, 12) }),
  ]);
  const edges = rows
    .filter((r) => r.type === 'tx')
    .map((r) => [r.tx.id, r.isFirstInGroup, r.isLastInGroup]);
  // tx3 first+last-neighbour rules: first after header, not last (tx2 next);
  // tx2 last before next header; tx1 first after header AND last overall.
  assert.deepEqual(edges, [
    [3, true, false],
    [2, false, true],
    [1, true, true],
  ]);
  // Provably identical to the old renderItem derivation for every row.
  rows.forEach((row, i) => {
    if (row.type !== 'tx') return;
    assert.equal(row.isFirstInGroup, i === 0 || rows[i - 1]?.type === 'header');
    assert.equal(row.isLastInGroup, i === rows.length - 1 || rows[i + 1]?.type === 'header');
  });
});

test('buildDayRows: preserves tx identity and does not mutate input', () => {
  const a = tx({ id: 2, timestampMs: at(5, 10) });
  const b = tx({ id: 1, timestampMs: at(5, 9) });
  const input = [a, b];
  const rows = buildDayRows(input);
  assert.equal(rows[1].tx, a);
  assert.equal(rows[2].tx, b);
  assert.deepEqual(input, [a, b]);
});
