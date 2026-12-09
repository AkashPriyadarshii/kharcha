import { formatPaiseWithGrouping } from './money.ts';

export type ShareCardPeriod = 'week' | 'month' | 'year';

export interface ShareCardTx {
  amountPaise: number;
  isIncome: boolean;
  category: string;
  timestampMs: number;
  isDeleted?: boolean;
  paymentMethod?: string | null;
}

export interface ShareCardCategoryRow {
  category: string;
  spentPaise: number;
  sharePctFloored: number;
}

export interface ShareCardModel {
  appName: 'Kharcha';
  period: ShareCardPeriod;
  periodLabel: string;
  rangeLabel: string;
  spentPaise: number;
  incomePaise: number;
  spentTxCount: number;
  incomeTxCount: number;
  txCount: number;
  topCategories: ShareCardCategoryRow[];
  amountsNote: string;
  privacyNote: string;
  shareText: string;
}

export const SHARE_CARD_MIN_SPENT_TX = 3;
export const SHARE_CARD_MAX_CATEGORIES = 4;

export const SHARE_CARD_AMOUNTS_NOTE =
  'Amounts on shared cards are real. Stealth mode only masks in-app display; it does not hide shared amounts.';

export const SHARE_CARD_HIDDEN_AMOUNTS_NOTE =
  'Amounts on shared cards are hidden. Stealth mode masks every figure in the shared card and text.';

export const SHARE_CARD_STEALTH_MASK = '••••';

export const SHARE_CARD_PRIVACY_NOTE =
  'Only period totals and category totals are shared. No merchant names, notes, payment IDs, account details, or transaction history.';

const APP_NAME = 'Kharcha';
const MONTH_FMT = new Intl.DateTimeFormat('en-IN', { month: 'long', year: 'numeric' });
const RANGE_FMT = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short', year: 'numeric' });

const rupees = (paise: number): string => formatPaiseWithGrouping(paise, 'in');

/**
 * Single display boundary for every money figure on the share card. Under
 * stealth no rupee string — and no amount digits — leave this function.
 */
export function formatShareMoney(paise: number, stealth: boolean): string {
  return stealth ? SHARE_CARD_STEALTH_MASK : rupees(paise);
}

function windowFor(period: ShareCardPeriod, anchorMs: number): { startMs: number; endMs: number } {
  const d = new Date(anchorMs);
  if (period === 'year') {
    return {
      startMs: new Date(d.getFullYear(), 0, 1).getTime(),
      endMs: new Date(d.getFullYear() + 1, 0, 1).getTime(),
    };
  }
  if (period === 'month') {
    return {
      startMs: new Date(d.getFullYear(), d.getMonth(), 1).getTime(),
      endMs: new Date(d.getFullYear(), d.getMonth() + 1, 1).getTime(),
    };
  }
  const mondayOffset = (d.getDay() + 6) % 7;
  const start = new Date(d.getFullYear(), d.getMonth(), d.getDate() - mondayOffset);
  const end = new Date(start.getFullYear(), start.getMonth(), start.getDate() + 7);
  return { startMs: start.getTime(), endMs: end.getTime() };
}

function periodLabelFor(period: ShareCardPeriod, startMs: number): string {
  if (period === 'year') return String(new Date(startMs).getFullYear());
  if (period === 'month') return MONTH_FMT.format(new Date(startMs));
  return `Week of ${RANGE_FMT.format(new Date(startMs))}`;
}

function rangeLabelFor(startMs: number, endMs: number): string {
  return `${RANGE_FMT.format(new Date(startMs))} – ${RANGE_FMT.format(new Date(endMs - 1))}`;
}

function cleanCategory(raw: string): string {
  const trimmed = typeof raw === 'string' ? raw.trim().replace(/\s+/g, ' ') : '';
  if (trimmed === '') return 'Other';
  return trimmed.slice(0, 60);
}

function countedCategory(raw: string): string | null {
  const trimmed = typeof raw === 'string' ? raw.trim() : '';
  if (trimmed === 'Transfer') return null;
  return cleanCategory(trimmed);
}

