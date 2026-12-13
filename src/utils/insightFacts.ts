import { isBillEnded, occurrencesBetween, type TrackedBill } from './billSchedule.ts';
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
  paymentMethod?: string | null;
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
    tx.paymentMethod !== 'TRANSFER' &&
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

export interface MerchantOutlierFlag {
  txId?: string;
  merchant: string;
  category: string;
  amountPaise: number;
  medianPaise: number;
  multiple: number;
  excessPaise: number;
  /** Modified z-score (0.6745*(x-med)/MAD); null when MAD=0 fallback fired. */
  modifiedZ: number | null;
}

export interface MerchantOutlierOptions {
  /** Normalized merchants removed from pool entirely (recurring subs etc.). */
  excludeMerchants?: ReadonlySet<string>;
}

const MERCHANT_OUTLIER_EXCLUDED_CATEGORIES: ReadonlySet<string> = new Set([
  'Rent',
  'Loan',
  'Transfer',
]);

/**
 * Per-merchant MAD outliers: a counted expense whose merchant has >=8 other
 * counted expenses (the baseline excludes the candidate itself). Flags when
 * the modified z-score 0.6745*(x-median)/MAD exceeds 3.5 AND the amount is
 * >3x the merchant median AND the excess over the median is >= ₹500
 * (50_000 paise). When MAD is 0 (majority-identical amounts, e.g. fixed
 * subscriptions) the z test is meaningless, so it falls back to the bare
 * 3x-median rule (modifiedZ null) — the ₹500 excess floor still applies.
 * Rent/Loan/Transfer categories never flag; callers pass recurring
 * merchants via excludeMerchants. Sorted by amount desc.
 */
export function detectMerchantOutliers(
  txs: readonly InsightTxLike[],
  nowMs: number,
  options?: MerchantOutlierOptions,
): MerchantOutlierFlag[] {
  const excluded = new Set<string>();
  if (options?.excludeMerchants) {
    for (const m of options.excludeMerchants) excluded.add(normalizeMerchant(m));
  }
  const groups = new Map<string, InsightTxLike[]>();
  for (const tx of txs) {
    if (!isCounted(tx, nowMs)) continue;
    if (MERCHANT_OUTLIER_EXCLUDED_CATEGORIES.has(tx.category)) continue;
    const merchant = typeof tx.merchant === 'string' ? tx.merchant.trim() : '';
    if (merchant === '') continue;
    if (excluded.has(normalizeMerchant(merchant))) continue;
    const key = normalizeMerchant(merchant);
    const group = groups.get(key);
    if (group) group.push(tx);
    else groups.set(key, [tx]);
  }

  const flags: MerchantOutlierFlag[] = [];
  for (const group of groups.values()) {
    if (group.length < 9) continue; // candidate + >=8 priors
    for (const candidate of group) {
      const baseline = group.filter((tx) => tx !== candidate);
      if (baseline.length < 8) continue;
      const amounts = baseline.map((tx) => tx.amountPaise);
      const medianPaise = median(amounts);
      if (medianPaise === null || medianPaise <= 0) continue;
      if (candidate.amountPaise <= 3 * medianPaise) continue;
      const excessPaise = candidate.amountPaise - medianPaise;
      if (excessPaise < 50_000) continue;
      const deviations = amounts.map((a) => Math.abs(a - medianPaise));
      const mad = median(deviations) ?? 0;
      let modifiedZ: number | null = null;
      if (mad > 0) {
        modifiedZ = (0.6745 * (candidate.amountPaise - medianPaise)) / mad;
        if (modifiedZ <= 3.5) continue;
      }
      flags.push({
        ...(candidate.id !== undefined ? { txId: candidate.id } : {}),
        merchant: candidate.merchant?.trim() ?? '',
        category: candidate.category,
        amountPaise: candidate.amountPaise,
        medianPaise,
        multiple: Math.floor(candidate.amountPaise / medianPaise),
        excessPaise,
        modifiedZ,
      });
    }
  }

  flags.sort((a, b) =>
    b.amountPaise - a.amountPaise ||
    (a.merchant < b.merchant ? -1 : a.merchant > b.merchant ? 1 : 0) ||
    (a.category < b.category ? -1 : a.category > b.category ? 1 : 0),
  );
  return flags;
}

/** Structural subset of TrackedBill the bills-due detector reads. */
export type TrackedBillLike = Pick<
  TrackedBill,
  'id' | 'merchant' | 'amountPaise' | 'cadence' | 'nextDueMs' | 'lastPaidMs' | 'paymentsMade' | 'totalPayments' | 'active'
>;

export interface BillDueFact {
  billId: string;
  merchant: string;
  amountPaise: number;
  dueMs: number;
}

const BILLS_DUE_WINDOW_MS = 3 * 86_400_000;

function isUsableBill(bill: TrackedBillLike): boolean {
  if (!bill || typeof bill !== 'object') return false;
  if (typeof bill.id !== 'string' || bill.id.trim() === '') return false;
  if (typeof bill.merchant !== 'string' || bill.merchant.trim() === '') return false;
  if (!Number.isSafeInteger(bill.amountPaise) || bill.amountPaise <= 0) return false;
  if (bill.cadence !== 'Weekly' && bill.cadence !== 'Monthly' && bill.cadence !== 'Yearly') return false;
  if (!Number.isFinite(bill.nextDueMs) || bill.nextDueMs <= 0) return false;
  if (bill.active !== true) return false;
  if (!Number.isSafeInteger(bill.paymentsMade) || bill.paymentsMade < 0) return false;
  if (bill.totalPayments !== null && (!Number.isSafeInteger(bill.totalPayments) || bill.totalPayments < 0)) return false;
  return true;
}

