import { isUnsortedTx } from './unsorted.ts';

export type LedgerFilterId = 'all' | 'debit' | 'income' | 'transfer' | 'rupay' | 'lite' | 'review' | 'unsorted';

export type LedgerSortKey = 'newest' | 'oldest' | 'amountDesc' | 'amountAsc' | 'name';

export interface FilterableTransaction {
  id: number;
  merchant: string;
  category: string;
  amountPaise: number;
  isIncome: boolean;
  paymentMethod?: string | null;
  needsReview?: boolean;
  isDeleted?: boolean;
  timestampMs?: number;
  note?: string | null;
  upiRef?: string | null;
}

/**
 * Parses a local-date key (`YYYY-MM-DD`, the calendar screen's
 * `dateKeyLocal` format) to local-midnight ms. Returns null for any
 * malformed/impossible key (incl. overflow dates like 2026-02-31, which
 * Date would silently roll over) so callers can treat it as "no date".
 */
export function parseLedgerDateKey(key: string | null | undefined): number | null {
  if (!key) return null;
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(key);
  if (!m) return null;
  const year = Number(m[1]);
  const month = Number(m[2]);
  const day = Number(m[3]);
  const ms = new Date(year, month - 1, day).getTime();
  if (!Number.isFinite(ms)) return null;
  const d = new Date(ms);
  if (d.getFullYear() !== year || d.getMonth() !== month - 1 || d.getDate() !== day) return null;
  return ms;
}

/** Filters transactions by chip category and multi-token search query. */
export function filterTransactions<T extends FilterableTransaction>(
  transactions: readonly T[],
  query: string,
  activeFilter: LedgerFilterId,
  category?: string | null,
  dateKey?: string | null
): T[] {
  const tokens = query.trim().toLowerCase().split(/\s+/).filter(Boolean);
  // Wave C C2: optional local-date restriction (calendar deep-link). A
  // malformed key parses to null and imposes no restriction; a valid key
  // keeps only rows whose local calendar day matches exactly.
  const dateMs = parseLedgerDateKey(dateKey);
  return transactions.filter((t) => {
    if (dateMs !== null) {
      if (t.timestampMs == null || !Number.isFinite(t.timestampMs)) return false;
      const d = new Date(t.timestampMs);
      const start = new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime();
      if (start !== dateMs) return false;
    }
    if (category && t.category !== category) return false;
    if (activeFilter === 'debit' && t.isIncome) return false;
    if (activeFilter === 'income' && !t.isIncome) return false;
    if (activeFilter === 'transfer' && t.category !== 'Transfer') return false;
    if (activeFilter === 'rupay' && t.paymentMethod !== 'RUPAY_CC') return false;
    if (activeFilter === 'lite' && t.paymentMethod !== 'UPI_LITE') return false;
    if (activeFilter === 'review' && !t.needsReview) return false;
    if (activeFilter === 'unsorted' && !isUnsortedTx({ ...t, timestampMs: t.timestampMs ?? 0 })) return false;
    if (tokens.length === 0) return true;
    const amt = (t.amountPaise / 100).toString();
    const hay = `${t.merchant} ${t.category} ${t.note ?? ''} ${t.upiRef ?? ''} ${amt}`.toLowerCase();
    return tokens.every((tok) => hay.includes(tok));
  });
}

export interface SortableTransaction {
  merchant: string;
  amountPaise: number;
  timestampMs: number;
}

/** Returns a sorted copy of transactions; input is not mutated. Stable on ties. */
export function sortTransactions<T extends SortableTransaction>(
  transactions: readonly T[],
  key: LedgerSortKey
): T[] {
  const copy = [...transactions];
  switch (key) {
    case 'oldest':
      copy.sort((a, b) => a.timestampMs - b.timestampMs);
      break;
    case 'amountDesc':
      copy.sort((a, b) => b.amountPaise - a.amountPaise);
      break;
    case 'amountAsc':
      copy.sort((a, b) => a.amountPaise - b.amountPaise);
      break;
    case 'name':
      copy.sort((a, b) => a.merchant.localeCompare(b.merchant));
      break;
    case 'newest':
    default:
      copy.sort((a, b) => b.timestampMs - a.timestampMs);
      break;
  }
  return copy;
}

/** Prunes selected IDs that are no longer present in the visible transaction list. */
export function reconcileSelectedIds(
  prev: Set<number>,
  visibleTransactions: readonly { id: number }[]
): Set<number> {
  if (prev.size === 0) return prev;
  const visibleIds = new Set(visibleTransactions.map((t) => t.id));
  let changed = false;
  for (const id of prev) {
    if (!visibleIds.has(id)) {
      changed = true;
      break;
    }
  }
  if (!changed) return prev;
  const next = new Set<number>();
  for (const id of prev) {
    if (visibleIds.has(id)) next.add(id);
  }
  return next;
}
