/**
 * CSV file-picker core + rejected-row fix helpers (phase 1; UI wiring in
 * ProfileSettingsSections phase 2).
 *
 * Phase-2 wiring: the CSV block calls `pickCsvText()` from a "Choose CSV
 * file" button next to the paste input (feeding the returned text into the
 * existing csvText state / preview and showing `csvFileNameLabel(name)`),
 * and `applyRowFixAndReparse()` from an inline per-row fix editor (apply
 * the replacement to the rejected source, then re-run
 * parseTransactionsCsv — the fresh parse is the source of truth).
 *
 * Platform branches mirror EncryptedBackupSheet's file-pick flow exactly
 * (same DocumentPicker / File / fetch pattern): on web the picked asset is
 * read with `fetch(asset.uri)`, on native with `new File(asset.uri).text()`
 * from expo-file-system. The native modules are lazy-required inside
 * `pickCsvText` (same precedent as backupCrypto.ts) so this file can be
 * imported by `node --test` for the pure helpers below without pulling in
 * React Native / Expo native modules.
 *
 * Size cap: this picker intentionally returns the raw file text uncapped.
 * `parseTransactionsCsv` in csvImport.ts already enforces MAX_CSV_CHARS
 * (1,000,000) and reports an over-cap error, so oversized picks surface
 * through the existing parse error path instead of being silently
 * truncated here.
 */

import {
  parseTransactionsCsv,
  type CsvImportResult,
  type ParsedCsvTransaction,
} from './csvImport.ts';

const CSV_READ_ERROR = 'Could not read that file — choose the CSV file again, or paste its rows instead.';
export const DEFAULT_CSV_FILE_LABEL = 'Selected CSV';

/** Raw text of a picked CSV plus the asset's file name ('' when unnamed). */
export interface PickedCsvFile {
  text: string;
  name: string;
}

/**
 * Opens the system document picker for a CSV-ish file and returns its raw
 * text plus the asset file name (`asset.name ?? ''`, for
 * `csvFileNameLabel`), or `null` when the user cancels (or no asset comes
 * back). Throws a user-safe Error (CSV_READ_ERROR) when the
 * pick or the read fails; native error details are deliberately not leaked
 * to the UI.
 *
 * Type set: 'text/csv' + 'text/plain' (the text type the encrypted-backup
 * flow uses) plus the any-type wildcard — per expo-document-picker's
 * DocumentPickerOptions
 * (`type` accepts MIME strings and wildcards). The wildcard matters on
 * Android, where .csv files are often served as application/octet-stream
 * or an unknown type and would otherwise be greyed out; content validity
 * is enforced afterwards by parseTransactionsCsv, not by the picker.
 *
 * copyToCacheDirectory is true (as in EncryptedBackupSheet) even though
 * false would avoid a copy: the native read below goes through
 * `new File(asset.uri).text()`, which needs the cache copy to read
 * Android `content://` URIs reliably.
 */
export async function pickCsvText(): Promise<PickedCsvFile | null> {
  try {
    // Lazy requires: top-level native imports would break `node --test`
    // importing this file for the pure helpers (see backupCrypto.ts).
    // eslint-disable-next-line @typescript-eslint/no-require-imports
    const DocumentPicker = require('expo-document-picker') as typeof import('expo-document-picker');
    // eslint-disable-next-line @typescript-eslint/no-require-imports
    const { File } = require('expo-file-system') as typeof import('expo-file-system');
    // eslint-disable-next-line @typescript-eslint/no-require-imports
    const { Platform } = require('react-native') as typeof import('react-native');

    const result = await DocumentPicker.getDocumentAsync({
      type: ['text/csv', 'text/plain', '*/*'],
      copyToCacheDirectory: true,
      multiple: false,
    });
    if (result.canceled) return null;
    const asset = result.assets[0];
    if (!asset) return null;

    let text: string;
    if (Platform.OS === 'web') {
      const response = await fetch(asset.uri);
      if (!response.ok) throw new Error(CSV_READ_ERROR);
      text = await response.text();
    } else {
      text = await new File(asset.uri).text();
    }
    // Raw text, uncapped by design — parseTransactionsCsv enforces
    // MAX_CSV_CHARS on the next step (see header comment).
    return { text, name: asset.name ?? '' };
  } catch {
    throw new Error(CSV_READ_ERROR);
  }
}

/**
 * Display label for a chosen file: the trimmed basename, so both
 * '/storage/.../statement.csv' and 'C:\\...\\statement.csv' show as
 * 'statement.csv'. Falls back to DEFAULT_CSV_FILE_LABEL when the name is
 * missing, blank, or has no basename (e.g. 'folder/').
 */
