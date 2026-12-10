import test from 'node:test';
import assert from 'node:assert/strict';
import {
  shareCard,
  formatShareMoney,
  SHARE_CARD_AMOUNTS_NOTE,
  SHARE_CARD_HIDDEN_AMOUNTS_NOTE,
  SHARE_CARD_MAX_CATEGORIES,
  SHARE_CARD_MIN_SPENT_TX,
  SHARE_CARD_PRIVACY_NOTE,
  SHARE_CARD_STEALTH_MASK,
} from './shareCard.ts';

const at = (y, m, d, h = 12, min = 0) => new Date(y, m - 1, d, h, min).getTime();

const tx = (amountPaise, isIncome, category, timestampMs, extra = {}) => ({
  amountPaise,
  isIncome,
  category,
  timestampMs,
  isDeleted: false,
  paymentMethod: null,
  ...extra,
});

test('empty period returns null (share entry hidden)', () => {
  assert.equal(shareCard([], 'month', at(2026, 12, 9)), null);
  assert.equal(shareCard([tx(1000, false, 'Food', at(2026, 11, 5))], 'month', at(2026, 12, 9)), null);
  assert.equal(shareCard([tx(1000, false, 'Food', at(2026, 12, 5), { isDeleted: true })], 'month', at(2026, 12, 9)), null);
  assert.equal(shareCard([tx(1000, true, 'Salary', at(2026, 12, 5))], 'month', at(2026, 12, 9)), null);
});

test('thin period returns null until enough real spend rows exist', () => {
  const anchor = at(2026, 12, 9);
  const one = [tx(5000, false, 'Food', at(2026, 12, 5))];
  assert.equal(shareCard(one, 'month', anchor), null);

  const thin = Array.from({ length: SHARE_CARD_MIN_SPENT_TX - 1 }, (_, i) =>
    tx(5000, false, 'Food', at(2026, 12, i + 1)),
  );
  assert.equal(shareCard(thin, 'month', anchor), null);

  const ready = [...thin, tx(5000, false, 'Food', at(2026, 12, 4))];
  assert.notEqual(shareCard(ready, 'month', anchor), null);
});

test('invalid rows do not satisfy empty-thin gate or inflate totals', () => {
  const anchor = at(2026, 12, 9);
  const valid = [
    tx(1000, false, 'Food', at(2026, 12, 1)),
    tx(2000, false, 'Food', at(2026, 12, 2)),
    tx(3000, false, 'Food', at(2026, 12, 3)),
  ];
  const noise = [
    tx(0, false, 'Food', at(2026, 12, 4)),
    tx(-500, false, 'Food', at(2026, 12, 4)),
    tx(100.5, false, 'Food', at(2026, 12, 4)),
    tx(Number.NaN, false, 'Food', at(2026, 12, 4)),
    tx(Number.POSITIVE_INFINITY, false, 'Food', at(2026, 12, 4)),
    tx(9999, false, 'Food', Number.NaN),
    tx(9999, false, 'Transfer', at(2026, 12, 4)),
    tx(9999, false, ' Transfer ', at(2026, 12, 4)),
    tx(9999, false, 'Food', at(2026, 12, 4), { paymentMethod: 'TRANSFER' }),
    tx(9999, false, 'Food', at(2026, 12, 4), { isDeleted: true }),
    tx(9999, true, 'Transfer', at(2026, 12, 4)),
  ];
  const result = shareCard([...noise, ...valid], 'month', anchor);
  assert.ok(result);
  assert.equal(result.spentPaise, 6000);
  assert.equal(result.spentTxCount, 3);
  assert.equal(result.txCount, 3);
  assert.equal(result.incomePaise, 0);
});

