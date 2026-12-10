// Pure CSV statement-table parser (Batch 9 J1a): text -> typed rows or
// counted rejections. No dedupe, previews or imports live here (later slices).
//
// parseCsvText — RFC-4180-ish state machine:
// - Quoted fields may contain commas and newlines; "" is an escaped quote.
// - LF, CRLF and lone CR all end a row. A trailing newline adds no phantom row.
// - A quote only opens a quoted field at field start; bare quotes elsewhere
//   (mid-field, or trailing junk after a closing quote) are kept literally.
//   An unterminated quote absorbs the rest of the input as that one field.
// - Cap: processing stops after MAX_CSV_ROWS rows, so oversized inputs are
//   truncated, never thrown on; parseStatementCsv surfaces that as
//   `truncated: true` so callers can disclose the dropped tail.
//
// parseStatementCsv decisions (all deliberate, all tested):
// - The first row must be a mappable header signature. Unmappable files are
//   rejected whole: header null, no rows, totalDataRows 0. Column order is
//   never guessed. First matching column wins per role (see mapStatementHeaders).
// - Completely empty lines (every cell blank) are skipped silently: not
//   counted in totalDataRows and they consume no rowIndex. rowIndex is the
//   0-based ordinal among counted (non-empty) data rows, accepted or rejected.
// - Rejection priority per row: 'bad-date' (empty date cell) ->
//   'no-description' -> 'bad-amount'. Dates stay raw strings here; parsing
//   them to ms belongs to the preview slice.
// - Amounts: ₹/Rs./INR prefixes, commas and spaces are stripped. An empty
//   cell is null, never 0; a row whose amount cells are all empty is
//   'bad-amount'. <=2 decimals delegate to money.ts parseRupeesToPaise;
//   >2 decimals round half-up at the third decimal (1.005 -> 101 paise,
//   matching amountExpr's final rounding) using exact string/BigInt math.
// - Suffix/sign: Cr means credit-side, Dr debit-side. In a signed Amount (or
//   Balance) cell Dr/negative/paren makes the value negative, Cr positive.
//   In dedicated Debit/Credit columns only the magnitude is taken, but a
//   contradictory suffix (Cr in Debit, Dr in Credit) rejects the row, as do
//   contradictory sign+suffix pairs. Parenthesised "(1,000.00)" is negative
//   in signed contexts and a plain magnitude in Debit/Credit columns.

import { parseRupeesToPaise } from './money.ts';

export const MAX_CSV_ROWS = 20000;

export interface StatementHeaderMapping {
  dateCol: number;
  descriptionCol: number;
  debitCol: number | null;
  creditCol: number | null;
  balanceCol: number | null;
  signedAmountCol: number | null;
}

export interface StatementRow {
  rowIndex: number;
  dateRaw: string;
  description: string;
  debitPaise: number | null;
  creditPaise: number | null;
  signedPaise: number | null;
  balancePaise: number | null;
}

export interface ParseStatementResult {
  rows: StatementRow[];
  rejected: { rowIndex: number; reason: string }[];
  header: StatementHeaderMapping | null;
  totalDataRows: number;
  /** True when the MAX_CSV_ROWS cap dropped trailing rows (see parseCsvText). */
  truncated: boolean;
}

// ---------- parseCsvText ----------

type FieldState = 'start' | 'inField' | 'inQuotes' | 'afterQuote';

function parseCsvTextInternal(text: string): { rows: string[][]; truncated: boolean } {
  const rows: string[][] = [];
  let row: string[] = [];
  let field = '';
  let state: FieldState = 'start';
  let rowDirty = false;

  const endField = (): void => {
    row.push(field);
    field = '';
    state = 'start';
  };
  const endRow = (): void => {
    endField();
    rows.push(row);
    row = [];
    rowDirty = false;
  };

  for (let i = 0; i < text.length; i += 1) {
    const ch = text[i];
    if (state === 'inQuotes') {
      if (ch === '"') {
        if (text[i + 1] === '"') {
          field += '"';
          i += 1;
        } else {
          state = 'afterQuote';
        }
      } else {
        field += ch;
      }
      continue;
    }
    if (ch === '\r' || ch === '\n') {
      endRow();
      if (ch === '\r' && text[i + 1] === '\n') i += 1;
      // Truncated only when unparsed input remains past the cap row; a
      // file ending exactly at the cap (trailing newline included) lost
      // nothing.
      if (rows.length >= MAX_CSV_ROWS) return { rows, truncated: i + 1 < text.length };
      continue;
    }
    if (ch === ',') {
      rowDirty = true;
      endField();
      continue;
    }
    if (state === 'start' && ch === '"') {
      rowDirty = true;
      state = 'inQuotes';
      continue;
    }
    rowDirty = true;
    field += ch;
    if (state === 'start' || state === 'afterQuote') state = 'inField';
  }

  if (rowDirty || row.length > 0 || field !== '' || state !== 'start') {
    if (rows.length < MAX_CSV_ROWS) endRow();
  }
  return { rows, truncated: false };
}

