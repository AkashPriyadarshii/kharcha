export type CategoryExample = {
  merchant: string;
  amountPaise: number;
  category: string;
};

export type CategoryModel = {
  categories: string[];
  tokenCounts: Record<string, Record<string, number>>;
  categoryCounts: Record<string, number>;
  amountSums: Record<string, number>;
  totalExamples: number;
};

type SuggestInput = {
  merchant: string;
  amountPaise: number;
};

export type CategorySuggestion = {
  category: string;
  confidence: number;
  signals: {
    matchedTokens: string[];
    examplesForCategory: number;
  };
};

const MAX_TOKENS = 12;
const ALPHA = 1;

function isValidAmount(amountPaise: number): boolean {
  return Number.isSafeInteger(amountPaise) && amountPaise > 0;
}

function normalizeMerchant(merchant: string): string {
  return merchant.trim().toLowerCase().replace(/\s+/g, ' ');
}

function amountBucket(amountPaise: number): number {
  const log = Math.floor(Math.log10(amountPaise));
  if (log < 0) return 0;
  if (log > 7) return 7;
  return log;
}

function tokenizeMerchant(merchant: string): string[] {
  const normalized = normalizeMerchant(merchant);
  if (!normalized) return [];
  const parts = normalized.split(/[^a-z0-9]+/g).filter((t) => t.length >= 2);
  const out: string[] = [];
  for (const t of parts) {
    if (!out.includes(t)) out.push(t);
    if (out.length >= MAX_TOKENS) break;
  }
  return out;
}

export function featuresFor(input: SuggestInput): string[] {
  const normalized = normalizeMerchant(input.merchant);
  const tokens = tokenizeMerchant(input.merchant);
  const feats: string[] = [];
  if (normalized) {
    // exact merchant token is a feature when there is a usable normalized merchant
    // (kept even if no len>=2 tokens, but only if it has alnum content)
    const hasAlnum = /[a-z0-9]/.test(normalized);
    if (hasAlnum) feats.push(`m:${normalized}`);
  }
  for (const t of tokens) feats.push(t);
  if (isValidAmount(input.amountPaise)) feats.push(`amt:${amountBucket(input.amountPaise)}`);
  // dedupe while preserving order
  const out: string[] = [];
  for (const f of feats) {
    if (!out.includes(f)) out.push(f);
  }
  return out;
}

function hasUsableMerchantToken(input: SuggestInput): boolean {
  const tokens = tokenizeMerchant(input.merchant);
  const normalized = normalizeMerchant(input.merchant);
  return tokens.length > 0 || (normalized.length > 0 && /[a-z0-9]/.test(normalized));
}

function emptyModel(): CategoryModel {
  return {
    categories: [],
    tokenCounts: {},
    categoryCounts: {},
    amountSums: {},
    totalExamples: 0,
  };
}

// Own-property-only read: absent inherited names ("constructor",
// "__proto__", ...) must read as undefined, never the inherited value.
function getOwn<T>(record: Record<string, T>, key: string): T | undefined {
  return Object.hasOwn(record, key) ? record[key] : undefined;
}

function cloneModel(model: CategoryModel): CategoryModel {
  // Object.fromEntries defines own properties, so "__proto__" categories
  // stay own properties instead of mutating the result's prototype.
  const tokenCounts = Object.fromEntries(
    Object.entries(model.tokenCounts).map(([cat, counts]) => [cat, { ...counts }]),
  );
  return {
    categories: [...model.categories],
    tokenCounts,
    categoryCounts: Object.fromEntries(Object.entries(model.categoryCounts)),
    amountSums: Object.fromEntries(Object.entries(model.amountSums)),
    totalExamples: model.totalExamples,
  };
}

function isValidExample(ex: CategoryExample): boolean {
  if (!ex || typeof ex !== 'object') return false;
  if (typeof ex.merchant !== 'string' || normalizeMerchant(ex.merchant).length === 0) return false;
  if (typeof ex.category !== 'string' || ex.category.trim().length === 0) return false;
  if (!isValidAmount(ex.amountPaise)) return false;
  return true;
}

export function trainCategoryModel(examples: CategoryExample[]): CategoryModel {
  return addExamples(emptyModel(), examples);
}

