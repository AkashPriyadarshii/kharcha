import test from 'node:test';
import assert from 'node:assert/strict';
import {
  applyRowFixAndReparse,
  csvFileNameLabel,
  newlyValidRowsAfterFix,
  rejectedRowFixText,
  splitCsvPhysicalLines,
} from './csvFileImport.ts';
import { parseTransactionsCsv } from './csvImport.ts';

/* ---------------- csvFileNameLabel ---------------- */

test('csvFileNameLabel: returns a plain file name unchanged (trimmed)', () => {
  assert.equal(csvFileNameLabel('statement.csv'), 'statement.csv');
  assert.equal(csvFileNameLabel('  statement.csv  '), 'statement.csv');
  assert.equal(csvFileNameLabel('no-extension'), 'no-extension');
});

test('csvFileNameLabel: returns only the basename for path-like names', () => {
  assert.equal(csvFileNameLabel('/storage/emulated/0/Download/statement.csv'), 'statement.csv');
  assert.equal(csvFileNameLabel('C:\\Users\\PC\\Downloads\\march.csv'), 'march.csv');
  assert.equal(csvFileNameLabel('folder\\sub/file.csv'), 'file.csv');
});

test('csvFileNameLabel: falls back to "Selected CSV" for empty or missing names', () => {
  assert.equal(csvFileNameLabel(undefined), 'Selected CSV');
  assert.equal(csvFileNameLabel(''), 'Selected CSV');
  assert.equal(csvFileNameLabel('   '), 'Selected CSV');
  assert.equal(csvFileNameLabel('/'), 'Selected CSV');
  assert.equal(csvFileNameLabel('folder/'), 'Selected CSV');
});

/* ---------------- splitCsvPhysicalLines ---------------- */

test('splitCsvPhysicalLines: splits LF, CRLF, and bare CR line endings', () => {
  assert.deepEqual(splitCsvPhysicalLines('a\nb\nc'), ['a', 'b', 'c']);
  assert.deepEqual(splitCsvPhysicalLines('a\r\nb\r\n'), ['a', 'b', '']);
  assert.deepEqual(splitCsvPhysicalLines('a\rb\rc'), ['a', 'b', 'c']);
});

test('splitCsvPhysicalLines: treats CRLF as one break in mixed-ending source', () => {
  assert.deepEqual(splitCsvPhysicalLines('a\r\nb\nc\rd'), ['a', 'b', 'c', 'd']);
  assert.deepEqual(splitCsvPhysicalLines(''), ['']);
});

/* ---------------- rejectedRowFixText ---------------- */

test('rejectedRowFixText: replaces a middle physical line in LF source', () => {
  const source = 'merchant,category,amount_inr\n,Food,100\nValid,Food,50';
  assert.equal(
    rejectedRowFixText(source, 2, 'Fixed Shop,Food,100'),
    'merchant,category,amount_inr\nFixed Shop,Food,100\nValid,Food,50',
  );
});

test('rejectedRowFixText: preserves CRLF line endings throughout', () => {
  const source = 'merchant,category,amount_inr\r\nBad,Food,xyz\r\nValid,Food,50\r\n';
  const fixed = rejectedRowFixText(source, 2, 'Fixed,Food,10');
  assert.equal(fixed, 'merchant,category,amount_inr\r\nFixed,Food,10\r\nValid,Food,50\r\n');
  // No bare LF crept in from the join.
  assert.equal(fixed.replaceAll('\r\n', '').includes('\n'), false);
});

test('rejectedRowFixText: preserves bare-CR line endings throughout', () => {
  const source = 'merchant,amount_inr\rBad,xyz\rValid,50';
  assert.equal(rejectedRowFixText(source, 2, 'Fixed,10'), 'merchant,amount_inr\rFixed,10\rValid,50');
});

test('rejectedRowFixText: replaces the first line and the last line', () => {
  const source = 'bad,header,row\nValid,Food,50';
  assert.equal(
    rejectedRowFixText(source, 1, 'merchant,category,amount_inr'),
    'merchant,category,amount_inr\nValid,Food,50',
  );
  assert.equal(
    rejectedRowFixText(source, 2, 'Other,Food,60'),
    'bad,header,row\nOther,Food,60',
  );
});

test('rejectedRowFixText: preserves a trailing newline when replacing the last data line', () => {
  const source = 'merchant,amount_inr\nBad,xyz\n';
  assert.equal(rejectedRowFixText(source, 2, 'Fixed,10'), 'merchant,amount_inr\nFixed,10\n');
});

test('rejectedRowFixText: out-of-range line numbers leave the source unchanged', () => {
  const source = 'merchant,amount_inr\nValid,50';
  assert.equal(rejectedRowFixText(source, 99, 'Nope,1'), source);
  assert.equal(rejectedRowFixText(source, 0, 'Nope,1'), source);
  assert.equal(rejectedRowFixText(source, -1, 'Nope,1'), source);
  assert.equal(rejectedRowFixText(source, 1.5, 'Nope,1'), source);
});

test('rejectedRowFixText: empty source has one empty line (line 1 replaceable, line 2 is not)', () => {
  assert.equal(rejectedRowFixText('', 1, 'merchant,amount_inr'), 'merchant,amount_inr');
  assert.equal(rejectedRowFixText('', 2, 'merchant,amount_inr'), '');
});

test('rejectedRowFixText: replacement text is preserved verbatim (commas and quotes unescaped)', () => {
  const source = 'merchant,category,amount_inr\nBad,Food,xyz';
  assert.equal(
    rejectedRowFixText(source, 2, '"Shop, Inc.",Food,"10"'),
    'merchant,category,amount_inr\n"Shop, Inc.",Food,"10"',
  );
});

