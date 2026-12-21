package io.kharcha.nativeapp.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.IntentCompat
import io.kharcha.engine.CaptureHealth
import io.kharcha.engine.ScanRecord
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/**
 * Pure helpers shared by the capture-status and SMS check-up screens:
 * relative/short date labels, scan status lines, health-row mapping and
 * tracked-app filtering. No Compose imports, so every rule here is
 * JVM-unit-testable.
 *
 * Port note: the JS route `app/settings.tsx` is only a redirect shim to
 * `/profile` (the merged Profile/Settings hub). The native app has no
 * `/settings` route to shim: Profile *is* the settings hub, so there is
 * nothing to port for that file.
 *
 * [relativeTime] lives in `UnrecognizedScreenState.kt` (same package) and is
 * reused here instead of being duplicated.
 */

/** JS checkup screen's running-scan freshness window. */
const val RUNNING_WINDOW_MS = 10 * 60_000L

/**
 * `UnusedAppRestrictionsConstants` values mirrored from androidx.core.
 * -1 is the JS "unavailable" default (module absent or the future failed).
 */
const val UNUSED_RESTRICTIONS_UNAVAILABLE = -1
const val UNUSED_RESTRICTIONS_FEATURE_NOT_AVAILABLE = 1
const val UNUSED_RESTRICTIONS_DISABLED = 2
const val UNUSED_RESTRICTIONS_API_30_BACKPORT = 3
const val UNUSED_RESTRICTIONS_API_30 = 4
const val UNUSED_RESTRICTIONS_API_31 = 5

/** True when Android reports hibernation/unused-app restrictions as applicable. */
fun hibernationApplies(status: Int): Boolean =
    status in UNUSED_RESTRICTIONS_API_30_BACKPORT..UNUSED_RESTRICTIONS_API_31

private val MONTH_ABBREVIATIONS = listOf(
    "Jan", "Feb", "Mar", "Apr", "May", "Jun",
    "Jul", "Aug", "Sep", "Oct", "Nov", "Dec",
)

