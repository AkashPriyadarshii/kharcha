import test from 'node:test';
import assert from 'node:assert/strict';
import { mergeAccountTxs, planAccountMerge } from './accountMerge.ts';

const tx = (id, bankName, accountMask, extra = {}) => ({
  id,
  bankName,
  accountMask,
  merchant: `Merchant ${id}`,
  ...extra,
});

test('exact re-key: matching row gets the target bank/mask verbatim, others untouched', () => {
  const hit = tx(1, 'HDFC', '1234');
  const miss = tx(2, 'ICICI', '1234');
  const input = [hit, miss];

  const result = mergeAccountTxs(input, 'hdfc|1234', {
    bankName: 'ICICI',
    accountMask: '9999',
  });

  assert.equal(result.changedCount, 1);
  assert.equal(result.snapshot, input);
  assert.notEqual(result.txs, input);
  assert.notEqual(result.txs[0], hit);
  assert.equal(result.txs[0].bankName, 'ICICI');
  assert.equal(result.txs[0].accountMask, '9999');
  assert.equal(result.txs[0].id, 1);
  assert.equal(result.txs[0].merchant, 'Merchant 1');
  assert.equal(result.txs[1], miss);
  // Original rows are never mutated.
  assert.equal(hit.bankName, 'HDFC');
  assert.equal(hit.accountMask, '1234');
});

test('case, whitespace, and mask-separator variants of the source all match the canonical key', () => {
  const rows = [
    tx(1, ' HDFC ', '1234'),
    tx(2, 'hdfc', '1-234'),
    tx(3, 'HDFC', 'xx 001234'),
    tx(4, 'hDfC', '12 34'),
    tx(5, 'HDFC', '12'),
    tx(6, 'HDFC', null),
  ];

  // Legacy (non-canonical) fromKey casing canonicalizes the same way.
  const result = mergeAccountTxs(rows, 'HDFC|1234', {
    bankName: 'Axis',
    accountMask: '5678',
  });

  assert.equal(result.changedCount, 4);
  for (const row of result.txs.slice(0, 4)) {
    assert.equal(row.bankName, 'Axis');
    assert.equal(row.accountMask, '5678');
  }
  assert.equal(result.txs[4], rows[4]);
  assert.equal(result.txs[5], rows[5]);
});

test('mask-only source matches only rows with no bank, never a same-mask banked row', () => {
  const noBank = tx(1, null, '1234');
  const blankBank = tx(2, '', '1-234');
  const banked = tx(3, 'HDFC', '1234');
  const input = [noBank, blankBank, banked];

  const result = mergeAccountTxs(input, '|1234', {
    bankName: 'Axis',
    accountMask: '9912',
  });

  assert.equal(result.changedCount, 2);
  assert.equal(result.txs[0].bankName, 'Axis');
  assert.equal(result.txs[0].accountMask, '9912');
  assert.equal(result.txs[1].bankName, 'Axis');
  assert.equal(result.txs[2], banked);
});

test('bank-only source does not swallow masked siblings of the same bank', () => {
  const rows = [
    tx(1, 'HDFC', null),
    tx(2, 'hdfc ', ''),
    tx(3, 'HDFC', '1234'),
    tx(4, 'HDFC', '0012'),
  ];

  const result = mergeAccountTxs(rows, 'hdfc|', {
    bankName: 'ICICI',
    accountMask: '9999',
  });

  assert.equal(result.changedCount, 2);
  assert.equal(result.txs[0].bankName, 'ICICI');
  assert.equal(result.txs[0].accountMask, '9999');
  assert.equal(result.txs[1].bankName, 'ICICI');
  assert.equal(result.txs[2], rows[2]);
  assert.equal(result.txs[3], rows[3]);
});

test('self-merge (canonical target equals source) is a no-op and never rewrites rows', () => {
  const rows = [tx(1, 'HDFC', '1234'), tx(2, 'hdfc', '1-234')];

  const result = mergeAccountTxs(rows, 'hdfc|1234', {
    bankName: ' HDFC ',
    accountMask: '1-234',
  });

  assert.equal(result.changedCount, 0);
  assert.equal(result.snapshot, rows);
  assert.deepEqual(result.txs, rows);
  assert.equal(result.txs[0], rows[0]);
  assert.equal(result.txs[1], rows[1]);
  // Verbatim target spellings are NOT written onto rows in a self-merge.
  assert.equal(result.txs[0].bankName, 'HDFC');
  assert.equal(result.txs[0].accountMask, '1234');
});

