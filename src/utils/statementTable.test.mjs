import test from 'node:test';
import assert from 'node:assert/strict';
import { parseCsvText, mapStatementHeaders, parseStatementCsv } from './statementTable.ts';

// ---------- parseCsvText ----------

test('parseCsvText: empty text -> [] and trailing newline makes no phantom row', () => {
  assert.deepEqual(parseCsvText(''), []);
  assert.deepEqual(parseCsvText('a,b\n'), [['a', 'b']]);
  assert.deepEqual(parseCsvText('a,b'), [['a', 'b']]);
});

test('parseCsvText: LF, CRLF and lone CR row breaks all split rows', () => {
  assert.deepEqual(parseCsvText('a,b\r\nc,d\ne,f\rg,h'), [['a', 'b'], ['c', 'd'], ['e', 'f'], ['g', 'h']]);
});

test('parseCsvText: quoted commas and newlines stay inside the field', () => {
  assert.deepEqual(
    parseCsvText('d,"Tea, coffee\nand cake",x'),
    [['d', 'Tea, coffee\nand cake', 'x']],
  );
});

test('parseCsvText: doubled quotes inside a quoted field become one quote', () => {
  assert.deepEqual(parseCsvText('"say ""hi""",2'), [['say "hi"', '2']]);
});

test('parseCsvText: bare quotes mid-field are literal, quoted empty and trailing comma survive', () => {
  assert.deepEqual(parseCsvText('a"b,c'), [['a"b', 'c']]);
  assert.deepEqual(parseCsvText('"",x,'), [['', 'x', '']]);
});

test('parseCsvText: unterminated quote absorbs the rest of the input as one field', () => {
  assert.deepEqual(parseCsvText('"open\nended'), [['open\nended']]);
});

test('parseCsvText: processing truncates at 20000 rows', () => {
  const text = Array.from({ length: 20001 }, (_, i) => `r${i}`).join('\n');
  const rows = parseCsvText(text);
  assert.equal(rows.length, 20000);
  assert.deepEqual(rows[19999], ['r19999']);
});

// ---------- mapStatementHeaders ----------

test('mapStatementHeaders: standard Date/Description/Debit/Credit/Balance', () => {
  assert.deepEqual(mapStatementHeaders(['Date', 'Description', 'Debit', 'Credit', 'Balance']), {
    dateCol: 0, descriptionCol: 1, debitCol: 2, creditCol: 3, balanceCol: 4, signedAmountCol: null,
  });
});

test('mapStatementHeaders: synonyms Narration/Value Date/Withdrawal/Deposit/Closing Balance', () => {
  assert.deepEqual(
    mapStatementHeaders(['Value Date', 'Narration', 'Withdrawal', 'Deposit', 'Closing Balance']),
    { dateCol: 0, descriptionCol: 1, debitCol: 2, creditCol: 3, balanceCol: 4, signedAmountCol: null },
  );
});

test('mapStatementHeaders: normalization ignores case, spaces and punctuation; Debit Amount/Credit Amount match', () => {
  const m = mapStatementHeaders([' Txn. Date ', 'PARTICULARS', 'Debit Amount', 'Credit Amount', 'Available Balance']);
  assert.deepEqual(m, { dateCol: 0, descriptionCol: 1, debitCol: 2, creditCol: 3, balanceCol: 4, signedAmountCol: null });
});

test('mapStatementHeaders: amount-only file maps the signed col; Amount is suppressed when Debit exists', () => {
  assert.deepEqual(mapStatementHeaders(['Date', 'Details', 'Amount']), {
    dateCol: 0, descriptionCol: 1, debitCol: null, creditCol: null, balanceCol: null, signedAmountCol: 2,
  });
  const withDebit = mapStatementHeaders(['Date', 'Description', 'Amount', 'Dr']);
  assert.equal(withDebit.signedAmountCol, null);
  assert.equal(withDebit.debitCol, 3);
});

test('mapStatementHeaders: first matching column wins per role', () => {
  const m = mapStatementHeaders(['Date', 'Value Date', 'Description', 'Narration', 'Credit']);
  assert.equal(m.dateCol, 0);
  assert.equal(m.descriptionCol, 2);
});

