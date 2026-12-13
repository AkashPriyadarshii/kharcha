import test from 'node:test';
import assert from 'node:assert/strict';
import * as XLSX from 'xlsx';
import {
  assignColumnToRole,
  candidatesFromCsvSheets,
  defaultSheetCandidate,
  initialColumnDraft,
  isSheetManuallyMappable,
  listXlsxSheetCandidates,
  mappableSheets,
  needsSheetPicker,
  parseStatementCsvWithMapping,
  validateColumnMapping,
} from './statementSheetPick.ts';
import { parseStatementCsv } from './statementTable.ts';

const STATEMENT_CSV = [
  'Date,Description,Debit,Credit,Balance',
  '01/02/2026,Tea shop,10.00,,90.00',
  '02/02/2026,Salary,,1000.00,1090.00',
].join('\n');

const SECOND_CSV = [
  'Date,Description,Amount',
  '03/02/2026,Bus fare,-45.50',
].join('\n');

const COVER_CSV = ['Welcome', 'This workbook contains a statement on the next sheet'].join('\n');

const CUSTOM_CSV = [
  'Txn Dt,Particulars,Amt,Running Bal',
  '01/02/2026,"Tea, coffee",-10.00,90.00',
  '02/02/2026,Salary,1000.00,1090.00',
].join('\n');

test('multi-sheet enumeration: order kept, mappable flags and row counts derived', () => {
  const candidates = candidatesFromCsvSheets([
    { name: 'Cover', csvText: COVER_CSV },
    { name: 'Jan', csvText: STATEMENT_CSV },
    { name: 'Feb', csvText: SECOND_CSV },
  ]);
  assert.deepEqual(candidates.map((c) => c.name), ['Cover', 'Jan', 'Feb']);
  assert.deepEqual(candidates.map((c) => c.mappable), [false, true, true]);
  assert.deepEqual(candidates.map((c) => c.dataRows), [1, 2, 1]);
  assert.deepEqual(candidates[1].headerRow, ['Date', 'Description', 'Debit', 'Credit', 'Balance']);
  assert.deepEqual(mappableSheets(candidates).map((c) => c.name), ['Jan', 'Feb']);
  assert.equal(needsSheetPicker(candidates), true);
});

test('single mappable sheet: no picker needed, deterministic default is that sheet', () => {
  const candidates = candidatesFromCsvSheets([
    { name: 'Cover', csvText: COVER_CSV },
    { name: 'Statement', csvText: STATEMENT_CSV },
  ]);
  assert.equal(needsSheetPicker(candidates), false);
  // Deterministic: repeated calls, first mappable in workbook order.
  assert.equal(defaultSheetCandidate(candidates).name, 'Statement');
  assert.equal(defaultSheetCandidate(candidates).name, 'Statement');
});

test('multi-mappable default: first mappable in workbook order, every time', () => {
  const candidates = candidatesFromCsvSheets([
    { name: 'Feb', csvText: SECOND_CSV },
    { name: 'Jan', csvText: STATEMENT_CSV },
  ]);
  assert.equal(defaultSheetCandidate(candidates).name, 'Feb');
  assert.equal(defaultSheetCandidate(candidates), defaultSheetCandidate(candidates));
});

test('no mappable sheet: default falls back to first sheet with a usable header', () => {
  const candidates = candidatesFromCsvSheets([
    { name: 'Cover', csvText: COVER_CSV },
    { name: 'Odd', csvText: CUSTOM_CSV },
  ]);
  assert.equal(needsSheetPicker(candidates), false);
  assert.equal(defaultSheetCandidate(candidates).name, 'Odd');
});

test('isSheetManuallyMappable: <3 headers can never validate, >=3 unrecognised stays mappable', () => {
  const [cover, two, three, custom] = candidatesFromCsvSheets([
    { name: 'Cover', csvText: COVER_CSV },
    { name: 'Two', csvText: 'Txn Dt,Particulars\n01/02/2026,Tea' },
    { name: 'Three', csvText: 'Alpha,Beta,Gamma\n01/02/2026,Tea,-10.00' },
    { name: 'Odd', csvText: CUSTOM_CSV },
  ]);
  assert.equal(isSheetManuallyMappable(cover), false);
  assert.equal(isSheetManuallyMappable(two), false);
  assert.equal(isSheetManuallyMappable(three), true);
  // Unrecognised headers remain manually mappable — manual mapping is the point.
  assert.equal(custom.mappable, false);
  assert.equal(isSheetManuallyMappable(custom), true);
});