export function csvFileNameLabel(name: string | undefined): string {
  if (!name) return DEFAULT_CSV_FILE_LABEL;
  const base = name.trim().split(/[\\/]/).pop()?.trim() ?? '';
  return base || DEFAULT_CSV_FILE_LABEL;
}

/**
 * Splits source into physical lines on CRLF, LF, or bare CR (CRLF counts
 * as one break) — the same /\r\n|\n|\r/ semantics formatCsvErrorReport
 * uses to index source lines, so line numbers line up with parser errors.
 * Follows String.split semantics: '' yields [''] and a trailing line
 * ending yields a trailing '' element.
 */
export function splitCsvPhysicalLines(source: string): string[] {
  return source.split(/\r\n|\n|\r/);
}

function dominantEol(source: string): string {
  const crlf = (source.match(/\r\n/g) ?? []).length;
  const lfOnly = (source.match(/\n/g) ?? []).length - crlf;
  const crOnly = (source.match(/\r/g) ?? []).length - crlf;
  if (crlf > 0 && crlf >= lfOnly && crlf >= crOnly) return '\r\n';
  if (lfOnly > 0 && lfOnly >= crOnly) return '\n';
  if (crOnly > 0) return '\r';
  return '\n';
}

/**
 * Replaces one physical line (1-based, matching CsvParseError.line) in
 * `source` with `replacementLine`, joining with the source's dominant
 * line ending (CRLF/LF/CR by majority, ties prefer CRLF, then LF; a
 * single-line source defaults to '\n'). Pure and total: a non-integer or
 * out-of-range line returns `source` unchanged, and `replacementLine` is
 * inserted verbatim (no CSV escaping — the caller supplies the raw line
 * text and re-parsing validates it). Lines are split with
 * splitCsvPhysicalLines semantics, so a trailing line ending (and the
 * empty final element it produces) is preserved.
 */
export function rejectedRowFixText(source: string, errorLine: number, replacementLine: string): string {
  if (!Number.isInteger(errorLine)) return source;
  const lines = splitCsvPhysicalLines(source);
  if (errorLine < 1 || errorLine > lines.length) return source;
  lines[errorLine - 1] = replacementLine;
  return lines.join(dominantEol(source));
}

/** Result of applying one rejected-row fix and re-parsing the source. */
export interface RowFixReparse {
  /** Source with the one physical line replaced (unchanged when out of range). */
  fixed: string;
  /** Fresh parse of `fixed` — the source of truth for rows/errors after a save. */
  result: CsvImportResult;
}

/**
 * Applies `replacementLine` at `errorLine` (1-based physical line, matching
 * CsvParseError.line) via `rejectedRowFixText`, then re-parses the fixed
 * source with `parseTransactionsCsv`. Callers must refresh their rejected
 * rows from `result.errors`, never from the pre-fix list: a multiline
 * quoted row reports its starting line, so replacing that one physical
 * line can leave continuation lines that re-parse surfaces as fresh
 * errors. An out-of-range line is a no-op (`fixed === source`, `result`
 * equals parsing `source`).
 */
export function applyRowFixAndReparse(
  source: string,
  errorLine: number,
  replacementLine: string,
): RowFixReparse {
  const fixed = rejectedRowFixText(source, errorLine, replacementLine);
  return { fixed, result: parseTransactionsCsv(fixed) };
}

function parsedRowKey(row: ParsedCsvTransaction): string {
  return JSON.stringify([
    row.amountPaise,
    row.merchant,
    row.category,
    row.note ?? '',
    row.timestampMs ?? '',
    row.isIncome ?? false,
    row.upiRef ?? '',
    row.paymentMethod ?? '',
  ]);
}

/**
 * Rows present in `after` beyond the multiset of rows in `before`, in
 * `after` order. This is the post-import row-fix import set: after a first
 * import, the already-valid rows in the fixed source were imported, so
 * re-importing the whole fixed parse would duplicate them. Diffing the
 * pre-fix parse against the post-fix parse (multiset, so a fix that
 * legitimately duplicates an existing row still counts the new copy)
 * yields exactly the rows the fix made valid.
 */
export function newlyValidRowsAfterFix(
  before: CsvImportResult,
  after: CsvImportResult,
): ParsedCsvTransaction[] {
  const remaining = new Map<string, number>();
  for (const row of before.rows) {
    const key = parsedRowKey(row);
    remaining.set(key, (remaining.get(key) ?? 0) + 1);
  }
  const newly: ParsedCsvTransaction[] = [];
  for (const row of after.rows) {
    const key = parsedRowKey(row);
    const count = remaining.get(key) ?? 0;
    if (count > 0) {
      remaining.set(key, count - 1);
    } else {
      newly.push(row);
    }
  }
  return newly;
}
