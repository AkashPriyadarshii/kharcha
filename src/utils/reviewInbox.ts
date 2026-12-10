/**
 * Unified review inbox v0 merge (pure): ledger Review txs + balance
 * discrepancies + pending unrecognized messages into one sorted list.
 *
 * Ids are stable `${source}:${refId}` strings. Repeated refs within the
 * same source dedupe (first occurrence wins); the same transaction may
 * legitimately appear once per source (e.g. balance + review).
 *
 * Balance ref format: when a txId is present, the ref is namespaced
 * `balance-tx:${txId}` (full id `balance:balance-tx:<txId>`). Without a
 * txId (null/omitted reporter in the producer), the fallback ref is
 * namespaced `balance-fallback:${key}@${atMs}#delta=${deltaPaise}#expected=${expectedPaise}#reported=${reportedPaise}`
 * (full id `balance:balance-fallback:...`), with missing key as '' and
 * missing/non-finite numerics as 0. The distinct namespaces make the
 * full-id prefixes differ (`balance:balance-tx:...` vs
 * `balance:balance-fallback:...`), so no txId content — however crafted —
 * can collide with a fallback ref and spoof/dedupe a genuine fallback
 * row. The numeric discriminators keep distinct discrepancies on
 * the same account at the same instant from collapsing into one deduped
 * item; an exact repeat of every field still dedupes.
 *
 * Order (scout memo A1): balance-mismatch group first, then needsReview,
 * then unparsed. Within a group: newest first (timestampMs desc), ties
 * broken by stable id ascending — deterministic regardless of input order.
 *
 * Amounts stay raw paise numbers here; formatting and stealth masking are
 * presentation concerns owned by the screen layer.
 */

export type ReviewInboxSource = 'balance' | 'review' | 'unparsed';

export interface ReviewInboxTxLike {
  id: number;
  amountPaise?: number | null;
  merchant?: string | null;
  category?: string | null;
  isIncome?: boolean | null;
  needsReview?: boolean | null;
  isDeleted?: boolean | null;
  sender?: string | null;
  timestampMs?: number | null;
}

export interface ReviewInboxBalanceLike {
  txId?: string | number | null;
  key?: string | null;
  expectedPaise?: number | null;
  reportedPaise?: number | null;
  deltaPaise?: number | null;
  atMs?: number | null;
}

export interface ReviewInboxUnrecognizedLike {
  id: number;
  sender?: string | null;
  body?: string | null;
  receivedMs?: number | null;
  status?: string | null;
}

export interface ReviewInboxItem {
  /** Stable `${source}:${refId}` (e.g. `review:42`). */
  id: string;
  source: ReviewInboxSource;
  refId: string;
  /** Numeric transaction id when known (balance rows may lack one). */
  txId: number | null;
  timestampMs: number;
  title: string;
  category: string | null;
  sender: string | null;
  /** Raw paise; null when the source carries no amount (unparsed, unmatched balance). */
  amountPaise: number | null;
  isIncome: boolean | null;
  expectedPaise: number | null;
  reportedPaise: number | null;
  deltaPaise: number | null;
  /** Raw message excerpt; only unrecognized rows carry one. */
  body: string | null;
}

export interface ReviewInboxSources {
  transactions?: readonly ReviewInboxTxLike[] | null;
  balanceDiscrepancies?: readonly ReviewInboxBalanceLike[] | null;
  unrecognized?: readonly ReviewInboxUnrecognizedLike[] | null;
}

const SOURCE_PRIORITY: Record<ReviewInboxSource, number> = {
  balance: 0,
  review: 1,
  unparsed: 2,
};

function finiteOrNull(value: unknown): number | null {
  return typeof value === 'number' && Number.isFinite(value) ? value : null;
}

function finiteOrZero(value: unknown): number {
  return typeof value === 'number' && Number.isFinite(value) ? value : 0;
}

function textOrNull(value: unknown): string | null {
  return typeof value === 'string' && value !== '' ? value : null;
}

function makeItem(
  source: ReviewInboxSource,
  refId: string,
  fields: Partial<Omit<ReviewInboxItem, 'id' | 'source' | 'refId'>>,
): ReviewInboxItem {
  return {
    id: `${source}:${refId}`,
    source,
    refId,
    txId: null,
    timestampMs: 0,
    title: 'Unknown',
    category: null,
    sender: null,
    amountPaise: null,
    isIncome: null,
    expectedPaise: null,
    reportedPaise: null,
    deltaPaise: null,
    body: null,
    ...fields,
  };
}

