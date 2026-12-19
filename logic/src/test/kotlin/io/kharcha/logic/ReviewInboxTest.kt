package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Test

class ReviewInboxTest {
    private fun tx(
        id: Long? = 1L, amountPaise: Long? = 42000L, merchant: String? = "Uber", category: String? = "Travel",
        isIncome: Boolean? = false, needsReview: Boolean? = true, isDeleted: Boolean? = false,
        sender: String? = "AX-AXISBK-S", timestampMs: Long? = 1000L, confidence: Double? = null,
        reviewReason: String? = null,
    ) = ReviewInboxTxLike(id, amountPaise, merchant, category, isIncome, needsReview, isDeleted, sender, timestampMs, confidence, reviewReason)

    @Test fun emptyOmitted() {
        assertEquals(emptyList<ReviewInboxItem>(), ReviewInbox.mergeReviewInbox())
        assertEquals(emptyList<ReviewInboxItem>(), ReviewInbox.mergeReviewInbox(ReviewInboxSources()))
        assertEquals(emptyList<ReviewInboxItem>(), ReviewInbox.mergeReviewInbox(null))
    }

    @Test fun mergesThreeSources() {
        val items = ReviewInbox.mergeReviewInbox(ReviewInboxSources(
            transactions = listOf(tx(id = 5L, merchant = "Uber", amountPaise = 42000L, timestampMs = 5000L)),
            balanceDiscrepancies = listOf(ReviewInboxBalanceLike(txId = 7L, key = "HDFC-1234", expectedPaise = 100000L, reportedPaise = 90000L, deltaPaise = -10000L, atMs = 9000L)),
            unrecognized = listOf(ReviewInboxUnrecognizedLike(id = 9L, sender = "AD-HDFCBK-S", body = "Rs.500 debited", receivedMs = 3000L, status = "pending")),
        ))
        assertEquals(listOf("balance:balance-tx:7", "review:5", "unparsed:9"), items.map { it.id })
        val (balance, review, unparsed) = items
        assertEquals(ReviewInboxSource.BALANCE, balance.source)
        assertEquals("balance-tx:7", balance.refId)
        assertEquals(7L, balance.txId)
        assertEquals(9000L, balance.timestampMs)
        assertEquals(100000L, balance.expectedPaise)
        assertEquals(90000L, balance.reportedPaise)
        assertEquals(-10000L, balance.deltaPaise)
        assertNull(balance.amountPaise)
        assertEquals(ReviewInboxSource.REVIEW, review.source)
        assertEquals("Uber", review.title)
        assertEquals("Travel", review.category)
        assertEquals(42000L, review.amountPaise)
        assertEquals(false, review.isIncome)
        assertEquals(ReviewInboxSource.UNPARSED, unparsed.source)
        assertEquals("AD-HDFCBK-S", unparsed.title)
        assertEquals("Rs.500 debited", unparsed.body)
        assertNull(unparsed.amountPaise)
        assertNull(unparsed.txId)
    }

    @Test fun memoOrderNewestFirst() {
        val items = ReviewInbox.mergeReviewInbox(ReviewInboxSources(
            transactions = listOf(tx(id = 1L, timestampMs = 100L), tx(id = 2L, timestampMs = 900L), tx(id = 3L, timestampMs = 900L)),
            balanceDiscrepancies = listOf(
                ReviewInboxBalanceLike(txId = 8L, key = "k", expectedPaise = 1L, reportedPaise = 2L, deltaPaise = 1L, atMs = 50L),
                ReviewInboxBalanceLike(txId = 9L, key = "k", expectedPaise = 1L, reportedPaise = 2L, deltaPaise = 1L, atMs = 60L),
            ),
            unrecognized = listOf(ReviewInboxUnrecognizedLike(id = 4L, sender = "S", body = "b", receivedMs = 99999L, status = "pending")),
        ))
        assertEquals(
            listOf("balance:balance-tx:9", "balance:balance-tx:8", "review:2", "review:3", "review:1", "unparsed:4"),
            items.map { it.id },
        )
    }

