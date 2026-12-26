package io.kharcha.nativeapp.ui

import io.kharcha.data.CorrectionEventCounters
import io.kharcha.data.correctionFixRate
import io.kharcha.data.isInsightDismissed
import io.kharcha.data.sanitizeInsightDismissals
import io.kharcha.logic.BalanceGap
import io.kharcha.logic.BalanceGaps
import io.kharcha.logic.Money
import io.kharcha.logic.ReviewInboxItem
import io.kharcha.logic.ReviewInboxSource
import java.time.ZoneId

/**
 * Pure presentation helpers for the unified Review inbox (JS
 * `app/review-inbox.tsx` + `src/utils/storeHelpers.ts`). No Compose types here
 * so every rule is unit-testable on the JVM.
 *
 * Shared helpers live in this package and are reused, not re-ported:
 * [relativeTime] (`UnrecognizedScreenState.kt`), [REVIEW_STEALTH_MASK]
 * (`ReviewsScreenState.kt`), and [correctionFixRate] (data/SettingsSanitizers.kt,
 * the faithful port of `storeHelpers.ts:332`).
 */

/** JS review-inbox cap: rows mounted per section before the footer. */
const val MAX_VISIBLE_ROWS_PER_SECTION: Int = 50

/** DataStore key holding the encoded `insightDismissals` record (JS settings field). */
const val INSIGHT_DISMISSALS_SETTINGS_KEY: String = "insights.dismissals.v1"

/** One section of the unified inbox, in JS order. */
data class ReviewSectionSpec(
    val source: ReviewInboxSource,
    val title: String,
    val reason: String,
)

val REVIEW_SECTIONS: List<ReviewSectionSpec> = listOf(
    ReviewSectionSpec(ReviewInboxSource.BALANCE, "Balance mismatch", "Balance doesn’t match"),
    ReviewSectionSpec(ReviewInboxSource.REVIEW, "Needs a look", "Not sure"),
    ReviewSectionSpec(ReviewInboxSource.UNPARSED, "Unrecognized messages", "Message not recognized"),
)

/** Plain-words labels for the parser's machine review-reason codes; unknown codes get NO label. */
fun reviewReasonLabel(code: String?): String = when (code) {
    "uncorroborated" -> "Couldn’t confirm the amount"
    "fallback_merchant" -> "Merchant name was unclear"
    "contextual_amount" -> "Amount needed a second look"
    else -> ""
}

fun reasonForSource(source: ReviewInboxSource): String = when (source) {
    ReviewInboxSource.BALANCE -> "Balance doesn’t match"
    ReviewInboxSource.REVIEW -> "Not sure"
    ReviewInboxSource.UNPARSED -> "Message not recognized"
}

data class ReviewSectionCounts(
    val balance: Int = 0,
    val review: Int = 0,
    val unparsed: Int = 0,
) {
    val total: Int get() = balance + review + unparsed
}

fun reviewSectionCounts(items: List<ReviewInboxItem>): ReviewSectionCounts {
    var balance = 0
    var review = 0
    var unparsed = 0
    for (item in items) {
        when (item.source) {
            ReviewInboxSource.BALANCE -> balance++
            ReviewInboxSource.REVIEW -> review++
            ReviewInboxSource.UNPARSED -> unparsed++
        }
    }
    return ReviewSectionCounts(balance, review, unparsed)
}

/** JS queue parts: singular "1 balance check", plural otherwise; empty parts omitted. */
fun queueCountParts(counts: ReviewSectionCounts): List<String> = buildList {
    if (counts.balance > 0) {
        add("${counts.balance} balance ${if (counts.balance == 1) "check" else "checks"}")
    }
    if (counts.review > 0) {
        add("${counts.review} ${if (counts.review == 1) "needs" else "need"} a look")
    }
    if (counts.unparsed > 0) add("${counts.unparsed} unrecognized")
}

/** JS `Math.round` for a rate in [0, 1]: half toward +Infinity. */
internal fun roundRatePercent(rate: Double): Long = kotlin.math.floor(rate * 100.0 + 0.5).toLong()

