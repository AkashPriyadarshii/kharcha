// Pure transactions export builders (Batch 9 J4a): store txs -> human CSV or
// JSON strings for a local file. This is NOT the backup payload
// (storeHelpers.buildBackupPayload carries settings + raw transactions for
// restore); an export is a read-only, human-readable snapshot of real amounts
// (stealth mode is display-only and never applied here).
//
// Decisions (all tested):
// - Deleted transactions are EXCLUDED from every export entirely: neither
//   builder emits them, so an exported row always has deleted 'no'.
//   txToExportRow still reports 'yes' for a deleted tx called directly.
// - Ranges are local calendar buckets anchored on nowMs: 'this-month' is
//   [start of now's month, start of next month); 'last-3-months' is the same
//   month plus the two before it. A future-dated tx inside the current month
//   is included; 'all' has no date bounds. Non-finite timestamps are dropped.
// - Rows are sorted timestampMs ascending, ties broken by id ascending.
// - Amounts are exact decimal rupees from integer paise (2dp, no grouping):
//   expense '-', income '+', transfer signed by isIncome; zero is '0.00'
//   with no sign. A negative amountPaise contributes its magnitude.
// - CSV quoting mirrors statementTable's RFC-4180 rules: a cell is quoted
//   only when it contains a comma, quote or newline; quotes double up.
// - Spreadsheet formula-injection defence (CSV builder only, JSON is
//   untouched): the TEXT cells merchant, category, bank_name, account_mask,
//   note, payment_method and upi_ref whose trimmed value starts with =, +,
//   -, @, tab or carriage return are prefixed with a single quote `'`
//   before quoting, so a spreadsheet opens them as text, never as a
//   formula. Amount cells are EXEMPT (per-column-type guard): a negative
//   expense amount keeps its leading '-' and an income amount keeps its
//   leading '+'.
// - The amount column is headed `amount_inr` (not `amount_rupees`) so an
//   exported CSV pasted into the Settings CSV importer (csvImport.ts,
//   which accepts amount_inr/amount/rupees) round-trips instead of
//   failing its required-column check. payment_method/upi_ref are emitted
//   as trailing columns (also importer-compatible by header name) so
//   exports preserve them.

export type ExportRange = 'this-month' | 'last-3-months' | 'all';

export type ExportTxType = 'expense' | 'income' | 'transfer';

export interface ExportTxLike {
  id: number;
  amountPaise: number;
  merchant: string;
  category: string;
  isIncome: boolean;
  timestampMs: number;
  bankName?: string | null;
  accountMask?: string | null;
  note?: string | null;
  paymentMethod?: string | null;
  upiRef?: string | null;
  isDeleted?: boolean;
}

export interface ExportRow {
  id: number;
  dateIso: string;
  merchant: string;
  category: string;
  type: ExportTxType;
  amountRupees: string;
  bankName: string;
  accountMask: string;
  note: string;
  paymentMethod: string;
  upiRef: string;
  deleted: 'yes' | 'no';
}

export const EXPORT_CSV_HEADER =
  'id,date,merchant,category,type,amount_inr,bank_name,account_mask,note,deleted,payment_method,upi_ref';

function pad2(n: number): string {
  return String(n).padStart(2, '0');
}

/** Local YYYY-MM-DDTHH:mm:ss for a valid timestamp; '' when not finite. */
function toLocalIso(timestampMs: number): string {
  if (!Number.isFinite(timestampMs)) return '';
  const d = new Date(timestampMs);
  return (
    `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}` +
    `T${pad2(d.getHours())}:${pad2(d.getMinutes())}:${pad2(d.getSeconds())}`
  );
}

function exportTypeOf(tx: ExportTxLike): ExportTxType {
  const category = typeof tx.category === 'string' ? tx.category.trim() : '';
  // Same transfer predicate as accountBalance.ts: legacy rows stored
  // before the native category override carry paymentMethod TRANSFER.
  if (category === 'Transfer' || tx.paymentMethod === 'TRANSFER') return 'transfer';
  return tx.isIncome ? 'income' : 'expense';
}

/** Exact signed decimal rupees from paise: -1.05 / +2.50 / 0.00 (zero unsigned). */
function formatAmountRupees(tx: ExportTxLike): string {
  const raw = Number.isFinite(tx.amountPaise) ? Math.round(tx.amountPaise) : 0;
  const magnitude = Math.abs(raw);
  if (magnitude === 0) return '0.00';
  const rupees = Math.floor(magnitude / 100);
  const paise = magnitude % 100;
  const positive = exportTypeOf(tx) === 'income' || tx.isIncome;
  return `${positive ? '+' : '-'}${rupees}.${pad2(paise)}`;
}

