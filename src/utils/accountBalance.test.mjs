import test from 'node:test';
import assert from 'node:assert/strict';
import { accountKeyOf, deriveBalanceAsOf, derivedBalancesByAccount } from './accountBalance.ts';
import { readFileSync } from 'node:fs';
import { accountKeyFor, parseAccountKey } from './accountKey.ts';

const tx = (over) => ({
  amountPaise: 1000,
  isIncome: false,
  category: 'Food',
  bankName: 'Bank A',
  accountMask: '1234',
  timestampMs: 1000,
  ...over,
});

// Batch 5 F1 re-key justification: derived grouping adopts the canonical
// accountKeyFor keying from accountKey.ts (lowercase/collapsed bank,
// digit-normalized mask, bank escaped). Already-canonical rows keep the
// same grouping; case/whitespace/mask variants that used to split into
// separate legacy groups now merge, and mask-only rows become keyable.
test('accountKeyOf canonicalizes bank and mask; missing mask yields trailing bar', () => {
  assert.equal(accountKeyOf(tx({ bankName: '  Bank A ', accountMask: ' 1234 ' })), 'bank a|1234');
  assert.equal(accountKeyOf(tx({ bankName: 'BANK   A', accountMask: 'acct 001234' })), 'bank a|1234');
  assert.equal(accountKeyOf(tx({ bankName: 'Bank A', accountMask: undefined })), 'bank a|');
  assert.equal(accountKeyOf(tx({ bankName: 'Bank A', accountMask: '   ' })), 'bank a|');
  assert.equal(accountKeyOf(tx({ bankName: 'Bank A', accountMask: null })), 'bank a|');
  // Mask-only rows are keyable under canonical keying (legacy required a bank).
  assert.equal(accountKeyOf(tx({ bankName: '', accountMask: '1234' })), '|1234');
});

test('accountKeyOf returns null only when bank and mask both normalize empty', () => {
  assert.equal(accountKeyOf(tx({ bankName: '', accountMask: '' })), null);
  assert.equal(accountKeyOf(tx({ bankName: '   ', accountMask: null })), null);
  assert.equal(accountKeyOf(tx({ bankName: null, accountMask: undefined })), null);
  assert.equal(accountKeyOf(tx({ bankName: undefined, accountMask: '  ' })), null);
});

test('deriveBalanceAsOf walk: income +, expense -', () => {
  const txs = [
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 2000, amountPaise: 3000, isIncome: false }),
    tx({ timestampMs: 3000, amountPaise: 5000, isIncome: true }),
    tx({ timestampMs: 4000, amountPaise: 1000, isIncome: false }),
  ];
  const key = 'bank a|1234';
  assert.equal(deriveBalanceAsOf(txs, key, 1000), 10000);
  assert.equal(deriveBalanceAsOf(txs, key, 2000), 7000);
  assert.equal(deriveBalanceAsOf(txs, key, 3500), 12000);
  assert.equal(deriveBalanceAsOf(txs, key, 4000), 11000);
});

test('deriveBalanceAsOf returns null with no anchor at or before asOf', () => {
  const key = 'bank a|1234';
  assert.equal(deriveBalanceAsOf([], key, 5000), null);
  // no snapshot at all
  assert.equal(deriveBalanceAsOf([tx({ timestampMs: 1000 })], key, 5000), null);
  // snapshot only after asOf
  assert.equal(deriveBalanceAsOf([tx({ timestampMs: 9000, balancePaise: 1000 })], key, 5000), null);
  // only a deleted snapshot
  assert.equal(
    deriveBalanceAsOf([tx({ timestampMs: 1000, balancePaise: 1000, isDeleted: true })], key, 5000),
    null,
  );
  // snapshot on another account only
  assert.equal(
    deriveBalanceAsOf([tx({ timestampMs: 1000, balancePaise: 1000, accountMask: '9999' })], key, 5000),
    null,
  );
  // empty key
  assert.equal(deriveBalanceAsOf([tx({ timestampMs: 1000, balancePaise: 1000 })], '', 5000), null);
});

