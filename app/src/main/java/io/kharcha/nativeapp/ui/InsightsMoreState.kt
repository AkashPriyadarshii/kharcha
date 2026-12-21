package io.kharcha.nativeapp.ui

import io.kharcha.logic.AccountBalance
import io.kharcha.logic.BalanceTxLike
import io.kharcha.logic.BillCadence
import io.kharcha.logic.CardBillRow
import io.kharcha.logic.MerchantCategory
import io.kharcha.logic.PaydayCommitmentLike
import io.kharcha.logic.PaydayProjection
import io.kharcha.logic.PaydayTimeline
import io.kharcha.logic.PaydayTimelineBillLike
import io.kharcha.logic.PaydayTimelineEvent
import io.kharcha.logic.PaydayTimelineInput
import io.kharcha.logic.PaydayTimelineKind
import io.kharcha.logic.PriceChange
import io.kharcha.logic.PriceChangeTxLike
import io.kharcha.logic.RecurringLike
import io.kharcha.logic.Rhythm
import io.kharcha.logic.RhythmTrend
import io.kharcha.logic.RhythmTx
import io.kharcha.logic.SpendingRhythm
import io.kharcha.logic.TrackedBill
import io.kharcha.logic.computeRecurringCommitments
import io.kharcha.logic.detectPriceChanges
import io.kharcha.logic.projectMonthEndBalance
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Pure helpers for the third Insights parity slice, ported from
 * `app/(tabs)/insights.tsx` plus `src/components/{PaydayCard,
 * SpendingHeatmap}.tsx`. No Compose imports, so every rule is
 * JVM-unit-testable.
 *
 * The slice reuses the already-ported logic objects: [PaydayProjection] for
 * the month-end figure, [PaydayTimeline] for dated bill occurrences,
 * [RecurringCommitments] for the recurring header/rows, [Rhythm] for the
 * 30-day heatmap cells and [PriceChange] detection for the "recent charges
 * changed" warning.
 */

/** Settings keys owned by this slice (there is no native notification scheduler yet). */
const val RECURRING_DISMISSALS_SETTINGS_KEY: String = "insights.dismissedRecurring.v1"
const val BILL_REMINDERS_SETTINGS_KEY: String = "notifications.billReminders"

const val PAYDAY_TIMELINE_PREVIEW_COUNT: Int = 6

private const val DAY_MS = 86_400_000L
private const val THREE_DAYS_MS = 3 * DAY_MS
private const val PAYDAY_HORIZON_DAYS = 45L
private const val SEP = '\u001F'

private val SHORT_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

/** Weekday labels in the heatmap's row order (Monday first, matching the JS rhythm keys). */
val HEATMAP_WEEKDAY_LABELS: List<String> = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

/** Intensity levels the legend renders, `Less` to `More`. */
val HEATMAP_LEVELS: List<Int> = listOf(0, 1, 2, 3, 4)

// ---- Recurring detection shape ----

/**
 * One detected recurring subscription, the native analogue of the JS
 * `RecurringSubscription` slice. [cadence] stays the shared enum so every
 * formatter and schedule helper reads the same wire value.
 */
data class InsightsRecurring(
    val merchant: String,
    val amountPaise: Long,
    val cadence: BillCadence,
    val occurrences: Long,
    val lastTimestampMs: Long,
    val nextExpectedMs: Long,
)

/** Current dismissal key, matching the JS `${merchant}-${cadence}` format. */
fun recurringDismissKey(sub: InsightsRecurring): String = "${sub.merchant}-${sub.cadence.wire}"

/** Pre-upgrade dismissal key; both formats must keep hiding a subscription. */
fun legacyRecurringDismissKey(sub: InsightsRecurring): String =
    "${sub.merchant}-${sub.amountPaise}-${sub.cadence.wire}"

/** JS `visibleRecurring`: drop rows hidden by either dismissal-key format. */
fun filterVisibleRecurring(
    subs: List<InsightsRecurring>,
    dismissedKeys: Set<String>,
): List<InsightsRecurring> = subs.filter { sub ->
    recurringDismissKey(sub) !in dismissedKeys && legacyRecurringDismissKey(sub) !in dismissedKeys
}

fun decodeRecurringDismissals(raw: String?): Set<String> {
    if (raw.isNullOrEmpty()) return emptySet()
    return raw.split(SEP).map { it.trim() }.filter { it.isNotEmpty() }.toSet()
}

fun encodeRecurringDismissals(keys: Set<String>): String =
    keys.sorted().joinToString(SEP.toString())

// ---- Payday ----

data class PaydayObligations(
    val commitments: List<PaydayCommitmentLike>,
    val bills: List<PaydayTimelineBillLike>,
)

