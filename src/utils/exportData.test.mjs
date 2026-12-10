import test from 'node:test';
import assert from 'node:assert/strict';
import {
  txToExportRow,
  buildExportCsv,
  buildExportJson,
  filterExportRange,
} from './exportData.ts';
import { parseTransactionsCsv } from './csvImport.ts';

// Local-time constructors keep date expectations timezone-independent.
const NOW = new Date(2026, 11, 15, 12, 0, 0).getTime(); // 15 Dec 2026, local noon
const DEC_1 = new Date(2026, 11, 1, 0, 0, 0).getTime();
const NOV_30_END = new Date(2026, 10, 30, 23, 59, 59).getTime();
const OCT_1 = new Date(2026, 9, 1, 0, 0, 0).getTime();
const SEP_30_END = new Date(2026, 8, 30, 23, 59, 59).getTime();
const DEC_31_END = new Date(2026, 11, 31, 23, 59, 59).getTime();
const JAN_1_2027 = new Date(2027, 0, 1, 0, 0, 0).getTime();

let nextId = 1;
const tx = (overrides = {}) => ({
  id: nextId++,
  amountPaise: 105,
  merchant: 'Corner Shop',
  category: 'Food',
  isIncome: false,
  timestampMs: DEC_1,
  bankName: 'HDFC',
  accountMask: '1234',
  note: 'lunch',
  isDeleted: false,
  ...overrides,
});

// ---- txToExportRow ----

test('txToExportRow: local dateIso, fields and expense sign', () => {
  const row = txToExportRow(tx({ timestampMs: new Date(2026, 11, 9, 13, 5, 7).getTime() }));
  assert.equal(row.dateIso, '2026-12-09T13:05:07');
  assert.equal(row.merchant, 'Corner Shop');
  assert.equal(row.category, 'Food');
  assert.equal(row.type, 'expense');
  assert.equal(row.amountRupees, '-1.05');
  assert.equal(row.bankName, 'HDFC');
  assert.equal(row.accountMask, '1234');
  assert.equal(row.note, 'lunch');
  assert.equal(row.deleted, 'no');
});

test('txToExportRow: null bank/account/note become empty strings', () => {
  const row = txToExportRow(tx({ bankName: null, accountMask: null, note: null }));
  assert.equal(row.bankName, '');
  assert.equal(row.accountMask, '');
  assert.equal(row.note, '');
});

test('txToExportRow: preserves paymentMethod and upiRef (null/absent -> empty)', () => {
  const row = txToExportRow(tx({ paymentMethod: 'UPI', upiRef: '123456789012' }));
  assert.equal(row.paymentMethod, 'UPI');
  assert.equal(row.upiRef, '123456789012');
  const bare = txToExportRow(tx({ paymentMethod: null, upiRef: null }));
  assert.equal(bare.paymentMethod, '');
  assert.equal(bare.upiRef, '');
  const absent = txToExportRow(tx({}));
  assert.equal(absent.paymentMethod, '');
  assert.equal(absent.upiRef, '');
});

test('txToExportRow: deleted flag is yes only when isDeleted', () => {
  assert.equal(txToExportRow(tx({ isDeleted: true })).deleted, 'yes');
  assert.equal(txToExportRow(tx({ isDeleted: false })).deleted, 'no');
});

// ---- amount formatting (exact 2dp paise -> rupees) ----

test('amountRupees: 0 -> 0.00 with no sign, 5p -> 0.05, 105p -> 1.05', () => {
  assert.equal(txToExportRow(tx({ amountPaise: 0 })).amountRupees, '0.00');
  assert.equal(txToExportRow(tx({ amountPaise: 5 })).amountRupees, '-0.05');
  assert.equal(txToExportRow(tx({ amountPaise: 105 })).amountRupees, '-1.05');
  assert.equal(txToExportRow(tx({ amountPaise: 100000 })).amountRupees, '-1000.00');
});

