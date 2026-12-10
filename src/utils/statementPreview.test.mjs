import test from 'node:test';
import assert from 'node:assert/strict';
import {
  parseStatementDateMs,
  extractStatementReference,
  buildStatementPreview,
} from './statementPreview.ts';

// ---------- parseStatementDateMs ----------

const JAN5 = new Date(2026, 0, 5).getTime();

test('parseStatementDateMs: slash dates are DMY (05/01/2026 is 5 Jan, 13/01 valid, 01/13 invalid)', () => {
  assert.equal(parseStatementDateMs('05/01/2026'), JAN5);
  assert.equal(parseStatementDateMs('13/01/2026'), new Date(2026, 0, 13).getTime());
  assert.equal(parseStatementDateMs('01/13/2026'), null);
});

test('parseStatementDateMs: dash and dot DMY separators parse identically', () => {
  assert.equal(parseStatementDateMs('05-01-2026'), JAN5);
  assert.equal(parseStatementDateMs('05.01.2026'), JAN5);
  assert.equal(parseStatementDateMs('5/1/2026'), JAN5);
});

test('parseStatementDateMs: YYYY-MM-DD parses', () => {
  assert.equal(parseStatementDateMs('2026-01-05'), JAN5);
  assert.equal(parseStatementDateMs('2026-02-31'), null);
});

test('parseStatementDateMs: DD MMM YYYY with English month names, case-insensitive', () => {
  assert.equal(parseStatementDateMs('05 Jan 2026'), JAN5);
  assert.equal(parseStatementDateMs('5 jan 2026'), JAN5);
  assert.equal(parseStatementDateMs('05 JANUARY 2026'), JAN5);
  assert.equal(parseStatementDateMs('05-Jan-2026'), JAN5);
  assert.equal(parseStatementDateMs('05 Foo 2026'), null);
});

test('parseStatementDateMs: two-digit year always maps to 2000+YY', () => {
  assert.equal(parseStatementDateMs('05/01/26'), JAN5);
  assert.equal(parseStatementDateMs('05/01/00'), new Date(2000, 0, 5).getTime());
  assert.equal(parseStatementDateMs('05/01/99'), new Date(2099, 0, 5).getTime());
  assert.equal(parseStatementDateMs('05 Jan 26'), JAN5);
});

test('parseStatementDateMs: real calendar dates only (31/02 null, leap day honoured)', () => {
  assert.equal(parseStatementDateMs('31/02/2026'), null);
  assert.equal(parseStatementDateMs('29/02/2026'), null);
  assert.equal(parseStatementDateMs('29/02/2024'), new Date(2024, 1, 29).getTime());
  assert.equal(parseStatementDateMs('31/04/2026'), null);
});

test('parseStatementDateMs: result is local day-start; surrounding spaces tolerated', () => {
  const ms = parseStatementDateMs(' 05/01/2026 ');
  assert.equal(ms, JAN5);
  const d = new Date(ms);
  assert.equal(d.getHours(), 0);
  assert.equal(d.getMinutes(), 0);
  assert.equal(d.getSeconds(), 0);
});

test('parseStatementDateMs: garbage and unsupported shapes -> null', () => {
  assert.equal(parseStatementDateMs(''), null);
  assert.equal(parseStatementDateMs('garbage'), null);
  assert.equal(parseStatementDateMs('Jan 05 2026'), null);
  assert.equal(parseStatementDateMs('00/01/2026'), null);
  assert.equal(parseStatementDateMs('32/01/2026'), null);
  assert.equal(parseStatementDateMs('2026-13-01'), null);
});

// ---------- extractStatementReference ----------

test('extractStatementReference: labelled UTR token is captured', () => {
  assert.equal(extractStatementReference('Payment UTR: 312345678901 done'), '312345678901');
  assert.equal(extractStatementReference('UTR123456789012'), '123456789012');
});

test('extractStatementReference: Ref No. and UPI ref styles are captured', () => {
  assert.equal(extractStatementReference('Transfer Ref No. ABC12345XYZ ok'), 'ABC12345XYZ');
  assert.equal(extractStatementReference('UPI-REF#XYZ98765ABC'), 'XYZ98765ABC');
});

test('extractStatementReference: standalone 12+ char token is the fallback', () => {
  assert.equal(extractStatementReference('Paid merchant 123456789012 thanks'), '123456789012');
});

test('extractStatementReference: no usable token -> null', () => {
  assert.equal(extractStatementReference('Coffee at the corner cafe'), null);
  assert.equal(extractStatementReference('short token ABC123 here'), null);
  assert.equal(extractStatementReference('UTR: ABC12 too short'), null);
});

// ---------- buildStatementPreview ----------

