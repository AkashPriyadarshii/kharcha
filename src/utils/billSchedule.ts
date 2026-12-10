/**
 * Tracked-bill calendar engine. Occurrences are always computed from the
 * ORIGINAL anchor (anchorMs when stored, else nextDueMs) with clamped
 * calendar steps (Jan31 -> Feb28 -> Mar31), never by adding a cadence to
 * the previous clamped result, so a short month cannot permanently drift
 * the due day.
 */
export interface TrackedBill {
  id: string;
  merchant: string;
  amountPaise: number;
  cadence: 'Weekly' | 'Monthly' | 'Yearly';
  nextDueMs: number;
  /** Immutable recurrence anchor (the original due day). Optional for
   * bills persisted before the anchor was stored separately: absent or
   * invalid anchors fall back to nextDueMs. When present, occurrences
   * are computed from it even after nextDueMs advances onto a clamped
   * short-month date, so Jan31 -> Feb28 -> Mar31 survives a payment. */
  anchorMs?: number | null;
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

/** Effective recurrence anchor: the stored immutable anchor when valid, else nextDueMs. */
export function recurrenceAnchorMs(bill: TrackedBill): number {
  const anchor = bill.anchorMs;
  return typeof anchor === 'number' && Number.isFinite(anchor) && anchor > 0
    ? anchor
    : bill.nextDueMs;
}

/**
 * Anchor to store after a bill edit. An explicit due-date or cadence
 * change re-anchors to the edited schedule (new nextDueMs when the due
 * date changes, else the current nextDueMs); any other edit preserves
 * the stored anchor, so payment/skip advances keep the original
 * recurrence (Jan31 -> Feb28 -> Mar31 survives a payment).
 */
export function reconciledAnchorMs(
  bill: TrackedBill,
  patch: { nextDueMs?: number; cadence?: TrackedBill['cadence'] },
): number | null | undefined {
  const dueChanged = patch.nextDueMs !== undefined && patch.nextDueMs !== bill.nextDueMs;
  const cadenceChanged = patch.cadence !== undefined && patch.cadence !== bill.cadence;
  if (!dueChanged && !cadenceChanged) return bill.anchorMs;
  return patch.nextDueMs ?? bill.nextDueMs;
}

/** Earliest unpaid occurrence boundary: paid/skipped occurrences before nextDueMs never resurface. */
function unpaidFromMs(bill: TrackedBill, fromMs: number): number {
  return Number.isFinite(bill.nextDueMs) ? Math.max(fromMs, bill.nextDueMs) : fromMs;
}

/** Occurrence `steps` cadence units after the original anchor, clamped. */
function occurrenceAtStep(bill: TrackedBill, steps: number): number {
  const anchorMs = recurrenceAnchorMs(bill);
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
  const anchorMs = recurrenceAnchorMs(bill);
  return Number.isFinite(anchorMs) && anchorMs > 0;
}

export function isBillEnded(bill: TrackedBill): boolean {
  return bill.totalPayments !== null && bill.paymentsMade >= bill.totalPayments;
}

/**
 * First step whose occurrence is at or after `fromMs`, estimated directly
 * from the anchor instead of walking every step from it: a restored bill
 * anchored years ago would otherwise exhaust MAX_STEPS before reaching a
 * current window and wrongly report no dues. Estimates land within one
 * cadence unit, then neighbouring steps are walked to the exact boundary,
 * preserving the original cadence (including clamped monthly anchors).
 */
function startingStep(bill: TrackedBill, fromMs: number): number {
  if (!Number.isFinite(fromMs)) return 0;
  const anchorMs = recurrenceAnchorMs(bill);
  if (anchorMs >= fromMs) return 0;
  const anchor = new Date(anchorMs);
  const target = new Date(fromMs);
  let step: number;
  if (bill.cadence === 'Weekly') {
    step = Math.ceil((fromMs - anchorMs) / (7 * DAY_MS));
  } else if (bill.cadence === 'Yearly') {
    step = target.getFullYear() - anchor.getFullYear() - 1;
  } else {
    step =
      (target.getFullYear() - anchor.getFullYear()) * 12 +
      (target.getMonth() - anchor.getMonth()) -
      1;
  }
  step = Math.max(0, step);
  while (step > 0 && occurrenceAtStep(bill, step - 1) >= fromMs) step -= 1;
  while (occurrenceAtStep(bill, step) < fromMs) step += 1;
  return step;
}

/**
 * Exclusive absolute step bound for a finite bill: the step of the next
 * unpaid occurrence (its nextDueMs) plus the remaining payment count.
 * With no stored anchor nextDueMs IS the anchor (step 0), so the bound is
 * exactly the remaining count — the final-unpaid-installment stop. With a
 * stored anchor the bound shifts by the steps already elapsed from the
 * anchor to nextDueMs, so far-future windows (startingStep >> 0) still
 * stop at the final installment instead of extending past it. Unbounded
 * (Infinity) when totalPayments is null.
 */
function finalStepExclusive(bill: TrackedBill): number {
  if (bill.totalPayments === null) return Infinity;
  const remaining = bill.totalPayments - bill.paymentsMade;
  if (remaining <= 0) return 0;
  return startingStep(bill, bill.nextDueMs) + remaining;
}

/** Smallest unpaid occurrence at or after `fromMs`, or null past the step cap / final installment. */
export function nextDueAfter(bill: TrackedBill, fromMs: number): number | null {
  if (!hasValidAnchor(bill) || isBillEnded(bill)) return null;
  const from = unpaidFromMs(bill, fromMs);
  const first = startingStep(bill, from);
  const finalStep = finalStepExclusive(bill);
  for (let steps = first; steps <= first + MAX_STEPS && steps < finalStep; steps += 1) {
    const dueMs = occurrenceAtStep(bill, steps);
    if (dueMs >= from) return dueMs;
  }
  return null;
}

/** Occurrences in [startMs, endMs] ascending, bounded by the remaining payments and capped at 64. */
export function occurrencesBetween(bill: TrackedBill, startMs: number, endMs: number): number[] {
  if (!hasValidAnchor(bill) || isBillEnded(bill) || endMs < startMs) return [];
  const from = unpaidFromMs(bill, startMs);
  const first = startingStep(bill, from);
  const finalStep = finalStepExclusive(bill);
  const out: number[] = [];
  for (let steps = first; steps <= first + MAX_STEPS && steps < finalStep && out.length < MAX_OCCURRENCES; steps += 1) {
    const dueMs = occurrenceAtStep(bill, steps);
    if (dueMs > endMs) break;
    if (dueMs >= from) out.push(dueMs);
  }
  return out;
}
