import { resolveCategoryIconKey, type CategoryIconKey } from './merchantDisplay.ts';

const VIOLET_COLORS = new Set(['#A78BFA', '#7C3AED']);

/**
 * Registered ring positions mirroring TransactionRow's CATEGORY_VISUALS
 * tones for ring indices 0-3 (groceries/cash 0, transport/travel/transfer
 * 1, food/coffee/bills 2, health/loan 3). Violet is the last entry in
 * both palettes, so filtering it out leaves positions 0-3 unchanged.
 * Subscriptions/shopping used index 4 (violet) in TransactionRow; violet
 * is excluded from donut colours, so they fall through to the hash.
 * Income/refund/other tones are not ring colours and also hash.
 */
const REGISTERED_RING_INDEX: Partial<Record<CategoryIconKey, number>> = {
  groceries: 0,
  cash: 0,
  transport: 1,
  travel: 1,
  transfer: 1,
  food: 2,
  coffee: 2,
  bills: 2,
  health: 3,
  loan: 3,
};

/** djb2 over the normalised name — pure, order-independent, stable per category. */
function hashCategory(normalized: string): number {
  let hash = 5381;
  for (let i = 0; i < normalized.length; i += 1) {
    hash = ((hash * 33) ^ normalized.charCodeAt(i)) >>> 0;
  }
  return hash;
}

/**
 * Stable colour for a category: the registered TransactionRow tone when
 * the category resolves to one, otherwise a stable hash of the category
 * name into the violet-filtered ring palette. Same category -> same
 * colour across calls, renders, and orderings; violet never returns.
 */
export function getCategoryColor(
  category: string,
  ringColors: readonly string[],
  fallbackColor = '#888888',
): string {
  const palette = ringColors.filter((c) => !VIOLET_COLORS.has(c.trim().toUpperCase()));
  if (palette.length === 0) return fallbackColor;
  const registered = REGISTERED_RING_INDEX[resolveCategoryIconKey(category)];
  if (registered !== undefined) return palette[registered % palette.length];
  return palette[hashCategory(category.trim().toLowerCase()) % palette.length];
}
