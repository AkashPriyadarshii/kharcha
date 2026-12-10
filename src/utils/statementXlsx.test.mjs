import test from 'node:test';
import assert from 'node:assert/strict';
import * as XLSX from 'xlsx';
import { xlsxArrayBufferToCsvText } from './statementXlsx.ts';
import { parseStatementCsv } from './statementTable.ts';

function buildXlsx(sheets) {
  const wb = XLSX.utils.book_new();
  for (const [name, aoa] of sheets) {
    XLSX.utils.book_append_sheet(wb, XLSX.utils.aoa_to_sheet(aoa), name);
  }
  return XLSX.write(wb, { type: 'array', bookType: 'xlsx' });
}

test('xlsx round-trips through parseStatementCsv identical to its CSV twin', () => {
  const aoa = [
    ['Date', 'Description', 'Debit', 'Credit', 'Balance'],
    ['01/02/2026', 'Tea, coffee, cake', '1,234.50', '', '9,876.50'],
    ['02/02/2026', 'Say "hi" shop', '', '2,50,000.00', '2,59,876.50'],
    ['03/02/2026', 'Numeric cell', 250.5, '', '2,59,626.00'],
  ];
  const csvTwin = [
    'Date,Description,Debit,Credit,Balance',
    '01/02/2026,"Tea, coffee, cake","1,234.50",,"9,876.50"',
    '02/02/2026,"Say ""hi"" shop",,"2,50,000.00","2,59,876.50"',
    '03/02/2026,Numeric cell,250.5,,"2,59,626.00"',
  ].join('\n');

  const buf = buildXlsx([['Statement', aoa]]);
  for (const input of [buf, new Uint8Array(buf)]) {
    const result = xlsxArrayBufferToCsvText(input);
    assert.equal(result.error, undefined);
    assert.equal(result.sheetName, 'Statement');
    // sheet_to_csv quoting surfaces here: comma fields arrive quoted.
    assert.match(result.csvText, /"Tea, coffee, cake"/);
    assert.match(result.csvText, /"1,234\.50"/);
    assert.deepEqual(parseStatementCsv(result.csvText), parseStatementCsv(csvTwin));
  }

  const parsed = parseStatementCsv(xlsxArrayBufferToCsvText(buf).csvText);
  assert.equal(parsed.rows[0].description, 'Tea, coffee, cake');
  assert.equal(parsed.rows[0].debitPaise, 123450);
  assert.equal(parsed.rows[0].balancePaise, 987650);
  assert.equal(parsed.rows[1].description, 'Say "hi" shop');
  assert.equal(parsed.rows[1].creditPaise, 25000000);
  assert.deepEqual(parsed.rows.map((r) => r.signedPaise), [-123450, 25000000, -25050]);
});

const STATEMENT_AOA = [
  ['Date', 'Description', 'Debit', 'Credit', 'Balance'],
  ['01/02/2026', 'Tea shop', '10.00', '', '90.00'],
];
const COVER_AOA = [
  ['Welcome'],
  ['This workbook contains a statement on the next sheet'],
  ['Exported on 01/02/2026'],
];

test('cover sheet first: first MAPPABLE sheet is chosen, cover skipped', () => {
  const buf = buildXlsx([
    ['Cover', COVER_AOA],
    ['Statement', STATEMENT_AOA],
  ]);
  const result = xlsxArrayBufferToCsvText(buf);
  assert.equal(result.error, undefined);
  assert.equal(result.sheetName, 'Statement');
  const parsed = parseStatementCsv(result.csvText);
  assert.notEqual(parsed.header, null);
  assert.deepEqual(parsed.rows.map((r) => r.description), ['Tea shop']);
});

test('blank first sheet: skipped, statement sheet chosen', () => {
  const buf = buildXlsx([
    ['Empty', []],
    ['Statement', STATEMENT_AOA],
  ]);
  const result = xlsxArrayBufferToCsvText(buf);
  assert.equal(result.error, undefined);
  assert.equal(result.sheetName, 'Statement');
  const parsed = parseStatementCsv(result.csvText);
  assert.deepEqual(parsed.rows.map((r) => r.description), ['Tea shop']);
});

test('cover-only workbook -> no-sheet error (no mappable sheet)', () => {
  const buf = buildXlsx([['Cover', COVER_AOA]]);
  assert.deepEqual(xlsxArrayBufferToCsvText(buf), { error: 'no-sheet' });
});

test('multi-sheet workbook converts the first mappable sheet only', () => {
  const buf = buildXlsx([
    ['First', [['Date', 'Description', 'Debit'], ['01/02/2026', 'From first', '10.00']]],
    ['Second', [['Date', 'Description', 'Debit'], ['02/02/2026', 'From second', '99.00']]],
  ]);
  const result = xlsxArrayBufferToCsvText(buf);
  assert.equal(result.sheetName, 'First');
  const parsed = parseStatementCsv(result.csvText);
  assert.deepEqual(parsed.rows.map((r) => r.description), ['From first']);
  assert.equal(parsed.rows[0].debitPaise, 1000);
});

test('numeric Excel dates formatted m/d/yy normalize to yyyy-mm-dd (Feb 1 and Feb 13)', () => {
  // Numeric date cells (serial + m/d/yy format), as a US-locale Excel
  // export writes them. Without normalization sheet_to_csv emits
  // "2/1/26" / "2/13/26" (MDY), which the DMY parser swaps or rejects.
  const serial = (y, m, d) => Date.UTC(y, m - 1, d) / 86400000 + 25569;
  const ws = XLSX.utils.aoa_to_sheet([
    ['Date', 'Description', 'Debit'],
    ['x', 'Feb one', 1000],
    ['y', 'Feb thirteen', 2000],
  ]);
  ws['A2'] = { t: 'n', v: serial(2026, 2, 1), z: 'm/d/yy' };
  ws['A3'] = { t: 'n', v: serial(2026, 2, 13), z: 'm/d/yy' };
  const wb = XLSX.utils.book_new();
  XLSX.utils.book_append_sheet(wb, ws, 'Statement');
  const buf = XLSX.write(wb, { type: 'array', bookType: 'xlsx' });

  const result = xlsxArrayBufferToCsvText(buf);
  assert.equal(result.error, undefined);
  assert.match(result.csvText, /2026-02-01/);
  assert.match(result.csvText, /2026-02-13/);
  const parsed = parseStatementCsv(result.csvText);
  assert.deepEqual(parsed.rows.map((r) => r.dateRaw), ['2026-02-01', '2026-02-13']);
  assert.deepEqual(parsed.rows.map((r) => r.description), ['Feb one', 'Feb thirteen']);
});

test('empty workbook -> no-sheet error, no throw', () => {
  // A workbook whose only sheet has no rows (SheetJS cannot write a
  // zero-sheet workbook, so a blank sheet is the empty-workbook fixture).
  const blankSheet = buildXlsx([['Empty', []]]);
  assert.deepEqual(xlsxArrayBufferToCsvText(blankSheet), { error: 'no-sheet' });
  assert.deepEqual(xlsxArrayBufferToCsvText(new ArrayBuffer(0)), { error: 'no-sheet' });
});

test('garbage bytes -> unreadable error, no throw', () => {
  // Truncated ZIP signature: SheetJS throws where a real XLSX parse starts.
  const garbage = new Uint8Array([0x50, 0x4b, 0x03, 0x04, 0xff, 0x00, 0x42, 0x13, 0x37]);
  let result;
  assert.doesNotThrow(() => {
    result = xlsxArrayBufferToCsvText(garbage);
  });
  assert.deepEqual(result, { error: 'unreadable' });
});
