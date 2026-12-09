import test from 'node:test';
import assert from 'node:assert/strict';
import { findBalanceDiscrepancies } from './balanceDiscrepancy.ts';

const tx = (over) => ({
  amountPaise: 1000,
  isIncome: false,
  category: 'Food',
  bankName: 'Bank A',
  accountMask: '1234',
  timestampMs: 1000,
  ...over,
});

test('flags mismatch: expected = previous anchor + window effects, delta = reported - expected', () => {
  const out = findBalanceDiscrepancies([
    tx({ id: 'a1', timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ id: 'a2', timestampMs: 2000, amountPaise: 3000, isIncome: false }),
    tx({ id: 'a3', timestampMs: 3000, amountPaise: 2000, isIncome: false, balancePaise: 4000 }),
  ]);
  assert.equal(out.length, 1);
  assert.deepEqual(out[0], {
    txId: 'a3',
    key: 'bank a|1234',
    expectedPaise: 7000,
    reportedPaise: 4000,
    deltaPaise: -3000,
    atMs: 3000,
  });
});

test('exact match after income/expense window is not flagged', () => {
  const out = findBalanceDiscrepancies([
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 2000, amountPaise: 3000, isIncome: true }),
    // reporter own effect excluded from its window: expected = 10000 + 3000
    tx({ timestampMs: 3000, amountPaise: 2000, isIncome: false, balancePaise: 13000 }),
  ]);
  assert.deepEqual(out, []);
});

test('tolerance boundary: exactly 100 no flag, 101 flags (both signs)', () => {
  const mk = (reported) => [
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 2000, amountPaise: 1000, isIncome: false, balancePaise: reported }),
  ];
  // expected = 10000 (reporter own effect excluded)
  assert.deepEqual(findBalanceDiscrepancies(mk(10100)), []);
  assert.deepEqual(findBalanceDiscrepancies(mk(9900)), []);
  assert.equal(findBalanceDiscrepancies(mk(10101))[0].deltaPaise, 101);
  assert.equal(findBalanceDiscrepancies(mk(9899))[0].deltaPaise, -101);
});

test('custom tolerance respected', () => {
  const txs = [
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 2000, amountPaise: 1000, isIncome: false, balancePaise: 9500 }),
  ];
  assert.deepEqual(findBalanceDiscrepancies(txs, 500), []);
  assert.equal(findBalanceDiscrepancies(txs, 499).length, 1);
});

test('no previous anchor: first reporter skipped', () => {
  const out = findBalanceDiscrepancies([
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
  ]);
  assert.deepEqual(out, []);
});

test('Transfer reporter skipped; Transfer/deleted/non-positive window rows excluded', () => {
  const out = findBalanceDiscrepancies([
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 1500, amountPaise: 8000, isIncome: false, category: 'Transfer' }),
    tx({ timestampMs: 1600, amountPaise: 8000, isIncome: true, isDeleted: true }),
    tx({ timestampMs: 1700, amountPaise: 0, isIncome: true }),
    tx({ timestampMs: 1800, amountPaise: -3000, isIncome: false }),
    // Transfer reporter with wild balance: skipped as reporter
    tx({ timestampMs: 2000, amountPaise: 100, isIncome: false, category: 'Transfer', balancePaise: 1 }),
    // real reporter: expected 10000 (window effects all excluded)
    tx({ id: 'r1', timestampMs: 3000, amountPaise: 100, isIncome: false, balancePaise: 5000 }),
  ]);
  assert.equal(out.length, 1);
  assert.equal(out[0].txId, 'r1');
  // the Transfer row states a balance, so it is the latest anchor for r1
  // (expected = its stated 1 + no counted effects in (2000, 3000])
  assert.equal(out[0].expectedPaise, 1);
  assert.equal(out[0].deltaPaise, 4999);
});

test('deleted reporter and deleted anchor are ignored', () => {
  const out = findBalanceDiscrepancies([
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 1500, balancePaise: 99999, amountPaise: 0, isDeleted: true }),
    tx({ timestampMs: 2000, amountPaise: 1000, isIncome: false, balancePaise: 1, isDeleted: true }),
    tx({ id: 'r1', timestampMs: 3000, amountPaise: 100, isIncome: false, balancePaise: 8900 }),
  ]);
  // live anchor is t=1000/10000; the deleted t=2000 expense is excluded
  assert.equal(out.length, 1);
  assert.equal(out[0].expectedPaise, 10000);
  assert.equal(out[0].deltaPaise, -1100);
});

test('multiple accounts isolated', () => {
  const out = findBalanceDiscrepancies([
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 1000, bankName: 'Bank B', accountMask: '5678', balancePaise: 20000, amountPaise: 0 }),
    tx({ timestampMs: 2000, bankName: 'Bank B', accountMask: '5678', amountPaise: 5000, isIncome: true }),
    tx({ id: 'b1', timestampMs: 3000, bankName: 'Bank B', accountMask: '5678', amountPaise: 100, isIncome: false, balancePaise: 25000 }),
    tx({ id: 'a1', timestampMs: 3000, amountPaise: 100, isIncome: false, balancePaise: 10000 }),
  ]);
  assert.deepEqual(out, []);
});

