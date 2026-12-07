import test from 'node:test';
import assert from 'node:assert/strict';
import {
  resolveMerchantLabel,
  resolveCategoryIconKey,
  resolveCornerBadgeKind,
} from './merchantDisplay.ts';

test('resolveMerchantLabel: returns trimmed merchant when present and known', () => {
  assert.equal(
    resolveMerchantLabel({
      merchant: '  Swiggy  ',
      isIncome: false,
      bankName: 'HDFC',
      paymentMethod: 'UPI',
      sender: 'VM-HDFCBK',
    }),
    'Swiggy',
  );
});

test('resolveMerchantLabel: replaces Unknown/empty with bank + direction + UPI', () => {
  assert.equal(
    resolveMerchantLabel({
      merchant: 'Unknown',
      isIncome: true,
      bankName: 'SBI',
      paymentMethod: 'UPI',
      sender: 'JD-SBIUPI',
    }),
    'SBI Credit · UPI',
  );

  assert.equal(
    resolveMerchantLabel({
      merchant: '',
      isIncome: false,
      bankName: 'HDFC',
      paymentMethod: null,
      sender: 'VK-HDFCBK',
    }),
    'HDFC Debit · SMS',
  );

  assert.equal(
    resolveMerchantLabel({
      merchant: '  unknown merchant ',
      isIncome: false,
      bankName: 'ICICI',
      paymentMethod: 'CARD',
      sender: 'AX-ICICIB',
    }),
    'ICICI Debit · Card',
  );
});

test('resolveMerchantLabel: returns Cash Expense / Cash Income for CASH paymentMethod', () => {
  assert.equal(
    resolveMerchantLabel({
      merchant: 'Unknown',
      isIncome: false,
      bankName: null,
      paymentMethod: 'CASH',
      sender: 'MANUAL',
    }),
    'Cash Expense',
  );

  assert.equal(
    resolveMerchantLabel({
      merchant: '   ',
      isIncome: true,
      bankName: null,
      paymentMethod: 'CASH',
      sender: 'MANUAL',
    }),
    'Cash Income',
  );
});

test('resolveMerchantLabel: handles missing bankName for manual and SMS transactions', () => {
  assert.equal(
    resolveMerchantLabel({
      merchant: 'Unknown',
      isIncome: false,
      bankName: null,
      paymentMethod: null,
      sender: 'MANUAL',
    }),
    'Manual Expense',
  );

  assert.equal(
    resolveMerchantLabel({
      merchant: '?',
      isIncome: true,
      bankName: null,
      paymentMethod: 'UPI',
      sender: 'SMS',
    }),
    'UPI Credit',
  );

  assert.equal(
    resolveMerchantLabel({
      merchant: 'N/A',
      isIncome: false,
      bankName: null,
      paymentMethod: null,
      sender: 'AD-BANK',
    }),
    'Bank Debit · SMS',
  );
});

test('resolveCategoryIconKey: maps known categories to distinct icon keys', () => {
  assert.equal(resolveCategoryIconKey('Food', 'Local Dhaba'), 'food');
  assert.equal(resolveCategoryIconKey('Groceries', 'Kirana Store'), 'groceries');
  assert.equal(resolveCategoryIconKey('Transport', 'City Metro'), 'transport');
  assert.equal(resolveCategoryIconKey('Travel', 'Mountain Resort'), 'travel');
  assert.equal(resolveCategoryIconKey('Subscriptions', 'Cloud Plan'), 'subscriptions');
  assert.equal(resolveCategoryIconKey('Bills', 'Power Co'), 'bills');
  assert.equal(resolveCategoryIconKey('Health', 'City Clinic'), 'health');
  assert.equal(resolveCategoryIconKey('Shopping', 'Boutique'), 'shopping');
  assert.equal(resolveCategoryIconKey('Transfer', 'Self'), 'transfer');
  assert.equal(resolveCategoryIconKey('Refund', 'Amazon'), 'refund');
  assert.equal(resolveCategoryIconKey('Loan', 'Rahul'), 'loan');
  assert.equal(resolveCategoryIconKey('Income', 'Employer'), 'income');
  assert.equal(resolveCategoryIconKey('Other', 'Unknown'), 'other');
});

test('resolveCategoryIconKey: refines icon key using merchant brand keywords', () => {
  assert.equal(resolveCategoryIconKey('Food', 'Starbucks India'), 'coffee');
  assert.equal(resolveCategoryIconKey('Other', 'Blue Tokai Coffee'), 'coffee');
  assert.equal(resolveCategoryIconKey('Other', 'Blinkit'), 'groceries');
  assert.equal(resolveCategoryIconKey('Other', 'Uber Trip'), 'transport');
  assert.equal(resolveCategoryIconKey('Other', 'IndiGo Airlines'), 'travel');
  assert.equal(resolveCategoryIconKey('Other', 'Netflix'), 'subscriptions');
  assert.equal(resolveCategoryIconKey('Other', 'Airtel Postpaid'), 'bills');
  assert.equal(resolveCategoryIconKey('Other', 'Apollo Pharmacy'), 'health');
  assert.equal(resolveCategoryIconKey('Other', 'Amazon Pay'), 'shopping');
  assert.equal(resolveCategoryIconKey('Other', 'ATM Withdrawal'), 'cash');
});

test('resolveCategoryIconKey: explicit non-Other category takes precedence over brand rules', () => {
  assert.equal(resolveCategoryIconKey('Bills', 'Starbucks India'), 'bills');
  assert.equal(resolveCategoryIconKey('Shopping', 'Blinkit'), 'shopping');
  assert.equal(resolveCategoryIconKey('Groceries', 'Swiggy'), 'groceries');
  assert.equal(resolveCategoryIconKey('Food', 'Uber Trip'), 'food');
});

test('resolveCategoryIconKey: ignores Object.prototype keys like constructor and toString', () => {
  assert.equal(resolveCategoryIconKey('toString', 'Unknown'), 'other');
  assert.equal(resolveCategoryIconKey('constructor', 'Unknown'), 'other');
  assert.equal(resolveCategoryIconKey('__proto__', 'Starbucks'), 'coffee');
});

test('resolveCornerBadgeKind: prioritizes review, then upi/card, else null', () => {
  assert.equal(resolveCornerBadgeKind({ needsReview: true, paymentMethod: 'UPI' }), 'review');
  assert.equal(resolveCornerBadgeKind({ needsReview: false, paymentMethod: 'UPI' }), 'upi');
  assert.equal(resolveCornerBadgeKind({ needsReview: false, paymentMethod: 'UPI_LITE' }), 'upi');
  assert.equal(resolveCornerBadgeKind({ needsReview: false, paymentMethod: 'CARD' }), 'card');
  assert.equal(resolveCornerBadgeKind({ needsReview: false, paymentMethod: 'RUPAY_CC' }), 'card');
  assert.equal(resolveCornerBadgeKind({ needsReview: false, paymentMethod: 'CASH' }), null);
  assert.equal(resolveCornerBadgeKind({ needsReview: false, paymentMethod: null }), null);
});