export function mergeReviewInbox(sources: ReviewInboxSources | null = {}): ReviewInboxItem[] {
  const input = sources && typeof sources === 'object' ? sources : {};
  const transactions = Array.isArray(input.transactions) ? input.transactions : [];
  const discrepancies = Array.isArray(input.balanceDiscrepancies) ? input.balanceDiscrepancies : [];
  const unrecognized = Array.isArray(input.unrecognized) ? input.unrecognized : [];

  const byId = new Map<string, ReviewInboxItem>();
  const add = (item: ReviewInboxItem) => {
    if (!byId.has(item.id)) byId.set(item.id, item);
  };

  // Transaction lookup (first wins) for balance enrichment and review rows.
  const txById = new Map<string, ReviewInboxTxLike>();
  for (const tx of transactions) {
    if (!tx || typeof tx !== 'object') continue;
    const txId = finiteOrNull(tx.id);
    if (txId === null) continue;
    const key = String(txId);
    if (!txById.has(key)) txById.set(key, tx);
  }

  for (const d of discrepancies) {
    if (!d || typeof d !== 'object') continue;
    const rawTxId = d.txId;
    const hasRef = rawTxId != null && String(rawTxId) !== '';
    const atMs = finiteOrZero(d.atMs);
    const refId = hasRef
      ? `balance-tx:${String(rawTxId)}`
      : `balance-fallback:${textOrNull(d.key) ?? ''}@${atMs}#delta=${finiteOrZero(d.deltaPaise)}#expected=${finiteOrZero(d.expectedPaise)}#reported=${finiteOrZero(d.reportedPaise)}`;
    const tx = hasRef ? txById.get(String(rawTxId)) : undefined;
    const numericTxId = finiteOrNull(rawTxId) ?? (tx ? finiteOrNull(tx.id) : null);
    add(
      makeItem('balance', refId, {
        txId: numericTxId,
        timestampMs: atMs,
        title: textOrNull(tx?.merchant) ?? 'Balance mismatch',
        category: textOrNull(tx?.category),
        sender: textOrNull(tx?.sender),
        amountPaise: finiteOrNull(tx?.amountPaise),
        isIncome: typeof tx?.isIncome === 'boolean' ? tx.isIncome : null,
        expectedPaise: finiteOrNull(d.expectedPaise),
        reportedPaise: finiteOrNull(d.reportedPaise),
        deltaPaise: finiteOrNull(d.deltaPaise),
      }),
    );
  }

  for (const tx of transactions) {
    if (!tx || typeof tx !== 'object') continue;
    if (tx.needsReview !== true || tx.isDeleted === true) continue;
    const txId = finiteOrNull(tx.id);
    if (txId === null) continue;
    add(
      makeItem('review', String(txId), {
        txId,
        timestampMs: finiteOrZero(tx.timestampMs),
        title: textOrNull(tx.merchant) ?? 'Unknown',
        category: textOrNull(tx.category),
        sender: textOrNull(tx.sender),
        amountPaise: finiteOrNull(tx.amountPaise),
        isIncome: typeof tx.isIncome === 'boolean' ? tx.isIncome : null,
      }),
    );
  }

  for (const row of unrecognized) {
    if (!row || typeof row !== 'object') continue;
    if (row.status !== 'pending') continue;
    const rowId = finiteOrNull(row.id);
    if (rowId === null) continue;
    add(
      makeItem('unparsed', String(rowId), {
        timestampMs: finiteOrZero(row.receivedMs),
        title: textOrNull(row.sender) ?? 'Unknown sender',
        sender: textOrNull(row.sender),
        body: typeof row.body === 'string' ? row.body : null,
      }),
    );
  }

  return [...byId.values()].sort((a, b) => {
    const bySource = SOURCE_PRIORITY[a.source] - SOURCE_PRIORITY[b.source];
    if (bySource !== 0) return bySource;
    if (a.timestampMs !== b.timestampMs) return b.timestampMs - a.timestampMs;
    return a.id < b.id ? -1 : a.id > b.id ? 1 : 0;
  });
}