private fun normalizeMerchant(merchant: String): String = MerchantCategory.normalizeMerchantKey(merchant)

/**
 * Port of the JS `paydayObligations` memo: adapt detected subscriptions and
 * active tracked bills into one obligation feed, suppressing a detected
 * subscription that duplicates a tracked bill (same normalized merchant,
 * same amount, due within three days).
 */
fun paydayObligations(
    subs: List<InsightsRecurring>,
    trackedBills: List<TrackedBill>,
): PaydayObligations {
    val fromSubs = subs.mapIndexed { idx, sub ->
        PaydayTimelineBillLike(
            id = "sub:${sub.merchant}-${sub.amountPaise}-${sub.cadence.wire}-$idx",
            merchant = sub.merchant,
            amountPaise = sub.amountPaise,
            cadence = sub.cadence,
            nextDueMs = sub.nextExpectedMs,
            lastPaidMs = sub.lastTimestampMs,
            paymentsMade = sub.occurrences.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            totalPayments = null,
            active = true,
        )
    }
    val activeBills = trackedBills.filter { it.active }
    val dedupedSubs = fromSubs.filter { sub ->
        activeBills.none { bill ->
            normalizeMerchant(bill.merchant) == normalizeMerchant(sub.merchant ?: "") &&
                bill.amountPaise == sub.amountPaise &&
                kotlin.math.abs(bill.nextDueMs - (sub.nextDueMs ?: 0L)) <= THREE_DAYS_MS
        }
    }
    val fromBills = activeBills.map { bill ->
        PaydayTimelineBillLike(
            id = bill.id,
            merchant = bill.merchant,
            amountPaise = bill.amountPaise,
            cadence = bill.cadence,
            nextDueMs = bill.nextDueMs,
            lastPaidMs = bill.lastPaidMs,
            paymentsMade = bill.paymentsMade,
            totalPayments = bill.totalPayments,
            active = bill.active,
        )
    }
    val bills = dedupedSubs + fromBills
    return PaydayObligations(
        commitments = bills.map { bill ->
            PaydayCommitmentLike(
                amountPaise = bill.amountPaise,
                cadence = bill.cadence,
                nextDueMs = bill.nextDueMs,
                lastPaidMs = bill.lastPaidMs,
                paymentsMade = bill.paymentsMade,
                totalPayments = bill.totalPayments,
            )
        },
        bills = bills,
    )
}

/**
 * JS `paydayDerivedTotalPaise`: sum every account balance re-derived strictly
 * as of [nowMs]; null when no account has an eligible snapshot (never 0).
 */
fun paydayDerivedTotal(txs: List<BalanceTxLike>, nowMs: Long): Long? {
    val balances = AccountBalance.derivedBalancesByAccount(txs, nowMs)
    var totalPaise = 0L
    var counted = 0
    for (key in balances.keys) {
        val balance = AccountBalance.deriveBalanceAsOf(txs, key, nowMs) ?: continue
        totalPaise += balance
        counted += 1
    }
    return if (counted == 0) null else totalPaise
}

data class PaydayTimelineRow(
    val dateMs: Long,
    val dateLabel: String,
    val label: String,
    /** `₹1,200 due` for bills, null for statement-only rows. */
    val amountLabel: String?,
    val kind: PaydayTimelineKind,
)

data class PaydayCardState(
    val title: String,
    val projectedLabel: String?,
    val subline: String?,
    val rows: List<PaydayTimelineRow>,
    val overflow: Int,
)

private fun shortDate(ms: Long, zoneId: ZoneId): String =
    SHORT_DATE.format(Instant.ofEpochMilli(ms).atZone(zoneId))

private fun cardLabel(bill: CardBillRow): String {
    val bank = bill.bankName?.trim().orEmpty()
        .ifEmpty { bill.sender?.trim().orEmpty() }
        .ifEmpty { "Card" }
    val digits = bill.accountMask?.filter { it in '0'..'9' }.orEmpty()
    return if (digits.isNotEmpty()) "$bank ••$digits" else bank
}

/**
 * Port of `PaydayCard`'s data half. The projection comes straight from
 * [projectMonthEndBalance]; dated bill occurrences come from
 * [PaydayTimeline]. Card bills contribute their due dates as statement-style
 * rows because this route has no card `statementDay` source (documented gap).
 *
 * Returns null only when neither a projection nor any timeline row exists,
 * exactly like the JS early return.
 */