test('deriveBalanceAsOf skips Transfer, deleted and non-positive amounts', () => {
  const txs = [
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 2000, amountPaise: 4000, isIncome: false, category: 'Transfer' }),
    tx({ timestampMs: 2100, amountPaise: 4000, isIncome: true, category: 'Transfer' }),
    tx({ timestampMs: 3000, amountPaise: 7000, isIncome: false, isDeleted: true }),
    tx({ timestampMs: 3100, amountPaise: 0, isIncome: true }),
    tx({ timestampMs: 3200, amountPaise: -5000, isIncome: true }),
    tx({ timestampMs: 4000, amountPaise: 2000, isIncome: false }),
  ];
  assert.equal(deriveBalanceAsOf(txs, 'bank a|1234', 4000), 8000);
});

test('deriveBalanceAsOf skips TRANSFER paymentMethod rows even when category is Other (legacy rows)', () => {
  const txs = [
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 2000, amountPaise: 4000, isIncome: false, category: 'Other', paymentMethod: 'TRANSFER' }),
    tx({ timestampMs: 2100, amountPaise: 4000, isIncome: true, category: 'Other', paymentMethod: 'TRANSFER' }),
    tx({ timestampMs: 4000, amountPaise: 2000, isIncome: false }),
  ];
  assert.equal(deriveBalanceAsOf(txs, 'bank a|1234', 4000), 8000);
});

test('deriveBalanceAsOf uses the latest anchor at or before asOf, not the final snapshot', () => {
  const txs = [
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 2000, amountPaise: 1000, isIncome: false }),
    tx({ timestampMs: 3000, balancePaise: 50000, amountPaise: 0 }),
    tx({ timestampMs: 4000, amountPaise: 2000, isIncome: true }),
  ];
  assert.equal(deriveBalanceAsOf(txs, 'bank a|1234', 2500), 9000);
  assert.equal(deriveBalanceAsOf(txs, 'bank a|1234', 4000), 52000);
});

test('deriveBalanceAsOf: multiple accounts isolated', () => {
  const txs = [
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 1000, bankName: 'Bank B', accountMask: '5678', balancePaise: 20000, amountPaise: 0 }),
    tx({ timestampMs: 2000, amountPaise: 3000, isIncome: false }),
    tx({ timestampMs: 2000, bankName: 'Bank B', accountMask: '5678', amountPaise: 9000, isIncome: true }),
  ];
  assert.equal(deriveBalanceAsOf(txs, 'bank a|1234', 3000), 7000);
  assert.equal(deriveBalanceAsOf(txs, 'bank b|5678', 3000), 29000);
});

test('deriveBalanceAsOf handles unsorted input', () => {
  const ordered = [
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 2000, amountPaise: 3000, isIncome: false }),
    tx({ timestampMs: 3000, amountPaise: 5000, isIncome: true }),
  ];
  const shuffled = [ordered[2], ordered[0], ordered[1]];
  assert.equal(deriveBalanceAsOf(shuffled, 'bank a|1234', 3000), 12000);
});

test('deriveBalanceAsOf tie timestamps: later input anchor wins; effects at anchor ts excluded', () => {
  const txs = [
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 1000, balancePaise: 40000, amountPaise: 0 }),
    tx({ timestampMs: 1000, amountPaise: 9999, isIncome: false }),
    tx({ timestampMs: 2000, amountPaise: 1000, isIncome: false }),
  ];
  // later-input anchor at t=1000 wins; the t=1000 expense is not > anchor ts
  assert.equal(deriveBalanceAsOf(txs, 'bank a|1234', 2000), 39000);
});

