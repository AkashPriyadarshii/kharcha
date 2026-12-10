// XLSX -> CSV-text conversion seam (Batch 9 J2): bytes in, CSV text out.
// The CSV text then runs through the existing parseStatementCsv pipeline
// byte-for-byte, so XLSX imports share CSV parsing, dedupe and preview
// semantics with zero drift (no second parser).
//
// - Sheet picking: iterate ALL sheets in workbook order and return the
//   FIRST sheet whose sheet_to_csv parses (via parseStatementCsv) to a
//   non-null header mapping — i.e. the first MAPPABLE statement sheet.
//   Cover/instruction sheets and blank sheets are skipped, so a workbook
//   shaped [Cover, Statement] converts the Statement sheet. If no sheet
//   is mappable the result is { error: 'no-sheet' }.
// - Numeric Excel dates are normalized with dateNF 'yyyy-mm-dd' at read
//   time: a serial cell formatted m/d/yy would otherwise reach
//   sheet_to_csv as "2/1/26" (MDY) and the DMY statement parser would
//   swap it to Jan 2 (or reject Feb 13 outright).
// - SheetJS sheet_to_csv quotes fields containing commas/quotes/newlines;
//   parseStatementCsv's quoting handling already merges those fields back.
// - Atomic: callers get either complete csvText or an error, never partial
//   text. 'no-sheet' = no sheets, or no sheet with a mappable header.
//   'unreadable' = SheetJS threw (corrupt file, password workbook, ...).

import * as XLSX from 'xlsx';
import { parseStatementCsv } from './statementTable.ts';

export function xlsxArrayBufferToCsvText(
  buf: ArrayBuffer | Uint8Array,
): { csvText: string; sheetName: string } | { error: string } {
  try {
    const workbook = XLSX.read(buf, { type: 'array', dateNF: 'yyyy-mm-dd' });
    for (const sheetName of workbook.SheetNames) {
      const sheet = workbook.Sheets[sheetName];
      if (!sheet) continue;
      const csvText = XLSX.utils.sheet_to_csv(sheet);
      if (csvText.trim() === '') continue;
      if (parseStatementCsv(csvText).header === null) continue;
      return { csvText, sheetName };
    }
    return { error: 'no-sheet' };
  } catch {
    return { error: 'unreadable' };
  }
}