test('amountRupees: income is signed +, expense -, negative paise takes magnitude', () => {
  assert.equal(txToExportRow(tx({ amountPaise: 105, isIncome: true })).amountRupees, '+1.05');
  assert.equal(txToExportRow(tx({ amountPaise: 5, isIncome: true })).amountRupees, '+0.05');
  assert.equal(txToExportRow(tx({ amountPaise: -105 })).amountRupees, '-1.05');
  assert.equal(txToExportRow(tx({ amountPaise: 0, isIncome: true })).amountRupees, '0.00');
});

// ---- type labels ----

test('type: transfer via category Transfer, signed by isIncome', () => {
  const outRow = txToExportRow(tx({ category: 'Transfer', isIncome: false }));
  assert.equal(outRow.type, 'transfer');
  assert.equal(outRow.amountRupees, '-1.05');
  const inRow = txToExportRow(tx({ category: 'Transfer', isIncome: true }));
  assert.equal(inRow.type, 'transfer');
  assert.equal(inRow.amountRupees, '+1.05');
  assert.equal(txToExportRow(tx({ category: ' Transfer ', isIncome: true })).type, 'transfer');
  assert.equal(txToExportRow(tx({ category: 'Food', isIncome: true })).type, 'income');
});

test('type: transfer via paymentMethod TRANSFER even when category is Other', () => {
  const outRow = txToExportRow(tx({ category: 'Other', paymentMethod: 'TRANSFER', isIncome: false }));
  assert.equal(outRow.type, 'transfer');
  assert.equal(outRow.amountRupees, '-1.05');
  const inRow = txToExportRow(tx({ category: 'Other', paymentMethod: 'TRANSFER', isIncome: true }));
  assert.equal(inRow.type, 'transfer');
  assert.equal(inRow.amountRupees, '+1.05');
  assert.equal(txToExportRow(tx({ category: 'Food', paymentMethod: 'UPI' })).type, 'expense');
});

// ---- filterExportRange ----

test('filterExportRange this-month: calendar month boundaries', () => {
  const txs = [
    tx({ timestampMs: NOV_30_END }),
    tx({ timestampMs: DEC_1 }),
    tx({ timestampMs: NOW }),
    tx({ timestampMs: DEC_31_END }),
    tx({ timestampMs: JAN_1_2027 }),
  ];
  const kept = filterExportRange(txs, 'this-month', NOW);
  assert.deepEqual(kept.map((t) => t.timestampMs), [DEC_1, NOW, DEC_31_END]);
});

test('filterExportRange last-3-months: current month plus previous two', () => {
  const txs = [
    tx({ timestampMs: SEP_30_END }),
    tx({ timestampMs: OCT_1 }),
    tx({ timestampMs: NOV_30_END }),
    tx({ timestampMs: NOW }),
    tx({ timestampMs: JAN_1_2027 }),
  ];
  const kept = filterExportRange(txs, 'last-3-months', NOW);
  assert.deepEqual(kept.map((t) => t.timestampMs), [OCT_1, NOV_30_END, NOW]);
});

test('filterExportRange all: no date bounds, deleted excluded, sorted asc', () => {
  const a = tx({ timestampMs: NOW });
  const b = tx({ timestampMs: new Date(2020, 0, 1).getTime() });
  const gone = tx({ timestampMs: DEC_1, isDeleted: true });
  const kept = filterExportRange([a, gone, b], 'all', NOW);
  assert.deepEqual(kept.map((t) => t.id), [b.id, a.id]);
});

test('filterExportRange: deleted excluded in every range', () => {
  const txs = [tx({ isDeleted: true }), tx({})];
  for (const range of ['this-month', 'last-3-months', 'all']) {
    assert.equal(filterExportRange(txs, range, NOW).length, 1);
  }
});

// ---- buildExportCsv ----

test('buildExportCsv: header plus rows, rowCount matches', () => {
  const { csv, rowCount } = buildExportCsv([tx({}), tx({ merchant: 'Cafe' })], 'all', NOW);
  const lines = csv.split('\n');
  assert.equal(lines[0], 'id,date,merchant,category,type,amount_inr,bank_name,account_mask,note,deleted,payment_method,upi_ref');
  assert.equal(lines.length, 3);
  assert.equal(rowCount, 2);
});

