package io.kharcha.nativeapp.ui

import io.kharcha.data.LOCK_TIMEOUT_MAX_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockStateTest {

    // ---- sanitizeLockTimeout ----

    @Test
    fun sanitizeFallsBackToDefaultWhenAbsent() {
        assertEquals(DEFAULT_LOCK_TIMEOUT_MS, sanitizeLockTimeout(null))
    }

    @Test
    fun sanitizeClampsToSanitizerRange() {
        assertEquals(0L, sanitizeLockTimeout(-1L))
        assertEquals(0L, sanitizeLockTimeout(0L))
        assertEquals(42L, sanitizeLockTimeout(42L))
        assertEquals(LOCK_TIMEOUT_MAX_MS, sanitizeLockTimeout(LOCK_TIMEOUT_MAX_MS))
        assertEquals(LOCK_TIMEOUT_MAX_MS, sanitizeLockTimeout(LOCK_TIMEOUT_MAX_MS + 1))
    }

    // ---- effectiveBackgroundGraceMs ----

    @Test
    fun zeroTimeoutKeepsTheBackgroundGrace() {
        assertEquals(LOCK_BACKGROUND_GRACE_MS, effectiveBackgroundGraceMs(0L))
    }

    @Test
    fun positiveTimeoutExtendsTheGrace() {
        assertEquals(LOCK_BACKGROUND_GRACE_MS, effectiveBackgroundGraceMs(1L))
        assertEquals(60_000L, effectiveBackgroundGraceMs(60_000L))
        assertEquals(900_000L, effectiveBackgroundGraceMs(900_000L))
    }

    // ---- shouldLock ----

    @Test
    fun disabledNeverLocks() {
        assertFalse(shouldLock(enabled = false, lastBackgroundMs = 0L, nowMs = 1_000_000L, timeoutMs = 0L))
        assertFalse(shouldLock(enabled = false, lastBackgroundMs = null, nowMs = 1_000_000L, timeoutMs = 60_000L))
    }

    @Test
    fun missingBackgroundTimestampFailsClosed() {
        assertTrue(shouldLock(enabled = true, lastBackgroundMs = null, nowMs = 0L, timeoutMs = 60_000L))
    }

    @Test
    fun immediatelyTimeoutStillHonoursTheGrace() {
        // 0ms timeout: 0ms and 1ms elapsed are inside the 5s credential-prompt grace.
        assertFalse(shouldLock(enabled = true, lastBackgroundMs = 1_000L, nowMs = 1_000L, timeoutMs = 0L))
        assertFalse(shouldLock(enabled = true, lastBackgroundMs = 1_000L, nowMs = 1_001L, timeoutMs = 0L))
        assertFalse(shouldLock(enabled = true, lastBackgroundMs = 1_000L, nowMs = 5_999L, timeoutMs = 0L))
        // Exactly the grace and one past it lock.
        assertTrue(shouldLock(enabled = true, lastBackgroundMs = 1_000L, nowMs = 6_000L, timeoutMs = 0L))
        assertTrue(shouldLock(enabled = true, lastBackgroundMs = 1_000L, nowMs = 6_001L, timeoutMs = 0L))
    }

    @Test
    fun oneMsTimeoutIsClampedUpToTheGrace() {
        assertFalse(shouldLock(enabled = true, lastBackgroundMs = 0L, nowMs = 1L, timeoutMs = 1L))
        assertFalse(shouldLock(enabled = true, lastBackgroundMs = 0L, nowMs = 4_999L, timeoutMs = 1L))
        assertTrue(shouldLock(enabled = true, lastBackgroundMs = 0L, nowMs = 5_000L, timeoutMs = 1L))
    }

    @Test
    fun oneMinuteTimeoutLocksExactlyAtTheTimeout() {
        assertFalse(shouldLock(enabled = true, lastBackgroundMs = 10_000L, nowMs = 69_999L, timeoutMs = 60_000L))
        assertTrue(shouldLock(enabled = true, lastBackgroundMs = 10_000L, nowMs = 70_000L, timeoutMs = 60_000L))
        assertTrue(shouldLock(enabled = true, lastBackgroundMs = 10_000L, nowMs = 70_001L, timeoutMs = 60_000L))
    }

    @Test
    fun longerTimeoutUsesTheConfiguredValue() {
        assertFalse(shouldLock(enabled = true, lastBackgroundMs = 0L, nowMs = 299_999L, timeoutMs = 300_000L))
        assertTrue(shouldLock(enabled = true, lastBackgroundMs = 0L, nowMs = 300_000L, timeoutMs = 300_000L))
    }

    // ---- presets ----

    @Test
    fun nearestPresetExactMatches() {
        assertEquals(0, nearestLockPresetIndex(0L))
        assertEquals(1, nearestLockPresetIndex(60_000L))
        assertEquals(2, nearestLockPresetIndex(300_000L))
        assertEquals(3, nearestLockPresetIndex(900_000L))
    }

    @Test
    fun nearestPresetBreaksTiesTowardTheEarlierOption() {
        // 30s is equidistant from 0 and 1 min; the JS loop keeps the first.
        assertEquals(0, nearestLockPresetIndex(30_000L))
        assertEquals(0, nearestLockPresetIndex(29_999L))
        assertEquals(1, nearestLockPresetIndex(30_001L))
        assertEquals(1, nearestLockPresetIndex(100_000L))
        assertEquals(2, nearestLockPresetIndex(500_000L))
    }

    @Test
    fun labelsFollowTheNearestPreset() {
        assertEquals("Immediately", lockTimeoutLabel(0L))
        assertEquals("1 min", lockTimeoutLabel(60_000L))
        assertEquals("1 min", lockTimeoutLabel(90_000L))
        assertEquals("5 min", lockTimeoutLabel(300_000L))
        assertEquals("15 min", lockTimeoutLabel(900_000L))
        assertEquals("15 min", lockTimeoutLabel(LOCK_TIMEOUT_MAX_MS))
    }

    @Test
    fun presetListMatchesTheBrief() {
        assertEquals(
            listOf("Immediately", "1 min", "5 min", "15 min"),
            LOCK_TIMEOUT_PRESETS.map { it.label },
        )
        assertEquals(
            listOf(0L, 60_000L, 300_000L, 900_000L),
            LOCK_TIMEOUT_PRESETS.map { it.ms },
        )
    }

    // ---- credential decision ----

    @Test
    fun insecureDeviceHasNoCredential() {
        assertFalse(canUseDeviceCredential(deviceSecure = false))
        assertTrue(canUseDeviceCredential(deviceSecure = true))
    }

    @Test
    fun overlayStaysUpWhileHydrating() {
        assertEquals(
            LockOverlayMode.Loading,
            lockOverlayMode(hydrated = false, enabled = false, unlockedForSession = false, deviceSecure = true),
        )
        assertEquals(
            LockOverlayMode.Loading,
            lockOverlayMode(hydrated = false, enabled = true, unlockedForSession = true, deviceSecure = false),
        )
    }

    @Test
    fun disabledLockShowsNoOverlay() {
        assertNull(lockOverlayMode(hydrated = true, enabled = false, unlockedForSession = false, deviceSecure = true))
    }

    @Test
    fun enabledLockShowsTheOverlayUntilUnlocked() {
        assertEquals(
            LockOverlayMode.Locked,
            lockOverlayMode(hydrated = true, enabled = true, unlockedForSession = false, deviceSecure = true),
        )
        assertNull(lockOverlayMode(hydrated = true, enabled = true, unlockedForSession = true, deviceSecure = true))
    }

    @Test
    fun insecureDeviceGetsTheHonestNoCredentialState() {
        assertEquals(
            LockOverlayMode.NoCredential,
            lockOverlayMode(hydrated = true, enabled = true, unlockedForSession = false, deviceSecure = false),
        )
    }
}