test('empty workbook handled: no candidates, no default, no picker', () => {
  assert.deepEqual(candidatesFromCsvSheets([]), []);
  assert.equal(defaultSheetCandidate([]), null);
  assert.equal(needsSheetPicker([]), false);
  const blank = candidatesFromCsvSheets([{ name: 'Empty', csvText: '' }]);
  assert.equal(blank[0].mappable, false);
  assert.deepEqual(blank[0].headerRow, []);
  assert.equal(defaultSheetCandidate(blank), null);
});

test('initialColumnDraft prefills from auto-mapping, stays empty for unknown headers', () => {
  assert.deepEqual(initialColumnDraft(['Date', 'Description', 'Debit', 'Credit', 'Balance']), {
    dateCol: 0, descriptionCol: 1, debitCol: 2, creditCol: 3, signedAmountCol: null, balanceCol: 4,
  });
  assert.deepEqual(initialColumnDraft(['Txn Dt', 'Particulars', 'Amt']), {
    dateCol: null, descriptionCol: null, debitCol: null, creditCol: null, signedAmountCol: null, balanceCol: null,
  });
});

test('assignColumnToRole keeps columns distinct: reassigning a column clears its old role', () => {
  let draft = initialColumnDraft(['Txn Dt', 'Particulars', 'Amt']);
  draft = assignColumnToRole(draft, 'dateCol', 0);
  draft = assignColumnToRole(draft, 'descriptionCol', 0);
  assert.equal(draft.dateCol, null);
  assert.equal(draft.descriptionCol, 0);
  draft = assignColumnToRole(draft, 'descriptionCol', null);
  assert.equal(draft.descriptionCol, null);
});

test('valid custom mapping parses through the standard CSV pipeline', () => {
  const draft = { dateCol: 0, descriptionCol: 1, debitCol: null, creditCol: null, signedAmountCol: 2, balanceCol: 3 };
  const validated = validateColumnMapping(['Txn Dt', 'Particulars', 'Amt', 'Running Bal'], draft);
  assert.equal(validated.ok, true);
  assert.deepEqual(validated.mapping, {
    dateCol: 0, descriptionCol: 1, debitCol: null, creditCol: null, signedAmountCol: 2, balanceCol: 3,
  });
  const parsed = parseStatementCsvWithMapping(CUSTOM_CSV, draft);
  assert.deepEqual(parsed.header, validated.mapping);
  assert.deepEqual(parsed.rows.map((r) => r.description), ['Tea, coffee', 'Salary']);
  assert.deepEqual(parsed.rows.map((r) => r.signedPaise), [-1000, 100000]);
  assert.deepEqual(parsed.rows.map((r) => r.balancePaise), [9000, 109000]);
  // Same result as if the file had carried canonical headers.
  const twin = [
    'Date,Description,Amount,Balance',
    '01/02/2026,"Tea, coffee",-10.00,90.00',
    '02/02/2026,Salary,1000.00,1090.00',
  ].join('\n');
  assert.deepEqual(parsed, parseStatementCsv(twin));
});

