import test from 'node:test';
import assert from 'node:assert/strict';
import { computeSafeToSpendBreakdown, computeSafeToSpendLite } from './safeToSpend.ts';

const MAX = Number.MAX_SAFE_INTEGER;
const MIN = Number.MIN_SAFE_INTEGER;

test('plain case: derived minus bills, bills named as binding constraint', () => {
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 10000, billsDuePaise: 3000, monthlyLimitRemainingPaise: null }),
    { amountPaise: 7000, cappedBy: 'bills', partial: false },
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 10000, billsDuePaise: 0, monthlyLimitRemainingPaise: null }),
    { amountPaise: 10000, cappedBy: 'balance', partial: false },
  );
});

test('limit binds when strictly below the bills-adjusted base', () => {
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 10000, billsDuePaise: 0, monthlyLimitRemainingPaise: 4000 }),
    { amountPaise: 4000, cappedBy: 'limit', partial: false },
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 10000, billsDuePaise: 3000, monthlyLimitRemainingPaise: 5000 }),
    { amountPaise: 5000, cappedBy: 'limit', partial: false },
  );
  // base - 1 paise still binds.
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 10000, billsDuePaise: 3000, monthlyLimitRemainingPaise: 6999 }),
    { amountPaise: 6999, cappedBy: 'limit', partial: false },
  );
});

test('limit exactly equal to base does not bind (strict <), bills/balance named instead', () => {
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 10000, billsDuePaise: 3000, monthlyLimitRemainingPaise: 7000 }),
    { amountPaise: 7000, cappedBy: 'bills', partial: false },
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 10000, billsDuePaise: 0, monthlyLimitRemainingPaise: 10000 }),
    { amountPaise: 10000, cappedBy: 'balance', partial: false },
  );
  // base + 1 paise does not bind either.
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 10000, billsDuePaise: 3000, monthlyLimitRemainingPaise: 7001 }),
    { amountPaise: 7000, cappedBy: 'bills', partial: false },
  );
});

test('bills driving base negative (including -1 paise) clamp to 0 capped by bills', () => {
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 1000, billsDuePaise: 1500, monthlyLimitRemainingPaise: null }),
    { amountPaise: 0, cappedBy: 'bills', partial: false },
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 1000, billsDuePaise: 1001, monthlyLimitRemainingPaise: null }),
    { amountPaise: 0, cappedBy: 'bills', partial: false },
  );
  // bills exactly equal to derived: base 0, still bills.
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 1000, billsDuePaise: 1000, monthlyLimitRemainingPaise: null }),
    { amountPaise: 0, cappedBy: 'bills', partial: false },
  );
  // bills = derived - 1: exactly 1 paise spendable.
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 1000, billsDuePaise: 999, monthlyLimitRemainingPaise: null }),
    { amountPaise: 1, cappedBy: 'bills', partial: false },
  );
});

test('negative derived total means overdrawn wallets: 0 capped by balance', () => {
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: -500, billsDuePaise: 0, monthlyLimitRemainingPaise: null }),
    { amountPaise: 0, cappedBy: 'balance', partial: false },
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: -500, billsDuePaise: 100, monthlyLimitRemainingPaise: null }),
    { amountPaise: 0, cappedBy: 'balance', partial: false },
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: -1, billsDuePaise: 0, monthlyLimitRemainingPaise: 999999 }),
    { amountPaise: 0, cappedBy: 'balance', partial: false },
  );
});

test('missing derived total yields null, never a fabricated number', () => {
  assert.equal(
    computeSafeToSpendLite({ derivedTotalPaise: null, billsDuePaise: 0, monthlyLimitRemainingPaise: null }),
    null,
  );
  assert.equal(computeSafeToSpendLite(null), null);
  assert.equal(computeSafeToSpendLite(undefined), null);
});

test('unknown billsDue is treated as 0 due with partial=true, amount equals derived', () => {
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 5000, billsDuePaise: null, monthlyLimitRemainingPaise: null }),
    { amountPaise: 5000, cappedBy: 'balance', partial: true },
  );
  // A valid limit can still cap a partial result.
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 5000, billsDuePaise: null, monthlyLimitRemainingPaise: 2000 }),
    { amountPaise: 2000, cappedBy: 'limit', partial: true },
  );
});

