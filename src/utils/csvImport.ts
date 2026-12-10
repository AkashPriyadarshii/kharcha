export const MAX_CSV_CHARS = 1_000_000;

export interface ParsedCsvTransaction {
  amountPaise: number;
  merchant: string;
  category: string;
  note?: string;
  timestampMs?: number;
  isIncome?: boolean;
  upiRef?: string;
  paymentMethod?: string;
}

export interface CsvParseError {
  line: number;
  message: string;
}

export interface CsvImportResult {
  rows: ParsedCsvTransaction[];
  errors: CsvParseError[];
}

function stripFormulaPrefix(value: string): string {
  return value.replace(/^'(?=\s*[=+\-@\t\r\n])/, '');
}

function parseCsvMatrix(text: string): { rows: string[][]; unclosedQuoteLine: number | null } {
  const rows: string[][] = [];
  let row: string[] = [];
  let cell = '';
  let inQuotes = false;
  let quoteStartLine = 1;
  let currentLine = 1;

  for (let i = 0; i < text.length; i++) {
    const ch = text[i];
    if (inQuotes) {
      if (ch === '"') {
        if (text[i + 1] === '"') {
          cell += '"';
          i++;
        } else {
          inQuotes = false;
        }
      } else {
        if (ch === '\n') currentLine++;
        cell += ch;
      }
      continue;
    }

    if (ch === '"') {
      inQuotes = true;
      quoteStartLine = currentLine;
    } else if (ch === ',') {
      row.push(cell);
      cell = '';
    } else if (ch === '\r') {
      if (text[i + 1] === '\n') i++;
      currentLine++;
      row.push(cell);
      rows.push(row);
      row = [];
      cell = '';
    } else if (ch === '\n') {
      currentLine++;
      row.push(cell);
      rows.push(row);
      row = [];
      cell = '';
    } else {
      cell += ch;
    }
  }

  if (inQuotes) {
    return { rows: [], unclosedQuoteLine: quoteStartLine };
  }

  if (cell.length > 0 || row.length > 0) {
    row.push(cell);
    rows.push(row);
  }

  return { rows, unclosedQuoteLine: null };
}

function parseAmountToPaise(
  raw: string,
  isPaise: boolean,
): { amountPaise: number; isNegative: boolean } | null {
  let cleaned = stripFormulaPrefix(raw.trim()).replace(/[₹,\s]/g, '');
  let isNegative = false;
  if (cleaned.startsWith('-')) {
    isNegative = true;
    cleaned = cleaned.slice(1);
  } else if (cleaned.startsWith('+')) {
    cleaned = cleaned.slice(1);
  }
  if (!cleaned || !/^\d+(\.\d{1,2})?$/.test(cleaned)) {
    return null;
  }
  if (isPaise) {
    if (cleaned.includes('.')) return null;
    const paise = Number(cleaned);
    return Number.isSafeInteger(paise) && paise > 0 ? { amountPaise: paise, isNegative } : null;
  }
  const [whole, frac = ''] = cleaned.split('.');
  const paise = Number(whole) * 100 + Number(frac.padEnd(2, '0'));
  return Number.isSafeInteger(paise) && paise > 0 ? { amountPaise: paise, isNegative } : null;
}

function makeValidatedLocalTime(
  year: number,
  month: number,
  day: number,
  hour = 0,
  minute = 0,
  second = 0,
): number | undefined {
  if (month < 1 || month > 12 || day < 1 || day > 31) return undefined;
  const d = new Date(year, month - 1, day, hour, minute, second, 0);
  if (d.getFullYear() !== year || d.getMonth() !== month - 1 || d.getDate() !== day) {
    return undefined;
  }
  return d.getTime();
}

function parseTimestampMs(raw: string): number | undefined {
  const trimmed = raw.trim();
  if (!trimmed) return undefined;
  if (/^\d{10,13}$/.test(trimmed)) {
    const num = Number(trimmed);
    return trimmed.length === 10 ? num * 1000 : num;
  }
  const dmyMatch = trimmed.match(
    /^(\d{1,2})[/-](\d{1,2})[/-](\d{4})(?:\s+(\d{1,2}):(\d{2})(?::(\d{2}))?)?$/,
  );
  if (dmyMatch) {
    return makeValidatedLocalTime(
      Number(dmyMatch[3]),
      Number(dmyMatch[2]),
      Number(dmyMatch[1]),
      Number(dmyMatch[4] ?? 0),
      Number(dmyMatch[5] ?? 0),
      Number(dmyMatch[6] ?? 0),
    );
  }
  const ymdMatch = trimmed.match(/^(\d{4})-(\d{2})-(\d{2})$/);
  if (ymdMatch) {
    return makeValidatedLocalTime(Number(ymdMatch[1]), Number(ymdMatch[2]), Number(ymdMatch[3]));
  }
  const parsed = Date.parse(trimmed);
  return Number.isFinite(parsed) ? parsed : undefined;
}

export function parseTransactionsCsv(csvText: string): CsvImportResult {
  if (!csvText.trim()) {
    return { rows: [], errors: [] };
  }
  if (csvText.length > MAX_CSV_CHARS) {
    return {
      rows: [],
      errors: [{ line: 1, message: `CSV input exceeds maximum size limit of ${MAX_CSV_CHARS} characters.` }],
    };
  }

  const { rows: matrix, unclosedQuoteLine } = parseCsvMatrix(csvText);
  if (unclosedQuoteLine !== null) {
    return {
      rows: [],
      errors: [{ line: unclosedQuoteLine, message: 'Unclosed quoted field in CSV.' }],
    };
  }
  if (matrix.length < 2) {
    return { rows: [], errors: [{ line: 1, message: 'CSV must include a header row and at least one data row.' }] };
  }

  const headers = matrix[0].map((h) => h.trim().toLowerCase());
  const col = (names: string[]) => headers.findIndex((h) => names.includes(h));

  const merchantIdx = col(['merchant', 'payee', 'title', 'description']);
  const categoryIdx = col(['category', 'tag']);
  const paiseIdx = col(['amount_paise', 'paise']);
  const rupeesIdx = col(['amount_inr', 'amount', 'rupees']);
  const dateIdx = col(['date', 'timestamp', 'time']);
  const typeIdx = col(['type', 'direction']);
  const noteIdx = col(['note', 'notes', 'memo']);
  const upiRefIdx = col(['upi_ref', 'upiref', 'ref', 'reference']);
  const paymentMethodIdx = col(['payment_method', 'paymentmethod', 'method']);

  if (merchantIdx === -1 || (paiseIdx === -1 && rupeesIdx === -1)) {
    return {
      rows: [],
      errors: [{ line: 1, message: 'Missing required columns: merchant and amount_inr (or amount_paise).' }],
    };
  }

  const rows: ParsedCsvTransaction[] = [];
  const errors: CsvParseError[] = [];

  for (let r = 1; r < matrix.length; r++) {
    const cells = matrix[r];
    if (cells.length === 1 && cells[0].trim() === '') continue;

    const line = r + 1;
    const merchant = stripFormulaPrefix((cells[merchantIdx] ?? '').trim()).trim();
    if (!merchant) {
      errors.push({ line, message: 'Missing merchant.' });
      continue;
    }

    const usePaise = paiseIdx !== -1 && (rupeesIdx === -1 || (cells[paiseIdx] ?? '').trim() !== '');
    const rawAmount = usePaise ? cells[paiseIdx] ?? '' : cells[rupeesIdx] ?? '';
    const parsedAmount = parseAmountToPaise(rawAmount, usePaise);
    if (parsedAmount === null) {
      errors.push({ line, message: `Invalid amount "${rawAmount.trim()}".` });
      continue;
    }

    const rawCategory = categoryIdx !== -1 ? cells[categoryIdx] ?? '' : '';
    const category = stripFormulaPrefix(rawCategory.trim()).trim() || 'Other';
    const rawNote = noteIdx !== -1 ? cells[noteIdx]?.trim() ?? '' : '';
    const note = rawNote ? stripFormulaPrefix(rawNote).trim() || undefined : undefined;
    const timestampMs = dateIdx !== -1 ? parseTimestampMs(cells[dateIdx] ?? '') : undefined;
    const typeVal = typeIdx !== -1 ? (cells[typeIdx] ?? '').trim().toLowerCase() : '';
    // Transfer direction rides on the signed amount (exports sign
    // transfers by isIncome): negative = outgoing, otherwise incoming.
    const isIncome = parsedAmount.isNegative
      ? false
      : typeVal === 'income' || typeVal === 'credit' || typeVal === 'transfer';
    const rawUpiRef = upiRefIdx !== -1 ? cells[upiRefIdx]?.trim() ?? '' : '';
    const upiRef = rawUpiRef ? stripFormulaPrefix(rawUpiRef).trim() || undefined : undefined;
    const rawPaymentMethod = paymentMethodIdx !== -1 ? cells[paymentMethodIdx]?.trim() ?? '' : '';
    const paymentMethod = rawPaymentMethod
      ? stripFormulaPrefix(rawPaymentMethod).trim() || undefined
      : undefined;

    rows.push({
      amountPaise: parsedAmount.amountPaise,
      merchant,
      category,
      note,
      timestampMs,
      isIncome,
      upiRef,
      paymentMethod,
    });
  }

  return { rows, errors };
}