/**
 * Active, not-ended bills with an anchored occurrence in (nowMs, nowMs + 3d].
 * Occurrences always come from occurrencesBetween on the original nextDueMs
 * anchor (clamped calendar steps from billSchedule), never from a stored
 * flag or the raw nextDueMs alone — so a past anchor still flags its next
 * in-window occurrence. One flag per bill at its earliest in-window
 * occurrence; invalid rows are skipped. Sorted by dueMs asc, capped at 3.
 * lastPaidMs is carried in the Like shape but occurrence maths never reads it.
 */
export function detectBillsDueFacts(
  bills: readonly TrackedBillLike[],
  nowMs: number,
): BillDueFact[] {
  if (!Number.isFinite(nowMs)) return [];
  const endMs = nowMs + BILLS_DUE_WINDOW_MS;
  const facts: BillDueFact[] = [];
  for (const bill of bills) {
    if (!isUsableBill(bill)) continue;
    // Pad the two fields occurrence maths never reads so the Like satisfies
    // the full TrackedBill the schedule engine expects, with no cast.
    const fullBill: TrackedBill = { ...bill, fundingAccountKey: null, note: null };
    if (isBillEnded(fullBill)) continue;
    // occurrencesBetween is inclusive at both ends; the find enforces (nowMs, endMs].
    const dueMs = occurrencesBetween(fullBill, nowMs, endMs).find((ms) => ms > nowMs);
    if (dueMs === undefined) continue;
    facts.push({
      billId: bill.id,
      merchant: bill.merchant.trim(),
      amountPaise: bill.amountPaise,
      dueMs,
    });
  }
  facts.sort((a, b) =>
    a.dueMs - b.dueMs ||
    (a.merchant < b.merchant ? -1 : a.merchant > b.merchant ? 1 : 0) ||
    (a.billId < b.billId ? -1 : a.billId > b.billId ? 1 : 0),
  );
  return facts.slice(0, 3);
}

export interface CardUseInput {
  key: string;
  bankName: string;
  mask: string;
  creditLimitPaise: number | null;
  derivedBalancePaise: number | null;
}

export interface CardUseFact {
  key: string;
  label: string;
  utilizationPctFloored: number;
  owedPaise: number;
  creditLimitPaise: number;
}

function cardLabel(bankName: unknown, mask: unknown): string {
  const bank = typeof bankName === 'string' ? bankName.trim() : '';
  const cleanMask = typeof mask === 'string' ? mask.trim() : '';
  if (bank && cleanMask) return `${bank} ••${cleanMask}`;
  if (bank) return bank;
  if (cleanMask) return `••${cleanMask}`;
  return 'Card';
}

/**
 * Arithmetic-only card-use detector: the CALLER filters rows to cards
 * (type === 'card'); this function never sees an account type. There is no
 * nowMs param — the derivation is time-independent and the caller supplies
 * derivedBalancePaise as-of its own now (derivedBalancesByAccount).
 *
 * Sign convention (verified in accountBalance.ts): signedEffectPaise gives
 * income +amount and expense -amount, and deriveBalanceAsOf walks the
 * stated anchor forward by those signed effects. On a card wallet a spend
 * therefore drives the derived balance DOWN and a payment (income) drives
 * it UP, so a negative derived balance is the amount owed
 * (owed = max(0, -derivedBalancePaise)) and a positive derived balance is a
 * credit balance — never owed, never flagged.
 *
 * Flags when owed >= 80% of a safe, positive credit limit, compared by
 * BigInt cross-multiplication (owed*100 >= 80*limit) so the boundary is
 * exact at any safe magnitude. Null/unsafe limit or derived balance yields
 * no flag — never a fabricated 0. Sorted by utilization desc, capped at 3.
 */
export function detectCardUseFacts(
  inputs: readonly CardUseInput[],
): CardUseFact[] {
  const facts: CardUseFact[] = [];
  for (const input of inputs) {
    if (!input || typeof input !== 'object') continue;
    if (typeof input.key !== 'string' || input.key.trim() === '') continue;
    const creditLimitPaise = input.creditLimitPaise;
    if (creditLimitPaise === null) continue;
    if (!Number.isSafeInteger(creditLimitPaise) || creditLimitPaise <= 0) continue;
    const derivedBalancePaise = input.derivedBalancePaise;
    if (derivedBalancePaise === null) continue;
    if (!Number.isSafeInteger(derivedBalancePaise)) continue;
    const owedPaise = derivedBalancePaise < 0 ? -derivedBalancePaise : 0;
    if (owedPaise <= 0) continue;
    if (BigInt(owedPaise) * 100n < 80n * BigInt(creditLimitPaise)) continue;
    facts.push({
      key: input.key,
      label: cardLabel(input.bankName, input.mask),
      utilizationPctFloored: Number((BigInt(owedPaise) * 100n) / BigInt(creditLimitPaise)),
      owedPaise,
      creditLimitPaise,
    });
  }
  facts.sort((a, b) =>
    b.utilizationPctFloored - a.utilizationPctFloored ||
    b.owedPaise - a.owedPaise ||
    (a.label < b.label ? -1 : a.label > b.label ? 1 : 0) ||
    (a.key < b.key ? -1 : a.key > b.key ? 1 : 0),
  );
  return facts.slice(0, 3);
}