fun buildPaydayCard(
    derivedTotalPaise: Long?,
    obligations: PaydayObligations,
    cardBills: List<CardBillRow>,
    nowMs: Long,
    stealth: Boolean,
    zoneId: ZoneId = ZoneId.systemDefault(),
): PaydayCardState? {
    val projection: PaydayProjection? = projectMonthEndBalance(
        derivedTotalPaise = derivedTotalPaise,
        commitments = obligations.commitments,
        nowMs = nowMs,
    )
    val billEvents: List<PaydayTimelineEvent> = PaydayTimeline.buildPaydayTimeline(
        PaydayTimelineInput(bills = obligations.bills, nowMs = nowMs, horizonDays = PAYDAY_HORIZON_DAYS),
    )

    val horizonEndMs = nowMs + PAYDAY_HORIZON_DAYS * DAY_MS
    val cardRows = cardBills
        .mapNotNull { bill ->
            val due = bill.dueMs ?: return@mapNotNull null
            if (due <= nowMs || due > horizonEndMs) return@mapNotNull null
            val amount = bill.totalDuePaise ?: bill.minDuePaise
            PaydayTimelineRow(
                dateMs = due,
                dateLabel = shortDate(due, zoneId),
                label = cardLabel(bill),
                amountLabel = amount?.let { "${formatInsightsMoney(it, stealth)} due" },
                kind = PaydayTimelineKind.CARD_STATEMENT,
            )
        }

    val rows = (billEvents.map { event ->
        PaydayTimelineRow(
            dateMs = event.dateMs,
            dateLabel = shortDate(event.dateMs, zoneId),
            label = event.label,
            amountLabel = event.amountPaise
                ?.takeIf { event.kind == PaydayTimelineKind.BILL }
                ?.let { "${formatInsightsMoney(it, stealth)} due" },
            kind = event.kind,
        )
    } + cardRows).sortedWith(
        compareBy<PaydayTimelineRow>(
            { it.dateMs },
            { if (it.kind == PaydayTimelineKind.BILL) 0 else 1 },
            { it.label },
        ),
    )

    if (projection == null && rows.isEmpty()) return null

    val projected = projection?.let { p ->
        val paymentLabel = if (p.occurrenceCount == 1L) "payment" else "payments"
        val estSuffix = if (p.partial) " · est." else ""
        val subline = if (p.duesPaise > 0L) {
            "after ${formatInsightsMoney(p.duesPaise, stealth)} bills due " +
                "(${p.occurrenceCount} $paymentLabel)$estSuffix"
        } else {
            "No bills due before month-end$estSuffix"
        }
        Triple(formatInsightsMoney(p.projectedPaise, stealth), subline, p)
    }

    return PaydayCardState(
        title = if (projection != null) "Month-end projection" else "Upcoming bills & statements",
        projectedLabel = projected?.first,
        subline = projected?.second,
        rows = rows.take(PAYDAY_TIMELINE_PREVIEW_COUNT),
        overflow = (rows.size - PAYDAY_TIMELINE_PREVIEW_COUNT).coerceAtLeast(0),
    )
}

// ---- 30-day rhythm heatmap ----

data class HeatmapDay(
    val dateKey: String,
    val totalPaise: Long,
    val level: Int,
)

data class HeatmapRow(
    val weekdayLabel: String,
    val cells: List<HeatmapDay?>,
)

data class HeatmapCard(
    val title: String,
    val trend: RhythmTrend,
    val trendLabel: String,
    val rows: List<HeatmapRow>,
    val weekCount: Int,
    val footerLabel: String = "30d ago → Today",
)

private fun heatmapTrendLabel(rhythm: SpendingRhythm): String = when (rhythm.trend) {
    RhythmTrend.UP -> "↑ ${kotlin.math.abs(rhythm.deltaPct)}% 7d vs prior 7d"
    RhythmTrend.DOWN -> "↓ ${kotlin.math.abs(rhythm.deltaPct)}% 7d vs prior 7d"
    RhythmTrend.STABLE -> "• stable 7d vs prior 7d"
}

/**
 * Port of `SpendingHeatmap`'s data half: the JS 30-day cell strip is laid out
 * as calendar weeks (columns) by weekday (rows) so the native card can show
 * weekday labels. Intensity levels still come from [Rhythm.intensityToLevel].
 */
