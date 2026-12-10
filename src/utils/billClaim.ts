import { isBillEnded, occurrencesBetween } from './billSchedule.ts';
import type { TrackedBill } from './billSchedule.ts';

/**
 * Charge claiming for tracked bills. A charge settles a bill cycle only when
 * it lands within +/-5 days of an occurrence inside the +/-5 day window
 * around now. Exact-amount matches always win over repriced matches, and a
 * single charge can settle at most one bill.
 *
 * Nearest-due semantics: when the +/-5d window around now contains more than
 * one occurrence (weekly bills: Mon Nov 30 and Mon Dec 7), the candidate due
 * for a charge is the occurrence CLOSEST to that charge's timestamp within
 * the window — a Dec 1 charge claims Nov 30, a Dec 4 charge claims Dec 7 —
 * never simply the latest occurrence in the window. Equidistant ties go to
 * the earlier due.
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

/** Every occurrence inside [nowMs - 5d, nowMs + 5d], ascending. */
function occurrencesInWindow(bill: TrackedBill, nowMs: number): number[] {
  if (isBillEnded(bill)) return [];
  return occurrencesBetween(bill, nowMs - BAND_MS, nowMs + BAND_MS);
}

/**
 * Candidate due for a charge: the occurrence in the +/-5d window around now
 * CLOSEST to `chargeMs` (ties: earlier due). Without a charge timestamp,
 * falls back to the latest occurrence in the window (sort-key use only).
 */
function candidateDueMs(bill: TrackedBill, nowMs: number, chargeMs?: number): number | null {
  const occurrences = occurrencesInWindow(bill, nowMs);
  if (occurrences.length === 0) return null;
  if (chargeMs === undefined || !Number.isFinite(chargeMs)) {
    return occurrences[occurrences.length - 1];
  }
  let best = occurrences[0] as number;
  let bestDistance = Math.abs(best - chargeMs);
  for (const dueMs of occurrences) {
    const distance = Math.abs(dueMs - chargeMs);
    if (distance < bestDistance) {
      best = dueMs;
      bestDistance = distance;
    }
  }
  return best;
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

interface ClaimPair {
  dueMs: number;
  entry: IndexedTx;
}

/** Nearest charge-to-due first; ties: earlier due, earlier charge, input order. */
function comparePairs(a: ClaimPair, b: ClaimPair): number {
  const byDistance =
    Math.abs(a.entry.tx.timestampMs - a.dueMs) - Math.abs(b.entry.tx.timestampMs - b.dueMs);
  if (byDistance !== 0) return byDistance;
  if (a.dueMs !== b.dueMs) return a.dueMs - b.dueMs;
  if (a.entry.tx.timestampMs !== b.entry.tx.timestampMs) {
    return a.entry.tx.timestampMs - b.entry.tx.timestampMs;
  }
  return a.entry.index - b.entry.index;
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

/**
 * (due, charge) pairs matching `matches`, nearest charge-to-due first. Each
 * charge's due is candidateDueMs(bill, nowMs, charge.timestampMs) — the
 * occurrence closest to that charge — and pairs beyond +/-5d are dropped.
 */
function claimPairs(
  bill: TrackedBill,
  txs: IndexedTx[],
  claimed: ReadonlySet<number>,
  nowMs: number,
  matches: (tx: BillClaimTxLike) => boolean,
): ClaimPair[] {
  const wanted = normalizeMerchant(bill.merchant);
  const pairs: ClaimPair[] = [];
  for (const entry of txs) {
    if (claimed.has(entry.index)) continue;
    if (!isEligibleCharge(entry.tx)) continue;
    if (normalizeMerchant(entry.tx.merchant) !== wanted) continue;
    if (!matches(entry.tx)) continue;
    const dueMs = candidateDueMs(bill, nowMs, entry.tx.timestampMs);
    if (dueMs === null) continue;
    if (Math.abs(entry.tx.timestampMs - dueMs) > BAND_MS) continue;
    pairs.push({ dueMs, entry });
  }
  pairs.sort(comparePairs);
  return pairs;
}

function findExactPair(
  bill: TrackedBill,
  txs: IndexedTx[],
  claimed: ReadonlySet<number>,
  nowMs: number,
): ClaimPair | null {
  const pairs = claimPairs(bill, txs, claimed, nowMs, (tx) => tx.amountPaise === bill.amountPaise);
  return pairs.length > 0 ? (pairs[0] as ClaimPair) : null;
}

function findPriceChangePair(
  bill: TrackedBill,
  txs: IndexedTx[],
  claimed: ReadonlySet<number>,
  nowMs: number,
): ClaimPair | null {
  const pairs = claimPairs(bill, txs, claimed, nowMs, (tx) =>
    isPriceChangeBand(bill.amountPaise, tx.amountPaise),
  );
  return pairs.length > 0 ? (pairs[0] as ClaimPair) : null;
}

export function findBillClaim(
  bill: TrackedBill,
  txs: BillClaimTxLike[],
  nowMs: number,
): BillClaim | null {
  const indexed = txs.map((tx, index) => ({ tx, index }));
  const unclaimed = new Set<number>();

  const exact = findExactPair(bill, indexed, unclaimed, nowMs);
  if (exact !== null) {
    return {
      kind: 'exact',
      txId: exact.entry.tx.id ?? '',
      dueMs: exact.dueMs,
      amountPaise: exact.entry.tx.amountPaise,
    };
  }
  const repriced = findPriceChangePair(bill, indexed, unclaimed, nowMs);
  if (repriced !== null) {
    return {
      kind: 'price-change',
      txId: repriced.entry.tx.id ?? '',
      dueMs: repriced.dueMs,
      expectedPaise: bill.amountPaise,
      actualPaise: repriced.entry.tx.amountPaise,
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

  // Sort key: earliest occurrence in the window (claim order only). The due
  // a charge actually claims is chosen per charge (nearest-due, see above).
  const pending: { bill: TrackedBill; sortDueMs: number }[] = [];
  for (const bill of bills) {
    const occurrences = occurrencesInWindow(bill, nowMs);
    if (occurrences.length > 0) pending.push({ bill, sortDueMs: occurrences[0] as number });
  }
  pending.sort((a, b) => a.sortDueMs - b.sortDueMs || a.bill.id.localeCompare(b.bill.id));

  // Pass 1: exact matches claim first, earliest due first.
  for (const { bill } of pending) {
    const exact = findExactPair(bill, indexed, claimed, nowMs);
    if (exact !== null) {
      claimed.add(exact.entry.index);
      result.set(bill.id, {
        kind: 'exact',
        txId: exact.entry.tx.id ?? '',
        dueMs: exact.dueMs,
        amountPaise: exact.entry.tx.amountPaise,
      });
    }
  }

  // Pass 2: repriced matches claim whatever exact matches left behind.
  for (const { bill } of pending) {
    if (result.has(bill.id)) continue;
    const repriced = findPriceChangePair(bill, indexed, claimed, nowMs);
    if (repriced !== null) {
      claimed.add(repriced.entry.index);
      result.set(bill.id, {
        kind: 'price-change',
        txId: repriced.entry.tx.id ?? '',
        dueMs: repriced.dueMs,
        amountPaise: repriced.entry.tx.amountPaise,
        expectedPaise: bill.amountPaise,
      });
    }
  }

  return result;
}
