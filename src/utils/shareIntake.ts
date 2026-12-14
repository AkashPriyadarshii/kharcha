// Wave C C3 pure intake decisions for shared text (expo-share-intent).
// Booking never happens here: a 'prefill'/'manual' result only prefills
// AddExpenseModal, whose own confirm-save is the single booking tap.
// Wave C2 C3-live: the outcome may arrive in the flat shape flattened by
// the native parseOutcomeText bridge (kind/amountPaise/merchant/isIncome/
// upiRef/accountMask/confidence/reviewReasons/infoReasons/secretContext/
// evidenceSnippet) or in the nested ParseOutcome shape (kind/payment{...}/
// confidence/reviewReasons/infoReasons). Both are accepted; the flat
// shape is what the live bridge returns.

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
  // Flat live-bridge fields (parseOutcomeText), mirroring the nested
  // payment fields when present at the top level instead.
  amountPaise?: unknown;
  merchant?: unknown;
  isIncome?: unknown;
  secretContext?: unknown;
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
  | { action: 'not_payment'; key: string; kind: string }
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
  // Live bridge derives this boolean natively from infoReasons; treat it
  // as authoritative when present, and still honor the reason codes.
  if (outcome.secretContext === true) return true;
  const codes = [...(outcome.infoReasons ?? []), ...(outcome.reviewReasons ?? [])];
  return codes.some((c) => typeof c === 'string' && c.trim() === 'secret_context');
}

/**
 * Decides what intake may do with one shared text + optional parsed
 * outcome. Secret-context outcomes are vetoed outright (OTP/secrets must
 * never prefill a booking form). A parsed outcome whose kind is not
 * debit/credit is an honest not-payment result (never a prefill, even if
 * contradictory payment fields ride along). Only a debit/credit payment
 * with a positive safe integer amount and a non-empty merchant may
 * prefill; everything else falls through to manual entry — never an
 * auto-book. A null/absent outcome (no bridge, stale binary) degrades
 * to manual entry.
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
  const outcome = input.outcome;
  const kind = typeof outcome?.kind === 'string' ? outcome.kind.trim() : '';
  if (kind && kind !== 'debit' && kind !== 'credit') {
    return { action: 'not_payment', key, kind };
  }
  // Nested ParseOutcome payment wins; otherwise read the flat live-bridge
  // fields off the outcome itself.
  const payment =
    outcome?.payment ??
    (outcome && outcome.amountPaise !== undefined
      ? { amountPaise: outcome.amountPaise, merchant: outcome.merchant, isIncome: outcome.isIncome }
      : null);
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
