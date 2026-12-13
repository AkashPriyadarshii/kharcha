// Pure sheet/column picking logic for spreadsheet statement imports:
// sheet enumeration, deterministic default selection, and manual column
// mapping validation/application. No store or UI code lives here.
//
// - candidatesFromCsvSheets turns per-sheet CSV text (from any source)
//   into SheetCandidate metadata: workbook order preserved, `mappable`
//   means the standard header mapping in statementTable.ts recognizes the
//   sheet, `headerRow` is kept so the UI can offer column mapping for
//   sheets the standard mapping rejects.
// - Default selection is deterministic: first MAPPABLE sheet in workbook
//   order (the same first-mappable rule statementXlsx.ts has always used),
//   else the first sheet with a usable header (>= 3 non-empty cells — the
//   minimum a Date + Description + Amount mapping needs), else null.
// - Manual column mapping reuses the existing pipeline: a validated draft
//   is rewritten to canonical header names and re-parsed with
//   parseStatementCsv, so amount/date row semantics never drift.
//   Validation rejects missing required roles, out-of-range or duplicated
//   columns, and a signed Amount combined with Debit/Credit columns.

// Lazy dynamic import: SheetJS (~882KB) evaluates only when an .xlsx
// file is actually picked, not on every import-screen mount. Metro
// defers evaluation of import() targets; node ESM tests import fine.
type XlsxModule = typeof import('xlsx');
let cachedXlsx: XlsxModule | null = null;
async function loadXlsx(): Promise<XlsxModule> {
  if (!cachedXlsx) {
    // eslint-disable-next-line import/first -- intentional deferred eval
    cachedXlsx = (await import('xlsx')) as XlsxModule;
  }
  return cachedXlsx;
}
import {
  mapStatementHeaders,
  parseCsvText,
  parseStatementCsv,
  type ParseStatementResult,
  type StatementHeaderMapping,
} from './statementTable.ts';

export interface SheetCandidate {
  name: string;
  csvText: string;
  headerRow: string[];
  mappable: boolean;
  dataRows: number;
}

export type ColumnRole =
  | 'dateCol'
  | 'descriptionCol'
  | 'debitCol'
  | 'creditCol'
  | 'signedAmountCol'
  | 'balanceCol';

export const COLUMN_ROLES: ColumnRole[] = [
  'dateCol',
  'descriptionCol',
  'debitCol',
  'creditCol',
  'signedAmountCol',
  'balanceCol',
];

export interface ColumnMappingDraft {
  dateCol: number | null;
  descriptionCol: number | null;
  debitCol: number | null;
  creditCol: number | null;
  signedAmountCol: number | null;
  balanceCol: number | null;
}

export type ColumnMappingValidation =
  | { ok: true; mapping: StatementHeaderMapping }
  | { ok: false; error: string };

export function candidatesFromCsvSheets(
  sheets: readonly { name: string; csvText: string }[],
): SheetCandidate[] {
  return sheets.map(({ name, csvText }) => {
    const table = parseCsvText(csvText);
    const headerRow = table.length > 0 ? table[0] : [];
    const mappable = mapStatementHeaders(headerRow) !== null;
    let dataRows: number;
    if (mappable) {
      dataRows = parseStatementCsv(csvText).totalDataRows;
    } else {
      dataRows = 0;
      for (let r = 1; r < table.length; r += 1) {
        if (!table[r].every((c) => c.trim() === '')) dataRows += 1;
      }
    }
    return { name, csvText, headerRow, mappable, dataRows };
  });
}

export async function listXlsxSheetCandidates(
  buf: ArrayBuffer | Uint8Array,
): Promise<{ candidates: SheetCandidate[] } | { error: 'no-sheet' | 'unreadable' }> {
  try {
    const XLSX = await loadXlsx();
    const workbook = XLSX.read(buf, { type: 'array', dateNF: 'yyyy-mm-dd' });
    const sheets: { name: string; csvText: string }[] = [];
    for (const sheetName of workbook.SheetNames) {
      const sheet = workbook.Sheets[sheetName];
      if (!sheet) continue;
      sheets.push({ name: sheetName, csvText: XLSX.utils.sheet_to_csv(sheet) });
    }
    const candidates = candidatesFromCsvSheets(sheets);
    if (candidates.length === 0) return { error: 'no-sheet' };
    if (!candidates.some((c) => c.mappable) && usableHeaderSheets(candidates).length === 0) {
      return { error: 'no-sheet' };
    }
    return { candidates };
  } catch {
    return { error: 'unreadable' };
  }
}