fun buildHeatmapCard(rhythm: SpendingRhythm): HeatmapCard {
    val dated = rhythm.cells.mapNotNull { cell ->
        val date = try {
            LocalDate.parse(cell.dateKey)
        } catch (_: RuntimeException) {
            null
        } ?: return@mapNotNull null
        val day = HeatmapDay(
            dateKey = cell.dateKey,
            totalPaise = cell.totalPaise,
            level = Rhythm.intensityToLevel(cell.intensity),
        )
        Triple(date, day, cell)
    }

    val firstMonday: LocalDate? = dated.firstOrNull()?.let { (date, _, _) ->
        date.minusDays((date.dayOfWeek.value - 1).toLong())
    }
    val weekCount = if (firstMonday == null) {
        0
    } else {
        dated.maxOf { (date, _, _) ->
            val monday = date.minusDays((date.dayOfWeek.value - 1).toLong())
            ((monday.toEpochDay() - firstMonday.toEpochDay()) / 7L).toInt()
        } + 1
    }

    val rows = HEATMAP_WEEKDAY_LABELS.mapIndexed { weekdayIndex, label ->
        val cells = MutableList<HeatmapDay?>(weekCount) { null }
        if (firstMonday != null) {
            for ((date, day, _) in dated) {
                if (date.dayOfWeek.value - 1 != weekdayIndex) continue
                val monday = date.minusDays((date.dayOfWeek.value - 1).toLong())
                val week = ((monday.toEpochDay() - firstMonday.toEpochDay()) / 7L).toInt()
                if (week in 0 until weekCount) cells[week] = day
            }
        }
        HeatmapRow(weekdayLabel = label, cells = cells)
    }

    return HeatmapCard(
        title = "30-Day Rhythm",
        trend = rhythm.trend,
        trendLabel = heatmapTrendLabel(rhythm),
        rows = rows,
        weekCount = weekCount,
    )
}

/** Convenience wiring: raw transactions in, heatmap model out. */
fun buildHeatmapCard(txs: List<RhythmTx>, nowMs: Long): HeatmapCard =
    buildHeatmapCard(Rhythm.computeSpendingRhythm(txs, days = 30L, nowMs = nowMs))

// ---- Recurring section ----

data class RecurringRow(
    val key: String,
    val dismissKey: String,
    val merchant: String,
    val detail: String,
    val amountLabel: String,
    val priceChangeLabel: String?,
)

data class RecurringSection(
    val countLabel: String,
    val rows: List<RecurringRow>,
)

/**
 * Port of the JS `Recurring` header plus the `renderItem` subscription rows:
 * count and monthly equivalent from [computeRecurringCommitments], cadence,
 * charge count and next date per row, and the price-change warning from
 * [detectPriceChanges] over recent merchant charges.
 */
fun buildRecurringSection(
    subs: List<InsightsRecurring>,
    nowMs: Long,
    txs: List<PriceChangeTxLike>,
    dismissedKeys: Set<String>,
    stealth: Boolean,
    zoneId: ZoneId = ZoneId.systemDefault(),
): RecurringSection {
    val visible = filterVisibleRecurring(subs, dismissedKeys)
    val commitments = computeRecurringCommitments(
        visible.map { RecurringLike(it.merchant, it.amountPaise, it.cadence.wire, it.nextExpectedMs) },
        nowMs,
    )
    val priceFlags = detectPriceChanges(txs, visible.map { it.merchant }, nowMs)
        .associateBy { it.merchant.trim().lowercase(Locale.ROOT) }

    val countLabel = buildString {
        append("${visible.size} active")
        if (commitments.monthlyEquivalentPaise > 0L) {
            append(" · ")
            append(formatInsightsMoney(commitments.monthlyEquivalentPaise, stealth))
            append("/mo")
        }
    }

    val rows = visible.map { sub ->
        val flag: PriceChange? = priceFlags[sub.merchant.trim().lowercase(Locale.ROOT)]
        RecurringRow(
            key = "${sub.merchant}-${sub.amountPaise}-${sub.cadence.wire}",
            dismissKey = recurringDismissKey(sub),
            merchant = sub.merchant,
            detail = "${sub.cadence.wire} · ${sub.occurrences} charges · " +
                "Next ${shortDate(sub.nextExpectedMs, zoneId)}",
            amountLabel = formatInsightsMoney(sub.amountPaise, stealth),
            priceChangeLabel = flag?.let {
                if (stealth) {
                    "Recent charges changed $INSIGHTS_STEALTH_MASK → $INSIGHTS_STEALTH_MASK"
                } else {
                    "Recent charges changed " +
                        "${formatInsightsMoney(it.previousPaise, false)} → " +
                        formatInsightsMoney(it.latestPaise, false)
                }
            },
        )
    }

    return RecurringSection(countLabel = countLabel, rows = rows)
}

// ---- Reminders toggle ----

/** JS Reminders row copy; [denied] only matters when opt-in is off. */
fun billReminderStatusLabel(optIn: Boolean, denied: Boolean): String = when {
    optIn -> "On — bills and card dues"
    denied -> "Reminders off — due dates still shown in app"
    else -> "Off — due dates still shown in app"
}
