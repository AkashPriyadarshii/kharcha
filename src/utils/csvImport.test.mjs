import test from 'node:test';
import assert from 'node:assert/strict';
import { formatCsvErrorReport, MAX_CSV_CHARS, parseTransactionsCsv } from './csvImport.ts';

test('parseTransactionsCsv: parses exported CSV format with quoted cells and escaped quotes', () => {
  const csv = [
    'id,date,merchant,category,type,amount_inr,payment_method,upi_ref,note',
    'tx1,2026-12-01T10:00:00.000Z,"Swiggy, Inc.",Food,debit,249.50,UPI,123,"Lunch ""special"""',
    'tx2,2026-12-02T12:30:00.000Z,Employer,Income,income,50000.00,Bank,,Salary',
  ].join('\n');

  const { rows, errors } = parseTransactionsCsv(csv);
  assert.equal(errors.length, 0);
  assert.equal(rows.length, 2);

  assert.equal(rows[0].merchant, 'Swiggy, Inc.');
  assert.equal(rows[0].category, 'Food');
  assert.equal(rows[0].amountPaise, 24950);
  assert.equal(rows[0].isIncome, false);
  assert.equal(rows[0].note, 'Lunch "special"');
  assert.equal(rows[0].timestampMs, Date.parse('2026-12-01T10:00:00.000Z'));
  assert.equal(rows[0].paymentMethod, 'UPI');
  assert.equal(rows[0].upiRef, '123');

  assert.equal(rows[1].merchant, 'Employer');
  assert.equal(rows[1].amountPaise, 5000000);
  assert.equal(rows[1].isIncome, true);
});

test('parseTransactionsCsv: supports amount_paise header and CRLF line endings', () => {
  const csv = 'merchant,category,amount_paise\r\nChai Point,Food,3500\r\nUber,,18900\r\n';
  const { rows, errors } = parseTransactionsCsv(csv);
  assert.equal(errors.length, 0);
  assert.equal(rows.length, 2);
  assert.equal(rows[0].amountPaise, 3500);
  assert.equal(rows[1].category, 'Other');
  assert.equal(rows[1].amountPaise, 18900);
});

test('parseTransactionsCsv: collects row errors for invalid amount or missing merchant', () => {
  const csv = [
    'merchant,category,amount_inr',
    ',Food,100',
    'Zomato,Food,0',
    'Zepto,Groceries,abc',
    'Valid Shop,Shopping,120.00',
  ].join('\n');

  const { rows, errors } = parseTransactionsCsv(csv);
  assert.equal(rows.length, 1);
  assert.equal(rows[0].merchant, 'Valid Shop');
  assert.equal(rows[0].amountPaise, 12000);
  assert.equal(errors.length, 3);
  assert.equal(errors[0].line, 2);
  assert.equal(errors[1].line, 3);
  assert.equal(errors[2].line, 4);
});

test('parseTransactionsCsv: returns empty rows and errors for blank input', () => {
  const { rows, errors } = parseTransactionsCsv('   \n  ');
  assert.deepEqual(rows, []);
  assert.deepEqual(errors, []);
});

test('parseTransactionsCsv: parses DD/MM/YYYY and YYYY-MM-DD dates, negative amounts, and strips formula prefix', () => {
  const csv = [
    'date,merchant,category,type,amount_inr,payment_method,upi_ref,note',
    "25/12/2026,'=Swiggy,Food,credit,-249.50,UPI,998877665544,'+cmd",
    '2026-12-05,Bookstore,Shopping,,-150,CARD,,',
    '31/02/2026,InvalidDate,Other,,100,,,',
  ].join('\n');

  const { rows, errors } = parseTransactionsCsv(csv);
  assert.equal(errors.length, 0);
  assert.equal(rows.length, 3);

  assert.equal(rows[0].timestampMs, new Date(2026, 11, 25).getTime());
  assert.equal(rows[0].merchant, '=Swiggy');
  assert.equal(rows[0].note, '+cmd');
  assert.equal(rows[0].amountPaise, 24950);
  assert.equal(rows[0].isIncome, false);
  assert.equal(rows[0].paymentMethod, 'UPI');
  assert.equal(rows[0].upiRef, '998877665544');

  assert.equal(rows[1].timestampMs, new Date(2026, 11, 5).getTime());
  assert.equal(rows[1].amountPaise, 15000);
  assert.equal(rows[1].isIncome, false);

  assert.equal(rows[2].timestampMs, undefined);
});

