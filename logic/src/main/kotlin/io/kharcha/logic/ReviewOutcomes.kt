package io.kharcha.logic

data class ReviewOutcomeTxLike(
    val needsReview: Boolean,
    val userEdited: Boolean? = null,
    val isDeleted: Boolean? = null,
)

data class ReviewOutcomeInboxLike(val status: String)

data class ReviewOutcomes(
    val total: Int,
    val live: Int,
    val deleted: Int,
    val pendingReview: Int,
    val corrected: Int,
    val untouched: Int,
    val editedAmongReviewed: Double?,
    val editedAmongLive: Double?,
    val inboxTotal: Int,
    val inboxPending: Int,
    val inboxTaught: Int,
    val inboxDismissed: Int,
    val inboxTeachRate: Double?,
)

object ReviewOutcomeCounter {
    fun countReviewOutcomes(
        txs: List<ReviewOutcomeTxLike?>,
        inbox: List<ReviewOutcomeInboxLike?> = emptyList(),
    ): ReviewOutcomes {
        var deleted = 0
        var pendingReview = 0
        var corrected = 0
        var untouched = 0
        for (tx in txs) {
            if (tx == null) continue
            if (tx.isDeleted == true) deleted++
            else if (tx.needsReview == true) pendingReview++
            else if (tx.userEdited == true) corrected++
            else untouched++
        }
        val counted = deleted + pendingReview + corrected + untouched
        val live = pendingReview + corrected + untouched

        var inboxTotal = 0
        var inboxPending = 0
        var inboxTaught = 0
        var inboxDismissed = 0
        for (item in inbox) {
            if (item == null) continue
            inboxTotal++
            if (item.status == "pending") inboxPending++
            else if (item.status == "taught") inboxTaught++
            else if (item.status == "dismissed") inboxDismissed++
        }
        val reviewedPool = corrected + pendingReview
        val resolvedInbox = inboxTaught + inboxDismissed
        return ReviewOutcomes(
            total = counted, live = live, deleted = deleted, pendingReview = pendingReview,
            corrected = corrected, untouched = untouched,
            editedAmongReviewed = if (reviewedPool > 0) corrected.toDouble() / reviewedPool.toDouble() else null,
            editedAmongLive = if (live > 0) corrected.toDouble() / live.toDouble() else null,
            inboxTotal = inboxTotal, inboxPending = inboxPending, inboxTaught = inboxTaught,
            inboxDismissed = inboxDismissed,
            inboxTeachRate = if (resolvedInbox > 0) inboxTaught.toDouble() / resolvedInbox.toDouble() else null,
        )
    }
}
