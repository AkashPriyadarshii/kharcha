package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewOutcomesTest {
    private fun tx(needsReview: Boolean = false, userEdited: Boolean? = false, isDeleted: Boolean? = false) =
        ReviewOutcomeTxLike(needsReview, userEdited, isDeleted)

    @Test fun emptyZerosNullRates() {
        val out = ReviewOutcomeCounter.countReviewOutcomes(emptyList(), emptyList())
        assertEquals(ReviewOutcomes(0, 0, 0, 0, 0, 0, null, null, 0, 0, 0, 0, null), out)
    }

    @Test fun classesPartition() {
        val out = ReviewOutcomeCounter.countReviewOutcomes(listOf(
            tx(needsReview = true),
            tx(needsReview = true, userEdited = true),
            tx(userEdited = true),
            tx(),
            tx(userEdited = null),
            tx(isDeleted = true, needsReview = true),
            tx(isDeleted = true, userEdited = true),
        ))
        assertEquals(7, out.total)
        assertEquals(2, out.deleted)
        assertEquals(5, out.live)
        assertEquals(2, out.pendingReview)
        assertEquals(1, out.corrected)
        assertEquals(2, out.untouched)
        assertEquals(out.total, out.deleted + out.pendingReview + out.corrected + out.untouched)
    }

    @Test fun editedAmongReviewed() {
        val out = ReviewOutcomeCounter.countReviewOutcomes(listOf(
            tx(userEdited = true), tx(userEdited = true), tx(needsReview = true), tx(),
        ))
        assertEquals((2.0 / 3.0), out.editedAmongReviewed!!, 0.0)
        assertEquals(0.5, out.editedAmongLive!!, 0.0)
        val none = ReviewOutcomeCounter.countReviewOutcomes(listOf(tx(), tx()))
        assertNull(none.editedAmongReviewed)
        assertEquals(0.0, none.editedAmongLive!!, 0.0)
    }

    @Test fun boundaries() {
        assertEquals(1.0, ReviewOutcomeCounter.countReviewOutcomes(listOf(tx(userEdited = true))).editedAmongReviewed!!, 0.0)
        assertEquals(0.0, ReviewOutcomeCounter.countReviewOutcomes(listOf(tx(needsReview = true))).editedAmongReviewed!!, 0.0)
    }

    @Test fun inboxStatuses() {
        val out = ReviewOutcomeCounter.countReviewOutcomes(emptyList(), listOf(
            ReviewOutcomeInboxLike("pending"), ReviewOutcomeInboxLike("taught"),
            ReviewOutcomeInboxLike("taught"), ReviewOutcomeInboxLike("dismissed"),
            ReviewOutcomeInboxLike("something-else"),
        ))
        assertEquals(5, out.inboxTotal)
        assertEquals(1, out.inboxPending)
        assertEquals(2, out.inboxTaught)
        assertEquals(1, out.inboxDismissed)
        assertEquals((2.0 / 3.0), out.inboxTeachRate!!, 0.0)
        assertNull(ReviewOutcomeCounter.countReviewOutcomes(emptyList(), listOf(ReviewOutcomeInboxLike("pending"))).inboxTeachRate)
    }

    @Test fun inboxOptionalAndDeterministic() {
        val rows = listOf(tx(userEdited = true))
        val a = ReviewOutcomeCounter.countReviewOutcomes(rows)
        val b = ReviewOutcomeCounter.countReviewOutcomes(rows)
        assertEquals(a, b)
        assertEquals(0, a.inboxTotal)
        assertNull(a.inboxTeachRate)
        assertTrue(rows.size == 1)
    }

    @Test fun orderDoesNotAffectCounts() {
        val rows = listOf(tx(needsReview = true), tx(userEdited = true), tx())
        assertEquals(
            ReviewOutcomeCounter.countReviewOutcomes(rows),
            ReviewOutcomeCounter.countReviewOutcomes(listOf(rows[2], rows[0], rows[1])),
        )
    }

    @Test fun nullRowsIgnored() {
        val out = ReviewOutcomeCounter.countReviewOutcomes(listOf(null, tx(), null), listOf(null, ReviewOutcomeInboxLike("taught")))
        assertEquals(1, out.total)
        assertEquals(1, out.inboxTotal)
        assertEquals(1, out.inboxTaught)
    }
}
