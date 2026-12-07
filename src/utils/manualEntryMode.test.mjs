import test from 'node:test';
import assert from 'node:assert/strict';
import {
  MANUAL_ENTRY_MODES,
  resolveManualEntryConfig,
} from './manualEntryMode.ts';

test('MANUAL_ENTRY_MODES: defines Expense, Income, and Transfer in order', () => {
  assert.deepEqual(
    MANUAL_ENTRY_MODES.map((m) => [m.key, m.label]),
    [
      ['expense', 'Expense'],
      ['income', 'Income'],
      ['transfer', 'Transfer'],
    ],
  );
});

test('resolveManualEntryConfig: expense mode sets isIncome=false and preserves expense category', () => {
  const cfg = resolveManualEntryConfig('expense', 'Transport');
  assert.equal(cfg.isIncome, false);
  assert.equal(cfg.category, 'Transport');
  assert.equal(cfg.defaultMerchant, 'Cash Expense');
  assert.equal(cfg.title, 'Add Expense');
  assert.equal(cfg.submitLabel, 'Add Expense');
});

test('resolveManualEntryConfig: expense mode resets Income/Transfer category back to Food', () => {
  assert.equal(resolveManualEntryConfig('expense', 'Income').category, 'Food');
  assert.equal(resolveManualEntryConfig('expense', 'Transfer').category, 'Food');
});

test('resolveManualEntryConfig: income mode sets isIncome=true and defaults category to Income', () => {
  const cfg = resolveManualEntryConfig('income', 'Food');
  assert.equal(cfg.isIncome, true);
  assert.equal(cfg.category, 'Income');
  assert.equal(cfg.defaultMerchant, 'Income');
  assert.equal(cfg.title, 'Add Income');
  assert.equal(cfg.submitLabel, 'Add Income');
});

test('resolveManualEntryConfig: transfer mode sets isIncome=false and forces category Transfer', () => {
  const cfg = resolveManualEntryConfig('transfer', 'Food');
  assert.equal(cfg.isIncome, false);
  assert.equal(cfg.category, 'Transfer');
  assert.equal(cfg.defaultMerchant, 'Self Transfer');
  assert.equal(cfg.title, 'Add Transfer');
  assert.equal(cfg.submitLabel, 'Add Transfer');
});