function row(over = {}) {
  return {
    rowIndex: 0,
    dateRaw: '05/01/2026',
    description: 'Cafe',
    debitPaise: null,
    creditPaise: null,
    signedPaise: -50000,
    balancePaise: null,
    ...over,
  };
}

function parsed(rows) {
  return {
    rows,
    rejected: [],
    header: { dateCol: 0, descriptionCol: 1, debitCol: null, creditCol: null, balanceCol: null, signedAmountCol: 0 },
    totalDataRows: rows.length,
  };
}

function existingTx(over = {}) {
  return {
    id: 1,
    amountPaise: 50000,
    isIncome: false,
    category: 'Food',
    merchant: 'Cafe',
    note: null,
    timestampMs: new Date(2026, 0, 5, 9, 30).getTime(),
    isDeleted: false,
    ...over,
  };
}

const OPTS = { bankName: 'Test Bank', accountMask: '1234', nowMs: new Date(2026, 0, 10).getTime() };

test('buildStatementPreview: unmatched valid row is new with a full draft', () => {
  const p = buildStatementPreview(parsed([row()]), [], OPTS);
  assert.equal(p.entries.length, 1);
  assert.equal(p.entries[0].verdict, 'new');
  assert.equal(p.entries[0].reason, null);
  assert.equal(p.entries[0].dateMs, JAN5);
  assert.deepEqual(p.entries[0].draft, {
    merchant: 'Cafe',
    amountPaise: 50000,
    isIncome: false,
    category: 'Other',
    bankName: 'Test Bank',
    accountMask: '1234',
    timestampMs: JAN5,
    note: null,
  });
  assert.equal(p.newCount, 1);
  assert.equal(p.duplicateCount, 0);
  assert.equal(p.rejectedCount, 0);
});

test('buildStatementPreview: signed amount derives from debit/credit columns when signedPaise is null', () => {
  const debitOnly = buildStatementPreview(
    parsed([row({ signedPaise: null, debitPaise: 50000 })]),
    [],
    OPTS,
  );
  assert.equal(debitOnly.entries[0].draft.isIncome, false);
  assert.equal(debitOnly.entries[0].draft.amountPaise, 50000);

  const creditOnly = buildStatementPreview(
    parsed([row({ signedPaise: null, creditPaise: 70000 })]),
    [],
    OPTS,
  );
  assert.equal(creditOnly.entries[0].draft.isIncome, true);
  assert.equal(creditOnly.entries[0].draft.amountPaise, 70000);

  const both = buildStatementPreview(
    parsed([row({ signedPaise: null, creditPaise: 70000, debitPaise: 20000 })]),
    [],
    OPTS,
  );
  assert.equal(both.entries[0].draft.isIncome, true);
  assert.equal(both.entries[0].draft.amountPaise, 50000);
});

test('buildStatementPreview: positive signedPaise is income, negative is expense', () => {
  const inc = buildStatementPreview(parsed([row({ signedPaise: 25000 })]), [], OPTS);
  assert.equal(inc.entries[0].draft.isIncome, true);
  assert.equal(inc.entries[0].draft.amountPaise, 25000);
});

test('buildStatementPreview: zero amount rejected with zero-amount reason', () => {
  const p = buildStatementPreview(parsed([row({ signedPaise: 0 })]), [], OPTS);
  assert.equal(p.entries[0].verdict, 'rejected');
  assert.equal(p.entries[0].reason, 'zero-amount');
  assert.equal(p.entries[0].draft, null);
  assert.equal(p.entries[0].dateMs, JAN5);
  assert.equal(p.rejectedCount, 1);
});

test('buildStatementPreview: debit and credit netting to zero is zero-amount', () => {
  const p = buildStatementPreview(
    parsed([row({ signedPaise: null, debitPaise: 5000, creditPaise: 5000 })]),
    [],
    OPTS,
  );
  assert.equal(p.entries[0].reason, 'zero-amount');
});

test('buildStatementPreview: all amount cells null rejected with no-amount reason', () => {
  const p = buildStatementPreview(
    parsed([row({ signedPaise: null, debitPaise: null, creditPaise: null })]),
    [],
    OPTS,
  );
  assert.equal(p.entries[0].verdict, 'rejected');
  assert.equal(p.entries[0].reason, 'no-amount');
  assert.equal(p.entries[0].draft, null);
});

test('buildStatementPreview: unparseable date rejected with bad-date-format, checked before amount', () => {
  const p = buildStatementPreview(
    parsed([row({ dateRaw: 'not-a-date', signedPaise: null })]),
    [],
    OPTS,
  );
  assert.equal(p.entries[0].verdict, 'rejected');
  assert.equal(p.entries[0].reason, 'bad-date-format');
  assert.equal(p.entries[0].dateMs, null);
  assert.equal(p.entries[0].draft, null);
});