test('negative billsDue is a caller bug: clamped to 0 due plus partial=true', () => {
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 5000, billsDuePaise: -100, monthlyLimitRemainingPaise: null }),
    { amountPaise: 5000, cappedBy: 'balance', partial: true },
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 5000, billsDuePaise: -1, monthlyLimitRemainingPaise: null }),
    { amountPaise: 5000, cappedBy: 'balance', partial: true },
  );
});

test('negative limit remaining means budget overspent: 0 capped by limit', () => {
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 10000, billsDuePaise: 0, monthlyLimitRemainingPaise: -1 }),
    { amountPaise: 0, cappedBy: 'limit', partial: false },
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 10000, billsDuePaise: 3000, monthlyLimitRemainingPaise: -500 }),
    { amountPaise: 0, cappedBy: 'limit', partial: false },
  );
});

test('limit of exactly 0 caps to 0 by limit when base is positive', () => {
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 10000, billsDuePaise: 3000, monthlyLimitRemainingPaise: 0 }),
    { amountPaise: 0, cappedBy: 'limit', partial: false },
  );
  // base is also 0: strict < means limit does not bind, bills named.
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 3000, billsDuePaise: 3000, monthlyLimitRemainingPaise: 0 }),
    { amountPaise: 0, cappedBy: 'bills', partial: false },
  );
});

test('null limit is uncapped and not partial (no budget set is the normal state)', () => {
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 123456, billsDuePaise: 0, monthlyLimitRemainingPaise: null }),
    { amountPaise: 123456, cappedBy: 'balance', partial: false },
  );
});

test('zero derived with zero bills is a real 0 capped by balance', () => {
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 0, billsDuePaise: 0, monthlyLimitRemainingPaise: null }),
    { amountPaise: 0, cappedBy: 'balance', partial: false },
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 0, billsDuePaise: null, monthlyLimitRemainingPaise: null }),
    { amountPaise: 0, cappedBy: 'balance', partial: true },
  );
});

test('MAX_SAFE_INTEGER derived arithmetic stays exact at the boundary', () => {
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: MAX, billsDuePaise: 1, monthlyLimitRemainingPaise: null }),
    { amountPaise: MAX - 1, cappedBy: 'bills', partial: false },
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: MAX, billsDuePaise: MAX, monthlyLimitRemainingPaise: null }),
    { amountPaise: 0, cappedBy: 'bills', partial: false },
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: MAX, billsDuePaise: 0, monthlyLimitRemainingPaise: MAX - 1 }),
    { amountPaise: MAX - 1, cappedBy: 'limit', partial: false },
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: MIN, billsDuePaise: 0, monthlyLimitRemainingPaise: null }),
    { amountPaise: 0, cappedBy: 'balance', partial: false },
  );
});

test('subtraction overflowing the safe range yields null, not a clamped guess', () => {
  // MIN_SAFE derived minus any positive due falls below the safe floor.
  assert.equal(
    computeSafeToSpendLite({ derivedTotalPaise: MIN, billsDuePaise: 1, monthlyLimitRemainingPaise: null }),
    null,
  );
  assert.equal(
    computeSafeToSpendLite({ derivedTotalPaise: MIN, billsDuePaise: MAX, monthlyLimitRemainingPaise: null }),
    null,
  );
});

test('NaN/Infinity derived totals yield null', () => {
  for (const bad of [Number.NaN, Number.POSITIVE_INFINITY, Number.NEGATIVE_INFINITY]) {
    assert.equal(
      computeSafeToSpendLite({ derivedTotalPaise: bad, billsDuePaise: 0, monthlyLimitRemainingPaise: null }),
      null,
    );
  }
});

test('NaN/Infinity billsDue count as unknown: 0 due plus partial=true', () => {
  for (const bad of [Number.NaN, Number.POSITIVE_INFINITY, Number.NEGATIVE_INFINITY]) {
    assert.deepEqual(
      computeSafeToSpendLite({ derivedTotalPaise: 5000, billsDuePaise: bad, monthlyLimitRemainingPaise: null }),
      { amountPaise: 5000, cappedBy: 'balance', partial: true },
    );
  }
});

