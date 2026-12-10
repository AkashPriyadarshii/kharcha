import test from 'node:test';
import assert from 'node:assert/strict';
import { statementHashKey, matchStatementRows } from './statementDedupe.ts';

// Local day-start builders: import rows are day-granular; existing txs carry
// times of day. All expectations are LOCAL calendar days.
const DAY0 = new Date(2026, 0, 5).getTime(); // 5 Jan 2026 local
const DAY_MS = 86_400_000;
const at = (dayStart, hour = 0, minute = 0) => {
  const d = new Date(dayStart);
  return new Date(d.getFullYear(), d.getMonth(), d.getDate(), hour, minute).getTime();
};

function draft(over = {}) {
  return {
    dateMs: DAY0,
    amountPaise: 50000,
    isIncome: false,
    merchant: 'Cafe',
    reference: null,
    ...over,
  };
}

function existing(over = {}) {
  return {
    amountPaise: 50000,
    isIncome: false,
    merchant: 'Cafe',
    note: null,
    timestampMs: at(DAY0, 9, 30),
    isDeleted: false,
    ...over,
  };
}

// ---------- statementHashKey ----------

test('statementHashKey: format is dateMs|amountPaise|normalizedMerchant', () => {
  assert.equal(statementHashKey(DAY0, 50000, 'Cafe'), `${DAY0}|50000|cafe`);
});

test('statementHashKey: merchant normalization trims, lowercases, collapses spaces', () => {
  assert.equal(statementHashKey(DAY0, 100, '  Blue   CAFE\tHouse '), `${DAY0}|100|blue cafe house`);
});

// ---------- Tier 2: hash ----------

test('hash tier: same day-bucket, amount, direction and normalized merchant matches', () => {
  const m = matchStatementRows([draft({ merchant: '  CAFE ' })], [existing({ merchant: 'cafe' })]);
  assert.deepEqual([...m.entries()], [[0, 'duplicate-hash']]);
});

test('hash tier: existing tx time-of-day is bucketed to its local day', () => {
  const late = existing({ timestampMs: at(DAY0, 23, 59) });
  assert.equal(matchStatementRows([draft()], [late]).get(0), 'duplicate-hash');
  const nextDayEarly = existing({ timestampMs: at(DAY0 + DAY_MS, 0, 1) });
  assert.equal(matchStatementRows([draft()], [nextDayEarly]).has(0), false);
});

test('hash tier beats amount-date tier label when both could claim', () => {
  const byHash = existing({ merchant: 'Cafe' });
  const byAmountDate = existing({ merchant: 'Other Shop' });
  const m = matchStatementRows([draft()], [byAmountDate, byHash]);
  assert.equal(m.get(0), 'duplicate-hash');
});

test('tier order beats draft order: later hash draft claims tx before earlier amount-date draft', () => {
  // Draft 0 only matches E1 via tier 3 (merchant differs); draft 1 matches
  // E1 via tier 2 (hash). Hash runs before amount+date, so draft 1 claims E1.
  const drafts = [draft({ merchant: 'Other Shop' }), draft()];
  const m = matchStatementRows(drafts, [existing()]);
  assert.equal(m.get(1), 'duplicate-hash');
  assert.equal(m.has(0), false);
});

// ---------- Tier 1: reference (runs before hash) ----------

test('challenger fixture: reference draft claims the tx before the plain same-day hash draft', () => {
  // Existing Jan10 Café ₹50 note=UTR123; plain draft is a legit repeat and
  // must land NEW, the Jan12 ref draft is the duplicate (reference tier first).
  const jan10 = new Date(2026, 0, 10).getTime();
  const txs = [
    existing({
      merchant: 'Café',
      amountPaise: 5000,
      note: 'UTR123',
      timestampMs: at(jan10, 9, 0),
    }),
  ];
  const drafts = [
    draft({ dateMs: jan10, merchant: 'Café', amountPaise: 5000, reference: null }),
    draft({ dateMs: jan10 + 2 * DAY_MS, merchant: 'CaféUPI', amountPaise: 5000, reference: 'UTR123' }),
  ];
  const m = matchStatementRows(drafts, txs);
  assert.equal(m.get(1), 'duplicate-reference');
  assert.equal(m.has(0), false);
});

