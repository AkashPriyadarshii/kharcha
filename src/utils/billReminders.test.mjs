import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { buildBillReminderIntents } from './billReminders.ts';

// All local-time fixtures: 2026-02-10 is the canonical due date unless noted.
const at9 = (y, m, day) => new Date(y, m, day, 9, 0, 0).getTime();
const at = (y, m, day, h = 12) => new Date(y, m, day, h, 0, 0).getTime();
const DUE = at(2026, 1, 10); // 2026-02-10 noon local

function trackedBill(over = {}) {
  return {
    id: 'b1',
    merchant: 'Netflix',
    amountPaise: 64900,
    cadence: 'Monthly',
    nextDueMs: DUE,
    lastPaidMs: null,
    paymentsMade: 0,
    totalPayments: null,
    fundingAccountKey: null,
    active: true,
    note: null,
    ...over,
  };
}

function cardBill(over = {}) {
  return {
    id: 7,
    sender: 'HDFCBK',
    bankName: 'HDFC',
    accountMask: '1234',
    totalDuePaise: 100000,
    minDuePaise: 5000,
    dueMs: at(2026, 1, 12),
    receivedMs: at(2026, 0, 20),
    ...over,
  };
}

function tx(over = {}) {
  return {
    id: 't1',
    merchant: 'Netflix',
    amountPaise: 64900,
    isIncome: false,
    category: 'Bills',
    timestampMs: DUE,
    ...over,
  };
}

// Income credit ON the card account (the cardBill.ts paid direction).
function cardPayment(over = {}) {
  return tx({
    id: 'pay1',
    merchant: 'Card payment',
    amountPaise: 100000,
    isIncome: true,
    category: 'Transfer',
    timestampMs: at(2026, 0, 25),
    bankName: 'HDFC',
    accountMask: '1234',
    ...over,
  });
}

const NOW_EARLY = at(2026, 0, 28, 8); // 2026-01-28 08:00 local, before 09:00

test('empty and invalid inputs produce no intents', () => {
  assert.deepEqual(buildBillReminderIntents({ nowMs: NOW_EARLY }), []);
  assert.deepEqual(buildBillReminderIntents({ nowMs: NOW_EARLY, trackedBills: [], cardBills: [], transactions: [] }), []);
  assert.deepEqual(buildBillReminderIntents({ nowMs: Number.NaN, trackedBills: [trackedBill()] }), []);
  assert.deepEqual(buildBillReminderIntents({ nowMs: Infinity, trackedBills: [trackedBill()] }), []);
  assert.deepEqual(buildBillReminderIntents({}), []);
  assert.deepEqual(buildBillReminderIntents(), []);
});

test('due windows: due-3d, due-1d and due-day fires at 09:00 local', () => {
  const out = buildBillReminderIntents({ nowMs: NOW_EARLY, trackedBills: [trackedBill()] });
  assert.equal(out.length, 3);
  assert.deepEqual(out.map((i) => i.leadDays), [3, 1, 0]);
  assert.deepEqual(out.map((i) => i.fireAtMs), [at9(2026, 1, 7), at9(2026, 1, 9), at9(2026, 1, 10)]);
  for (const intent of out) {
    assert.equal(intent.kind, 'bill');
    assert.equal(intent.billKey, 'b1');
    assert.equal(intent.merchant, 'Netflix');
    assert.equal(intent.amountPaise, 64900);
    assert.equal(intent.dueMs, DUE);
    assert.equal(intent.dueDateKey, '2026-02-10');
    assert.equal(intent.overdue, false);
    assert.equal(intent.daysOverdue, 0);
    assert.ok(intent.fireAtMs > NOW_EARLY);
  }
  assert.match(out[0].title, /3 days/);
  assert.match(out[1].title, /tomorrow/);
  assert.match(out[2].title, /today/);
  assert.ok(out[0].body.includes('Netflix'));
  assert.ok(out[0].body.includes('2026-02-10'));
  assert.ok(out[0].body.includes('₹'));
});

