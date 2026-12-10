export const CATEGORIES = [
  'Food',
  'Groceries',
  'Transport',
  'Travel',
  'Subscriptions',
  'Bills',
  'Health',
  'Shopping',
  'Other',
] as const;

export type Category = (typeof CATEGORIES)[number];

/**
 * Integer grouping for rendered rupees: 'in' is Indian lakh/crore grouping
 * (1,00,000) and 'intl' is thousands grouping (100,000). The 'in' default is
 * the pre-preference behaviour, byte for byte.
 */
export type NumberGrouping = 'in' | 'intl';

let numberGroupingConfig: NumberGrouping = 'in';

type NumberGroupingListener = (grouping: NumberGrouping) => void;

const numberGroupingListeners = new Set<NumberGroupingListener>();

/**
 * Applies a grouping preference module-wide; unknown runtime values fall back
 * to 'in'. On an actual change, subscribers are notified so retained/memoized
 * amount consumers can re-render instead of keeping stale grouping.
 */
export function setNumberGroupingConfig(grouping: NumberGrouping): void {
  const next = grouping === 'intl' ? 'intl' : 'in';
  if (next === numberGroupingConfig) return;
  numberGroupingConfig = next;
  for (const listener of [...numberGroupingListeners]) {
    try {
      listener(next);
    } catch {
      // One failing consumer must not block the preference flip for others.
    }
  }
}

/**
 * Subscribes to grouping changes (sized for useSyncExternalStore: the
 * snapshot is getNumberGroupingConfig). Returns an unsubscribe function.
 */
export function subscribeNumberGroupingConfig(listener: NumberGroupingListener): () => void {
  numberGroupingListeners.add(listener);
  return () => {
    numberGroupingListeners.delete(listener);
  };
}

export function getNumberGroupingConfig(): NumberGrouping {
  return numberGroupingConfig;
}

function resolveGrouping(grouping: NumberGrouping | undefined): NumberGrouping {
  if (grouping === 'in' || grouping === 'intl') return grouping;
  return numberGroupingConfig;
}

/**
 * Pure formatter with an explicit grouping. Sign, showPlus and non-finite
 * handling match formatPaise exactly; grouping only changes the commas.
 */
export function formatPaiseWithGrouping(
  paise: number,
  grouping: NumberGrouping,
  showPlus = false,
): string {
  if (!Number.isFinite(paise)) return '₹0';
  const resolved = grouping === 'intl' ? 'intl' : 'in';
  const rounded = Math.round(paise);
  const neg = rounded < 0;
  const abs = Math.abs(rounded);
  const rupees = Math.floor(abs / 100);
  const rem = abs % 100;
  const formattedInt = rupees.toLocaleString(resolved === 'intl' ? 'en-US' : 'en-IN');
  const dec = rem === 0 ? '' : `.${String(rem).padStart(2, '0')}`;
  const prefix = neg ? '-₹' : showPlus && rounded > 0 ? '+₹' : '₹';
  return `${prefix}${formattedInt}${dec}`;
}

/**
 * Default formatter used by every call site. With no grouping argument it
 * reads the module config (set at hydrate and on every preference change),
 * so one preference flip re-renders amounts everywhere with zero call-site
 * churn. Existing two-argument calls keep their exact meaning.
 */
export function formatPaise(paise: number, showPlus = false, grouping?: NumberGrouping): string {
  return formatPaiseWithGrouping(paise, resolveGrouping(grouping), showPlus);
}

/**
 * Whole-rupee summary formatter: rounds to the nearest rupee (paise
 * dropped) with the configured grouping. For summary surfaces (donut
 * centre/legend) where exact paise would crowd the label; detail rows
 * keep formatPaise. Non-finite -> '₹0', mirroring formatPaise.
 */
export function formatPaiseWhole(paise: number, showPlus = false, grouping?: NumberGrouping): string {
  if (!Number.isFinite(paise)) return '₹0';
  const resolved = resolveGrouping(grouping);
  const rupeesRounded = Math.round(Math.round(paise) / 100);
  const neg = rupeesRounded < 0;
  const formattedInt = Math.abs(rupeesRounded).toLocaleString(resolved === 'intl' ? 'en-US' : 'en-IN');
  const prefix = neg ? '-₹' : showPlus && rupeesRounded > 0 ? '+₹' : '₹';
  return `${prefix}${formattedInt}`;
}

export function splitRupeeParts(
  paise: number,
  grouping?: NumberGrouping,
): { main: string; paise: string } {
  if (!Number.isFinite(paise)) return { main: '₹0', paise: '.00' };
  const resolved = resolveGrouping(grouping);
  const rounded = Math.round(paise);
  const neg = rounded < 0;
  const abs = Math.abs(rounded);
  const rupees = Math.floor(abs / 100).toLocaleString(resolved === 'intl' ? 'en-US' : 'en-IN');
  const rem = String(abs % 100).padStart(2, '0');
  return { main: `${neg ? '-₹' : '₹'}${rupees}`, paise: `.${rem}` };
}

export function parseRupeesToPaise(input: string): number | null {
  const s = input.trim().replace(/,/g, '');
  if (!s || s.startsWith('-') || !/^\d+(?:\.\d{1,2})?$/.test(s)) return null;
  const [intPart, fracPart = ''] = s.split('.');
  const intVal = Number(intPart);
  if (!Number.isSafeInteger(intVal)) return null;
  const p1 = Number(fracPart[0] || 0);
  const p2 = Number(fracPart[1] || 0);
  const paise = intVal * 100 + p1 * 10 + p2;
  return Number.isSafeInteger(paise) ? paise : null;
}

export function parseSignedRupeesToPaise(input: string): number | null {
  const s = input.trim().replace(/,/g, '');
  if (!s) return null;
  const neg = s.startsWith('-');
  const body = neg || s.startsWith('+') ? s.slice(1) : s;
  const unsigned = parseRupeesToPaise(body);
  if (unsigned === null) return null;
  if (unsigned === 0) return 0;
  return neg ? -unsigned : unsigned;
}
