import { isBillEnded, occurrencesBetween } from './billSchedule.ts';
import type { TrackedBill } from './billSchedule.ts';

/**
 * Dated 45-day obligation timeline. Pure and derived only: it books
 * nothing and stores nothing. The feed merges two dated sources into
 * one sorted list the UI can render honestly:
 *
 * - bill events: every schedule occurrence of a tracked bill (or a
 *   caller-mapped subscription, see below) inside the window, carrying
 *   the bill's own amount;
 * - card-statement events: monthly statement-close dates only. Their
 *   amountPaise is always null — the amount owed at close is not
 *   knowable from the stored data, so no settlement amount and no due
 *   date is invented for cards. The close date is the only fact.
 *
 * Window is (nowMs, nowMs + horizonDays * 86400000]: occurrences
 * strictly after nowMs, with the horizon end inclusive. Ended and
 * inactive bills never contribute; invalid rows are skipped silently
 * (one corrupt row never poisons the valid siblings).
 */
export interface PaydayTimelineBillLike {
  id: string;
  merchant: string;
  amountPaise: number;
  cadence: 'Weekly' | 'Monthly' | 'Yearly';
  nextDueMs: number;
  lastPaidMs: number | null;
  paymentsMade: number;
  totalPayments: number | null;
  active: boolean;
}

/**
 * Structural card/calendar input. `active` is optional: only an
 * explicit false counts as inactive (undefined means active).
 * `statementDay` handling: the account sanitizer only persists 1..28,
 * but this util defensively accepts any safe integer 1..31 and clamps
 * it per month (min(statementDay, daysInMonth)), so a stored 31 lands
 * on Feb28 in a short February. Null, fractional, or out-of-1..31
 * values are skipped.
 */
export interface PaydayTimelineCardLike {
  key: string;
  label: string;
  statementDay: number | null;
  active?: boolean;
}

export type PaydayTimelineEvent =
  | { dateMs: number; kind: 'bill'; label: string; amountPaise: number; sourceId: string }
  | { dateMs: number; kind: 'card-statement'; label: string; amountPaise: null; sourceId: string };

const DAY_MS = 86_400_000;
const DEFAULT_HORIZON_DAYS = 45;
const MAX_HORIZON_DAYS = 92;
const MAX_EVENTS = 100;

function isSafePositivePaise(value: unknown): value is number {
  return typeof value === 'number' && Number.isSafeInteger(value) && value > 0;
}

/**
 * Horizon resolution (builder choice: clamp, not null/fallback for
 * out-of-range integers): omitted or non-number/NaN/Infinity/fractional
 * -> 45; a safe integer below 1 clamps to 1 and above 92 clamps to 92.
 */
function resolveHorizonDays(value: unknown): number {
  if (typeof value !== 'number' || !Number.isSafeInteger(value)) return DEFAULT_HORIZON_DAYS;
  if (value < 1) return 1;
  if (value > MAX_HORIZON_DAYS) return MAX_HORIZON_DAYS;
  return value;
}

function compareLabel(a: string, b: string): number {
  if (a < b) return -1;
  if (a > b) return 1;
  return 0;
}