test('past lead fires are skipped deterministically; due-day after 09:00 yields none (not overdue)', () => {
  // 2026-02-08 10:00: due-3 fire (Feb 7 09:00) is past; due-1/due-day remain.
  const mid = buildBillReminderIntents({ nowMs: at(2026, 1, 8, 10), trackedBills: [trackedBill()] });
  assert.deepEqual(mid.map((i) => i.leadDays), [1, 0]);

  // 2026-02-10 10:00: every fire for this occurrence is past, and the due
  // DATE is today, so it is not overdue either.
  const late = buildBillReminderIntents({ nowMs: at(2026, 1, 10, 10), trackedBills: [trackedBill()] });
  assert.deepEqual(late.filter((i) => i.dueDateKey === '2026-02-10'), []);

  // 2026-02-10 08:00 (before 09:00): due-day fire still ahead.
  const morning = buildBillReminderIntents({ nowMs: at(2026, 1, 10, 8), trackedBills: [trackedBill()] });
  assert.deepEqual(morning.filter((i) => i.dueDateKey === '2026-02-10').map((i) => i.leadDays), [0]);
});

test('horizon bounds upcoming occurrences (default 30d, overridable)', () => {
  const far = trackedBill({ id: 'far', nextDueMs: at(2026, 2, 20) }); // 2026-03-20
  const near = trackedBill({ id: 'near' });
  const def = buildBillReminderIntents({ nowMs: NOW_EARLY, trackedBills: [far, near] });
  assert.ok(def.every((i) => i.billKey === 'near'));
  const wide = buildBillReminderIntents({ nowMs: NOW_EARLY, trackedBills: [far], horizonDays: 60 });
  assert.ok(wide.length >= 3);
  assert.ok(wide.every((i) => i.dueDateKey === '2026-03-20'));
});

test('monthly Jan31 anchor clamps to Feb28 via billSchedule occurrences', () => {
  const b = trackedBill({ nextDueMs: at(2026, 0, 31) });
  const out = buildBillReminderIntents({ nowMs: at(2026, 1, 1, 8), trackedBills: [b] });
  // The Jan31 occurrence itself is overdue by Feb 1; the NEXT occurrence is
  // the clamped Feb28 (not Mar3 drift), and its leads are what we pin here.
  const feb = out.filter((i) => i.dueDateKey === '2026-02-28');
  assert.ok(feb.length >= 1);
  assert.equal(feb[0].dueMs, at(2026, 1, 28));
  assert.equal(out.find((i) => i.overdue)?.dueDateKey, '2026-01-31');
});

test('paid suppression (tracked): exact claim via billClaim suppresses the occurrence', () => {
  const now = at(2026, 1, 8, 8); // due-2d, inside billClaim +/-5d window
  const paid = buildBillReminderIntents({ nowMs: now, trackedBills: [trackedBill()], transactions: [tx()] });
  assert.deepEqual(paid.filter((i) => i.dueDateKey === '2026-02-10'), []);
});

test('paid suppression (tracked): repriced claim suppresses; income does not', () => {
  const now = at(2026, 1, 8, 8);
  const repriced = buildBillReminderIntents({
    nowMs: now,
    trackedBills: [trackedBill()],
    transactions: [tx({ id: 't2', amountPaise: 79900 })],
  });
  assert.deepEqual(repriced.filter((i) => i.dueDateKey === '2026-02-10'), []);

  const income = buildBillReminderIntents({
    nowMs: now,
    trackedBills: [trackedBill()],
    transactions: [tx({ id: 't3', isIncome: true })],
  });
  assert.ok(income.some((i) => i.dueDateKey === '2026-02-10'));
});

test('card due: windows, amounts, min due and biller fields', () => {
  const out = buildBillReminderIntents({ nowMs: NOW_EARLY, cardBills: [cardBill()] });
  assert.equal(out.length, 3);
  assert.deepEqual(out.map((i) => i.leadDays), [3, 1, 0]);
  assert.deepEqual(out.map((i) => i.fireAtMs), [at9(2026, 1, 9), at9(2026, 1, 11), at9(2026, 1, 12)]);
  for (const intent of out) {
    assert.equal(intent.kind, 'card_due');
    assert.equal(intent.merchant, 'HDFC');
    assert.equal(intent.amountPaise, 100000);
    assert.equal(intent.totalDuePaise, 100000);
    assert.equal(intent.minDuePaise, 5000);
    assert.equal(intent.dueDateKey, '2026-02-12');
  }
  assert.ok(out[0].body.includes('1234'));
  assert.ok(out[0].body.includes('₹50')); // min due present in copy data
});