test('month period summary: totals, income, top categories, real-amounts + no-PII notes, share text', () => {
  const anchor = at(2026, 12, 9);
  const transactions = [
    tx(12000, false, 'Food', at(2026, 12, 5), {
      id: 42,
      merchant: 'Swiggy Secret Merchant',
      sender: 'SWIGGY-ALERTS',
      note: 'secret note for Alice',
      upiRef: '123456789012',
      accountMask: '1234',
      bankName: 'Secret Bank',
      balancePaise: 999999,
      contentHash: 'deadbeef',
    }),
    tx(8000, false, 'Food', at(2026, 12, 6)),
    tx(10000, false, 'Groceries', at(2026, 12, 7)),
    tx(5000, false, 'Transport', at(2026, 12, 8)),
    tx(2500, false, 'Health', at(2026, 12, 9)),
    tx(50000, true, 'Salary', at(2026, 12, 1), { merchant: 'Acme Payroll', sender: 'ACME' }),
    tx(9999, false, 'Food', at(2026, 11, 30)),
    tx(9999, true, 'Salary', at(2026, 11, 30)),
  ];

  const result = shareCard(transactions, 'month', anchor);
  assert.ok(result);
  assert.equal(result.appName, 'Kharcha');
  assert.equal(result.period, 'month');
  assert.equal(result.periodLabel, 'December 2026');
  assert.equal(result.rangeLabel, '1 Dec 2026 – 31 Dec 2026');
  assert.equal(result.spentPaise, 37500);
  assert.equal(result.incomePaise, 50000);
  assert.equal(result.spentTxCount, 5);
  assert.equal(result.incomeTxCount, 1);
  assert.equal(result.txCount, 6);
  assert.equal(result.amountsNote, SHARE_CARD_AMOUNTS_NOTE);
  assert.equal(result.privacyNote, SHARE_CARD_PRIVACY_NOTE);
  assert.match(result.amountsNote, /Amounts are visible because stealth mode is off/i);
  assert.match(result.amountsNote, /Enable stealth mode to hide shared amounts/i);
  assert.doesNotMatch(result.amountsNote, /does not hide shared amounts|stealth mode only masks in-app/i);
  assert.doesNotMatch(result.amountsNote, /masked amounts|hidden amounts/i);
  assert.equal(result.topCategories.length, 4);
  assert.deepEqual(result.topCategories.slice(0, 3), [
    { category: 'Food', spentPaise: 20000, sharePctFloored: 53 },
    { category: 'Groceries', spentPaise: 10000, sharePctFloored: 26 },
    { category: 'Transport', spentPaise: 5000, sharePctFloored: 13 },
  ]);
  assert.equal(result.topCategories[3].category, 'Health');

  const shareText = result.shareText;
  assert.match(shareText, /Kharcha · December 2026/);
  assert.match(shareText, /Spent: ₹375 across 5 payments/);
});

test('shareText fallback is complete text summary, printf-free, and contains no PII', () => {
  const result = shareCard(
    [
      tx(12000, false, 'Food', at(2026, 12, 5), {
        merchant: 'Swiggy Secret Merchant',
        sender: 'SWIGGY-ALERTS',
        note: 'secret note for Alice',
        upiRef: '123456789012',
        accountMask: '1234',
        bankName: 'Secret Bank',
        balancePaise: 999999,
      }),
      tx(8000, false, 'Food', at(2026, 12, 6)),
      tx(10000, false, 'Groceries', at(2026, 12, 7)),
      tx(5000, false, 'Transport', at(2026, 12, 8)),
      tx(50000, true, 'Salary', at(2026, 12, 1), { merchant: 'Acme Payroll', sender: 'ACME' }),
    ],
    'month',
    at(2026, 12, 9),
  );
  assert.ok(result);

  const text = result.shareText;
  assert.match(text, /Spent: ₹350 across 4 payments/);
  assert.match(text, /Income recorded: ₹500/);
  assert.match(text, /Transactions: 5/);
  assert.match(text, /Top categories:/);
  assert.match(text, /Food — ₹200 \(57%\)/);
  assert.match(text, /Groceries — ₹100 \(28%\)/);
  assert.match(text, /Transport — ₹50 \(14%\)/);
  assert.ok(text.includes(SHARE_CARD_AMOUNTS_NOTE));
  assert.ok(text.includes(SHARE_CARD_PRIVACY_NOTE));
  assert.doesNotMatch(text, /printf|%[sdif]/i);

  const serialized = `${JSON.stringify(result)}\n${text}`;
  for (const secret of [
    'Swiggy Secret Merchant',
    'SWIGGY-ALERTS',
    'secret note for Alice',
    '123456789012',
    '1234',
    'Secret Bank',
    '999999',
    'Acme Payroll',
    'ACME',
    'deadbeef',
  ]) {
    assert.ok(!serialized.includes(secret), `leaked PII token: ${secret}`);
  }
});

test('week period uses Monday-Sunday local calendar window', () => {
  const monday = new Date(2026, 11, 14); // Monday
  assert.equal(monday.getDay(), 1);
  const result = shareCard(
    [
      tx(1000, false, 'Food', at(2026, 12, 14, 0)),
      tx(2000, false, 'Food', at(2026, 12, 20, 23)),
      tx(4000, false, 'Food', at(2026, 12, 21, 0)),
      tx(8000, false, 'Food', at(2026, 12, 13, 23)),
      tx(1000, false, 'Groceries', at(2026, 12, 15)),
      tx(1000, false, 'Transport', at(2026, 12, 16)),
    ],
    'week',
    at(2026, 12, 16),
  );
  assert.ok(result);
  assert.equal(result.period, 'week');
  assert.equal(result.spentPaise, 5000); // 1000+2000 +1000+1000 inside; 4000/8000 out
  assert.equal(result.periodLabel, 'Week of 14 Dec 2026');
  assert.equal(result.rangeLabel, '14 Dec 2026 – 20 Dec 2026');
});