    @Test fun tieBreakLexicalIndependentOfOrder() {
        val a = listOf(tx(id = 20L, timestampMs = 500L), tx(id = 3L, timestampMs = 500L), tx(id = 100L, timestampMs = 500L))
        val forward = ReviewInbox.mergeReviewInbox(ReviewInboxSources(transactions = a))
        val shuffled = ReviewInbox.mergeReviewInbox(ReviewInboxSources(transactions = listOf(a[2], a[0], a[1])))
        assertEquals(forward, shuffled)
        assertEquals(listOf("review:100", "review:20", "review:3"), forward.map { it.id })
    }

    @Test fun dedupesFirstWinsCrossSourceKept() {
        val items = ReviewInbox.mergeReviewInbox(ReviewInboxSources(
            transactions = listOf(tx(id = 5L, merchant = "First", timestampMs = 100L), tx(id = 5L, merchant = "Second", timestampMs = 200L)),
            balanceDiscrepancies = listOf(
                ReviewInboxBalanceLike(txId = 5L, key = "k", expectedPaise = 1L, reportedPaise = 2L, deltaPaise = 1L, atMs = 300L),
                ReviewInboxBalanceLike(txId = 5L, key = "k", expectedPaise = 9L, reportedPaise = 9L, deltaPaise = 0L, atMs = 400L),
            ),
            unrecognized = listOf(
                ReviewInboxUnrecognizedLike(id = 9L, sender = "S", body = "one", receivedMs = 100L, status = "pending"),
                ReviewInboxUnrecognizedLike(id = 9L, sender = "S", body = "two", receivedMs = 200L, status = "pending"),
            ),
        ))
        assertEquals(listOf("balance:balance-tx:5", "review:5", "unparsed:9"), items.map { it.id })
        assertEquals(1L, items[0].expectedPaise)
        assertEquals("First", items[1].title)
        assertEquals("one", items[2].body)
    }

    @Test fun onlyLiveNeedsReviewAndPending() {
        // JS truthy-non-boolean needsReview=1 sub-case dropped: Boolean-typed field.
        val items = ReviewInbox.mergeReviewInbox(ReviewInboxSources(
            transactions = listOf(tx(id = 1L), tx(id = 2L, needsReview = false), tx(id = 3L, needsReview = true, isDeleted = true)),
            unrecognized = listOf(
                ReviewInboxUnrecognizedLike(id = 10L, sender = "S", body = "b", receivedMs = 1L, status = "pending"),
                ReviewInboxUnrecognizedLike(id = 11L, sender = "S", body = "b", receivedMs = 2L, status = "taught"),
                ReviewInboxUnrecognizedLike(id = 12L, sender = "S", body = "b", receivedMs = 3L, status = "dismissed"),
            ),
        ))
        assertEquals(listOf("review:1", "unparsed:10"), items.map { it.id })
    }

    @Test fun balanceEnrichAndFallbackRef() {
        val items = ReviewInbox.mergeReviewInbox(ReviewInboxSources(
            transactions = listOf(tx(id = 7L, merchant = "Booked Shop", amountPaise = 12300L, isIncome = true, needsReview = false)),
            balanceDiscrepancies = listOf(
                ReviewInboxBalanceLike(txId = 7L, key = "HDFC-1234", expectedPaise = 500L, reportedPaise = 400L, deltaPaise = -100L, atMs = 7000L),
                ReviewInboxBalanceLike(key = "ICICI-9999", expectedPaise = 500L, reportedPaise = 400L, deltaPaise = -100L, atMs = 8000L),
            ),
        ))
        assertEquals(listOf(
            "balance:balance-fallback:ICICI-9999@8000#delta=-100#expected=500#reported=400",
            "balance:balance-tx:7",
        ), items.map { it.id })
        assertEquals("Balance mismatch", items[0].title)
        assertNull(items[0].txId)
        assertNull(items[0].amountPaise)
        assertEquals("Booked Shop", items[1].title)
        assertEquals(12300L, items[1].amountPaise)
        assertEquals(true, items[1].isIncome)
    }

