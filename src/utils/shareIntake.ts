// Wave C C3 pure intake decisions for shared text (expo-share-intent).
// Booking never happens here: a 'prefill'/'manual' result only prefills
// AddExpenseModal, whose own confirm-save is the single booking tap.
// The outcome shape mirrors the native ParseOutcome (kind/payment/
// confidence/reviewReasons/infoReasons) that the guarded TS bridge in
// modules/kharcha-engine/index.ts may return when a binary exposes it.

/** Hard cap on shared text processed by intake (dataintel item 3: 4KB). */
export const SHARE_TEXT_CAP = 4096;

export interface SharePaymentLike {
  amountPaise?: unknown;
  merchant?: unknown;
  isIncome?: unknown;
}

export interface ShareOutcomeLike {
  kind?: string | null;
  payment?: SharePaymentLike | null;
  infoReasons?: readonly string[] | null;
  reviewReasons?: readonly string[] | null;
}

export interface SharePrefill {
  amountPaise: number;
  merchant: string;
  category: string | undefined;
  isIncome: boolean;
}

export type ShareIntakeResult =
  | { action: 'veto'; reason: 'secret_context' }
  | { action: 'reject'; reason: 'empty' | 'too_long' }
  | { action: 'manual'; key: string }
  | { action: 'prefill'; key: string; prefill: SharePrefill };

/** FNV-1a 32-bit over the trimmed text, 8-char hex. Stable across runs. */
export function contentHashText(text: string): string {
  const s = text.trim();
  let hash = 0x811c9dc5;
  for (let i = 0; i < s.length; i++) {
    hash ^= s.charCodeAt(i);
    hash = Math.imul(hash, 0x01000193) >>> 0;
  }
  return hash.toString(16).padStart(8, '0');
}

/**
 * Idempotency key for one delivered share: platform payload id when the
 * deliverer supplies one, always combined with the content hash so the
 * same payload with different text is a different intake, and the same
 * text re-delivered under a fresh payload id still dedupes by hash when
 * no payload id exists.
 */
export function intakeKey(input: { payloadId?: string | null; text: string }): string {
  const hash = contentHashText(input.text);
  const payloadId = input.payloadId?.trim();
  return payloadId ? `p:${payloadId}:${hash}` : `h:${hash}`;
}

/** In-memory exactly-once claim set for intake keys (per app session). */
export function createShareIntakeGuard() {
  const claimed = new Set<string>();
  return {
    /** True the first time a key is claimed; false on re-delivery. */
    claim(key: string): boolean {
      if (claimed.has(key)) return false;
      claimed.add(key);
      return true;
    },
    has(key: string): boolean {
      return claimed.has(key);
    },
  };
}

function hasSecretContext(outcome: ShareOutcomeLike | null | undefined): boolean {
  if (!outcome) return false;
  const codes = [...(outcome.infoReasons ?? []), ...(outcome.reviewReasons ?? [])];
  return codes.some((c) => typeof c === 'string' && c.trim() === 'secret_context');
}

/**
 * Decides what intake may do with one shared text + optional parsed
 * outcome. Secret-context outcomes are vetoed outright (OTP/secrets must
 * never prefill a booking form). Only a payment with a positive safe
 * integer amount and a non-empty merchant may prefill; everything else
 * falls through to manual entry — never an auto-book.
 */
export function resolveShareIntake(input: {
  text: string;
  payloadId?: string | null;
  outcome?: ShareOutcomeLike | null;
}): ShareIntakeResult {
  if (hasSecretContext(input.outcome)) {
    return { action: 'veto', reason: 'secret_context' };
  }
  const text = input.text.trim();
  if (text.length === 0) return { action: 'reject', reason: 'empty' };
  if (text.length > SHARE_TEXT_CAP) return { action: 'reject', reason: 'too_long' };

  const key = intakeKey({ payloadId: input.payloadId, text });
  const payment = input.outcome?.payment;
  if (payment) {
    const amountPaise = payment.amountPaise;
    const merchant = typeof payment.merchant === 'string' ? payment.merchant.trim() : '';
    if (
      typeof amountPaise === 'number' &&
      Number.isSafeInteger(amountPaise) &&
      amountPaise > 0 &&
      merchant.length > 0
    ) {
      return {
        action: 'prefill',
        key,
        prefill: {
          amountPaise,
          merchant,
          category: undefined,
          isIncome: payment.isIncome === true,
        },
      };
    }
  }
  return { action: 'manual', key };
}
