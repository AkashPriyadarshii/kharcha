const UPI_WINDOW_MS = 24 * 60 * 60 * 1000;
const CHARGE_WINDOW_MS = 10 * 60 * 1000;
const UPI_REF_RE = /^\d{12}$/;
const ARTIFACT_TEXT_RE =
  /\b(avl\.?\s*limit|available\s*limit|avl\.?\s*bal(?:ance)?|available\s*bal(?:ance)?|credit\s*limit)\b/i;

export interface DedupeTransaction {
  id?: number;
  amountPaise: number;
  merchant: string;
  category?: string;
  isIncome: boolean;
  upiRef: string | null;
  balancePaise?: number | null;
  accountMask: string | null;
  bankName: string | null;
  needsReview?: boolean;
  paymentMethod?: string | null;
  note?: string | null;
  sender: string;
  timestampMs: number;
  contentHash?: string;
  isDeleted?: boolean;
  userEdited?: boolean;
}

export interface DedupeResult<T extends DedupeTransaction> {
  unique: T[];
  duplicatesRemoved: number;
  repaired: number;
}

function normalizeAccountMask(mask: string | null | undefined): string {
  if (!mask) return '';
  return mask.replace(/[^a-zA-Z0-9]/g, '').replace(/^[xX]+/, '').toLowerCase();
}

function areAccountMasksCompatible(a: string | null | undefined, b: string | null | undefined): boolean {
  const normA = normalizeAccountMask(a);
  const normB = normalizeAccountMask(b);
  if (!normA || !normB) return true;
  return normA === normB || normA.endsWith(normB) || normB.endsWith(normA);
}

function isNotificationSender(sender: string): boolean {
  const trimmed = sender.trim();
  return trimmed.includes('.') || /^notif/i.test(trimmed);
}

