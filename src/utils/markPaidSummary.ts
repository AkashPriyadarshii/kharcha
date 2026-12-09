import { claimChargesForBills } from './billClaim.ts';
import type { BillClaimTxLike } from './billClaim.ts';
import { isBillEnded } from './billSchedule.ts';
import type { TrackedBill } from './billSchedule.ts';

/**
 * Pure summary behind the mark-paid sheet. It only reports what is already
 * known — the due state, a charge the claim matcher already settled on, and
 * the dates a payment may honestly be recorded on. It never creates a
 * transaction; posting the payment stays the store action's job.
 */
export interface MinimalTx {
  id?: string | number;
  merchant: string;
  amountPaise: number;
  isIncome: boolean;
  category: string;
  timestampMs: number;
  isDeleted?: boolean;
}

export type PaidDateKind = 'today' | 'yesterday' | 'due';

export interface PaidDateOption {
  kind: PaidDateKind;
  /** Start of day, local time. Never after `nowMs`. */
  ms: number;
}

export interface MarkPaidClaim {
  kind: 'exact' | 'price-change';
  amountPaise: number;
  expectedPaise?: number;
  txTimestampMs: number;
}

export interface MarkPaidSummary {
  dueMs: number;
  dueLabelKind: 'overdue' | 'today' | 'soon' | 'later';
  claim: MarkPaidClaim | null;
  completesBill: boolean;
  paidDateOptions: PaidDateOption[];
}

const DAY_MS = 86_400_000;

function startOfDayMs(ms: number): number {
  const d = new Date(ms);
  d.setHours(0, 0, 0, 0);
  return d.getTime();
}

function dayBeforeStartMs(todayStartMs: number): number {
  const d = new Date(todayStartMs);
  d.setDate(d.getDate() - 1);
  return startOfDayMs(d.getTime());
}

function isSafePositiveInt(v: number): boolean {
  return Number.isSafeInteger(v) && v > 0;
}

/** Map the matcher verdict for this bill onto summary amounts, guarded. */
function mapClaim(bill: TrackedBill, txs: MinimalTx[], nowMs: number): MarkPaidClaim | null {
  if (isBillEnded(bill) || !isSafePositiveInt(bill.amountPaise)) return null;
  const normalized: BillClaimTxLike[] = txs.map((t) => ({
    ...t,
    id: t.id === undefined ? undefined : String(t.id),
  }));
  const raw = claimChargesForBills([bill], normalized, nowMs).get(bill.id);
  if (!raw) return null;
  if (!isSafePositiveInt(raw.amountPaise)) return null;
  if (raw.kind === 'price-change' && !isSafePositiveInt(raw.expectedPaise ?? NaN)) return null;
  const matched = txs.find((t) => t.id !== undefined && String(t.id) === raw.txId);
  const txTimestampMs = matched ? matched.timestampMs : raw.dueMs;
  if (!Number.isFinite(txTimestampMs)) return null;
  return raw.kind === 'price-change'
    ? { kind: raw.kind, amountPaise: raw.amountPaise, expectedPaise: raw.expectedPaise, txTimestampMs }
    : { kind: raw.kind, amountPaise: raw.amountPaise, txTimestampMs };
}

export function buildMarkPaidSummary(input: {
  bill: TrackedBill;
  txs: MinimalTx[];
  nowMs: number;
}): MarkPaidSummary {
  const { bill, txs, nowMs } = input;
  const dueMs = Number.isFinite(bill.nextDueMs) ? bill.nextDueMs : 0;
  const completesBill =
    bill.totalPayments !== null &&
    isSafePositiveInt(bill.totalPayments) &&
    Number.isSafeInteger(bill.paymentsMade) &&
    bill.paymentsMade >= 0 &&
    bill.paymentsMade + 1 >= bill.totalPayments;

  if (!Number.isFinite(nowMs) || nowMs <= 0) {
    return { dueMs, dueLabelKind: 'later', claim: null, completesBill, paidDateOptions: [] };
  }

  const todayStartMs = startOfDayMs(nowMs);
  const yesterdayStartMs = dayBeforeStartMs(todayStartMs);
  const dueStartMs = dueMs > 0 ? startOfDayMs(dueMs) : todayStartMs;
  const dayDiff = Math.round((dueStartMs - todayStartMs) / DAY_MS);
  const dueLabelKind: MarkPaidSummary['dueLabelKind'] =
    dayDiff < 0 ? 'overdue' : dayDiff === 0 ? 'today' : dayDiff <= 7 ? 'soon' : 'later';

  const byMs = new Map<number, PaidDateKind>();
  const offer = (ms: number, kind: PaidDateKind) => {
    if (ms > nowMs || byMs.has(ms)) return;
    byMs.set(ms, kind);
  };
  // Today wins a collision with the due date; yesterday wins over due too.
  offer(todayStartMs, 'today');
  offer(yesterdayStartMs, 'yesterday');
  if (dueMs > 0 && dueMs <= nowMs) offer(dueStartMs, 'due');
  const paidDateOptions: PaidDateOption[] = [...byMs.entries()]
    .map(([ms, kind]) => ({ kind, ms }))
    .sort((a, b) => b.ms - a.ms);

  return {
    dueMs,
    dueLabelKind,
    claim: mapClaim(bill, txs ?? [], nowMs),
    completesBill,
    paidDateOptions,
  };
}