function shareTextFor(card: Omit<ShareCardModel, 'shareText'>, stealth: boolean): string {
  const payments = card.spentTxCount === 1 ? 'payment' : 'payments';
  const lines = [
    `${card.appName} · ${card.periodLabel}`,
    card.rangeLabel,
    `Spent: ${formatShareMoney(card.spentPaise, stealth)} across ${card.spentTxCount} ${payments}`,
    `Income recorded: ${formatShareMoney(card.incomePaise, stealth)}`,
    `Transactions: ${card.txCount}`,
    '',
    'Top categories:',
    ...card.topCategories.map(
      (row, idx) =>
        `${idx + 1}. ${row.category} — ${formatShareMoney(row.spentPaise, stealth)} (${row.sharePctFloored}%)`,
    ),
    '',
    card.amountsNote,
    card.privacyNote,
  ];
  return lines.join('\n');
}

/**
 * Pure share-card builder for a local-calendar week/month/year summary.
 *
 * Output contains only aggregate amounts/counts and category totals. Source
 * rows may contain merchant, sender, note, UPI/account, balance, hash or other
 * fields; none are read for output. Returns null when the period is empty or
 * too thin to share. Invalid, deleted, Transfer, income-only and out-of-period
 * rows do not count. Half-open windows [startMs, endMs). No printf templates.
 * When stealth is true every rendered money figure and the text fallback are
 * masked; counts and period metadata still share.
 */
export function shareCard(
  txs: readonly ShareCardTx[],
  period: ShareCardPeriod,
  anchorMs: number,
  stealth = false,
): ShareCardModel | null {
  if (!Number.isFinite(anchorMs)) return null;
  if (!Array.isArray(txs)) return null;

  const safePeriod: ShareCardPeriod = period === 'week' || period === 'year' ? period : 'month';
  const { startMs, endMs } = windowFor(safePeriod, anchorMs);

  let spentPaise = 0;
  let incomePaise = 0;
  let spentTxCount = 0;
  let incomeTxCount = 0;
  const currentByCategory = new Map<string, number>();

  for (const tx of txs) {
    if (!tx || typeof tx !== 'object') continue;
    if (tx.isDeleted) continue;
    if (tx.paymentMethod === 'TRANSFER') continue;
    if (!Number.isSafeInteger(tx.amountPaise) || tx.amountPaise <= 0) continue;
    if (!Number.isFinite(tx.timestampMs)) continue;
    if (tx.timestampMs < startMs || tx.timestampMs >= endMs) continue;

    const trimmedCategory = typeof tx.category === 'string' ? tx.category.trim() : '';
    if (trimmedCategory === 'Transfer') continue;

    if (tx.isIncome) {
      incomePaise += tx.amountPaise;
      if (!Number.isSafeInteger(incomePaise)) return null;
      incomeTxCount += 1;
      continue;
    }

    const category = countedCategory(trimmedCategory) ?? 'Other';
    // countedCategory only returns null for Transfer, already excluded above.
    spentPaise += tx.amountPaise;
    if (!Number.isSafeInteger(spentPaise)) return null;
    spentTxCount += 1;
    currentByCategory.set(category, (currentByCategory.get(category) ?? 0) + tx.amountPaise);
    if (!Number.isSafeInteger(currentByCategory.get(category) ?? 0)) return null;
  }

  if (spentTxCount < SHARE_CARD_MIN_SPENT_TX || spentPaise <= 0) return null;

  const topCategories: ShareCardCategoryRow[] = [...currentByCategory.entries()]
    .map(([category, categorySpentPaise]) => ({
      category,
      spentPaise: categorySpentPaise,
      sharePctFloored: Number((BigInt(categorySpentPaise) * 100n) / BigInt(spentPaise)),
    }))
    .sort((a, b) => b.spentPaise - a.spentPaise || (a.category < b.category ? -1 : a.category > b.category ? 1 : 0))
    .slice(0, SHARE_CARD_MAX_CATEGORIES);

  const cardWithoutText: Omit<ShareCardModel, 'shareText'> = {
    appName: APP_NAME,
    period: safePeriod,
    periodLabel: periodLabelFor(safePeriod, startMs),
    rangeLabel: rangeLabelFor(startMs, endMs),
    spentPaise,
    incomePaise,
    spentTxCount,
    incomeTxCount,
    txCount: spentTxCount + incomeTxCount,
    topCategories,
    amountsNote: stealth ? SHARE_CARD_HIDDEN_AMOUNTS_NOTE : SHARE_CARD_AMOUNTS_NOTE,
    privacyNote: SHARE_CARD_PRIVACY_NOTE,
  };

  return { ...cardWithoutText, shareText: shareTextFor(cardWithoutText, stealth) };
}
