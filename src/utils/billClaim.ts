import { isBillEnded, occurrencesBetween } from './billSchedule.ts';
import type { TrackedBill } from './billSchedule.ts';

/**
 * Charge claiming for tracked bills. A charge settles a bill cycle only when
 * it lands within +/-5 days of an occurrence inside the +/-5 day window
 * around now. Exact-amount matches always win over repriced matches, and a
 * single charge can settle at most one bill.
 */
export interface BillClaimTxLike {
  id?: string;
  merchant: string;
  amountPaise: number;
  isIncome: boolean;
  category: string;
  timestampMs: number;
  isDeleted?: boolean;
}

export type BillClaim =
  | { kind: 'exact'; txId: string; dueMs: number; amountPaise: number }
  | { kind: 'price-change'; txId: string; dueMs: number; expectedPaise: number; actualPaise: number };

export interface BillChargeClaim {
  kind: 'exact' | 'price-change';
  txId: string;
  dueMs: number;
  amountPaise: number;
  expectedPaise?: number;
}

const BAND_MS = 5 * 86_400_000;

interface IndexedTx {
  tx: BillClaimTxLike;
  index: number;
}

function normalizeMerchant(merchant: string): string {
  return merchant.trim().toLowerCase().replace(/\s+/g, ' ');
}

/** Latest occurrence inside [nowMs - 5d, nowMs + 5d], or null. */
function candidateDueMs(bill: TrackedBill, nowMs: number): number | null {
  if (isBillEnded(bill)) return null;
  const occurrences = occurrencesBetween(bill, nowMs - BAND_MS, nowMs + BAND_MS);
  return occurrences.length > 0 ? occurrences[occurrences.length - 1] : null;
}

function isEligibleCharge(tx: BillClaimTxLike): boolean {
  return (
    !tx.isIncome &&
    !tx.isDeleted &&
    tx.category !== 'Transfer' &&
    tx.amountPaise > 0 &&
    Number.isFinite(tx.timestampMs)
  );
}

function nearestFirst(dueMs: number): (a: IndexedTx, b: IndexedTx) => number {
  return (a, b) => {
    const byDistance = Math.abs(a.tx.timestampMs - dueMs) - Math.abs(b.tx.timestampMs - dueMs);
    if (byDistance !== 0) return byDistance;
    if (a.tx.timestampMs !== b.tx.timestampMs) return a.tx.timestampMs - b.tx.timestampMs;
    return a.index - b.index;
  };
}

/** Same amount when the drift is at most 5% of the larger amount. */
function isSameAmount(expectedPaise: number, actualPaise: number): boolean {
  const hi = Math.max(expectedPaise, actualPaise);
  const lo = Math.min(expectedPaise, actualPaise);
  if (hi <= 0) return true;
  return (hi - lo) * 100 <= hi * 5;
}

function isPriceChangeBand(expectedPaise: number, actualPaise: number): boolean {
  if (expectedPaise <= 0) return false;
  if (isSameAmount(expectedPaise, actualPaise)) return false;
  return actualPaise * 2 >= expectedPaise && expectedPaise * 2 >= actualPaise;
}

function eligibleCandidates(
  bill: TrackedBill,
  dueMs: number,
  txs: IndexedTx[],
  claimed: ReadonlySet<number>,
): IndexedTx[] {
  const wanted = normalizeMerchant(bill.merchant);
  return txs.filter(
    (entry) =>
      !claimed.has(entry.index) &&
      isEligibleCharge(entry.tx) &&
      normalizeMerchant(entry.tx.merchant) === wanted &&
      Math.abs(entry.tx.timestampMs - dueMs) <= BAND_MS,
  );
}

function findExact(
  bill: TrackedBill,
  dueMs: number,
  candidates: IndexedTx[],
): IndexedTx | null {
  const exact = candidates
    .filter((entry) => entry.tx.amountPaise === bill.amountPaise)
    .sort(nearestFirst(dueMs));
  return exact.length > 0 ? exact[0] : null;
}

function findPriceChange(
  bill: TrackedBill,
  dueMs: number,
  candidates: IndexedTx[],
): IndexedTx | null {
  const band = candidates
    .filter((entry) => isPriceChangeBand(bill.amountPaise, entry.tx.amountPaise))
    .sort(nearestFirst(dueMs));
  return band.length > 0 ? band[0] : null;
}

export function findBillClaim(
  bill: TrackedBill,
  txs: BillClaimTxLike[],
  nowMs: number,
): BillClaim | null {
  const dueMs = candidateDueMs(bill, nowMs);
  if (dueMs === null) return null;
  const indexed = txs.map((tx, index) => ({ tx, index }));
  const candidates = eligibleCandidates(bill, dueMs, indexed, new Set<number>());

  const exact = findExact(bill, dueMs, candidates);
  if (exact !== null) {
    return { kind: 'exact', txId: exact.tx.id ?? '', dueMs, amountPaise: exact.tx.amountPaise };
  }
  const repriced = findPriceChange(bill, dueMs, candidates);
  if (repriced !== null) {
    return {
      kind: 'price-change',
      txId: repriced.tx.id ?? '',
      dueMs,
      expectedPaise: bill.amountPaise,
      actualPaise: repriced.tx.amountPaise,
    };
  }
  return null;
}

export function claimChargesForBills(
  bills: TrackedBill[],
  txs: BillClaimTxLike[],
  nowMs: number,
): Map<string, BillChargeClaim> {
  const indexed = txs.map((tx, index) => ({ tx, index }));
  const claimed = new Set<number>();
  const result = new Map<string, BillChargeClaim>();

  const pending: { bill: TrackedBill; dueMs: number }[] = [];
  for (const bill of bills) {
    const dueMs = candidateDueMs(bill, nowMs);
    if (dueMs !== null) pending.push({ bill, dueMs });
  }
  pending.sort((a, b) => a.dueMs - b.dueMs || a.bill.id.localeCompare(b.bill.id));

  // Pass 1: exact matches claim first, earliest due first.
  for (const { bill, dueMs } of pending) {
    const candidates = eligibleCandidates(bill, dueMs, indexed, claimed);
    const exact = findExact(bill, dueMs, candidates);
    if (exact !== null) {
      claimed.add(exact.index);
      result.set(bill.id, {
        kind: 'exact',
        txId: exact.tx.id ?? '',
        dueMs,
        amountPaise: exact.tx.amountPaise,
      });
    }
  }

  // Pass 2: repriced matches claim whatever exact matches left behind.
  for (const { bill, dueMs } of pending) {
    if (result.has(bill.id)) continue;
    const candidates = eligibleCandidates(bill, dueMs, indexed, claimed);
    const repriced = findPriceChange(bill, dueMs, candidates);
    if (repriced !== null) {
      claimed.add(repriced.index);
      result.set(bill.id, {
        kind: 'price-change',
        txId: repriced.tx.id ?? '',
        dueMs,
        amountPaise: repriced.tx.amountPaise,
        expectedPaise: bill.amountPaise,
      });
    }
  }

  return result;
}