test('buildExportCsv: round-trips through the Settings CSV importer (csvImport)', () => {
  const { csv } = buildExportCsv(
    [tx({ merchant: 'Corner Shop', amountPaise: 105, paymentMethod: 'UPI', upiRef: '123456789012' })],
    'all',
    NOW,
  );
  const { rows, errors } = parseTransactionsCsv(csv);
  assert.deepEqual(errors, []);
  assert.equal(rows.length, 1);
  assert.equal(rows[0].merchant, 'Corner Shop');
  assert.equal(rows[0].amountPaise, 105);
  assert.equal(rows[0].isIncome, false);
  assert.equal(rows[0].paymentMethod, 'UPI');
  assert.equal(rows[0].upiRef, '123456789012');
});

test('buildExportCsv: transfer direction round-trips through the CSV importer', () => {
  const incoming = tx({ category: 'Other', paymentMethod: 'TRANSFER', isIncome: true, merchant: 'Incoming Transfer' });
  const outgoing = tx({ category: 'Other', paymentMethod: 'TRANSFER', isIncome: false, merchant: 'Outgoing Transfer' });
  const { csv } = buildExportCsv([incoming, outgoing], 'all', NOW);
  assert.ok(csv.includes('transfer,+1.05'));
  assert.ok(csv.includes('transfer,-1.05'));
  const { rows, errors } = parseTransactionsCsv(csv);
  assert.deepEqual(errors, []);
  assert.equal(rows.length, 2);
  assert.equal(rows[0].isIncome, true);
  assert.equal(rows[1].isIncome, false);
  // Re-exporting the imported rows keeps each transfer's sign.
  const reCsv = buildExportCsv(
    rows.map((r, i) => ({ ...r, id: i + 1, timestampMs: DEC_1 })),
    'all',
    NOW,
  ).csv;
  assert.ok(reCsv.includes('transfer,+1.05'));
  assert.ok(reCsv.includes('transfer,-1.05'));
});

test('buildExportCsv: RFC4180 quoting for comma, quote and newline', () => {
  const tricky = tx({ merchant: 'ACME, Inc. "Best"\nSecond line', note: 'a,b' });
  const { csv, rowCount } = buildExportCsv([tricky, tx({ merchant: 'Plain' })], 'all', NOW);
  assert.equal(rowCount, 2);
  assert.ok(csv.includes('"ACME, Inc. ""Best""\nSecond line"'));
  assert.ok(csv.includes('"a,b"'));
  assert.ok(csv.includes(',Plain,'));
});

test('buildExportCsv: formula guard prefixes dangerous text cells (merchant/category/bank_name/account_mask/note/payment_method/upi_ref)', () => {
  const evil = tx({
    merchant: '=2+5',
    category: '+Food',
    bankName: '@Bank',
    accountMask: '=1+1',
    note: '-note',
    paymentMethod: '=UPI',
    upiRef: '@ref',
    amountPaise: 105,
    isIncome: false,
  });
  const { csv } = buildExportCsv([evil], 'all', NOW);
  const cells = csv.split('\n')[1].split(',');
  assert.equal(cells[2], "'=2+5"); // merchant
  assert.equal(cells[3], "'+Food"); // category
  assert.equal(cells[6], "'@Bank"); // bank_name
  assert.equal(cells[7], "'=1+1"); // account_mask
  assert.equal(cells[8], "'-note"); // note
  assert.equal(cells[10], "'=UPI"); // payment_method
  assert.equal(cells[11], "'@ref"); // upi_ref
  // Amount cells are EXEMPT: a negative expense amount keeps its leading '-'
  // with no apostrophe prefix (numeric formatting, not a formula).
  assert.equal(cells[5], '-1.05');
});

