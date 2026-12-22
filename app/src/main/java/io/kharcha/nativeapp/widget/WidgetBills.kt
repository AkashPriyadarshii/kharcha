package io.kharcha.nativeapp.widget

import io.kharcha.logic.BillSchedule
import io.kharcha.logic.TrackedBill
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Pure state for the next-bills widget.
 *
 * No Android imports: JVM-testable (see WidgetVariantsTest). [WidgetPass] feeds
 * it PlanStore's tracked bills; [WidgetViews] only pushes the resulting strings.
 */

const val NEXT_BILLS_WIDGET_LIMIT: Int = 3

/** One tracked bill flattened to what the widget renders. */
data class WidgetBill(
    val id: String,
    val merchant: String,
    val amountPaise: Long,
    val dueMs: Long,
    val dueLabel: String,
)

private val SHORT_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

private fun localDateOrNull(ms: Long, zoneId: ZoneId): LocalDate? = try {
    Instant.ofEpochMilli(ms).atZone(zoneId).toLocalDate()
} catch (_: RuntimeException) {
    null
}

/** Trimmed merchant, never blank (a widget row with no label is unreadable). */
fun billDisplayName(bill: TrackedBill): String = bill.merchant.trim().ifEmpty { "Bill" }

/**
 * Short due label relative to [nowMs]: "Today", "Tomorrow", "in N days" under a
 * week, "Overdue" once the day passed, else the calendar date ("11 Jan").
 * Calendar days, not elapsed hours: a bill due at 23:00 is "Today" all day.
 */
fun billDueLabel(dueMs: Long, nowMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String {
    val due = localDateOrNull(dueMs, zoneId) ?: return ""
    val today = localDateOrNull(nowMs, zoneId) ?: return ""
    val days = ChronoUnit.DAYS.between(today, due)
    return when {
        days < 0L -> "Overdue"
        days == 0L -> "Today"
        days == 1L -> "Tomorrow"
        days < 7L -> "in $days days"
        else -> due.format(SHORT_DATE)
    }
}

/**
 * The next [limit] bills worth showing: active, not finished, with a real
 * next-due instant, deduplicated by id and sorted by due date (id breaks ties
 * so the order is deterministic). Overdue bills sort first and stay visible -
 * hiding them would make the widget lie about what is owed.
 */
fun nextBills(
    bills: List<TrackedBill>,
    nowMs: Long,
    limit: Int = NEXT_BILLS_WIDGET_LIMIT,
    zoneId: ZoneId = ZoneId.systemDefault(),
): List<WidgetBill> = bills.asSequence()
    .filter { it.active && it.nextDueMs > 0L && !BillSchedule.isBillEnded(it) }
    .sortedWith(compareBy({ it.nextDueMs }, { it.id }))
    .distinctBy { it.id }
    .take(limit.coerceAtLeast(0))
    .map {
        WidgetBill(
            id = it.id,
            merchant = billDisplayName(it),
            amountPaise = it.amountPaise,
            dueMs = it.nextDueMs,
            dueLabel = billDueLabel(it.nextDueMs, nowMs, zoneId),
        )
    }
    .toList()
