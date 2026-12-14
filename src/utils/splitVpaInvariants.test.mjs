// Split money-safety invariants — static source scans only. The payee
// VPA must be keyed by the creditor's stable participant id (never by
// display name, which renames/duplicates can aim at the wrong person),
// Pay must refuse a malformed VPA, and invalid balances must block.
// Run: node --test src/utils/splitVpaInvariants.test.mjs
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const splitScreen = readFileSync(new URL('../../app/(tabs)/split.tsx', import.meta.url), 'utf8');

test('split VPA: state and lookups are keyed by creditor id, not name', () => {
  assert.ok(splitScreen.includes('payeeVpaByCreditorId'), 'VPA state must be keyed by creditor id');
  assert.equal(
    splitScreen.includes('payeeVpaByCreditor[s.creditor]'),
    false,
    'VPA lookup must not be keyed by creditor name',
  );
  assert.equal(
    splitScreen.includes('[s.creditor]: val'),
    false,
    'VPA writes must not be keyed by creditor name',
  );
});

test('split VPA: Pay validates the VPA before opening the UPI URL', () => {
  assert.ok(splitScreen.includes('isValidVpa('), 'Pay handler must call isValidVpa');
  const at = splitScreen.indexOf('isValidVpa(');
  const urlAt = splitScreen.indexOf('upi://pay?', at);
  assert.ok(at > -1 && urlAt > at, 'VPA validation must precede URL construction');
});

test('split balances: invalid balances block settlements with a message', () => {
  assert.ok(splitScreen.includes('hasInvalid'), 'split screen must consume hasInvalid');
  assert.ok(splitScreen.includes('invalidLabels'), 'split screen must name the invalid rows');
});
