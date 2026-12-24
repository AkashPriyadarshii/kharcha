package io.kharcha.nativeapp.ui

import io.kharcha.data.CorrectionEventCounters
import io.kharcha.data.correctionFixRate
import io.kharcha.logic.BalanceGap
import io.kharcha.logic.ReviewInboxItem
import io.kharcha.logic.ReviewInboxSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class ReviewInboxStateTest {

    private fun item(
        id: String,
        source: ReviewInboxSource,
        amountPaise: Long? = null,
        isIncome: Boolean? = null,
        category: String? = null,
        reviewReason: String? = null,
        expectedPaise: Long? = null,
        reportedPaise: Long? = null,
        timestampMs: Long = 0L,
        title: String = "Unknown",
    ) = ReviewInboxItem(
        id = id,
        source = source,
        refId = id.substringAfter(':'),
        amountPaise = amountPaise,
        isIncome = isIncome,
        category = category,
        reviewReason = reviewReason,
        expectedPaise = expectedPaise,
        reportedPaise = reportedPaise,
        timestampMs = timestampMs,
        title = title,
    )

    // ---- section counts / count line ----

    @Test
    fun sectionCounts_groupBySourceAndTotal() {
        val items = listOf(
            item("balance:1", ReviewInboxSource.BALANCE),
            item("balance:2", ReviewInboxSource.BALANCE),
            item("review:3", ReviewInboxSource.REVIEW),
            item("unparsed:4", ReviewInboxSource.UNPARSED),
        )
        val counts = reviewSectionCounts(items)
        assertEquals(2, counts.balance)
        assertEquals(1, counts.review)
        assertEquals(1, counts.unparsed)
        assertEquals(4, counts.total)
    }

    @Test
    fun queueParts_singularCheckAndZeroOmission() {
        assertEquals(
            listOf("1 balance check", "2 need a look", "3 unrecognized"),
            queueCountParts(ReviewSectionCounts(balance = 1, review = 2, unparsed = 3)),
        )
        assertEquals(
            listOf("1 needs a look"),
            queueCountParts(ReviewSectionCounts(review = 1)),
        )
        assertEquals(
            listOf("2 balance checks"),
            queueCountParts(ReviewSectionCounts(balance = 2)),
        )
        assertEquals(emptyList<String>(), queueCountParts(ReviewSectionCounts()))
    }

    @Test
    fun countLine_appendsQueueAndCorrectionParts() {
        val line = reviewCountLine(
            total = 3,
            counts = ReviewSectionCounts(balance = 1, review = 2),
            counters = CorrectionEventCounters(approveAsIs = 2, fixFields = 1, editNeverReviewed = 0),
        )
        assertEquals(
            "3 to review: 1 balance check · 2 need a look · " +
                "2 approved as-is · 1 fixed",
            line,
        )
    }

    @Test
    fun countLine_withoutCorrectionCountersKeepsQueueOnly() {
        assertEquals(
            "0 to review",
            reviewCountLine(0, ReviewSectionCounts(), null),
        )
    }

    // ---- correction stats (storeHelpers.ts:332-341) ----

    @Test
    fun correctionFixRate_nullRateAtZeroReviewedEvents() {
        val result = correctionFixRate(CorrectionEventCounters(0, 0, 9))
        assertNull(result.rate)
        assertEquals(0L, result.reviewedEvents)
    }

    @Test
    fun correctionFixRate_excludesEditNeverReviewed() {
        val result = correctionFixRate(CorrectionEventCounters(3, 1, 100))
        assertEquals(4L, result.reviewedEvents)
        assertEquals(0.25, result.rate!!, 1e-12)
    }

    @Test
    fun correctionFixRate_boundariesZeroAndOne() {
        assertEquals(0.0, correctionFixRate(CorrectionEventCounters(5, 0, 0)).rate!!, 1e-12)
        assertEquals(1.0, correctionFixRate(CorrectionEventCounters(0, 5, 0)).rate!!, 1e-12)
    }

    @Test
    fun correctionFixRate_sanitizesCorruptCountersNeverNaN() {
        val result = correctionFixRate(CorrectionEventCounters(-3, 2, -1))
        assertEquals(2L, result.reviewedEvents)
        assertEquals(1.0, result.rate!!, 1e-12)
        assertTrue(result.rate!!.isFinite())
    }

    @Test
    fun correctionParts_hideZerosAndGateRateAtFiveReviewed() {
        // 4 reviewed events: rate exists but stays hidden.
        assertEquals(
            listOf("1 approved as-is", "3 fixed"),
            correctionCountParts(CorrectionEventCounters(1, 3, 0)),
        )
        // 5 reviewed events: 75% appears.
        assertEquals(
            listOf("1 approved as-is", "4 fixed", "80% needed a fix"),
            correctionCountParts(CorrectionEventCounters(1, 4, 0)),
        )
        // Only editNeverReviewed: no reviewed events, no rate part.
        assertEquals(
            listOf("2 edited (wasn’t flagged)"),
            correctionCountParts(CorrectionEventCounters(0, 0, 2)),
        )
    }

    @Test
    fun correctionParts_roundsPercentHalfUp() {
        // 1/6 = 16.66… -> 17; 1/8 = 12.5 -> 13 (JS Math.round).
        assertEquals(
            listOf("5 approved as-is", "1 fixed", "17% needed a fix"),
            correctionCountParts(CorrectionEventCounters(5, 1, 0)),
        )
        assertEquals(
            "13% needed a fix",
            correctionCountParts(CorrectionEventCounters(7, 1, 0)).last(),
        )
    }

    // ---- sections / caps ----

    private fun reviewItems(count: Int): List<ReviewInboxItem> =
        (1..count).map { item("review:$it", ReviewInboxSource.REVIEW) }

    @Test
    fun sections_keepJsOrderAndOmitEmpty() {
        val sections = reviewSections(
            listOf(
                item("unparsed:1", ReviewInboxSource.UNPARSED),
                item("review:2", ReviewInboxSource.REVIEW),
                item("balance:3", ReviewInboxSource.BALANCE),
            ),
        )
        assertEquals(
            listOf(ReviewInboxSource.BALANCE, ReviewInboxSource.REVIEW, ReviewInboxSource.UNPARSED),
            sections.map { it.source },
        )
        assertEquals(emptyList<ReviewSection>(), reviewSections(emptyList()))
    }

    @Test
    fun sections_capAtFiftyAndExposeFooter() {
        val capped = reviewSections(reviewItems(51)).single()
        assertEquals(51, capped.total)
        assertEquals(MAX_VISIBLE_ROWS_PER_SECTION, capped.visibleRows.size)
        assertTrue(capped.capped)
        assertEquals("Showing 50 of 51 in this group", sectionFooterText(capped))

        val exact = reviewSections(reviewItems(50)).single()
        assertEquals(50, exact.visibleRows.size)
        assertFalse(exact.capped)
        assertNull(sectionFooterText(exact))
    }

    // ---- balance gap cards / dismissals ----

    @Test
    fun gapCards_filterDismissedAndKeepTheRest() {
        val keep = BalanceGap("Bank|1", fromMs = 1_000L, toMs = 2_000L, deltaPaise = -300L, anchorCount = 2)
        val dismissed = BalanceGap("Bank|1", fromMs = 3_000L, toMs = 4_000L, deltaPaise = -300L, anchorCount = 3)
        val noKey = BalanceGap("", fromMs = 5_000L, toMs = 6_000L, deltaPaise = 500L, anchorCount = 2)
        val dismissKey = io.kharcha.logic.BalanceGaps.balanceGapDismissalKey(dismissed)!!
        val cards = balanceGapCards(listOf(keep, dismissed, noKey), mapOf(dismissKey to 1L))
        assertEquals(1, cards.size)
        assertEquals("Bank|1", cards.single().key)
        assertEquals(2, cards.single().anchorCount)
    }

    @Test
    fun gapCardHeadlineAndMeta() {
        val card = BalanceGapCard("k", "Bank|1", fromMs = 0L, toMs = 60_000L, deltaPaise = -300L, anchorCount = 2)
        assertEquals("₹3 missing — likely a ≤₹500 no-SMS txn", balanceGapHeadline(card, stealth = false))
        assertEquals("₹3 unmatched — likely a ≤₹500 no-SMS txn", balanceGapHeadline(card.copy(deltaPaise = 300L), false))
        assertEquals("•••• missing — likely a ≤₹500 no-SMS txn", balanceGapHeadline(card, stealth = true))
        assertEquals(
            "Same difference at 2 balance reports · 2m ago – 1m ago",
            balanceGapMeta(card, nowMs = 120_000L, zoneId = ZoneId.of("UTC")),
        )
    }

    @Test
    fun dismissInsight_capsRecordAtTwoHundredNewestKept() {
        val existing = (1..200).associate { "k$it" to it.toLong() }
        val next = dismissInsight(existing, "newest", 1_000_000L)
        assertEquals(200, next.size)
        assertEquals(1_000_000L, next["newest"])
        assertFalse(next.containsKey("k1"))
    }

    @Test
    fun dismissals_encodeDecodeRoundTripWithDelimiters() {
        val record = mapOf("a;b=c%d" to 123L, "plain" to 0L)
        assertEquals(record, decodeInsightDismissals(encodeInsightDismissals(record)))
        assertEquals(emptyMap<String, Long>(), decodeInsightDismissals(null))
    }

    @Test
    fun decode_sanitizesCorruptEntries() {
        val decoded = decodeInsightDismissals("bad=nope;=5;k=7;\u0001ctrl=9")
        assertEquals(mapOf("k" to 7L), decoded)
    }

    // ---- row presentation ----

    @Test
    fun reasonLabels_knownCodesOnly() {
        assertEquals("Couldn’t confirm the amount", reviewReasonLabel("uncorroborated"))
        assertEquals("Merchant name was unclear", reviewReasonLabel("fallback_merchant"))
        assertEquals("Amount needed a second look", reviewReasonLabel("contextual_amount"))
        assertEquals("", reviewReasonLabel("some_future_code"))
        assertEquals("", reviewReasonLabel(null))
    }

    @Test
    fun rowDetail_balanceShowsExpectedAndRecorded() {
        val row = item("balance:1", ReviewInboxSource.BALANCE, expectedPaise = 1_000L, reportedPaise = 900L)
        assertEquals("Expected ₹10 · Recorded ₹9", reviewRowDetail(row, stealth = false))
        assertEquals("Expected •••• · Recorded ••••", reviewRowDetail(row, stealth = true))
    }

    @Test
    fun rowDetail_reviewJoinsCategoryAmountAndReason() {
        val row = item(
            "review:2", ReviewInboxSource.REVIEW,
            amountPaise = 500L, category = "Food", reviewReason = "uncorroborated",
        )
        assertEquals("Food · ₹5 · Couldn’t confirm the amount", reviewRowDetail(row, stealth = false))
        assertNull(reviewRowDetail(item("unparsed:3", ReviewInboxSource.UNPARSED), stealth = false))
    }

    @Test
    fun rowLabel_includesSourceReasonAmountAndRelativeTime() {
        val now = 10 * 60_000L
        val row = item(
            "review:2", ReviewInboxSource.REVIEW,
            amountPaise = 500L, timestampMs = now - 5 * 60_000L, title = "Cafe",
        )
        assertEquals(
            "Cafe, Not sure, ₹5, 5m ago",
            reviewRowLabel(row, nowMs = now, stealth = false, zoneId = ZoneId.of("UTC")),
        )
        assertEquals(
            "Cafe, Not sure, amount hidden, 5m ago",
            reviewRowLabel(row, nowMs = now, stealth = true, zoneId = ZoneId.of("UTC")),
        )
    }

    @Test
    fun rowLabel_balanceWithoutAmountFallsBackToExpected() {
        val now = 0L
        val row = item(
            "balance:1", ReviewInboxSource.BALANCE,
            expectedPaise = 1_000L, timestampMs = now, title = "HDFC",
        )
        assertEquals(
            "HDFC, Balance doesn’t match, expected ₹10, Just now",
            reviewRowLabel(row, nowMs = now, stealth = false, zoneId = ZoneId.of("UTC")),
        )
    }
}
