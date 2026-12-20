package io.kharcha.logic

enum class ReclassifyKind { OWN_TRANSFER, REFUND, LOAN, SAVING }

data class ReclassifyOption(
    val id: ReclassifyKind,
    val label: String,
    val description: String,
)

data class ReclassifiableTransaction(
    val category: String,
    val isIncome: Boolean,
    val note: String? = null,
)

data class ReclassifiedFields(
    val category: String,
    val isIncome: Boolean,
    val note: String,
)

private data class ReclassifyConfig(
    val category: String,
    val isIncome: Boolean? = null,
    val tag: String,
)

// Insertion order mirrors the JS object literal.
private val RECLASSIFY_CONFIG: Map<ReclassifyKind, ReclassifyConfig> = linkedMapOf(
    ReclassifyKind.OWN_TRANSFER to ReclassifyConfig("Transfer", false, "[Own Transfer]"),
    ReclassifyKind.REFUND to ReclassifyConfig("Refund", true, "[Refund]"),
    ReclassifyKind.LOAN to ReclassifyConfig("Loan", null, "[Loan]"),
    ReclassifyKind.SAVING to ReclassifyConfig("Transfer", false, "[Saving]"),
)

val RECLASSIFY_OPTIONS: List<ReclassifyOption> = listOf(
    ReclassifyOption(
        ReclassifyKind.OWN_TRANSFER,
        "Own Transfer",
        "Move between your own accounts (excluded from monthly spend)",
    ),
    ReclassifyOption(
        ReclassifyKind.REFUND,
        "Refund",
        "Money returned to your account (excluded from monthly spend)",
    ),
    ReclassifyOption(
        ReclassifyKind.LOAN,
        "Loan",
        "Money lent, borrowed, or EMI repayment",
    ),
    ReclassifyOption(
        ReclassifyKind.SAVING,
        "Saving",
        "Moved to savings, FD, or investment (excluded from monthly spend)",
    ),
)

private fun appendReclassifyTag(note: String?, tag: String): String {
    val trimmed = JsCompat.trimJs(note ?: "")
    if (trimmed.isEmpty()) return tag
    if (trimmed.contains(tag)) return trimmed
    return "$trimmed · $tag"
}

/**
 * Computes updated `{ category, isIncome, note }` fields for a transaction
 * reclassified via "What Was This?" so Own Transfers, Refunds, and Savings
 * do not inflate monthly spend.
 */
fun applyReclassification(tx: ReclassifiableTransaction, kind: ReclassifyKind): ReclassifiedFields {
    val cfg = RECLASSIFY_CONFIG.getValue(kind)
    return ReclassifiedFields(
        category = cfg.category,
        isIncome = cfg.isIncome ?: tx.isIncome,
        note = appendReclassifyTag(tx.note, cfg.tag),
    )
}
