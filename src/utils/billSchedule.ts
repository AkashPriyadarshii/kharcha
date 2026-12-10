/**
 * Tracked-bill calendar engine. Occurrences are always computed from the
 * ORIGINAL nextDueMs anchor with clamped calendar steps (Jan31 -> Feb28 ->
 * Mar31), never by adding a cadence to the previous clamped result, so a
 * short month cannot permanently drift the due day.
 */
export interface TrackedBill {
  id: string;
  merchant: string;
  amountPaise: number;
  cadence: 'Weekly' | 'Monthly' | 'Yearly';
  nextDueMs: number;
  lastPaidMs: number | null;
  paymentsMade: number;
  totalPayments: number | null;
  fundingAccountKey: string | null;
  active: boolean;
  note: string | null;
}

const DAY_MS = 86_400_000;
const MAX_STEPS = 400;
const MAX_OCCURRENCES = 64;

/** Occurrence `steps` cadence units after the original anchor, clamped. */
function occurrenceAtStep(bill: TrackedBill, steps: number): number {
  const anchorMs = bill.nextDueMs;
  const anchor = new Date(anchorMs);
  if (bill.cadence === 'Weekly') {
    return anchorMs + steps * 7 * DAY_MS;
  }
  if (bill.cadence === 'Yearly') {
    const year = anchor.getFullYear() + steps;
    const lastDay = new Date(year, anchor.getMonth() + 1, 0).getDate();
    return new Date(
      year,
      anchor.getMonth(),
      Math.min(anchor.getDate(), lastDay),
      anchor.getHours(), anchor.getMinutes(), anchor.getSeconds(), anchor.getMilliseconds(),
    ).getTime();
  }
  const target = new Date(anchor.getFullYear(), anchor.getMonth() + steps, 1);
  const lastDay = new Date(target.getFullYear(), target.getMonth() + 1, 0).getDate();
  return new Date(
    target.getFullYear(),
    target.getMonth(),
    Math.min(anchor.getDate(), lastDay),
    anchor.getHours(), anchor.getMinutes(), anchor.getSeconds(), anchor.getMilliseconds(),
  ).getTime();
}

function hasValidAnchor(bill: TrackedBill): boolean {
  return Number.isFinite(bill.nextDueMs) && bill.nextDueMs > 0;
}

export function isBillEnded(bill: TrackedBill): boolean {
  return bill.totalPayments !== null && bill.paymentsMade >= bill.totalPayments;
}

/** Smallest occurrence at or after `fromMs`, or null past the step cap. */
export function nextDueAfter(bill: TrackedBill, fromMs: number): number | null {
  if (!hasValidAnchor(bill) || isBillEnded(bill)) return null;
  for (let steps = 0; steps <= MAX_STEPS; steps += 1) {
    const dueMs = occurrenceAtStep(bill, steps);
    if (dueMs >= fromMs) return dueMs;
  }
  return null;
}

/** Occurrences in [startMs, endMs] ascending, bounded by the remaining payments and capped at 64. */
export function occurrencesBetween(bill: TrackedBill, startMs: number, endMs: number): number[] {
  if (!hasValidAnchor(bill) || isBillEnded(bill) || endMs < startMs) return [];
  const stepLimit = bill.totalPayments === null
    ? MAX_STEPS + 1
    : Math.min(MAX_STEPS + 1, bill.totalPayments - bill.paymentsMade);
  const out: number[] = [];
  for (let steps = 0; steps < stepLimit && out.length < MAX_OCCURRENCES; steps += 1) {
    const dueMs = occurrenceAtStep(bill, steps);
    if (dueMs > endMs) break;
    if (dueMs >= startMs) out.push(dueMs);
  }
  return out;
}
