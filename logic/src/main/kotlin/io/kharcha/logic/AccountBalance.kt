package io.kharcha.logic

data class BalanceTxLike(
    val id: Any? = null,
    val amountPaise: Long? = null,
    val isIncome: Boolean? = null,
    val category: String? = null,
    val timestampMs: Long,
    val isDeleted: Boolean? = null,
    val bankName: String? = null,
    val accountMask: String? = null,
    val balancePaise: Long? = null,
    val paymentMethod: String? = null,
)

object AccountBalance {
    fun accountKeyOf(tx: BalanceTxLike): String? =
        AccountKey.accountKeyFor(AccountIdentityInput(bank = tx.bankName, mask = tx.accountMask))

    private fun canonicalKeyOf(key: String): String {
        val parsed = AccountKey.parseAccountKey(key)
        return if (parsed != null) AccountKey.accountKeyFor(AccountIdentityInput(parsed.bank, parsed.mask)) ?: key else key
    }

    fun signedEffectPaise(tx: BalanceTxLike): Long {
        if (tx.isDeleted == true) return 0L
        if (tx.category == "Transfer" || tx.paymentMethod == "TRANSFER") return 0L
        val amount = tx.amountPaise ?: 0L
        if (amount <= 0L) return 0L
        return if (tx.isIncome == true) amount else -amount
    }

    private class Indexed(val tx: BalanceTxLike, val index: Int)

    private fun isAnchor(row: Indexed): Boolean =
        row.tx.isDeleted != true && row.tx.balancePaise != null

    fun deriveBalanceAsOf(txs: List<BalanceTxLike>, key: String, asOfMs: Long): Long? {
        if (key.isEmpty()) return null
        val canonicalKey = canonicalKeyOf(key)
        val rows = txs.mapIndexed { i, tx -> Indexed(tx, i) }.filter { accountKeyOf(it.tx) == canonicalKey }
        var anchor: Indexed? = null
        for (row in rows) {
            if (!isAnchor(row) || row.tx.timestampMs > asOfMs) continue
            val a = anchor
            if (a == null || row.tx.timestampMs > a.tx.timestampMs ||
                (row.tx.timestampMs == a.tx.timestampMs && row.index > a.index)
            ) anchor = row
        }
        val anc = anchor ?: return null
        val anchorTs = anc.tx.timestampMs
        var balance = anc.tx.balancePaise!!
        for (row in rows) {
            val ts = row.tx.timestampMs
            if (ts <= anchorTs || ts > asOfMs) continue
            balance = Math.addExact(balance, signedEffectPaise(row.tx))
        }
        return balance
    }

    private data class LatestSnapshot(val balancePaise: Long, val timestampMs: Long, val index: Int)
    private data class BufferedEffect(val timestampMs: Long, val effectPaise: Long)
    private class Accumulation(var anchor: LatestSnapshot? = null, val effects: MutableList<BufferedEffect> = mutableListOf())

    fun derivedBalancesByAccount(txs: List<BalanceTxLike>, nowMs: Long): Map<String, Long> {
        val latest = LinkedHashMap<String, LatestSnapshot>()
        val byAccount = LinkedHashMap<String, Accumulation>()
        txs.forEachIndexed { index, tx ->
            val key = accountKeyOf(tx)
            var acc: Accumulation? = null
            if (key != null) {
                acc = byAccount.getOrPut(key) { Accumulation() }
                acc.effects.add(BufferedEffect(tx.timestampMs, signedEffectPaise(tx)))
            }
            val balancePaise = tx.balancePaise
            if (tx.isDeleted == true || key == null || balancePaise == null) return@forEachIndexed
            val prev = latest[key]
            if (prev == null || tx.timestampMs > prev.timestampMs ||
                (tx.timestampMs == prev.timestampMs && index > prev.index)
            ) {
                // LinkedHashMap: re-put of existing key keeps first-insertion order, as JS Map.
                latest[key] = LatestSnapshot(balancePaise, tx.timestampMs, index)
            }
            val a = acc
            if (a == null || tx.timestampMs > nowMs) return@forEachIndexed
            val anchor = a.anchor
            if (anchor == null || tx.timestampMs > anchor.timestampMs ||
                (tx.timestampMs == anchor.timestampMs && index > anchor.index)
            ) {
                a.anchor = LatestSnapshot(balancePaise, tx.timestampMs, index)
            }
        }
        val out = LinkedHashMap<String, Long>()
        for ((key, snap) in latest) {
            val acc = byAccount[key]
            val anchor = acc?.anchor
            if (acc == null || anchor == null) {
                out[key] = snap.balancePaise
                continue
            }
            var balance = anchor.balancePaise
            for (entry in acc.effects) {
                if (entry.timestampMs <= anchor.timestampMs || entry.timestampMs > nowMs) continue
                balance = Math.addExact(balance, entry.effectPaise)
            }
            out[key] = balance
        }
        return out
    }
}
