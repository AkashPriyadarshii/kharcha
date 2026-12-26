package io.kharcha.logic

enum class ReviewInboxSource(val wire: String) {
    BALANCE("balance"), REVIEW("review"), UNPARSED("unparsed");
    companion object {
        fun priority(s: ReviewInboxSource): Int = when (s) {
            BALANCE -> 0
            REVIEW -> 1
            UNPARSED -> 2
        }
    }
}

data class ReviewInboxTxLike(
    val id: Long? = null,
    val amountPaise: Long? = null,
    val merchant: String? = null,
    val category: String? = null,
    val isIncome: Boolean? = null,
    val needsReview: Boolean? = null,
    val isDeleted: Boolean? = null,
    val sender: String? = null,
    val timestampMs: Long? = null,
    val confidence: Double? = null,
    val reviewReason: String? = null,
)

data class ReviewInboxBalanceLike(
    val txId: Any? = null,
    val key: String? = null,
    val expectedPaise: Long? = null,
    val reportedPaise: Long? = null,
    val deltaPaise: Long? = null,
    val atMs: Long? = null,
)

data class ReviewInboxUnrecognizedLike(
    val id: Long? = null,
    val sender: String? = null,
    val body: String? = null,
    val receivedMs: Long? = null,
    val status: String? = null,
)

data class ReviewInboxItem(
    val id: String,
    val source: ReviewInboxSource,
    val refId: String,
    val txId: Long? = null,
    val timestampMs: Long = 0L,
    val title: String = "Unknown",
    val category: String? = null,
    val sender: String? = null,
    val amountPaise: Long? = null,
    val isIncome: Boolean? = null,
    val expectedPaise: Long? = null,
    val reportedPaise: Long? = null,
    val deltaPaise: Long? = null,
    val body: String? = null,
    val confidence: Double? = null,
    val reviewReason: String? = null,
)

data class ReviewInboxSources(
    val transactions: List<ReviewInboxTxLike?>? = null,
    val balanceDiscrepancies: List<ReviewInboxBalanceLike?>? = null,
    val unrecognized: List<ReviewInboxUnrecognizedLike?>? = null,
)

object ReviewInbox {
    private fun finiteOrNull(v: Double?): Double? = if (v != null && v.isFinite()) v else null
    private fun textOrNull(v: String?): String? = if (!v.isNullOrEmpty()) v else null

    private fun numericTxIdOf(raw: Any?): Long? = when (raw) {
        is Long -> raw
        is Int -> raw.toLong()
        is Double -> if (raw.isFinite() && raw % 1.0 == 0.0 && kotlin.math.abs(raw) <= 9007199254740991.0) raw.toLong() else null
        else -> null
    }

    private fun makeItem(
        source: ReviewInboxSource, refId: String,
        txId: Long? = null, timestampMs: Long = 0L, title: String = "Unknown",
        category: String? = null, sender: String? = null, amountPaise: Long? = null,
        isIncome: Boolean? = null, expectedPaise: Long? = null, reportedPaise: Long? = null,
        deltaPaise: Long? = null, body: String? = null, confidence: Double? = null,
        reviewReason: String? = null,
    ) = ReviewInboxItem(
        id = "${source.wire}:$refId",
        source = source, refId = refId, txId = txId, timestampMs = timestampMs, title = title,
        category = category, sender = sender, amountPaise = amountPaise, isIncome = isIncome,
        expectedPaise = expectedPaise, reportedPaise = reportedPaise, deltaPaise = deltaPaise,
        body = body, confidence = confidence, reviewReason = reviewReason,
    )

