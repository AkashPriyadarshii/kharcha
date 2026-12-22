package io.kharcha.nativeapp.ui

import io.kharcha.logic.BillCadence
import io.kharcha.logic.PriceChange
import io.kharcha.logic.PriceChangeTxLike
import io.kharcha.logic.RecurringLike
import io.kharcha.logic.computeRecurringCommitments
import io.kharcha.logic.detectPriceChanges
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Pure helpers for the recurring-transactions management screen. Detection and
 * dismissal stay in the ported logic and the shared Insights helpers
 * ([filterVisibleRecurring], [recurringDismissKey], [legacyRecurringDismissKey],
 * [detectPriceChanges], [computeRecurringCommitments]); this file only groups,
 * sorts and labels the result, so every rule is JVM-unit-testable.
 */

private val RECURRING_SHORT_DATE: DateTimeFormatter =
    DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

/** Stable row identity: the same series survives a re-detection with a new average. */
fun recurringSeriesKey(sub: InsightsRecurring): String =
    "${sub.merchant}-${sub.cadence.wire}"

/** One detected series as the management screen renders it. */
data class RecurringSeriesItem(
    val key: String,
    val dismissKey: String,
    val merchant: String,
    val cadence: BillCadence,
    /** Detected average charge, in paise; formatted by MoneyText in the UI. */
    val amountPaise: Long,
    val occurrences: Long,
    val nextExpectedMs: Long,
    val nextDueLabel: String,
    val priceChange: PriceChange?,
    /** The detected series this row came from, for dismiss/restore callbacks. */
    val source: InsightsRecurring,
)

/** Active and dismissed series, plus the monthly equivalent of the active ones. */
data class RecurringGroups(
    val active: List<RecurringSeriesItem> = emptyList(),
    val dismissed: List<RecurringSeriesItem> = emptyList(),
    val monthlyEquivalentPaise: Long = 0L,
)

/** Soonest expected date first, unknown dates last, then merchant and cadence. */
private val RECURRING_ORDER: Comparator<RecurringSeriesItem> = compareBy(
    { if (it.nextExpectedMs > 0L) it.nextExpectedMs else Long.MAX_VALUE },
    { it.merchant.lowercase(Locale.ROOT) },
    { it.cadence.wire },
)

/**
 * Split detected series into active and dismissed groups using the exact
 * dismissal rule of [filterVisibleRecurring] (current and legacy key formats),
 * attach price changes from [detectPriceChanges] and total the active monthly
 * equivalent through [computeRecurringCommitments].
 */
fun buildRecurringGroups(
    subs: List<InsightsRecurring>,
    nowMs: Long,
    txs: List<PriceChangeTxLike>,
    dismissedKeys: Set<String>,
    zoneId: ZoneId = ZoneId.systemDefault(),
): RecurringGroups {
    val activeSubs = filterVisibleRecurring(subs, dismissedKeys)
    val activeSet = activeSubs.toSet()
    val dismissedSubs = subs.filter { it !in activeSet }
    val priceFlags = detectPriceChanges(txs, subs.map { it.merchant }, nowMs)
        .associateBy { it.merchant.trim().lowercase(Locale.ROOT) }

    fun toItem(sub: InsightsRecurring): RecurringSeriesItem = RecurringSeriesItem(
        key = recurringSeriesKey(sub),
        dismissKey = recurringDismissKey(sub),
        merchant = sub.merchant,
        cadence = sub.cadence,
        amountPaise = sub.amountPaise,
        occurrences = sub.occurrences,
        nextExpectedMs = sub.nextExpectedMs,
        nextDueLabel = nextDateLabel(sub.nextExpectedMs, nowMs, zoneId),
        priceChange = priceFlags[sub.merchant.trim().lowercase(Locale.ROOT)],
        source = sub,
    )

    val monthlyEquivalent = computeRecurringCommitments(
        activeSubs.map { RecurringLike(it.merchant, it.amountPaise, it.cadence.wire, it.nextExpectedMs) },
        nowMs,
    ).monthlyEquivalentPaise

    return RecurringGroups(
        active = activeSubs.map(::toItem).sortedWith(RECURRING_ORDER),
        dismissed = dismissedSubs.map(::toItem).sortedWith(RECURRING_ORDER),
        monthlyEquivalentPaise = monthlyEquivalent,
    )
}

/** Human cadence label shared by the row subtitle and the tests. */
fun cadenceLabel(cadence: BillCadence): String = when (cadence) {
    BillCadence.WEEKLY -> "Weekly"
    BillCadence.MONTHLY -> "Monthly"
    BillCadence.YEARLY -> "Yearly"
}

/**
 * Next expected date relative to [nowMs]: unknown, overdue, today, tomorrow,
 * within two weeks, then the absolute short date.
 */
fun nextDateLabel(
    nextExpectedMs: Long,
    nowMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
): String {
    if (nextExpectedMs <= 0L) return "Next date unknown"
    val due = Instant.ofEpochMilli(nextExpectedMs).atZone(zoneId).toLocalDate()
    val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
    val days = ChronoUnit.DAYS.between(today, due)
    return when {
        days < 0L -> "Was due ${RECURRING_SHORT_DATE.format(due)}"
        days == 0L -> "Due today"
        days == 1L -> "Due tomorrow"
        days <= 14L -> "Due in $days days"
        else -> "Next ${RECURRING_SHORT_DATE.format(due)}"
    }
}

/** Both key formats a restore must clear (current and pre-upgrade). */
fun recurringRestoreKeys(sub: InsightsRecurring): Set<String> =
    setOf(recurringDismissKey(sub), legacyRecurringDismissKey(sub))

/** Drop every dismissal key for [sub]; the caller persists the result. */
fun withoutRecurringDismissal(keys: Set<String>, sub: InsightsRecurring): Set<String> =
    keys - recurringRestoreKeys(sub)
