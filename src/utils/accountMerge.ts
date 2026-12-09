// Pure account-merge re-keying (Batch 5, F4 util slice; store/UI wiring
// lands in a later slice). A merge is an identity remap through the one
// canonicalizer in accountKey.ts: a row changes identity only when its
// canonical key equals the canonical source key byte-for-byte. Spelling
// variants of the source (' HDFC ' vs 'hdfc', mask '1-234' vs '1234')
// therefore merge deterministically, while near-miss identities
// (bank-only vs masked same-bank rows, mask-only vs banked same-mask
// rows) never merge.
//
// Store rows carry bankName/accountMask; accountKeyFor speaks
// bank/mask, so this module maps between the two and nowhere else.
//
// Contracts:
// - Inputs are never mutated. A merge returns a new array; changed rows
//   are copies, untouched rows keep their exact object references.
// - `snapshot` is always the exact input array reference. Because inputs
//   are never mutated, restoring `snapshot` is an exact undo.
// - Target bankName/accountMask strings are copied onto changed rows
//   verbatim (casing/whitespace preserved); only identity comparison and
//   plan targetKey are canonicalized.
// - No-op cases (unparseable fromKey, target with no canonical key, or
//   canonical target key equal to the canonical source key) return a
//   shallow copy of the input (new array, same row references),
//   changedCount 0, and snapshot === input. Callers gate persistence on
//   changedCount so a no-op never rewrites stored rows.
// - The match predicate reads only bankName/accountMask; every other
//   field (including deletion state) is carried through untouched.

import { accountKeyFor, parseAccountKey } from './accountKey.ts';

export interface MergeableTx {
  bankName?: string | null;
  accountMask?: string | null;
}

export interface AccountMergeTarget {
  bankName: string;
  accountMask: string;
}

export interface MergeAccountTxsResult<T extends MergeableTx> {
  txs: T[];
  changedCount: number;
  snapshot: readonly T[];
}

export interface AccountMergePlan {
  affectedCount: number;
  targetKey: string;
}

interface CanonicalMergeKeys {
  sourceKey: string;
  targetKey: string;
}

function canonicalKeys(
  fromKey: string,
  to: AccountMergeTarget,
): CanonicalMergeKeys | null {
  if (!to || typeof to !== 'object') return null;
  const parsed = parseAccountKey(fromKey);
  if (!parsed) return null;
  const sourceKey = accountKeyFor(parsed);
  if (!sourceKey) return null;
  const targetKey = accountKeyFor({ bank: to.bankName, mask: to.accountMask });
  if (!targetKey) return null;
  return { sourceKey, targetKey };
}

function keyOfTx(tx: MergeableTx | null | undefined): string | null {
  return accountKeyFor({ bank: tx?.bankName, mask: tx?.accountMask });
}

/**
 * Re-key every row whose canonical (bankName, accountMask) identity
 * equals the canonical form of `fromKey` onto the target identity.
 * See the module header for the no-op and undo contracts.
 */
export function mergeAccountTxs<T extends MergeableTx>(
  txs: readonly T[],
  fromKey: string,
  to: AccountMergeTarget,
): MergeAccountTxsResult<T> {
  const keys = canonicalKeys(fromKey, to);
  if (!keys || keys.sourceKey === keys.targetKey) {
    return { txs: [...txs], changedCount: 0, snapshot: txs };
  }
  let changedCount = 0;
  const out: T[] = new Array(txs.length);
  for (let i = 0; i < txs.length; i++) {
    const row = txs[i];
    if (keyOfTx(row) === keys.sourceKey) {
      changedCount += 1;
      out[i] = { ...row, bankName: to.bankName, accountMask: to.accountMask };
    } else {
      out[i] = row;
    }
  }
  return { txs: out, changedCount, snapshot: txs };
}

/**
 * Dry-run for the confirm dialog: how many rows a merge would re-key,
 * plus the canonical target key. Returns null when the source key is
 * unparseable or the target has no canonical key. A self-merge plans
 * 0 affected rows (matching mergeAccountTxs changedCount) rather than
 * null, so the dialog never promises rows the merge will not move.
 */
export function planAccountMerge<T extends MergeableTx>(
  txs: readonly T[],
  fromKey: string,
  to: AccountMergeTarget,
): AccountMergePlan | null {
  const keys = canonicalKeys(fromKey, to);
  if (!keys) return null;
  if (keys.sourceKey === keys.targetKey) {
    return { affectedCount: 0, targetKey: keys.targetKey };
  }
  let affectedCount = 0;
  for (const row of txs) {
    if (keyOfTx(row) === keys.sourceKey) affectedCount += 1;
  }
  return { affectedCount, targetKey: keys.targetKey };
}
