/**
 * Learned merchant -> category map (clean-room behaviour).
 * When the user recategorizes a real merchant, we remember it and apply it
 * to later captures that land in "Other". Keys are direction-scoped
 * (`e:` expense / `i:` income) so an income lesson never leaks into spends.
 * Placeholder/channel merchants ("UPI Payment", ATM, cash…) teach nothing —
 * they carry no merchant signal.
 */
export type MerchantCategoryMap = Record<string, string>;

const PLACEHOLDER_KEYS = new Set([
  '',
  'upi payment',
  'upi',
  'payment',
  'transaction',
  'atm',
  'cash withdrawal',
  'self transfer',
  'unknown',
  'other',
  'bank transfer',
  'neft',
  'imps',
  'rtgs',
]);

export function normalizeMerchantKey(merchant: string): string {
  return merchant.trim().toLowerCase().replace(/\s+/g, ' ');
}

export function merchantCategoryKey(merchant: string, isIncome: boolean): string {
  return `${isIncome ? 'i' : 'e'}:${normalizeMerchantKey(merchant)}`;
}

export function isPlaceholderMerchant(merchant: string): boolean {
  const key = normalizeMerchantKey(merchant);
  return key.length < 2 || PLACEHOLDER_KEYS.has(key);
}

export function isOtherCategory(category: string): boolean {
  return category.trim().toLowerCase() === 'other';
}

/** Returns a new map with the lesson stored, or the same map when nothing is learnable. */
export function learnCategory(
  map: MerchantCategoryMap,
  merchant: string,
  category: string,
  isIncome: boolean,
): MerchantCategoryMap {
  const cleanCategory = category.trim();
  if (!cleanCategory || isOtherCategory(cleanCategory)) return map;
  if (isPlaceholderMerchant(merchant)) return map;
  const key = merchantCategoryKey(merchant, isIncome);
  if (map[key] === cleanCategory) return map;
  return { ...map, [key]: cleanCategory };
}

/**
 * Removes one direction-scoped lesson (explicit edit back to "Other").
 * Returns the same map when no lesson exists for that key. Placeholder
 * merchants carry no learnable lesson, so clearing one is a no-op unless
 * a backup-restored map happens to hold the key.
 */
export function clearLearnedCategory(
  map: MerchantCategoryMap,
  merchant: string,
  isIncome: boolean,
): MerchantCategoryMap {
  const key = merchantCategoryKey(merchant, isIncome);
  if (!Object.prototype.hasOwnProperty.call(map, key)) return map;
  const next = { ...map };
  delete next[key];
  return next;
}

export function learnedCategoryFor(
  map: MerchantCategoryMap,
  merchant: string,
  isIncome: boolean,
): string | null {
  return map[merchantCategoryKey(merchant, isIncome)] ?? null;
}

interface CategoryOverlayTxLike {
  merchant: string;
  category: string;
  isIncome: boolean;
  userEdited?: boolean;
}

/**
 * Overlay learned categories onto rows still in "Other". User-edited rows and
 * rows with a real category are never touched — the map only fills blanks.
 */
export function applyLearnedCategories<T extends CategoryOverlayTxLike>(
  txs: T[],
  map: MerchantCategoryMap,
): T[] {
  if (Object.keys(map).length === 0) return txs;
  let changed = false;
  const next = txs.map((tx) => {
    if (tx.userEdited || tx.category !== 'Other') return tx;
    const learned = learnedCategoryFor(map, tx.merchant, tx.isIncome);
    if (!learned || learned === tx.category) return tx;
    changed = true;
    return { ...tx, category: learned };
  });
  return changed ? next : txs;
}

/** Validate an untrusted parsed map (settings/backup): string→string, capped. */
export function sanitizeMerchantCategoryMap(raw: unknown, cap = 500): MerchantCategoryMap | null {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return null;
  const clean: MerchantCategoryMap = {};
  let count = 0;
  for (const [k, v] of Object.entries(raw as Record<string, unknown>)) {
    if (count >= cap) break;
    if (typeof v === 'string' && v.trim().length > 0 && v.length <= 40 && k.length <= 80) {
      clean[k] = v;
      count += 1;
    }
  }
  return clean;
}
