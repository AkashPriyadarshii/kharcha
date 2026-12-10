// Pure statement-import preview (Batch 9 J1b): parsed rows + existing txs
// -> per-row verdicts, no store writes. The commit step re-runs the same
// matching against fresh state, so this preview is safe to compute early
// and discard. Consumes statementTable output as-is (rows only; table-level
// rejections are the caller's concern) and statementDedupe's matcher.
//
// Date rules (parseStatementDateMs):
// - Indian statements are DMY: slash is ALWAYS day-first. MDY slash dates
//   are deliberately unsupported (13/01 parses, 01/13 -> null).
// - Supported: DD/MM/YYYY, DD-MM-YYYY, DD.MM.YYYY (1-2 digit day/month),
//   YYYY-MM-DD (also / or . separators), DD MMM YYYY (English month name or
//   3-letter abbreviation, case-insensitive; space or dash separators).
// - Two-digit years always map to 2000+YY (statements are recent; a 1999
//   statement row would land in 2099 — accepted, documented).
// - Real calendar dates only: the constructed date must round-trip its
//   components, so 31/02 -> null. Anything else -> null.
//
// Reference rule (extractStatementReference), ONE primary rule plus one
// bounded fallback:
// - Primary: a labelled token — UTR / UPI / Ref / Reference (optional "No.")
//   followed by an optional [: # -] separator and an 8+ char alphanumeric
//   token, captured.
// - Fallback: the first standalone alphanumeric token of 12+ chars bounded
//   by non-alphanumerics. False positives here are contained by the
//   matcher's amount + direction + ±3d window requirements.

import type { ParseStatementResult } from './statementTable.ts';
import {
  matchStatementRows,
  type StatementDuplicateVerdict,
  type StatementMatchDraft,
} from './statementDedupe.ts';

export interface PreviewExistingTx {
  id: number | string;
  amountPaise: number;
  isIncome: boolean;
  category: string;
  paymentMethod?: string | null;
  merchant: string;
  note?: string | null;
  upiRef?: string | null;
  timestampMs: number;
  isDeleted?: boolean;
}

export interface DraftTx {
  merchant: string;
  amountPaise: number;
  isIncome: boolean;
  category: string;
  bankName: string | null;
  accountMask: string | null;
  timestampMs: number;
  note: string | null;
}

export type StatementVerdict = 'new' | StatementDuplicateVerdict | 'rejected';

export interface StatementPreviewEntry {
  rowIndex: number;
  dateMs: number | null;
  draft: DraftTx | null;
  verdict: StatementVerdict;
  reason: string | null;
}

export interface StatementPreview {
  entries: StatementPreviewEntry[];
  counts: Record<string, number>;
  newCount: number;
  duplicateCount: number;
  rejectedCount: number;
}

export interface StatementPreviewOpts {
  bankName: string | null;
  accountMask: string | null;
  /** Reserved for the commit step; preview verdicts do not depend on it. */
  nowMs: number;
}

const MONTHS: Record<string, number> = {
  jan: 0, feb: 1, mar: 2, apr: 3, may: 4, jun: 5,
  jul: 6, aug: 7, sep: 8, oct: 9, nov: 10, dec: 11,
};

function fullYear(yearToken: string): number | null {
  if (yearToken.length === 2) return 2000 + Number(yearToken);
  const year = Number(yearToken);
  return year >= 1000 ? year : null;
}

/** Local day-start ms when (year, monthIdx, day) is a real calendar date. */
function dayStartMsOrNull(year: number, monthIdx: number, day: number): number | null {
  if (monthIdx < 0 || monthIdx > 11 || day < 1 || day > 31) return null;
  const d = new Date(year, monthIdx, day);
  if (d.getFullYear() !== year || d.getMonth() !== monthIdx || d.getDate() !== day) return null;
  return d.getTime();
}

/**
 * Local day-start ms for a raw statement date cell, or null when the format
 * is unsupported or the date is not a real calendar date. Slash dates are
 * always DMY (see header comment).
 */
export function parseStatementDateMs(dateRaw: string): number | null {
  const s = dateRaw.trim();
  if (s === '') return null;

  const ymd = s.match(/^(\d{4})[/.\-](\d{1,2})[/.\-](\d{1,2})$/);
  if (ymd) {
    const year = fullYear(ymd[1] as string);
    if (year === null) return null;
    return dayStartMsOrNull(year, Number(ymd[2]) - 1, Number(ymd[3]));
  }

  const dmy = s.match(/^(\d{1,2})[/.\-](\d{1,2})[/.\-](\d{2}|\d{4})$/);
  if (dmy) {
    const year = fullYear(dmy[3] as string);
    if (year === null) return null;
    return dayStartMsOrNull(year, Number(dmy[2]) - 1, Number(dmy[1]));
  }

  const textual = s.match(/^(\d{1,2})[\s\-]+([A-Za-z]+)[\s\-]+(\d{2}|\d{4})$/);
  if (textual) {
    const monthToken = (textual[2] as string).toLowerCase().slice(0, 3);
    const monthIdx = MONTHS[monthToken];
    if (monthIdx === undefined) return null;
    const year = fullYear(textual[3] as string);
    if (year === null) return null;
    return dayStartMsOrNull(year, monthIdx, Number(textual[1]));
  }

  return null;
}

