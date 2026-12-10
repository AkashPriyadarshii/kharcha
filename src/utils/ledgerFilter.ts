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

/** Filters transactions by chip category and multi-token search query. */
export function filterTransactions<T extends FilterableTransaction>(
  transactions: readonly T[],
  query: string,
  activeFilter: LedgerFilterId,
  category?: string | null
): T[] {
  const tokens = query.trim().toLowerCase().split(/\s+/).filter(Boolean);
  return transactions.filter((t) => {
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
