// Pure tiered claim matching for statement imports (Batch 9 J1b).
//
// Tiers, processed in order (within a tier: draft order; within a tier an
// existing tx is claimed by draft order, first-fit in existing input order):
//   1. reference       — draft reference token equals the existing tx's
//                        structured upiRef, or appears in its note/merchant
//                        (case-insensitive), same amount + direction,
//                        |day difference| <= 3 days. A bank
//                        reference is a stronger identity than the hash: it
//                        ties a draft to one specific booked tx even when a
//                        plain same-day/same-amount draft would otherwise
//                        claim that tx by hash first (a legit repeat purchase
//                        must stay new while the ref-carrying row duplicates).
//   2. hash            — same local day + amount + direction + normalized
//                        merchant (see statementHashKey).
//   3. amount + date   — same local day, amount and direction (merchant may
//                        differ).
// Invariants: each existing tx is claimed at most once across ALL tiers
// (tier order beats draft order), each draft row matches at most once, and
// deleted existing rows never block (the user deleted them intentionally;
// re-importing the row should land as new). Import rows are day-granular,
// so hash/amount-date equality uses LOCAL DAY BUCKETS on both sides;
// existing tx timestamps carry times of day.
//
// Lite tradeoff (documented): tier 3 can swallow a legitimate repeat
// purchase that shares day + amount + direction with an already-booked tx
// (e.g. two identical auto-debits). Claim-once bounds the damage to one row
// per existing tx, and the per-tier verdicts in the preview show the user
// WHY a row was skipped. The matcher is pure: it never mutates its inputs,
// so the commit step can re-run it against fresh store state.

export type StatementDuplicateVerdict =
  | 'duplicate-hash'
  | 'duplicate-reference'
  | 'duplicate-amount-date';

export interface StatementMatchDraft {
  /** Local day-start ms (import rows are day-granular). */
  dateMs: number;
  amountPaise: number;
  isIncome: boolean;
  merchant: string;
  /** Bank reference token extracted from the narration, or null. */
  reference: string | null;
}

export interface StatementMatchExisting {
  amountPaise: number;
  isIncome: boolean;
  merchant: string;
  note?: string | null;
  /** Structured UPI reference, when the ledger row carries one. */
  upiRef?: string | null;
  timestampMs: number;
  isDeleted?: boolean;
}

const DAY_MS = 86_400_000;

/** Local day-start ms for any timestamp. */
export function localDayStartMs(ms: number): number {
  const d = new Date(ms);
  return new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime();
}

/** Mirrors billClaim's merchant normalization. */
function normalizeMerchant(merchant: string): string {
  return merchant.trim().toLowerCase().replace(/\s+/g, ' ');
}

/**
 * Tier-2 hash key: `${dateMs}|${amountPaise}|${normalizedMerchant}`.
 * `dateMs` is used as given — callers pass a local day-start (the matcher
 * buckets both sides before building keys).
 */
export function statementHashKey(dateMs: number, amountPaise: number, merchant: string): string {
  return `${dateMs}|${amountPaise}|${normalizeMerchant(merchant)}`;
}

function directionKey(isIncome: boolean): string {
  return isIncome ? 'in' : 'out';
}

interface IndexedExisting {
  tx: StatementMatchExisting;
  index: number;
  dayStartMs: number;
  hashKey: string;
  amountDateKey: string;
  noteAndMerchantLower: string;
}

function isEligible(tx: StatementMatchExisting): boolean {
  return !tx.isDeleted && Number.isFinite(tx.timestampMs);
}

function isUsableDraft(draft: StatementMatchDraft): boolean {
  return Number.isFinite(draft.dateMs) && draft.amountPaise > 0;
}

/**
 * Match import drafts against existing txs. Returns a map from draft index
 * to the duplicate verdict that claimed it; unmatched drafts are absent
 * (they are new). Pure: inputs are never mutated.
 */