test('year period uses Jan-Dec local calendar window', () => {
  const result = shareCard(
    [
      tx(1000, false, 'Bills', at(2026, 1, 1, 0)),
      tx(2000, false, 'Bills', at(2026, 12, 31, 23)),
      tx(3000, false, 'Bills', at(2026, 12, 31, 23)),
      tx(4000, false, 'Bills', at(2025, 12, 31, 23)),
      tx(5000, false, 'Bills', at(2027, 1, 1, 0)),
    ],
    'year',
    at(2026, 6, 15),
  );
  assert.ok(result);
  assert.equal(result.period, 'year');
  assert.equal(result.periodLabel, '2026');
  assert.equal(result.rangeLabel, '1 Jan 2026 – 31 Dec 2026');
  assert.equal(result.spentPaise, 6000);
});

test('category names trim; blank -> Other; Other shares bucket; Transfer excluded', () => {
  const result = shareCard(
    [
      tx(1000, false, '  Food  ', at(2026, 12, 1)),
      tx(1000, false, 'Food', at(2026, 12, 2)),
      tx(1000, false, 'Food', at(2026, 12, 3)),
      tx(500, false, '   ', at(2026, 12, 4)),
      tx(500, false, 'Other', at(2026, 12, 5)),
      tx(9000, false, 'Transfer', at(2026, 12, 6)),
    ],
    'month',
    at(2026, 12, 9),
  );
  assert.ok(result);
  assert.equal(result.spentPaise, 4000);
  assert.deepEqual(
    result.topCategories.find((c) => c.category === 'Food'),
    { category: 'Food', spentPaise: 3000, sharePctFloored: 75 },
  );
  assert.deepEqual(
    result.topCategories.find((c) => c.category === 'Other'),
    { category: 'Other', spentPaise: 1000, sharePctFloored: 25 },
  );
  assert.ok(!result.topCategories.some((c) => c.category === 'Transfer'));
});

test('top categories are capped and sorted by spend desc then category asc', () => {
  const rows = [
    tx(1000, false, 'Food', at(2026, 12, 1)),
    tx(5000, false, 'Travel', at(2026, 12, 1)),
    tx(4000, false, 'Bills', at(2026, 12, 1)),
    tx(3000, false, 'Health', at(2026, 12, 1)),
    tx(2000, false, 'Shopping', at(2026, 12, 1)),
    tx(1000, false, 'Groceries', at(2026, 12, 1)),
    tx(1000, false, 'Transport', at(2026, 12, 1)),
    tx(1000, false, 'Food', at(2026, 12, 2)),
  ];
  const result = shareCard(rows, 'month', at(2026, 12, 9));
  assert.ok(result);
  assert.equal(result.topCategories.length, SHARE_CARD_MAX_CATEGORIES);
  assert.deepEqual(
    result.topCategories.map((c) => c.category),
    ['Travel', 'Bills', 'Health', 'Food'],
  );
});

test('formatShareMoney: masks every paise under stealth, real grouped rupees otherwise', () => {
  assert.equal(formatShareMoney(37500, false), '₹375');
  assert.equal(formatShareMoney(100, false), '₹1');
  assert.equal(formatShareMoney(0, false), '₹0');
  assert.equal(formatShareMoney(37500, true), SHARE_CARD_STEALTH_MASK);
  assert.equal(formatShareMoney(0, true), SHARE_CARD_STEALTH_MASK);
  assert.equal(formatShareMoney(Number.NaN, true), SHARE_CARD_STEALTH_MASK);
  assert.equal(SHARE_CARD_STEALTH_MASK, '••••');
  assert.doesNotMatch(SHARE_CARD_STEALTH_MASK, /\d/);
});