export function buildPaydayTimeline(input: {
  bills: readonly PaydayTimelineBillLike[];
  cards: readonly PaydayTimelineCardLike[];
  nowMs: number;
  horizonDays?: number;
}): PaydayTimelineEvent[] {
  if (!input || typeof input !== 'object') return [];
  if (typeof input.nowMs !== 'number' || !Number.isFinite(input.nowMs)) return [];
  const nowMs = input.nowMs;

  const horizonDays = resolveHorizonDays(input.horizonDays);
  const endMs = nowMs + horizonDays * DAY_MS;
  if (!Number.isFinite(endMs) || endMs <= nowMs) return [];

  const bills = Array.isArray(input.bills) ? input.bills : [];
  const cards = Array.isArray(input.cards) ? input.cards : [];

  const events: PaydayTimelineEvent[] = [];

  for (let i = 0; i < bills.length; i += 1) {
    const raw: unknown = bills[i];
    if (!raw || typeof raw !== 'object') continue;
    const b = raw as PaydayTimelineBillLike;
    // Invalid rows are skipped: identity/label must be strings, amount
    // a safe positive integer, cadence a known enum, the anchor finite
    // and positive, the row active, and the payment counts sane (they
    // drive the ended check). lastPaidMs never affects the schedule,
    // so an unusable value is normalised to null instead of failing.
    const cadenceValid = b.cadence === 'Weekly' || b.cadence === 'Monthly' || b.cadence === 'Yearly';
    const anchorValid = typeof b.nextDueMs === 'number' && Number.isFinite(b.nextDueMs) && b.nextDueMs > 0;
    const countsValid =
      Number.isSafeInteger(b.paymentsMade) &&
      b.paymentsMade >= 0 &&
      (b.totalPayments === null ||
        (Number.isSafeInteger(b.totalPayments) && b.totalPayments >= 0));
    if (
      typeof b.id !== 'string' ||
      typeof b.merchant !== 'string' ||
      !isSafePositivePaise(b.amountPaise) ||
      !cadenceValid ||
      !anchorValid ||
      !countsValid ||
      b.active !== true
    ) {
      continue;
    }

    // Adapter: full tracked-bill shape for the schedule engine. A
    // tracked bill satisfies PaydayTimelineBillLike directly. A
    // detected subscription is mapped by the caller onto this same
    // shape (merchant, amountPaise, cadence, nextExpectedMs as
    // nextDueMs, lastTimestampMs as lastPaidMs, occurrences as
    // paymentsMade, totalPayments null, active true, caller-chosen id)
    // — the util only ever consumes the mapped shape.
    const bill: TrackedBill = {
      id: b.id,
      merchant: b.merchant,
      amountPaise: b.amountPaise,
      cadence: b.cadence,
      nextDueMs: b.nextDueMs,
      lastPaidMs: typeof b.lastPaidMs === 'number' && Number.isFinite(b.lastPaidMs) ? b.lastPaidMs : null,
      paymentsMade: b.paymentsMade,
      totalPayments: b.totalPayments,
      fundingAccountKey: null,
      active: true,
      note: null,
    };

    if (isBillEnded(bill)) continue;

    const occurrences = occurrencesBetween(bill, nowMs, endMs).filter(
      (dueMs) => dueMs > nowMs && dueMs <= endMs,
    );
    for (const dueMs of occurrences) {
      events.push({
        dateMs: dueMs,
        kind: 'bill',
        label: b.merchant,
        amountPaise: b.amountPaise,
        sourceId: b.id,
      });
    }
  }

  // Card closes keep nowMs's local time-of-day (the same preservation
  // billSchedule applies to anchors), clamped to each month's length.
  const nowDate = new Date(nowMs);
  const hours = nowDate.getHours();
  const minutes = nowDate.getMinutes();
  const seconds = nowDate.getSeconds();
  const millis = nowDate.getMilliseconds();

  for (let i = 0; i < cards.length; i += 1) {
    const raw: unknown = cards[i];
    if (!raw || typeof raw !== 'object') continue;
    const c = raw as PaydayTimelineCardLike;
    if (typeof c.key !== 'string' || typeof c.label !== 'string') continue;
    if (c.active === false) continue;
    const statementDay = c.statementDay;
    if (
      typeof statementDay !== 'number' ||
      !Number.isSafeInteger(statementDay) ||
      statementDay < 1 ||
      statementDay > 31
    ) {
      continue;
    }
    // Monthly closes from this month forward; the horizon is at most
    // 92 days, so the loop breaks on the first close past the window
    // (12 is a defensive bound, never reached for a valid horizon).
    for (let offset = 0; offset < 12; offset += 1) {
      const target = new Date(nowDate.getFullYear(), nowDate.getMonth() + offset, 1);
      const lastDay = new Date(target.getFullYear(), target.getMonth() + 1, 0).getDate();
      const closeMs = new Date(
        target.getFullYear(),
        target.getMonth(),
        Math.min(statementDay, lastDay),
        hours,
        minutes,
        seconds,
        millis,
      ).getTime();
      if (!Number.isFinite(closeMs) || closeMs > endMs) break;
      if (closeMs > nowMs) {
        events.push({
          dateMs: closeMs,
          kind: 'card-statement',
          label: c.label,
          amountPaise: null,
          sourceId: c.key,
        });
      }
    }
  }

  // Sort by date, then bill before card-statement, then label. The
  // sourceId comparison only breaks otherwise-identical ties so the
  // output is deterministic regardless of input order.
  events.sort((a, b2) => {
    if (a.dateMs !== b2.dateMs) return a.dateMs - b2.dateMs;
    const kindRank = (kind: PaydayTimelineEvent['kind']) => (kind === 'bill' ? 0 : 1);
    const byKind = kindRank(a.kind) - kindRank(b2.kind);
    if (byKind !== 0) return byKind;
    const byLabel = compareLabel(a.label, b2.label);
    if (byLabel !== 0) return byLabel;
    return compareLabel(a.sourceId, b2.sourceId);
  });

  // Cap AFTER sorting: the earliest 100 events are kept and later
  // ones are truncated silently.
  return events.slice(0, MAX_EVENTS);
}
