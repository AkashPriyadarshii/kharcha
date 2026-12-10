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
 *
 * Optional parent rollup (`opts.parentByCategory`, child name -> parent
 * name): a categorised row resolves its parent chain transitively to the
 * root and is bucketed there, so the parent row includes every
 * descendant's spend and child rows are omitted. Rules:
 * - map keys/values are trimmed; resolution uses exact (case-sensitive)
 *   names, matching how tx.category strings are stored;
 * - an uncategorised source ('Other' / '') never rolls up — the Other
 *   bucket keeps its flag and swallows nothing;
 * - a parent resolving to '' / 'Other' / 'Transfer', a non-string
 *   parent, or any cycle/self-parent in the chain aborts the rollup for
 *   that source category (it keeps its own bucket). 'Other' can never
 *   be a rollup target, so rolled spend never lands uncategorised and
 *   `isUncategorized` always follows the bucket actually credited;
 * - map entries for categories that never appear create no phantom rows;
 * - no opts (or an empty map) is byte-identical to the plain breakdown.
 * Shares are computed on the rolled totals; rows still reconcile to the
 * paise because bucketing only remaps keys before summing.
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

export interface CategoryBreakdownOpts {
  parentByCategory?: ReadonlyMap<string, string>;
}

function normalizeParentMap(
  parentByCategory: ReadonlyMap<string, string> | undefined,
): ReadonlyMap<string, string> | undefined {
  if (!parentByCategory) return undefined;
  try {
    const normalized = new Map<string, string>();
    for (const [key, value] of parentByCategory.entries()) {
      const cleanKey = typeof key === 'string' ? key.trim() : key;
      normalized.set(cleanKey, typeof value === 'string' ? value.trim() : value);
    }
    return normalized;
  } catch {
    return parentByCategory;
  }
}

/**
 * Resolves a categorised tx category to its rollup root by walking the
 * parent chain. Any invalid step (blank / 'Other' / 'Transfer' / cycle /
 * self-parent) aborts the whole rollup and returns the original category.
 */
function resolveRollupRoot(
  category: string,
  parentByCategory: ReadonlyMap<string, string>,
): string {
  if (typeof parentByCategory.get !== 'function') return category;
  const seen = new Set<string>([category]);
  let current = category;
  for (;;) {
    const has =
      typeof parentByCategory.has === 'function'
        ? parentByCategory.has(current)
        : parentByCategory.get(current) !== undefined;
    if (!has) return current;
    let rawParent: string | undefined;
    try {
      rawParent = parentByCategory.get(current);
    } catch {
      return category;
    }
    if (typeof rawParent !== 'string') return category;
    const parent = rawParent.trim();
    if (parent === '' || parent === 'Other' || parent === 'Transfer') return category;
    if (seen.has(parent)) return category;
    seen.add(parent);
    current = parent;
  }
}

export function buildCategoryBreakdown(
  txs: readonly BreakdownTxLike[],
  fromMs: number,
  toMs: number,
  opts?: CategoryBreakdownOpts,
): CategoryBreakdown {
  const empty: CategoryBreakdown = { rows: [], totalPaise: 0 };
  if (!Number.isFinite(fromMs) || !Number.isFinite(toMs) || toMs <= fromMs) return empty;
  if (!Array.isArray(txs)) return empty;

  const buckets = new Map<string, Bucket>();
  // Normalize keys (and string values) once up front: the contract says both
  // are trimmed, so a padded child key ' Pets ' must match the trimmed
  // category 'Pets' looked up while walking the chain.
  const parentByCategory = normalizeParentMap(opts?.parentByCategory);
  const resolvedRoots = new Map<string, string>();
  let totalPaise = 0;

  for (const tx of txs) {
    if (!tx || typeof tx !== 'object') continue;
    if (tx.isIncome || tx.isDeleted) continue;
    const trimmed = typeof tx.category === 'string' ? tx.category.trim() : '';
    if (trimmed === 'Transfer' || tx.paymentMethod === 'TRANSFER') continue;
    if (!Number.isSafeInteger(tx.amountPaise) || tx.amountPaise <= 0) continue;
    if (!Number.isFinite(tx.timestampMs) || tx.timestampMs < fromMs || tx.timestampMs >= toMs) continue;

    const sourceUncategorized = trimmed === '' || trimmed === 'Other';
    let category = sourceUncategorized ? 'Other' : trimmed;
    if (!sourceUncategorized && parentByCategory) {
      let root = resolvedRoots.get(category);
      if (root === undefined) {
        root = resolveRollupRoot(category, parentByCategory);
        resolvedRoots.set(category, root);
      }
      category = root;
    }
    // The flag follows the bucket actually credited: rolled spend lands
    // in the parent's (categorised) bucket, never in 'Other'.
    const isUncategorized = category === 'Other';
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