export function addExamples(model: CategoryModel, examples: CategoryExample[]): CategoryModel {
  const next = cloneModel(model);
  // Maps internally so inherited-name categories/tokens ("constructor",
  // "__proto__", ...) are counted as ordinary keys; materialized back to
  // plain records with Object.fromEntries at the end.
  const categoryCounts = new Map<string, number>(Object.entries(next.categoryCounts));
  const amountSums = new Map<string, number>(Object.entries(next.amountSums));
  const tokenCounts = new Map<string, Map<string, number>>(
    Object.entries(next.tokenCounts).map(([cat, bag]) => [cat, new Map(Object.entries(bag))]),
  );
  let totalExamples = next.totalExamples;
  for (const ex of examples) {
    if (!isValidExample(ex)) continue;
    const category = ex.category.trim();
    const feats = featuresFor({ merchant: ex.merchant, amountPaise: ex.amountPaise });
    if (feats.length === 0) continue;
    if (!categoryCounts.has(category)) {
      categoryCounts.set(category, 0);
      tokenCounts.set(category, new Map());
      amountSums.set(category, 0);
      if (!next.categories.includes(category)) next.categories.push(category);
    }
    categoryCounts.set(category, (categoryCounts.get(category) ?? 0) + 1);
    // Saturate instead of overflowing past MAX_SAFE_INTEGER.
    amountSums.set(
      category,
      Math.min(
        Number.MAX_SAFE_INTEGER,
        (amountSums.get(category) ?? 0) + ex.amountPaise,
      ),
    );
    totalExamples += 1;
    const bag = tokenCounts.get(category) ?? new Map<string, number>();
    tokenCounts.set(category, bag);
    for (const f of feats) {
      bag.set(f, (bag.get(f) ?? 0) + 1);
    }
  }
  next.categories.sort((a, b) => a.localeCompare(b));
  return {
    categories: next.categories,
    tokenCounts: Object.fromEntries(
      [...tokenCounts.entries()].map(([cat, bag]) => [cat, Object.fromEntries(bag)]),
    ),
    categoryCounts: Object.fromEntries(categoryCounts),
    amountSums: Object.fromEntries(amountSums),
    totalExamples,
  };
}

function vocab(model: CategoryModel): Set<string> {
  const v = new Set<string>();
  for (const bag of Object.values(model.tokenCounts)) {
    for (const t of Object.keys(bag)) v.add(t);
  }
  return v;
}

function totalTokensOfCategory(model: CategoryModel, category: string): number {
  const bag = getOwn(model.tokenCounts, category) ?? {};
  let sum = 0;
  for (const n of Object.values(bag)) sum += n;
  return sum;
}

export function suggestCategory(
  model: CategoryModel,
  input: SuggestInput,
): CategorySuggestion | null {
  if (!model || model.totalExamples <= 0 || model.categories.length === 0) return null;
  const hasMerchant = hasUsableMerchantToken(input);
  const hasAmount = isValidAmount(input.amountPaise);
  if (!hasMerchant && !hasAmount) return null;

  const feats = featuresFor(input);
  if (feats.length === 0) return null;

  const V = vocab(model);
  const vSize = V.size;
  if (vSize === 0) return null;

  // precompute totals (Map so "__proto__" categories are stored safely)
  const totals = new Map<string, number>();
  let allTotal = 0;
  for (const c of model.categories) {
    const t = totalTokensOfCategory(model, c);
    totals.set(c, t);
    allTotal += t;
  }

  // Complement NB: score_c = sum_{t in feats} log((complementCount(t,c) + alpha) / (complementTotal(c) + alpha*V))
  // lower is better (least like complement). Use natural log.
  const scored = model.categories.map((category) => {
    const complementTotal = allTotal - (totals.get(category) ?? 0);
    const denom = complementTotal + ALPHA * vSize;
    let score = 0;
    const catBag = getOwn(model.tokenCounts, category) ?? {};
    for (const t of feats) {
      // complement count of t = total count of t across all classes minus count in this class
      // getOwn so absent inherited-name tokens (e.g. "constructor") count as 0.
      let totalT = 0;
      for (const c of model.categories) {
        const bag = getOwn(model.tokenCounts, c);
        totalT += (bag ? getOwn(bag, t) : undefined) ?? 0;
      }
      const complementT = totalT - (getOwn(catBag, t) ?? 0);
      // CNB weight: input occurrences are 1 per feature token here
      score += Math.log((complementT + ALPHA) / denom);
    }
    return { category, score, examplesForCategory: getOwn(model.categoryCounts, category) ?? 0 };
  });

  // pick best: lowest score (most unlike complement). tie-break: higher count then category asc.
  scored.sort((a, b) => {
    if (a.score !== b.score) return a.score - b.score; // lower is better
    if (b.examplesForCategory !== a.examplesForCategory) return b.examplesForCategory - a.examplesForCategory;
    return a.category.localeCompare(b.category);
  });

  const best = scored[0];

  // confidence via softmax over -score
  const negScores = scored.map((s) => -s.score);
  const maxNeg = Math.max(...negScores);
  let sumExp = 0;
  const exps = negScores.map((n) => {
    const e = Math.exp(n - maxNeg);
    sumExp += e;
    return e;
  });
  const bestIdx = 0; // after sort, best is index 0
  const confidence = sumExp > 0 ? exps[bestIdx] / sumExp : 0;

  // matchedTokens: input tokens present in model vocabulary (seen as features)
  const matchedTokens = feats.filter((t) => V.has(t));

  return {
    category: best.category,
    confidence,
    signals: {
      matchedTokens,
      examplesForCategory: best.examplesForCategory,
    },
  };
}