    @Test fun fallbackDiscriminates() {
        val same = ReviewInbox.mergeReviewInbox(ReviewInboxSources(balanceDiscrepancies = listOf(
            ReviewInboxBalanceLike(key = "HDFC-1234", expectedPaise = 100000L, reportedPaise = 90000L, deltaPaise = -10000L, atMs = 9000L),
            ReviewInboxBalanceLike(key = "HDFC-1234", expectedPaise = 100000L, reportedPaise = 80000L, deltaPaise = -20000L, atMs = 9000L),
            ReviewInboxBalanceLike(key = "HDFC-1234", expectedPaise = 100000L, reportedPaise = 90000L, deltaPaise = -10000L, atMs = 9000L),
        )))
        assertEquals(2, same.size)
        assertEquals(listOf(
            "balance:balance-fallback:HDFC-1234@9000#delta=-10000#expected=100000#reported=90000",
            "balance:balance-fallback:HDFC-1234@9000#delta=-20000#expected=100000#reported=80000",
        ), same.map { it.id })
        assertEquals(listOf(-10000L, -20000L), same.map { it.deltaPaise })

        val bare = ReviewInbox.mergeReviewInbox(ReviewInboxSources(balanceDiscrepancies = listOf(
            ReviewInboxBalanceLike(expectedPaise = 500L, reportedPaise = 400L, deltaPaise = -100L),
            ReviewInboxBalanceLike(expectedPaise = 500L, reportedPaise = 300L, deltaPaise = -200L),
            ReviewInboxBalanceLike(deltaPaise = -300L),
        )))
        assertEquals(3, bare.size)
        assertEquals(listOf(
            "balance:balance-fallback:@0#delta=-100#expected=500#reported=400",
            "balance:balance-fallback:@0#delta=-200#expected=500#reported=300",
            "balance:balance-fallback:@0#delta=-300#expected=0#reported=0",
        ), bare.map { it.id })
        assertEquals(listOf(0L, 0L, 0L), bare.map { it.timestampMs })
    }

    @Test fun craftedTxIdCannotSpoofFallback() {
        val items = ReviewInbox.mergeReviewInbox(ReviewInboxSources(balanceDiscrepancies = listOf(
            ReviewInboxBalanceLike(txId = "k@5#delta=1#expected=2#reported=3", key = "x", expectedPaise = 99L, reportedPaise = 99L, deltaPaise = 0L, atMs = 5L),
            ReviewInboxBalanceLike(key = "k", expectedPaise = 2L, reportedPaise = 3L, deltaPaise = 1L, atMs = 5L),
            ReviewInboxBalanceLike(key = "k", expectedPaise = 2L, reportedPaise = 3L, deltaPaise = 1L, atMs = 5L),
        )))
        assertEquals(2, items.size)
        assertEquals(listOf(
            "balance:balance-fallback:k@5#delta=1#expected=2#reported=3",
            "balance:balance-tx:k@5#delta=1#expected=2#reported=3",
        ), items.map { it.id })
        assertEquals(1L, items[0].deltaPaise)
        assertEquals(99L, items[1].expectedPaise)
    }

    @Test fun craftedTxIdEqualFallbackRefCannotCollide() {
        val items = ReviewInbox.mergeReviewInbox(ReviewInboxSources(balanceDiscrepancies = listOf(
            ReviewInboxBalanceLike(txId = "balance-fallback:k@5#delta=1#expected=2#reported=3", key = "x", expectedPaise = 99L, reportedPaise = 99L, deltaPaise = 0L, atMs = 5L),
            ReviewInboxBalanceLike(key = "k", expectedPaise = 2L, reportedPaise = 3L, deltaPaise = 1L, atMs = 5L),
        )))
        assertEquals(2, items.size)
        assertEquals(listOf(
            "balance:balance-fallback:k@5#delta=1#expected=2#reported=3",
            "balance:balance-tx:balance-fallback:k@5#delta=1#expected=2#reported=3",
        ), items.map { it.id })
    }

