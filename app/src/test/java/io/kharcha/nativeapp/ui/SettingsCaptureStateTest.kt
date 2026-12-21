package io.kharcha.nativeapp.ui

import io.kharcha.engine.CaptureHealth
import io.kharcha.engine.ScanRecord
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsCaptureStateTest {

    private val utc: ZoneId = ZoneId.of("UTC")
    private val now: Long = Instant.parse("2026-01-10T12:00:00Z").toEpochMilli()
    private val minute = 60_000L
    private val hour = 60 * minute

    private fun ms(iso: String): Long = Instant.parse(iso).toEpochMilli()

    private fun record(
        id: Long = 1L,
        startedMs: Long = ms("2026-01-10T11:30:00Z"),
        endedMs: Long? = null,
        status: String = "running",
        examined: Long = 0L,
        saved: Long = 0L,
        failed: Long = 0L,
        windowStartMs: Long? = null,
        windowEndMs: Long? = null,
    ) = ScanRecord(
        id = id,
        startedMs = startedMs,
        endedMs = endedMs,
        status = status,
        examined = examined,
        parsed = 0L,
        saved = saved,
        duplicates = 0L,
        failed = failed,
        windowStartMs = windowStartMs,
        windowEndMs = windowEndMs,
    )

    @Test
    fun dateLabelsMatchIntlEnIn() {
        assertEquals("5 Jan", shortDateLabel(ms("2026-01-05T15:07:00Z"), utc))
        assertEquals("5 Jan, 3:07 pm", dateTimeLabel(ms("2026-01-05T15:07:00Z"), utc))
        assertEquals("5 Jan, 12:05 am", dateTimeLabel(ms("2026-01-05T00:05:00Z"), utc))
        assertEquals("5 Jan, 12:00 pm", dateTimeLabel(ms("2026-01-05T12:00:00Z"), utc))
        assertEquals("5 Jan 2026", fullDateLabel(ms("2026-01-05T15:07:00Z"), utc))
    }

    @Test
    fun lastScanLineCoversEveryBranch() {
        assertEquals("No scan recorded yet", lastScanLine(null, now, utc))
        assertEquals(
            "Running since 10 Jan, 11:30 am · 3 saved so far",
            lastScanLine(record(status = "running", saved = 3L), now, utc),
        )
        assertEquals(
            "Failed · 5m ago · 2 saved",
            lastScanLine(
                record(status = "failed", startedMs = now - 2 * hour, endedMs = now - 5 * minute, saved = 2L),
                now,
                utc,
            ),
        )
        assertEquals(
            "Finished 2h ago · 7 saved",
            lastScanLine(
                record(status = "done", startedMs = now - 3 * hour, endedMs = now - 2 * hour, saved = 7L),
                now,
                utc,
            ),
        )
        assertEquals(
            "weird · 30m ago · 1 saved",
            lastScanLine(record(status = "weird", startedMs = now - 30 * minute, saved = 1L), now, utc),
        )
    }

    @Test
    fun statusLineCoversEveryBranch() {
        assertEquals(
            "Running since 10 Jan, 11:30 am",
            statusLine(record(status = "running"), now, utc),
        )
        assertEquals(
            "Failed · 5m ago",
            statusLine(record(status = "failed", endedMs = now - 5 * minute), now, utc),
        )
        assertEquals(
            "Cancelled · 5m ago",
            statusLine(record(status = "cancelled", endedMs = now - 5 * minute), now, utc),
        )
        assertEquals(
            "Finished 2h ago",
            statusLine(record(status = "done", endedMs = now - 2 * hour), now, utc),
        )
        assertEquals(
            "Weird · 30m ago",
            statusLine(record(status = "weird", startedMs = now - 30 * minute), now, utc),
        )
    }

    @Test
    fun statusWordCapitalizesOnlyTheFirstCharacter() {
        assertEquals("Running", statusWord("running"))
        assertEquals("Done", statusWord("done"))
        assertEquals("Custom-status", statusWord("custom-status"))
        assertEquals("", statusWord(""))
    }

    @Test
    fun scanStatusToneMapsEachStatus() {
        assertEquals(ScanStatusTone.RUNNING, scanStatusTone("running"))
        assertEquals(ScanStatusTone.FAILED, scanStatusTone("failed"))
        assertEquals(ScanStatusTone.CANCELLED, scanStatusTone("cancelled"))
        assertEquals(ScanStatusTone.OK, scanStatusTone("done"))
        assertEquals(ScanStatusTone.OK, scanStatusTone("weird"))
    }

    @Test
    fun scanCountsHideCountersWhileRunning() {
        val done = record(status = "done", examined = 10L, saved = 3L, failed = 1L)
        assertEquals(
            listOf("10", "—", "3", "—", "1"),
            scanCounts(done).map { it.value },
        )
        assertEquals(
            listOf("Examined", "Parsed", "Saved", "Duplicates", "Failed"),
            scanCounts(done).map { it.label },
        )

        val running = record(status = "running", examined = 0L, saved = 0L, failed = 0L)
        assertEquals(
            listOf("—", "—", "—", "—", "—"),
            scanCounts(running).map { it.value },
        )
    }

    @Test
    fun emptyHistoryHasNoCounts() {
        assertTrue(scanCounts(null).isEmpty())
    }

    @Test
    fun scanWindowLineUsesDatesOnlyWhenBothBoundsExist() {
        val bounded = record(
            windowStartMs = ms("2026-01-01T00:00:00Z"),
            windowEndMs = ms("2026-01-05T00:00:00Z"),
        )
        assertEquals("Scanned 1 Jan 2026 … 5 Jan 2026", scanWindowLine(bounded, utc))
        assertEquals(
            "Scanned recent messages",
            scanWindowLine(bounded.copy(windowEndMs = null), utc),
        )
        assertEquals("Scanned recent messages", scanWindowLine(null, utc))
    }

    @Test
    fun runningFreshExpiresAfterTenMinutes() {
        val running = record(status = "running", startedMs = now - 9 * minute)
        assertTrue(runningFresh(running, now))
        assertFalse(runningFresh(running.copy(startedMs = now - RUNNING_WINDOW_MS), now))
        assertFalse(runningFresh(running.copy(status = "done", endedMs = now), now))
        assertFalse(runningFresh(null, now))
    }

    @Test
    fun healthRowsMapStatusWordsAndTones() {
        assertEquals(HealthRow("Listener", "Unavailable", HealthTone.UNKNOWN), listenerHealthRow(null))
        assertEquals(
            HealthRow("Listener", "On", HealthTone.OK),
            listenerHealthRow(CaptureHealth(listenerRunning = true, batteryExempt = false)),
        )
        assertEquals(
            HealthRow("Listener", "Off", HealthTone.WARN),
            listenerHealthRow(CaptureHealth(listenerRunning = false, batteryExempt = true)),
        )

        assertEquals(HealthRow("Battery", "Unavailable", HealthTone.UNKNOWN), batteryHealthRow(null))
        assertEquals(
            HealthRow("Battery", "Unrestricted", HealthTone.OK),
            batteryHealthRow(CaptureHealth(listenerRunning = true, batteryExempt = true)),
        )
        assertEquals(
            HealthRow("Battery", "Restricted", HealthTone.WARN),
            batteryHealthRow(CaptureHealth(listenerRunning = true, batteryExempt = false)),
        )
    }

    @Test
    fun hibernationRowsMatchRestrictionConstants() {
        assertEquals(
            HealthRow("Hibernation", "Exempt", HealthTone.OK),
            hibernationHealthRow(UNUSED_RESTRICTIONS_DISABLED),
        )
        assertEquals(
            HealthRow("Hibernation", "Not applicable", HealthTone.UNKNOWN),
            hibernationHealthRow(UNUSED_RESTRICTIONS_FEATURE_NOT_AVAILABLE),
        )
        listOf(
            UNUSED_RESTRICTIONS_API_30_BACKPORT,
            UNUSED_RESTRICTIONS_API_30,
            UNUSED_RESTRICTIONS_API_31,
        ).forEach { status ->
            assertEquals(
                HealthRow("Hibernation", "Applicable", HealthTone.WARN),
                hibernationHealthRow(status),
            )
            assertTrue(hibernationApplies(status))
        }
        listOf(UNUSED_RESTRICTIONS_UNAVAILABLE, 0, UNUSED_RESTRICTIONS_DISABLED).forEach { status ->
            assertFalse(hibernationApplies(status))
        }
        assertEquals(
            HealthRow("Hibernation", "Unknown", HealthTone.UNKNOWN),
            hibernationHealthRow(UNUSED_RESTRICTIONS_UNAVAILABLE),
        )
    }

    @Test
    fun trackedAppPackagesFilterBlankDuplicatesAndSort() {
        assertEquals(
            listOf("com.a", "com.b"),
            filterTrackedAppPackages(listOf(" com.b ", "com.a", "com.b", "", "   ")),
        )
        assertTrue(filterTrackedAppPackages(emptyList()).isEmpty())
    }
}
