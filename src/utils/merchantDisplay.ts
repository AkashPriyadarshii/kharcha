export type CategoryIconKey =
  | 'coffee'
  | 'food'
  | 'groceries'
  | 'transport'
  | 'travel'
  | 'subscriptions'
  | 'bills'
  | 'health'
  | 'shopping'
  | 'transfer'
  | 'refund'
  | 'loan'
  | 'income'
  | 'cash'
  | 'other';

export type CornerBadgeKind = 'review' | 'upi' | 'card';

export interface MerchantLabelInput {
  merchant?: string | null;
  isIncome?: boolean;
  bankName?: string | null;
  paymentMethod?: string | null;
  sender?: string | null;
}

export interface CornerBadgeInput {
  needsReview?: boolean;
  paymentMethod?: string | null;
}

export const PAYMENT_METHOD_LABELS: Record<string, string> = {
  UPI: 'UPI',
  RUPAY_CC: 'RuPay CC',
  UPI_LITE: 'UPI Lite',
  UPI_CIRCLE: 'UPI Circle',
  CARD: 'Card',
  INTERNATIONAL_UPI: 'Intl UPI',
  BANK_TRANSFER: 'Bank',
  NEFT: 'NEFT',
  IMPS: 'IMPS',
  RTGS: 'RTGS',
  CASH: 'Cash',
};

const UNKNOWN_MERCHANTS = new Set([
  'unknown',
  'unknown merchant',
  'n/a',
  'na',
  'null',
  'none',
  '?',
  '-',
  '—',
]);

const UPI_METHODS = new Set(['UPI', 'UPI_LITE', 'UPI_CIRCLE', 'INTERNATIONAL_UPI']);
const CARD_METHODS = new Set(['CARD', 'RUPAY_CC']);

/** Format a paymentMethod + sender pair into a short display label. */
export function formatPaymentMethodLabel(
  paymentMethod?: string | null,
  sender?: string | null,
): string {
  const methodKey = paymentMethod?.trim();
  if (methodKey) {
    return PAYMENT_METHOD_LABELS[methodKey] ?? methodKey;
  }
  return sender === 'MANUAL' ? 'Manual' : 'SMS';
}

/**
 * Resolve a user-facing merchant title, replacing raw `"Unknown"` or blank
 * values with a contextual fallback like `"SBI Credit · UPI"`, `"HDFC Debit · SMS"`,
 * or `"Cash Expense"`.
 */
export function resolveMerchantLabel(tx: MerchantLabelInput): string {
  const raw = (tx.merchant ?? '').trim();
  if (raw && !UNKNOWN_MERCHANTS.has(raw.toLowerCase())) {
    return raw;
  }

  const isIncome = Boolean(tx.isIncome);
  const methodKey = tx.paymentMethod?.trim() ?? '';

  if (methodKey === 'CASH') {
    return isIncome ? 'Cash Income' : 'Cash Expense';
  }

  const bank = (tx.bankName ?? '').trim();
  const direction = isIncome ? 'Credit' : 'Debit';
  const methodLabel = formatPaymentMethodLabel(tx.paymentMethod, tx.sender);

  if (bank) {
    return `${bank} ${direction} · ${methodLabel}`;
  }

  if (tx.sender === 'MANUAL' && !methodKey) {
    return isIncome ? 'Manual Income' : 'Manual Expense';
  }

  if (methodKey) {
    return `${methodLabel} ${direction}`;
  }

  return `Bank ${direction} · ${methodLabel}`;
}

