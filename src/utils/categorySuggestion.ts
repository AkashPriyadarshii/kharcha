/**
 * Derive-on-demand category suggestions over the live transaction list.
 *
 * The model is built in memory from eligible expenses every time a surface
 * opens (memoized on the transactions array identity by callers); nothing is
 * persisted, logged, or exported, so renames/deletes/restores are reflected
 * automatically and no merchant-derived counts ever leave the device.
 *
 * Precedence at call sites stays: smart rules > exact learned map >
 * hardcoded infer > this suggestion. This util only gates and labels its
 * own result; it never writes a category by itself.
 */
import {
  suggestCategory,
  trainCategoryModel,
  type CategoryExample,
  type CategoryModel,
  type CategorySuggestion,
} from './categoryModel.ts';
import { isPlaceholderMerchant } from './merchantCategory.ts';

export { type CategoryModel };

export const MIN_TOTAL_EXAMPLES = 5;
export const PRESELECT_CONFIDENCE = 0.6;
export const PRESELECT_MIN_EXAMPLES = 3;
export const HINT_CONFIDENCE = 0.45;
export const HINT_MIN_EXAMPLES = 2;

const SPECIAL_CATEGORY_NAMES: ReadonlySet<string> = new Set([
  'Income',
  'Refund',
  'Loan',
  'Transfer',
]);

const EXCLUDED_CORPUS_CATEGORIES: ReadonlySet<string> = new Set(['Other', 'Transfer']);

/** Structural subset of a transaction row needed to train the model. */
export interface CategorySuggestionTxLike {
  id?: number;
  merchant: string;
  category: string;
  amountPaise: number;
  isIncome?: boolean;
  needsReview?: boolean;
  isDeleted?: boolean;
}

export interface CategorySuggestionInput {
  merchant: string;
  amountPaise: number;
  isIncome?: boolean;
}

export type CategorySuggestionTier = 'preselect' | 'hint';

export type GatedCategorySuggestion = CategorySuggestion & {
  tier: CategorySuggestionTier;
};

export interface BuildCategoryModelOptions {
  /** Drop the transaction being suggested for, so it cannot train its own suggestion. */
  excludeId?: number;
}

function isEligibleExample(
  tx: CategorySuggestionTxLike,
  excludeId: number | undefined,
): tx is CategorySuggestionTxLike & { category: string } {
  if (!tx || typeof tx !== 'object') return false;
  if (excludeId !== undefined && tx.id === excludeId) return false;
  if (tx.isIncome || tx.needsReview || tx.isDeleted) return false;
  if (typeof tx.category !== 'string') return false;
  if (EXCLUDED_CORPUS_CATEGORIES.has(tx.category.trim())) return false;
  if (typeof tx.merchant !== 'string' || isPlaceholderMerchant(tx.merchant)) return false;
  if (!Number.isSafeInteger(tx.amountPaise) || tx.amountPaise <= 0) return false;
  return true;
}

/**
 * Train a fresh model from the currently eligible expense rows.
 * Build once via `trainCategoryModel` (never loop `addExamples` per row).
 */
export function buildCategoryModel(
  txs: readonly CategorySuggestionTxLike[],
  options?: BuildCategoryModelOptions,
): CategoryModel {
  const excludeId = options?.excludeId;
  const examples: CategoryExample[] = [];
  for (const tx of txs ?? []) {
    if (!isEligibleExample(tx, excludeId)) continue;
    examples.push({
      merchant: tx.merchant,
      category: tx.category.trim(),
      amountPaise: tx.amountPaise,
    });
  }
  return trainCategoryModel(examples);
}

/**
 * Gate a raw model suggestion for display/preselection.
 *
 * Returns null for income inputs, placeholder merchants, models trained on
 * fewer than `MIN_TOTAL_EXAMPLES` rows, suggestions outside `visibleNames`
 * or in the special categories, amount-only matches (no matched non-`amt:`
 * token), and anything below the hint thresholds. Otherwise labels the
 * result `preselect` (safe to apply when untouched) or `hint` (show only).
 * Preselect additionally requires specificity — confidence alone saturates
 * on a single generic token plus an `amt:` bucket, so preselect needs the
 * exact-merchant `m:` token matched or at least two distinct matched
 * non-`amt:` tokens; otherwise a preselect-grade result demotes to `hint`.
 */
export function suggestFor(
  input: CategorySuggestionInput,
  model: CategoryModel,
  visibleNames: readonly string[],
): GatedCategorySuggestion | null {
  if (!input || input.isIncome) return null;
  if (typeof input.merchant !== 'string' || isPlaceholderMerchant(input.merchant)) return null;
  if (!model || model.totalExamples < MIN_TOTAL_EXAMPLES) return null;

  const raw = suggestCategory(model, {
    merchant: input.merchant,
    amountPaise: input.amountPaise,
  });
  if (!raw) return null;
  if (SPECIAL_CATEGORY_NAMES.has(raw.category)) return null;
  if (!visibleNames || !visibleNames.includes(raw.category)) return null;
  if (!raw.signals.matchedTokens.some((t) => !t.startsWith('amt:'))) return null;

  const { confidence } = raw;
  const examples = raw.signals.examplesForCategory;
  const nonAmtMatched = [...new Set(raw.signals.matchedTokens.filter((t) => !t.startsWith('amt:')))];
  const hasSpecificMatch =
    nonAmtMatched.some((t) => t.startsWith('m:')) || nonAmtMatched.length >= 2;
  if (
    hasSpecificMatch &&
    confidence >= PRESELECT_CONFIDENCE &&
    examples >= PRESELECT_MIN_EXAMPLES
  ) {
    return { ...raw, tier: 'preselect' };
  }
  if (confidence >= HINT_CONFIDENCE && examples >= HINT_MIN_EXAMPLES) {
    return { ...raw, tier: 'hint' };
  }
  return null;
}