/**
 * JS correction parts (storeHelpers.ts:332): zero counters are hidden and the
 * fix-rate readout only appears once >= 5 reviewed saves exist.
 */
fun correctionCountParts(counters: CorrectionEventCounters): List<String> {
    val fixRate = correctionFixRate(counters)
    return buildList {
        if (counters.approveAsIs > 0) add("${counters.approveAsIs} approved as-is")
        if (counters.fixFields > 0) add("${counters.fixFields} fixed")
        if (counters.editNeverReviewed > 0) add("${counters.editNeverReviewed} edited (wasn’t flagged)")
        val rate = fixRate.rate
        if (rate != null && fixRate.reviewedEvents >= 5) add("${roundRatePercent(rate)}% needed a fix")
    }
}

/** Full JS count line: "<n> to review[: queue parts] · <correction parts>". */
fun reviewCountLine(
    total: Int,
    counts: ReviewSectionCounts,
    counters: CorrectionEventCounters?,
): String {
    val queue = queueCountParts(counts)
    val corrections = counters?.let { correctionCountParts(it) }.orEmpty()
    return buildString {
        append("$total to review")
        if (queue.isNotEmpty()) append(": ").append(queue.joinToString(" · "))
        if (corrections.isNotEmpty()) append(" · ").append(corrections.joinToString(" · "))
    }
}

/** One section's rows plus the capped slice actually mounted. */
data class ReviewSection(
    val source: ReviewInboxSource,
    val title: String,
    val reason: String,
    val rows: List<ReviewInboxItem>,
    val visibleRows: List<ReviewInboxItem>,
) {
    val total: Int get() = rows.size
    val capped: Boolean get() = rows.size > visibleRows.size
}

/** JS `SECTIONS.map(...)`: empty sections are omitted, order is balance/review/unparsed. */
fun reviewSections(
    items: List<ReviewInboxItem>,
    maxVisible: Int = MAX_VISIBLE_ROWS_PER_SECTION,
): List<ReviewSection> {
    val cap = maxVisible.coerceAtLeast(0)
    return REVIEW_SECTIONS.mapNotNull { spec ->
        val rows = items.filter { it.source == spec.source }
        if (rows.isEmpty()) {
            null
        } else {
            ReviewSection(
                source = spec.source,
                title = spec.title,
                reason = spec.reason,
                rows = rows,
                visibleRows = rows.take(cap),
            )
        }
    }
}

fun sectionFooterText(section: ReviewSection): String? =
    if (section.capped) "Showing ${section.visibleRows.size} of ${section.total} in this group" else null

/** A dismissible balance-gap card (JS `balanceGaps.map`). */
data class BalanceGapCard(
    val dismissalKey: String,
    val key: String,
    val fromMs: Long,
    val toMs: Long,
    val deltaPaise: Long,
    val anchorCount: Int,
)

/**
 * JS filter: a gap shows only when its dismissal key is non-null and not yet
 * dismissed. Gaps stay flag-only; nothing is ever booked from them.
 */
fun balanceGapCards(gaps: List<BalanceGap>, dismissals: Map<String, Long>): List<BalanceGapCard> =
    gaps.mapNotNull { gap ->
        val dismissalKey = BalanceGaps.balanceGapDismissalKey(gap) ?: return@mapNotNull null
        if (isInsightDismissed(dismissals, dismissalKey)) return@mapNotNull null
        BalanceGapCard(
            dismissalKey = dismissalKey,
            key = gap.key,
            fromMs = gap.fromMs,
            toMs = gap.toMs,
            deltaPaise = gap.deltaPaise,
            anchorCount = gap.anchorCount,
        )
    }

fun balanceGapHeadline(card: BalanceGapCard, stealth: Boolean): String {
    val amountText = if (stealth) {
        REVIEW_STEALTH_MASK
    } else {
        Money.formatPaise(kotlin.math.abs(card.deltaPaise))
    }
    return if (card.deltaPaise < 0) {
        "$amountText missing — likely a ≤₹500 no-SMS txn"
    } else {
        "$amountText unmatched — likely a ≤₹500 no-SMS txn"
    }
}

