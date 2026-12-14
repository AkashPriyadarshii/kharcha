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
  assert.equal(nonPayment.action, 'not_payment');
  assert.equal(nonPayment.kind, 'card_bill');
  assert.ok(nonPayment.key);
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

// Wave C2 C3-live: the flat bridge shape returned by the native
// parseOutcomeText fn (Kotlin map flattened from ParseOutcome.payment).
// These fixtures are what a mocked bridge returns; resolveShareIntake is
// the pure decision layer over them.
const flatPaymentOutcome = {
  kind: 'debit',
  amountPaise: 25000,
  merchant: 'Swiggy',
  isIncome: false,
  upiRef: 'UPIREF123',
  accountMask: '4321',
  confidence: 0.9,
  reviewReasons: [],
  infoReasons: [],
  secretContext: false,
  evidenceSnippet: 'Rs 250 debited to Swiggy',
};

test('shareIntake C3-live: flat bridge outcome prefills amount/merchant/direction', () => {
  const r = resolveShareIntake({ text: 'Rs 250 debited to Swiggy', outcome: flatPaymentOutcome });
  assert.equal(r.action, 'prefill');
  assert.deepEqual(r.prefill, {
    amountPaise: 25000,
    merchant: 'Swiggy',
    category: undefined,
    isIncome: false,
  });
});

test('shareIntake C3-live: flat credit outcome prefills as income', () => {
  const r = resolveShareIntake({
    text: 'Rs 250 credited',
    outcome: { ...flatPaymentOutcome, kind: 'credit', isIncome: true },
  });
  assert.equal(r.action, 'prefill');
  assert.equal(r.prefill.isIncome, true);
});

test('shareIntake C3-live: secretContext true vetoes even with a payment present', () => {
  const r = resolveShareIntake({
    text: 'OTP 482913 Rs 250 debited',
    outcome: { ...flatPaymentOutcome, secretContext: true },
  });
  assert.deepEqual(r, { action: 'veto', reason: 'secret_context' });
});

test('shareIntake C3-live: non-debit/credit kind is an honest not_payment path (no prefill)', () => {
  for (const kind of ['card_bill', 'upcoming', 'financial_unparsed', 'non_financial']) {
    const r = resolveShareIntake({
      text: 'total due Rs 5,000',
      outcome: { ...flatPaymentOutcome, kind, amountPaise: null, merchant: null },
    });
    assert.equal(r.action, 'not_payment', `kind ${kind} must not prefill`);
    assert.equal(r.kind, kind);
    assert.ok(r.key);
  }
  // Contradictory fixture (payment fields but non-payment kind) never prefills.
  const contra = resolveShareIntake({
    text: 'bill due',
    outcome: { ...flatPaymentOutcome, kind: 'card_bill' },
  });
  assert.equal(contra.action, 'not_payment');
});

test('shareIntake C3-live: null parse (stale/missing bridge) degrades to manual entry', () => {
  const r = resolveShareIntake({ text: 'Rs 250 debited to Swiggy', outcome: null });
  assert.equal(r.action, 'manual');
  assert.ok(r.key);
});

test('shareIntake C3-live: flat zero/invalid amounts never prefill', () => {
  for (const amountPaise of [0, -5, NaN, Infinity, null]) {
    const r = resolveShareIntake({
      text: 'x',
      outcome: { ...flatPaymentOutcome, amountPaise },
    });
    assert.equal(r.action, 'manual', `amount ${amountPaise} must not prefill`);
  }
});

test('contentHashText: stable, trimmed-insensitive, hex32', () => {
  assert.equal(contentHashText('  hello  '), contentHashText('hello'));
  assert.match(contentHashText('hello'), /^[0-9a-f]{8}$/);
  assert.notEqual(contentHashText('a'), contentHashText('b'));
});
