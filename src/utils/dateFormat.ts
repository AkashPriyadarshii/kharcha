/**
 * Date-order preference for numeric date fields. 'DMY' (05/01/2026) is the
 * default: it matches the day-first ordering the app already renders with
 * its en-IN named-month formats. 'MDY' renders 01/05/2026 and 'ISO' renders
 * 2026-01-05.
 */
export type DateFormatPref = 'DMY' | 'MDY' | 'ISO';

const pad2 = (value: number): string => String(value).padStart(2, '0');

/**
 * Formats `ms` in LOCAL time per `pref`. An invalid `ms` (non-finite, or
 * finite but outside the representable Date range) yields ''. An unknown
 * runtime pref falls back to DMY; persisted values are sanitised at the
 * store boundary (sanitizeDateFormat in storeHelpers) before they get here.
 */
export function formatDateDefault(ms: number, pref: DateFormatPref): string {
  if (!Number.isFinite(ms)) return '';
  const date = new Date(ms);
  if (Number.isNaN(date.getTime())) return '';
  const day = pad2(date.getDate());
  const month = pad2(date.getMonth() + 1);
  const year = String(date.getFullYear()).padStart(4, '0');
  switch (pref) {
    case 'MDY':
      return `${month}/${day}/${year}`;
    case 'ISO':
      return `${year}-${month}-${day}`;
    case 'DMY':
    default:
      return `${day}/${month}/${year}`;
  }
}
