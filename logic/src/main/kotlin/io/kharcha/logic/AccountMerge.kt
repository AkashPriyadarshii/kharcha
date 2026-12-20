package io.kharcha.logic

// Pure account-merge re-keying (Batch 5, F4 util slice; store/UI wiring
// lands in a later slice). A merge is an identity remap through the one
// canonicalizer in AccountKey: a row changes identity only when its
// canonical key equals the canonical source key byte-for-byte. Spelling
// variants of the source (' HDFC ' vs 'hdfc', mask '1-234' vs '1234')
// therefore merge deterministically, while near-miss identities
// (bank-only vs masked same-bank rows, mask-only vs banked same-mask
// rows) never merge.
//
// Contracts:
// - Inputs are never mutated. A merge returns a new list; changed rows
//   are copies, untouched rows keep their exact object references.
// - `snapshot` is always the exact input list reference. Because inputs
//   are never mutated, restoring `snapshot` is an exact undo.
// - Target bankName/accountMask strings are copied onto changed rows
//   verbatim (casing/whitespace preserved); only identity comparison and
//   plan targetKey are canonicalized.
// - No-op cases (unparseable fromKey, target with no canonical key, or
//   canonical target key equal to the canonical source key) return a
//   shallow copy of the input (new list, same row references),
//   changedCount 0, and snapshot === input. Callers gate persistence on
//   changedCount so a no-op never rewrites stored rows.
// - The match predicate reads only bankName/accountMask; every other
//   field (including deletion state) is carried through untouched.

interface MergeableTx<T : MergeableTx<T>> {
    val bankName: String?
    val accountMask: String?
    fun withAccount(bankName: String?, accountMask: String?): T
}

data class AccountMergeTarget(val bankName: String? = null, val accountMask: String? = null)

data class MergeAccountTxsResult<T>(
    val txs: List<T>,
    val changedCount: Int,
    val snapshot: List<T>,
)

data class AccountMergePlan(val affectedCount: Int, val targetKey: String)

object AccountMerge {
    private data class CanonicalMergeKeys(val sourceKey: String, val targetKey: String)

    private fun canonicalKeys(fromKey: String?, to: AccountMergeTarget?): CanonicalMergeKeys? {
        if (to == null) return null
        val parsed = AccountKey.parseAccountKey(fromKey) ?: return null
        val sourceKey = AccountKey.accountKeyFor(AccountIdentityInput(bank = parsed.bank, mask = parsed.mask))
            ?: return null
        val targetKey = AccountKey.accountKeyFor(AccountIdentityInput(bank = to.bankName, mask = to.accountMask))
            ?: return null
        return CanonicalMergeKeys(sourceKey, targetKey)
    }

    private fun keyOfTx(tx: MergeableTx<*>?): String? =
        AccountKey.accountKeyFor(AccountIdentityInput(bank = tx?.bankName, mask = tx?.accountMask))

    /**
     * Re-key every row whose canonical (bankName, accountMask) identity
     * equals the canonical form of `fromKey` onto the target identity.
     */
    fun <T : MergeableTx<T>> mergeAccountTxs(
        txs: List<T>,
        fromKey: String?,
        to: AccountMergeTarget?,
    ): MergeAccountTxsResult<T> {
        val target = to
        val keys = canonicalKeys(fromKey, target)
        if (target == null || keys == null || keys.sourceKey == keys.targetKey) {
            return MergeAccountTxsResult(txs = ArrayList(txs), changedCount = 0, snapshot = txs)
        }
        var changedCount = 0
        val out = ArrayList<T>(txs.size)
        for (row in txs) {
            if (keyOfTx(row) == keys.sourceKey) {
                changedCount += 1
                out.add(row.withAccount(target.bankName, target.accountMask))
            } else {
                out.add(row)
            }
        }
        return MergeAccountTxsResult(txs = out, changedCount = changedCount, snapshot = txs)
    }

    /**
     * Dry-run for the confirm dialog: how many rows a merge would re-key,
     * plus the canonical target key. Returns null when the source key is
     * unparseable or the target has no canonical key. A self-merge plans
     * 0 affected rows (matching mergeAccountTxs changedCount) rather than
     * null, so the dialog never promises rows the merge will not move.
     */
    fun <T : MergeableTx<T>> planAccountMerge(
        txs: List<T>,
        fromKey: String?,
        to: AccountMergeTarget?,
    ): AccountMergePlan? {
        val keys = canonicalKeys(fromKey, to) ?: return null
        if (keys.sourceKey == keys.targetKey) {
            return AccountMergePlan(affectedCount = 0, targetKey = keys.targetKey)
        }
        var affectedCount = 0
        for (row in txs) {
            if (keyOfTx(row) == keys.sourceKey) affectedCount += 1
        }
        return AccountMergePlan(affectedCount = affectedCount, targetKey = keys.targetKey)
    }
}
