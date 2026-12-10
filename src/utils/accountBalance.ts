// Derived per-account balances: last bank-stated snapshot is the anchor,
// then signed effects of later transactions walk the balance forward.
// Clean-room behaviour: a stated balance always re-anchors the walk, so
// drift never accumulates past the newest snapshot for an account.
//
// Batch 5 F1: grouping keys are the canonical accountKeyFor keys from
// accountKey.ts (the ONE keying every account surface reads), superseding
// the legacy `${trim(bank)}|${trim(mask)}` form. Rows whose bank and mask
// both normalize empty stay unkeyed (null) and are skipped as before;
// mask-only rows are now keyable ('|1234') instead of skipped.
import { accountKeyFor, parseAccountKey } from './accountKey.ts';

export interface BalanceTxLike {
  id?: string | number;
  amountPaise?: number | null;
  isIncome?: boolean;
  category?: string | null;
  timestampMs: number;
  isDeleted?: boolean;
  bankName?: string | null;
  accountMask?: string | null;
  balancePaise?: number | null;
  paymentMethod?: string | null;
}

/**
 * Canonical account key for a row (see accountKey.ts), or null when bank
 * and mask both normalize empty. paymentMethod is never consulted.
 */
export function accountKeyOf(tx: BalanceTxLike): string | null {
  return accountKeyFor({ bank: tx.bankName, mask: tx.accountMask });
}

/**
 * Canonicalizes a caller-supplied key on read so legacy keys (e.g.
 * 'Bank A|1234') still resolve; malformed keys pass through unchanged
 * and simply match no row.
 */
function canonicalKeyOf(key: string): string {
  const parsed = parseAccountKey(key);
  return parsed ? (accountKeyFor(parsed) ?? key) : key;
}

/**
 * Signed balance effect of one row. Transfer rows are skipped: this model
 * has no transfer legs, so counting either side conservatively would invent
 * money movement (clean-room reference behaviour skips unresolvable legs).
 * Deleted rows and non-positive amounts contribute 0.
 */
export function signedEffectPaise(tx: BalanceTxLike): number {
  if (tx.isDeleted) return 0;
  // TRANSFER catches legacy rows stored before the native category override.
  if (tx.category === 'Transfer' || tx.paymentMethod === 'TRANSFER') return 0;
  const amount = tx.amountPaise ?? 0;
  if (!Number.isFinite(amount) || amount <= 0) return 0;
  return tx.isIncome ? amount : -amount;
}

/** Index-stamped row so ordering by (timestampMs, input order) is deterministic. */
interface IndexedTx {
  tx: BalanceTxLike;
  index: number;
}

function indexed(txs: readonly BalanceTxLike[]): IndexedTx[] {
  return txs.map((tx, index) => ({ tx, index }));
}

function isAnchor(row: IndexedTx): boolean {
  return !row.tx.isDeleted && row.tx.balancePaise != null;
}

/**
 * Latest anchor for `key` with timestampMs <= asOfMs (ties: later input wins),
 * plus signed effects of counted rows with timestampMs in (anchor, asOfMs].
 * Null when no anchor exists at or before asOfMs.
 */
export function deriveBalanceAsOf(
  txs: readonly BalanceTxLike[],
  key: string,
  asOfMs: number,
): number | null {
  if (!key) return null;
  const canonicalKey = canonicalKeyOf(key);
  const rows = indexed(txs).filter((r) => accountKeyOf(r.tx) === canonicalKey);
  let anchor: IndexedTx | null = null;
  for (const row of rows) {
    if (!isAnchor(row) || row.tx.timestampMs > asOfMs) continue;
    if (
      !anchor ||
      row.tx.timestampMs > anchor.tx.timestampMs ||
      (row.tx.timestampMs === anchor.tx.timestampMs && row.index > anchor.index)
    ) {
      anchor = row;
    }
  }
  if (!anchor) return null;
  const anchorTs = anchor.tx.timestampMs;
  let balance = anchor.tx.balancePaise as number;
  for (const row of rows) {
    const ts = row.tx.timestampMs;
    if (ts <= anchorTs || ts > asOfMs) continue;
    balance += signedEffectPaise(row.tx);
  }
  return balance;
}

/**
 * Derived balance per canonical account group. Groups follow
 * computeAccountBalances semantics: live, keyable rows with a stated
 * balance (null-key rows — both bank and mask empty — are skipped). Each
 * group is derived as of nowMs; when no anchor exists at or before nowMs
 * the latest snapshot value is used.
 */
export function derivedBalancesByAccount(
  txs: readonly BalanceTxLike[],
  nowMs: number,
): Map<string, number> {
  const latest = new Map<string, { balancePaise: number; timestampMs: number; index: number }>();
  txs.forEach((tx, index) => {
    if (tx.isDeleted) return;
    const key = accountKeyOf(tx);
    if (!key || tx.balancePaise == null) return;
    const prev = latest.get(key);
    if (
      !prev ||
      tx.timestampMs > prev.timestampMs ||
      (tx.timestampMs === prev.timestampMs && index > prev.index)
    ) {
      latest.set(key, { balancePaise: tx.balancePaise, timestampMs: tx.timestampMs, index });
    }
  });
  const out = new Map<string, number>();
  for (const [key, snap] of latest) {
    out.set(key, deriveBalanceAsOf(txs, key, nowMs) ?? snap.balancePaise);
  }
  return out;
}