test('derivedBalancesByAccount derives past the latest snapshot and isolates accounts', () => {
  const txs = [
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 2000, amountPaise: 2500, isIncome: false }),
    tx({ timestampMs: 3000, amountPaise: 500, isIncome: true }),
    tx({ timestampMs: 1000, bankName: 'Bank B', accountMask: '5678', balancePaise: -700, amountPaise: 0 }),
    tx({ timestampMs: 2000, bankName: 'Bank B', accountMask: '5678', amountPaise: 700, isIncome: false }),
    // no snapshot ever: not a group
    tx({ timestampMs: 2000, bankName: 'Bank C', accountMask: '0000', amountPaise: 100, isIncome: true }),
    // no bank and no mask: not a group
    tx({ timestampMs: 1000, bankName: '', accountMask: '', balancePaise: 55500, amountPaise: 0 }),
  ];
  const map = derivedBalancesByAccount(txs, 4000);
  assert.equal(map.get('bank a|1234'), 8000);
  assert.equal(map.get('bank b|5678'), -1400);
  assert.equal(map.has('Bank C|0000'), false);
  assert.equal(map.size, 2);
});

test('derivedBalancesByAccount falls back to latest snapshot when derive has no anchor as of now', () => {
  const txs = [tx({ timestampMs: 9000, balancePaise: 77700, amountPaise: 0 })];
  assert.equal(derivedBalancesByAccount(txs, 1000).get('bank a|1234'), 77700);
});

test('derivedBalancesByAccount merges bank/mask variants into one canonical group', () => {
  const txs = [
    tx({ timestampMs: 1000, bankName: 'Bank A', accountMask: '1234', balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 2000, bankName: '  BANK   a ', accountMask: 'xx1234', amountPaise: 3000, isIncome: false }),
  ];
  const map = derivedBalancesByAccount(txs, 3000);
  assert.equal(map.size, 1);
  assert.equal(map.get('bank a|1234'), 7000);
});

test('derivedBalancesByAccount groups mask-only rows under the leading-bar canonical key', () => {
  const txs = [
    tx({ timestampMs: 1000, bankName: '', accountMask: '1234', balancePaise: 55500, amountPaise: 0 }),
    tx({ timestampMs: 2000, bankName: null, accountMask: '1234', amountPaise: 500, isIncome: true }),
  ];
  assert.equal(derivedBalancesByAccount(txs, 3000).get('|1234'), 56000);
});

test('deriveBalanceAsOf accepts a legacy (non-canonical) key by canonicalizing on read', () => {
  const txs = [
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 2000, amountPaise: 3000, isIncome: false }),
  ];
  assert.equal(deriveBalanceAsOf(txs, 'Bank A|1234', 2000), 7000);
});

test('derivedBalancesByAccount empty input yields empty map', () => {
  assert.equal(derivedBalancesByAccount([], 1000).size, 0);
});

// ---------------------------------------------------------------------------
// Equivalence characterisation for the single-pass rewrite of
// derivedBalancesByAccount (POV3-M5 leftover). The legacy* functions below
// are a VERBATIM copy of the pre-rewrite implementation (same expressions,
// same quirks — including NaN-timestamp stickiness in anchor/latest picks).
// They are the oracle: the rewritten prod code must match them exactly
// (values via Object.is, key order via array comparison) on every ledger,
// malformed rows included. Do not "fix" quirks in the legacy copy.
// ---------------------------------------------------------------------------

function legacyAccountKeyOf(tx) {
  return accountKeyFor({ bank: tx.bankName, mask: tx.accountMask });
}

function legacyCanonicalKeyOf(key) {
  const parsed = parseAccountKey(key);
  return parsed ? (accountKeyFor(parsed) ?? key) : key;
}

function legacySignedEffectPaise(tx) {
  if (tx.isDeleted) return 0;
  if (tx.category === 'Transfer' || tx.paymentMethod === 'TRANSFER') return 0;
  const amount = tx.amountPaise ?? 0;
  if (!Number.isFinite(amount) || amount <= 0) return 0;
  return tx.isIncome ? amount : -amount;
}