export function mappableSheets(candidates: readonly SheetCandidate[]): SheetCandidate[] {
  return candidates.filter((c) => c.mappable);
}

export function usableHeaderSheets(candidates: readonly SheetCandidate[]): SheetCandidate[] {
  return candidates.filter((c) => c.headerRow.filter((h) => h.trim() !== '').length >= 3);
}

// validateColumnMapping needs date + description + amount on distinct
// in-range columns, so a sheet with <3 headers can never validate.
export function isSheetManuallyMappable(
  candidate: Pick<SheetCandidate, 'headerRow'>,
): boolean {
  return candidate.headerRow.length >= 3;
}

export function needsSheetPicker(candidates: readonly SheetCandidate[]): boolean {
  return mappableSheets(candidates).length > 1;
}

export function defaultSheetCandidate(
  candidates: readonly SheetCandidate[],
): SheetCandidate | null {
  const mappable = mappableSheets(candidates);
  if (mappable.length > 0) return mappable[0];
  const usable = usableHeaderSheets(candidates);
  return usable.length > 0 ? usable[0] : null;
}

export function initialColumnDraft(headerRow: readonly string[]): ColumnMappingDraft {
  const mapping = mapStatementHeaders([...headerRow]);
  if (mapping === null) {
    return {
      dateCol: null,
      descriptionCol: null,
      debitCol: null,
      creditCol: null,
      signedAmountCol: null,
      balanceCol: null,
    };
  }
  return { ...mapping };
}

export function assignColumnToRole(
  draft: ColumnMappingDraft,
  role: ColumnRole,
  col: number | null,
): ColumnMappingDraft {
  const next: ColumnMappingDraft = { ...draft };
  if (col !== null) {
    for (const other of COLUMN_ROLES) {
      if (other !== role && next[other] === col) next[other] = null;
    }
  }
  next[role] = col;
  return next;
}

export function validateColumnMapping(
  headerRow: readonly string[],
  draft: ColumnMappingDraft,
): ColumnMappingValidation {
  if (draft.dateCol === null) return { ok: false, error: 'missing-date' };
  if (draft.descriptionCol === null) return { ok: false, error: 'missing-description' };
  if (draft.debitCol === null && draft.creditCol === null && draft.signedAmountCol === null) {
    return { ok: false, error: 'missing-amount' };
  }
  const assigned = COLUMN_ROLES.map((role) => draft[role]).filter(
    (col): col is number => col !== null,
  );
  for (const col of assigned) {
    if (!Number.isInteger(col) || col < 0 || col >= headerRow.length) {
      return { ok: false, error: 'out-of-range' };
    }
  }
  if (new Set(assigned).size !== assigned.length) {
    return { ok: false, error: 'duplicate-column' };
  }
  if (
    draft.signedAmountCol !== null &&
    (draft.debitCol !== null || draft.creditCol !== null)
  ) {
    return { ok: false, error: 'conflicting-amount' };
  }
  return {
    ok: true,
    mapping: {
      dateCol: draft.dateCol,
      descriptionCol: draft.descriptionCol,
      debitCol: draft.debitCol,
      creditCol: draft.creditCol,
      balanceCol: draft.balanceCol,
      signedAmountCol: draft.signedAmountCol,
    },
  };
}

const CANONICAL_HEADERS: Partial<Record<ColumnRole, string>> = {
  dateCol: 'Date',
  descriptionCol: 'Description',
  debitCol: 'Debit',
  creditCol: 'Credit',
  signedAmountCol: 'Amount',
  balanceCol: 'Balance',
};

function csvEscape(field: string): string {
  return /[",\r\n]/.test(field) ? `"${field.replace(/"/g, '""')}"` : field;
}

export function parseStatementCsvWithMapping(
  csvText: string,
  draft: ColumnMappingDraft,
): ParseStatementResult | null {
  const table = parseCsvText(csvText);
  if (table.length === 0) return null;
  const validated = validateColumnMapping(table[0], draft);
  if (!validated.ok) return null;
  const mapping = validated.mapping;
  const headerRow = table[0].map((_, i) => {
    for (const role of COLUMN_ROLES) {
      if (mapping[role] === i && CANONICAL_HEADERS[role]) return CANONICAL_HEADERS[role] as string;
    }
    return `Column${i + 1}`;
  });
  const rebuilt = [headerRow, ...table.slice(1)]
    .map((row) => row.map(csvEscape).join(','))
    .join('\n');
  return parseStatementCsv(rebuilt);
}