function normalizeBankName(bankName: string | null | undefined): string {
  if (!bankName) return '';
  return bankName
    .toLowerCase()
    .replace(/\bstate\s+bank\s+of\s+india\b/g, 'sbi')
    .replace(/[^a-z0-9\s]/g, ' ')
    .replace(/\b(bank|ltd|limited|credit|debit|card|india)\b/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}

function normalizeMerchant(merchant: string | null | undefined): string {
  if (!merchant) return '';
  return merchant
    .toLowerCase()
    .replace(/[^a-z0-9\s]/g, ' ')
    .replace(/\b(pvt|ltd|limited|private|llp|inc|india|technologies|services)\b/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}

function hasValidMatchingUpiRef(a: DedupeTransaction, b: DedupeTransaction): boolean {
  const refA = a.upiRef?.trim() ?? '';
  const refB = b.upiRef?.trim() ?? '';
  return UPI_REF_RE.test(refA) && refA === refB;
}

function hasDistinctValidUpiRefs(a: DedupeTransaction, b: DedupeTransaction): boolean {
  const refA = a.upiRef?.trim() ?? '';
  const refB = b.upiRef?.trim() ?? '';
  return UPI_REF_RE.test(refA) && UPI_REF_RE.test(refB) && refA !== refB;
}

function hasParseArtifactMarker(tx: DedupeTransaction): boolean {
  const merchant = tx.merchant?.trim() ?? '';
  const note = tx.note?.trim() ?? '';
  return (
    merchant.length === 0 ||
    normalizeMerchant(merchant).length === 0 ||
    /^unknown$/i.test(merchant) ||
    ARTIFACT_TEXT_RE.test(merchant) ||
    ARTIFACT_TEXT_RE.test(note)
  );
}

function isDroppedDecimalAmount(artifactPaise: number, cleanPaise: number): boolean {
  if (cleanPaise <= 0 || artifactPaise <= 0) return false;
  if (artifactPaise === cleanPaise * 100 || artifactPaise === cleanPaise * 10) {
    return true;
  }
  return (
    artifactPaise % 100 === 0 &&
    cleanPaise % 100 !== 0 &&
    Math.floor(cleanPaise / 100) * 100 === artifactPaise
  );
}

/**
 * Checks whether two transactions represent the same UPI transfer/payment
 * using 12-digit UPI ref, 24h window, exact amount, direction, and account mask.
 */
export function isSameUpiTransaction(a: DedupeTransaction, b: DedupeTransaction): boolean {
  if (!hasValidMatchingUpiRef(a, b)) return false;
  if (Math.abs(a.timestampMs - b.timestampMs) > UPI_WINDOW_MS) return false;
  if (a.amountPaise !== b.amountPaise) return false;
  if (a.isIncome !== b.isIncome) return false;
  return areAccountMasksCompatible(a.accountMask, b.accountMask);
}

/**
 * Checks whether a Notification and an SMS represent the same underlying charge
 * within a 10-minute window on normalized bankName, merchant, and amount.
 */
export function isSameCharge(a: DedupeTransaction, b: DedupeTransaction): boolean {
  if (isNotificationSender(a.sender) === isNotificationSender(b.sender)) return false;
  if (Math.abs(a.timestampMs - b.timestampMs) > CHARGE_WINDOW_MS) return false;
  if (a.amountPaise !== b.amountPaise) return false;
  if (a.isIncome !== b.isIncome) return false;
  if (!areAccountMasksCompatible(a.accountMask, b.accountMask)) return false;
  if (hasDistinctValidUpiRefs(a, b)) return false;

  const bankA = normalizeBankName(a.bankName);
  const bankB = normalizeBankName(b.bankName);
  if (!bankA || bankA !== bankB) return false;

  const merchA = normalizeMerchant(a.merchant);
  const merchB = normalizeMerchant(b.merchant);
  return Boolean(merchA) && merchA === merchB;
}

/**
 * Detects when `existing` is a parse artifact (e.g. Avl Limit captured or dropped decimal)
 * and `incoming` is a cleaner parse of the same transaction, without overwriting user edits.
 */
export function isParseArtifact(existing: DedupeTransaction, incoming: DedupeTransaction): boolean {
  if (existing.userEdited) return false;
  if (existing.isDeleted || incoming.isDeleted) return false;
  if (existing.isIncome !== incoming.isIncome) return false;
  if (incoming.amountPaise <= 0) return false;
  if (hasDistinctValidUpiRefs(existing, incoming)) return false;
  if (hasParseArtifactMarker(incoming)) return false;

  const sameUpi =
    hasValidMatchingUpiRef(existing, incoming) &&
    areAccountMasksCompatible(existing.accountMask, incoming.accountMask) &&
    Math.abs(existing.timestampMs - incoming.timestampMs) <= UPI_WINDOW_MS;

  const bankA = normalizeBankName(existing.bankName);
  const bankB = normalizeBankName(incoming.bankName);
  const merchA = normalizeMerchant(existing.merchant);
  const merchB = normalizeMerchant(incoming.merchant);
  const sameContext =
    Boolean(bankA) &&
    bankA === bankB &&
    areAccountMasksCompatible(existing.accountMask, incoming.accountMask) &&
    Math.abs(existing.timestampMs - incoming.timestampMs) <= CHARGE_WINDOW_MS &&
    (hasParseArtifactMarker(existing) || (Boolean(merchA) && merchA === merchB));

  if (!sameUpi && !sameContext) return false;

  if (hasParseArtifactMarker(existing)) return true;

  if (
    incoming.balancePaise != null &&
    existing.amountPaise === incoming.balancePaise &&
    incoming.amountPaise !== incoming.balancePaise
  ) {
    return true;
  }

  if (
    (sameUpi || (Boolean(existing.needsReview) && !incoming.needsReview)) &&
    isDroppedDecimalAmount(existing.amountPaise, incoming.amountPaise)
  ) {
    return true;
  }

  return Boolean(existing.needsReview) && !incoming.needsReview && existing.amountPaise === incoming.amountPaise;
}

/**
 * Deduplicates transactions across UPI refs and Notification-vs-SMS channels,
 * while self-healing parse artifacts in-place.
 */
export function dedupeTransactions<T extends DedupeTransaction>(transactions: readonly T[]): DedupeResult<T> {
  const unique: T[] = [];
  const pairedByCharge = new Set<number>();
  let duplicatesRemoved = 0;
  let repaired = 0;

  for (const incoming of transactions) {
    if (incoming.isDeleted) {
      unique.push(incoming);
      continue;
    }

    let handled = false;
    for (let i = 0; i < unique.length; i += 1) {
      const existing = unique[i];
      if (existing.isDeleted) continue;

      if (isParseArtifact(existing, incoming)) {
        const resolvedCategory =
          incoming.category && incoming.category !== 'Other'
            ? incoming.category
            : existing.category ?? incoming.category;
        unique[i] = {
          ...existing,
          amountPaise: incoming.amountPaise,
          merchant: incoming.merchant,
          category: resolvedCategory,
          needsReview: incoming.needsReview ?? false,
          upiRef: incoming.upiRef ?? existing.upiRef,
          balancePaise: incoming.balancePaise ?? existing.balancePaise,
          accountMask: incoming.accountMask ?? existing.accountMask,
          bankName: incoming.bankName ?? existing.bankName,
          paymentMethod: incoming.paymentMethod ?? existing.paymentMethod,
          note: incoming.note ?? existing.note,
          userEdited: Boolean(existing.userEdited || incoming.userEdited),
        };
        repaired += 1;
        handled = true;
        break;
      }

      if (isParseArtifact(incoming, existing)) {
        duplicatesRemoved += 1;
        handled = true;
        break;
      }

      if (isSameUpiTransaction(existing, incoming)) {
        duplicatesRemoved += 1;
        handled = true;
        break;
      }

      if (!pairedByCharge.has(i) && isSameCharge(existing, incoming)) {
        pairedByCharge.add(i);
        duplicatesRemoved += 1;
        handled = true;
        break;
      }
    }

    if (!handled) {
      unique.push(incoming);
    }
  }

  return { unique, duplicatesRemoved, repaired };
}