export function parseCsvText(text: string): string[][] {
  return parseCsvTextInternal(text).rows;
}

// ---------- mapStatementHeaders ----------

const DATE_HEADERS = new Set(['date', 'txndate', 'transactiondate', 'valuedate']);
const DESCRIPTION_HEADERS = new Set(['description', 'narration', 'particulars', 'details', 'remarks']);
const DEBIT_HEADERS = new Set(['debit', 'withdrawal', 'withdrawals', 'dr', 'debitamount']);
const CREDIT_HEADERS = new Set(['credit', 'deposit', 'deposits', 'cr', 'creditamount']);
const BALANCE_HEADERS = new Set(['balance', 'closingbalance', 'availablebalance']);
const SIGNED_AMOUNT_HEADERS = new Set(['amount']);

function normalizeHeader(header: string): string {
  return header.trim().toLowerCase().replace(/[^a-z0-9]/g, '');
}

export function mapStatementHeaders(headerRow: string[]): StatementHeaderMapping | null {
  let dateCol = -1;
  let descriptionCol = -1;
  let debitCol: number | null = null;
  let creditCol: number | null = null;
  let balanceCol: number | null = null;
  let amountCandidate: number | null = null;

  for (let i = 0; i < headerRow.length; i += 1) {
    const h = normalizeHeader(headerRow[i]);
    if (h === '') continue;
    if (dateCol < 0 && DATE_HEADERS.has(h)) dateCol = i;
    else if (descriptionCol < 0 && DESCRIPTION_HEADERS.has(h)) descriptionCol = i;
    else if (debitCol === null && DEBIT_HEADERS.has(h)) debitCol = i;
    else if (creditCol === null && CREDIT_HEADERS.has(h)) creditCol = i;
    else if (balanceCol === null && BALANCE_HEADERS.has(h)) balanceCol = i;
    else if (amountCandidate === null && SIGNED_AMOUNT_HEADERS.has(h)) amountCandidate = i;
  }

  // An "Amount" column is only the signed amount when the file has no
  // dedicated debit/credit columns; otherwise it is ignored.
  const signedAmountCol = debitCol === null && creditCol === null ? amountCandidate : null;

  if (dateCol < 0 || descriptionCol < 0) return null;
  if (debitCol === null && creditCol === null && signedAmountCol === null) return null;
  return { dateCol, descriptionCol, debitCol, creditCol, balanceCol, signedAmountCol };
}

// ---------- amount cells ----------

interface AmountToken {
  magnitudePaise: number;
  suffix: 'cr' | 'dr' | null;
  negative: boolean;
}

type AmountParse =
  | { kind: 'empty' }
  | { kind: 'bad' }
  | { kind: 'ok'; token: AmountToken };

function parseAmountToken(raw: string): AmountParse {
  let s = raw.trim();
  if (s === '') return { kind: 'empty' };

  let paren = false;
  if (s.length >= 2 && s.startsWith('(') && s.endsWith(')')) {
    paren = true;
    s = s.slice(1, -1).trim();
    if (s === '') return { kind: 'bad' };
  }

  let suffix: 'cr' | 'dr' | null = null;
  // No leading \s*: the slice below is trimmed, and a leading repetition
  // makes long space-filled cells quadratic to reject.
  const suffixMatch = s.match(/(cr|dr)\.?$/i);
  if (suffixMatch) {
    suffix = suffixMatch[1].toLowerCase() === 'cr' ? 'cr' : 'dr';
    s = s.slice(0, suffixMatch.index).trim();
  }

  let sawSign = false;
  let negativeSign = false;
  let explicitPlus = false;
  let changed = true;
  while (changed) {
    changed = false;
    if (s.startsWith('-') || s.startsWith('+')) {
      if (sawSign) return { kind: 'bad' };
      sawSign = true;
      negativeSign = s.startsWith('-');
      explicitPlus = !negativeSign;
      s = s.slice(1).trim();
      changed = true;
      continue;
    }
    const currency = s.match(/^(₹|rs\.?|inr)\s*/i);
    if (currency) {
      s = s.slice(currency[0].length);
      changed = true;
    }
  }

  s = s.replace(/[\s,]/g, '');
  if (!/^\d+(?:\.\d+)?$/.test(s)) return { kind: 'bad' };

  const dotIdx = s.indexOf('.');
  const fracPart = dotIdx === -1 ? '' : s.slice(dotIdx + 1);
  let magnitudePaise: number;
  if (fracPart.length <= 2) {
    const parsed = parseRupeesToPaise(s);
    if (parsed === null) return { kind: 'bad' };
    magnitudePaise = parsed;
  } else {
    const intPart = dotIdx === -1 ? s : s.slice(0, dotIdx);
    const hundredths = BigInt(fracPart.slice(0, 2).padEnd(2, '0'));
    const carry = fracPart[2] >= '5' ? 1n : 0n;
    const total = BigInt(intPart) * 100n + hundredths + carry;
    if (total > BigInt(Number.MAX_SAFE_INTEGER)) return { kind: 'bad' };
    magnitudePaise = Number(total);
  }

  if (suffix === 'cr' && (negativeSign || paren)) return { kind: 'bad' };
  if (suffix === 'dr' && explicitPlus) return { kind: 'bad' };
  return { kind: 'ok', token: { magnitudePaise, suffix, negative: negativeSign || paren } };
}

