package io.kharcha.logic

data class TotalableTransaction(
    val category: String,
    val amountPaise: Long,
    val isIncome: Boolean,
    val isDeleted: Boolean = false,
    val deleted: Boolean = false,
    val paymentMethod: String? = null,
)

data class FilteredTotals(
    val spentPaise: Long,
    val incomePaise: Long,
    val count: Int,
)

/** Money totals for an already-filtered list: Transfers and deleted rows count toward neither side. */
fun computeFilteredTotals(txs: List<TotalableTransaction>): FilteredTotals {
    var spentPaise = 0L
    var incomePaise = 0L
    for (t in txs) {
        if (t.isDeleted || t.deleted) continue
        if (t.category == "Transfer" || t.paymentMethod == "TRANSFER") continue
        if (t.amountPaise <= 0L) continue
        if (t.isIncome) incomePaise = Math.addExact(incomePaise, t.amountPaise)
        else spentPaise = Math.addExact(spentPaise, t.amountPaise)
    }
    return FilteredTotals(spentPaise = spentPaise, incomePaise = incomePaise, count = txs.size)
}