function legacyIndexed(txs) {
  return txs.map((tx, index) => ({ tx, index }));
}

function legacyIsAnchor(row) {
  return !row.tx.isDeleted && row.tx.balancePaise != null;
}

function legacyDeriveBalanceAsOf(txs, key, asOfMs) {
  if (!key) return null;
  const canonicalKey = legacyCanonicalKeyOf(key);
  const rows = legacyIndexed(txs).filter((r) => legacyAccountKeyOf(r.tx) === canonicalKey);
  let anchor = null;
  for (const row of rows) {
    if (!legacyIsAnchor(row) || row.tx.timestampMs > asOfMs) continue;
    if (
      !anchor ||
      row.tx.timestampMs > anchor.tx.timestampMs ||
      (row.tx.timestampMs === anchor.tx.timestampMs && row.index > anchor.index)
    ) {
      anchor = row;
    }
  }
  if (!anchor) return null;
  const anchorTs = anchor.tx.timestampMs;
  let balance = anchor.tx.balancePaise;
  for (const row of rows) {
    const ts = row.tx.timestampMs;
    if (ts <= anchorTs || ts > asOfMs) continue;
    balance += legacySignedEffectPaise(row.tx);
  }
  return balance;
}

function legacyDerivedBalancesByAccount(txs, nowMs) {
  const latest = new Map();
  txs.forEach((tx, index) => {
    if (tx.isDeleted) return;
    const key = legacyAccountKeyOf(tx);
    if (!key || tx.balancePaise == null) return;
    const prev = latest.get(key);
    if (
      !prev ||
      tx.timestampMs > prev.timestampMs ||
      (tx.timestampMs === prev.timestampMs && index > prev.index)
    ) {
      latest.set(key, { balancePaise: tx.balancePaise, timestampMs: tx.timestampMs, index });
    }
  });
  const out = new Map();
  for (const [key, snap] of latest) {
    out.set(key, legacyDeriveBalanceAsOf(txs, key, nowMs) ?? snap.balancePaise);
  }
  return out;
}

function assertMapEquivalent(actual, expected, label) {
  assert.equal(actual.size, expected.size, `${label}: size`);
  assert.deepEqual([...actual.keys()], [...expected.keys()], `${label}: key order`);
  for (const [key, value] of expected) {
    assert.ok(actual.has(key), `${label}: has ${key}`);
    assert.ok(
      Object.is(actual.get(key), value),
      `${label}: ${key} actual=${String(actual.get(key))} expected=${String(value)}`,
    );
  }
}

function assertEquivalentToLegacy(txs, nowMs, label) {
  assertMapEquivalent(
    derivedBalancesByAccount(txs, nowMs),
    legacyDerivedBalancesByAccount(txs, nowMs),
    label,
  );
}

test('equivalence: unsorted effects before anchor and tie anchors match legacy', () => {
  const txs = [
    tx({ timestampMs: 3000, amountPaise: 500, isIncome: true }),
    tx({ timestampMs: 2000, amountPaise: 3000, isIncome: false }),
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 1000, balancePaise: 40000, amountPaise: 0 }),
    tx({ timestampMs: 1000, amountPaise: 9999, isIncome: false }),
  ];
  assertEquivalentToLegacy(txs, 3000, 'unsorted/tie');
  // later-input anchor at t=1000 wins: 40000 - 3000 + 500
  assert.equal(derivedBalancesByAccount(txs, 3000).get('bank a|1234'), 37500);
});

test('equivalence: key order is first-SNAPSHOT order, not first-effect order', () => {
  const txs = [
    // Bank B effect row first (no snapshot yet): must NOT claim first slot.
    tx({ timestampMs: 500, bankName: 'Bank B', accountMask: '5678', amountPaise: 100, isIncome: true }),
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 1000, bankName: 'Bank B', accountMask: '5678', balancePaise: 20000, amountPaise: 0 }),
    tx({ timestampMs: 2000, amountPaise: 3000, isIncome: false }),
  ];
  const map = derivedBalancesByAccount(txs, 3000);
  assert.deepEqual([...map.keys()], ['bank a|1234', 'bank b|5678']);
  assertEquivalentToLegacy(txs, 3000, 'key-order');
});

