package io.kharcha.nativeapp.ui

import io.kharcha.engine.InboxItem
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Pure helpers for the unrecognized-messages screen: status grouping,
 * snippet truncation, relative time and per-row action availability.
 * No Compose imports so every rule here is JVM-unit-testable.
 */

/** Single fetch of the newest inbox rows; the native queue caps at 200. */
const val UNRECOGNIZED_FETCH_LIMIT = 200

/** The JS screen's status chips (Waiting / Taught / Dismissed). */
enum class InboxFilter(val status: String, val label: String) {
    WAITING("pending", "Waiting"),
    TAUGHT("taught", "Taught"),
    DISMISSED("dismissed", "Dismissed"),
}

/** Count per known status; every [InboxFilter] is present, zero included. */
fun inboxCounts(items: List<InboxItem>): Map<InboxFilter, Int> {
    val counts = InboxFilter.entries.associateWith { 0 }.toMutableMap()
    for (item in items) {
        val filter = InboxFilter.entries.firstOrNull { it.status == item.status } ?: continue
        counts[filter] = counts.getValue(filter) + 1
    }
    return counts
}

/** Rows for one chip, order preserved (the seam already returns newest first). */
fun filterInbox(items: List<InboxItem>, filter: InboxFilter): List<InboxItem> =
    items.filter { it.status == filter.status }

/** Plain-words label for a stored status; unknown values are shown as-is, never hidden. */
fun statusLabel(status: String): String =
    InboxFilter.entries.firstOrNull { it.status == status }?.label ?: status

fun senderLabel(sender: String): String = sender.trim().ifEmpty { "Unknown sender" }

/**
 * One-line body preview: whitespace collapsed, then cut to [maxChars] with an
 * ellipsis. Short bodies are returned unchanged (only whitespace-normalized).
 */
fun inboxSnippet(body: String, maxChars: Int = 160): String {
    if (maxChars <= 0) return ""
    val collapsed = body.replace(Regex("\\s+"), " ").trim()
    if (collapsed.length <= maxChars) return collapsed
    return collapsed.take(maxChars - 1).trimEnd() + "…"
}

private val ShortDate: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

/** JS parity buckets: just now / Nm / Nh / Yesterday / short date. */
fun relativeTime(
    receivedMs: Long,
    nowMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
): String {
    val diffMs = nowMs - receivedMs
    if (diffMs < 60_000L) return "Just now"
    val mins = diffMs / 60_000L
    if (mins < 60) return "${mins}m ago"
    val hrs = diffMs / 3_600_000L
    if (hrs < 24) return "${hrs}h ago"
    val days = diffMs / 86_400_000L
    if (days == 1L) return "Yesterday"
    return ShortDate.format(Instant.ofEpochMilli(receivedMs).atZone(zoneId))
}

/** Which row actions are honest for a status, disabled while any write runs. */
data class InboxActionAvailability(
    val canMarkOutcome: Boolean,
    val canDismiss: Boolean,
    val canReopen: Boolean,
) {
    val hasAny: Boolean get() = canMarkOutcome || canDismiss || canReopen

    companion object {
        val None = InboxActionAvailability(canMarkOutcome = false, canDismiss = false, canReopen = false)
    }
}

fun inboxActionAvailability(status: String, busy: Boolean): InboxActionAvailability {
    if (busy) return InboxActionAvailability.None
    return when (status) {
        "pending" -> InboxActionAvailability(canMarkOutcome = true, canDismiss = true, canReopen = false)
        "taught", "dismissed" -> InboxActionAvailability(canMarkOutcome = false, canDismiss = false, canReopen = true)
        else -> InboxActionAvailability.None
    }
}
