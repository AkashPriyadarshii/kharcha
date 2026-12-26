package io.kharcha.nativeapp.ui

import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import io.kharcha.data.SettingsStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * Persisted app-lock preferences, the native counterpart of the JS store's
 * `biometricEnabled` / `lockTimeoutMs`.
 *
 * The lock itself is the device credential (Keyguard), not a stored secret:
 * these two keys only say whether the gate runs and after how long. Reads go
 * through [sanitizeLockTimeout] so a corrupt persisted value cannot widen the
 * timeout past the JS sanitizer range.
 */
const val APP_LOCK_ENABLED_KEY = "appLock.enabled"
const val APP_LOCK_TIMEOUT_KEY = "appLock.timeoutMs"

class AppLockStore(private val settingsStore: SettingsStore?) {

    // In-memory fallback only when no SettingsStore is wired (not the app path).
    private val memoryEnabled = MutableStateFlow(false)
    private val memoryTimeoutMs = MutableStateFlow(DEFAULT_LOCK_TIMEOUT_MS)

    fun enabledFlow(): Flow<Boolean> =
        settingsStore?.booleanFlow(APP_LOCK_ENABLED_KEY, false) ?: memoryEnabled

    fun timeoutFlow(): Flow<Long> =
        settingsStore?.longFlow(APP_LOCK_TIMEOUT_KEY, DEFAULT_LOCK_TIMEOUT_MS)
            ?.map { sanitizeLockTimeout(it) }
            ?: memoryTimeoutMs

    suspend fun setEnabled(enabled: Boolean) {
        if (settingsStore != null) {
            settingsStore.setBoolean(APP_LOCK_ENABLED_KEY, enabled)
        } else {
            memoryEnabled.value = enabled
        }
    }

    suspend fun setTimeout(timeoutMs: Long) {
        val clean = sanitizeLockTimeout(timeoutMs)
        if (settingsStore != null) {
            settingsStore.setLong(APP_LOCK_TIMEOUT_KEY, clean)
        } else {
            memoryTimeoutMs.value = clean
        }
    }
}

/**
 * Biometric-vs-credential policy for the app lock.
 *
 * The platform BiometricPrompt exists from API 28, but BiometricManager (the
 * "can this device authenticate?" oracle) only from API 29. On API 28 the
 * prompt is attempted blind and any error falls back to the Keyguard
 * device-credential flow, which is also the only path below 28.
 */
const val BIOMETRIC_PROMPT_MIN_SDK: Int = 28

/** First API level with [BiometricManager]. */
const val BIOMETRIC_MANAGER_MIN_SDK: Int = 29

/** [canAuthenticate] sentinel on API 28, where there is no manager to ask. */
const val BIOMETRIC_CAN_AUTHENTICATE_UNKNOWN: Int = -1

/**
 * Should the lock try the platform BiometricPrompt before the Keyguard
 * credential flow?
 *
 * [canAuthenticate] is `BiometricManager.canAuthenticate(...)` on API 29+
 * ([BIOMETRIC_CAN_AUTHENTICATE_UNKNOWN] on API 28, where nothing can be asked).
 * `BIOMETRIC_SUCCESS` is 0 today, but the platform constant is used so a
 * renumbering cannot silently invert the decision. Any non-success answer
 * (no hardware, none enrolled, locked out) keeps the credential flow.
 */
fun shouldUseBiometric(canAuthenticate: Int, sdk: Int): Boolean = when {
    sdk < BIOMETRIC_PROMPT_MIN_SDK -> false
    sdk < BIOMETRIC_MANAGER_MIN_SDK -> true
    else -> canAuthenticate == BiometricManager.BIOMETRIC_SUCCESS
}

/**
 * Lock-screen notice after the biometric prompt handed over to the credential
 * flow; null when no explanation helps (user cancel, unknown error).
 */
fun biometricFallbackMessage(errorCode: Int): String? = when (errorCode) {
    BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT,
    BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT ->
        "Too many biometric attempts. Use your PIN, pattern, or password."
    BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS ->
        "No biometrics are set up. Use your PIN, pattern, or password."
    BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE,
    BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT ->
        "Biometrics aren't available right now. Use your PIN, pattern, or password."
    else -> null
}
