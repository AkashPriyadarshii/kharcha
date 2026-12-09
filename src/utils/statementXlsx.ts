// XLSX -> CSV-text conversion seam (Batch 9 J2): bytes in, CSV text out.
// The CSV text then runs through the existing parseStatementCsv pipeline
// byte-for-byte, so XLSX imports share CSV parsing, dedupe and preview
// semantics with zero drift (no second parser).
//
// - First sheet only (v1): SheetNames[0] is the statement sheet.
// - SheetJS sheet_to_csv quotes fields containing commas/quotes/newlines;
//   parseStatementCsv's quoting handling already merges those fields back.
// - Atomic: callers get either complete csvText or an error, never partial
//   text. 'no-sheet' = no sheets, or a first sheet with no rows at all.
//   'unreadable' = SheetJS threw (corrupt file, password workbook, ...).

import * as XLSX from 'xlsx';

export function xlsxArrayBufferToCsvText(
  buf: ArrayBuffer | Uint8Array,
): { csvText: string; sheetName: string } | { error: string } {
  try {
    const workbook = XLSX.read(buf, { type: 'array' });
    const sheetName = workbook.SheetNames[0];
    if (!sheetName) return { error: 'no-sheet' };
    const sheet = workbook.Sheets[sheetName];
    if (!sheet) return { error: 'no-sheet' };
    const csvText = XLSX.utils.sheet_to_csv(sheet);
    if (csvText.trim() === '') return { error: 'no-sheet' };
    return { csvText, sheetName };
  } catch {
    return { error: 'unreadable' };
  }
}
