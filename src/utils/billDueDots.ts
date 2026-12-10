import { isBillEnded, occurrencesBetween } from './billSchedule.ts';
import type { TrackedBill } from './billSchedule.ts';

const MAX_BILLS = 200;

function pad2(value: number): string {
  return String(value).padStart(2, '0');
}

/** Local YYYY-MM-DD key for a timestamp, or '' for an invalid timestamp. */
export function dateKeyLocal(ms: number): string {
  if (!Number.isFinite(ms)) return '';
  const d = new Date(ms);
  if (!Number.isFinite(d.getTime())) return '';
  return `${String(d.getFullYear()).padStart(4, '0')}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}`;
}

/**
 * Due-day keys (YYYY-MM-DD) for one calendar month, derived from the same
 * anchored occurrences the store advances on. Keys carry no amounts or
 * merchants; inactive and ended bills never dot.
 */
export function dueDateKeysForMonth(
  bills: readonly TrackedBill[],
  year: number,
  month: number,
): Set<string> {
  const keys = new Set<string>();
  if (!Number.isInteger(month) || month < 0 || month > 11) return keys;
  if (!Number.isInteger(year) || !Array.isArray(bills)) return keys;

  const monthStartMs = new Date(year, month, 1).getTime();
  const monthEndExclusiveMs = new Date(year, month + 1, 1).getTime();
  if (!Number.isFinite(monthStartMs) || !Number.isFinite(monthEndExclusiveMs)) return keys;

  for (const bill of bills.slice(0, MAX_BILLS)) {
    if (!bill || !bill.active || isBillEnded(bill)) continue;
    const occurrences = occurrencesBetween(bill, monthStartMs, monthEndExclusiveMs - 1);
    for (const dueMs of occurrences) {
      const key = dateKeyLocal(dueMs);
      if (key) keys.add(key);
    }
  }
  return keys;
}