test('parseTransactionsCsv: reports unclosed quote error and enforces MAX_CSV_CHARS cap', () => {
  const unclosed = 'merchant,amount_inr\n"Swiggy,100\n';
  const unclosedRes = parseTransactionsCsv(unclosed);
  assert.equal(unclosedRes.rows.length, 0);
  assert.ok(unclosedRes.errors.length >= 1);
  assert.match(unclosedRes.errors[0].message, /unclosed/i);

  const oversized = 'merchant,amount_inr\n' + 'a'.repeat(MAX_CSV_CHARS + 10);
  const capRes = parseTransactionsCsv(oversized);
  assert.equal(capRes.rows.length, 0);
  assert.equal(capRes.errors.length, 1);
  assert.match(capRes.errors[0].message, /size|limit|exceed/i);
});

test('parseTransactionsCsv: error lines are physical lines after a multi-line quoted row', () => {
  const csv = [
    'merchant,category,amount_inr',
    '"Multi',
    'Line Merchant",Food,100',
    'BadRow,Food,notanumber',
    ',Food,100',
  ].join('\n');

  const { rows, errors } = parseTransactionsCsv(csv);
  assert.equal(rows.length, 1);
  assert.equal(rows[0].merchant, 'Multi\nLine Merchant');
  assert.deepEqual(errors.map((e) => e.line), [4, 5]);

  const report = formatCsvErrorReport(errors, csv);
  assert.match(report, /Line 4: Invalid amount "notanumber"\./);
  assert.match(report, /Source: BadRow,Food,notanumber/);
  assert.match(report, /Line 5: Missing merchant\./);
  assert.match(report, /Source: ,Food,100/);
});

test('parseTransactionsCsv: invalid multi-line quoted row reports its starting physical line', () => {
  const csv = [
    'merchant,category,amount_inr',
    '"Good',
    'One",Food,100',
    '"Bad',
    'Two",Food,xyz',
  ].join('\n');

  const { rows, errors } = parseTransactionsCsv(csv);
  assert.equal(rows.length, 1);
  assert.equal(errors.length, 1);
  assert.equal(errors[0].line, 4);

  const report = formatCsvErrorReport(errors, csv);
  assert.match(report, /Line 4: Invalid amount "xyz"\./);
  assert.match(report, /Source: "Bad/);
});

test('parseTransactionsCsv: CRLF and bare-CR inside quotes advance physical line numbers once', () => {
  const crlfCsv =
    'merchant,category,amount_inr\r\n"Multi\r\nLine Merchant",Food,100\r\nBadRow,Food,notanumber\r\n';
  const crlfRes = parseTransactionsCsv(crlfCsv);
  assert.equal(crlfRes.rows.length, 1);
  assert.deepEqual(crlfRes.errors.map((e) => e.line), [4]);
  assert.match(formatCsvErrorReport(crlfRes.errors, crlfCsv), /Source: BadRow,Food,notanumber/);

  const crCsv = 'merchant,category,amount_inr\n"Multi\rLine Merchant",Food,100\nBadRow,Food,notanumber\n';
  const crRes = parseTransactionsCsv(crCsv);
  assert.equal(crRes.rows.length, 1);
  assert.deepEqual(crRes.errors.map((e) => e.line), [4]);
});

test('formatCsvErrorReport returns 0 errors for an empty error list', () => {
  assert.equal(formatCsvErrorReport([], 'merchant,amount_inr\nShop,100'), '0 errors');
});

test('formatCsvErrorReport exposes line numbers, messages, counts, and rejected source lines', () => {
  const errors = [
    { line: 2, message: 'Missing merchant.' },
    { line: 4, message: 'Invalid amount "abc".' },
  ];
  const source = ['merchant,amount_inr', ',100', 'Valid,50', 'X,abc'].join('\n');
  const report = formatCsvErrorReport(errors, source);
  assert.match(report, /2 errors/);
  assert.match(report, /Line 2: Missing merchant\./);
  assert.match(report, /Line 4: Invalid amount "abc"\./);
  assert.match(report, /Source: ,100/);
  assert.match(report, /Source: X,abc/);
});
