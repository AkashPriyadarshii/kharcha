import test from 'node:test';
import assert from 'node:assert/strict';
import {
  RECLASSIFY_OPTIONS,
  applyReclassification,
} from './reclassify.ts';

test('RECLASSIFY_OPTIONS exposes OWN_TRANSFER, REFUND, LOAN, SAVING', () => {
  const ids = RECLASSIFY_OPTIONS.map((o) => o.id);
  assert.deepEqual(ids, ['OWN_TRANSFER', 'REFUND', 'LOAN', 'SAVING']);
  for (const opt of RECLASSIFY_OPTIONS) {
    assert.equal(typeof opt.label, 'string');
    assert.ok(opt.label.length > 0);
  }
});

test('applyReclassification: OWN_TRANSFER moves to Transfer, isIncome=false so it does not inflate spend', () => {
  const res = applyReclassification(
    { category: 'Other', isIncome: false, note: null },
    'OWN_TRANSFER',
  );
  assert.equal(res.category, 'Transfer');
  assert.equal(res.isIncome, false);
  assert.equal(res.note, '[Own Transfer]');
});

test('applyReclassification: REFUND marks isIncome=true so it does not inflate spend', () => {
  const res = applyReclassification(
    { category: 'Shopping', isIncome: false, note: 'Amazon order' },
    'REFUND',
  );
  assert.equal(res.category, 'Refund');
  assert.equal(res.isIncome, true);
  assert.equal(res.note, 'Amazon order · [Refund]');
});

test('applyReclassification: SAVING moves to Transfer, isIncome=false so it does not inflate spend', () => {
  const res = applyReclassification(
    { category: 'Other', isIncome: false, note: 'SIP' },
    'SAVING',
  );
  assert.equal(res.category, 'Transfer');
  assert.equal(res.isIncome, false);
  assert.equal(res.note, 'SIP · [Saving]');
});

test('applyReclassification: LOAN sets category=Loan and preserves/tags note without duplicating tag', () => {
  const first = applyReclassification(
    { category: 'Other', isIncome: false, note: 'Rahul' },
    'LOAN',
  );
  assert.equal(first.category, 'Loan');
  assert.equal(first.isIncome, false);
  assert.equal(first.note, 'Rahul · [Loan]');

  const second = applyReclassification(first, 'LOAN');
  assert.equal(second.note, 'Rahul · [Loan]');

  const incomingLoan = applyReclassification(
    { category: 'Other', isIncome: true, note: 'Rahul repaid' },
    'LOAN',
  );
  assert.equal(incomingLoan.category, 'Loan');
  assert.equal(incomingLoan.isIncome, true);
  assert.equal(incomingLoan.note, 'Rahul repaid · [Loan]');
});
