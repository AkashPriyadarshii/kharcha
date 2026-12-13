import { parseRupeesToPaise } from './money.ts';

/**
 * Amount editing for the transaction editor (pure). The editor works in
 * rupees text; the store works in paise. An edit is valid only as a
 * positive whole number of paise above zero — anything else (blank, zero,
 * negative, garbage, unsafe magnitude) parses to null and is rejected
 * inline before any save is attempted.
 */
export function parseEditAmountPaise(input: unknown): number | null {
  if (typeof input !== 'string') return null;
  const paise = parseRupeesToPaise(input);
  if (paise === null || !Number.isSafeInteger(paise) || paise <= 0) return null;
  return paise;
}

/**
 * Seeds the editor input from stored paise (integer arithmetic only, no
 * float rounding): whole rupees plain, fraction trimmed (420.50 -> "420.5").
 * Non-positive / non-integer paise seed an empty input.
 */
export function formatEditAmountPaise(paise: number): string {
  if (!Number.isSafeInteger(paise) || paise <= 0) return '';
  const rupees = Math.floor(paise / 100);
  const frac = paise % 100;
  if (frac === 0) return String(rupees);
  const fracText = frac % 10 === 0 ? String(frac / 10) : String(frac).padStart(2, '0');
  return `${rupees}.${fracText}`;
}