const LABELLED_REFERENCE = /(?:utr|upi|ref(?:erence)?(?:\s*no\.?)?)\s*[:#-]?\s*([A-Za-z0-9]{8,})/i;
const STANDALONE_REFERENCE = /(?:^|[^A-Za-z0-9])([A-Za-z0-9]{12,})(?![A-Za-z0-9])/;

/**
 * Extract a bank reference token from a narration/description, or null.
 * Primary rule: labelled token (UTR/UPI/Ref…); fallback: first standalone
 * 12+ char alphanumeric token.
 */
export function extractStatementReference(description: string): string | null {
  const labelled = description.match(LABELLED_REFERENCE);
  if (labelled) return labelled[1] as string;
  const standalone = description.match(STANDALONE_REFERENCE);
  if (standalone) return standalone[1] as string;
  return null;
}

const MAX_MERCHANT_CHARS = 80;

/**
 * Build the import preview. Pure: inputs are never mutated and nothing is
 * written anywhere. Entries cover `parsed.rows` only, in row order, with
 * each row's original rowIndex preserved.
 *
 * Rejection priority per row: 'bad-date-format' -> 'no-amount' ->
 * 'zero-amount'. Duplicate verdicts come from statementDedupe's tiered
 * claim matcher (each existing tx claimed at most once).
 */
export function buildStatementPreview(
  parsed: ParseStatementResult,
  existingTxs: readonly PreviewExistingTx[],
  opts: StatementPreviewOpts,
): StatementPreview {
  const entries: StatementPreviewEntry[] = [];
  const candidateEntryIndexes: number[] = [];
  const matchDrafts: StatementMatchDraft[] = [];

  for (const row of parsed.rows) {
    const dateMs = parseStatementDateMs(row.dateRaw);
    if (dateMs === null) {
      entries.push({ rowIndex: row.rowIndex, dateMs: null, draft: null, verdict: 'rejected', reason: 'bad-date-format' });
      continue;
    }

    let signed: number | null = row.signedPaise;
    if (signed === null && (row.debitPaise !== null || row.creditPaise !== null)) {
      signed = (row.creditPaise ?? 0) - (row.debitPaise ?? 0);
    }
    if (signed === null) {
      entries.push({ rowIndex: row.rowIndex, dateMs, draft: null, verdict: 'rejected', reason: 'no-amount' });
      continue;
    }
    if (signed === 0) {
      entries.push({ rowIndex: row.rowIndex, dateMs, draft: null, verdict: 'rejected', reason: 'zero-amount' });
      continue;
    }

    const reference = extractStatementReference(row.description);
    const draftTx: DraftTx = {
      merchant: row.description.trim().slice(0, MAX_MERCHANT_CHARS),
      amountPaise: Math.abs(signed),
      isIncome: signed > 0,
      category: 'Other',
      bankName: opts.bankName,
      accountMask: opts.accountMask,
      timestampMs: dateMs,
      note: reference,
    };

    candidateEntryIndexes.push(entries.length);
    matchDrafts.push({
      dateMs,
      amountPaise: draftTx.amountPaise,
      isIncome: draftTx.isIncome,
      merchant: draftTx.merchant,
      reference,
    });
    entries.push({ rowIndex: row.rowIndex, dateMs, draft: draftTx, verdict: 'new', reason: null });
  }

  const matches = matchStatementRows(matchDrafts, existingTxs);
  for (const [draftIndex, verdict] of matches) {
    const entryIndex = candidateEntryIndexes[draftIndex] as number;
    const entry = entries[entryIndex] as StatementPreviewEntry;
    entries[entryIndex] = { ...entry, verdict };
  }

  const counts: Record<string, number> = {
    new: 0,
    'duplicate-hash': 0,
    'duplicate-reference': 0,
    'duplicate-amount-date': 0,
    rejected: 0,
  };
  for (const entry of entries) {
    counts[entry.verdict] = (counts[entry.verdict] ?? 0) + 1;
  }

  return {
    entries,
    counts,
    newCount: counts.new as number,
    duplicateCount:
      (counts['duplicate-hash'] as number) +
      (counts['duplicate-reference'] as number) +
      (counts['duplicate-amount-date'] as number),
    rejectedCount: counts.rejected as number,
  };
}