test('buildStatementPreview: merchant is trimmed and capped at 80 chars; reference lands in note', () => {
  const long = `  ${'A'.repeat(100)} UTR: 312345678901  `;
  const p = buildStatementPreview(parsed([row({ description: long })]), [], OPTS);
  assert.equal(p.entries[0].draft.merchant.length, 80);
  assert.equal(p.entries[0].draft.note, '312345678901');
});

test('buildStatementPreview: rowIndex values are preserved from parsed rows', () => {
  const p = buildStatementPreview(
    parsed([row({ rowIndex: 7 }), row({ rowIndex: 9, description: 'Other' })]),
    [],
    OPTS,
  );
  assert.equal(p.entries[0].rowIndex, 7);
  assert.equal(p.entries[1].rowIndex, 9);
});

test('buildStatementPreview: hash duplicate verdict when existing tx matches day+amount+merchant', () => {
  const p = buildStatementPreview(parsed([row()]), [existingTx()], OPTS);
  assert.equal(p.entries[0].verdict, 'duplicate-hash');
  assert.equal(p.entries[0].reason, null);
  assert.equal(p.duplicateCount, 1);
});

test('buildStatementPreview: amount-date duplicate when merchant differs', () => {
  const p = buildStatementPreview(parsed([row()]), [existingTx({ merchant: 'Different' })], OPTS);
  assert.equal(p.entries[0].verdict, 'duplicate-amount-date');
});

test('buildStatementPreview: reference duplicate within 3 days via description reference', () => {
  const rows = [row({ dateRaw: '08/01/2026', description: 'Shop UTR: 312345678901' })];
  const txs = [existingTx({ merchant: 'Shop', note: 'UTR 312345678901' })];
  const p = buildStatementPreview(parsed(rows), txs, OPTS);
  assert.equal(p.entries[0].verdict, 'duplicate-reference');
});

test('buildStatementPreview: two identical rows cannot both claim one existing tx', () => {
  const p = buildStatementPreview(parsed([row(), row({ rowIndex: 1 })]), [existingTx()], OPTS);
  assert.equal(p.entries[0].verdict, 'duplicate-hash');
  assert.equal(p.entries[1].verdict, 'new');
  assert.equal(p.duplicateCount, 1);
  assert.equal(p.newCount, 1);
});

test('buildStatementPreview: deleted existing tx does not block re-import', () => {
  const p = buildStatementPreview(parsed([row()]), [existingTx({ isDeleted: true })], OPTS);
  assert.equal(p.entries[0].verdict, 'new');
});

test('buildStatementPreview: direction mismatch (expense row vs income tx) is new', () => {
  const p = buildStatementPreview(parsed([row()]), [existingTx({ isIncome: true })], OPTS);
  assert.equal(p.entries[0].verdict, 'new');
});

test('buildStatementPreview: counts sum to row count and per-verdict counts agree', () => {
  const rows = [
    row({ rowIndex: 0 }),
    row({ rowIndex: 1, description: 'Brand New', signedPaise: -1111 }),
    row({ rowIndex: 2, dateRaw: 'bad' }),
    row({ rowIndex: 3, signedPaise: 0 }),
  ];
  const p = buildStatementPreview(parsed(rows), [existingTx()], OPTS);
  const sum = Object.values(p.counts).reduce((a, b) => a + b, 0);
  assert.equal(sum, rows.length);
  assert.equal(p.entries.length, rows.length);
  assert.equal(p.counts.new, 1);
  assert.equal(p.counts['duplicate-hash'], 1);
  assert.equal(p.counts.rejected, 2);
  assert.equal(p.newCount, p.counts.new);
  assert.equal(p.duplicateCount, rows.length - p.counts.new - p.counts.rejected);
  assert.equal(p.rejectedCount, p.counts.rejected);
});

test('buildStatementPreview: bankName and accountMask propagate from opts', () => {
  const p = buildStatementPreview(
    parsed([row()]),
    [],
    { bankName: null, accountMask: null, nowMs: OPTS.nowMs },
  );
  assert.equal(p.entries[0].draft.bankName, null);
  assert.equal(p.entries[0].draft.accountMask, null);
});

test('buildStatementPreview: frozen inputs are not mutated', () => {
  const input = parsed([row()]);
  Object.freeze(input);
  Object.freeze(input.rows);
  Object.freeze(input.rows[0]);
  const txs = Object.freeze([Object.freeze(existingTx())]);
  const opts = Object.freeze({ ...OPTS });
  const p = buildStatementPreview(input, txs, opts);
  assert.equal(p.entries[0].verdict, 'duplicate-hash');
});