export function matchStatementRows(
  drafts: readonly StatementMatchDraft[],
  existingTxs: readonly StatementMatchExisting[],
): Map<number, StatementDuplicateVerdict> {
  const result = new Map<number, StatementDuplicateVerdict>();
  const claimedExisting = new Set<number>();

  const indexed: IndexedExisting[] = [];
  for (let i = 0; i < existingTxs.length; i += 1) {
    const tx = existingTxs[i] as StatementMatchExisting;
    if (!isEligible(tx)) continue;
    const dayStartMs = localDayStartMs(tx.timestampMs);
    indexed.push({
      tx,
      index: i,
      dayStartMs,
      hashKey: `${statementHashKey(dayStartMs, tx.amountPaise, tx.merchant)}|${directionKey(tx.isIncome)}`,
      amountDateKey: `${dayStartMs}|${tx.amountPaise}|${directionKey(tx.isIncome)}`,
      noteAndMerchantLower: `${tx.note ?? ''}\n${tx.merchant}`.toLowerCase(),
    });
  }

  const draftDayStart = drafts.map((d) => (Number.isFinite(d.dateMs) ? localDayStartMs(d.dateMs) : NaN));

  const claim = (draftIndex: number, entry: IndexedExisting, verdict: StatementDuplicateVerdict): void => {
    claimedExisting.add(entry.index);
    result.set(draftIndex, verdict);
  };

  // Tier 1 — reference within ±3 local days, same amount + direction.
  // Runs first: a reference/UTR token is stronger identity than the hash.
  for (let i = 0; i < drafts.length; i += 1) {
    if (result.has(i)) continue;
    const draft = drafts[i] as StatementMatchDraft;
    if (!isUsableDraft(draft)) continue;
    const reference = draft.reference;
    if (reference === null || reference === '') continue;
    const needle = reference.toLowerCase();
    const draftDay = draftDayStart[i] as number;
    for (const entry of indexed) {
      if (claimedExisting.has(entry.index)) continue;
      if (entry.tx.amountPaise !== draft.amountPaise) continue;
      if (entry.tx.isIncome !== draft.isIncome) continue;
      const dayDiff = Math.round(Math.abs(entry.dayStartMs - draftDay) / DAY_MS);
      if (dayDiff > 3) continue;
      // Structured upiRef first (exact, case-insensitive): ledger rows
      // often carry the reference ONLY there, with no note/merchant trace.
      // Note/merchant substring matching stays as the fallback.
      const structuredRef = typeof entry.tx.upiRef === 'string' ? entry.tx.upiRef.trim().toLowerCase() : '';
      if (structuredRef !== needle && !entry.noteAndMerchantLower.includes(needle)) continue;
      claim(i, entry, 'duplicate-reference');
      break;
    }
  }

  // Tier 2 — hash. Queue per composite key, first-fit in input order.
  // Entries already claimed by the reference tier are excluded (claim-once).
  const hashQueues = new Map<string, IndexedExisting[]>();
  for (const entry of indexed) {
    if (claimedExisting.has(entry.index)) continue;
    const queue = hashQueues.get(entry.hashKey);
    if (queue) queue.push(entry);
    else hashQueues.set(entry.hashKey, [entry]);
  }
  for (let i = 0; i < drafts.length; i += 1) {
    if (result.has(i)) continue;
    const draft = drafts[i] as StatementMatchDraft;
    if (!isUsableDraft(draft)) continue;
    const key = `${statementHashKey(draftDayStart[i] as number, draft.amountPaise, draft.merchant)}|${directionKey(draft.isIncome)}`;
    const queue = hashQueues.get(key);
    if (!queue || queue.length === 0) continue;
    claim(i, queue.shift() as IndexedExisting, 'duplicate-hash');
  }

  // Tier 3 — amount + date (same local day), any merchant.
  const amountDateQueues = new Map<string, IndexedExisting[]>();
  for (const entry of indexed) {
    if (claimedExisting.has(entry.index)) continue;
    const queue = amountDateQueues.get(entry.amountDateKey);
    if (queue) queue.push(entry);
    else amountDateQueues.set(entry.amountDateKey, [entry]);
  }
  for (let i = 0; i < drafts.length; i += 1) {
    if (result.has(i)) continue;
    const draft = drafts[i] as StatementMatchDraft;
    if (!isUsableDraft(draft)) continue;
    const key = `${draftDayStart[i] as number}|${draft.amountPaise}|${directionKey(draft.isIncome)}`;
    const queue = amountDateQueues.get(key);
    if (!queue || queue.length === 0) continue;
    claim(i, queue.shift() as IndexedExisting, 'duplicate-amount-date');
  }

  return result;
}
