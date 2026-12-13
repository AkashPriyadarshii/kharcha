// Wave C C3: share-intent intake decisions (pure). The engine outcome
// shape mirrors the native ParseOutcome (kind/payment{amountPaise,
// merchant,isIncome}/confidence/reviewReasons/infoReasons).
import test from 'node:test';
import assert from 'node:assert/strict';
import {
  SHARE_TEXT_CAP,
  contentHashText,
  createShareIntakeGuard,
  intakeKey,
  resolveShareIntake,
} from './shareIntake.ts';

const paymentOutcome = {
  kind: 'debit',
  payment: { amountPaise: 25000, merchant: 'Swiggy', isIncome: false },
  confidence: 0.8,
  reviewReasons: [],
  infoReasons: [],
};

test('shareIntake: payment outcome prefills amount/merchant/direction', () => {
  const r = resolveShareIntake({ text: 'Rs 250 debited to Swiggy', outcome: paymentOutcome });
  assert.equal(r.action, 'prefill');
  assert.deepEqual(r.prefill, {
    amountPaise: 25000,
    merchant: 'Swiggy',
    category: undefined,
    isIncome: false,
  });
  assert.match(r.key, /^h:[0-9a-f]{8}$/);
});

test('shareIntake: secret_context in infoReasons vetoes (never prefill)', () => {
  const vetoed = { ...paymentOutcome, infoReasons: ['secret_context'] };
  const r = resolveShareIntake({ text: 'OTP 482913', outcome: vetoed });
  assert.deepEqual(r, { action: 'veto', reason: 'secret_context' });
  const vetoedReview = { ...paymentOutcome, reviewReasons: ['secret_context'] };
  assert.deepEqual(resolveShareIntake({ text: 'x', outcome: vetoedReview }), {
    action: 'veto',
    reason: 'secret_context',
  });
});

test('shareIntake: empty and over-cap text rejected; no outcome -> manual', () => {
  assert.deepEqual(resolveShareIntake({ text: '   ' }), { action: 'reject', reason: 'empty' });
  assert.deepEqual(resolveShareIntake({ text: 'a'.repeat(SHARE_TEXT_CAP + 1) }), {
    action: 'reject',
    reason: 'too_long',
  });
  const manual = resolveShareIntake({ text: 'some shared text' });
  assert.equal(manual.action, 'manual');
  assert.ok(manual.key);
  const nonPayment = resolveShareIntake({
    text: 'bill due',
    outcome: { kind: 'card_bill', payment: null, infoReasons: [] },
  });
  assert.equal(nonPayment.action, 'manual');
});

test('shareIntake: zero/invalid payment amounts never prefill', () => {
  for (const amountPaise of [0, -5, NaN, Infinity]) {
    const r = resolveShareIntake({
      text: 'x',
      outcome: { ...paymentOutcome, payment: { amountPaise, merchant: 'M', isIncome: true } },
    });
    assert.equal(r.action, 'manual', `amount ${amountPaise} must not prefill`);
  }
});

test('shareIntake: idempotency key prefers payload id, falls back to content hash', () => {
  assert.equal(intakeKey({ payloadId: 'abc', text: 'hello' }), `p:abc:${contentHashText('hello')}`);
  assert.equal(intakeKey({ payloadId: '  ', text: 'hello' }), `h:${contentHashText('hello')}`);
  assert.equal(intakeKey({ text: 'hello' }), `h:${contentHashText('hello')}`);
  assert.notEqual(intakeKey({ text: 'hello' }), intakeKey({ text: 'hello!' }));
  // Same share re-delivered -> same key; guard claims it exactly once.
  const guard = createShareIntakeGuard();
  const key = intakeKey({ payloadId: 'p1', text: 'Rs 250 debited' });
  assert.equal(guard.claim(key), true);
  assert.equal(guard.claim(key), false);
  assert.equal(guard.has(key), true);
  assert.equal(guard.claim(intakeKey({ payloadId: 'p2', text: 'Rs 250 debited' })), true);
});

test('contentHashText: stable, trimmed-insensitive, hex32', () => {
  assert.equal(contentHashText('  hello  '), contentHashText('hello'));
  assert.match(contentHashText('hello'), /^[0-9a-f]{8}$/);
  assert.notEqual(contentHashText('a'), contentHashText('b'));
});