test('buildExportCsv: formula guard covers leading-space and tab starts', () => {
  const spaced = tx({ merchant: '  =2+5' });
  const tabbed = tx({ merchant: '\t=2+5' });
  const { csv } = buildExportCsv([spaced, tabbed], 'all', NOW);
  const lines = csv.split('\n');
  assert.equal(lines[1].split(',')[2], "'  =2+5");
  assert.equal(lines[2].split(',')[2], "'\t=2+5");
});

test('buildExportCsv: formula guard applies before RFC4180 quoting', () => {
  const { csv } = buildExportCsv([tx({ merchant: '=a,b' })], 'all', NOW);
  assert.ok(csv.includes("\"'=a,b\""));
});

test('buildExportCsv: income amount keeps leading + (amounts exempt from guard)', () => {
  const { csv } = buildExportCsv([tx({ isIncome: true, amountPaise: 105, merchant: 'Salary' })], 'all', NOW);
  const cells = csv.split('\n')[1].split(',');
  assert.equal(cells[5], '+1.05');
  assert.equal(cells[2], 'Salary');
});

test('buildExportJson: formula-like text is NOT prefixed (guard is CSV-only)', () => {
  const { json } = buildExportJson([tx({ merchant: '=2+5', note: '@x' })], 'all', NOW);
  const parsed = JSON.parse(json);
  assert.equal(parsed.transactions[0].merchant, '=2+5');
  assert.equal(parsed.transactions[0].note, '@x');
});

test('buildExportCsv: deleted rows never exported', () => {
  const { csv, rowCount } = buildExportCsv(
    [tx({ merchant: 'Kept' }), tx({ merchant: 'Gone', isDeleted: true })],
    'all',
    NOW,
  );
  assert.equal(rowCount, 1);
  assert.ok(csv.includes('Kept'));
  assert.ok(!csv.includes('Gone'));
});

test('buildExportCsv: empty input -> header only, rowCount 0', () => {
  const { csv, rowCount } = buildExportCsv([], 'all', NOW);
  assert.equal(csv, 'id,date,merchant,category,type,amount_inr,bank_name,account_mask,note,deleted,payment_method,upi_ref');
  assert.equal(rowCount, 0);
});

test('buildExportCsv: range filter applied (this-month excludes November)', () => {
  const { rowCount } = buildExportCsv(
    [tx({ timestampMs: NOV_30_END }), tx({ timestampMs: DEC_1 })],
    'this-month',
    NOW,
  );
  assert.equal(rowCount, 1);
});

// ---- buildExportJson ----

test('buildExportJson: parses back, range and exportedAtMs recorded, rowCount matches', () => {
  const txs = [tx({ amountPaise: 250, isIncome: true }), tx({ merchant: 'Later', timestampMs: NOW })];
  const { json, rowCount } = buildExportJson(txs, 'last-3-months', NOW);
  const parsed = JSON.parse(json);
  assert.equal(parsed.range, 'last-3-months');
  assert.equal(parsed.exportedAtMs, NOW);
  assert.equal(parsed.transactions.length, 2);
  assert.equal(rowCount, 2);
  assert.equal(parsed.transactions[0].amountRupees, '+2.50');
  assert.equal(parsed.transactions[0].type, 'income');
  // Stable key order: exportedAtMs, range, transactions.
  assert.deepEqual(Object.keys(parsed), ['exportedAtMs', 'range', 'transactions']);
});

test('buildExportJson: preserves paymentMethod and upiRef', () => {
  const { json } = buildExportJson(
    [tx({ paymentMethod: 'UPI', upiRef: '123456789012' }), tx({})],
    'all',
    NOW,
  );
  const parsed = JSON.parse(json);
  assert.equal(parsed.transactions[0].paymentMethod, 'UPI');
  assert.equal(parsed.transactions[0].upiRef, '123456789012');
  assert.equal(parsed.transactions[1].paymentMethod, '');
  assert.equal(parsed.transactions[1].upiRef, '');
});

test('buildExportJson: deleted excluded and empty -> empty transactions', () => {
  const gone = buildExportJson([tx({ isDeleted: true })], 'all', NOW);
  assert.equal(gone.rowCount, 0);
  assert.deepEqual(JSON.parse(gone.json).transactions, []);
});