test('invalid mappings rejected: missing roles, duplicate column, out of range, amount conflict', () => {
  const headers = ['Txn Dt', 'Particulars', 'Amt', 'Running Bal'];
  const base = { dateCol: 0, descriptionCol: 1, debitCol: null, creditCol: null, signedAmountCol: 2, balanceCol: null };
  assert.deepEqual(validateColumnMapping(headers, { ...base, dateCol: null }), { ok: false, error: 'missing-date' });
  assert.deepEqual(validateColumnMapping(headers, { ...base, descriptionCol: null }), { ok: false, error: 'missing-description' });
  assert.deepEqual(
    validateColumnMapping(headers, { ...base, signedAmountCol: null }),
    { ok: false, error: 'missing-amount' },
  );
  assert.deepEqual(
    validateColumnMapping(headers, { ...base, descriptionCol: 0 }),
    { ok: false, error: 'duplicate-column' },
  );
  assert.deepEqual(validateColumnMapping(headers, { ...base, dateCol: 9 }), { ok: false, error: 'out-of-range' });
  assert.deepEqual(
    validateColumnMapping(headers, { ...base, debitCol: 3 }),
    { ok: false, error: 'conflicting-amount' },
  );
  // parseWithMapping refuses invalid drafts instead of guessing.
  assert.equal(parseStatementCsvWithMapping(CUSTOM_CSV, { ...base, dateCol: null }), null);
  assert.equal(parseStatementCsvWithMapping(CUSTOM_CSV, { ...base, descriptionCol: 0 }), null);
  assert.equal(parseStatementCsvWithMapping('', base), null);
});

function buildXlsx(sheets) {
  const wb = XLSX.utils.book_new();
  for (const [name, aoa] of sheets) {
    XLSX.utils.book_append_sheet(wb, XLSX.utils.aoa_to_sheet(aoa), name);
  }
  return XLSX.write(wb, { type: 'array', bookType: 'xlsx' });
}

test('real XLSX: two mappable sheets enumerated, default first mappable, each csv parses', async () => {
  const buf = buildXlsx([
    ['Cover', [['Welcome']]],
    ['Jan', [['Date', 'Description', 'Debit', 'Credit'], ['01/02/2026', 'Tea', '10.00', '']]],
    ['Feb', [['Date', 'Description', 'Amount'], ['03/02/2026', 'Bus', '-45.50']]],
  ]);
  const listed = await listXlsxSheetCandidates(buf);
  assert.equal(listed.error, undefined);
  assert.deepEqual(listed.candidates.map((c) => c.name), ['Cover', 'Jan', 'Feb']);
  assert.equal(needsSheetPicker(listed.candidates), true);
  assert.equal(defaultSheetCandidate(listed.candidates).name, 'Jan');
  const feb = listed.candidates.find((c) => c.name === 'Feb');
  assert.deepEqual(parseStatementCsv(feb.csvText).rows.map((r) => r.description), ['Bus']);
});

test('real XLSX: unmappable-but-usable sheet listed for column mapping; cover-only is no-sheet', async () => {
  const usable = await listXlsxSheetCandidates(
    buildXlsx([['Odd', [['Txn Dt', 'Particulars', 'Amt'], ['01/02/2026', 'Tea', '-10.00']]]]),
  );
  assert.equal(usable.error, undefined);
  assert.equal(usable.candidates[0].mappable, false);
  assert.equal(defaultSheetCandidate(usable.candidates).name, 'Odd');

  const coverOnly = await listXlsxSheetCandidates(buildXlsx([['Cover', [['Welcome']]]]));
  assert.deepEqual(coverOnly, { error: 'no-sheet' });
  assert.deepEqual(await listXlsxSheetCandidates(buildXlsx([['Empty', []]])), { error: 'no-sheet' });
  assert.deepEqual(await listXlsxSheetCandidates(new ArrayBuffer(0)), { error: 'no-sheet' });
});

test('real XLSX: numeric Excel dates formatted m/d/yy normalize to yyyy-mm-dd (Feb 1 and Feb 13)', async () => {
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

  const listed = await listXlsxSheetCandidates(buf);
  assert.equal(listed.error, undefined);
  const csvText = listed.candidates[0].csvText;
  assert.match(csvText, /2026-02-01/);
  assert.match(csvText, /2026-02-13/);
  const parsed = parseStatementCsv(csvText);
  assert.deepEqual(parsed.rows.map((r) => r.dateRaw), ['2026-02-01', '2026-02-13']);
  assert.deepEqual(parsed.rows.map((r) => r.description), ['Feb one', 'Feb thirteen']);
});

test('real XLSX: garbage bytes -> unreadable, no throw', async () => {
  const garbage = new Uint8Array([0x50, 0x4b, 0x03, 0x04, 0xff, 0x00, 0x42, 0x13, 0x37]);
  const listed = await listXlsxSheetCandidates(garbage);
  assert.deepEqual(listed, { error: 'unreadable' });
});