test('invalid fromKey or empty target key is a no-op; plan is null', () => {
  const rows = [tx(1, 'HDFC', '1234')];
  const target = { bankName: 'ICICI', accountMask: '9999' };

  for (const badKey of ['', 'hdfc', '|', 'hdfc|12345', 'hdfc|12a4', null, undefined]) {
    const result = mergeAccountTxs(rows, badKey, target);
    assert.equal(result.changedCount, 0, `fromKey=${String(badKey)}`);
    assert.equal(result.snapshot, rows);
    assert.equal(result.txs[0], rows[0]);
    assert.equal(planAccountMerge(rows, badKey, target), null);
  }

  for (const badTarget of [
    { bankName: '', accountMask: '' },
    { bankName: '   ', accountMask: '--' },
    { bankName: null, accountMask: null },
  ]) {
    const result = mergeAccountTxs(rows, 'hdfc|1234', badTarget);
    assert.equal(result.changedCount, 0);
    assert.equal(result.snapshot, rows);
    assert.equal(result.txs[0], rows[0]);
    assert.equal(planAccountMerge(rows, 'hdfc|1234', badTarget), null);
  }
});

test('planAccountMerge counts affected rows without building copies and predicts the merge', () => {
  const rows = [
    tx(1, 'HDFC', '1234'),
    tx(2, 'hdfc', '1-234'),
    tx(3, 'ICICI', '1234'),
  ];
  const frozen = JSON.stringify(rows);
  const target = { bankName: 'Axis', accountMask: '5678' };

  const plan = planAccountMerge(rows, 'hdfc|1234', target);
  assert.deepEqual(plan, { affectedCount: 2, targetKey: 'axis|5678' });
  assert.equal(JSON.stringify(rows), frozen);

  const result = mergeAccountTxs(rows, 'hdfc|1234', target);
  assert.equal(plan.affectedCount, result.changedCount);
});

test('plan for a self-merge reports zero affected rows with the canonical target key', () => {
  const rows = [tx(1, 'HDFC', '1234')];
  assert.deepEqual(
    planAccountMerge(rows, 'hdfc|1234', { bankName: 'HDFC', accountMask: '1234' }),
    { affectedCount: 0, targetKey: 'hdfc|1234' },
  );
});

test('target strings are copied onto changed rows verbatim while targetKey stays canonical', () => {
  const rows = [tx(1, 'HDFC', '1234')];
  const target = { bankName: '  Axis Bank ', accountMask: '99-12' };

  assert.deepEqual(planAccountMerge(rows, 'hdfc|1234', target), {
    affectedCount: 1,
    targetKey: 'axis bank|9912',
  });

  const result = mergeAccountTxs(rows, 'hdfc|1234', target);
  assert.equal(result.txs[0].bankName, '  Axis Bank ');
  assert.equal(result.txs[0].accountMask, '99-12');
});

test('frozen inputs stay unmutated; snapshot is the exact input array reference', () => {
  const hit = Object.freeze(tx(1, 'HDFC', '1234'));
  const miss = Object.freeze(tx(2, 'Axis', '5678'));
  const input = Object.freeze([hit, miss]);
  const before = JSON.stringify(input);

  const result = mergeAccountTxs(input, 'hdfc|1234', {
    bankName: 'ICICI',
    accountMask: '9999',
  });

  assert.equal(JSON.stringify(input), before);
  assert.equal(result.snapshot, input);
  assert.notEqual(result.txs, input);
  assert.notEqual(result.txs[0], hit);
  assert.equal(result.txs[1], miss);
  // Undo contract: restoring the snapshot reference restores pre-merge rows.
  assert.equal(result.snapshot[0], hit);
});

test('valid merge with no matching rows changes nothing; empty input stays empty', () => {
  const rows = [tx(1, 'Axis', '5678')];
  const result = mergeAccountTxs(rows, 'hdfc|1234', {
    bankName: 'ICICI',
    accountMask: '9999',
  });
  assert.equal(result.changedCount, 0);
  assert.equal(result.snapshot, rows);
  assert.equal(result.txs[0], rows[0]);
  assert.deepEqual(planAccountMerge(rows, 'hdfc|1234', { bankName: 'ICICI', accountMask: '9999' }), {
    affectedCount: 0,
    targetKey: 'icici|9999',
  });

  const empty = [];
  const emptyResult = mergeAccountTxs(empty, 'hdfc|1234', {
    bankName: 'ICICI',
    accountMask: '9999',
  });
  assert.deepEqual(emptyResult.txs, []);
  assert.equal(emptyResult.changedCount, 0);
  assert.equal(emptyResult.snapshot, empty);
  assert.deepEqual(planAccountMerge(empty, 'hdfc|1234', { bankName: 'ICICI', accountMask: '9999' }), {
    affectedCount: 0,
    targetKey: 'icici|9999',
  });
});