test('invalid limit (NaN/Infinity) is treated as unset: uncapped, not partial', () => {
  for (const bad of [Number.NaN, Number.POSITIVE_INFINITY, Number.NEGATIVE_INFINITY]) {
    assert.deepEqual(
      computeSafeToSpendLite({ derivedTotalPaise: 5000, billsDuePaise: 1000, monthlyLimitRemainingPaise: bad }),
      { amountPaise: 4000, cappedBy: 'bills', partial: false },
    );
  }
});

test('fractional paise are rejected per-field: derived null, bills partial, limit unset', () => {
  assert.equal(
    computeSafeToSpendLite({ derivedTotalPaise: 100.5, billsDuePaise: 0, monthlyLimitRemainingPaise: null }),
    null,
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 5000, billsDuePaise: 10.5, monthlyLimitRemainingPaise: null }),
    { amountPaise: 5000, cappedBy: 'balance', partial: true },
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 5000, billsDuePaise: 0, monthlyLimitRemainingPaise: 99.5 }),
    { amountPaise: 5000, cappedBy: 'balance', partial: false },
  );
});

test('unsafe integers beyond MAX_SAFE_INTEGER are rejected per field', () => {
  const unsafe = MAX + 1;
  assert.equal(
    computeSafeToSpendLite({ derivedTotalPaise: unsafe, billsDuePaise: 0, monthlyLimitRemainingPaise: null }),
    null,
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 5000, billsDuePaise: unsafe, monthlyLimitRemainingPaise: null }),
    { amountPaise: 5000, cappedBy: 'balance', partial: true },
  );
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 5000, billsDuePaise: 0, monthlyLimitRemainingPaise: unsafe }),
    { amountPaise: 5000, cappedBy: 'balance', partial: false },
  );
});

test('tie-breaks: balance negativity beats limit, limit negativity beats bills overrun', () => {
  // Derived < 0 and limit < 0 both give 0; balance is named (wallet truth first).
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: -500, billsDuePaise: 0, monthlyLimitRemainingPaise: -100 }),
    { amountPaise: 0, cappedBy: 'balance', partial: false },
  );
  // Bills overrun base and limit < 0 both give 0; limit is named.
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: 1000, billsDuePaise: 1500, monthlyLimitRemainingPaise: -100 }),
    { amountPaise: 0, cappedBy: 'limit', partial: false },
  );
  // Unknown bills keeps partial=true even on the negative-derived early exit.
  assert.deepEqual(
    computeSafeToSpendLite({ derivedTotalPaise: -500, billsDuePaise: null, monthlyLimitRemainingPaise: null }),
    { amountPaise: 0, cappedBy: 'balance', partial: true },
  );
});

test('pure oracle: frozen input is never mutated and repeated calls agree', () => {
  const input = Object.freeze({
    derivedTotalPaise: 10000,
    billsDuePaise: 3000,
    monthlyLimitRemainingPaise: 5000,
  });
  const first = computeSafeToSpendLite(input);
  assert.deepEqual(first, { amountPaise: 5000, cappedBy: 'limit', partial: false });
  assert.deepEqual(computeSafeToSpendLite(input), first);
  assert.equal(input.billsDuePaise, 3000);
});