    @Test fun titleFallbacks() {
        val items = ReviewInbox.mergeReviewInbox(ReviewInboxSources(
            transactions = listOf(tx(id = 1L, merchant = "")),
            unrecognized = listOf(ReviewInboxUnrecognizedLike(id = 2L, sender = "", body = "b", receivedMs = 5L, status = "pending")),
        ))
        assertEquals("Unknown", items[0].title)
        assertEquals("Unknown sender", items[1].title)
    }

    @Test fun nullRowsSkipped() {
        // JS non-object row (42) dropped: typed list holds only rows or null.
        val items = ReviewInbox.mergeReviewInbox(ReviewInboxSources(
            transactions = listOf(null, tx(id = 1L)),
            balanceDiscrepancies = listOf(null, ReviewInboxBalanceLike(txId = 3L, key = "k", expectedPaise = 1L, reportedPaise = 2L, deltaPaise = 1L, atMs = 10L)),
            unrecognized = listOf(null, ReviewInboxUnrecognizedLike(id = 8L, sender = "S", body = "b", receivedMs = 1L, status = "pending")),
        ))
        assertEquals(listOf("balance:balance-tx:3", "review:1", "unparsed:8"), items.map { it.id })
    }

    @Test fun reviewSortConfidenceAmount() {
        val items = ReviewInbox.mergeReviewInbox(ReviewInboxSources(transactions = listOf(
            tx(id = 1L, confidence = 0.9, amountPaise = 10000L, timestampMs = 9000L),
            tx(id = 2L, confidence = 0.5, amountPaise = 5000L, timestampMs = 1000L),
            tx(id = 3L, confidence = 0.5, amountPaise = 90000L, timestampMs = 2000L),
            tx(id = 4L, amountPaise = 999999L, timestampMs = 9999L),
            tx(id = 5L, confidence = null, amountPaise = 1L, timestampMs = 1L),
            tx(id = 6L, confidence = Double.NaN, amountPaise = 500000L, timestampMs = 5000L),
        )))
        assertEquals(listOf("review:3", "review:2", "review:1", "review:4", "review:6", "review:5"), items.map { it.id })
        assertEquals(0.5, items[0].confidence!!, 0.0)
        assertNull(items[3].confidence)
    }

    @Test fun reviewCarriesConfidenceReason() {
        val items = ReviewInbox.mergeReviewInbox(ReviewInboxSources(transactions = listOf(
            tx(id = 7L, confidence = 0.75, reviewReason = "uncorroborated"),
        )))
        assertEquals(1, items.size)
        assertEquals(0.75, items[0].confidence!!, 0.0)
        assertEquals("uncorroborated", items[0].reviewReason)
    }

    @Test fun inputsNotMutatedFreshItems() {
        val transactions = listOf(tx(id = 2L, timestampMs = 2L), tx(id = 1L, timestampMs = 1L))
        val discs = listOf(ReviewInboxBalanceLike(txId = 2L, key = "k", expectedPaise = 1L, reportedPaise = 2L, deltaPaise = 1L, atMs = 3L))
        val unrec = listOf(ReviewInboxUnrecognizedLike(id = 9L, sender = "S", body = "b", receivedMs = 4L, status = "pending"))
        val items = ReviewInbox.mergeReviewInbox(ReviewInboxSources(transactions, discs, unrec))
        assertEquals("Uber", transactions[0].merchant)
        assertEquals(2L, transactions[0].id)
        assertEquals(listOf("balance:balance-tx:2", "review:2", "review:1", "unparsed:9"), items.map { it.id })
        val again = ReviewInbox.mergeReviewInbox(ReviewInboxSources(transactions, discs, unrec))
        assertNotSame(items[1], again[1])
        assertEquals(items, again)
    }
}