test('equivalence: NaN timestamp snapshot sticks as latest and anchor; NaN-ts effects always count', () => {
  const txs = [
    tx({ timestampMs: NaN, balancePaise: 1111, amountPaise: 0 }),
    tx({ timestampMs: 1000, balancePaise: 2222, amountPaise: 0 }),
    tx({ timestampMs: 2000, amountPaise: 100, isIncome: false }),
    tx({ timestampMs: NaN, amountPaise: 7, isIncome: true }),
  ];
  assertEquivalentToLegacy(txs, 3000, 'nan-ts');
  assert.equal(derivedBalancesByAccount(txs, 3000).get('bank a|1234'), 1018);
  assertEquivalentToLegacy(txs, -Infinity, 'nan-ts now=-Inf');
});

test('equivalence: future-only snapshot falls back to latest snapshot (incl. odd nowMs)', () => {
  const txs = [
    tx({ timestampMs: 9000, balancePaise: 77700, amountPaise: 0 }),
    tx({ timestampMs: 9500, amountPaise: 300, isIncome: true }),
  ];
  for (const nowMs of [1000, 0, -Infinity, NaN, Infinity]) {
    assertEquivalentToLegacy(txs, nowMs, `fallback now=${String(nowMs)}`);
  }
  assert.equal(derivedBalancesByAccount(txs, 1000).get('bank a|1234'), 77700);
});

test('equivalence: -0 anchor balance flips to +0 only when an in-interval row adds 0', () => {
  const withZeroRow = [
    tx({ timestampMs: 1000, balancePaise: -0, amountPaise: 0 }),
    tx({ timestampMs: 2000, amountPaise: 0, isIncome: true }),
  ];
  const withoutZeroRow = [tx({ timestampMs: 1000, balancePaise: -0, amountPaise: 0 })];
  assertEquivalentToLegacy(withZeroRow, 3000, '-0 with zero row');
  assertEquivalentToLegacy(withoutZeroRow, 3000, '-0 without zero row');
  assert.ok(Object.is(derivedBalancesByAccount(withZeroRow, 3000).get('bank a|1234'), 0));
  assert.ok(!Object.is(derivedBalancesByAccount(withZeroRow, 3000).get('bank a|1234'), -0));
  assert.ok(Object.is(derivedBalancesByAccount(withoutZeroRow, 3000).get('bank a|1234'), -0));
});

test('equivalence: malformed amounts/balances, deleted and transfer rows match legacy', () => {
  const txs = [
    tx({ timestampMs: 1000, balancePaise: NaN, amountPaise: 0 }),
    tx({ timestampMs: 2000, amountPaise: Infinity, isIncome: true }),
    tx({ timestampMs: 2100, amountPaise: NaN, isIncome: false }),
    tx({ timestampMs: 2200, amountPaise: -5, isIncome: true }),
    tx({ timestampMs: 2300, amountPaise: null, isIncome: true }),
    tx({ timestampMs: 2400, amountPaise: 900, isIncome: false, isDeleted: true }),
    tx({ timestampMs: 2500, amountPaise: 900, isIncome: false, category: 'Transfer' }),
    tx({ timestampMs: 2600, amountPaise: 900, isIncome: false, paymentMethod: 'TRANSFER' }),
    tx({ timestampMs: 2700, amountPaise: 100.5, isIncome: true }),
    tx({ timestampMs: 3000, bankName: 'Bank B', accountMask: '5678', balancePaise: Infinity, amountPaise: 0 }),
    tx({ timestampMs: 3100, bankName: 'Bank B', accountMask: '5678', amountPaise: 5, isIncome: false }),
    // deleted snapshot must not create/replace a group; null-key snapshot excluded
    tx({ timestampMs: 3200, bankName: 'Bank C', accountMask: '0000', balancePaise: 1, amountPaise: 0, isDeleted: true }),
    tx({ timestampMs: 3300, bankName: '', accountMask: '', balancePaise: 2, amountPaise: 0 }),
  ];
  assertEquivalentToLegacy(txs, 4000, 'malformed');
  assert.ok(Object.is(derivedBalancesByAccount(txs, 4000).get('bank a|1234'), NaN));
  assert.equal(derivedBalancesByAccount(txs, 4000).get('bank b|5678'), Infinity);
});