test('breakdown oracle fields equal lite oracle across fixtures, and null stays null', () => {
  const fixtures = [
    { derivedTotalPaise: 10000, billsDuePaise: 3000, monthlyLimitRemainingPaise: null },
    { derivedTotalPaise: 10000, billsDuePaise: 3000, monthlyLimitRemainingPaise: 5000 },
    { derivedTotalPaise: 10000, billsDuePaise: 3000, monthlyLimitRemainingPaise: 7000 },
    { derivedTotalPaise: 1000, billsDuePaise: 1500, monthlyLimitRemainingPaise: null },
    { derivedTotalPaise: -500, billsDuePaise: 100, monthlyLimitRemainingPaise: -100 },
    { derivedTotalPaise: 10000, billsDuePaise: 3000, monthlyLimitRemainingPaise: -1 },
    { derivedTotalPaise: 0, billsDuePaise: 0, monthlyLimitRemainingPaise: 0 },
    { derivedTotalPaise: 5000, billsDuePaise: null, monthlyLimitRemainingPaise: 2000 },
    { derivedTotalPaise: 5000, billsDuePaise: -100, monthlyLimitRemainingPaise: null },
    { derivedTotalPaise: 5000, billsDuePaise: 1000, monthlyLimitRemainingPaise: Number.NaN },
    { derivedTotalPaise: 5000, billsDuePaise: 10.5, monthlyLimitRemainingPaise: 99.5 },
    { derivedTotalPaise: MAX, billsDuePaise: 1, monthlyLimitRemainingPaise: null },
  ];
  for (const input of fixtures) {
    const lite = computeSafeToSpendLite(input);
    const breakdown = computeSafeToSpendBreakdown(input);
    assert.notEqual(breakdown, null);
    assert.equal(breakdown.amountPaise, lite.amountPaise);
    assert.equal(breakdown.cappedBy, lite.cappedBy);
    assert.equal(breakdown.partial, lite.partial);
    const total = breakdown.lines[breakdown.lines.length - 1];
    assert.deepEqual(total, { kind: 'total', label: 'Safe to spend', amountPaise: lite.amountPaise });
  }
  for (const input of [
    { derivedTotalPaise: null, billsDuePaise: 0, monthlyLimitRemainingPaise: null },
    { derivedTotalPaise: MIN, billsDuePaise: 1, monthlyLimitRemainingPaise: null },
    { derivedTotalPaise: Number.NaN, billsDuePaise: 0, monthlyLimitRemainingPaise: null },
    null,
    undefined,
  ]) {
    assert.equal(computeSafeToSpendLite(input), null);
    assert.equal(computeSafeToSpendBreakdown(input), null);
  }
});

test('breakdown lines: accounts in input order, bills sorted by dueMs, then cap, then total', () => {
  const jan5 = new Date(2026, 0, 5, 12).getTime();
  const jan10 = new Date(2026, 0, 10, 12).getTime();
  const breakdown = computeSafeToSpendBreakdown({
    derivedTotalPaise: 11000,
    billsDuePaise: 6000,
    monthlyLimitRemainingPaise: 4000,
    accountLines: [
      { label: 'Bank A ••1234', derivedBalancePaise: 8000, included: true },
      { label: 'Card B ••9999', derivedBalancePaise: -3000, included: false, excludeReason: 'Card account — not spendable balance' },
      { label: 'Wallet C', derivedBalancePaise: 6000, included: true },
      { label: 'Bank D', derivedBalancePaise: null, included: false, excludeReason: 'No balance reported' },
    ],
    billLines: [
      { label: 'Rent', amountPaise: 4000, dueMs: jan10 },
      { label: 'Power', amountPaise: 2000, dueMs: jan5 },
    ],
  });
  assert.deepEqual(
    breakdown.lines.map((l) => l.kind),
    ['account', 'account', 'account', 'account', 'bill', 'bill', 'cap', 'total'],
  );
  assert.deepEqual(breakdown.lines[0], { kind: 'account', label: 'Bank A ••1234', amountPaise: 8000 });
  // Excluded lines keep their derived value, named with the reason.
  assert.deepEqual(breakdown.lines[1], {
    kind: 'account',
    label: 'Card B ••9999',
    amountPaise: -3000,
    note: 'Card account — not spendable balance',
  });
  assert.deepEqual(breakdown.lines[2], { kind: 'account', label: 'Wallet C', amountPaise: 6000 });
  assert.deepEqual(breakdown.lines[3], {
    kind: 'account',
    label: 'Bank D',
    amountPaise: null,
    note: 'No balance reported',
  });
  assert.deepEqual(breakdown.lines[4], { kind: 'bill', label: 'Power', amountPaise: 2000, note: '5 Jan' });
  assert.deepEqual(breakdown.lines[5], { kind: 'bill', label: 'Rent', amountPaise: 4000, note: '10 Jan' });
  // base = 11000 - 6000 = 5000, limit 4000 binds.
  assert.deepEqual(breakdown.lines[6], {
    kind: 'cap',
    label: 'Monthly limit remaining',
    amountPaise: 4000,
    note: 'Limiting',
  });
  assert.deepEqual(breakdown.lines[7], { kind: 'total', label: 'Safe to spend', amountPaise: 4000 });
});

