package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsTest {
    private val base = DiagnosticsInput(
        version = "1.0.1",
        build = "2",
        os = "Android 14",
        arch = "arm64-v8a",
        deviceModel = "Xiaomi 22111317PI",
        listenerEnabled = true,
        listenerBound = true,
        smsAccess = true,
        transactionCount = 412L,
        unrecognizedCount = 3L,
    )

    @Test
    fun `formatDiagnostics produces whitelisted support block`() {
        val out = Diagnostics.formatDiagnostics(base)
        assertEquals(
            listOf(
                "Kharcha 1.0.1 (2) · Android 14 · arm64-v8a",
                "Device: Xiaomi 22111317PI",
                "Capture: notification listener on, SMS access on",
                "Ledger: 100–500 transactions · 3 unrecognized SMS",
            ).joinToString("\n"),
            out,
        )
    }

    @Test
    fun `formatDiagnostics omits device line when model is null`() {
        assertFalse(Diagnostics.formatDiagnostics(base.copy(deviceModel = null)).contains("Device:"))
    }

    @Test
    fun `formatDiagnostics reports reconnecting and disabled capture states`() {
        assertTrue(
            Diagnostics.formatDiagnostics(base.copy(listenerBound = false))
                .contains("notification listener reconnecting"),
        )
        assertTrue(
            Diagnostics.formatDiagnostics(base.copy(listenerEnabled = false, smsAccess = false))
                .contains("notification listener off, SMS access off"),
        )
    }

    @Test
    fun `formatDiagnostics reports inbox and realtime SMS grants separately`() {
        assertTrue(
            Diagnostics.formatDiagnostics(base.copy(smsRealtimeAccess = false))
                .contains("SMS inbox on, realtime off"),
        )
        assertTrue(
            Diagnostics.formatDiagnostics(base.copy(smsAccess = false, smsRealtimeAccess = true))
                .contains("realtime SMS on, inbox off"),
        )
    }

    @Test
    fun `transactionCountBucket buckets without exact counts`() {
        assertEquals("0 transactions", Diagnostics.transactionCountBucket(0L))
        assertEquals("1 transaction", Diagnostics.transactionCountBucket(1L))
        assertEquals("7 transactions", Diagnostics.transactionCountBucket(7L))
        assertEquals("10–100 transactions", Diagnostics.transactionCountBucket(42L))
        assertEquals("100–500 transactions", Diagnostics.transactionCountBucket(412L))
        assertEquals("500+ transactions", Diagnostics.transactionCountBucket(5000L))
        // Held-out boundaries (JS suite has the same gap; PORTING_RULES §1 held-out validation).
        assertEquals("0 transactions", Diagnostics.transactionCountBucket(-5L))
        assertEquals("9 transactions", Diagnostics.transactionCountBucket(9L))
        assertEquals("10–100 transactions", Diagnostics.transactionCountBucket(10L))
        assertEquals("10–100 transactions", Diagnostics.transactionCountBucket(99L))
        assertEquals("100–500 transactions", Diagnostics.transactionCountBucket(100L))
        assertEquals("100–500 transactions", Diagnostics.transactionCountBucket(499L))
        assertEquals("500+ transactions", Diagnostics.transactionCountBucket(500L))
        assertEquals("500+ transactions", Diagnostics.transactionCountBucket(Long.MAX_VALUE))
    }

    // Unrepresentable JS inputs (no JS test covers them): NaN/Infinity/fractional counts are not Long.
}