// Seeded PRNG (mulberry32) — deterministic ledgers, no deps.
function mulberry32(seed) {
  let state = seed >>> 0;
  return () => {
    state = (state + 0x6d2b79f5) >>> 0;
    let t = state;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

test('equivalence: 200 seeded generated ledgers with malformed rows match legacy exactly', () => {
  const rand = mulberry32(0xc0ffee);
  const pick = (pool) => pool[Math.floor(rand() * pool.length)];
  const bankPool = ['Bank A', 'bank a', '  BANK   A ', 'Bank B', 'HDFC', '', null, undefined, 'Bank|X%', 'sbi', 1234];
  const maskPool = ['1234', '5678', 'xx1234', '', null, undefined, '001234', '12', 'abcd', '9999', 1234, ' 5678 '];
  const tsPool = [0, 1000, 2000, 2000, 3000, 1000, 4000, -500, NaN, Infinity, -Infinity, undefined, 1500];
  const balancePool = [null, undefined, 0, -0, 10000, 50000, -700, 77700, NaN, Infinity, -Infinity, 2500];
  const amountPool = [0, -0, 1000, 2500, 500, -500, 3000, 100.5, 0.1, NaN, Infinity, -Infinity, null, undefined, 1e308];
  const categoryPool = ['Food', 'Transfer', 'Other', null, undefined, 'transfer', 'Salary'];
  const payPool = ['CARD', 'TRANSFER', 'UPI', null, undefined, 'transfer'];
  const boolPool = [true, false, undefined, 1, 0];
  const deletedPool = [false, false, false, true, undefined];
  const nowPool = [0, 1000, 2500, 3000, 4000, -1000, -Infinity, Infinity, NaN];
  for (let ledger = 0; ledger < 200; ledger += 1) {
    const n = Math.floor(rand() * 41);
    const txs = [];
    for (let i = 0; i < n; i += 1) {
      txs.push({
        amountPaise: pick(amountPool),
        isIncome: pick(boolPool),
        category: pick(categoryPool),
        paymentMethod: pick(payPool),
        bankName: pick(bankPool),
        accountMask: pick(maskPool),
        timestampMs: pick(tsPool),
        balancePaise: pick(balancePool),
        isDeleted: pick(deletedPool),
      });
    }
    assertEquivalentToLegacy(txs, pick(nowPool), `seeded ledger ${ledger}`);
  }
});

test('structure: derivedBalancesByAccount scans txs exactly once and never rescans per account', () => {
  const source = readFileSync(new URL('./accountBalance.ts', import.meta.url), 'utf8');
  const start = source.indexOf('export function derivedBalancesByAccount');
  assert.ok(start >= 0, 'derivedBalancesByAccount present');
  const body = source.slice(start);
  const count = (needle) => body.split(needle).length - 1;
  // One scan head over the input array...
  assert.equal(count('txs.forEach('), 1);
  assert.equal(count('txs.map('), 0);
  // ...no per-account rescan shapes from the legacy implementation...
  assert.equal(count('deriveBalanceAsOf('), 0);
  assert.equal(count('indexed('), 0);
  assert.equal(count('.filter('), 0);
  // ...and exactly the two remaining loop heads: over result accounts and
  // over each account's buffered effects (total buffered entries <= N).
  assert.equal(count('for (const'), 2);
});