test('breakdown cap line: amount is the actual remaining (unclamped); not binding, equal, negative, absent and invalid limits', () => {
  const capOf = (input) => computeSafeToSpendBreakdown(input).lines.find((l) => l.kind === 'cap');
  // Limit above base: line shows the actual remaining, not the min(base, limit)
  // contribution; the oracle total stays base-capped and the note says so.
  assert.deepEqual(
    capOf({ derivedTotalPaise: 10000, billsDuePaise: 3000, monthlyLimitRemainingPaise: 9000 }),
    { kind: 'cap', label: 'Monthly limit remaining', amountPaise: 9000, note: 'Not limiting' },
  );
  // Limit exactly base: strict < in the oracle, so does not cap.
  assert.deepEqual(
    capOf({ derivedTotalPaise: 10000, billsDuePaise: 3000, monthlyLimitRemainingPaise: 7000 }),
    { kind: 'cap', label: 'Monthly limit remaining', amountPaise: 7000, note: 'Not limiting' },
  );
  // Negative remaining (overspent budget): shown unclamped, and it limits.
  assert.deepEqual(
    capOf({ derivedTotalPaise: 10000, billsDuePaise: 0, monthlyLimitRemainingPaise: -250 }),
    { kind: 'cap', label: 'Monthly limit remaining', amountPaise: -250, note: 'Limiting' },
  );
  // No limit set: no cap line at all.
  assert.equal(
    capOf({ derivedTotalPaise: 10000, billsDuePaise: 0, monthlyLimitRemainingPaise: null }),
    undefined,
  );
  // Invalid limit is treated as unset by the oracle, so no cap line.
  for (const bad of [Number.NaN, Number.POSITIVE_INFINITY, 99.5]) {
    assert.equal(
      capOf({ derivedTotalPaise: 10000, billsDuePaise: 1000, monthlyLimitRemainingPaise: bad }),
      undefined,
    );
  }
});

test('breakdown cap line: negative derived total shows actual remaining with Overdrawn before limit note', () => {
  const capOf = (input) => computeSafeToSpendBreakdown(input).lines.find((l) => l.kind === 'cap');
  // Derived < 0: oracle caps by balance at 0, but the cap line now shows the
  // actual remaining instead of a clamped 0 contribution mislabelled as remaining.
  const bd = computeSafeToSpendBreakdown({
    derivedTotalPaise: -500,
    billsDuePaise: 100,
    monthlyLimitRemainingPaise: 8000,
  });
  assert.equal(bd.cappedBy, 'balance');
  assert.equal(bd.amountPaise, 0);
  assert.deepEqual(capOf({
    derivedTotalPaise: -500,
    billsDuePaise: 100,
    monthlyLimitRemainingPaise: 8000,
  }), { kind: 'cap', label: 'Monthly limit remaining', amountPaise: 8000, note: 'Overdrawn before limit' });
  // Derived < 0 with a negative remaining: balance still wins the oracle
  // tie-break, so the note is Overdrawn (not Limiting) and remaining is unclamped.
  assert.deepEqual(
    capOf({ derivedTotalPaise: -500, billsDuePaise: 0, monthlyLimitRemainingPaise: -100 }),
    { kind: 'cap', label: 'Monthly limit remaining', amountPaise: -100, note: 'Overdrawn before limit' },
  );
});

test('breakdown cap line: bills exceeding derived shows actual remaining with Overdrawn before limit note', () => {
  const capOf = (input) => computeSafeToSpendBreakdown(input).lines.find((l) => l.kind === 'cap');
  // base = 1000 - 1500 < 0, positive remaining: oracle caps by bills at 0.
  const bd = computeSafeToSpendBreakdown({
    derivedTotalPaise: 1000,
    billsDuePaise: 1500,
    monthlyLimitRemainingPaise: 8000,
  });
  assert.equal(bd.cappedBy, 'bills');
  assert.equal(bd.amountPaise, 0);
  assert.deepEqual(
    capOf({ derivedTotalPaise: 1000, billsDuePaise: 1500, monthlyLimitRemainingPaise: 8000 }),
    { kind: 'cap', label: 'Monthly limit remaining', amountPaise: 8000, note: 'Overdrawn before limit' },
  );
  // Bills exceed AND remaining is negative: the oracle names the limit
  // (checked before bills), so the note is Limiting by the cappedBy precedence.
  assert.deepEqual(
    capOf({ derivedTotalPaise: 1000, billsDuePaise: 1500, monthlyLimitRemainingPaise: -100 }),
    { kind: 'cap', label: 'Monthly limit remaining', amountPaise: -100, note: 'Limiting' },
  );
});

