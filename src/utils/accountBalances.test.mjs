import test from 'node:test';
import assert from 'node:assert/strict';
import { computeAccountBalances } from './accountBalances.ts';

test('latest wins incl. out-of-order input and tie (later input wins)', () => {
  const { accounts, totalBalancePaise } = computeAccountBalances([
    { bankName: 'Bank A', accountMask: '1234', balancePaise: 30000, timestampMs: 3000 },
    { bankName: 'Bank A', accountMask: '1234', balancePaise: 10000, timestampMs: 1000 },
    { bankName: 'Bank A', accountMask: '1234', balancePaise: 20000, timestampMs: 2000 },
    { bankName: 'Bank B', accountMask: '5678', balancePaise: 5000, timestampMs: 500 },
    { bankName: 'Bank B', accountMask: '5678', balancePaise: 7000, timestampMs: 500 },
  ]);
  assert.deepEqual(accounts, [
    { bankName: 'Bank A', accountMask: '1234', balancePaise: 30000, timestampMs: 3000 },
    { bankName: 'Bank B', accountMask: '5678', balancePaise: 7000, timestampMs: 500 },
  ]);
  assert.equal(totalBalancePaise, 37000);
});

test('null-balance, empty-bank and deleted rows are skipped', () => {
  const { accounts, totalBalancePaise } = computeAccountBalances([
    { bankName: 'Bank A', accountMask: '1234', balancePaise: null, timestampMs: 9000 },
    { bankName: '', accountMask: '9999', balancePaise: 1111, timestampMs: 9000 },
    { bankName: 'Bank A', accountMask: '1234', balancePaise: 9999, timestampMs: 8000, isDeleted: true },
    { bankName: 'Bank A', accountMask: '1234', balancePaise: 1000, timestampMs: 1000 },
  ]);
  assert.deepEqual(accounts, [
    { bankName: 'Bank A', accountMask: '1234', balancePaise: 1000, timestampMs: 1000 },
  ]);
  assert.equal(totalBalancePaise, 1000);
});

test('negative balance kept and included raw in total; mask null when absent', () => {
  const { accounts, totalBalancePaise } = computeAccountBalances([
    { bankName: 'Bank A', balancePaise: 10000, timestampMs: 1000 },
    { bankName: 'Bank B', accountMask: '42', balancePaise: -27000, timestampMs: 1000 },
  ]);
  assert.equal(accounts.length, 2);
  assert.equal(accounts[0].balancePaise, 10000);
  assert.equal(accounts[0].accountMask, null);
  assert.equal(accounts[1].balancePaise, -27000);
  assert.equal(totalBalancePaise, -17000);
});

test('empty input yields []/0', () => {
  assert.deepEqual(computeAccountBalances([]), { accounts: [], totalBalancePaise: 0 });
});
