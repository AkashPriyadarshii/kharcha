package io.kharcha.nativeapp.ui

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