test('breakdown cap line: normal capped fixture note is Limiting', () => {
  const bd = computeSafeToSpendBreakdown({
    derivedTotalPaise: 10000,
    billsDuePaise: 3000,
    monthlyLimitRemainingPaise: 5000,
  });
  assert.equal(bd.cappedBy, 'limit');
  assert.deepEqual(bd.lines.find((l) => l.kind === 'cap'), {
    kind: 'cap',
    label: 'Monthly limit remaining',
    amountPaise: 5000,
    note: 'Limiting',
  });
});

test('breakdown is backward compatible: lite-only input yields just the total line', () => {
  const breakdown = computeSafeToSpendBreakdown({
    derivedTotalPaise: 10000,
    billsDuePaise: 3000,
    monthlyLimitRemainingPaise: null,
  });
  assert.deepEqual(breakdown.lines, [{ kind: 'total', label: 'Safe to spend', amountPaise: 7000 }]);
  assert.deepEqual(
    { amountPaise: breakdown.amountPaise, cappedBy: breakdown.cappedBy, partial: breakdown.partial },
    { amountPaise: 7000, cappedBy: 'bills', partial: false },
  );
});

test('breakdown tolerates malformed detail entries without inventing lines', () => {
  const breakdown = computeSafeToSpendBreakdown({
    derivedTotalPaise: 5000,
    billsDuePaise: 1000,
    monthlyLimitRemainingPaise: null,
    accountLines: [
      null,
      'junk',
      { label: 'Bank A', derivedBalancePaise: 5000, included: true },
      { derivedBalancePaise: 100, included: false },
    ],
    billLines: [
      { label: 'Broken', amountPaise: Number.NaN, dueMs: 1000 },
      { label: 'Rent', amountPaise: 1000, dueMs: new Date(2026, 0, 5, 12).getTime() },
      null,
    ],
  });
  assert.deepEqual(
    breakdown.lines.map((l) => l.kind),
    ['account', 'account', 'bill', 'total'],
  );
  assert.deepEqual(breakdown.lines[1], { kind: 'account', label: 'Account', amountPaise: 100, note: 'Not counted' });
  assert.equal(breakdown.lines[2].label, 'Rent');
});

test('breakdown omits bill lines whose dueMs cannot be formatted as a Date, keeps valid siblings', () => {
  const validMs = new Date(2026, 0, 5, 12).getTime();
  const breakdown = computeSafeToSpendBreakdown({
    derivedTotalPaise: 10000,
    billsDuePaise: 1000,
    monthlyLimitRemainingPaise: null,
    billLines: [
      { label: 'OutOfRange', amountPaise: 500, dueMs: 8640000000000001 },
      { label: 'Rent', amountPaise: 1000, dueMs: validMs },
    ],
  });
  assert.notEqual(breakdown, null);
  const bills = breakdown.lines.filter((l) => l.kind === 'bill');
  assert.deepEqual(bills.map((l) => l.label), ['Rent']);
});

test('breakdown never mutates frozen input detail arrays', () => {
  const billLines = Object.freeze([
    { label: 'Rent', amountPaise: 4000, dueMs: new Date(2026, 0, 10, 12).getTime() },
    { label: 'Power', amountPaise: 2000, dueMs: new Date(2026, 0, 5, 12).getTime() },
  ]);
  const accountLines = Object.freeze([
    { label: 'Bank A', derivedBalancePaise: 11000, included: true },
  ]);
  const input = Object.freeze({
    derivedTotalPaise: 11000,
    billsDuePaise: 6000,
    monthlyLimitRemainingPaise: null,
    accountLines,
    billLines,
  });
  const breakdown = computeSafeToSpendBreakdown(input);
  assert.equal(breakdown.lines[1].label, 'Power');
  assert.equal(billLines[0].label, 'Rent');
  assert.equal(accountLines.length, 1);
  assert.deepEqual(computeSafeToSpendBreakdown(input), breakdown);
});