test('stealth share card: spent, income and every category masked in text fallback', () => {
  const anchor = at(2026, 12, 9);
  const transactions = [
    tx(12000, false, 'Food', at(2026, 12, 5)),
    tx(8000, false, 'Food', at(2026, 12, 6)),
    tx(10000, false, 'Groceries', at(2026, 12, 7)),
    tx(5000, false, 'Transport', at(2026, 12, 8)),
    tx(50000, true, 'Salary', at(2026, 12, 1)),
  ];
  const real = shareCard(transactions, 'month', anchor);
  const hidden = shareCard(transactions, 'month', anchor, true);
  assert.ok(real);
  assert.ok(hidden);

  assert.equal(hidden.amountsNote, SHARE_CARD_HIDDEN_AMOUNTS_NOTE);
  assert.match(hidden.amountsNote, /hidden/i);
  assert.doesNotMatch(hidden.amountsNote, /real amounts|does not hide/i);
  assert.ok(hidden.shareText.includes(SHARE_CARD_HIDDEN_AMOUNTS_NOTE));
  assert.ok(!hidden.shareText.includes(SHARE_CARD_AMOUNTS_NOTE));
  assert.ok(hidden.shareText.includes(SHARE_CARD_PRIVACY_NOTE));

  // Counts and period metadata stay; every money figure is masked.
  assert.match(hidden.shareText, /Kharcha · December 2026/);
  assert.match(hidden.shareText, /Spent: •••• across 4 payments/);
  assert.match(hidden.shareText, /Income recorded: ••••/);
  assert.match(hidden.shareText, /Transactions: 5/);
  assert.match(hidden.shareText, /Food — •••• \(57%\)/);
  assert.match(hidden.shareText, /Groceries — •••• \(28%\)/);
  assert.match(hidden.shareText, /Transport — •••• \(14%\)/);

  assert.doesNotMatch(hidden.shareText, /₹/);
  for (const amount of ['350', '500', '200', '100', '50']) {
    assert.ok(!new RegExp(`₹${amount}(?![\\d.])`).test(hidden.shareText), `leaked amount ${amount}`);
  }
  for (const line of hidden.shareText.split('\n')) {
    if (/Spent:|Income recorded:|—/.test(line)) {
      assert.ok(line.includes(SHARE_CARD_STEALTH_MASK), `unmasked line: ${line}`);
    }
  }

  // Model stays structurally identical; only display text changes.
  assert.deepEqual(hidden.topCategories, real.topCategories);
  assert.equal(hidden.spentPaise, real.spentPaise);
  assert.equal(formatShareMoney(hidden.spentPaise, true), SHARE_CARD_STEALTH_MASK);
  assert.equal(formatShareMoney(hidden.incomePaise, true), SHARE_CARD_STEALTH_MASK);
  for (const row of hidden.topCategories) {
    assert.equal(formatShareMoney(row.spentPaise, true), SHARE_CARD_STEALTH_MASK);
  }
});

test('stealth false: default and explicit share keep real amounts and existing copy', () => {
  const anchor = at(2026, 12, 9);
  const transactions = [
    tx(12000, false, 'Food', at(2026, 12, 5)),
    tx(8000, false, 'Food', at(2026, 12, 6)),
    tx(10000, false, 'Groceries', at(2026, 12, 7)),
    tx(5000, false, 'Transport', at(2026, 12, 8)),
    tx(50000, true, 'Salary', at(2026, 12, 1)),
  ];
  const implicit = shareCard(transactions, 'month', anchor);
  const explicit = shareCard(transactions, 'month', anchor, false);
  assert.deepEqual(explicit, implicit);
  assert.equal(implicit.amountsNote, SHARE_CARD_AMOUNTS_NOTE);
  assert.match(implicit.shareText, /Spent: ₹350 across 4 payments/);
  assert.match(implicit.shareText, /Income recorded: ₹500/);
  assert.match(implicit.shareText, /Food — ₹200 \(57%\)/);
  assert.ok(!implicit.shareText.includes(SHARE_CARD_STEALTH_MASK));
});

test('pure: invalid anchor returns null; frozen input unchanged; no mutation', () => {
  assert.equal(shareCard([], 'month', Number.NaN), null);
  assert.equal(shareCard([], 'month', Number.POSITIVE_INFINITY), null);

  const rows = Object.freeze([
    Object.freeze(tx(1000, false, 'Food', at(2026, 12, 1))),
    Object.freeze(tx(2000, false, 'Food', at(2026, 12, 2))),
    Object.freeze(tx(3000, false, 'Food', at(2026, 12, 3))),
  ]);
  const snapshot = JSON.stringify(rows);
  const a = shareCard(rows, 'month', at(2026, 12, 9));
  const b = shareCard(rows, 'month', at(2026, 12, 9));
  assert.deepEqual(a, b);
  assert.notEqual(a, b);
  assert.equal(JSON.stringify(rows), snapshot);
});
