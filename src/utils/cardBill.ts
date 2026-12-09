// Card statement maths (lite).
//
// PAID DIRECTION (chosen from scout evidence, do not invert):
// "paid since statement" counts credits ON the card account —
//   paid = transfers-in / income-on-card after statement close
// (scout-v10full-3-planning §4; scout-v10full-8 §6.4 lite wording:
// income rows on the card key excluding refund-worded; scout-v102-5 §21).
// On a liability account an income/credit row pays owed DOWN, while an
// expense row is a spend that raises owed — so expenses on the card are
// never "paid", and the bank-side leg of a transfer pair (booked on the
// bank account's key) is never counted here, which is how the pair is
// counted exactly once. Note the deliberate inversion vs accountBalance.ts:
// there Transfer rows are skipped for debit balances (no legs in that
// model); here the card-side Transfer CREDIT is precisely the payment.
//
// LITE APPROXIMATION, flagged not silent: every income-on-card credit
// counts as a payment except refund-worded purchase credits. A salary or
// other genuine income row credited to a card account would therefore
// count as "paid" — callers should book card payments as transfer-in
// credits on the card. Refund-worded credits are excluded and reported
// separately as excludedRefundCount so the UI can show the caveat; they
// are purchase credits (refund / cashback / reversal / chargeback), not
// money the user paid toward the statement.
//
// Window is (statementStartMs, nowMs]: start-exclusive, because a payment
// timestamped exactly at statement close belongs to the prior cycle;
// now-inclusive. Invalid-shaped rows on the card (bad amount/timestamp)
// are skipped silently — lite has no partial flag, so a dropped bad row
// is indistinguishable from a clean history in the result.
//
// statementDuePaise inputs to cardAvailablePaise must be an amount OWED
// from the statement. Never pass an "available limit" figure read from an
// SMS as the owed amount — available limit is derived here, never stored
// as owed.

export const REFUND_WORDS = ['refund', 'cashback', 'reversal', 'chargeback'] as const;
export type RefundWord = (typeof REFUND_WORDS)[number];

export interface CardBillTxLike {
  id?: string;
  amountPaise: number;
  isIncome: boolean;
  category: string;
  paymentMethod?: string | null;
  merchant?: string;
  note?: string | null;
  timestampMs: number;
  isDeleted?: boolean;
}

export interface CardPaidSinceOpts {
  statementStartMs: number;
  nowMs: number;
  cardAccountKey: string;
}

export interface CardPaidSinceResult {
  paidPaise: number;
  paymentCount: number;
  excludedRefundCount: number;
  includedCount: number;
}

/**
 * Substring match after lowercasing merchant + note. Cheap by design:
 * false positives are accepted and documented — e.g. a merchant whose
 * name merely contains "refund", or a note like "no cashback this month"
 * on a real payment, is excluded and surfaced via excludedRefundCount
 * rather than silently counted as paid.
 */
function isRefundWorded(tx: CardBillTxLike): boolean {
  const merchant = tx.merchant?.toLowerCase() ?? '';
  const note = tx.note?.toLowerCase() ?? '';
  return REFUND_WORDS.some((w) => merchant.includes(w) || note.includes(w));
}

/**
 * Payments credited to the card in (statementStartMs, nowMs].
 * Null on invalid opts (non-finite bounds, start > now, empty card key),
 * a non-array/non-function boundary argument, or paidPaise overflow past
 * MAX_SAFE_INTEGER. Invalid-shaped rows are skipped silently (see header).
 * Inputs are never mutated.
 */
export function computeCardPaidSinceStatement(
  txs: readonly CardBillTxLike[],
  accountKeyOf: (tx: CardBillTxLike) => string | null,
  opts: CardPaidSinceOpts,
): CardPaidSinceResult | null {
  if (!Array.isArray(txs) || typeof accountKeyOf !== 'function') return null;
  if (!opts || typeof opts !== 'object') return null;
  const { statementStartMs, nowMs, cardAccountKey } = opts;
  if (!Number.isFinite(statementStartMs) || !Number.isFinite(nowMs)) return null;
  if (statementStartMs > nowMs) return null;
  if (typeof cardAccountKey !== 'string' || cardAccountKey.trim() === '') return null;

  let paidPaise = 0;
  let paymentCount = 0;
  let excludedRefundCount = 0;
  for (const tx of txs) {
    if (!tx || typeof tx !== 'object') continue;
    if (tx.isDeleted) continue;
    // Credits on the card only: expenses (card spends, transfer-out) never pay.
    if (tx.isIncome !== true) continue;
    const ts = tx.timestampMs;
    if (typeof ts !== 'number' || !Number.isFinite(ts)) continue;
    if (ts <= statementStartMs || ts > nowMs) continue;
    if (accountKeyOf(tx) !== cardAccountKey) continue;
    if (!Number.isSafeInteger(tx.amountPaise) || tx.amountPaise <= 0) continue;
    if (isRefundWorded(tx)) {
      excludedRefundCount += 1;
      continue;
    }
    paidPaise += tx.amountPaise;
    if (!Number.isSafeInteger(paidPaise)) return null;
    paymentCount += 1;
  }
  return { paidPaise, paymentCount, excludedRefundCount, includedCount: paymentCount };
}

/**
 * Available credit = limit - owed, where owed = max(0, due - paidSince).
 * CAN go negative when owed exceeds the limit (over-limit) — returned
 * negative, never clamped; only the owed floor at 0 is applied. Any null,
 * non-finite, non-safe-integer, fractional or negative input returns null
 * (unknown — never fabricate a figure).
 */
export function cardAvailablePaise(
  creditLimitPaise: number | null,
  statementDuePaise: number | null,
  paidSincePaise: number | null,
): number | null {
  const valid = (v: number | null): v is number =>
    typeof v === 'number' && Number.isSafeInteger(v) && v >= 0;
  if (!valid(creditLimitPaise) || !valid(statementDuePaise) || !valid(paidSincePaise)) return null;
  const owed = Math.max(0, statementDuePaise - paidSincePaise);
  const available = creditLimitPaise - owed;
  return Number.isSafeInteger(available) ? available : null;
}