function signedValue(token: AmountToken): number {
  if (token.magnitudePaise === 0) return 0;
  if (token.suffix === 'dr') return -token.magnitudePaise;
  if (token.suffix === 'cr') return token.magnitudePaise;
  return token.negative ? -token.magnitudePaise : token.magnitudePaise;
}

// ---------- parseStatementCsv ----------

export function parseStatementCsv(text: string): ParseStatementResult {
  const { rows: table, truncated } = parseCsvTextInternal(text);
  if (table.length === 0) return { rows: [], rejected: [], header: null, totalDataRows: 0, truncated };

  const header = mapStatementHeaders(table[0]);
  if (header === null) return { rows: [], rejected: [], header: null, totalDataRows: 0, truncated };

  const rows: StatementRow[] = [];
  const rejected: { rowIndex: number; reason: string }[] = [];
  let totalDataRows = 0;

  const cell = (row: string[], col: number | null): string =>
    col === null ? '' : (row[col] ?? '');

  for (let r = 1; r < table.length; r += 1) {
    const rawRow = table[r];
    if (rawRow.every((c) => c.trim() === '')) continue;
    const rowIndex = totalDataRows;
    totalDataRows += 1;

    const dateRaw = cell(rawRow, header.dateCol).trim();
    if (dateRaw === '') {
      rejected.push({ rowIndex, reason: 'bad-date' });
      continue;
    }
    const description = cell(rawRow, header.descriptionCol).trim();
    if (description === '') {
      rejected.push({ rowIndex, reason: 'no-description' });
      continue;
    }

    let badAmount = false;
    let debitPaise: number | null = null;
    let creditPaise: number | null = null;
    let signedPaise: number | null = null;
    let balancePaise: number | null = null;

    if (header.debitCol !== null) {
      const parsed = parseAmountToken(cell(rawRow, header.debitCol));
      if (parsed.kind === 'bad' || (parsed.kind === 'ok' && parsed.token.suffix === 'cr')) {
        badAmount = true;
      } else if (parsed.kind === 'ok') {
        debitPaise = parsed.token.magnitudePaise;
      }
    }
    if (!badAmount && header.creditCol !== null) {
      const parsed = parseAmountToken(cell(rawRow, header.creditCol));
      if (parsed.kind === 'bad' || (parsed.kind === 'ok' && parsed.token.suffix === 'dr')) {
        badAmount = true;
      } else if (parsed.kind === 'ok') {
        creditPaise = parsed.token.magnitudePaise;
      }
    }
    if (!badAmount && header.signedAmountCol !== null) {
      const parsed = parseAmountToken(cell(rawRow, header.signedAmountCol));
      if (parsed.kind === 'bad') badAmount = true;
      else if (parsed.kind === 'ok') signedPaise = signedValue(parsed.token);
    }
    if (!badAmount && header.balanceCol !== null) {
      const parsed = parseAmountToken(cell(rawRow, header.balanceCol));
      if (parsed.kind === 'bad') badAmount = true;
      else if (parsed.kind === 'ok') balancePaise = signedValue(parsed.token);
    }

    if (badAmount || (debitPaise === null && creditPaise === null && signedPaise === null)) {
      rejected.push({ rowIndex, reason: 'bad-amount' });
      continue;
    }

    if (header.debitCol !== null || header.creditCol !== null) {
      if (debitPaise !== null && creditPaise !== null) signedPaise = creditPaise - debitPaise;
      else if (creditPaise !== null) signedPaise = creditPaise;
      else if (debitPaise !== null) signedPaise = debitPaise === 0 ? 0 : -debitPaise;
    }

    rows.push({ rowIndex, dateRaw, description, debitPaise, creditPaise, signedPaise, balancePaise });
  }

  return { rows, rejected, header, totalDataRows, truncated };
}
