/**
 * Learned raw merchant -> clean display name alias map.
 * JSON-serializable: normalized raw merchant key -> clean display name.
 * Complements merchantCategory.ts (merchant -> category); this map only
 * renames the merchant, it does not categorize.
 */
import { normalizeMerchantKey as baseNormalizeMerchantKey } from './merchantCategory.ts';

export type MerchantAliasMap = Record<string, string>;

export const MAX_MERCHANT_ALIASES = 500;

/**
 * Mirrors normalizeMerchantKey in merchantCategory.ts (trim, lowercase,
 * collapse whitespace), then punctuation-normalizes: apostrophe-like
 * characters are dropped ("McDonald's" -> "mcdonalds") and every other
 * run of non-[a-z0-9] characters becomes a single space
 * ("SWIGGY/LTD!!" -> "swiggy ltd"). Empty / punctuation-only -> "".
 */
export function normalizeMerchantKey(raw: string): string {
  if (typeof raw !== 'string') return '';
  return baseNormalizeMerchantKey(raw)
    .replace(/['’‘`´]/g, '')
    .replace(/[^a-z0-9]+/g, ' ')
    .trim()
    .replace(/\s+/g, ' ');
}

/**
 * Returns a safe alias map from untrusted persisted data. Non-object,
 * null, and array inputs yield {}. An entry is kept only when its key is
 * a string whose normalized form is non-empty and equal to the key
 * itself (dropping non-normalized keys and crafted "__proto__" keys),
 * its value is a string with non-empty trimmed form, and the value is
 * not a self-alias (normalized value differs from the key). The result
 * is built with Object.fromEntries so keys like "constructor" become
 * plain own properties.
 */
export function sanitizeAliasMap(value: unknown): MerchantAliasMap {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return {};
  const entries: [string, string][] = [];
  for (const [key, val] of Object.entries(value as Record<string, unknown>)) {
    if (typeof key !== 'string' || !key) continue;
    const normalized = normalizeMerchantKey(key);
    if (!normalized || normalized !== key) continue;
    if (typeof val !== 'string' || val.trim().length === 0) continue;
    if (normalizeMerchantKey(val) === key) continue;
    entries.push([key, val]);
  }
  return Object.fromEntries(entries);
}

/**
 * Returns a new map with rawMerchant aliased to cleanName, or the same
 * map when nothing is learnable (blank raw/clean, self-alias where the
 * normalized key equals the normalized clean name, or unchanged value).
 * Input is never mutated.
 *
 * Cap rule (deterministic): at most MAX_MERCHANT_ALIASES (500) entries.
 * Adding a NEW key when full evicts the lexicographically smallest
 * normalized key(s) first (code-unit order, independent of insertion
 * order and of JS Object.keys integer-like key ordering, so the result
 * is stable across JSON round-trips). Updating an existing key evicts
 * nothing.
 */
export function learnAlias(
  map: MerchantAliasMap,
  rawMerchant: string,
  cleanName: string,
): MerchantAliasMap {
  const key = normalizeMerchantKey(rawMerchant);
  const clean = typeof cleanName === 'string' ? cleanName.trim().replace(/\s+/g, ' ') : '';
  if (!key || !clean) return map;
  if (key === normalizeMerchantKey(clean)) return map;
  if (Object.prototype.hasOwnProperty.call(map, key) && map[key] === clean) return map;

  const next: MerchantAliasMap = { ...map };
  if (!Object.prototype.hasOwnProperty.call(map, key)) {
    while (Object.keys(next).length >= MAX_MERCHANT_ALIASES) {
      // Default sort is UTF-16 code-unit lexicographic order — deterministic
      // regardless of Object.keys ordering (integer-like keys first).
      const smallest = Object.keys(next).sort()[0];
      if (smallest === undefined) break;
      delete next[smallest];
    }
  }
  next[key] = clean;
  return next;
}

/** Normalized lookup; null when absent or blank. */
export function resolveAlias(map: MerchantAliasMap, rawMerchant: string): string | null {
  const key = normalizeMerchantKey(rawMerchant);
  if (!key) return null;
  if (!Object.prototype.hasOwnProperty.call(map, key)) return null;
  const value = map[key];
  return typeof value === 'string' && value.trim().length > 0 ? value : null;
}

/**
 * Drops entries whose clean name is not in validCleanNames (exact,
 * case-sensitive match after trimming). The input is sanitized first
 * (see sanitizeAliasMap), so garbage persisted values never throw.
 * Without a valid set, returns a sanitized copy. Input is never mutated.
 */
export function pruneAliases(
  map: MerchantAliasMap,
  validCleanNames?: readonly string[],
): MerchantAliasMap {
  const sanitized = sanitizeAliasMap(map);
  if (!validCleanNames) return sanitized;
  const valid = new Set<string>();
  for (const name of validCleanNames) {
    if (typeof name === 'string') valid.add(name.trim());
  }
  const entries: [string, string][] = [];
  for (const [key, value] of Object.entries(sanitized)) {
    if (valid.has(value.trim())) entries.push([key, value]);
  }
  return Object.fromEntries(entries);
}