test('unsorted input handled identically', () => {
  const ordered = [
    tx({ id: 'a1', timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ id: 'a2', timestampMs: 2000, amountPaise: 3000, isIncome: false }),
    tx({ id: 'a3', timestampMs: 3000, amountPaise: 2000, isIncome: false, balancePaise: 4000 }),
  ];
  const shuffled = [ordered[2], ordered[0], ordered[1]];
  assert.deepEqual(findBalanceDiscrepancies(shuffled), findBalanceDiscrepancies(ordered));
  assert.equal(findBalanceDiscrepancies(shuffled).length, 1);
});

test('tie timestamps deterministic: earlier-input same-ms snapshot anchors later reporter; later-input anchor wins among earlier ties', () => {
  // two anchors at t=1000: later input (8000) wins as anchor for the t=3000
  // reporter (r1 not flagged), but that 8000 snapshot itself now flags
  // against the earlier-input 90000 same-ms anchor (index-order walk).
  const out = findBalanceDiscrepancies([
    tx({ timestampMs: 1000, balancePaise: 90000, amountPaise: 0 }),
    tx({ timestampMs: 1000, balancePaise: 8000, amountPaise: 0 }),
    tx({ id: 'r1', timestampMs: 3000, amountPaise: 100, isIncome: false, balancePaise: 8000 }),
  ]);
  assert.equal(out.length, 1);
  assert.equal(out[0].expectedPaise, 90000);
  assert.equal(out[0].reportedPaise, 8000);
  assert.equal(out[0].deltaPaise, -82000);
  assert.equal(out[0].atMs, 1000);
  assert.equal(out.find((d) => d.txId === 'r1'), undefined);
  // Index-order walk: s1 (earlier input at t=2000) anchors r1 (later input,
  // same ts). s1 flags against the t=1000 anchor with no effects between
  // indices; r1 flags against s1 (expected 12345, reported 10000).
  const out2 = findBalanceDiscrepancies([
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ id: 's1', timestampMs: 2000, balancePaise: 12345, amountPaise: 0 }),
    tx({ id: 'r1', timestampMs: 2000, amountPaise: 100, isIncome: false, balancePaise: 10000 }),
  ]);
  assert.deepEqual(out2.map((d) => d.txId), ['r1', 's1']);
  assert.equal(out2.find((d) => d.txId === 's1')?.expectedPaise, 10000);
  assert.equal(out2.find((d) => d.txId === 'r1')?.expectedPaise, 12345);
  assert.equal(out2.find((d) => d.txId === 'r1')?.deltaPaise, -2345);
  // effect at reporter's ts (entered before reporter) sits between anchor and reporter indices
  const out3 = findBalanceDiscrepancies([
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ id: 'e1', timestampMs: 2000, amountPaise: 1000, isIncome: false }),
    tx({ id: 'r1', timestampMs: 2000, amountPaise: 100, isIncome: false, balancePaise: 9000 }),
  ]);
  assert.deepEqual(out3, []);
});

test('txId omitted when input has no id', () => {
  const out = findBalanceDiscrepancies([
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ timestampMs: 2000, amountPaise: 1000, isIncome: false, balancePaise: 1000 }),
  ]);
  assert.equal(out.length, 1);
  assert.equal('txId' in out[0], false);
});

test('results sorted by atMs descending', () => {
  const out = findBalanceDiscrepancies([
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ id: 'r1', timestampMs: 2000, amountPaise: 100, isIncome: false, balancePaise: 9000 }),
    tx({ id: 'r2', timestampMs: 3000, amountPaise: 100, isIncome: false, balancePaise: 1000 }),
    tx({ id: 'r3', timestampMs: 4000, amountPaise: 100, isIncome: false, balancePaise: 0 }),
  ]);
  assert.deepEqual(out.map((d) => d.txId), ['r3', 'r2', 'r1']);
  assert.deepEqual(out.map((d) => d.atMs), [4000, 3000, 2000]);
});

test('reporter own effect excluded from expected', () => {
  const out = findBalanceDiscrepancies([
    tx({ timestampMs: 1000, balancePaise: 10000, amountPaise: 0 }),
    tx({ id: 'r1', timestampMs: 2000, amountPaise: 5000, isIncome: false, balancePaise: 10000 }),
  ]);
  // expected is anchor alone (10000), not 5000 -> no flag
  assert.deepEqual(out, []);
});

test('empty input yields []', () => {
  assert.deepEqual(findBalanceDiscrepancies([]), []);
});

test('same-ms snapshots: earlier-input snapshot anchors later reporter (₹500→₹300 flags)', () => {
  const out = findBalanceDiscrepancies([
    tx({ id: 's1', timestampMs: 2000, balancePaise: 50000, amountPaise: 0 }),
    tx({ id: 's2', timestampMs: 2000, balancePaise: 30000, amountPaise: 0 }),
  ]);
  assert.equal(out.length, 1);
  assert.deepEqual(out[0], {
    txId: 's2',
    key: 'bank a|1234',
    expectedPaise: 50000,
    reportedPaise: 30000,
    deltaPaise: -20000,
    atMs: 2000,
  });
});