test('reference tier beats hash label when one draft matches both', () => {
  const d = draft({ reference: 'UTR12345678' });
  const tx = existing({ note: 'UTR12345678' }); // same day/amount/merchant: hash also matches
  assert.equal(matchStatementRows([d], [tx]).get(0), 'duplicate-reference');
});

test('reference tier: reference in note within 3 days matches even when merchant differs', () => {
  const d = draft({ merchant: 'Different Name', reference: 'UTR12345678', dateMs: DAY0 + 3 * DAY_MS });
  const tx = existing({ note: 'paid via utr12345678 ref' });
  assert.equal(matchStatementRows([d], [tx]).get(0), 'duplicate-reference');
});

test('reference tier: reference in merchant text matches (case-insensitive)', () => {
  const d = draft({ merchant: 'X', reference: 'ABC123456789' });
  const tx = existing({ merchant: 'Shop ABC123456789 end', timestampMs: at(DAY0 - DAY_MS, 12) });
  assert.equal(matchStatementRows([d], [tx]).get(0), 'duplicate-reference');
});

test('reference tier window: 3 days before the draft day is in, 4 days is out', () => {
  const inTx = existing({ note: 'UTR12345678', timestampMs: at(DAY0 - 3 * DAY_MS, 18) });
  assert.equal(matchStatementRows([draft({ reference: 'UTR12345678' })], [inTx]).get(0), 'duplicate-reference');
  const outTx = existing({ note: 'UTR12345678', timestampMs: at(DAY0 - 4 * DAY_MS, 18) });
  assert.equal(matchStatementRows([draft({ reference: 'UTR12345678' })], [outTx]).has(0), false);
});

test('reference tier still requires same amount and direction', () => {
  const wrongAmount = existing({ note: 'UTR12345678', amountPaise: 60000, timestampMs: at(DAY0 + DAY_MS, 9) });
  assert.equal(matchStatementRows([draft({ reference: 'UTR12345678' })], [wrongAmount]).has(0), false);
  const wrongDir = existing({ note: 'UTR12345678', isIncome: true, timestampMs: at(DAY0 + DAY_MS, 9) });
  assert.equal(matchStatementRows([draft({ reference: 'UTR12345678' })], [wrongDir]).has(0), false);
});

test('reference tier: matches existing structured upiRef with no note, different day and merchant', () => {
  const tx = existing({
    merchant: 'Cafe',
    note: null,
    upiRef: '312345678901',
    timestampMs: at(DAY0, 9, 30),
  });
  const d = draft({ merchant: 'Cafe Renamed', reference: '312345678901', dateMs: DAY0 + DAY_MS });
  assert.equal(matchStatementRows([d], [tx]).get(0), 'duplicate-reference');
  // Same structured-ref checks: wrong amount must not match.
  const wrongAmount = existing({ note: null, upiRef: '312345678901', amountPaise: 60000, timestampMs: at(DAY0, 9) });
  assert.equal(matchStatementRows([d], [wrongAmount]).has(0), false);
  // Case-insensitive structured ref comparison.
  const lower = existing({ note: null, upiRef: 'utr312345678901', merchant: 'Other', timestampMs: at(DAY0, 9) });
  const d2 = draft({ merchant: 'X', reference: 'UTR312345678901', dateMs: DAY0 + 2 * DAY_MS });
  assert.equal(matchStatementRows([d2], [lower]).get(0), 'duplicate-reference');
});

test('reference tier claims once: two drafts sharing one reference, one existing tx', () => {
  const drafts = [draft({ reference: 'UTR12345678' }), draft({ reference: 'UTR12345678' })];
  const txs = [existing({ note: 'UTR12345678', timestampMs: at(DAY0 + DAY_MS, 9) })];
  const m = matchStatementRows(drafts, txs);
  assert.equal(m.size, 1);
  assert.equal(m.get(0), 'duplicate-reference');
});

// ---------- Tier 3: amount + date ----------