test('mapStatementHeaders: missing date, description or any amount role -> null (no guessing)', () => {
  assert.equal(mapStatementHeaders(['Description', 'Debit']), null);
  assert.equal(mapStatementHeaders(['Date', 'Debit']), null);
  assert.equal(mapStatementHeaders(['Date', 'Description', 'Balance']), null);
  assert.equal(mapStatementHeaders(['01/02/2026', 'Shop', '500.00']), null);
  assert.equal(mapStatementHeaders([]), null);
});

// ---------- parseStatementCsv ----------

test('parseStatementCsv: debit/credit columns give signedPaise = credit - debit, empty cells stay null', () => {
  const text = [
    'Date,Description,Debit,Credit,Balance',
    '01/02/2026,Salary,,"2,50,000.00","2,50,000.00"',
    '02/02/2026,Groceries,"1,234.50",,249765.50',
    '03/02/2026,Adjustment,100.00,40.00,249705.50',
  ].join('\r\n');
  const r = parseStatementCsv(text);
  assert.equal(r.totalDataRows, 3);
  assert.deepEqual(r.rejected, []);
  assert.deepEqual(r.rows[0], {
    rowIndex: 0, dateRaw: '01/02/2026', description: 'Salary',
    debitPaise: null, creditPaise: 25000000, signedPaise: 25000000, balancePaise: 25000000,
  });
  assert.equal(r.rows[1].debitPaise, 123450);
  assert.equal(r.rows[1].creditPaise, null);
  assert.equal(r.rows[1].signedPaise, -123450);
  assert.equal(r.rows[2].signedPaise, 4000 - 10000);
});

test('parseStatementCsv: rupee sign, Rs. prefix and Indian grouping parse to exact paise', () => {
  const text = 'Date,Description,Debit,Credit\n01/02/2026,A,"₹1,23,456.00",\n02/02/2026,B,,"Rs. 500.00"';
  const r = parseStatementCsv(text);
  assert.equal(r.rows[0].debitPaise, 12345600);
  assert.equal(r.rows[0].signedPaise, -12345600);
  assert.equal(r.rows[1].creditPaise, 50000);
});

test('parseStatementCsv: Cr/Dr suffixes on a signed Amount column set the sign', () => {
  const text = [
    'Date,Narration,Amount,Balance',
    '01/02/2026,In,500.00 Cr,"10,000.00 Cr"',
    '02/02/2026,Out,250.00 Dr,"9,750.00"',
    '03/02/2026,Plain,-750.50,8999.50',
    '04/02/2026,Paren,"(1,000.00)",7999.50',
  ].join('\n');
  const r = parseStatementCsv(text);
  assert.deepEqual(r.rejected, []);
  assert.equal(r.rows[0].signedPaise, 50000);
  assert.equal(r.rows[0].creditPaise, null);
  assert.equal(r.rows[0].debitPaise, null);
  assert.equal(r.rows[0].balancePaise, 1000000);
  assert.equal(r.rows[1].signedPaise, -25000);
  assert.equal(r.rows[2].signedPaise, -75050);
  assert.equal(r.rows[3].signedPaise, -100000);
});

test('parseStatementCsv: paren amounts in a Debit column are magnitudes, Dr suffix agrees', () => {
  const text = 'Date,Description,Debit\n01/02/2026,A,"(1,000.00)"\n02/02/2026,B,250.00 Dr';
  const r = parseStatementCsv(text);
  assert.equal(r.rows[0].debitPaise, 100000);
  assert.equal(r.rows[1].debitPaise, 25000);
});

test('parseStatementCsv: >2 decimals round half-up at the third decimal (1.005 -> 101)', () => {
  const text = 'Date,Description,Amount\n01/02/2026,A,1.005\n02/02/2026,B,1.004\n03/02/2026,C,2.345';
  const r = parseStatementCsv(text);
  assert.deepEqual(r.rows.map((x) => x.signedPaise), [101, 100, 235]);
});

test('parseStatementCsv: quoted comma/newline descriptions survive end to end', () => {
  const text = 'Date,Description,Debit\n01/02/2026,"Tea, coffee\nsecond line",10.00';
  const r = parseStatementCsv(text);
  assert.equal(r.rows[0].description, 'Tea, coffee\nsecond line');
  assert.equal(r.rows[0].debitPaise, 1000);
});