test('paid suppression (card): full payment since statement suppresses; partial and refund-worded do not', () => {
  const full = buildBillReminderIntents({ nowMs: NOW_EARLY, cardBills: [cardBill()], transactions: [cardPayment()] });
  assert.deepEqual(full, []);

  const partial = buildBillReminderIntents({
    nowMs: NOW_EARLY,
    cardBills: [cardBill()],
    transactions: [cardPayment({ amountPaise: 40000 })],
  });
  assert.equal(partial.length, 3);
  assert.equal(partial[0].paidSincePaise, 40000);

  const refund = buildBillReminderIntents({
    nowMs: NOW_EARLY,
    cardBills: [cardBill()],
    transactions: [cardPayment({ merchant: 'Refund reversal' })],
  });
  assert.equal(refund.length, 3);
  assert.equal(refund[0].paidSincePaise, 0);
});

test('duplicate collapse: repeated tracked bills and repeated card rows yield one intent set', () => {
  const b = trackedBill();
  const once = buildBillReminderIntents({ nowMs: NOW_EARLY, trackedBills: [b] });
  const twice = buildBillReminderIntents({ nowMs: NOW_EARLY, trackedBills: [b, { ...b }] });
  assert.deepEqual(twice, once);

  const cOnce = buildBillReminderIntents({ nowMs: NOW_EARLY, cardBills: [cardBill()] });
  const cTwice = buildBillReminderIntents({
    nowMs: NOW_EARLY,
    cardBills: [cardBill(), cardBill({ id: 8 })], // same bank/mask/due, new row id
  });
  assert.deepEqual(cTwice, cOnce);
});

test('overdue tracked bill: exactly one overdue intent per computation, honest copy data', () => {
  const b = trackedBill({ nextDueMs: at(2026, 1, 5) }); // due 2026-02-05
  const now = at(2026, 1, 10, 8);
  const out = buildBillReminderIntents({ nowMs: now, trackedBills: [b] });
  const overdue = out.filter((i) => i.overdue);
  assert.equal(overdue.length, 1);
  assert.equal(overdue[0].dueDateKey, '2026-02-05');
  assert.equal(overdue[0].daysOverdue, 5);
  assert.equal(overdue[0].leadDays, null);
  assert.equal(overdue[0].fireAtMs, at9(2026, 1, 10)); // next 09:00 strictly after now
  assert.match(overdue[0].title, /overdue/i);
  assert.ok(overdue[0].body.includes('2026-02-05'));
  assert.ok(overdue[0].body.includes('5 days overdue'));

  // After 09:00 the single overdue fire moves to the next morning, still once.
  const later = buildBillReminderIntents({ nowMs: at(2026, 1, 10, 10), trackedBills: [b] }).filter((i) => i.overdue);
  assert.equal(later.length, 1);
  assert.equal(later[0].fireAtMs, at9(2026, 1, 11));
  assert.equal(later[0].id, overdue[0].id); // same bill+due -> same id next day

  // A claim settling that occurrence suppresses the overdue intent too.
  const paidOverdue = buildBillReminderIntents({
    nowMs: at(2026, 1, 8, 8),
    trackedBills: [b],
    transactions: [tx({ timestampMs: at(2026, 1, 5) })],
  });
  assert.deepEqual(paidOverdue.filter((i) => i.overdue), []);
});

test('overdue card bill: exactly one overdue intent; fully paid suppresses it', () => {
  const c = cardBill({ dueMs: at(2026, 1, 5), receivedMs: at(2026, 0, 15) });
  const out = buildBillReminderIntents({ nowMs: at(2026, 1, 10, 8), cardBills: [c] });
  assert.equal(out.filter((i) => i.overdue).length, 1);
  assert.equal(out.find((i) => i.overdue).daysOverdue, 5);

  const paid = buildBillReminderIntents({
    nowMs: at(2026, 1, 10, 8),
    cardBills: [c],
    transactions: [cardPayment({ timestampMs: at(2026, 1, 2) })],
  });
  assert.deepEqual(paid, []);
});