test('rejectedRowFixText: an empty replacement blanks the line without removing it', () => {
  const source = 'merchant,amount_inr\nBad,xyz\nValid,50';
  assert.equal(rejectedRowFixText(source, 2, ''), 'merchant,amount_inr\n\nValid,50');
});

/* ---------------- applyRowFixAndReparse ---------------- */

test('applyRowFixAndReparse: fixing a bad amount drops the error and the row parses', () => {
  const source = 'merchant,category,amount_inr\nBad Shop,Food,xyz\nValid,Food,50';
  const { fixed, result } = applyRowFixAndReparse(source, 2, 'Bad Shop,Food,100');
  assert.equal(fixed, 'merchant,category,amount_inr\nBad Shop,Food,100\nValid,Food,50');
  assert.deepEqual(result.errors, []);
  assert.equal(result.rows.length, 2);
  assert.equal(result.rows[0].merchant, 'Bad Shop');
  assert.equal(result.rows[0].amountPaise, 10000);
  assert.equal(result.rows[1].merchant, 'Valid');
  assert.equal(result.rows[1].amountPaise, 5000);
});

test('applyRowFixAndReparse: a still-invalid fix surfaces the fresh error from re-parse', () => {
  const source = 'merchant,category,amount_inr\nBad Shop,Food,xyz\nValid,Food,50';
  const { result } = applyRowFixAndReparse(source, 2, 'Bad Shop,Food,abc');
  assert.deepEqual(result.errors, [{ line: 2, message: 'Invalid amount "abc".' }]);
  assert.equal(result.rows.length, 1);
  assert.equal(result.rows[0].merchant, 'Valid');
});

test('applyRowFixAndReparse: multiline quoted row fix replaces only its starting physical line', () => {
  // The parser reports the bad-amount row at its starting line (2); the
  // quoted merchant spans physical lines 2-3. Replacing line 2 only leaves
  // the continuation line 3 behind — its orphan closing quote opens an
  // unclosed quoted field, which the re-parse surfaces as the fresh error
  // at line 3 (and no rows). The re-parse is the source of truth, so
  // callers must refresh from it rather than assuming the error dropped.
  const source = 'merchant,category,amount_inr,note\n"Bad\nShop",Food,xyz,hello\nValid,Food,50,ok';
  const { fixed, result } = applyRowFixAndReparse(source, 2, 'Fixed Shop,Food,100,ok');
  assert.equal(splitCsvPhysicalLines(fixed)[1], 'Fixed Shop,Food,100,ok');
  assert.equal(splitCsvPhysicalLines(fixed)[2], 'Shop",Food,xyz,hello');
  assert.deepEqual(result.rows, []);
  assert.deepEqual(result.errors, [{ line: 3, message: 'Unclosed quoted field in CSV.' }]);
});

test('applyRowFixAndReparse: out-of-range line is a no-op (source and fresh errors unchanged)', () => {
  const source = 'merchant,category,amount_inr\nBad Shop,Food,xyz\nValid,Food,50';
  const { fixed, result } = applyRowFixAndReparse(source, 99, 'Nope,Food,1');
  assert.equal(fixed, source);
  assert.deepEqual(result.errors, [{ line: 2, message: 'Invalid amount "xyz".' }]);
  assert.equal(result.rows.length, 1);
  assert.equal(result.rows[0].merchant, 'Valid');
});

/* ---------------- newlyValidRowsAfterFix (post-import row fixes) ---------------- */

test('newlyValidRowsAfterFix: fixing a rejected row yields only the newly fixed row, not already-imported rows', () => {
  const source = 'merchant,category,amount_inr\nBad Shop,Food,xyz\nValid,Food,50';
  const before = parseTransactionsCsv(source);
  const { result } = applyRowFixAndReparse(source, 2, 'Bad Shop,Food,100');
  const newly = newlyValidRowsAfterFix(before, result);
  assert.equal(newly.length, 1);
  assert.equal(newly[0].merchant, 'Bad Shop');
  assert.equal(newly[0].amountPaise, 10000);
});

test('newlyValidRowsAfterFix: a still-invalid fix yields no importable rows', () => {
  const source = 'merchant,category,amount_inr\nBad Shop,Food,xyz\nValid,Food,50';
  const before = parseTransactionsCsv(source);
  const { result } = applyRowFixAndReparse(source, 2, 'Bad Shop,Food,abc');
  assert.deepEqual(newlyValidRowsAfterFix(before, result), []);
});

test('newlyValidRowsAfterFix: fixing a row to duplicate an existing valid row still counts the new copy once', () => {
  const source = 'merchant,category,amount_inr\nBad Shop,Food,xyz\nValid,Food,50';
  const before = parseTransactionsCsv(source);
  const { result } = applyRowFixAndReparse(source, 2, 'Valid,Food,50');
  const newly = newlyValidRowsAfterFix(before, result);
  assert.equal(newly.length, 1);
  assert.equal(newly[0].merchant, 'Valid');
  assert.equal(newly[0].amountPaise, 5000);
});

test('newlyValidRowsAfterFix: identical before/after parses yield no rows (no duplicate import)', () => {
  const source = 'merchant,category,amount_inr\nValid,Food,50';
  const before = parseTransactionsCsv(source);
  assert.deepEqual(newlyValidRowsAfterFix(before, parseTransactionsCsv(source)), []);
});