test('amount-date tier: same local day, amount and direction, different merchant', () => {
  const m = matchStatementRows([draft({ merchant: 'Renamed Shop' })], [existing()]);
  assert.equal(m.get(0), 'duplicate-amount-date');
});

test('amount-date tier: next local day does not match', () => {
  const m = matchStatementRows([draft()], [existing({ timestampMs: at(DAY0 + DAY_MS, 9) })]);
  assert.equal(m.has(0), false);
});

// ---------- claim-once invariant ----------

test('double-claim prevention: two identical drafts, one existing tx -> exactly one duplicate', () => {
  const m = matchStatementRows([draft(), draft()], [existing()]);
  assert.equal(m.size, 1);
  assert.equal(m.get(0), 'duplicate-hash');
  assert.equal(m.has(1), false);
});

test('two identical drafts with two identical existing txs both duplicate, txs claimed distinctly', () => {
  const m = matchStatementRows([draft(), draft()], [existing(), existing()]);
  assert.equal(m.size, 2);
  assert.equal(m.get(0), 'duplicate-hash');
  assert.equal(m.get(1), 'duplicate-hash');
});

test('tier-3 double-claim: identical amount+date drafts cannot claim the same tx twice', () => {
  const drafts = [draft({ merchant: 'A' }), draft({ merchant: 'B' })];
  const m = matchStatementRows(drafts, [existing({ merchant: 'C' })]);
  assert.equal(m.size, 1);
  assert.equal(m.get(0), 'duplicate-amount-date');
});

// ---------- eligibility ----------

test('deleted existing tx does not block: re-import lands as new', () => {
  const m = matchStatementRows([draft()], [existing({ isDeleted: true })]);
  assert.equal(m.has(0), false);
});

test('direction mismatch never matches in any tier (expense draft vs income tx)', () => {
  const income = existing({ isIncome: true, note: 'UTR12345678' });
  assert.equal(matchStatementRows([draft()], [income]).has(0), false);
  assert.equal(matchStatementRows([draft({ reference: 'UTR12345678' })], [income]).has(0), false);
});

test('amount mismatch never matches hash or amount-date tiers', () => {
  assert.equal(matchStatementRows([draft()], [existing({ amountPaise: 50001 })]).has(0), false);
});

// ---------- purity / empties ----------

test('empty drafts or empty existing -> empty map', () => {
  assert.equal(matchStatementRows([], [existing()]).size, 0);
  assert.equal(matchStatementRows([draft()], []).size, 0);
});

test('frozen inputs are not mutated', () => {
  const drafts = Object.freeze([Object.freeze(draft()), Object.freeze(draft())]);
  const txs = Object.freeze([Object.freeze(existing())]);
  const m = matchStatementRows(drafts, txs);
  assert.equal(m.get(0), 'duplicate-hash');
  assert.equal(drafts.length, 2);
  assert.equal(txs.length, 1);
});

// ---------- claim matrix ----------

test('claim matrix: one row per tier, verdicts counted per tier', () => {
  const drafts = [
    draft(), // hash vs E0
    draft({ merchant: 'Z', reference: 'REF99999999', dateMs: DAY0 + 2 * DAY_MS }), // reference vs E1
    draft({ merchant: 'Other' }), // amount-date vs E2
    draft({ merchant: 'Brand New', amountPaise: 12345 }), // new
  ];
  const txs = [
    existing(), // E0 hash
    existing({ merchant: 'Y', note: 'ref99999999', timestampMs: at(DAY0, 8) }), // E1 reference (draft day +2, tx day 0: within 3d)
    existing({ merchant: 'Third' }), // E2 amount-date
  ];
  const m = matchStatementRows(drafts, txs);
  assert.equal(m.get(0), 'duplicate-hash');
  assert.equal(m.get(1), 'duplicate-reference');
  assert.equal(m.get(2), 'duplicate-amount-date');
  assert.equal(m.has(3), false);
  const counts = {};
  for (const v of m.values()) counts[v] = (counts[v] ?? 0) + 1;
  assert.deepEqual(counts, { 'duplicate-hash': 1, 'duplicate-reference': 1, 'duplicate-amount-date': 1 });
});