test('impossible / inert schedules are skipped deterministically', () => {
  const bads = [
    trackedBill({ id: 'x1', active: false }),
    trackedBill({ id: 'x2', totalPayments: 2, paymentsMade: 2 }),
    trackedBill({ id: 'x3', amountPaise: 0 }),
    trackedBill({ id: 'x4', amountPaise: -5 }),
    trackedBill({ id: 'x5', merchant: '   ' }),
    trackedBill({ id: 'x6', cadence: 'Daily' }),
    trackedBill({ id: 'x7', nextDueMs: Number.NaN }),
    trackedBill({ id: '', merchant: 'Ok' }),
  ];
  assert.deepEqual(buildBillReminderIntents({ nowMs: NOW_EARLY, trackedBills: bads }), []);

  const badCards = [
    cardBill({ id: 21, dueMs: null }),
    cardBill({ id: 22, dueMs: Number.NaN }),
    cardBill({ id: 23, totalDuePaise: -1, minDuePaise: 999999999999999999, dueMs: at(2026, 1, 12) }),
  ];
  const cardOut = buildBillReminderIntents({ nowMs: NOW_EARLY, cardBills: badCards });
  // Only row 23 survives (amounts sanitised to null, due date is real).
  assert.equal(cardOut.length, 3);
  assert.equal(cardOut[0].amountPaise, null);
  assert.equal(cardOut[0].minDuePaise, null);
});

test('sorting: deterministic by fireAtMs, then dueMs, then kind/billKey', () => {
  const out = buildBillReminderIntents({
    nowMs: NOW_EARLY,
    trackedBills: [
      trackedBill({ id: 'zeta', merchant: 'Zeta', nextDueMs: at(2026, 1, 10) }),
      trackedBill({ id: 'alpha', merchant: 'Alpha', nextDueMs: at(2026, 1, 10) }),
      trackedBill({ id: 'mid', merchant: 'Mid', nextDueMs: at(2026, 1, 9) }),
    ],
    cardBills: [cardBill()],
  });
  const fires = out.map((i) => i.fireAtMs);
  assert.deepEqual(fires, [...fires].sort((a, b) => a - b));
  // Equal fireAtMs (alpha/zeta leads for the same due date): billKey order.
  const atFire = out.filter((i) => i.fireAtMs === at9(2026, 1, 7)).map((i) => i.billKey);
  assert.deepEqual(atFire, ['alpha', 'zeta']);
  // Reversed input order must not change output.
  const reversed = buildBillReminderIntents({
    nowMs: NOW_EARLY,
    trackedBills: [
      trackedBill({ id: 'mid', merchant: 'Mid', nextDueMs: at(2026, 1, 9) }),
      trackedBill({ id: 'alpha', merchant: 'Alpha', nextDueMs: at(2026, 1, 10) }),
      trackedBill({ id: 'zeta', merchant: 'Zeta', nextDueMs: at(2026, 1, 10) }),
    ],
    cardBills: [cardBill()],
  });
  assert.deepEqual(reversed, out);
});

test('id stability: stable across runs and input order, distinct per lead/kind/bill', () => {
  const input = { nowMs: NOW_EARLY, trackedBills: [trackedBill()], cardBills: [cardBill()] };
  const a = buildBillReminderIntents(input);
  const b = buildBillReminderIntents(input);
  assert.deepEqual(a.map((i) => i.id), b.map((i) => i.id));
  for (const intent of a) assert.match(intent.id, /^br-[0-9a-f]{8}$/);
  assert.equal(new Set(a.map((i) => i.id)).size, a.length);
  // Same bill+due, different lead -> different id (shell can cancel per fire).
  const billIds = a.filter((i) => i.kind === 'bill').map((i) => i.id);
  assert.equal(new Set(billIds).size, billIds.length);
  // Golden pin: FNV-1a of v1|bill|b1|2026-02-10|3. Changing the hash scheme
  // is a breaking change for any shell that persisted ids — update openly.
  assert.equal(a.find((i) => i.kind === 'bill' && i.leadDays === 3).id, 'br-1a0da984');
});

test('invariant: billReminders.ts is pure (no platform imports, no Date.now)', () => {
  const src = readFileSync(new URL('./billReminders.ts', import.meta.url), 'utf8');
  const codeLines = src.split('\n').filter((l) => !l.trim().startsWith('import type'));
  const code = codeLines.join('\n');
  assert.ok(!/from\s+['"]expo/.test(code), 'no expo imports');
  assert.ok(!/from\s+['"]react-native/.test(code), 'no react-native imports');
  assert.ok(!/require\(/.test(code), 'no require()');
  assert.ok(!code.includes('Date.now'), 'now must be injected, never Date.now');
  assert.ok(!/new Date\(\s*\)/.test(code), 'no argumentless new Date()');
  // Every remaining import is a relative pure-util import.
  for (const m of code.matchAll(/from\s+['"]([^'"]+)['"]/g)) {
    assert.ok(m[1].startsWith('.'), `import must be relative, got ${m[1]}`);
  }
});
