import test from 'node:test';
import assert from 'node:assert/strict';
import { redactSensitiveSms } from './smsTeach.ts';

test('redactSensitiveSms: masks 4+ digit account numbers, card masks, UPI refs, and OTPs', () => {
  const raw =
    'Rs. 1,250.00 debited from A/c XX1234 via HDFC Card ending 9876 on 07-12-2026. UPI Ref No 623829102812. OTP is 482910.';
  const redacted = redactSensitiveSms(raw);

  assert.ok(!redacted.includes('1234'), 'account digits should be masked');
  assert.ok(!redacted.includes('9876'), 'card digits should be masked');
  assert.ok(!redacted.includes('623829102812'), 'UPI ref should be masked');
  assert.ok(!redacted.includes('482910'), 'OTP should be masked');
  assert.ok(redacted.includes('1,250.00'), 'transaction amount should remain readable');
  assert.ok(redacted.includes('07-12-2026'), 'date should remain readable');
});

test('redactSensitiveSms: masks standalone 4+ digit account numbers and XXXX card masks', () => {
  const raw = 'Spent INR 4500 on Card XXXX5512 at Zomato. Acct 9988776655. Ref: 449012349876';
  const redacted = redactSensitiveSms(raw);

  assert.ok(!redacted.includes('5512'));
  assert.ok(!redacted.includes('9988776655'));
  assert.ok(!redacted.includes('449012349876'));
  assert.ok(redacted.includes('INR 4500'));
  assert.ok(redacted.includes('Zomato'));
});

test('redactSensitiveSms: handles empty or whitespace-only input safely', () => {
  assert.equal(redactSensitiveSms('   '), '');
  assert.equal(redactSensitiveSms(''), '');
});

test('redactSensitiveSms: masks UPI VPAs, ****1234, Avl Bal / Credit Limit, hyphenated refs, and Ac X123', () => {
  const raw =
    'Rs. 500.00 debited from Ac X123 to 9876543210@ybl via ****1234. Txn ID: TXN-9876-5432. Avl Bal Rs. 45,230.50. Credit Limit: INR 1,50,000.';
  const redacted = redactSensitiveSms(raw);

  assert.ok(!redacted.includes('9876543210@ybl'), 'UPI VPA should be masked');
  assert.ok(!redacted.includes('****1234'), 'asterisk card mask should be masked');
  assert.ok(!redacted.includes('1234'), 'card digits after **** should be masked');
  assert.ok(!redacted.includes('TXN-9876-5432'), 'hyphenated ref ID should be masked');
  assert.ok(!redacted.includes('45,230.50'), 'Avl Bal amount should be masked');
  assert.ok(!redacted.includes('1,50,000'), 'Credit Limit amount should be masked');
  assert.ok(!redacted.includes('X123'), 'Ac X123 should be masked');
  assert.ok(redacted.includes('Rs. 500.00'), 'transaction amount should remain readable');
});
