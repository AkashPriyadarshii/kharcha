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

export function formatPaise(paise: number, showPlus = false): string {
  const rounded = Math.round(paise);
  const neg = rounded < 0;
  const abs = Math.abs(rounded);
  const rupees = Math.floor(abs / 100);
  const rem = abs % 100;
  const formattedInt = rupees.toLocaleString('en-IN');
  const dec = rem === 0 ? '' : `.${String(rem).padStart(2, '0')}`;
  const prefix = neg ? '-₹' : showPlus && rounded > 0 ? '+₹' : '₹';
  return `${prefix}${formattedInt}${dec}`;
}

export function splitRupeeParts(paise: number): { main: string; paise: string } {
  const rounded = Math.round(paise);
  const neg = rounded < 0;
  const abs = Math.abs(rounded);
  const rupees = Math.floor(abs / 100).toLocaleString('en-IN');
  const rem = String(abs % 100).padStart(2, '0');
  return { main: `${neg ? '-₹' : '₹'}${rupees}`, paise: `.${rem}` };
}

export function parseRupeesToPaise(input: string): number | null {
  const s = input.trim().replace(/,/g, '');
  if (!s || s.startsWith('-') || !/^\d+(?:\.\d+)?$/.test(s)) return null;
  const [intPart, fracPart = ''] = s.split('.');
  const intVal = Number(intPart);
  if (!Number.isSafeInteger(intVal)) return null;
  const p1 = Number(fracPart[0] || 0);
  const p2 = Number(fracPart[1] || 0);
  const roundUp = Number(fracPart[2] || 0) >= 5;
  const paise = intVal * 100 + p1 * 10 + p2 + (roundUp ? 1 : 0);
  return Number.isSafeInteger(paise) ? paise : null;
}

export function parseSignedRupeesToPaise(input: string): number | null {
  const s = input.trim().replace(/,/g, '');
  if (!s) return null;
  const neg = s.startsWith('-');
  const body = neg ? s.slice(1) : s;
  const unsigned = parseRupeesToPaise(body);
  if (unsigned === null) return null;
  if (unsigned === 0) return 0;
  return neg ? -unsigned : unsigned;
}
