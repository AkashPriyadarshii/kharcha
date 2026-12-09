/**
 * Pure category breakdown for a half-open range [fromMs, toMs).
 *
 * Counting rules mirror periodReview.ts / forecast.ts exactly:
 * - expense only (!isIncome) — refunds recorded as income contribute
 *   nothing and never net against spend here (documented divergence,
 *   never silently netted);
 * - both Transfer guards: category !== 'Transfer' (applied to the
 *   trimmed category, so ' Transfer ' is excluded too) and
 *   paymentMethod !== 'TRANSFER';
 * - !isDeleted, finite safe-integer amountPaise > 0;
 * - fromMs <= timestampMs < toMs (from inclusive, to exclusive).
 * Income / Transfer / deleted / out-of-range rows contribute nothing.
 *
 * Category key is tx.category trimmed. '' (blank/missing at runtime)
 * folds into the 'Other' bucket. In this app the literal category
 * 'Other' IS the uncategorised bucket, so it shares that bucket:
 * 'Other' rows always carry isUncategorized=true — flagged, never
 * hidden, so rows still reconcile: sum(rows.spendPaise) === totalPaise.
 *
 * Overflow guard: if any bucket sum or the total leaves the
 * safe-integer range, the whole breakdown is { rows: [], totalPaise: 0 }
 * (inputs are paise ints from capture; the guard is defensive).
 * Invalid range (non-finite bounds, or toMs <= fromMs) likewise -> empty.
 *
 * Shares are floored integer percents via BigInt (spend*100/total),
 * so floored shares never sum above 100.
 */
export interface BreakdownTxLike {
  amountPaise: number;
  isIncome: boolean;
  category: string;
  paymentMethod?: string | null;
  isDeleted?: boolean;
  timestampMs: number;
}

export type TxLike = BreakdownTxLike;

export interface CategoryBreakdownRow {
  category: string;
  spendPaise: number;
  sharePctFloored: number;
  txCount: number;
  isUncategorized: boolean;
}

export interface CategoryBreakdown {
  rows: CategoryBreakdownRow[];
  totalPaise: number;
}

export interface TopCategoryShare {
  category: string;
  sharePctFloored: number;
}

interface Bucket {
  category: string;
  spendPaise: number;
  txCount: number;
  isUncategorized: boolean;
}

export function buildCategoryBreakdown(
  txs: readonly BreakdownTxLike[],
  fromMs: number,
  toMs: number,
): CategoryBreakdown {
  const empty: CategoryBreakdown = { rows: [], totalPaise: 0 };
  if (!Number.isFinite(fromMs) || !Number.isFinite(toMs) || toMs <= fromMs) return empty;
  if (!Array.isArray(txs)) return empty;

  const buckets = new Map<string, Bucket>();
  let totalPaise = 0;

  for (const tx of txs) {
    if (!tx || typeof tx !== 'object') continue;
    if (tx.isIncome || tx.isDeleted) continue;
    const trimmed = typeof tx.category === 'string' ? tx.category.trim() : '';
    if (trimmed === 'Transfer' || tx.paymentMethod === 'TRANSFER') continue;
    if (!Number.isSafeInteger(tx.amountPaise) || tx.amountPaise <= 0) continue;
    if (!Number.isFinite(tx.timestampMs) || tx.timestampMs < fromMs || tx.timestampMs >= toMs) continue;

    const isUncategorized = trimmed === '' || trimmed === 'Other';
    const category = isUncategorized ? 'Other' : trimmed;
    const bucket = buckets.get(category) ?? {
      category,
      spendPaise: 0,
      txCount: 0,
      isUncategorized,
    };
    bucket.spendPaise += tx.amountPaise;
    bucket.txCount += 1;
    buckets.set(category, bucket);
    totalPaise += tx.amountPaise;

    if (!Number.isSafeInteger(bucket.spendPaise) || !Number.isSafeInteger(totalPaise)) return empty;
  }

  const rows: CategoryBreakdownRow[] = [...buckets.values()].map((bucket) => ({
    category: bucket.category,
    spendPaise: bucket.spendPaise,
    sharePctFloored:
      totalPaise > 0 ? Number((BigInt(bucket.spendPaise) * 100n) / BigInt(totalPaise)) : 0,
    txCount: bucket.txCount,
    isUncategorized: bucket.isUncategorized,
  }));

  rows.sort(
    (a, b) =>
      b.spendPaise - a.spendPaise ||
      (a.category < b.category ? -1 : a.category > b.category ? 1 : 0),
  );

  return { rows, totalPaise };
}

/**
 * First (largest) row of a breakdown, or null when there are no rows
 * or the total is 0. Includes the 'Other' bucket when it tops the
 * list — presentation (flagging vs naming) is the UI's decision.
 */
export function topCategoryShare(breakdown: CategoryBreakdown): TopCategoryShare | null {
  if (!breakdown || !Array.isArray(breakdown.rows) || breakdown.rows.length === 0) return null;
  if (!Number.isSafeInteger(breakdown.totalPaise) || breakdown.totalPaise <= 0) return null;
  const first = breakdown.rows[0];
  if (!first || typeof first.category !== 'string' || first.category === '') return null;
  const sharePctFloored = Number.isSafeInteger(first.sharePctFloored)
    ? first.sharePctFloored
    : Number.isSafeInteger(first.spendPaise)
      ? Number((BigInt(first.spendPaise) * 100n) / BigInt(breakdown.totalPaise))
      : 0;
  return { category: first.category, sharePctFloored };
}