export function txToExportRow(tx: ExportTxLike): ExportRow {
  return {
    id: tx.id,
    dateIso: toLocalIso(tx.timestampMs),
    merchant: tx.merchant ?? '',
    category: tx.category ?? '',
    type: exportTypeOf(tx),
    amountRupees: formatAmountRupees(tx),
    bankName: tx.bankName ?? '',
    accountMask: tx.accountMask ?? '',
    note: tx.note ?? '',
    paymentMethod: tx.paymentMethod ?? '',
    upiRef: tx.upiRef ?? '',
    deleted: tx.isDeleted ? 'yes' : 'no',
  };
}

/**
 * Transactions inside `range` for anchor `nowMs`: deleted and non-finite
 * timestamps dropped, sorted timestampMs asc then id asc. Input untouched.
 */
export function filterExportRange(
  txs: readonly ExportTxLike[],
  range: ExportRange,
  nowMs: number,
): ExportTxLike[] {
  if (!Array.isArray(txs)) return [];
  const anchor = Number.isFinite(nowMs) ? nowMs : Date.now();
  const d = new Date(anchor);
  const monthStart = new Date(d.getFullYear(), d.getMonth(), 1).getTime();
  const nextMonthStart = new Date(d.getFullYear(), d.getMonth() + 1, 1).getTime();
  let fromMs = Number.NEGATIVE_INFINITY;
  if (range === 'this-month') {
    fromMs = monthStart;
  } else if (range === 'last-3-months') {
    fromMs = new Date(d.getFullYear(), d.getMonth() - 2, 1).getTime();
  }
  const toMs = range === 'all' ? Number.POSITIVE_INFINITY : nextMonthStart;

  return txs
    .filter(
      (tx) =>
        tx != null &&
        !tx.isDeleted &&
        Number.isFinite(tx.timestampMs) &&
        tx.timestampMs >= fromMs &&
        tx.timestampMs < toMs,
    )
    .slice()
    .sort((a, b) => a.timestampMs - b.timestampMs || a.id - b.id);
}

function escapeCsvCell(value: string): string {
  if (/[",\r\n]/.test(value)) {
    return `"${value.replace(/"/g, '""')}"`;
  }
  return value;
}

/**
 * Formula-injection guard for TEXT cells only: prefix `'` when the trimmed
 * value starts with =, +, -, @, tab or carriage return. A leading tab/CR
 * is itself a trigger (it is trimmed away by `.trim()`, so it is checked on
 * the raw value first). Applied before CSV quoting; never applied to
 * amount/id/date cells.
 */
function guardFormulaCell(value: string): string {
  if (/^[\t\r]/.test(value) || /^[=+\-@]/.test(value.trim())) {
    return `'${value}`;
  }
  return value;
}

function csvLine(row: ExportRow): string {
  // Per-column-type guard: merchant/category/bank_name/account_mask/note/
  // payment_method/upi_ref are guarded text (account_mask can carry any
  // restored string, e.g. '=1+1'); amount (and id/date/type/deleted) are
  // exempt, so '-1.05' / '+1.05' amounts are never prefixed.
  return [
    escapeCsvCell(String(row.id)),
    escapeCsvCell(row.dateIso),
    escapeCsvCell(guardFormulaCell(row.merchant)),
    escapeCsvCell(guardFormulaCell(row.category)),
    escapeCsvCell(row.type),
    escapeCsvCell(row.amountRupees),
    escapeCsvCell(guardFormulaCell(row.bankName)),
    escapeCsvCell(guardFormulaCell(row.accountMask)),
    escapeCsvCell(guardFormulaCell(row.note)),
    escapeCsvCell(row.deleted),
    escapeCsvCell(guardFormulaCell(row.paymentMethod)),
    escapeCsvCell(guardFormulaCell(row.upiRef)),
  ].join(',');
}

/** CSV for `range` (filtered internally); empty range -> header-only string. */
export function buildExportCsv(
  txs: readonly ExportTxLike[],
  range: ExportRange,
  nowMs: number = Date.now(),
): { csv: string; rowCount: number } {
  const rows = filterExportRange(txs, range, nowMs).map(txToExportRow);
  return {
    csv: [EXPORT_CSV_HEADER, ...rows.map(csvLine)].join('\n'),
    rowCount: rows.length,
  };
}

/**
 * JSON envelope for `range` (filtered internally). Stable key order:
 * exportedAtMs, range, transactions. Pretty-printed with 2-space indent.
 */
export function buildExportJson(
  txs: readonly ExportTxLike[],
  range: ExportRange,
  nowMs: number = Date.now(),
): { json: string; rowCount: number } {
  const exportedAtMs = Number.isFinite(nowMs) ? nowMs : Date.now();
  const rows = filterExportRange(txs, range, exportedAtMs).map(txToExportRow);
  const payload = {
    exportedAtMs,
    range,
    transactions: rows,
  };
  return { json: JSON.stringify(payload, null, 2), rowCount: rows.length };
}