fun balanceGapMeta(
    card: BalanceGapCard,
    nowMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
): String = "Same difference at ${card.anchorCount} balance reports · " +
    "${relativeTime(card.fromMs, nowMs, zoneId)} – ${relativeTime(card.toMs, nowMs, zoneId)}"

// ---- Row presentation ----

fun reviewMoneyText(paise: Long?, stealth: Boolean): String? = when {
    paise == null -> null
    stealth -> REVIEW_STEALTH_MASK
    else -> Money.formatPaise(paise)
}

fun reviewSignedMoneyText(item: ReviewInboxItem, stealth: Boolean): String? {
    val amount = item.amountPaise ?: return null
    return if (stealth) REVIEW_STEALTH_MASK else Money.formatPaise(amount, item.isIncome == true)
}

fun reviewRowDetail(item: ReviewInboxItem, stealth: Boolean): String? = when (item.source) {
    ReviewInboxSource.BALANCE -> {
        val expected = reviewMoneyText(item.expectedPaise, stealth)
        val reported = reviewMoneyText(item.reportedPaise, stealth)
        if (expected != null && reported != null) "Expected $expected · Recorded $reported" else null
    }
    ReviewInboxSource.REVIEW -> {
        val reason = reviewReasonLabel(item.reviewReason).ifEmpty { null }
        val parts = listOfNotNull(item.category, reviewSignedMoneyText(item, stealth), reason)
        parts.joinToString(" · ").ifEmpty { null }
    }
    ReviewInboxSource.UNPARSED -> null
}

fun reviewRowLabel(
    item: ReviewInboxItem,
    nowMs: Long,
    stealth: Boolean,
    zoneId: ZoneId = ZoneId.systemDefault(),
): String {
    val amount = item.amountPaise
    val expected = item.expectedPaise
    val amountLabel = when {
        amount != null ->
            if (stealth) "amount hidden" else Money.formatPaise(amount, item.isIncome == true)
        item.source == ReviewInboxSource.BALANCE && !stealth && expected != null ->
            "expected ${Money.formatPaise(expected)}"
        else -> ""
    }
    return listOf(
        item.title,
        reasonForSource(item.source),
        amountLabel,
        relativeTime(item.timestampMs, nowMs, zoneId),
    ).filter { it.isNotEmpty() }.joinToString(", ")
}

// ---- Insight dismissals encoding (DataStore string <-> sanitized record) ----

/** JS dismissInsight: stamp now, re-sanitize (200-entry newest-kept cap). */
fun dismissInsight(
    dismissals: Map<String, Long>,
    key: String,
    nowMs: Long,
): Map<String, Long> = sanitizeInsightDismissals(dismissals + (key to nowMs))

private fun escapeDismissalKey(key: String): String =
    key.replace("%", "%25").replace(";", "%3B").replace("=", "%3D")

private fun unescapeDismissalKey(key: String): String =
    key.replace("%3D", "=").replace("%3B", ";").replace("%25", "%")

/** Deterministic, delimiter-safe encoding of the dismissal record for DataStore. */
fun encodeInsightDismissals(dismissals: Map<String, Long>): String =
    sanitizeInsightDismissals(dismissals).entries.joinToString(";") { (key, value) ->
        "${escapeDismissalKey(key)}=$value"
    }

/** Decode then re-sanitize, so corrupt persisted text falls back to a clean record. */
fun decodeInsightDismissals(raw: String?): Map<String, Long> {
    if (raw.isNullOrEmpty()) return emptyMap()
    val parsed = LinkedHashMap<String, Long>()
    for (part in raw.split(";")) {
        if (part.isEmpty()) continue
        val separator = part.indexOf('=')
        if (separator <= 0) continue
        val key = unescapeDismissalKey(part.substring(0, separator))
        val value = part.substring(separator + 1).toLongOrNull() ?: continue
        parsed[key] = value
    }
    return sanitizeInsightDismissals(parsed)
}