test('parseStatementCsv: bad rows rejected with reasons, rowIndex counts non-empty data rows', () => {
  const text = [
    'Date,Description,Debit,Credit',
    '01/02/2026,Ok,10.00,',
    ',No date,10.00,',
    '03/02/2026,,10.00,',
    '04/02/2026,Bad amount,abc,',
    '05/02/2026,No amount,,',
    '06/02/2026,Huge,99999999999999999,',
    '07/02/2026,Still counted,20.00,',
  ].join('\n');
  const r = parseStatementCsv(text);
  assert.equal(r.totalDataRows, 7);
  assert.deepEqual(r.rows.map((x) => x.rowIndex), [0, 6]);
  assert.deepEqual(r.rejected, [
    { rowIndex: 1, reason: 'bad-date' },
    { rowIndex: 2, reason: 'no-description' },
    { rowIndex: 3, reason: 'bad-amount' },
    { rowIndex: 4, reason: 'bad-amount' },
    { rowIndex: 5, reason: 'bad-amount' },
  ]);
});

test('parseStatementCsv: completely empty lines are skipped silently and not counted', () => {
  const text = 'Date,Description,Debit\n01/02/2026,A,10.00\n\n,,,\n02/02/2026,B,20.00\n';
  const r = parseStatementCsv(text);
  assert.equal(r.totalDataRows, 2);
  assert.deepEqual(r.rows.map((x) => x.rowIndex), [0, 1]);
  assert.deepEqual(r.rejected, []);
});

test('parseStatementCsv: short rows treat missing cells as empty', () => {
  const text = 'Date,Description,Debit,Credit\n01/02/2026,Only two cells\n02/02/2026';
  const r = parseStatementCsv(text);
  assert.equal(r.totalDataRows, 2);
  assert.deepEqual(r.rejected, [
    { rowIndex: 0, reason: 'bad-amount' },
    { rowIndex: 1, reason: 'no-description' },
  ]);
});

test('parseStatementCsv: unparseable balance and contradictory Cr-in-Debit reject as bad-amount', () => {
  const text = 'Date,Description,Debit,Balance\n01/02/2026,A,10.00,oops\n02/02/2026,B,10.00 Cr,100.00';
  const r = parseStatementCsv(text);
  assert.deepEqual(r.rows, []);
  assert.deepEqual(r.rejected, [
    { rowIndex: 0, reason: 'bad-amount' },
    { rowIndex: 1, reason: 'bad-amount' },
  ]);
});

test('parseStatementCsv: truncated=true only when the row cap drops rows', () => {
  const row = (i) => `01/02/2026,Shop ${i},10.00`;
  // Header + 19999 data rows = 20000 lines total (the cap): nothing dropped.
  const exact = ['Date,Description,Debit', ...Array.from({ length: 19999 }, (_, i) => row(i))].join('\n') + '\n';
  const exactResult = parseStatementCsv(exact);
  assert.equal(exactResult.totalDataRows, 19999);
  assert.equal(exactResult.truncated, false);
  // One more data row: the cap drops it and the result must say so.
  const over = ['Date,Description,Debit', ...Array.from({ length: 20000 }, (_, i) => row(i))].join('\n');
  const overResult = parseStatementCsv(over);
  assert.equal(overResult.totalDataRows, 19999);
  assert.equal(overResult.truncated, true);
});

test('parseStatementCsv: no header signature and empty/header-only files', () => {
  assert.deepEqual(parseStatementCsv('01/02/2026,Shop,500.00'), {
    rows: [], rejected: [], header: null, totalDataRows: 0, truncated: false,
  });
  assert.deepEqual(parseStatementCsv(''), { rows: [], rejected: [], header: null, totalDataRows: 0, truncated: false });
  const headerOnly = parseStatementCsv('Date,Description,Amount\n');
  assert.equal(headerOnly.totalDataRows, 0);
  assert.deepEqual(headerOnly.rows, []);
  assert.deepEqual(headerOnly.rejected, []);
  assert.equal(headerOnly.header.signedAmountCol, 2);
});
