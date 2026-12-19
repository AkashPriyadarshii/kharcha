package io.kharcha.logic

data class CardBillTxLike(
    val id: String? = null,
    val amountPaise: Long,
    val isIncome: Boolean,
    val category: String,
    val paymentMethod: String? = null,
    val merchant: String? = null,
    val note: String? = null,
    val timestampMs: Long,
    val isDeleted: Boolean? = null,
    val bankName: String? = null,
    val accountMask: String? = null,
    /** Test/adapter account key override (JS rows carry it via cast). */
    val key: String? = null,
)

data class CardPaidSinceResult(
    val paidPaise: Long,
    val paymentCount: Int,
    val excludedRefundCount: Int,
    val includedCount: Int,
)

object CardBill {
    val REFUND_WORDS = listOf("refund", "cashback", "reversal", "chargeback")

    private fun isRefundWorded(tx: CardBillTxLike): Boolean {
        val merchant = tx.merchant?.lowercase(java.util.Locale.ROOT) ?: ""
        val note = tx.note?.lowercase(java.util.Locale.ROOT) ?: ""
        return REFUND_WORDS.any { merchant.contains(it) || note.contains(it) }
    }

    fun computeCardPaidSinceStatement(
        txs: List<CardBillTxLike?>,
        accountKeyOf: (CardBillTxLike) -> String?,
        statementStartMs: Long,
        nowMs: Long,
        cardAccountKey: String?,
    ): CardPaidSinceResult? {
        if (cardAccountKey == null || JsCompat.trimJs(cardAccountKey).isEmpty()) return null
        if (statementStartMs > nowMs) return null

        var paidPaise = 0L
        var paymentCount = 0
        var excludedRefundCount = 0
        for (tx in txs) {
            if (tx == null) continue
            if (tx.isDeleted == true) continue
            if (!tx.isIncome) continue
            val ts = tx.timestampMs
            if (ts <= statementStartMs || ts > nowMs) continue
            if (accountKeyOf(tx) != cardAccountKey) continue
            if (tx.amountPaise <= 0L || tx.amountPaise > JsCompat.MAX_SAFE_LONG) continue
            if (isRefundWorded(tx)) {
                excludedRefundCount += 1
                continue
            }
            paidPaise += tx.amountPaise
            if (paidPaise > JsCompat.MAX_SAFE_LONG) return null
            paymentCount += 1
        }
        return CardPaidSinceResult(paidPaise, paymentCount, excludedRefundCount, paymentCount)
    }

    fun cardAvailablePaise(
        creditLimitPaise: Long?,
        statementDuePaise: Long?,
        paidSincePaise: Long?,
    ): Long? {
        fun valid(v: Long?): Boolean = v != null && v >= 0L && v <= JsCompat.MAX_SAFE_LONG
        if (!valid(creditLimitPaise) || !valid(statementDuePaise) || !valid(paidSincePaise)) return null
        val owed = maxOf(0L, statementDuePaise!! - paidSincePaise!!)
        val available = creditLimitPaise!! - owed
        return if (available in -JsCompat.MAX_SAFE_LONG..JsCompat.MAX_SAFE_LONG) available else null
    }
}
