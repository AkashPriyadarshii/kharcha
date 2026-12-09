import { meanOrNull, median, roundHalfUpDiv } from './stats.ts';

/**
 * Pure insight detectors over counted spend (mirrors forecast.ts counting):
 * expense only, excluding income, 'Transfer', deleted and future rows,
 * amount > 0. Calendar months are LOCAL. Thin history always yields no
 * flag — never a fabricated 0 baseline.
 */
export interface InsightTxLike {
  id?: string;
  merchant?: string;
  amountPaise: number;
  isIncome: boolean;
  category: string;
  timestampMs: number;
  isDeleted?: boolean;
}

export interface CategorySpike {
  category: string;
  currentPaise: number;
  usualPaise: number;
  excessPaise: number;
  pctOver: number;
}

export interface LargeTransactionFlag {
  txId?: string;
  merchant: string;
  category: string;
  amountPaise: number;
  medianPaise: number;
  multiple: number;
}

export interface LargeTransactionOptions {
  currentMonthOnly?: boolean;
  excludeMerchants?: ReadonlySet<string>;
}

function isCounted(tx: InsightTxLike, nowMs: number): boolean {
  return (
    !tx.isIncome &&
    !tx.isDeleted &&
    tx.category !== 'Transfer' &&
    tx.timestampMs <= nowMs &&
    tx.amountPaise > 0
  );
}

function monthKeyOf(ms: number): number {
  const d = new Date(ms);
  return d.getFullYear() * 12 + d.getMonth();
}

function normalizeMerchant(merchant: string): string {
  return merchant.trim().toLowerCase().replace(/\s+/g, ' ');
}

/**
 * Current-month category spend vs usual: mean of that category's spend over
 * the up-to-3 immediately prior complete calendar months WITH activity in
 * that category (older months never enter the window). Requires >=2 such
 * baselines and usual > 0. Flags when current >= 1.5x usual AND the excess
 * is material: excess >= 5% of the mean TOTAL monthly counted spend (all
 * categories, including Other/'') over those same baseline months.
 * 'Other' and '' are never flagged. At most 3 flags, pctOver desc.
 */
export function detectCategorySpikes(
  txs: readonly InsightTxLike[],
  nowMs: number,
): CategorySpike[] {
  const now = new Date(nowMs);
  const currentKey = now.getFullYear() * 12 + now.getMonth();

  const currentByCategory = new Map<string, number>();
  const priorByCategory: Map<string, number>[] = [new Map(), new Map(), new Map()];
  const priorTotals = [0, 0, 0];

  for (const tx of txs) {
    if (!isCounted(tx, nowMs)) continue;
    const key = monthKeyOf(tx.timestampMs);
    if (key === currentKey) {
      currentByCategory.set(tx.category, (currentByCategory.get(tx.category) ?? 0) + tx.amountPaise);
    } else {
      const back = currentKey - key;
      if (back >= 1 && back <= 3) {
        const idx = back - 1;
        const map = priorByCategory[idx];
        if (map) {
          map.set(tx.category, (map.get(tx.category) ?? 0) + tx.amountPaise);
          priorTotals[idx] = (priorTotals[idx] ?? 0) + tx.amountPaise;
        }
      }
    }
  }

  const spikes: CategorySpike[] = [];
  for (const [category, currentPaise] of currentByCategory) {
    if (category === 'Other' || category === '') continue;
    const baselineIdx: number[] = [];
    const baselineSpends: number[] = [];
    for (let i = 0; i < 3; i += 1) {
      const spend = priorByCategory[i]?.get(category);
      if (spend !== undefined && spend > 0) {
        baselineIdx.push(i);
        baselineSpends.push(spend);
      }
    }
    if (baselineSpends.length < 2) continue;
    const usualPaise = meanOrNull(baselineSpends);
    if (usualPaise === null || usualPaise <= 0) continue;
    if (2 * currentPaise < 3 * usualPaise) continue; // current < 1.5x usual
    const excessPaise = currentPaise - usualPaise;
    if (excessPaise <= 0) continue;
    const meanTotalPaise = meanOrNull(baselineIdx.map((i) => priorTotals[i] ?? 0));
    if (meanTotalPaise === null || meanTotalPaise <= 0) continue;
    if (20 * excessPaise < meanTotalPaise) continue; // excess < 5% of mean total
    spikes.push({
      category,
      currentPaise,
      usualPaise,
      excessPaise,
      pctOver: roundHalfUpDiv(excessPaise * 100, usualPaise),
    });
  }

  spikes.sort((a, b) =>
    b.pctOver - a.pctOver || b.excessPaise - a.excessPaise || (a.category < b.category ? -1 : a.category > b.category ? 1 : 0),
  );
  return spikes.slice(0, 3);
}

/**
 * Flags a counted transaction when amount > 3x the median amount of its
 * category group and the group has >=5 rows. With currentMonthOnly (the
 * default) both the pool and the candidates are the current calendar
 * month; with false the pool is all counted history up to nowMs.
 * Rows whose merchant is in excludeMerchants are removed from the pool
 * entirely (normalized trim/case/whitespace match) — v1 has no
 * subscription input, so callers supply recurring merchants explicitly.
 * Multiple = floor(amount / median). Sorted by amount desc.
 */
export function detectLargeTransactions(
  txs: readonly InsightTxLike[],
  nowMs: number,
  currentMonthOnlyOrOptions: boolean | LargeTransactionOptions = true,
  excludeMerchantsArg?: ReadonlySet<string>,
): LargeTransactionFlag[] {
  let currentMonthOnly = true;
  let excludeMerchants = excludeMerchantsArg;
  if (typeof currentMonthOnlyOrOptions === 'boolean') {
    currentMonthOnly = currentMonthOnlyOrOptions;
  } else if (currentMonthOnlyOrOptions) {
    currentMonthOnly = currentMonthOnlyOrOptions.currentMonthOnly ?? true;
    excludeMerchants = currentMonthOnlyOrOptions.excludeMerchants ?? excludeMerchantsArg;
  }
  const excluded = new Set<string>();
  if (excludeMerchants) {
    for (const m of excludeMerchants) excluded.add(normalizeMerchant(m));
  }
  const currentKey = monthKeyOf(nowMs);

  const groups = new Map<string, InsightTxLike[]>();
  for (const tx of txs) {
    if (!isCounted(tx, nowMs)) continue;
    if (currentMonthOnly && monthKeyOf(tx.timestampMs) !== currentKey) continue;
    if (tx.merchant !== undefined && excluded.has(normalizeMerchant(tx.merchant))) continue;
    const group = groups.get(tx.category);
    if (group) group.push(tx);
    else groups.set(tx.category, [tx]);
  }

  const flags: LargeTransactionFlag[] = [];
  for (const [category, group] of groups) {
    if (group.length < 5) continue;
    const medianPaise = median(group.map((tx) => tx.amountPaise));
    if (medianPaise === null || medianPaise <= 0) continue;
    for (const tx of group) {
      if (tx.amountPaise > 3 * medianPaise) {
        flags.push({
          ...(tx.id !== undefined ? { txId: tx.id } : {}),
          merchant: tx.merchant ?? '',
          category,
          amountPaise: tx.amountPaise,
          medianPaise,
          multiple: Math.floor(tx.amountPaise / medianPaise),
        });
      }
    }
  }

  flags.sort((a, b) =>
    b.amountPaise - a.amountPaise ||
    (a.category < b.category ? -1 : a.category > b.category ? 1 : 0) ||
    (a.merchant < b.merchant ? -1 : a.merchant > b.merchant ? 1 : 0),
  );
  return flags;
}