const BRAND_RULES: ReadonlyArray<{ key: CategoryIconKey; pattern: RegExp }> = [
  {
    key: 'coffee',
    pattern: /\b(starbucks|blue tokai|third wave|costa coffee|cafe coffee day|ccd|barista|tim hortons|chai|coffee|cafe)\b/i,
  },
  {
    key: 'groceries',
    pattern: /\b(blinkit|zepto|instamart|bigbasket|big basket|dmart|d-mart|jiomart|nature'?s basket|more supermarket|reliance smart|kirana|grocer|supermarket)\b/i,
  },
  {
    key: 'food',
    pattern: /\b(swiggy|zomato|eatsure|dominos|domino'?s|pizza hut|mcdonald'?s?|kfc|burger king|subway|haldiram|biryani|restaurant|bakery|bistro|dhaba)\b/i,
  },
  {
    key: 'transport',
    pattern: /\b(uber|ola|rapido|namma yatri|blusmart|metro|fastag|petrol|diesel|fuel|indian oil|hpcl|bpcl|shell|parking)\b/i,
  },
  {
    key: 'travel',
    pattern: /\b(indigo|air india|vistara|akasa|spicejet|makemytrip|goibibo|cleartrip|irctc|yatra|oyo|airbnb|booking\.com|flight|hotel|airline)\b/i,
  },
  {
    key: 'subscriptions',
    pattern: /\b(netflix|spotify|amazon prime|prime video|hotstar|disney|youtube|apple|icloud|google one|chatgpt|openai|claude|notion|cult\.?fit|gym|subscription)\b/i,
  },
  {
    key: 'bills',
    pattern: /\b(airtel|jio|vodafone|bsnl|bescom|tata power|adani electricity|electricity|broadband|act fibernet|indane|hp gas|bharat gas|water bill|recharge|dth|tata play|postpaid)\b/i,
  },
  {
    key: 'health',
    pattern: /\b(apollo|pharmeasy|1mg|netmeds|practo|medplus|hospital|clinic|pharmacy|medical|dental|diagnostic|thyrocare|lal path)\b/i,
  },
  {
    key: 'shopping',
    pattern: /\b(amazon|flipkart|myntra|ajio|nykaa|meesho|tatacliq|croma|reliance digital|decathlon|ikea|zara|h&m|uniqlo)\b/i,
  },
  {
    key: 'cash',
    pattern: /\b(atm|cash withdrawal)\b/i,
  },
];

const CATEGORY_MAP: Record<string, CategoryIconKey> = {
  food: 'food',
  dining: 'food',
  groceries: 'groceries',
  grocery: 'groceries',
  transport: 'transport',
  commute: 'transport',
  fuel: 'transport',
  travel: 'travel',
  subscriptions: 'subscriptions',
  subscription: 'subscriptions',
  entertainment: 'subscriptions',
  bills: 'bills',
  utilities: 'bills',
  recharge: 'bills',
  health: 'health',
  medical: 'health',
  shopping: 'shopping',
  transfer: 'transfer',
  refund: 'refund',
  loan: 'loan',
  income: 'income',
  salary: 'income',
  cash: 'cash',
  other: 'other',
};

const FINANCIAL_CATEGORY_KEYS = new Set<CategoryIconKey>([
  'transfer',
  'refund',
  'loan',
  'income',
]);

/**
 * Resolve a semantic icon key from a transaction's category and merchant name.
 * Financial categories (Transfer, Refund, Loan, Income) take precedence;
 * otherwise merchant brand keywords refine the category icon.
 */
export function resolveCategoryIconKey(
  category: string,
  merchant?: string | null,
): CategoryIconKey {
  const rawKey = (category ?? '').trim().toLowerCase();
  const catKey = Object.hasOwn(CATEGORY_MAP, rawKey) ? CATEGORY_MAP[rawKey] : undefined;
  if (catKey && FINANCIAL_CATEGORY_KEYS.has(catKey)) {
    return catKey;
  }

  const trimmedMerchant = (merchant ?? '').trim();
  const isKnownMerchant =
    trimmedMerchant.length > 0 && !UNKNOWN_MERCHANTS.has(trimmedMerchant.toLowerCase());

  if (catKey && catKey !== 'other') {
    if (catKey === 'food' && isKnownMerchant) {
      const coffeeRule = BRAND_RULES.find((rule) => rule.key === 'coffee');
      if (coffeeRule?.pattern.test(trimmedMerchant)) {
        return 'coffee';
      }
    }
    return catKey;
  }

  if (isKnownMerchant) {
    for (const rule of BRAND_RULES) {
      if (rule.pattern.test(trimmedMerchant)) {
        return rule.key;
      }
    }
  }

  return catKey ?? 'other';
}

/**
 * Determine the subtle corner badge for a transaction row squircle:
 * review warning takes priority, followed by UPI or card rail indicator.
 */
export function resolveCornerBadgeKind(tx: CornerBadgeInput): CornerBadgeKind | null {
  if (tx.needsReview) return 'review';
  const method = tx.paymentMethod?.trim() ?? '';
  if (UPI_METHODS.has(method)) return 'upi';
  if (CARD_METHODS.has(method)) return 'card';
  return null;
}