/** JS `Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short' })`, e.g. "5 Jan". */
fun shortDateLabel(epochMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String {
    val date = Instant.ofEpochMilli(epochMs).atZone(zoneId)
    return "${date.dayOfMonth} ${MONTH_ABBREVIATIONS[date.monthValue - 1]}"
}

/** JS `Intl.DateTimeFormat('en-IN', { day, month, hour, minute })`, e.g. "5 Jan, 3:07 pm". */
fun dateTimeLabel(epochMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String {
    val at = Instant.ofEpochMilli(epochMs).atZone(zoneId)
    val hour12 = ((at.hour + 11) % 12) + 1
    val minute = at.minute.toString().padStart(2, '0')
    val period = if (at.hour < 12) "am" else "pm"
    return "${at.dayOfMonth} ${MONTH_ABBREVIATIONS[at.monthValue - 1]}, $hour12:$minute $period"
}

/** JS `Intl.DateTimeFormat('en-IN', { day, month, year })`, e.g. "5 Jan 2026". */
fun fullDateLabel(epochMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String {
    val date = Instant.ofEpochMilli(epochMs).atZone(zoneId)
    return "${date.dayOfMonth} ${MONTH_ABBREVIATIONS[date.monthValue - 1]} ${date.year}"
}

/** JS `status.charAt(0).toUpperCase() + status.slice(1)`; unknown values are shown, never hidden. */
fun statusWord(status: String): String =
    status.replaceFirstChar { it.titlecase(Locale.ROOT) }

/**
 * One-line summary of the newest scan on the capture-status screen.
 * Mirrors the JS `lastScanLine` branches exactly.
 */
fun lastScanLine(
    record: ScanRecord?,
    nowMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
): String {
    if (record == null) return "No scan recorded yet"
    val endedMs = record.endedMs
    return when {
        record.status == "running" ->
            "Running since ${dateTimeLabel(record.startedMs, zoneId)} · ${record.saved} saved so far"
        record.status == "failed" ->
            "Failed · ${relativeTime(endedMs ?: record.startedMs, nowMs, zoneId)} · ${record.saved} saved"
        endedMs != null ->
            "Finished ${relativeTime(endedMs, nowMs, zoneId)} · ${record.saved} saved"
        else ->
            "${record.status} · ${relativeTime(record.startedMs, nowMs, zoneId)} · ${record.saved} saved"
    }
}

/** Per-history-row status line. Mirrors the JS `statusLine` branches exactly. */
fun statusLine(
    record: ScanRecord,
    nowMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
): String {
    val endedMs = record.endedMs
    return when {
        record.status == "running" -> "Running since ${dateTimeLabel(record.startedMs, zoneId)}"
        record.status == "failed" -> "Failed · ${relativeTime(endedMs ?: record.startedMs, nowMs, zoneId)}"
        record.status == "cancelled" -> "Cancelled · ${relativeTime(endedMs ?: record.startedMs, nowMs, zoneId)}"
        endedMs != null -> "Finished ${relativeTime(endedMs, nowMs, zoneId)}"
        else -> "${statusWord(record.status)} · ${relativeTime(record.startedMs, nowMs, zoneId)}"
    }
}

/** Semantic tone of a scan status; the screen maps it to Material3 colors. */
enum class ScanStatusTone { OK, RUNNING, FAILED, CANCELLED }

fun scanStatusTone(status: String): ScanStatusTone = when (status) {
    "running" -> ScanStatusTone.RUNNING
    "failed" -> ScanStatusTone.FAILED
    "cancelled" -> ScanStatusTone.CANCELLED
    else -> ScanStatusTone.OK
}

/** A running record is fresh only inside the JS 10-minute window. */
fun runningFresh(record: ScanRecord?, nowMs: Long): Boolean =
    record != null && record.status == "running" && nowMs - record.startedMs < RUNNING_WINDOW_MS

/**
 * Counter cells for the latest-scan card. A running record carries
 * placeholder zeros that are filled at scan end, so its counters show "—"
 * (unavailable, not 0). Parsed/duplicates are "—" like the JS screen even
 * though the record carries them: only examined/saved/failed are trusted.
 */
data class ScanCount(val label: String, val value: String)

fun scanCounts(record: ScanRecord?): List<ScanCount> {
    if (record == null) return emptyList()
    val available = record.status != "running"
    fun count(value: Long): String = if (available) value.toString() else "—"
    return listOf(
        ScanCount("Examined", count(record.examined)),
        ScanCount("Parsed", "—"),
        ScanCount("Saved", count(record.saved)),
        ScanCount("Duplicates", "—"),
        ScanCount("Failed", count(record.failed)),
    )
}

/** "Scanned <start> … <end>" when the record has a window, else the JS fallback. */
fun scanWindowLine(
    record: ScanRecord?,
    zoneId: ZoneId = ZoneId.systemDefault(),
): String {
    val start = record?.windowStartMs
    val end = record?.windowEndMs
    return if (start != null && end != null) {
        "Scanned ${fullDateLabel(start, zoneId)} … ${fullDateLabel(end, zoneId)}"
    } else {
        "Scanned recent messages"
    }
}

enum class HealthTone { OK, WARN, UNKNOWN }

data class HealthRow(val label: String, val text: String, val tone: HealthTone)

fun listenerHealthRow(health: CaptureHealth?): HealthRow = when {
    health == null -> HealthRow("Listener", "Unavailable", HealthTone.UNKNOWN)
    health.listenerRunning -> HealthRow("Listener", "On", HealthTone.OK)
    else -> HealthRow("Listener", "Off", HealthTone.WARN)
}

fun batteryHealthRow(health: CaptureHealth?): HealthRow = when {
    health == null -> HealthRow("Battery", "Unavailable", HealthTone.UNKNOWN)
    health.batteryExempt -> HealthRow("Battery", "Unrestricted", HealthTone.OK)
    else -> HealthRow("Battery", "Restricted", HealthTone.WARN)
}

fun hibernationHealthRow(status: Int): HealthRow = when (status) {
    UNUSED_RESTRICTIONS_DISABLED -> HealthRow("Hibernation", "Exempt", HealthTone.OK)
    UNUSED_RESTRICTIONS_FEATURE_NOT_AVAILABLE ->
        HealthRow("Hibernation", "Not applicable", HealthTone.UNKNOWN)
    UNUSED_RESTRICTIONS_API_30_BACKPORT,
    UNUSED_RESTRICTIONS_API_30,
    UNUSED_RESTRICTIONS_API_31 -> HealthRow("Hibernation", "Applicable", HealthTone.WARN)
    else -> HealthRow("Hibernation", "Unknown", HealthTone.UNKNOWN)
}

/**
 * Distinct, non-blank, sorted package names for the tracked-apps dialog.
 * The listener allowlist has no blanks or duplicates today; this keeps a
 * future edited list honest.
 */
fun filterTrackedAppPackages(packages: Iterable<String>): List<String> =
    packages.asSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .sorted()
        .toList()

/**
 * Android glue for the "open system settings" buttons, shared by both
 * screens. Kept out of the composables; the helpers above stay pure.
 * Mirrors the JS module: primary intent, fallback where JS has one, and a
 * silent no-op when no settings activity handles the intent.
 */
internal object CaptureSystemSettings {
    fun openNotificationListener(context: Context) {
        launch(context, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    fun openBatteryOptimization(context: Context) {
        val packageUri = Uri.parse("package:${context.packageName}")
        val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(packageUri)
        val primary = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).setData(packageUri)
        if (!launch(context, primary)) launch(context, fallback)
    }

    fun openUnusedAppRestrictions(context: Context) {
        launch(
            context,
            IntentCompat.createManageUnusedAppRestrictionsIntent(context, context.packageName),
        )
    }

    private fun launch(context: Context, intent: Intent): Boolean {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (intent.resolveActivity(context.packageManager) == null) return false
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }
}