    fun mergeReviewInbox(sources: ReviewInboxSources? = null): List<ReviewInboxItem> {
        val transactions = sources?.transactions ?: emptyList()
        val discrepancies = sources?.balanceDiscrepancies ?: emptyList()
        val unrecognized = sources?.unrecognized ?: emptyList()

        val byId = LinkedHashMap<String, ReviewInboxItem>()
        fun add(item: ReviewInboxItem) {
            if (!byId.containsKey(item.id)) byId[item.id] = item
        }

        val txById = LinkedHashMap<String, ReviewInboxTxLike>()
        for (tx in transactions) {
            if (tx == null) continue
            val txId = tx.id ?: continue
            val k = txId.toString()
            if (!txById.containsKey(k)) txById[k] = tx
        }

        for (d in discrepancies) {
            if (d == null) continue
            val rawTxId = d.txId
            val hasRef = rawTxId != null && JsCompat.jsStringValue(rawTxId) != ""
            val atMs = d.atMs ?: 0L
            val refId = if (hasRef) {
                "balance-tx:${JsCompat.jsStringValue(rawTxId)}"
            } else {
                "balance-fallback:${textOrNull(d.key) ?: ""}@$atMs" +
                    "#delta=${d.deltaPaise ?: 0L}#expected=${d.expectedPaise ?: 0L}#reported=${d.reportedPaise ?: 0L}"
            }
            val tx = if (hasRef) txById[JsCompat.jsStringValue(rawTxId)] else null
            val numericTxId = numericTxIdOf(rawTxId) ?: tx?.id
            add(makeItem(
                ReviewInboxSource.BALANCE, refId,
                txId = numericTxId, timestampMs = atMs,
                title = textOrNull(tx?.merchant) ?: "Balance mismatch",
                category = textOrNull(tx?.category), sender = textOrNull(tx?.sender),
                amountPaise = tx?.amountPaise, isIncome = tx?.isIncome,
                confidence = finiteOrNull(tx?.confidence), reviewReason = textOrNull(tx?.reviewReason),
                expectedPaise = d.expectedPaise, reportedPaise = d.reportedPaise, deltaPaise = d.deltaPaise,
            ))
        }

        for (tx in transactions) {
            if (tx == null) continue
            if (tx.needsReview != true || tx.isDeleted == true) continue
            val txId = tx.id ?: continue
            add(makeItem(
                ReviewInboxSource.REVIEW, txId.toString(),
                txId = txId, timestampMs = tx.timestampMs ?: 0L,
                title = textOrNull(tx.merchant) ?: "Unknown",
                category = textOrNull(tx.category), sender = textOrNull(tx.sender),
                amountPaise = tx.amountPaise, isIncome = tx.isIncome,
                confidence = finiteOrNull(tx.confidence), reviewReason = textOrNull(tx.reviewReason),
            ))
        }

        for (row in unrecognized) {
            if (row == null) continue
            if (row.status != "pending") continue
            val rowId = row.id ?: continue
            add(makeItem(
                ReviewInboxSource.UNPARSED, rowId.toString(),
                timestampMs = row.receivedMs ?: 0L,
                title = textOrNull(row.sender) ?: "Unknown sender",
                sender = textOrNull(row.sender), body = row.body,
            ))
        }

        return byId.values.sortedWith { a, b ->
            var c = ReviewInboxSource.priority(a.source).compareTo(ReviewInboxSource.priority(b.source))
            if (c == 0) {
                if (a.source == ReviewInboxSource.REVIEW) {
                    c = compareNullableAscNullLast(a.confidence, b.confidence)
                    if (c == 0) c = compareNullableDescNullLast(a.amountPaise, b.amountPaise)
                }
                if (c == 0) c = b.timestampMs.compareTo(a.timestampMs)
                if (c == 0) c = a.id.compareTo(b.id)
            }
            c
        }
    }

    private fun compareNullableAscNullLast(a: Double?, b: Double?): Int = when {
        a == null && b == null -> 0
        a == null -> 1
        b == null -> -1
        else -> {
            // JS a-b ties -0.0/0.0; Double.compareTo distinguishes them.
            val x = if (a == 0.0) 0.0 else a
            val y = if (b == 0.0) 0.0 else b
            x.compareTo(y)
        }
    }

    private fun compareNullableDescNullLast(a: Long?, b: Long?): Int = when {
        a == null && b == null -> 0
        a == null -> 1
        b == null -> -1
        else -> b.compareTo(a)
    }
}
