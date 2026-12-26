package io.kharcha.nativeapp.ui

import io.kharcha.data.LOCK_TIMEOUT_MAX_MS

/**
 * Pure app-lock decisions, ported from the JS oracle's BiometricGate
 * (`BACKGROUND_GRACE_MS`, `AUTH_COOLDOWN_MS`) and profile lock-timeout presets.
 *
 * No Android types here: every rule is a plain function so the gate's timing
 * boundaries are unit-testable without an instrumentation run.
 */

/** Timeout used when `appLock.timeoutMs` has never been written. */
const val DEFAULT_LOCK_TIMEOUT_MS: Long = 60_000L

/**
 * Minimum grace after backgrounding. The system credential prompt is itself a
 * separate activity, so it backgrounds us: a shorter window would re-lock the
 * app while the user is still authenticating. Ported iron invariant: a timeout
 * of 0 keeps this grace, a positive timeout only ever extends it.
 */
const val LOCK_BACKGROUND_GRACE_MS: Long = 5_000L

/** How long after returning the credential prompt may re-prompt (JS cooldown). */
const val LOCK_AUTH_COOLDOWN_MS: Long = 2_000L

data class LockTimeoutPreset(val ms: Long, val label: String)

/**
 * Profile timeout choices. The JS oracle also offers 5 sec and 30 min; the
 * brief for the native port fixes this four-option set, with 1 min as default.
 */
val LOCK_TIMEOUT_PRESETS: List<LockTimeoutPreset> = listOf(
    LockTimeoutPreset(ms = 0L, label = "Immediately"),
    LockTimeoutPreset(ms = 60_000L, label = "1 min"),
    LockTimeoutPreset(ms = 300_000L, label = "5 min"),
    LockTimeoutPreset(ms = 900_000L, label = "15 min"),
)

/** Overlay the gate should show; `null` means the app content is visible. */
enum class LockOverlayMode { Loading, Locked, NoCredential }

/**
 * Clamp a persisted timeout to the JS sanitizer range (`0..LOCK_TIMEOUT_MAX_MS`).
 * Absent values fall back to [DEFAULT_LOCK_TIMEOUT_MS]; corrupt values clamp
 * instead of resetting, mirroring `sanitizeLockTimeoutMs` in storeHelpers.
 */
fun sanitizeLockTimeout(timeoutMs: Long?): Long =
    (timeoutMs ?: DEFAULT_LOCK_TIMEOUT_MS).coerceIn(0L, LOCK_TIMEOUT_MAX_MS)

/** Grace actually applied: never below [LOCK_BACKGROUND_GRACE_MS]. */
fun effectiveBackgroundGraceMs(timeoutMs: Long): Long =
    maxOf(LOCK_BACKGROUND_GRACE_MS, sanitizeLockTimeout(timeoutMs))

/**
 * Should the gate re-lock on return to the foreground?
 *
 * Disabled lock never locks. With the lock on, a missing background timestamp
 * fails closed (the JS gate treats `backgroundedAt === null` as expired), and
 * the elapsed time must reach the effective grace.
 */
fun shouldLock(
    enabled: Boolean,
    lastBackgroundMs: Long?,
    nowMs: Long,
    timeoutMs: Long,
): Boolean {
    if (!enabled) return false
    if (lastBackgroundMs == null) return true
    return nowMs - lastBackgroundMs >= effectiveBackgroundGraceMs(timeoutMs)
}

/**
 * Nearest preset to an arbitrary persisted value (exact JS tie-break: the
 * earlier preset wins). Keeps a hand-edited timeout rendering as the closest
 * radio choice instead of no choice at all.
 */
fun nearestLockPresetIndex(timeoutMs: Long): Int {
    var best = 0
    for (index in 1 until LOCK_TIMEOUT_PRESETS.size) {
        val candidate = kotlin.math.abs(LOCK_TIMEOUT_PRESETS[index].ms - timeoutMs)
        val current = kotlin.math.abs(LOCK_TIMEOUT_PRESETS[best].ms - timeoutMs)
        if (candidate < current) best = index
    }
    return best
}

/** Human label for the nearest preset. */
fun lockTimeoutLabel(timeoutMs: Long): String =
    LOCK_TIMEOUT_PRESETS[nearestLockPresetIndex(timeoutMs)].label

/**
 * A device without a secure lock screen has no credential to confirm, so the
 * gate must say so instead of pretending to lock. (Biometrics alone still
 * count as "secure" on Android.)
 */
fun canUseDeviceCredential(deviceSecure: Boolean): Boolean = deviceSecure

/**
 * Resolve the overlay. Hydration is treated as locked (the saved lock stays in
 * force until settings arrive, matching the JS gate), and an insecure device
 * gets the honest no-credential state rather than a fake prompt.
 */
fun lockOverlayMode(
    hydrated: Boolean,
    enabled: Boolean,
    unlockedForSession: Boolean,
    deviceSecure: Boolean,
): LockOverlayMode? = when {
    !hydrated -> LockOverlayMode.Loading
    !enabled -> null
    unlockedForSession -> null
    !canUseDeviceCredential(deviceSecure) -> LockOverlayMode.NoCredential
    else -> LockOverlayMode.Locked
}
