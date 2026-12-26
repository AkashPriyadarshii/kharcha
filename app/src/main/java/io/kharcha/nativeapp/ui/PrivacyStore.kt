package io.kharcha.nativeapp.ui

import io.kharcha.data.SettingsStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Single source of the privacy/stealth flag (ADR-001).
 *
 * Screens never read a global directly: the shell collects [stealthFlow] once
 * and passes `stealth` down as a parameter, so masking stays a component
 * boundary and every screen remains testable with it on and off.
 */
const val STEALTH_SETTINGS_KEY = "privacy.stealth"

class PrivacyStore(private val settingsStore: SettingsStore?) {

    // In-memory fallback only when no SettingsStore is wired (not the app path).
    private val memory = MutableStateFlow(false)

    fun stealthFlow(): Flow<Boolean> =
        settingsStore?.booleanFlow(STEALTH_SETTINGS_KEY, false) ?: memory

    suspend fun setStealth(hideAmounts: Boolean) {
        if (settingsStore != null) {
            settingsStore.setBoolean(STEALTH_SETTINGS_KEY, hideAmounts)
        } else {
            memory.value = hideAmounts
        }
    }
}
